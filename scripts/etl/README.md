# Dictionary ETL

Offline import pipeline. Raw downloads land in `data/raw/` (git-ignored);
normalized JSONL and loader artifacts land in `data/processed/` (also
git-ignored); the loader writes to PostgreSQL and records every run in the
`import_job` table. **Bulk dictionary data is never committed and never goes
through a Flyway migration** — Flyway carries schema + the 62-entry seed;
the only ECDICT data in git is the 50-entry sample in `data/sample/`
(MIT, see its README).

## Sources (default, open data)

| Source | Licence | Notes |
| --- | --- | --- |
| Wiktionary via Wiktextract (kaikki.org) | CC BY-SA 4.0 | Attribution + share-alike. Structured JSONL per language. |
| Princeton WordNet | WordNet License | Synsets, synonyms/antonyms, relations. |
| ECDICT | MIT | English-Chinese definitions, phonetics, frequency, word forms. |

Oxford Dictionaries content is commercial and is **not** bundled or scraped.
If you hold an Oxford Dictionaries API licence, implement the optional
`oxford-api` adapter and call the API at runtime under your own credentials.

## Pipeline stages

1. **Extract** — download a pinned snapshot (record URL, date, checksum).
2. **Normalize** — map each source schema to the canonical entry/sense model.
3. **Clean** — Unicode NFC, trim, drop empty senses, dedupe by (source, headword, POS, gloss).
4. **Enrich** — lemma/forms table, frequency rank, Chinese gloss join (ECDICT).
5. **Embed** — batch-embed sense text (`headword (pos) definition_en definition_zh example_en`) via `embed_senses.py` (stage 2, see below).
6. **Load** — COPY staging + batched upsert into PostgreSQL; checkpoint per batch.
7. **Index** — exact/lemma/word-form B-trees, tsvector GIN, trigram GIN
   (Flyway `V4`); HNSW vector index after embeddings exist.
8. **Verify** — row counts, spot checks, retrieval smoke tests; `import_job`.

See `docs/AI-AGENT-DESIGN.md` for the full design.

## ECDICT full import (stage 1, verified 2026-12-18)

Source: `https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv`
(MIT, verified against the upstream `LICENSE`). Measured snapshot:
66,009,548 bytes, **770,611 rows**,
SHA-256 `d1ecbdf9ee2b920afb6f430ca6b6bb9f559588cf0dff86e04bd255f9390843cc`.

```bash
# 0. schema first (Flyway on app boot, or psql the V*.sql files in order)
# 1. smoke test, then full download + normalize (~27 s, 274 MB JSONL)
python3 scripts/etl/ecdict_import.py --limit 1000 --out data/processed/ecdict-1k.jsonl
python3 scripts/etl/ecdict_import.py --out data/processed/ecdict.jsonl \
    --stats-out data/processed/ecdict-stats.json
# 2. generate COPY staging artifacts (~22 s, ~115 MB TSV + load.sql)
python3 scripts/etl/load_jsonl.py data/processed/ecdict.jsonl \
    --out-dir data/processed/ecdict-load --batch-size 20000
# 3. load (run from the repo root so \copy paths resolve; ~2-3 min locally)
psql "$DATABASE_URL" -f data/processed/ecdict-load/load.sql
# 4. verify: counts + retrieval spot checks
python3 scripts/etl/spot_check.py data/processed/ecdict.jsonl
```

Measured result (PostgreSQL 16 + pgvector, this repo's schema):
770,611 entries, 866,510 senses (198,155 with an English definition,
818,544 with a Chinese gloss, 438,155 domain-tagged), 59,810 word forms,
database ≈ 747 MB including indexes and the 62-entry seed. An idempotent
full re-run took ~50 s and changed zero row counts.

### Import semantics

- **Batched**: entries/senses upsert in `--batch-size` transactions
  (default 20,000 → 39 batches); each batch updates
  `import_job.detail.checkpoint_batch`.
- **Idempotent**: entries upsert on `(source_id, headword, language)`;
  senses insert only when no sense with the same POS + EN/ZH gloss exists
  (md5 expression index `idx_sense_dedupe`); forms `ON CONFLICT DO NOTHING`.
- **Resumable**: normalize writes `<out>.checkpoint.json` (CSV SHA-256 +
  rows read) and `--resume` truncates any buffered tail before appending.
  For the DB load, read `checkpoint_batch` from `import_job`, regenerate
  with `--resume-from-batch <checkpoint_batch>` (0-based; staging COPY
  re-runs, finished batches are skipped) and re-run `load.sql`.
- **Auditable**: every load inserts an `import_job` row
  (`running → done`, `rows_in`/`rows_out`, detail JSON with input SHA-256,
  batch size and counts). A crashed load leaves a `running` row with its
  checkpoint — that is the resume signal, not corruption.
- **Dry run / partial**: both scripts accept `--dry-run` (validate +
  statistics, write nothing), `--limit`, and the loader `--offset`.
  `--format sql` generates plain batched INSERTs for seed-sized files
  (legacy positional form `load_jsonl.py in.jsonl out.sql` still works).

### ECDICT data-quality notes (measured on the full file)

- The `pos` column is empty for **every** row; part of speech is parsed
  from gloss-line prefixes (`n.`, `vt.`, WordNet-style `v ...`) and EN/ZH
  glosses are merged per POS into one sense.
- ~79% of rows have no English definition (609,727 entries), so
  `definition_en` is nullable (Flyway `V4`) and is never back-filled with
  Chinese text. English FTS therefore covers the ~161k entries that have
  English glosses; Chinese substring search uses the trigram index.
- 441,511 glosses are domain-tagged (`[医]`, `[计]`, `[网络]`, `[人名]`…);
  they are kept as trailing senses with `register` = the tag. 397,108
  entries (51%, mostly proper nouns / technical terms) have *only*
  domain-tagged glosses. The ranked core vocabulary is much smaller:
  42,231 entries carry a COCA frequency rank, 3,461 are Oxford-3000.
- `exchange` yields 125,857 form mentions → 59,810 distinct
  `(form, lemma)` pairs; 56,409 headwords carry a lemma override
  (`ran → run`, `children → child`).
- English definitions are sometimes truncated upstream (e.g. `run` has
  only noun senses in English); Chinese glosses are the richer field.

## Sense embeddings (stage 2, pgvector hybrid retrieval)

`embed_senses.py` embeds the canonical sense text
(`headword (pos) definition_en definition_zh example_en`) into
`sense_embedding` (Flyway `V5`, `vector(1024)` + HNSW cosine index).
Standard library only; database access via the `psql` CLI (PG* env vars
or `--database-url`). Every run records an `embedding_job` row and
checkpoints per batch.

```bash
# 0. schema first (Flyway V5 on app boot, or psql the V*.sql files in order)
# 1. offline demo vectors (hash = token overlap, NOT semantics)
python3 scripts/etl/embed_senses.py --mode hash --limit 500
# 2. estimate the real pass (scan only, no writes, no API calls)
python3 scripts/etl/embed_senses.py --mode openai --dry-run
python3 scripts/etl/embed_senses.py --mode openai --dry-run --core-only
# 3. real embeddings: core vocabulary first, then the full corpus.
#    Default provider is SiliconFlow BAAI/bge-m3 (free tier, rate
#    limited; no `dimensions` parameter -- bge-m3 rejects it).
#    --rebuild-index drops HNSW during the bulk pass and rebuilds after
#    (incremental HNSW inserts are the slow path at 866k rows).
#    Zhipu embedding-3 instead (paid ~CNY 0.5/M tokens, needs balance;
#    zero balance -> HTTP 429 code 1113, verified 2026-12-18):
#      --base-url https://open.bigmodel.cn/api/paas/v4 \
#      --model embedding-3 --send-dimensions --price-per-million 0.5
EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --core-only
EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --rebuild-index
# local model server instead of a provider API (e.g. Ollama + bge-m3):
python3 scripts/etl/embed_senses.py --mode openai --allow-no-key \
    --base-url http://localhost:11434/v1 --model bge-m3
```

Semantics: batched by sense-id cursor (default 2,000/DB batch, 32 texts
per API request), COPY-staging upsert per batch, 429/5xx retry with
backoff (per-request timeout default 60s: the free-tier first call
measured 40.5s, likely cold start, 2026-12-19). On the SiliconFlow free
tier expect rate-limit throttling on bulk passes; the pass is resumable,
so run it unattended and re-run to fill gaps. Lower `--api-batch-size`
if 429s dominate. **Idempotent/resumable**: senses whose stored
`content_hash` matches the current text for the same model are skipped,
so re-running after an interruption or a dictionary re-import only embeds
what is missing or changed (`--force` overrides). Vectors are keyed by
model name, so a model upgrade is a new row set, not an overwrite; the
app queries exactly one model (`EMBEDDING_MODEL`). Keys come from
`EMBEDDING_API_KEY` only, never argv, never committed. Bulk vectors are
never committed to git and never loaded through Flyway.

### Provider check (2026-12-18, default switched 2026-12-19)

- **SiliconFlow `BAAI/bge-m3`** (default): OpenAI-compatible
  `POST /embeddings` at `https://api.siliconflow.cn/v1`; free tier
  (rate-limited, real-name verification required to register), native
  1024 dims. The `dimensions` parameter is **not** supported for bge-m3
  (SiliconFlow documents it for Qwen3 models only), so the script and
  the app omit it by default (`--send-dimensions` /
  `EMBEDDING_SEND_DIMENSIONS=true` opts in for other providers).
  Live-verified 2026-12-19: 5 texts -> 200, all 1024 dims, 49 tokens;
  cosine run~jog 0.68, jog~慢跑 0.67, run~经营一家公司 0.54,
  run~banana 0.49; first call 40.5s (likely cold start).
- **Zhipu `embedding-3`** (alternative): OpenAI-compatible `POST /embeddings` at
  `https://open.bigmodel.cn/api/paas/v4`; `dimensions` parameter
  256/512/1024/2048 (default 2048), batch <= 64 texts, list price
  ~CNY 0.5 per million tokens. Verify model/price in the official
  console before a production run.
- **DeepSeek**: no embedding endpoint -- the official API docs list chat
  models only (`deepseek-flash`, `deepseek-v4-pro`). Generation and
  embedding are therefore separate providers in this project.
- **Dimension 1024** (not the 2048 default): pgvector HNSW supports at
  most 2000 dims for `vector`, and 1024 matches local `bge-m3`, keeping
  provider/local interchangeable. Changing dimension later is a migration
  (`ALTER TABLE ... TYPE vector(N)`) + full re-embed; see V5 comments.

### Measured cost/storage (full ECDICT, local PostgreSQL 16 + pgvector)

Dry-run scan of all 866,572 senses (866,510 ECDICT + 62 seed), token
heuristic EN words x1.3 + CJK chars x0.7 (expect +/-30%; provider usage
is authoritative):

| Scope | Senses | Est. tokens | SiliconFlow bge-m3 | Zhipu @ CNY 0.5/M |
|---|---|---|---|---|
| Core vocabulary (`--core-only`, frequency-ranked) | 66,952 | ~1.60M | CNY 0, ~2,100 requests | ~CNY 0.8 |
| Full corpus | 866,572 | ~12.46M | CNY 0, ~27k requests | ~CNY 6.2 |

API cost is trivial either way; the constraints are request count and
rate limits (core pass at an effective 1 request per 2-5s after backoff
is roughly 1-3 hours wall time on the free tier; resumable) and storage.
Measured with 10,000 stored vectors: HNSW index 78 MB (~7.8 KB/vector);
dense provider vectors extrapolate to ~3.5 GB table + ~6.8 GB HNSW at
full scale, ~0.8 GB core-only. Hash demo vectors are sparse, so their
table compresses far smaller, but HNSW size is the same. Embed
core-first; expand only if recall evaluation justifies the disk.

Hash-mode limits (measured): sparse near-orthogonal vectors give poor
HNSW approximate recall (exact scan ranked the true neighbour first at
cosine 0.565 while HNSW missed it at ef_search=200 on 10k rows) and
spurious cosines up to ~0.33 for unknown words. Hash mode therefore
proves plumbing (storage, fusion, degradation, CI fixtures) only; it is
never semantic search, and the app applies a higher score floor to it.
CI's `etl` job embeds all seed+sample senses in hash mode twice (second
run must skip all) and asserts an exact-scan nearest neighbour.

## Seed set

Bundled 62 project-authored entries (MIT) — loaded by Flyway
`V3__seed_entries.sql`, or served from memory with `LEXICON_DATA_MODE=seed`.
Regenerate the migration after editing the seed:

```bash
python3 scripts/etl/generate_seed_migration.py
```

## Tests

```bash
python3 scripts/etl/test_etl.py -v   # normalizer/loader unit tests, no DB
```

CI additionally runs the `etl` job: migrations + the 50-entry ECDICT sample
imported twice into a pgvector service container, with count/form/FTS/
unknown-word assertions.
