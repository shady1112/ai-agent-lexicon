# Dictionary ETL

Offline import pipeline. Raw downloads land in `data/raw/` (git-ignored);
normalized JSONL lands in `data/processed/`; the loader writes to PostgreSQL
and records every run in the `import_job` table.

## Sources (default, open data)

| Source | Licence | Notes |
| --- | --- | --- |
| Wiktionary via Wiktextract (kaikki.org) | CC BY-SA 4.0 | Attribution + share-alike. Structured JSONL per language. |
| Princeton WordNet | WordNet License | Synsets, synonyms/antonyms, relations. |
| ECDICT | MIT | English-Chinese definitions, phonetics, frequency. |

Oxford Dictionaries content is commercial and is **not** bundled or scraped.
If you hold an Oxford Dictionaries API licence, implement the optional
`oxford-api` adapter and call the API at runtime under your own credentials.

## Pipeline stages

1. **Extract** — download a pinned snapshot (record URL, date, checksum).
2. **Normalize** — map each source schema to the canonical entry/sense model.
3. **Clean** — Unicode NFC, trim, drop empty senses, dedupe by (source, headword, POS).
4. **Enrich** — lemma/forms table, frequency rank, Chinese gloss join (ECDICT).
5. **Embed** — batch-embed sense text (`headword + POS + definition + example`).
6. **Load** — COPY/upsert into PostgreSQL; build HNSW index after bulk load.
7. **Index** — push senses to OpenSearch for BM25 + filters (optional at small scale).
8. **Verify** — row counts, spot checks, retrieval smoke tests; write `import_job`.

See `docs/AI-AGENT-DESIGN.md` for the full design.
