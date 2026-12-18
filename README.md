# ai-agent-lexicon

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
mvn spring-boot:run         # Flyway creates the schema on first boot
```

Without an LLM API key the agent runs the offline `MockLlmClient`
(`LLM_MODE=auto` default): the full routing/retrieval flow works and answers
are template-rendered from retrieved dictionary evidence, no network needed.
Force it with `LLM_MODE=mock`, or enable a real provider by setting
`LLM_BASE_URL`, `LLM_API_KEY` and `LLM_MODEL` (any OpenAI-compatible
endpoint; keys only via environment variables, never committed):

| Provider | LLM_BASE_URL | Example LLM_MODEL | Notes |
|---|---|---|---|
| Zhipu GLM (BigModel) | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.7-flash` | Free Flash models; register with a mainland phone number |
| Alibaba Qwen (Bailian) | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` | New-user free quota (~1M tokens/model, 90 days, Beijing region) |
| DeepSeek | `https://api.deepseek.com` | `deepseek-flash` | Prepaid balance (Alipay/WeChat Pay); legacy `deepseek-chat` retired 2026-07 |

Provider terms change; verify model names and quotas in the official console
before production use.

Import dictionary data with the ETL in `scripts/etl/` (see its README).

## API examples

```bash
# Agent chat (intent routing + grounded answer + evidence)
curl -X POST localhost:8080/api/v1/agent/chat \
  -H 'Content-Type: application/json' \
  -H 'X-Api-Key: <your-key>' \
  -d '{"message": "serendipity 是什么意思？用它造个句"}'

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
  infrastructure/  LLM adapter, JDBC repository, tokenizer, API-key filter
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
