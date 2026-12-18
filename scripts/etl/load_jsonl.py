#!/usr/bin/env python3
"""Turn canonical JSONL (seed / ECDICT / Wiktextract output) into SQL.

Usage:
    python3 scripts/etl/load_jsonl.py data/processed/ecdict.jsonl data/processed/ecdict.sql
    psql "$DATABASE_URL" -f data/processed/ecdict.sql

The generated SQL is idempotent for entries/forms (ON CONFLICT DO NOTHING)
and skips senses that already exist with the same POS + definition, so it is
safe to re-run. It also records the run in import_job. For very large files
prefer COPY staging in production; this loader targets dev/small imports.
"""
import json
import pathlib
import sys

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


def arr(values):
    if not values:
        return "'{}'"
    inner = ",".join('"' + str(v).replace('"', '\\"') for v in values)
    return "'{" + inner.replace("'", "''") + "}'"


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    src, dst = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    records = [json.loads(l) for l in src.read_text(encoding="utf-8").splitlines() if l.strip()]
    lines = ["BEGIN;"]
    seen_sources = set()
    for r in records:
        code = r.get("source") or "seed-demo"
        if code not in seen_sources:
            seen_sources.add(code)
            name, licence, home = SOURCES.get(code, (code, r.get("licence") or "unknown", None))
            lines.append(
                "INSERT INTO dictionary_source (code, name, licence, homepage) VALUES "
                f"({q(code)}, {q(name)}, {q(licence)}, {q(home)}) ON CONFLICT (code) DO NOTHING;")
            lines.append(
                "INSERT INTO import_job (source_code, status, rows_in) VALUES "
                f"({q(code)}, 'running', {len(records)});")
        lines.append(
            "INSERT INTO dictionary_entry (source_id, headword, lemma, language,"
            " phonetic_uk, phonetic_us, frequency_rank)\n"
            f"SELECT id, {q(r['headword'])}, {q(r.get('lemma') or r['headword'].lower())},"
            f" {q(r.get('language', 'en'))}, {q(r.get('phonetic_uk') or r.get('phonetic'))},"
            f" {q(r.get('phonetic_us') or r.get('phonetic'))},"
            f" {r.get('frequency_rank') or 'NULL'}"
            f" FROM dictionary_source WHERE code = {q(code)}\n"
            "ON CONFLICT (source_id, headword, language) DO NOTHING;")
        for order, s in enumerate(r.get("senses") or []):
            lines.append(
                "INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en,"
                " definition_zh, example_en, synonyms, antonyms, collocations, sense_order)\n"
                f"SELECT e.id, {q(s.get('part_of_speech') or 'unknown')}, {q(s['definition_en'])},"
                f" {q(s.get('definition_zh'))}, {q(s.get('example_en'))},"
                f" {arr(s.get('synonyms'))}, {arr(s.get('antonyms'))},"
                f" {arr(s.get('collocations'))}, {order}\n"
                "FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id\n"
                f"WHERE src.code = {q(code)} AND e.headword = {q(r['headword'])}\n"
                "  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id"
                f" AND s2.part_of_speech = {q(s.get('part_of_speech') or 'unknown')}"
                f" AND s2.definition_en = {q(s['definition_en'])});")
        for form in r.get("forms") or []:
            name = form["form"] if isinstance(form, dict) else form
            ftype = form.get("form_type") if isinstance(form, dict) else None
            lines.append(
                "INSERT INTO word_form (form, lemma, language, form_type) VALUES "
                f"({q(name)}, {q(r.get('lemma') or r['headword'].lower())}, 'en', {q(ftype)})"
                " ON CONFLICT (form, lemma, language) DO NOTHING;")
    lines.append("UPDATE import_job SET status='done', finished_at=now()"
                 " WHERE status='running';")
    lines.append("COMMIT;")
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"records={len(records)} sql={dst}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
