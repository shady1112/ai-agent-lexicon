#!/usr/bin/env python3
"""Normalize a Wiktextract (kaikki.org) JSONL dump into canonical JSONL.

Usage:
    python3 wiktextract_import.py data/raw/kaikki-en.jsonl data/processed/entries.jsonl

Input records (one JSON object per line) carry fields such as:
    word, pos, sounds[].ipa, senses[].glosses, senses[].examples[].text,
    forms[].form, etymology_text
Output records match the dictionary_entry / dictionary_sense model.
This is a skeleton: extend field mapping per language edition as needed.
"""
import json
import sys


def normalize(record: dict) -> dict | None:
    word = (record.get("word") or "").strip()
    if not word:
        return None
    senses = []
    for sense in record.get("senses") or []:
        glosses = sense.get("glosses") or []
        if not glosses:
            continue
        examples = sense.get("examples") or []
        senses.append({
            "part_of_speech": record.get("pos") or "unknown",
            "definition_en": glosses[0],
            "example_en": examples[0].get("text") if examples else None,
            "synonyms": [s.get("word") for s in sense.get("synonyms") or [] if s.get("word")],
            "antonyms": [s.get("word") for s in sense.get("antonyms") or [] if s.get("word")],
        })
    if not senses:
        return None
    ipa = None
    for sound in record.get("sounds") or []:
        if sound.get("ipa"):
            ipa = sound["ipa"]
            break
    return {
        "source": "wiktextract",
        "headword": word,
        "lemma": word.lower(),
        "language": record.get("lang_code") or "en",
        "phonetic": ipa,
        "forms": [f.get("form") for f in record.get("forms") or [] if f.get("form")],
        "senses": senses,
    }


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    src, dst = sys.argv[1], sys.argv[2]
    kept = dropped = 0
    with open(src, encoding="utf-8") as fin, open(dst, "w", encoding="utf-8") as fout:
        for line in fin:
            line = line.strip()
            if not line:
                continue
            out = normalize(json.loads(line))
            if out is None:
                dropped += 1
                continue
            fout.write(json.dumps(out, ensure_ascii=False) + "\n")
            kept += 1
    print(f"kept={kept} dropped={dropped}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
