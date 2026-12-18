# ECDICT sample (50 entries)

`ecdict-sample.jsonl` is a small curated extract of
[ECDICT](https://github.com/skywind3000/ECDICT) (MIT License, Copyright (c)
2025 Linwei), normalized by `scripts/etl/ecdict_import.py`. It exists so CI
and reviewers can exercise the real import path (COPY staging, batched
upsert, idempotent re-run, form resolution) without the full data set.

- Source file: `ecdict.csv` from the ECDICT `master` branch, downloaded
  2026-12-18; 66,009,548 bytes, 770,611 rows,
  SHA-256 `d1ecbdf9ee2b920afb6f430ca6b6bb9f559588cf0dff86e04bd255f9390843cc`.
- Regenerate:
  `python3 scripts/etl/ecdict_import.py --words <comma-separated headwords> --out data/sample/ecdict-sample.jsonl`
- The full 770k-row data set is **never committed**: raw downloads land in
  `data/raw/` and normalized/loader artifacts in `data/processed/`, both
  git-ignored. See `scripts/etl/README.md` for the full import runbook.
