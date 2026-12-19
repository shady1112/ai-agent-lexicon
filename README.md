# ai-agent-lexicon

[English](README.md) | [简体中文](README.zh-CN.md)

An enterprise-grade AI dictionary agent (Lexicon Agent) built with
**Java 21 + Spring Boot 3**. It answers word lookups, explanations, example
sentences, word forms, etymology, collocations and synonym/antonym questions,
grounded in dictionary evidence retrieved from PostgreSQL (pgvector + full-text)
instead of free-form model memory.

```mermaid
flowchart LR
    Client[Web / Mobile / API client] --> GW[API layer<br/>auth, rate limit, tenant]
    GW --> Agent[Agent orchestration<br/>intent routing, tool calling]
    Agent --> Retrieval[Hybrid retrieval<br/>exact + BM25 + vector + rerank]
    Retrieval --> PG[(PostgreSQL + pgvector)]
    Retrieval --> OS[(OpenSearch)]
    Agent --> LLM[LLM access layer<br/>multi-provider, SSE, circuit breaker]
    Agent --> Redis[(Redis<br/>cache, session, quota)]
    ETL[Dictionary ETL<br/>Wiktextract / WordNet / ECDICT] --> PG
    ETL --> OS
```

## Data sources and licensing

Default data is open: Wiktionary via Wiktextract (CC BY-SA 4.0), Princeton
WordNet (WordNet License) and ECDICT (MIT). Oxford Dictionaries content is
commercial: it is **not** bundled or scraped. An optional `oxford-api`
adapter can call the Oxford Dictionaries API at runtime if you hold your own
licence. Every entry keeps its source and licence for attribution.

## Quick start

```bash
cp .env.example .env        # adjust passwords; LLM keys optional
docker compose up -d postgres redis opensearch
mvn spring-boot:run         # Flyway creates schema + seed entries on first boot
```

Zero-infrastructure demo (no database, no Docker, no LLM key): the bundled
62-entry seed set (`data/seed/seed-entries.jsonl`, project-authored example
data, MIT) is served from memory and answers are template-rendered:

```bash
LEXICON_DATA_MODE=seed SPRING_FLYWAY_ENABLED=false mvn spring-boot:run
curl -X POST localhost:8080/api/v1/agent/chat \
  -H 'Content-Type: application/json' \
  -d '{"message": "ran 是什么意思"}'
# -> evidence: [run] from seed-demo; unknown words answer 未收录, never invented
```

With PostgreSQL up, Flyway `V3__seed_entries.sql` loads the same seed set
into `dictionary_entry` / `dictionary_sense` / `word_form`, and
`V4__ecdict_import_indexes.sql` adds the lookup/FTS/trigram indexes for bulk
data. Full ECDICT coverage (MIT, 770,611 entries — verified end-to-end
2026-12-18: 866,510 senses, 59,810 word forms, ≈747 MB database) imports
out of band, never through git or Flyway:

```bash
python3 scripts/etl/ecdict_import.py --out data/processed/ecdict.jsonl
python3 scripts/etl/load_jsonl.py data/processed/ecdict.jsonl \
    --out-dir data/processed/ecdict-load --batch-size 20000
psql "$DATABASE_URL" -f data/processed/ecdict-load/load.sql
```

The load is batched, idempotent and resumable from the `import_job`
checkpoint; raw/normalized data stays in git-ignored `data/raw/` +
`data/processed/` (only a 50-entry MIT sample is committed, in
`data/sample/`). Full runbook and measured timings: `scripts/etl/README.md`.

Without an LLM API key the agent runs the offline `MockLlmClient`
(`LLM_MODE=auto` default): the full routing/retrieval flow works and answers
are template-rendered from retrieved dictionary evidence, no network needed.
Force it with `LLM_MODE=mock`, or enable a real provider by setting
`LLM_BASE_URL`, `LLM_API_KEY` and `LLM_MODEL` (any OpenAI-compatible
endpoint; keys only via environment variables, never committed):

| Provider | LLM_BASE_URL | Example LLM_MODEL | Notes |
|---|---|---|---|
| **DeepSeek (default)** | `https://api.deepseek.com` | `deepseek-flash` | Prepaid balance (Alipay/WeChat Pay); verified 2026-12-18, ~1.5s replies; legacy `deepseek-chat` retired |
| Zhipu GLM (BigModel, backup) | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.7-flash` | Free Flash models; register with a mainland phone number; may rate-limit (429) |
| Alibaba Qwen (Bailian) | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` | New-user free quota (~1M tokens/model, 90 days, Beijing region) |

Provider terms change; verify model names and quotas in the official console
before production use.

Thinking/reasoning models (verified with `glm-4.7-flash`, 2026-12-18) spend
completion tokens on their thinking trace first: `LLM_MAX_TOKENS` defaults to
2048 so the answer is not starved, and an empty-content response now fails
loudly with a hint instead of returning a blank answer. Free tiers also rate
limit (HTTP 429 observed on the second GLM Flash call); the adapter retries 429/5xx with exponential backoff (honouring
Retry-After) to absorb transient limits, sustained limits need a
paid tier or a second provider.

Import dictionary data with the ETL in `scripts/etl/` (see its README).
Grounding guardrail: when retrieval finds no evidence the agent answers
"未收录" (not in the dictionary) without calling the LLM at all.

## Hybrid retrieval (stage 2: pgvector)

Descriptive queries with no exact headword ("意外发现美好事物的运气叫什么",
"finding something valuable by chance") can recall by meaning, not just
keywords. Retrieval order: exact headword -> lemma (ran -> run, lemma
entry preferred over the thin inflected entry) -> hybrid recall, where
the lexical channel (English FTS + Chinese-gloss trigram) and the vector
channel (pgvector cosine over sense embeddings, Flyway `V5`
`sense_embedding`, `vector(1024)` + HNSW) are fused with weighted
Reciprocal Rank Fusion. Evidence keeps its source citation either way.

Vector retrieval is **off by default** (`LEXICON_VECTOR_ENABLED=false` =
stage-1 behaviour exactly) and degrades to lexical-only -- never an
error -- when no embedding provider is configured or a provider call
fails. Vector hits below a cosine floor (default 0.45 provider / 0.50
hash demo, `LEXICON_VECTOR_MIN_SCORE`) are not evidence, so an unknown
word still answers 未收录 without calling the LLM.

Embedding provider: **SiliconFlow `BAAI/bge-m3`** by default
(`https://api.siliconflow.cn/v1`, OpenAI-compatible `/embeddings`, free
tier but rate-limited, native 1024 dims; live-verified 2026-12-19 --
run~jog 0.68 > run~banana 0.49, jog~慢跑 0.67). bge-m3 does **not**
accept the `dimensions` parameter (SiliconFlow supports it only on
Qwen3 models), so `EMBEDDING_SEND_DIMENSIONS=false` is the default.
Free-tier latency: the first call measured 40.5s (likely cold start),
hence the 60s default `EMBEDDING_TIMEOUT_SECONDS`; sustained rate
limits (429) are absorbed by backoff retries, but a bulk pass should
expect throttling -- see the runbook for batch sizing. Alternative:
**Zhipu `embedding-3`** (`EMBEDDING_BASE_URL=https://open.bigmodel.cn/api/paas/v4`,
`EMBEDDING_MODEL=embedding-3`, `EMBEDDING_SEND_DIMENSIONS=true`;
`dimensions` 256/512/1024/2048, batch <= 64, ~CNY 0.5 per million
tokens, verify in the official console). Zhipu embedding is **paid**
even though GLM Flash chat is free: the account needs balance/resource
pack, otherwise the API returns HTTP 429 code `1113` (live-verified
2026-12-18; the adapters fail fast on it instead of retrying). 1024 dims
is the storage/accuracy balance and stays under pgvector's 2000-dim
HNSW limit (2048 would need halfvec). DeepSeek's API has no embedding
endpoint (chat models only, verified 2026-12-18), so generation and
embedding are separate providers. A local model server works through
the same adapter (e.g. Ollama + `bge-m3`, 1024 dims,
`EMBEDDING_ALLOW_NO_KEY=true`). Keys only via `EMBEDDING_API_KEY`.

Offline demo without any key (hash vectors = token overlap, **not**
semantics; they only exercise the pgvector/RRF plumbing):

```bash
python3 scripts/etl/embed_senses.py --mode hash --limit 500   # demo vectors
LEXICON_VECTOR_ENABLED=true EMBEDDING_MODE=hash mvn spring-boot:run
# zero-infra variant: LEXICON_DATA_MODE=seed SPRING_FLYWAY_ENABLED=false
# with the same two variables serves hash vectors from memory
```

Real vectors, core vocabulary first (batched, resumable, idempotent by
content hash; full runbook + measured costs in `scripts/etl/README.md`):

```bash
python3 scripts/etl/embed_senses.py --mode openai --dry-run   # estimate only
EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --core-only
EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --rebuild-index
LEXICON_VECTOR_ENABLED=true EMBEDDING_API_KEY=... mvn spring-boot:run
```

Measured on the full ECDICT set (866,510 senses): ~12.5M embedding
tokens (heuristic estimate, +/-30%). At SiliconFlow's free tier the
core pass (66,952 senses, ~1.6M tokens, ~2,100 requests at 32/request)
costs **CNY 0** but is rate-limit bound: at an effective 1 request per
2-5s after backoff, expect roughly **1-3 hours** wall time (resumable,
so it can run unattended); the full corpus is ~27k requests and
proportionally longer. On Zhipu embedding-3 list price the same passes
are ~CNY 0.8 (core) / ~CNY 6.2 (full). Storage is the real cost: dense 1024-dim vectors extrapolate to
~3.5 GB table + ~6.8 GB HNSW at full scale (~0.8 GB core-only), so embed
core-first and expand if recall data justifies it.


## Streaming answers (stage 3: SSE)

`POST /api/v1/agent/chat/stream` is the streaming twin of
`/api/v1/agent/chat` (same request body, same retrieval and grounding
guardrail; the blocking endpoint is unchanged). It responds
`text/event-stream` with this event order:

```
evidence -> delta* -> done      success (including no-evidence)
evidence -> delta* -> error     provider failure after the stream opened
error                           retrieval failed before evidence
```

Validation/auth failures happen before the stream opens and keep the usual
JSON error shape instead of an SSE event.

| Event | Data (JSON) | Meaning |
|---|---|---|
| `evidence` | `{"intent":"LOOKUP","grounded":true,"evidence":[ ...entries with sourceCode... ]}` | Retrieval result, sent first so clients can render citations before the answer. `grounded:false` + empty `evidence` = not in the dictionary; no LLM is called. |
| `delta` | `{"text":"ran 是 run "}` | Incremental answer text. Concatenating all deltas yields the full answer. |
| `done` | `{"intent":"LOOKUP","model":"deepseek-flash","mode":"provider","usage":{"promptTokens":120,"completionTokens":45},"finishReason":"stop"}` | Terminal success. `mode` is `provider` \| `mock` \| `offline` \| `no-evidence`; `finishReason` is `stop` / `length` / `no_evidence`. Usage is provider-reported and may be `0` when the provider omits it. |
| `error` | `{"code":"LLM_RATE_LIMITED","message":"...","retryable":true}` | Terminal failure; no `done` follows and deltas already sent are never replayed. Codes: `LLM_RATE_LIMITED` (429), `LLM_UPSTREAM_ERROR` (5xx / in-band error), `LLM_TIMEOUT`, `LLM_AUTH_FAILED`, `LLM_UPSTREAM_REJECTED`, `LLM_EMPTY_CONTENT`, `LLM_NOT_CONFIGURED`, `RETRIEVAL_ERROR`, `INTERNAL_ERROR`. |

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

Unknown words stream the same way -- `evidence` with `grounded:false`, a
`delta` saying 未收录 (not in the dictionary), then `done` with
`mode:"no-evidence"` -- without calling the LLM, exactly like the blocking
endpoint.

Real-provider mode posts `stream=true` (plus
`stream_options.include_usage`) to the same OpenAI-compatible endpoint with
the same `LLM_MAX_TOKENS` / temperature configuration. Thinking traces
(`reasoning_content` deltas from DeepSeek/GLM reasoning models) are
**dropped server-side**: never forwarded as answer text and not exposed as
a separate event. Retries (429/5xx, honouring `Retry-After`) apply only
before the first delta; after that a failure ends the stream with an
`error` event rather than replaying text. `LLM_TIMEOUT_SECONDS` is the idle
timeout between upstream chunks, `LEXICON_STREAM_TIMEOUT_SECONDS`
(default 120) caps the whole stream, and a client disconnect cancels the
upstream request between chunks. Mock mode streams the template answer in
chunks with no network and no key, so the full flow works offline.

## API examples

```bash
# Agent chat (intent routing + grounded answer + evidence)
curl -X POST localhost:8080/api/v1/agent/chat \
  -H 'Content-Type: application/json' \
  -H 'X-Api-Key: <your-key>' \
  -d '{"message": "serendipity 是什么意思？用它造个句"}'

# Streaming agent chat (SSE: evidence -> delta* -> done; -N disables buffering)
curl -N -X POST localhost:8080/api/v1/agent/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"message": "ran 是什么意思"}'

# Direct lookup (no LLM, fast path)
curl localhost:8080/api/v1/words/serendipity -H 'X-Api-Key: <your-key>'

# Keyword search over definitions and examples
curl -X POST localhost:8080/api/v1/words/search \
  -H 'Content-Type: application/json' \
  -d '{"query": "unexpected fortunate discovery", "limit": 5}'
```

## Project layout

```
src/main/java/com/shady/lexicon/
  api/             REST controllers, DTOs, error handling
  application/     agent orchestration, intent routing, ports
  domain/          entry/sense model, intents
  infrastructure/  LLM + embedding adapters, JDBC repository, tokenizer, API-key filter
src/main/resources/db/migration/   Flyway schema (PostgreSQL + pgvector)
docs/AI-AGENT-DESIGN.md            full design document (Chinese)
docs/adr/                          architecture decision records
scripts/etl/                       dictionary import pipeline
```

## Design document

The complete enterprise design — requirements, architecture, data pipeline,
tokenization, embeddings, hybrid retrieval/RAG, agent orchestration, LLM
access, API contract, security, observability, testing/evaluation, CI/CD,
ADRs and roadmap — lives in [docs/AI-AGENT-DESIGN.md](docs/AI-AGENT-DESIGN.md)
(Chinese).

## License

Code: MIT (add your LICENSE file). Dictionary data keeps its own licences;
see the table in `scripts/etl/README.md`.
