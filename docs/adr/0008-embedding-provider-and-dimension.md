# ADR-008 Embedding 供应商与向量维度（阶段 2）

## 状态
已接受（2026-12-18，阶段 2 向量混合检索落地时）

## 背景
阶段 1 的词法检索（精确/词形/FTS/trigram）对描述性查询（「意外发现美好事物的运气叫什么」）无能为力，需要义项级语义召回。生成侧默认 DeepSeek，但其官方 API 文档只有 chat 模型（deepseek-flash / deepseek-v4-pro），**没有 embedding 端点**（2026-12-18 核实），生成与向量化必须拆成两个供应商。候选：智谱 embedding-3（国内注册、OpenAI 兼容、已有 GLM key 体系）、本地模型（bge-m3 等）、哈希/词袋向量（仅演示）。

## 决策
- **可插拔 `EmbeddingPort`**：`OpenAiCompatibleEmbeddingAdapter`（任意 OpenAI 兼容 `/embeddings`，默认智谱 embedding-3，本地模型服务器如 Ollama+bge-m3 走同一适配器）、`HashEmbeddingClient`（离线演示，明确非语义）、`DisabledEmbeddingClient`（关闭/未配置时降级纯词法，不报错）。密钥只走 `EMBEDDING_API_KEY` 环境变量。
- **默认关闭**：`LEXICON_VECTOR_ENABLED=false` 时行为与阶段 1 完全一致；`EMBEDDING_MODE=auto` 无 key 时降级词法，绝不静默用哈希向量冒充语义模型。
- **维度 1024**：embedding-3 支持 dimensions 256/512/1024/2048（默认 2048），但 pgvector HNSW 对 `vector` 类型上限 2000 维，2048 无法建 HNSW（需 halfvec）；1024 是精度/存储平衡点且与 bge-m3 一致，供应商与本地可互换。维度写死在列类型里，变更 = 迁移 + 全量重嵌（V5 注释给出步骤），应用侧维度不匹配时降级而非报错。
- **独立 `sense_embedding` 表**（Flyway V5）而非复用 V1 的 `dictionary_sense.embedding vector(1536)`：按 (sense_id, model) 存向量 + content_hash，模型升级是新增行集、重跑靠 hash 跳过实现幂等/断点续传。旧列保留兼容、不再读写。
- **融合用加权 RRF**（k=60），词法与向量分数不可比，不做归一化硬凑；向量命中设余弦地板（供应商 0.45 / 哈希 0.50，可配），地板以下不算证据，保住「无命中不调用 LLM」护栏。
- **核心词表优先向量化**：全量 866,510 义项 API 成本仅约 ¥6.2（~12.5M tokens × ¥0.5/M，估算 ±30%），但稠密向量存储外推约 3.5GB 表 + 6.8GB HNSW；核心词表 66,952 义项约 ¥0.8 / 0.8GB，先覆盖高频词，召回评测证明需要再扩全量。

## 备选
- 2048 维 + halfvec HNSW：精度上限更高，但存储翻倍且多一层类型复杂度，当前语料规模不值得。
- 独立向量库（Milvus/Qdrant）：见 ADR-002，百万级义项 PG+pgvector 足够。
- 只用哈希向量「演示语义」：实测稀疏向量 HNSW 近似召回差（精确扫描第一名 0.565，HNSW ef_search=200 仍漏检）、生造词伪余弦可达 ~0.33，会污染无命中护栏；仅作管线演示与 CI 夹具，文档与代码均明确标注非语义。

## 后果与权衡
多一个供应商依赖与密钥（智谱），但与生成侧解耦、可切本地模型零成本离线；向量表与索引成为主要磁盘成本，需按核心→全量节奏扩；分数地板与 RRF 权重是经验值，上线前须用评测集校准（同义词/描述性查询 recall@k、未知词误报率）。

## 修订（2026-12-19）：默认供应商切硅基流动 bge-m3

智谱 embedding-3 实测为付费且账户零余额返回 429/1113（2026-12-18）；yi 注册硅基流动后探针联调成功（2026-12-19：`POST https://api.siliconflow.cn/v1/embeddings`，模型 `BAAI/bge-m3`，不发 `dimensions`，5 条均为 1024 维、49 tokens；余弦 run~jog 0.6813、jog~慢跑 0.6695、run~经营一家公司 0.541、run~banana 0.4931，语义排序合理；首调用 40.5 秒，疑冷启动）。默认配置因此改为硅基流动 bge-m3（免费档、限流）：`EMBEDDING_BASE_URL=https://api.siliconflow.cn/v1`、`EMBEDDING_MODEL=BAAI/bge-m3`、`EMBEDDING_SEND_DIMENSIONS=false`（bge-m3 不支持 `dimensions`，硅基流动仅 Qwen3 系列支持）、超时默认 30→60 秒覆盖冷启动。智谱 embedding-3 保留为备选（需充值、`EMBEDDING_SEND_DIMENSIONS=true`）。1024 维决策不变，bge-m3 原生即 1024。代价：免费档限流使批量向量化耗时以小时计（核心词表约 2,100 请求，估算 1–3 小时，靠幂等续传无人值守跑），且免费政策可能调整；备选路径保留即为对冲。
