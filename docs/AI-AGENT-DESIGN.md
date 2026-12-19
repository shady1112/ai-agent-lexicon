# Lexicon Agent 企业级 AI 词典 Agent 设计文档

> 版本：v0.2（P1 可运行版：种子词典 + 真实检索 + DeepSeek 默认接入） · 技术栈：Java 21 + Spring Boot 3.3 · 数据库：PostgreSQL 16 + pgvector
> 定位：以词典为知识上下文的智能词典 Agent——查词、解释、造句、词形/词源/搭配/近反义词分析。
> 原则：**先检索、后生成**。所有回答必须有词典证据支撑并可引用来源，模型不凭记忆编造释义。

## 目录

1. [需求分析](#1-需求分析)
2. [总体架构](#2-总体架构)
3. [模块划分](#3-模块划分)
4. [词典数据来源、授权与导入流水线（ETL）](#4-词典数据来源授权与导入流水线etl)
5. [数据库选型与建模](#5-数据库选型与建模)
6. [分词与文本处理](#6-分词与文本处理)
7. [向量化与 Embedding](#7-向量化与-embedding)
8. [混合检索与 Rerank（RAG 全流程）](#8-混合检索与-rerankrag-全流程)
9. [Agent 编排](#9-agent-编排)
10. [LLM 接入层](#10-llm-接入层)
11. [API 设计与调用方式](#11-api-设计与调用方式)
12. [缓存策略](#12-缓存策略)
13. [可观测性](#13-可观测性)
14. [安全](#14-安全)
15. [测试与评测](#15-测试与评测)
16. [CI/CD 与部署](#16-cicd-与部署)
17. [ADR 关键决策](#17-adr-关键决策)
18. [分阶段实施路线图](#18-分阶段实施路线图)
19. [附录：创建 AI Agent 的通用流程清单](#19-附录创建-ai-agent-的通用流程清单)

---

## 1. 需求分析

### 1.1 功能需求

| 编号 | 能力 | 说明 | 示例 |
|---|---|---|---|
| F1 | 查词 | 词条、音标（英/美）、词性、释义（英/中）、例句 | `serendipity` |
| F2 | 语境解释 | 结合用户句子解释词义，指出此处取哪个义项 | `What does "bank" mean in "river bank"?` |
| F3 | 造句 | 按难度/场景生成例句，并标注搭配 | `用 resilient 造 3 个商务场景例句` |
| F4 | 词形分析 | 复数、过去式、比较级、派生词、词族 | `children 的原形和词族` |
| F5 | 词源 | 词根词缀、来源语言、演变 | `philosophy 的词源` |
| F6 | 搭配 | 动词/形容词/介词搭配及例句 | `make 的常用搭配` |
| F7 | 近反义词 | 近义辨析（语体、程度、褒贬） | `happy / glad / delighted 区别` |
| F8 | 拼写纠错 | 拼写错误时给出候选词 | `recieve → receive` |
| F9 | 中英互查 | 中文查英文、中文分词后匹配释义 | `“偶然的发现”用英文怎么说` |
| F10 | 多轮对话 | 上下文记忆、追问、指代消解 | `那它的形容词形式呢？` |
| F11 | 流式输出 | SSE 逐字返回，降低感知延迟 | — |
| F12 | 多租户 API | API Key/JWT 鉴权、配额、用量统计 | 企业客户接入 |

### 1.2 非功能需求（NFR）

| 维度 | 目标（企业级基线） |
|---|---|
| 延迟 | 查词直查 P95 < 100ms；Agent 对话首 token P95 < 1.5s；完整回答 P95 < 8s |
| 可用性 | 核心查词接口 99.9%；LLM 故障时降级为「证据摘要模式」，不整体不可用 |
| 准确性 | 释义必须可溯源（引用词条+来源）；无证据时明确说不知道，禁止编造 |
| 扩展性 | 无状态应用层水平扩展；词典数据只读为主，读副本/缓存承压 |
| 成本 | 按租户统计 token 用量；小模型路由简单意图，大模型只处理复杂解释 |
| 安全 | 鉴权、限流、提示注入防护、审计日志、密钥只走环境变量/密钥管理 |
| 合规 | 词典数据授权可追溯（每条记录带 source + licence）；用户数据最小化 |
| 可观测 | 全链路 traceId、结构化日志、指标（延迟/命中率/token/成本）、告警 |

### 1.3 约束与边界

- 词典内容是**版权资产**：牛津等商业词典不得抓取、不得内置；只能通过官方 API 在授权范围内运行时调用（见第 4 节）。
- 默认数据源为开源数据，质量参差，需要清洗与多源融合，冲突时按来源优先级裁决并保留出处。
- LLM 是概率系统：用检索证据 + 护栏 + 评测把幻觉压到可接受范围，而不是假设模型永远正确。

---

## 2. 总体架构

```mermaid
flowchart TB
    subgraph Client["接入层"]
        Web[Web / App]
        B2B[企业 API 客户]
    end
    subgraph Gateway["网关与安全"]
        GW[API Gateway / Ingress<br/>鉴权 · 限流 · 配额 · WAF]
    end
    subgraph App["应用层（Spring Boot 3, 无状态）"]
        API[REST API<br/>chat / lookup / search]
        Agent[Agent 编排<br/>意图路由 · 工具调用 · 记忆]
        Retrieval[混合检索<br/>精确 + BM25 + 向量 + Rerank]
        LLM[LLM 接入层<br/>多模型适配 · SSE · 熔断重试]
    end
    subgraph Data["数据层"]
        PG[(PostgreSQL + pgvector<br/>词条/义项/向量/会话/审计)]
        OS[(OpenSearch<br/>BM25 全文与过滤)]
        Redis[(Redis<br/>缓存/会话/限流计数)]
    end
    subgraph Offline["离线流水线"]
        ETL[词典 ETL<br/>抽取→清洗→融合→向量化→入库]
        Eval[评测集与回归<br/>RAG 指标/人工抽检]
    end
    Web --> GW
    B2B --> GW
    GW --> API --> Agent
    Agent --> Retrieval
    Retrieval --> PG
    Retrieval --> OS
    Agent --> LLM
    Agent --> Redis
    ETL --> PG
    ETL --> OS
    Eval -.-> Agent
```

**架构风格**：单体分层（Modular Monolith）起步，模块边界清晰（api / application / domain / infrastructure），
当流量或团队规模要求时再按模块拆微服务（检索服务、Agent 服务、ETL 服务天然可拆）。
理由：词典场景读多写少、逻辑内聚，过早微服务只会增加运维与联调成本（见 ADR-001）。

**请求主链路（对话）**：
`鉴权/限流 → 意图识别 → 分词与词形还原 → 工具调用（查词/检索） → 证据组装 → LLM 生成（流式） → 引用校验 → 落审计/用量 → 返回`

**降级链路**：LLM 不可用 → 返回结构化词典证据摘要（骨架已实现 offline 模式）；向量检索不可用 → 退化为精确+关键词检索；OpenSearch 不可用 → 退化为 PostgreSQL tsvector。

---

## 3. 模块划分

```
com.shady.lexicon
├── api/                  # REST Controller、DTO、参数校验、全局异常、错误码
├── application/          # 用例编排：Agent 服务、意图路由、端口接口（LlmPort/Repository）
├── domain/               # 领域模型：DictionaryEntry/Sense、Intent、会话
└── infrastructure/
    ├── llm/              # OpenAI 兼容适配器（可扩展多厂商）
    ├── persistence/      # JDBC 仓储（精确/模糊/全文/向量检索）
    ├── text/             # 分词、词形还原、拼写纠错
    └── security/         # API Key 过滤器（生产演进 JWT/OAuth2）
```

| 模块 | 职责 | 关键设计点 |
|---|---|---|
| api | 协议层 | 版本化路径 `/api/v1`、统一错误结构、幂等键、请求校验 |
| application | 编排层 | 依赖端口接口，不依赖具体厂商/数据库实现（六边形架构） |
| domain | 模型层 | 词条/义项为核心聚合；来源与授权是一等公民字段 |
| infrastructure | 适配层 | 可替换：换 LLM 厂商、换检索引擎都不动编排逻辑 |
| scripts/etl | 离线层 | 数据导入独立于在线服务，可重跑、可审计（import_job 表） |

---

## 4. 词典数据来源、授权与导入流水线（ETL）

### 4.1 数据源与授权边界（重要）

| 数据源 | 内容 | 授权 | 使用方式 |
|---|---|---|---|
| Wiktionary（Wiktextract/kaikki.org） | 词条、词性、释义、例句、词形、词源 | CC BY-SA 4.0 | 可商用；须署名，衍生数据同协议共享 |
| Princeton WordNet | 同义词集、上下位、近反义关系 | WordNet License | 可商用；保留版权声明 |
| ECDICT | 英汉释义、音标、词频、考试标签 | MIT | 可商用 |
| 牛津词典（Oxford Dictionaries API） | 权威释义、例句、发音 | **商业授权** | 仅运行时 API 调用（自备 app_id/app_key）；**禁止抓取、禁止落库再分发**（以合同为准） |
| 剑桥/朗文/柯林斯等 | — | 商业授权 | 同上，无授权不用 |

**红线**：不抓取商业词典网站、不把商业词典内容内置进仓库或数据库、不绕过 API 条款缓存超限数据。
每条入库记录必须带 `source_id`，对外展示时可标注来源；CC BY-SA 数据与自有数据在表结构上可区分，避免授权污染。

### 4.2 ETL 流水线

```mermaid
flowchart LR
    A[Extract<br/>下载固定快照<br/>记录URL/日期/校验和] --> B[Normalize<br/>映射到统一模型]
    B --> C[Clean<br/>NFC归一/去空/去重]
    C --> D[Enrich<br/>词形表/词频/中文释义融合]
    D --> E[Embed<br/>义项向量化批处理]
    E --> F[Load<br/>COPY/UPSERT 入库]
    F --> G[Index<br/>HNSW + OpenSearch]
    G --> H[Verify<br/>行数/抽检/检索冒烟]
```

1. **Extract**：下载固定版本快照（Wiktextract 按语言 JSONL、WordNet 数据包、ECDICT CSV），原始文件放 `data/raw/`（不入 Git），记录来源 URL、下载日期、SHA256。
2. **Normalize**：各源 schema 映射到统一模型 `entry(headword, lemma, phonetic, source) + sense(pos, definition_en/zh, example, synonyms...)`。骨架提供 `scripts/etl/wiktextract_import.py` 示例。
3. **Clean**：Unicode NFC 归一、去空白、丢弃空释义、按 `(source, headword, pos, definition)` 去重、过滤明显噪声（过长/含标记语言残留）。
4. **Enrich**：构建 `word_form`（forms→lemma）、合并 ECDICT 中文释义与词频、WordNet 关系写入 `word_relation`、多源同词条按优先级融合展示（权威源优先，但保留各自出处）。
5. **Embed**：以**义项**为单位拼文本 `headword + pos + definition + example` 批量向量化（见第 7 节），断点续跑、失败重试、记录模型与维度版本。
6. **Load**：`COPY` 或批量 UPSERT 入 PostgreSQL；全量导入后**再建** HNSW 索引（先导数后建索引快一个数量级）；增量更新走 UPSERT + 索引自动维护。
7. **Index**：义项同步到 OpenSearch（BM25 + 词性/来源/词频过滤）；小规模可只用 PG tsvector，OpenSearch 为可选增强（ADR-003）。
8. **Verify**：行数对账、随机抽检、固定查询集冒烟（查词命中率、拼写纠错、向量召回），结果写入 `import_job`，全程可复现、可回滚（按 source 批次删除重导）。

### 4.3 数据更新策略

- 开源词典按月/季更新快照，增量 diff 后 UPSERT；向量只重算变更义项。
- 词条下线/纠错走软删除标记 + 审计，避免线上回答引用已撤回内容。
- 每次导入生成数据版本号，回答引用中可追溯到数据版本。

---

## 5. 数据库选型与建模

### 5.1 存储分工

| 存储 | 角色 | 为什么 |
|---|---|---|
| PostgreSQL 16 + pgvector | 主库：词条/义项/词形/关系/租户/会话/审计 + 向量检索 | 事务、JSONB、全文 tsvector、三元组模糊匹配、向量同库，减少系统数量；亿级向量前足够 |
| Redis 7 | 热点词条缓存、会话短期记忆、限流/配额计数、分布式锁 | 读多写少场景的延迟与成本杠杆 |
| OpenSearch 2.x | BM25 全文检索、复杂过滤聚合、多语言分析器 | 大规模或复杂检索时启用；小规模可用 PG tsvector 替代（ADR-003） |
| 对象存储（S3/OSS） | 原始词典快照、导入产物、评测集 | 大文件不进数据库 |

### 5.2 核心表（骨架 Flyway V1 已落地）

| 表 | 说明 | 关键字段/索引 |
|---|---|---|
| `dictionary_source` | 数据源与授权 | `code` 唯一、`licence` 必填 |
| `dictionary_entry` | 词条（按来源） | `(source_id, headword, language)` 唯一；`lemma` trigram GIN 索引支持模糊/纠错 |
| `dictionary_sense` | 义项（检索与向量化单位） | `embedding vector(1536)` + HNSW 余弦索引；`search_tsv` 生成列 + GIN |
| `word_form` | 词形→原形 | `lower(form)` 索引，`ran→run` |
| `word_relation` | 词族/派生/近反义关系 | `(from_lemma, to_lemma, relation)` 唯一 |
| `tenant` | 多租户 | 套餐、配额 |
| `agent_conversation` / `agent_message` | 会话、消息、工具调用、引用、token、延迟 | 审计与评测采样来源 |
| `import_job` | ETL 批次记录 | 可复现、可回滚 |

建模要点：

- **义项是检索单位**，不是词条：一个词多个意思，向量与全文索引都建在义项上，召回后按词条聚合展示。
- **来源一等公民**：同词多源并存，展示层融合，授权与署名可追溯。
- **生成列 tsvector**：释义+例句自动维护全文索引，无需应用层同步。
- **HNSW 参数**：`m=16, ef_construction=64` 为起点；召回率/延迟用评测集调 `ef_search`。
- **迁移管理**：Flyway 版本化 SQL（`V1__init.sql`、`V2__seed_sources.sql`），禁止手工改线上表结构；大表加索引走 `CREATE INDEX CONCURRENTLY` 并单独迁移。
- **连接池**：HikariCP，池大小按实例数×池 ≤ 数据库 `max_connections` 的 70% 规划；读多时加只读副本，查词流量走副本。

### 5.3 容量粗估

英文词条约 50–100 万（Wiktionary 全量含冷门词），义项约 200–400 万；
每义项向量 1536 维 float32 ≈ 6KB，向量数据约 12–24GB，加 HNSW 索引约 1.5–2 倍。
单机 PostgreSQL 可承载；再大则按语言分库或向量独立服务（Milvus/Qdrant）演进（ADR-002）。

---

## 6. 分词与文本处理

分词质量直接决定查词命中与检索召回，分三层处理：

### 6.1 英文处理

| 步骤 | 骨架实现 | 生产方案 |
|---|---|---|
| 规范化 | 小写、去标点 | Unicode NFC、撇号/连字符规则（`don't`、`well-known`） |
| 分词 | 正则切分 + 停用词表 | OpenNLP / Stanford CoreNLP / spaCy（边车服务）做 POS 标注 |
| 词形还原 | 规则式（-ies→y、-ing/-ed/-es/-s） | 词典 `word_form` 表优先（不规则变化），规则兜底；或 WordNet morphy |
| 词干提取 | 不做（易伤语义） | 仅全文检索侧可用 Porter stemmer，查词侧禁用 |
| 拼写纠错 | — | pg_trgm 相似度候选 + 编辑距离 ≤2 + 词频排序；或 SymSpell |
| n-gram | — | 搭配挖掘（PMI/对数似然）、短语词条匹配（`take off` 整体查） |

### 6.2 中文处理

- 分词：HanLP / jieba（Java 侧 HanLP），自定义词典加入英文术语与专名。
- 中文查英文：中文分词 → 释义字段匹配（ECDICT 中文释义）→ 候选英文词条排序。
- 中英混排：先按脚本切分（汉字/拉丁字母段），英文段走英文管线，中文段走中文管线，意图识别在整句层做。

### 6.3 查询理解流水线

```
用户输入 → 语言检测 → 规范化 → 意图识别（规则优先，LLM 兜底分类）
        → 实体抽取（目标词/短语） → 词形还原 → 拼写纠错候选
        → 检索（第 8 节） → 证据组装 → 生成
```

停用词表按意图维护：查词意图下 `mean/explain` 是停用词，但造句意图下目标词抽取规则不同，不能一刀切。

---

## 7. 向量化与 Embedding

| 决策点 | 设计 |
|---|---|
| 向量化单位 | 义项（sense），文本模板：`{headword} ({pos}): {definition_en}. Example: {example_en}` |
| 模型选型 | 多语言模型优先（中英跨语言检索）：如 bge-m3、multilingual-e5，或云厂商 embedding API；维度与模型版本写入配置与数据版本 |
| 维度 | 骨架默认 1536；换模型必须全量重算向量并改表结构迁移，禁止混维 |
| 批处理 | ETL 阶段批量调用（batch 64–256），限速+重试+断点续跑；在线查询只算 query 向量并缓存 |
| 归一化 | 入库前 L2 归一化，余弦距离与内积等价，索引更稳 |
| 成本 | 全量义项一次性成本可控；增量只算变更；query 向量 Redis 缓存（TTL 1 天） |

注意：embedding 模型与 LLM 是两套独立选型；embedding 换模型的影响面是全量数据，LLM 换模型只影响生成质量，评测要分开做。

---

## 8. 混合检索与 Rerank（RAG 全流程）

词典场景是典型的「精确优先」检索：用户查 `serendipity` 时不需要语义联想，需要的就是这个词条。

```mermaid
flowchart TB
    Q[用户问题] --> I[意图+实体抽取]
    I --> E{精确词条命中?}
    E -- 是 --> A[词条+全部义项]
    E -- 否 --> L{词形还原后命中?}
    L -- 是 --> A
    L -- 否 --> H[混合召回]
    H --> BM[BM25/tsvector 关键词]
    H --> VEC[向量语义召回]
    H --> FZ[trigram 模糊/纠错候选]
    BM --> F[RRF 融合排序]
    VEC --> F
    FZ --> F
    F --> R[Rerank 精排<br/>交叉编码器或规则加权]
    R --> A
    A --> G[证据组装<br/>截断/去重/引用编号]
    G --> LLM[LLM 生成<br/>仅依据证据]
```

- **精确通道**：`lower(headword)=?` 或 lemma 命中直接返回，延迟最低、准确率最高，覆盖绝大多数查词流量。
- **关键词通道**：PostgreSQL `tsvector` 或 OpenSearch BM25，适合「用释义反查词」「例句里找搭配」。
- **向量通道**：pgvector HNSW 余弦召回，适合语义相近、中文描述查英文词等模糊需求。
- **融合**：RRF（Reciprocal Rank Fusion）合并多通道排名，避免分数尺度不一致；权重可按意图调整（查词重精确，解释重语义）。
- **Rerank**：Top 30–50 候选送交叉编码器（如 bge-reranker）或 LLM 精排，取 Top 5–8 进上下文；无 rerank 时用词频/来源权威度规则加权。
- **证据组装**：按 token 预算截断（义项优先级：常用义 > 冷门义）、同词条合并、每条证据编号 `[1][2]` 供生成引用；证据为空时明确告知用户并给出纠错候选，**不让模型自由发挥**。
- **引用校验**：生成后校验引用编号存在且对应词条真实，校验失败则降级为证据摘要。

---

## 9. Agent 编排

### 9.1 编排模式选型

| 模式 | 适用 | 本项目 |
|---|---|---|
| 规则路由 + 单轮工具调用 | 意图清晰、工具少 | **默认**：查词/造句/搭配等 90% 流量 |
| ReAct（思考-行动-观察循环） | 多步推理、工具链长 | 复杂问题：近义辨析需查多个词再对比 |
| Plan-and-Execute | 任务可拆解、需并行 | 学习计划生成类长任务（后续版本） |
| 多 Agent 协作 | 角色分工明确 | 暂不需要，避免过度设计 |

骨架实现：`IntentRouter`（规则优先）→ `LexiconAgentService`（抽取目标词→检索→证据组装→生成）。
生产演进：规则未覆盖的意图用小模型分类；工具调用走 LLM Function Calling，工具清单如下。

### 9.2 工具（Function Calling）清单

| 工具 | 参数 | 说明 |
|---|---|---|
| `lookup_word` | word | 精确查词条+义项 |
| `search_dictionary` | query, limit | 混合检索 |
| `get_word_forms` | lemma | 词形与词族 |
| `get_relations` | lemma, type | 近反义/派生/词源关系 |
| `spell_correct` | word | 纠错候选 |
| `translate` | text, direction | 翻译（词典证据+模型） |

工具治理：参数 JSON Schema 校验、超时与重试、结果截断、调用审计（写入 `agent_message.tool_calls`）、
单轮最大工具调用次数（如 ≤5）防死循环、工具结果视为**不可信输入**（防词典内容中的提示注入，见第 14 节）。

### 9.3 记忆

- **短期记忆**：会话内最近 N 轮（Redis，TTL 30 分钟），支持「它的形容词呢」类指代；超长会话做摘要压缩。
- **长期记忆**：用户生词本、学习记录（PostgreSQL，按租户/用户隔离），用于个性化例句难度与复习推荐；须用户授权、可删除。
- 记忆注入上下文时标注来源，模型不得把记忆内容当词典事实引用。

### 9.4 提示词工程

- 系统提示词固定角色与红线：只依据证据、引用词条、无证据说不知道、按用户语言回答、例句难度可控。
- 结构化输出：需要机读时要求 JSON Schema 输出并校验，失败重试一次后降级纯文本。
- 提示词版本化管理（Git + 版本号入审计），变更必须过评测集回归（第 15 节）。
- Few-shot 示例覆盖典型意图与拒答场景（无证据、拼写错误、多义词选义）。

### 9.5 护栏与幻觉控制

1. 证据为空 → 不生成释义，只给纠错候选/澄清问题。
2. 生成引用校验（编号存在、词条匹配）。
3. 敏感内容过滤（输入/输出双向），词典中的粗俗义项按场景标注语体而非删除。
4. 回答长度与格式约束，防止模型跑题成通用聊天。
5. 用户反馈闭环：点踩样本进评测集与数据纠错队列。

---

## 10. LLM 接入层

### 10.1 多模型适配

- 统一端口 `LlmPort`，骨架实现 OpenAI 兼容适配器（`/chat/completions`），可接 OpenAI、Azure OpenAI 兼容端点、DeepSeek、通义千问、本地 vLLM/Ollama 网关。
- 配置走环境变量：`LLM_BASE_URL / LLM_API_KEY / LLM_MODEL`；密钥不入代码、不入 Git。
- **模型路由**：简单意图（查词摘要、造句）走小模型，复杂辨析/长解释走大模型；按租户套餐限制可用模型。
- **降级链**：主模型超时/熔断 → 备用模型 → 证据摘要模式（无 LLM 也能答查词）。

### 10.2 流式输出（SSE）

`POST /api/v1/agent/chat/stream` 返回 `text/event-stream`：先推 `evidence` 事件（引用词条），再逐 token 推 `delta`，最后 `done` 事件带用量。
前端可先渲染词条卡片再流式补解释，感知延迟最低。骨架为同步接口，SSE 为生产必备演进项（Spring MVC `SseEmitter` 或 WebFlux）。

### 10.3 可靠性与成本

| 机制 | 设计 |
|---|---|
| 超时 | 连接 5s、首 token 10s、总时长 60s（可配） |
| 重试 | 仅幂等请求重试，指数退避+抖动，最多 2–3 次（Resilience4j） |
| 熔断 | 滑动窗口失败率 >50% 打开 30s，半开探测恢复 |
| 限流 | 网关层按租户 QPS + token/分钟双限；应用层信号量限并发 |
| 成本控制 | 上下文截断、证据去重、小模型路由、相同问题缓存（见第 12 节）、用量落库对账 |
| 温度 | 词典问答低温度（0–0.3）保准确；造句可 0.7 |

---

## 11. API 设计与调用方式

### 11.1 接口清单

| 方法 | 路径 | 说明 | 鉴权 |
|---|---|---|---|
| POST | `/api/v1/agent/chat` | Agent 对话（意图路由+检索+生成） | API Key/JWT |
| POST | `/api/v1/agent/chat/stream` | 流式对话（SSE，生产演进） | API Key/JWT |
| GET | `/api/v1/words/{word}` | 直查词条（无 LLM 快路径） | API Key/JWT |
| POST | `/api/v1/words/search` | 关键词/混合检索 | API Key/JWT |
| GET | `/api/v1/words/{word}/forms` | 词形与词族（演进） | API Key/JWT |
| GET | `/actuator/health` | 健康检查 | 无（仅内网/探针） |

### 11.2 请求/响应示例

```bash
curl -X POST https://api.example.com/api/v1/agent/chat \
  -H 'Content-Type: application/json' \
  -H 'X-Api-Key: <your-api-key>' \
  -H 'X-Tenant-Id: <tenant-id>' \
  -H 'Idempotency-Key: 9f1c2e...' \
  -d '{"message": "serendipity 是什么意思？用它造个句", "conversationId": null}'
```

```json
{
  "intent": "EXAMPLE",
  "answer": "serendipity 指「意外发现珍奇事物的运气」[serendipity]。例句：...",
  "model": "gpt-4o-mini",
  "evidence": [
    {
      "headword": "serendipity",
      "lemma": "serendipity",
      "phoneticUk": "ˌserənˈdɪpəti",
      "sourceCode": "wiktextract",
      "senses": [
        {"partOfSpeech": "noun",
         "definitionEn": "the fact of finding interesting or valuable things by chance",
         "definitionZh": "意外发现珍奇事物的运气",
         "exampleEn": "Meeting her was pure serendipity.",
         "synonyms": [], "antonyms": [], "collocations": []}
      ]
    }
  ]
}
```

```bash
# 直查（无 LLM）
curl https://api.example.com/api/v1/words/serendipity -H 'X-Api-Key: <your-api-key>'

# 检索
curl -X POST https://api.example.com/api/v1/words/search \
  -H 'Content-Type: application/json' -H 'X-Api-Key: <your-api-key>' \
  -d '{"query": "unexpected fortunate discovery", "limit": 5}'
```

### 11.3 鉴权、多租户与幂等

- **服务间调用**：`X-Api-Key`（骨架已实现过滤器；生产密钥哈希存储、可轮换、按租户发）。
- **终端用户**：JWT/OAuth2（Spring Security 资源服务器），租户 ID 只从 token 声明取，**禁止信任客户端自报租户**（骨架的 `X-Tenant-Id` 仅为开发期占位）。
- **多租户隔离**：会话/生词/用量数据带 `tenant_id` 并在仓储层强制过滤；词典数据为共享只读。
- **幂等**：写接口支持 `Idempotency-Key`，Redis 记录 24 小时，重复请求返回首次结果（防重试重复扣费）。
- **限流与配额**：按租户 QPS、日 token 配额双维度，超限返回 429 + `Retry-After`。

### 11.4 错误码

统一结构：`{"code": "...", "message": "...", "traceId": "..."}`

| HTTP | code | 场景 |
|---|---|---|
| 400 | VALIDATION_ERROR | 参数校验失败 |
| 401 | UNAUTHORIZED | 缺失/无效 API Key 或 JWT |
| 403 | FORBIDDEN | 租户无权限/套餐不含该模型 |
| 404 | NOT_FOUND | 词条不存在（附纠错候选） |
| 429 | RATE_LIMITED | 超 QPS 或配额 |
| 502 | LLM_UPSTREAM_ERROR | 模型厂商故障（已降级仍失败） |
| 503 | SERVICE_DEGRADED | 熔断打开，返回证据摘要模式标记 |
| 500 | INTERNAL_ERROR | 未预期错误（不泄露堆栈） |

---

## 12. 缓存策略

| 层 | 内容 | TTL | 失效 |
|---|---|---|---|
| Redis | 热点词条直查结果 | 1 天 | 数据版本变更时按版本键自然失效 |
| Redis | query embedding | 1 天 | 模型版本入键 |
| Redis | 相同问题完整回答（仅无个性化场景） | 1 小时 | 提示词/数据版本入键 |
| Redis | 会话短期记忆 | 30 分钟 | 会话结束主动删 |
| 本地（Caffeine） | 停用词、意图规则、配置 | 进程内 | 配置中心推送 |
| HTTP | 直查接口 `Cache-Control` + ETag | 1 小时 | — |

缓存键必须包含**数据版本 + 模型版本 + 提示词版本**，任何一环升级都不会读到旧答案。
注意：带用户记忆/个性化的回答禁止跨用户缓存。

---

## 13. 可观测性

- **日志**：结构化 JSON 日志，必带 `traceId / tenantId / intent / model / latencyMs / tokenUsage`；禁止打印密钥与完整用户隐私内容（脱敏或采样）。
- **指标**（Micrometer + Prometheus）：请求量/延迟分位/错误率、意图分布、检索通道命中率、证据为空率、LLM 首 token 延迟、token 消耗与成本（按租户/模型）、缓存命中率、熔断状态。
- **链路追踪**：OpenTelemetry，跨度覆盖 意图→检索→rerank→LLM→落库，慢请求可定位到段。
- **告警**：错误率、P95 延迟、证据为空率突增、LLM 成本突增、ETL 失败。
- **审计**：`agent_message` 落问题、意图、工具调用、引用、模型与用量，支撑对账、投诉溯源与评测采样；保留周期按合规要求（如 180 天）。

---

## 14. 安全

| 威胁 | 对策 |
|---|---|
| 提示注入（用户输入） | 系统提示词隔离、输入长度限制、意图白名单、工具参数校验；用户内容只作数据不作指令 |
| 提示注入（词典/工具结果） | 证据文本标注为引用数据、过滤指令式文本、生成后引用校验 |
| 越权访问 | 鉴权后租户上下文强制注入仓储层；接口级权限校验；防 IDOR |
| 密钥泄露 | 密钥只走环境变量/密钥管理服务；Git 扫描（gitleaks）；日志脱敏 |
| 滥用与刷量 | 限流、配额、验证码（C 端）、异常用量告警与封禁 |
| 数据合规 | 用户数据最小化、可删除；词典授权署名；跨境调用 LLM 时评估数据出境合规，必要时选国内/私有化模型 |
| 供应链 | 依赖漏洞扫描（Dependabot/OWASP）、镜像扫描、SBOM |

---

## 15. 测试与评测

### 15.1 工程测试

| 层 | 内容 | 工具 |
|---|---|---|
| 单元 | 分词、词形还原、意图路由、证据组装、提示词拼装 | JUnit 5（骨架已含示例） |
| 集成 | 仓储检索（精确/模糊/全文/向量）、Flyway 迁移、API 契约 | Testcontainers（PostgreSQL+pgvector、Redis） |
| 契约 | LLM 适配器对厂商沙箱/录制回放 | WireMock |
| 性能 | 查词与对话压测、连接池与 HNSW 参数调优 | k6/JMeter |
| CI 门禁 | 编译+单测+集成+覆盖率（核心模块 ≥80%） | GitHub Actions |

### 15.2 RAG / Agent 评测（与工程测试同等重要）

- **评测集**：按意图分层抽样 500–2000 条（查词、多义选义、造句、辨析、纠错、无证据拒答），人工标注期望词条与要点；线上点踩样本持续回流。
- **检索指标**：Recall@5、MRR、证据为空率、纠错候选命中率。
- **生成指标**：忠实度（回答是否被证据支撑，LLM-as-judge + 人工抽检）、引用正确率、拒答正确率、格式合规率。
- **回归门禁**：提示词、模型、embedding、检索权重任一变更，必须跑评测集，核心指标不退化才可上线；结果留档可比对。
- **线上监控**：证据为空率、点踩率、追问率作为质量代理指标，突增告警。

---

## 16. CI/CD 与部署

### 16.1 本地开发

```bash
cp .env.example .env
docker compose up -d postgres redis opensearch
mvn spring-boot:run        # Flyway 自动建表
curl localhost:8080/actuator/health
```

### 16.2 CI（GitHub Actions，骨架已含）

`push/PR → setup-java 21 → mvn verify（单测+集成）→ 覆盖率/漏洞扫描 → 构建镜像 → 推镜像仓库`

### 16.3 生产部署（K8s 要点）

- 无状态 Deployment，多副本 + HPA（CPU/并发）；就绪探针 `/actuator/health/readiness`，存活探针 `/liveness`。
- 配置与密钥：ConfigMap + Secret（或外部密钥管理），环境隔离 dev/staging/prod。
- 数据库：托管 PostgreSQL（主+只读副本）、自动备份与 PITR；Flyway 迁移在发布流水线中单点执行。
- 发布：滚动/蓝绿发布，提示词与模型配置可独立灰度（按租户百分比）。
- 成本：LLM 调用是主要变动成本，预算告警按日/租户设置。

---

## 17. ADR 关键决策

> 完整 ADR 见 `docs/adr/`，此处为索引与摘要。

| 编号 | 决策 | 备选 | 权衡摘要 |
|---|---|---|---|
| ADR-001 | 模块化单体起步 | 微服务 | 逻辑内聚、读多写少；先保交付速度，边界清晰可后拆 |
| ADR-002 | PostgreSQL+pgvector 一体化 | 独立向量库 Milvus/Qdrant | 亿级向量前运维最简、事务一致；超限再拆 |
| ADR-003 | OpenSearch 可选，PG tsvector 兜底 | 强依赖 ES/OS | 小规模少一个系统；复杂检索再启用 |
| ADR-004 | 开源词典默认 + 牛津 API 可选适配 | 抓取/内置商业词典 | 合规红线；授权可追溯，质量靠多源融合 |
| ADR-005 | 规则路由优先 + LLM 兜底 | 全 LLM Agent 自主规划 | 成本、延迟、可控性优先；复杂问题才上 ReAct |
| ADR-006 | OpenAI 兼容协议适配 LLM | 绑定单一厂商 SDK | 可切换厂商/私有化，防锁定与涨价风险 |
| ADR-007 | 义项为检索与向量化单位 | 词条为单位 | 多义词召回精度；代价是数据量与组装逻辑更复杂 |
| ADR-008 | Embedding 供应商与 1024 维（阶段 2，2026-12-19 修订默认供应商） | DeepSeek 向量化（无此 API）/2048 维 | 默认硅基流动 BAAI/bge-m3（免费档、原生 1024、不发 dimensions），智谱 embedding-3/本地 bge-m3 备选；HNSW 2000 维上限与存储成本决定 1024 |

---

## 18. 分阶段实施路线图

| 阶段 | 目标 | 交付物 |
|---|---|---|
| P0 骨架（本仓库） | 可运行的企业级骨架 | 设计文档、建表迁移、查词/搜索/对话接口、离线降级、Docker Compose、CI |
| P1 数据落地 | 真实词典数据跑通 | Wiktextract+ECDICT 导入、词形表、精确/模糊/全文检索、纠错候选 |
| P2 RAG 增强 | 语义检索与精排 | embedding 批处理、pgvector 召回、RRF 融合、rerank、引用校验 |
| P3 Agent 增强 | 工具调用与记忆 | Function Calling 工具集、会话记忆、SSE 流式、模型路由 |
| P4 企业化 | 多租户与运营 | JWT、配额计费、用量报表、审计、评测门禁、灰度发布 |
| P5 体验与增长 | 学习场景 | 生词本、复习算法、难度分级例句、发音（TTS/音频源授权评估） |

每阶段验收以评测集指标 + 延迟/成本预算为准，不以「功能演示」为准。

---

## 19. 附录：创建 AI Agent 的通用流程清单

把本项目的方法抽象成通用流程，做任何企业级 Agent 都可套用：

1. **定场景与边界**：用户是谁、解决什么、什么不做（拒答边界）、成功指标。
2. **备知识**：数据源清单 + 授权核查 → ETL 清洗 → 结构化建模 → 向量化 → 索引。
3. **定检索**：精确/关键词/向量多通道 + 融合 + rerank；先保证「找得到证据」。
4. **编排 Agent**：意图路由 → 工具清单（Function Calling）→ 记忆 → 提示词 → 护栏。
5. **接模型**：统一适配层、多模型路由、流式、超时/重试/熔断、成本计量。
6. **出 API**：版本化接口、鉴权、多租户、限流配额、幂等、错误码、调用示例。
7. **保质量**：评测集 + 检索/生成指标 + 变更回归门禁 + 线上反馈闭环。
8. **上线运维**：CI/CD、容器/K8s、可观测性、审计、备份与降级预案。
9. **持续迭代**：按评测与线上指标排优先级，提示词/模型/数据版本全程可追溯。


---

## 附录：LLM 供应商配置（2026-12-18 核实）

无 API key 时默认 `LLM_MODE=auto` 自动启用离线 `MockLlmClient`，主流程
（意图路由→检索→模板化生成→证据返回）可完整跑通；`LLM_MODE=mock/openai`
可强制指定。真实供应商均为 OpenAI 兼容接口，只改环境变量
`LLM_BASE_URL/LLM_API_KEY/LLM_MODEL`，密钥禁止入库/入仓。

| 供应商 | Base URL | 示例模型 | 注册与费用（以官方控制台为准） |
|---|---|---|---|
| 智谱 GLM（BigModel） | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.7-flash` | 国内手机号注册；Flash 系列为免费模型，有并发/速率限制 |
| 阿里云百炼（通义千问） | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` | 阿里云账号开通百炼；新人免费额度约每模型 100 万 tokens、90 天（华北2）；额度后按量付费需实名 |
| DeepSeek | `https://api.deepseek.com` | `deepseek-flash` | 平台注册后预充值（支付宝/微信等）；旧名 `deepseek-chat` 已于 2026-07 停用 |

推荐顺序：先用智谱免费 Flash 跑通联调（零成本），质量/并发不够再切
百炼免费额度或 DeepSeek 预充值。账号须由使用人本人注册，key 通过安全
通道交付，禁止发在聊天或提交到仓库。

实测记录（2026-12-18，智谱 `glm-4.7-flash` 真实调用）：key 有效、接口
返回 200。该模型默认带思考过程，`max_tokens` 设太小时额度全被思考占
用、正文为空。因此适配器默认 `LLM_MAX_TOKENS=2048`（含思考额度，可
调，上限钳制 8192），且正文为空时抛带 `finish_reason` 与调参提示的
异常，不再静默返回空答案。免费模型第二次调用即遇 429 限流（访问量
过大）：熔断+重试只能吸收瞬时限流，持续限流需付费档或第二供应商
兜底，生产环境不要把免费档当唯一通道。

---

## 20. P1 可运行版落地记录（2026-12-18）

- **种子数据**：`data/seed/seed-entries.jsonl` 62 条项目自著示例词条（MIT，含音标/中英释义/例句/近反义/搭配/词形），Flyway `V3__seed_entries.sql` 自动入库；`scripts/etl/generate_seed_migration.py` 可复现生成迁移。无数据库时 `LEXICON_DATA_MODE=seed` + `SPRING_FLYWAY_ENABLED=false` 走内存种子仓储，零基础设施可演示。
- **全量导入路径**：`scripts/etl/ecdict_import.py` 下载并规范化 ECDICT（MIT，约 77 万行，含 exchange 词形字段），`scripts/etl/load_jsonl.py` 生成幂等 SQL 并记录 `import_job`；Wiktextract 路径保留。每条记录保留 source/licence，牛津内容不内置。
- **检索与护栏**：精确查词 → 词形还原（word_form 表/种子词形 + 规则分词器，running→run）→ 全文/关键词检索；回答引用证据与来源。无命中时直接回答「未收录」且不调用 LLM，杜绝编造义项并节省成本。
- **LLM 接入**：默认 DeepSeek（`https://api.deepseek.com`，`deepseek-flash`，2026-12-18 联调约 1.5 秒返回），智谱 GLM 免费 Flash 作备选（曾 429 限流）。密钥只走 `LLM_API_KEY` 环境变量；`LLM_MAX_TOKENS` 默认 2048 覆盖思考 token；适配器内实现超时、429/5xx 指数退避重试（尊重 Retry-After）——注意该 Bean 以 `new` 方式创建，注解式重试不会生效，故重试逻辑写在适配器内部。
- **下一步**：全量 ECDICT 导入后的检索质量评测、Embedding 向量化与 pgvector 混合检索、SSE 流式输出、会话记忆落库。

## 21. 阶段 1 落地记录：ECDICT 全量导入（2026-12-18）

- **数据源**：ECDICT（MIT，许可证已核对上游 `LICENSE` 原文），`ecdict.csv` 自 GitHub master 下载：66,009,548 字节、770,611 行，SHA-256 `d1ecbdf9ee2b920afb6f430ca6b6bb9f559588cf0dff86e04bd255f9390843cc`。原始与规范化数据只落本地 `data/raw/`、`data/processed/`（gitignore），绝不入 Git、绝不进 Flyway 迁移；仓内仅保留 50 条 MIT 样例（`data/sample/`，供 CI 真实导入验证）。
- **规范化要点（全量实测发现）**：上游 `pos` 列全空，词性改从释义行首前缀解析（`n.`/`vt.`/WordNet 式 `v ...`），中英释义按词性合并为义项；79% 词条无英文释义，`definition_en` 改为可空（Flyway `V4`）且绝不用中文回填（防污染英文全文索引）；441,511 条领域释义（`[医]`/`[计]`/`[网络]` 等）保留为带 `register` 的尾部义项，其中 397,108 个词条只有领域释义（多为专名/术语），带 COCA 词频排名的核心词表为 42,231 条；`exchange` 解析出 59,810 组 (词形, lemma)，56,409 个词条带 lemma 覆盖（ran→run、children→child）。
- **导入方案**：`ecdict_import.py`（--limit/--batch-size/--resume/--dry-run/--words/--expected-sha256，checkpoint 文件含 CSV 校验和，resume 先截断缓冲尾巴防重复）→ `load_jsonl.py` 生成 COPY staging + 分批 UPSERT（默认 20,000/批、39 批，每批更新 `import_job.detail.checkpoint_batch`，--resume-from-batch 断点续传；词条 ON CONFLICT DO UPDATE、义项以 (词性, md5 中英释义) 防重、词形 ON CONFLICT DO NOTHING，全程幂等）。`V4` 迁移补齐索引：lower(lemma)、lower(word_form.lemma)、中文释义 trigram、义项防重表达式索引、import_job 查询索引，`search_tsv` 重建为英文 FTS + 中文 simple 配置拼接。
- **实测结果**（本地 PostgreSQL 16 + pgvector，真实全量导入，非脚本模拟）：规范化 27 秒（274 MB JSONL）→ 生成 staging 22 秒（约 115 MB TSV）→ 入库约 2–3 分钟（中途因临时盘写满中断，靠 checkpoint 从第 3 批续传成功，顺带实证续传路径）；落库 770,611 词条、866,510 义项（英文释义 198,155 / 中文释义 818,544 / 领域义项 438,155）、59,810 词形，库体积约 747 MB（含索引与 62 条种子）；全量幂等重跑约 50 秒、行数零变化。
- **检索抽查（真实查询）**：精确查词 run/bank/light/set 多义词性义项齐全；词形 ran→run、children→child、running→run、better→good；生造词 flibbertyzx 无命中（走未收录护栏，不调 LLM）；英文 FTS `unexpected fortunate discovery` 命中 serendipity/serendipitous；中文子串「偶然发现」经 trigram 索引命中。EXPLAIN 实测：精确查词/词形走索引约 0.05–0.2 ms，FTS 约 5 ms，中文 trigram 约 1 ms。
- **验证边界**：本机无 Java/Maven/Docker，Java 侧靠 CI（新增 `etl` job：pgvector 服务容器 + 迁移 + 50 条样例双跑导入 + 计数/词形/FTS/未收录断言）；全量导入在本机临时 PostgreSQL 实测，生产环境（docker compose 的 pgvector 镜像）命令相同。已知数据质量遗留：上游英文释义偶有截断（如 run 只有名词义项）、领域义项占比高，后续检索排序应按词频/来源加权（阶段 2 混合检索处理）。

## 22. 阶段 2 落地记录：向量混合检索（pgvector，2026-12-18）

- **供应商核实（官方文档为准）**：智谱提供 `embedding-3`（OpenAI 兼容 `POST /embeddings`，`https://open.bigmodel.cn/api/paas/v4`，`dimensions` 可选 256/512/1024/2048 默认 2048，单批 ≤64 条，刊例价约 ¥0.5/百万 tokens，以官方控制台为准）；**DeepSeek 无 embedding API**（官方文档仅 chat 模型 deepseek-flash/deepseek-v4-pro），生成与向量化拆为两个供应商。本地模型（Ollama + bge-m3，1024 维）走同一 OpenAI 兼容适配器，零 API 成本。
- **可插拔适配器与降级**：`EmbeddingPort` 三实现——供应商适配器（429/5xx 退避重试、响应维度校验、密钥只走 `EMBEDDING_API_KEY`）、哈希演示客户端（词袋特征哈希，**明确非语义**：同义词无共享词得分 ~0，仅证明管线）、Disabled（关闭/无 key 时降级纯词法，不报错）。`LEXICON_VECTOR_ENABLED` 默认关，关时行为与阶段 1 完全一致；`EMBEDDING_MODE=auto` 无 key 降级词法，绝不静默以哈希冒充语义。向量调用运行时失败同样降级词法并记日志，不拖垮对话。
- **存储（Flyway V5，无数据）**：独立 `sense_embedding(sense_id, model, dimension, embedding vector(1024), content_hash)` + HNSW 余弦索引 + `embedding_job` 批处理台账。选 1024 维：pgvector HNSW 对 `vector` 上限 2000 维（2048 需 halfvec），且与 bge-m3 一致可互换；维度变更 = 迁移改列类型 + 全量重嵌（V5 注释含步骤），应用侧维度/模型不匹配时返回空向量通道而非 SQL 错误。V1 的 `dictionary_sense.embedding vector(1536)` 保留兼容、不再读写。单部署单活跃模型是支持形态（多模型长期并存应改每模型部分 HNSW 索引）。
- **混合召回**：精确→词形优先（顺手修 lemma 优先：直查接口 ran/children 不再返回自身薄义项，改返回 run/child 富义项；JDBC 精确查词只匹配 headword，不再以 lemma 列误配 ran/running，多来源同词条取义项最富者）；无精确命中时词法通道（英文 FTS ts_rank + 中文释义 trigram 子串）与向量通道（pgvector 余弦，`hnsw.ef_search` 可配默认 100）并行召回，加权 RRF（k=60，权重可配）融合重排；证据保留来源引用。向量命中设余弦地板（供应商默认 0.45、哈希 0.50，`LEXICON_VECTOR_MIN_SCORE` 可配）：地板以下不算证据，未知词仍走「未收录」且不调用 LLM——最近邻对任何查询都存在，地板是护栏的一部分，上线前须以评测集校准。查询向量化前剥离「是什么意思」等问句套话。
- **全量向量化脚本** `scripts/etl/embed_senses.py`（标准库 + psql，与阶段 1 同风格）：sense-id 游标分批（默认 2000/批、API 32 条/请求）、COPY staging UPSERT、content_hash 跳过实现幂等/断点续传（中断或词典重导入后只嵌缺失/变更义项）、`--core-only` 核心词表优先、`--rebuild-index` 批量期摘 HNSW 后重建、`--dry-run` 只扫描估算不写库不调 API、哈希模式与 Java 侧同规格（跨语言夹具测试锁定）。向量数据绝不入 Git、绝不进 Flyway。
- **成本实测估算**（本地全量库 dry-run 扫描 866,572 义项，token 启发式英文词×1.3+中文字符×0.7，±30%）：全量约 12.46M tokens，embedding-3 刊例价约 **¥6.2**；核心词表 66,952 义项约 1.60M tokens、约 **¥0.8**。真约束是请求数（32/请求约 2.7 万次，耗时取决于供应商限流）与存储：实测 1 万条向量 HNSW 索引 78MB，稠密向量外推全量约 3.5GB 表 + 6.8GB 索引、核心词表约 0.8GB——故核心优先、按召回评测扩量。
- **本地验证（真实 PG，非模拟）**：临时 PostgreSQL 16 + pgvector 全量库应用 V5；dry-run 全量/核心估算如上；哈希向量写入 1 万条（COPY 路径后 2000 条强制重嵌 6.4 秒、8000 条新增+索引重建 19.6 秒）、重跑全部跳过（幂等）；精确扫描「意外发现美好事物」最近邻为 seed serendipity（余弦 0.565），HNSW 索引扫描走 `idx_sense_embedding_hnsw` 约 8ms。**重要边界**：稀疏哈希向量上 HNSW 近似召回差（ef_search=200 仍漏检精确第一名）、生造词伪余弦可达约 0.33，再次证明哈希仅演示管线；CI `etl` job 因此以精确扫描断言向量正确性（种子+样例 184 义项双跑、第二跑零嵌入、最近邻 serendipity >0.5），不测 ANN 召回。Java 侧无本地 JDK/Maven，靠 CI `build` job 单测（RRF 融合、分数地板、降级、开关、哈希夹具、适配器解析、lemma 优先）。真实供应商 embedding 调用本阶段未执行（无必要消耗额度；适配器以解析/配置单测 + 脚本同协议路径覆盖，首次真实跑批前先 `--dry-run` 再 `--core-only` 小步验证）。
- **遗留**：真实向量尚未批量生成（2026-12-19 默认供应商已切硅基流动 bge-m3 并探针联调成功，见 ADR-008 修订；注入 key 后跑 `--core-only` 起步，免费档限流下核心词表估算 1–3 小时）；分数地板/RRF 权重待评测集校准（描述性查询 recall@k、未知词误报率、HNSW recall@k 对精确扫描）；全量向量存储约 10GB 级，扩量前确认磁盘；阶段 3 SSE 未做（按计划顺序）。

## 23. 阶段 3 落地记录：SSE 流式输出（2026-12-18）

- **接口**：新增 `POST /api/v1/agent/chat/stream`（与非流式 `/api/v1/agent/chat` 同请求体、同检索链精确→词形优先→词法+向量混合、同护栏；非流式接口保持兼容不变），响应 `text/event-stream`，带 `Cache-Control: no-cache` 与 `X-Accel-Buffering: no` 防代理缓冲。事件序固定：成功 `evidence → delta* → done`；流打开后供应商失败 `evidence → delta* → error`（不再发 done、已发 delta 不重放）；检索在 evidence 前失败只发 `error`；校验/鉴权失败发生在流打开前，保持原 JSON 错误形状。字段：`evidence{intent,grounded,evidence[]}`（先发证据便于前端先渲染引用；`grounded=false`+空数组=未收录）、`delta{text}`（拼接即全文）、`done{intent,model,mode,usage{promptTokens,completionTokens},finishReason}`（`mode` ∈ provider/mock/offline/no-evidence，usage 为供应商回报、供应商不回报时为 0 不估算）、`error{code,message,retryable}`（稳定错误码：`LLM_RATE_LIMITED`/`LLM_UPSTREAM_ERROR`/`LLM_TIMEOUT`/`LLM_AUTH_FAILED`/`LLM_UPSTREAM_REJECTED`/`LLM_EMPTY_CONTENT`/`LLM_NOT_CONFIGURED`/`RETRIEVAL_ERROR`/`INTERNAL_ERROR`）。README 含 `curl -N` 示例与事件样例。
- **护栏不变**：无命中同样流式返回未收录（空 evidence → 未收录 delta → done `mode=no-evidence`），且不调用 LLM，有单测以计数型 LlmPort 断言调用次数为 0；离线 stub（未配置供应商）流式输出证据摘要，`mode=offline`。
- **端口设计**：`LlmPort.chatStream` 给默认实现（阻塞调用后分块、块间查取消），既有实现零改动兼容；`MockLlmClient` 覆盖为分块输出（拼接与阻塞答案逐字相等，单测断言），无人工延迟；真实适配器覆盖为 OpenAI 兼容 `stream=true` + `stream_options.include_usage=true`，复用 `LLM_MAX_TOKENS`（默认 2048 覆盖思考 token）/temperature/超时/重试配置。执行在虚拟线程上（Java 21），不占 Tomcat 请求线程。
- **增量解析**：行式解析供应商 SSE，处理注释/keepalive 行、多行 `data:`（按 SSE 规范以换行拼接）、任意传输分包（半包）、末尾 usage chunk、流内 `error` 对象、`[DONE]` 终止与无尾空行直接关流。**思考与正文分离**：`reasoning_content`/`reasoning` 增量在服务端直接丢弃，不当正文发、也不设独立事件（避免把思考链暴露给客户端；如未来要调试事件须显式开关且默认关）。只有思考无正文时抛 `LLM_EMPTY_CONTENT` 并提示调大 `LLM_MAX_TOKENS`，与阻塞路径空正文护栏一致，不静默返回空答案。
- **可靠性语义**：429/5xx/IO 重试（指数退避、尊重 Retry-After）只在首个 delta 发出前进行——半截答案重放会重复文本；首个 delta 后失败以 `error` 事件收尾，`retryable` 告知客户端可否稍后重试。`LLM_TIMEOUT_SECONDS` 为上游 chunk 间空闲超时（读超时），`LEXICON_STREAM_TIMEOUT_SECONDS`（默认 120）为整条流的 emitter 生命周期上限。客户端断开经 emitter 回调/发送失败置取消标志，服务层与适配器在 chunk 间检查并关闭上游响应流 + disconnect 取消上游请求，断开后不再发 done/error；阻塞在上游读上的极端情况由空闲超时兜底。
- **测试覆盖**：服务层事件序列（Mock 命中 evidence→多 delta→done、无命中不调 LLM、供应商失败 evidence→delta→error 无 done、客户端取消静默停止、离线 stub）；适配器解析（思考分离+usage+finish_reason、多行 data+keepalive+3 字节滴漏半包、仅思考报错、流内 error、取消停解析、请求体 stream 标志与共享配置、状态码→错误码映射）；Mock 分块拼接等价；MockMvc 端到端 SSE（命中与未收录的事件序、`grounded`/`mode` 字段、`text/event-stream` 内容类型）。CI 双 job（build 单测 + etl）验证。
- **验证边界**：本机无 JDK/Maven/Docker，Java 侧靠 CI `build` job；真实供应商流式调用本阶段未执行（不消耗额度，解析逻辑以构造的 DeepSeek/GLM 形态 SSE 夹具覆盖，含 reasoning_content 与 usage chunk；首次真实联调建议小请求核对供应商是否回报 usage、思考增量字段名与 429 行为）。遗留：无心跳事件（长思考期间连接可能被中间代理掐断，后续可加 SSE comment 心跳）、无断点续传/事件 id（重连即新请求）、usage 为 0 时成本计量需靠供应商账单对账、前端 EventSource 不支持 POST 需 fetch 流式读取（README 以 curl 为准）。
