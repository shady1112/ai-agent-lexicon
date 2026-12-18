#!/usr/bin/env python3
"""Generate the Flyway seed migration (V3) from data/seed/seed-entries.jsonl.

The seed set is small, project-authored example data (MIT) so the app answers
real lookups out of the box. For full coverage import ECDICT / Wiktextract
(see ecdict_import.py and wiktextract_import.py) instead of growing this file.

Usage: python3 scripts/etl/generate_seed_migration.py
"""
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "data/seed/seed-entries.jsonl"
DST = ROOT / "src/main/resources/db/migration/V3__seed_entries.sql"


def q(value):
    if value is None:
        return "NULL"
    return "'" + str(value).replace("'", "''") + "'"


def arr(values):
    if not values:
        return "'{}'"
    inner = ",".join('"' + str(v).replace('"', '\\"') + '"' for v in values)
    return "'{" + inner.replace("'", "''") + "}'"


def main() -> int:
    records = [json.loads(line) for line in SRC.read_text(encoding="utf-8").splitlines() if line.strip()]
    lines = [
        "-- Seed entries generated from data/seed/seed-entries.jsonl by",
        "-- scripts/etl/generate_seed_migration.py. Project-authored example",
        "-- data (MIT); not a substitute for a full ECDICT/Wiktextract import.",
        "INSERT INTO dictionary_source (code, name, licence, homepage) VALUES",
        "  ('seed-demo', 'Project seed entries (example data)', 'MIT', NULL)",
        "ON CONFLICT (code) DO NOTHING;",
        "",
    ]
    for r in records:
        lines.append(
            "INSERT INTO dictionary_entry (source_id, headword, lemma, language,"
            " phonetic_uk, phonetic_us, frequency_rank)\n"
            f"SELECT id, {q(r['headword'])}, {q(r['lemma'])}, {q(r.get('language','en'))},"
            f" {q(r.get('phonetic_uk'))}, {q(r.get('phonetic_us'))}, {r.get('frequency_rank') or 'NULL'}"
            " FROM dictionary_source WHERE code = 'seed-demo'\n"
            "ON CONFLICT (source_id, headword, language) DO NOTHING;"
        )
        for order, s in enumerate(r["senses"]):
            lines.append(
                "INSERT INTO dictionary_sense (entry_id, part_of_speech, definition_en,"
                " definition_zh, example_en, synonyms, antonyms, collocations, sense_order)\n"
                f"SELECT e.id, {q(s['part_of_speech'])}, {q(s['definition_en'])},"
                f" {q(s.get('definition_zh'))}, {q(s.get('example_en'))},"
                f" {arr(s.get('synonyms'))}, {arr(s.get('antonyms'))},"
                f" {arr(s.get('collocations'))}, {order}\n"
                "FROM dictionary_entry e JOIN dictionary_source src ON src.id = e.source_id\n"
                f"WHERE src.code = 'seed-demo' AND e.headword = {q(r['headword'])}\n"
                "  AND NOT EXISTS (SELECT 1 FROM dictionary_sense s2 WHERE s2.entry_id = e.id"
                f" AND s2.part_of_speech = {q(s['part_of_speech'])}"
                f" AND s2.definition_en = {q(s['definition_en'])});"
            )
        for form in r.get("forms") or []:
            lines.append(
                "INSERT INTO word_form (form, lemma, language, form_type) VALUES "
                f"({q(form['form'])}, {q(r['lemma'])}, 'en', {q(form.get('form_type'))})"
                " ON CONFLICT (form, lemma, language) DO NOTHING;"
            )
    DST.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {DST} from {len(records)} seed entries")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
