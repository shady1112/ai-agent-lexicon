#!/usr/bin/env python3
"""Download ECDICT (MIT) and normalize it to canonical JSONL.

ECDICT: https://github.com/skywind3000/ECDICT (MIT License).
Default CSV: https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv
(~66 MB, ~770k rows; columns include word, phonetic, definition, translation,
pos, collins, oxford, tag, bnc, frq, exchange, detail, audio.)

Usage:
    # download + normalize everything
    python3 scripts/etl/ecdict_import.py --out data/processed/ecdict.jsonl
    # smoke test with the first 1000 usable rows
    python3 scripts/etl/ecdict_import.py --limit 1000 --out data/processed/ecdict-1k.jsonl
    # use an already-downloaded CSV
    python3 scripts/etl/ecdict_import.py --csv data/raw/ecdict.csv --out data/processed/ecdict.jsonl

Then load with scripts/etl/load_jsonl.py (generates SQL for psql).
Raw downloads land in data/raw/ (git-ignored); nothing copyrighted is bundled.
"""
import argparse
import csv
import json
import pathlib
import sys
import urllib.request

ECDICT_URL = "https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv"
ROOT = pathlib.Path(__file__).resolve().parents[2]

# ECDICT exchange codes: p=past, d=past participle, i=present participle,
# 3=third person singular, r=comparative, t=superlative, s=plural, 0=lemma, 1=variant
EXCHANGE_TYPES = {
    "p": "past", "d": "past participle", "i": "present participle",
    "3": "third person singular", "r": "comparative", "t": "superlative",
    "s": "plural/third person singular",
}


def parse_exchange(exchange: str):
    forms = []
    for part in (exchange or "").split("/"):
        if ":" not in part:
            continue
        code, form = part.split(":", 1)
        if code in EXCHANGE_TYPES and form.strip():
            forms.append({"form": form.strip(), "form_type": EXCHANGE_TYPES[code]})
    return forms


def normalize(row: dict):
    word = (row.get("word") or "").strip()
    translation = (row.get("translation") or "").strip()
    definition = (row.get("definition") or "").strip()
    if not word or not (translation or definition):
        return None
    # ECDICT packs multiple glosses with literal \n separators.
    zh = translation.replace("\\n", "；") or None
    en = definition.replace("\\n", "; ") or zh
    frq = (row.get("frq") or "").strip()
    return {
        "source": "ecdict",
        "licence": "MIT",
        "headword": word,
        "lemma": word.lower(),
        "language": "en",
        "phonetic_uk": (row.get("phonetic") or "").strip() or None,
        "phonetic_us": (row.get("phonetic") or "").strip() or None,
        "frequency_rank": int(frq) if frq.isdigit() and int(frq) > 0 else None,
        "forms": parse_exchange(row.get("exchange") or ""),
        "senses": [{
            "part_of_speech": (row.get("pos") or "unknown").strip() or "unknown",
            "definition_en": en,
            "definition_zh": zh,
            "example_en": None,
            "synonyms": [],
            "antonyms": [],
            "collocations": [],
        }],
    }


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--csv", help="existing ecdict.csv path (skip download)")
    ap.add_argument("--url", default=ECDICT_URL)
    ap.add_argument("--limit", type=int, default=0, help="max usable rows (0 = all)")
    ap.add_argument("--out", default=str(ROOT / "data/processed/ecdict.jsonl"))
    args = ap.parse_args()

    csv_path = pathlib.Path(args.csv) if args.csv else ROOT / "data/raw/ecdict.csv"
    if not args.csv and not csv_path.exists():
        csv_path.parent.mkdir(parents=True, exist_ok=True)
        print(f"downloading {args.url} -> {csv_path}", file=sys.stderr)
        urllib.request.urlretrieve(args.url, csv_path)

    out = pathlib.Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    kept = dropped = 0
    with csv_path.open(encoding="utf-8", newline="") as fin, \
            out.open("w", encoding="utf-8") as fout:
        for row in csv.DictReader(fin):
            rec = normalize(row)
            if rec is None:
                dropped += 1
                continue
            fout.write(json.dumps(rec, ensure_ascii=False) + "\n")
            kept += 1
            if args.limit and kept >= args.limit:
                break
    print(f"kept={kept} dropped={dropped} out={out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
