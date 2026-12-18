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
5. **Embed** — batch-embed sense text (`headword + POS + definition + example`).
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
