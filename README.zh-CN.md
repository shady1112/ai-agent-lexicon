# ai-agent-lexicon

[English](README.md) | [简体中文](README.zh-CN.md) | [中文设计文档](docs/AI-AGENT-DESIGN.md)

一个企业级 AI 词典 Agent（Lexicon Agent），技术栈 **Java 21 + Spring Boot 3**。
它回答查词、释义解释、造句、词形、词源、搭配和近反义词等问题，核心原则是
**先检索、后生成**：所有回答都基于从 PostgreSQL（pgvector + 全文检索）召回的
词典证据，并标注来源，而不是让模型凭记忆自由发挥。查不到的词会明确回答
「未收录」，不会编造释义。

```mermaid
flowchart LR
    Client[Web / 移动端 / API 客户端] --> GW[API 层<br/>鉴权、限流、租户]
    GW --> Agent[Agent 编排<br/>意图路由、工具调用]
    Agent --> Retrieval[混合检索<br/>精确 + BM25 + 向量 + 重排]
    Retrieval --> PG[(PostgreSQL + pgvector)]
    Retrieval --> OS[(OpenSearch)]
    Agent --> LLM[LLM 接入层<br/>多供应商、SSE、熔断]
    Agent --> Redis[(Redis<br/>缓存、会话、配额)]
    ETL[词典 ETL<br/>Wiktextract / WordNet / ECDICT] --> PG
    ETL --> OS
```

## 数据来源与许可证

默认只用开源数据：Wiktionary（经 Wiktextract，CC BY-SA 4.0）、Princeton
WordNet（WordNet License）和 ECDICT（MIT）。牛津词典内容是商业授权的，
本项目**不内置、不抓取**；如果你持有自己的授权，可以通过可选的
`oxford-api` 适配器在运行时调用 Oxford Dictionaries API。每条词条都保留
来源（source）和许可证（licence），方便溯源与署名。

## 快速开始

```bash
cp .env.example .env        # 改密码；LLM 密钥可选
docker compose up -d postgres redis opensearch
mvn spring-boot:run         # 首次启动 Flyway 自动建表 + 导入种子词条
```

零基础设施演示（无数据库、无 Docker、无 LLM 密钥）：内置的 62 条种子词条
（`data/seed/seed-entries.jsonl`，项目自著示例数据，MIT）从内存提供，
回答由模板基于证据渲染：

```bash
LEXICON_DATA_MODE=seed SPRING_FLYWAY_ENABLED=false mvn spring-boot:run
curl -X POST localhost:8080/api/v1/agent/chat \
  -H 'Content-Type: application/json' \
  -d '{"message": "ran 是什么意思"}'
# -> 证据命中 [run]（来源 seed-demo）；生造词回答未收录，绝不编造
```

PostgreSQL 就绪时，Flyway `V3__seed_entries.sql` 会把同一种子集导入
`dictionary_entry` / `dictionary_sense` / `word_form` 表，
`V4__ecdict_import_indexes.sql` 补上批量数据所需的查词/全文/三元组索引。
ECDICT 全量（MIT，770,611 词条；2026-12-18 已端到端实测：866,510 义项、
59,810 词形、库约 747 MB）走带外导入，绝不进 git、也不走 Flyway：

```bash
python3 scripts/etl/ecdict_import.py --out data/processed/ecdict.jsonl
python3 scripts/etl/load_jsonl.py data/processed/ecdict.jsonl \
    --out-dir data/processed/ecdict-load --batch-size 20000
psql "$DATABASE_URL" -f data/processed/ecdict-load/load.sql
```

导入是分批、幂等、可从 `import_job` 检查点断点续传的；原始与规范化数据
放在被 git 忽略的 `data/raw/` 和 `data/processed/`（仓库里只提交一份
50 条的 MIT 样例，在 `data/sample/`）。完整操作手册与实测耗时见
`scripts/etl/README.md`。

没有 LLM 密钥时，Agent 走离线 `MockLlmClient`（`LLM_MODE=auto` 默认）：
意图路由和检索全流程照常，回答由模板基于词典证据渲染，不需要联网。
`LLM_MODE=mock` 可强制离线；要接真实供应商，设置 `LLM_BASE_URL`、
`LLM_API_KEY`、`LLM_MODEL` 即可（任意 OpenAI 兼容接口；密钥只走环境变量，
绝不提交到仓库）：

| 供应商 | LLM_BASE_URL | 示例 LLM_MODEL | 说明 |
|---|---|---|---|
| **DeepSeek（默认）** | `https://api.deepseek.com` | `deepseek-flash` | 需预充值（支付宝/微信）；2026-12-18 已实测，约 1.5 秒返回；旧名 `deepseek-chat` 已停用 |
| 智谱 GLM（备选） | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.7-flash` | Flash 系列免费；国内手机号注册；可能限流（429） |
| 阿里云通义千问（百炼） | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` | 新人免费额度（约每模型 100 万 tokens / 90 天，北京地域） |

供应商条款会变，上生产前请以官方控制台的模型名与额度为准。

思考型模型（2026-12-18 以 `glm-4.7-flash` 实测）会先把 completion
tokens 花在思考过程上：`LLM_MAX_TOKENS` 默认 2048，避免正文被饿死；
正文为空时明确报错并给出调参提示，不再静默返回空答案。免费档也会限流
（GLM Flash 第二次调用实测 HTTP 429）；适配器对 429/5xx 做指数退避重试
（尊重 Retry-After），持续限流则需要付费档或第二供应商兜底。

词典数据通过 `scripts/etl/` 的 ETL 导入（见其 README）。接地护栏：
检索不到证据时，Agent 直接回答「未收录」，且**不调用 LLM**——既防编造，
也省成本。

## 混合检索（阶段 2：pgvector）

没有确切词头的描述型问题（「意外发现美好事物的运气叫什么」、
"finding something valuable by chance"）可以按意思召回，而不只是关键词。
检索顺序：精确词头 -> 词形还原（ran -> run，且优先返回原形词条的富义项）
-> 混合召回，其中词法通道（英文全文检索 + 中文释义三元组）和向量通道
（pgvector 对义项向量做余弦检索，Flyway `V5` 的 `sense_embedding`，
`vector(1024)` + HNSW）用加权 Reciprocal Rank Fusion 融合。
无论哪条通道命中，证据都保留来源标注。

向量检索**默认关闭**（`LEXICON_VECTOR_ENABLED=false`，行为与阶段 1
完全一致）；没有配置 embedding 供应商或调用失败时，自动降级为纯词法
检索，不报错。向量命中低于余弦地板（供应商默认 0.45、哈希演示 0.50，
`LEXICON_VECTOR_MIN_SCORE` 可调）不算证据，所以生造词仍然回答未收录、
不调用 LLM。

Embedding 供应商默认 **硅基流动 `BAAI/bge-m3`**
（`https://api.siliconflow.cn/v1`，OpenAI 兼容 `/embeddings`，免费档但
限流，原生 1024 维；2026-12-19 已真实联调：run~jog 0.68 >
run~banana 0.49，jog~慢跑 0.67）。bge-m3 **不支持** `dimensions` 参数
（硅基流动仅在 Qwen3 系列上支持），所以 `EMBEDDING_SEND_DIMENSIONS=false`
是默认值。免费档首调用实测 40.5 秒（疑似冷启动），故
`EMBEDDING_TIMEOUT_SECONDS` 默认 60 秒；持续限流（429）靠退避重试吸收，
批量跑要预期被限速，批大小见操作手册。备选是**智谱 `embedding-3`**
（`EMBEDDING_BASE_URL=https://open.bigmodel.cn/api/paas/v4`、
`EMBEDDING_MODEL=embedding-3`、`EMBEDDING_SEND_DIMENSIONS=true`；
`dimensions` 可选 256/512/1024/2048，批量上限 64 条，约 ¥0.5/百万
tokens，以官方控制台为准）。注意智谱 embedding 是**付费**的，哪怕
GLM Flash 聊天免费：账户没余额/资源包时返回 HTTP 429、错误码 `1113`
（2026-12-18 实测；适配器对此快速失败，不做无谓重试）。1024 维是存储与
精度的平衡点，也在 pgvector 的 2000 维 HNSW 上限内（2048 维需要
halfvec）。DeepSeek 的 API 没有 embedding 接口（只有聊天模型，
2026-12-18 已核实），所以生成与向量化拆两个供应商。本地模型服务也能
走同一适配器（例如 Ollama + `bge-m3`，1024 维，
`EMBEDDING_ALLOW_NO_KEY=true`）。密钥只走 `EMBEDDING_API_KEY`。

无密钥离线演示（哈希向量 = token 重叠，**不是语义**，只用来跑通
pgvector/RRF 管线）：

```bash
python3 scripts/etl/embed_senses.py --mode hash --limit 500   # 演示向量
LEXICON_VECTOR_ENABLED=true EMBEDDING_MODE=hash mvn spring-boot:run
# 零基础设施版：LEXICON_DATA_MODE=seed SPRING_FLYWAY_ENABLED=false
# 加上同样两个变量，从内存提供哈希向量
```

真实向量，核心词表先行（分批、断点续传、按内容哈希幂等；完整手册与
实测成本见 `scripts/etl/README.md`）：

```bash
python3 scripts/etl/embed_senses.py --mode openai --dry-run   # 只估算
EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --core-only
EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --rebuild-index
LEXICON_VECTOR_ENABLED=true EMBEDDING_API_KEY=... mvn spring-boot:run
```

全量 ECDICT 实测口径（866,510 义项）：约 1,250 万 embedding tokens
（启发式估算，±30%）。硅基流动免费档下，核心词表（66,952 义项、
约 160 万 tokens、32 条/请求约 2,100 次请求）成本 **¥0**，但受限流
约束：退避后有效速率按 1 请求/2–5 秒估，墙钟约 **1–3 小时**
（可断点续传，能无人值守跑）；全量约 2.7 万次请求，比例更长。
按智谱 embedding-3 标价，同样两趟约 ¥0.8（核心）/ ¥6.2（全量）。
真正的成本在存储：1024 维稠密向量全量外推约 3.5 GB 表 + 6.8 GB
HNSW（核心词表约 0.8 GB），所以先嵌核心词表，召回数据证明值得再扩。

## 流式回答（阶段 3：SSE）

`POST /api/v1/agent/chat/stream` 是 `/api/v1/agent/chat` 的流式孪生接口
（请求体相同，检索与接地护栏相同；阻塞式接口不变）。响应为
`text/event-stream`，事件顺序如下：

```
evidence -> delta* -> done      成功（含无证据）
evidence -> delta* -> error     流打开后供应商失败
error                           证据发出前检索失败
```

参数校验/鉴权失败发生在流打开之前，保持常规 JSON 错误格式，
不发 SSE 事件。

| 事件 | 数据（JSON） | 含义 |
|---|---|---|
| `evidence` | `{"intent":"LOOKUP","grounded":true,"evidence":[ ...带 sourceCode 的词条... ]}` | 检索结果，先行发送，客户端可先渲染引用。`grounded:false` + 空 `evidence` = 未收录，不调用 LLM。 |
| `delta` | `{"text":"ran 是 run "}` | 增量回答文本，全部 delta 拼接即完整回答。 |
| `done` | `{"intent":"LOOKUP","model":"deepseek-flash","mode":"provider","usage":{"promptTokens":120,"completionTokens":45},"finishReason":"stop"}` | 成功终局。`mode` 为 `provider` \| `mock` \| `offline` \| `no-evidence`；`finishReason` 为 `stop` / `length` / `no_evidence`。用量由供应商上报，供应商不报时为 `0`。 |
| `error` | `{"code":"LLM_RATE_LIMITED","message":"...","retryable":true}` | 失败终局；之后不再发 `done`，已发的 delta 不重放。错误码：`LLM_RATE_LIMITED`（429）、`LLM_UPSTREAM_ERROR`（5xx / 带内错误）、`LLM_TIMEOUT`、`LLM_AUTH_FAILED`、`LLM_UPSTREAM_REJECTED`、`LLM_EMPTY_CONTENT`、`LLM_NOT_CONFIGURED`、`RETRIEVAL_ERROR`、`INTERNAL_ERROR`。 |

```bash
curl -N -X POST localhost:8080/api/v1/agent/chat/stream \
  -H 'Content-Type: application/json' \
  -H 'Accept: text/event-stream' \
  -d '{"message": "ran 是什么意思"}'
# event:evidence
# data:{"intent":"LOOKUP","grounded":true,"evidence":[{"headword":"run","sourceCode":"seed-demo", ...}]}
#
# event:delta
# data:{"text":"（离线 Mock 模式，未调用外部 LLM）根据词典证据：\n"}
#
# event:delta
# data:{"text":"Form resolution: ran is an inflected form of run\n[run] ..."}
#
# event:done
# data:{"intent":"LOOKUP","model":"mock-lexicon","mode":"mock","usage":{"promptTokens":0,"completionTokens":0},"finishReason":"stop"}
```

生造词的流式行为一致：先发 `grounded:false` 的 `evidence`，再发一条
「未收录」的 `delta`，最后 `done` 的 `mode` 为 `no-evidence`，
全程不调用 LLM，和阻塞式接口完全一样。

真实供应商模式向同一 OpenAI 兼容接口发 `stream=true`（带
`stream_options.include_usage`），`LLM_MAX_TOKENS` / 温度配置不变。
思考过程（DeepSeek/GLM 推理模型的 `reasoning_content` delta）在
**服务端丢弃**：不混入回答文本，也不单独发事件。重试（429/5xx，
尊重 `Retry-After`）只发生在首个 delta 之前；之后失败以 `error`
事件结束流，不重放文本。`LLM_TIMEOUT_SECONDS` 是上游分片间的空闲
超时，`LEXICON_STREAM_TIMEOUT_SECONDS`（默认 120）封顶整条流，
客户端断开会在分片间取消上游请求。Mock 模式把模板回答分块流出，
无网络、无密钥，离线也能跑通全流程。

## API 示例

```bash
# Agent 对话（意图路由 + 接地回答 + 证据）
curl -X POST localhost:8080/api/v1/agent/chat \
  -H 'Content-Type: application/json' \
  -H 'X-Api-Key: <your-key>' \
  -d '{"message": "serendipity 是什么意思？用它造个句"}'

# 流式 Agent 对话（SSE：evidence -> delta* -> done；-N 关闭缓冲）
curl -N -X POST localhost:8080/api/v1/agent/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"message": "ran 是什么意思"}'

# 直查词条（不走 LLM，快路径）
curl localhost:8080/api/v1/words/serendipity -H 'X-Api-Key: <your-key>'

# 按释义/例句关键词搜索
curl -X POST localhost:8080/api/v1/words/search \
  -H 'Content-Type: application/json' \
  -d '{"query": "unexpected fortunate discovery", "limit": 5}'
```

## 配置速查

完整清单见 `.env.example`，密钥一律只走环境变量。最常用的几组：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `LLM_MODE` | `auto` | `auto`（有密钥走供应商、无密钥走 Mock）/ `mock` / `openai` |
| `LLM_BASE_URL` / `LLM_MODEL` | `https://api.deepseek.com` / `deepseek-flash` | 生成模型，默认 DeepSeek；备选智谱 GLM、通义千问见上表 |
| `LLM_API_KEY` | 空 | 生成模型密钥；为空时离线 Mock |
| `LLM_MAX_TOKENS` | `2048` | 给思考型模型留足额度，避免正文为空 |
| `LEXICON_DATA_MODE` | `jdbc` | `jdbc`（PostgreSQL）/ `seed`（内存种子，零基础设施） |
| `LEXICON_VECTOR_ENABLED` | `false` | 向量混合检索开关；关 = 纯词法 |
| `EMBEDDING_BASE_URL` / `EMBEDDING_MODEL` | `https://api.siliconflow.cn/v1` / `BAAI/bge-m3` | 向量化默认硅基流动免费 bge-m3 |
| `EMBEDDING_SEND_DIMENSIONS` | `false` | bge-m3 不支持 `dimensions`；切智谱 embedding-3 时改 `true` |
| `EMBEDDING_API_KEY` | 空 | 向量化密钥；为空时向量通道降级为纯词法 |
| `LEXICON_STREAM_TIMEOUT_SECONDS` | `120` | SSE 整条流的时长上限 |
| `LEXICON_API_KEYS` | 空 | `X-Api-Key` 白名单（逗号分隔）；为空为开发模式不校验 |

## 项目结构

```
src/main/java/com/shady/lexicon/
  api/             REST 控制器、DTO、错误处理
  application/     Agent 编排、意图路由、端口（port）
  domain/          词条/义项模型、意图
  infrastructure/  LLM 与 embedding 适配器、JDBC 仓储、分词器、API Key 过滤器
src/main/resources/db/migration/   Flyway 迁移（PostgreSQL + pgvector）
docs/AI-AGENT-DESIGN.md            完整设计文档（中文）
docs/adr/                          架构决策记录（ADR）
scripts/etl/                       词典导入流水线
```

## 测试与 CI

```bash
mvn -B verify                       # 单元测试 + 构建（59 个测试）
python3 scripts/etl/test_etl.py -v  # ETL 脚本测试
```

GitHub Actions（`.github/workflows/ci.yml`）双 job：Java 构建测试与
ETL 测试，每次推送自动跑。测试覆盖查词与词形还原命中、无命中不编造
（计数假 LLM 断言零调用）、Mock/真实模式切换、混合检索融合与降级、
SSE 事件序列与错误路径、embedding 的 dimensions 开关两条路径。

## 设计文档

完整的企业级设计——需求、架构、数据流水线、分词、向量化、混合检索/RAG、
Agent 编排、LLM 接入、API 契约、安全、可观测性、测试与评测、CI/CD、
ADR 与路线图——见 [docs/AI-AGENT-DESIGN.md](docs/AI-AGENT-DESIGN.md)。

## 路线图与遗留项

已完成：种子词典与真实检索、全量 ECDICT 导入实测、pgvector 混合检索
管线、SSE 流式、DeepSeek/智谱/硅基流动真实联调。还差：

- 核心词表真实批量向量化（免费档受限流，估算 1–3 小时），跑完后验证
  HNSW/RRF 真实语义召回并用评测集校准余弦地板与融合权重
- 会话记忆落库、多轮指代消解
- 前端流式页面
- SSE 心跳与断点续传

## 许可证

代码：MIT（请补上你的 LICENSE 文件）。词典数据保留各自许可证，
见 `scripts/etl/README.md` 的对照表。
