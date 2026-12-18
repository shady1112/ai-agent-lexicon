#!/usr/bin/env python3
"""Load canonical JSONL (seed / ECDICT / Wiktextract output) into PostgreSQL.

Two formats:

  copy (default, enterprise bulk path)
      Generates a load directory with COPY staging files + load.sql:
          python3 scripts/etl/load_jsonl.py data/processed/ecdict.jsonl \
              --out-dir data/processed/ecdict-load --batch-size 20000
          psql "$DATABASE_URL" -f data/processed/ecdict-load/load.sql
      load.sql \\copy-es entries/senses/forms into TEMP staging tables, then
      upserts them in --batch-size transactions (one statement per batch, so
      progress survives a crash), updating import_job.detail with a
      checkpoint after every batch. Re-running is idempotent: entries upsert
      on (source_id, headword, language), senses insert only when no sense
      with the same POS + EN/ZH gloss exists, forms insert ON CONFLICT DO
      NOTHING. To resume an interrupted load, regenerate with
      --resume-from-batch N (N = checkpoint_batch + 1 from import_job) and
      re-run load.sql; staging is rebuilt, finished batches are skipped.

  sql (small imports / seed-sized files)
      One .sql file of batched INSERTs:
          python3 scripts/etl/load_jsonl.py data/seed/seed-entries.jsonl \
              --format sql --out data/processed/seed.sql
      The legacy positional form `load_jsonl.py in.jsonl out.sql` still works.

Common flags: --limit N (first N records), --offset N, --batch-size N,
--dry-run (validate + statistics, write nothing), --stats-out PATH.
Every run records source rows and an import_job row (status running -> done,
rows_in/rows_out, detail JSON with input SHA-256 and counts). Generated
artifacts belong in data/processed/ (git-ignored), never in a Flyway
migration: Flyway carries schema + the 62-entry seed only.
"""
import argparse
import collections
import hashlib
import json
import pathlib
import sys
import time

SOURCES = {
    "ecdict": ("ECDICT English-Chinese dictionary", "MIT",
               "https://github.com/skywind3000/ECDICT"),
    "wiktextract": ("Wiktionary via Wiktextract", "CC BY-SA 4.0 (attribution + share-alike)",
                    "https://kaikki.org"),
    "seed-demo": ("Project seed entries (example data)", "MIT", None),
}


def q(value):
    if value is None:
        return "NULL"
    return "'" + str(value).replace("'", "''") + "'"


def arr_literal(values):
    """PostgreSQL text[] literal for embedding in SQL."""
    if not values:
        return "'{}'"
    inner = ",".join('"' + str(v).replace("\\", "\\\\").replace('"', '\\"') + '"'
                     for v in values)
    return "'{" + inner.replace("'", "''") + "}'"


def copy_escape(value):
    """Escape one field for COPY text format (\\N = NULL)."""
    if value is None:
        return "\\N"
    return (str(value).replace("\\", "\\\\").replace("\t", "\\t")
            .replace("\n", "\\n").replace("\r", "\\r"))


def copy_array(values):
    if not values:
        return "{}"
    inner = ",".join('"' + str(v).replace("\\", "\\\\").replace('"', '\\"') + '"'
                     for v in values)
    return copy_escape("{" + inner + "}")


def sha256_of(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def iter_records(src: pathlib.Path, offset: int, limit: int, stats):
    """Yield validated, de-duplicated records; count everything skipped."""
    seen_entries = set()
    with src.open(encoding="utf-8") as fin:
        for line_no, line in enumerate(fin, 1):
            line = line.strip()
            if not line:
                continue
            stats["lines_read"] += 1
            if stats["lines_read"] <= offset:
                stats["offset_skipped"] += 1
                continue
            try:
                rec = json.loads(line)
            except json.JSONDecodeError:
                stats["invalid_json"] += 1
                continue
            headword = (rec.get("headword") or "").strip()
            senses = [s for s in (rec.get("senses") or [])
                      if s.get("definition_en") or s.get("definition_zh")]
            if not headword or not senses:
                stats["invalid_record"] += 1
                continue
            code = rec.get("source") or "seed-demo"
            key = (code, headword, rec.get("language") or "en")
            if key in seen_entries:
                stats["duplicate_entries"] += 1
                continue
            seen_entries.add(key)
            rec["_source"] = code
            rec["_headword"] = headword
            rec["_lemma"] = (rec.get("lemma") or headword.lower()).strip()
            rec["_senses"] = senses
            stats["records"] += 1
            stats["senses"] += len(senses)
            stats["forms"] += len(rec.get("forms") or [])
            yield rec
            if limit and stats["records"] >= limit:
                return


def source_upserts(codes):
    lines = []
    for code in sorted(codes):
        name, licence, home = SOURCES.get(code, (code, "unknown", None))
        lines.append(
            "INSERT INTO dictionary_source (code, name, licence, homepage) VALUES "
            f"({q(code)}, {q(name)}, {q(licence)}, {q(home)}) "
            "ON CONFLICT (code) DO NOTHING;")
    return lines


def job_open_sql(codes, rows_in, detail: dict):
    """Insert one import_job per source; remember ids in a temp table."""
    lines = ["CREATE TEMP TABLE _import_ctx (source_code TEXT PRIMARY KEY, job_id BIGINT);"]
    for code in sorted(codes):
        lines.append(
            "WITH j AS (INSERT INTO import_job (source_code, status, rows_in, detail) "
            f"VALUES ({q(code)}, 'running', {rows_in}, {q(json.dumps(detail, ensure_ascii=False))}::jsonb) "
            "RETURNING id) "
            f"INSERT INTO _import_ctx SELECT {q(code)}, id FROM j;")
    return lines


def job_checkpoint_sql(batch, batches):
    return (
        "UPDATE import_job SET detail = detail || jsonb_build_object("
        f"'checkpoint_batch', {batch}, 'batches', {batches}) "
        "WHERE id IN (SELECT job_id FROM _import_ctx);")


def job_close_sql(rows_out):
    return [
        f"UPDATE import_job SET status = 'done', rows_out = {rows_out}, "
        "finished_at = now() WHERE id IN (SELECT job_id FROM _import_ctx);",
        "SELECT source_code, status, rows_in, rows_out FROM import_job "
        "WHERE id IN (SELECT job_id FROM _import_ctx);",
    ]


# ---------------------------------------------------------------- copy mode

def generate_copy(src, out_dir: pathlib.Path, batch_size, offset, limit,
                  resume_from_batch, dry_run, stats):
    records_meta = {"codes": set()}
    entries_f = senses_f = forms_f = None
    if not dry_run:
        out_dir.mkdir(parents=True, exist_ok=True)
        entries_f = (out_dir / "entries.tsv").open("w", encoding="utf-8")
        senses_f = (out_dir / "senses.tsv").open("w", encoding="utf-8")
        forms_f = (out_dir / "forms.tsv").open("w", encoding="utf-8")
    seen_senses = set()
    seen_forms = set()
    try:
        for rec in iter_records(src, offset, limit, stats):
            code, headword, lemma = rec["_source"], rec["_headword"], rec["_lemma"]
            records_meta["codes"].add(code)
            if entries_f:
                entries_f.write("\t".join(copy_escape(v) for v in (
                    code, headword, lemma, rec.get("language") or "en",
                    rec.get("phonetic_uk") or rec.get("phonetic"),
                    rec.get("phonetic_us") or rec.get("phonetic"),
                    rec.get("frequency_rank"))) + "\n")
            for order, s in enumerate(rec["_senses"]):
                # Hash the dedupe key: at ECDICT scale (~1.2M senses) keeping
                # the gloss strings themselves would pin hundreds of MB.
                skey = hashlib.md5("\x1f".join((
                    code, headword, s.get("part_of_speech") or "unknown",
                    s.get("definition_en") or "", s.get("definition_zh") or "",
                )).encode("utf-8")).digest()
                if skey in seen_senses:
                    stats["duplicate_senses"] += 1
                    continue
                seen_senses.add(skey)
                stats["senses_staged"] += 1
                if senses_f:
                    senses_f.write("\t".join([
                        copy_escape(code), copy_escape(headword),
                        copy_escape(s.get("part_of_speech") or "unknown"),
                        copy_escape(s.get("definition_en")),
                        copy_escape(s.get("definition_zh")),
                        copy_escape(s.get("example_en")),
                        copy_array(s.get("synonyms")),
                        copy_array(s.get("antonyms")),
                        copy_array(s.get("collocations")),
                        copy_escape(s.get("register")),
                        str(order),
                    ]) + "\n")
            for form in rec.get("forms") or []:
                name = form["form"] if isinstance(form, dict) else form
                ftype = form.get("form_type") if isinstance(form, dict) else None
                fkey = (name.lower(), lemma.lower())
                if fkey in seen_forms:
                    stats["duplicate_forms"] += 1
                    continue
                seen_forms.add(fkey)
                stats["forms_staged"] += 1
                if forms_f:
                    forms_f.write("\t".join(copy_escape(v) for v in (
                        name, lemma, rec.get("language") or "en", ftype)) + "\n")
    finally:
        for fh in (entries_f, senses_f, forms_f):
            if fh:
                fh.close()

    batches = max(1, -(-stats["records"] // batch_size))
    form_batches = max(1, -(-stats["forms_staged"] // batch_size))
    stats["batches"] = batches
    stats["form_batches"] = form_batches
    if dry_run:
        return records_meta

    detail = {
        "loader": "load_jsonl.py --format copy",
        "input": str(src), "input_sha256": sha256_of(src),
        "batch_size": batch_size, "batches": batches,
        "resume_from_batch": resume_from_batch,
        "records": stats["records"], "senses": stats["senses_staged"],
        "forms": stats["forms_staged"],
    }
    prefix = out_dir.as_posix()
    sql = [
        "-- Generated by scripts/etl/load_jsonl.py (COPY staging, batched upsert).",
        "-- Run from the repository root so \\copy paths resolve:",
        f"--   psql \"$DATABASE_URL\" -f {prefix}/load.sql",
        "\\set ON_ERROR_STOP on",
        *source_upserts(records_meta["codes"]),
        *job_open_sql(records_meta["codes"], stats["records"], detail),
        "CREATE TEMP TABLE _stg_entry (rn BIGSERIAL, source_code TEXT, headword TEXT,"
        " lemma TEXT, language TEXT, phonetic_uk TEXT, phonetic_us TEXT,"
        " frequency_rank INTEGER);",
        "CREATE TEMP TABLE _stg_sense (source_code TEXT, headword TEXT,"
        " part_of_speech TEXT, definition_en TEXT, definition_zh TEXT,"
        " example_en TEXT, synonyms TEXT[], antonyms TEXT[], collocations TEXT[],"
        " register TEXT, sense_order INTEGER);",
        "CREATE TEMP TABLE _stg_form (rn BIGSERIAL, form TEXT, lemma TEXT,"
        " language TEXT, form_type TEXT);",
        f"\\copy _stg_entry (source_code, headword, lemma, language, phonetic_uk,"
        f" phonetic_us, frequency_rank) FROM '{prefix}/entries.tsv'",
        f"\\copy _stg_sense FROM '{prefix}/senses.tsv'",
        f"\\copy _stg_form (form, lemma, language, form_type) FROM '{prefix}/forms.tsv'",
        "CREATE INDEX ON _stg_entry (source_code, headword);",
        "CREATE INDEX ON _stg_sense (source_code, headword);",
        "ANALYZE _stg_entry; ANALYZE _stg_sense; ANALYZE _stg_form;",
    ]
    for batch in range(resume_from_batch, batches):
        lo, hi = batch * batch_size + 1, (batch + 1) * batch_size
        sql += [
            f"-- batch {batch + 1}/{batches} (staging rows {lo}..{hi})",
            "INSERT INTO dictionary_entry (source_id, headword, lemma, language,"
            " phonetic_uk, phonetic_us, frequency_rank)",
            "SELECT src.id, st.headword, st.lemma, st.language, st.phonetic_uk,"
            " st.phonetic_us, st.frequency_rank",
            "FROM _stg_entry st JOIN dictionary_source src ON src.code = st.source_code",
            f"WHERE st.rn BETWEEN {lo} AND {hi}",
            "ON CONFLICT (source_id, headword, language) DO UPDATE SET",
            "  lemma = EXCLUDED.lemma, phonetic_uk = EXCLUDED.phonetic_uk,",
            "  phonetic_us = EXCLUDED.phonetic_us,",
            "  frequency_rank = EXCLUDED.frequency_rank, updated_at = now()",
            "WHERE (dictionary_entry.lemma, dictionary_entry.phonetic_uk,",
            "       dictionary_entry.phonetic_us, dictionary_entry.frequency_rank)",
            "  IS DISTINCT FROM (EXCLUDED.lemma, EXCLUDED.phonetic_uk,",
            "       EXCLUDED.phonetic_us, EXCLUDED.frequency_rank);",
            "INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en,"
            " definition_zh, example_en, synonyms, antonyms, collocations,"
            " register, sense_order)",
            "SELECT e.id, ss.part_of_speech, ss.definition_en, ss.definition_zh,"
            " ss.example_en, ss.synonyms, ss.antonyms, ss.collocations,"
            " ss.register, ss.sense_order",
            "FROM _stg_sense ss",
            "JOIN _stg_entry st ON st.source_code = ss.source_code"
            " AND st.headword = ss.headword",
            "JOIN dictionary_source src ON src.code = ss.source_code",
            "JOIN dictionary_entry e ON e.source_id = src.id"
            " AND e.headword = ss.headword",
            f"WHERE st.rn BETWEEN {lo} AND {hi}",
            "  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2"
            " WHERE s2.entry_id = e.id",
            "    AND s2.part_of_speech = ss.part_of_speech",
            "    AND md5(coalesce(s2.definition_en, ''))"
            " = md5(coalesce(ss.definition_en, ''))",
            "    AND md5(coalesce(s2.definition_zh, ''))"
            " = md5(coalesce(ss.definition_zh, '')));",
            job_checkpoint_sql(batch + 1, batches),
        ]
    for batch in range(form_batches):
        lo, hi = batch * batch_size + 1, (batch + 1) * batch_size
        sql += [
            f"-- forms batch {batch + 1}/{form_batches}",
            "INSERT INTO word_form (form, lemma, language, form_type)",
            "SELECT form, lemma, language, form_type FROM _stg_form",
            f"WHERE rn BETWEEN {lo} AND {hi}",
            "ON CONFLICT (form, lemma, language) DO NOTHING;",
        ]
    sql += [
        "ANALYZE dictionary_entry; ANALYZE dictionary_sense; ANALYZE word_form;",
        *job_close_sql(stats["records"]),
    ]
    (out_dir / "load.sql").write_text("\n".join(sql) + "\n", encoding="utf-8")
    (out_dir / "manifest.json").write_text(
        json.dumps({**detail, "stats": dict(stats)}, ensure_ascii=False, indent=2),
        encoding="utf-8")
    return records_meta


# ----------------------------------------------------------------- sql mode

def generate_sql(src, out: pathlib.Path, batch_size, offset, limit, dry_run, stats):
    records = list(iter_records(src, offset, limit, stats))
    codes = {r["_source"] for r in records}
    stats["batches"] = max(1, -(-len(records) // batch_size))
    if dry_run:
        return {"codes": codes}
    if len(records) > 100000:
        print("warning: --format sql is for small imports; prefer --format copy",
              file=sys.stderr)
    detail = {"loader": "load_jsonl.py --format sql", "input": str(src),
              "input_sha256": sha256_of(src), "batch_size": batch_size,
              "records": len(records)}
    lines = ["-- Generated by scripts/etl/load_jsonl.py (batched INSERTs).",
             "\\set ON_ERROR_STOP on",
             *source_upserts(codes),
             *job_open_sql(codes, len(records), detail)]
    for start in range(0, len(records), batch_size):
        batch = records[start:start + batch_size]
        lines.append("BEGIN;")
        for rec in batch:
            code, headword, lemma = rec["_source"], rec["_headword"], rec["_lemma"]
            lines.append(
                "INSERT INTO dictionary_entry (source_id, headword, lemma, language,"
                " phonetic_uk, phonetic_us, frequency_rank) "
                f"SELECT id, {q(headword)}, {q(lemma)}, {q(rec.get('language') or 'en')},"
                f" {q(rec.get('phonetic_uk') or rec.get('phonetic'))},"
                f" {q(rec.get('phonetic_us') or rec.get('phonetic'))},"
                f" {rec.get('frequency_rank') or 'NULL'}"
                f" FROM dictionary_source WHERE code = {q(code)} "
                "ON CONFLICT (source_id, headword, language) DO NOTHING;")
            for order, s in enumerate(rec["_senses"]):
                lines.append(
                    "INSERT INTO dictionary_sense (entry_id, part_of_speech,"
                    " definition_en, definition_zh, example_en, synonyms, antonyms,"
                    " collocations, register, sense_order) "
                    f"SELECT e.id, {q(s.get('part_of_speech') or 'unknown')},"
                    f" {q(s.get('definition_en'))}, {q(s.get('definition_zh'))},"
                    f" {q(s.get('example_en'))}, {arr_literal(s.get('synonyms'))},"
                    f" {arr_literal(s.get('antonyms'))},"
                    f" {arr_literal(s.get('collocations'))}, {q(s.get('register'))},"
                    f" {order} FROM dictionary_entry e"
                    " JOIN dictionary_source src ON src.id = e.source_id"
                    f" WHERE src.code = {q(code)} AND e.headword = {q(headword)}"
                    " AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2"
                    "  WHERE s2.entry_id = e.id"
                    f"  AND s2.part_of_speech = {q(s.get('part_of_speech') or 'unknown')}"
                    "  AND md5(coalesce(s2.definition_en, ''))"
                    f" = md5({q(s.get('definition_en') or '')})"
                    "  AND md5(coalesce(s2.definition_zh, ''))"
                    f" = md5({q(s.get('definition_zh') or '')}));")
            for form in rec.get("forms") or []:
                name = form["form"] if isinstance(form, dict) else form
                ftype = form.get("form_type") if isinstance(form, dict) else None
                lines.append(
                    "INSERT INTO word_form (form, lemma, language, form_type) VALUES "
                    f"({q(name)}, {q(lemma)}, 'en', {q(ftype)})"
                    " ON CONFLICT (form, lemma, language) DO NOTHING;")
        lines.append(job_checkpoint_sql(start // batch_size + 1, stats["batches"]))
        lines.append("COMMIT;")
    lines += job_close_sql(len(records))
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return {"codes": codes}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("input", help="canonical JSONL input")
    ap.add_argument("legacy_out", nargs="?",
                    help="legacy positional SQL output (implies --format sql)")
    ap.add_argument("--format", choices=["copy", "sql"], default=None)
    ap.add_argument("--out-dir", default="data/processed/ecdict-load",
                    help="COPY load directory (default: %(default)s)")
    ap.add_argument("--out", help="SQL output file for --format sql")
    ap.add_argument("--batch-size", type=int, default=20000)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--offset", type=int, default=0)
    ap.add_argument("--resume-from-batch", type=int, default=0,
                    help="copy mode: skip entry batches before this index (0-based)")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--stats-out")
    args = ap.parse_args()

    fmt = args.format or ("sql" if args.legacy_out else "copy")
    src = pathlib.Path(args.input)
    if not src.exists():
        print(f"error: input not found: {src}", file=sys.stderr)
        return 2
    stats = collections.Counter()
    started = time.time()
    if fmt == "copy":
        generate_copy(src, pathlib.Path(args.out_dir), args.batch_size,
                      args.offset, args.limit, args.resume_from_batch,
                      args.dry_run, stats)
        target = args.out_dir
    else:
        out = pathlib.Path(args.out or args.legacy_out or "data/processed/load.sql")
        generate_sql(src, out, args.batch_size, args.offset, args.limit,
                     args.dry_run, stats)
        target = str(out)
    result = {"input": str(src), "input_bytes": src.stat().st_size,
              "format": fmt, "target": None if args.dry_run else target,
              "batch_size": args.batch_size,
              "elapsed_seconds": round(time.time() - started, 2),
              **dict(stats)}
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if args.stats_out:
        p = pathlib.Path(args.stats_out)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
