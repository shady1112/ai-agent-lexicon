#!/usr/bin/env python3
"""Retrieval spot checks over canonical JSONL, without a database.

Simulates the service lookup chain on the normalized data set:
  exact headword -> word-form resolution (ran -> run) -> keyword search over
  English definitions; invented words must come back as not-found (the agent
  then answers "not in the dictionary" without calling the LLM).

Usage:
    python3 scripts/etl/spot_check.py data/processed/ecdict.jsonl
    python3 scripts/etl/spot_check.py data/processed/ecdict.jsonl \
        --words run,bank,serendipity --forms ran,children \
        --unknown flibbertyzx --keyword "unexpected fortunate discovery"

Streams the file once and only retains the requested entries plus the top
keyword candidates, so it runs on the full 770k-row JSONL in seconds.
The same checks against PostgreSQL live in the CI `etl` job (sample scale)
and are documented in scripts/etl/README.md for a full local import.
"""
import argparse
import json
import pathlib
import re
import sys

DEFAULT_WORDS = ["run", "bank", "light", "set", "apple", "computer",
                 "serendipity", "resilient", "child"]
DEFAULT_FORMS = ["ran", "children", "running", "better"]
DEFAULT_UNKNOWN = ["flibbertyzx", "qwzxunreal"]
DEFAULT_KEYWORD = "unexpected fortunate discovery"
STOP = {"a", "an", "the", "of", "to", "or", "and", "in", "by", "for", "with"}


def tokens(text):
    return {t for t in re.findall(r"[a-z]+", (text or "").lower()) if t not in STOP}


def summarize(rec):
    senses = []
    for s in rec.get("senses") or []:
        senses.append({
            "pos": s.get("part_of_speech"),
            "en": (s.get("definition_en") or "")[:160] or None,
            "zh": (s.get("definition_zh") or "")[:120] or None,
            "register": s.get("register"),
        })
    return {"headword": rec["headword"], "lemma": rec.get("lemma"),
            "phonetic": rec.get("phonetic_uk"),
            "frequency_rank": rec.get("frequency_rank"),
            "forms": rec.get("forms") or [], "senses": senses}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("input", help="canonical JSONL (e.g. data/processed/ecdict.jsonl)")
    ap.add_argument("--words", default=",".join(DEFAULT_WORDS))
    ap.add_argument("--forms", default=",".join(DEFAULT_FORMS))
    ap.add_argument("--unknown", default=",".join(DEFAULT_UNKNOWN))
    ap.add_argument("--keyword", default=DEFAULT_KEYWORD)
    ap.add_argument("--top", type=int, default=5)
    args = ap.parse_args()

    words = [w.strip().lower() for w in args.words.split(",") if w.strip()]
    forms = [w.strip().lower() for w in args.forms.split(",") if w.strip()]
    unknown = [w.strip().lower() for w in args.unknown.split(",") if w.strip()]
    wanted = set(words) | set(forms) | set(unknown)
    keyword_tokens = tokens(args.keyword)

    exact = {}
    form_to_lemma = {}
    keyword_hits = []  # (score, headword)
    total = 0
    with pathlib.Path(args.input).open(encoding="utf-8") as fin:
        for line in fin:
            if not line.strip():
                continue
            total += 1
            rec = json.loads(line)
            headword = rec["headword"].lower()
            if headword in wanted:
                exact[headword] = rec
            for form in rec.get("forms") or []:
                name = (form["form"] if isinstance(form, dict) else form).lower()
                if name in wanted:
                    form_to_lemma.setdefault(name, rec.get("lemma") or headword)
            if keyword_tokens:
                score = 0
                for s in rec.get("senses") or []:
                    score = max(score, len(keyword_tokens & tokens(s.get("definition_en"))))
                if score:
                    keyword_hits.append((score, rec["headword"]))
    keyword_hits.sort(key=lambda item: (-item[0], item[1]))

    report = {
        "input": args.input, "entries_scanned": total,
        "exact": {w: summarize(exact[w]) if w in exact else None for w in words},
        "forms": {f: {"exact_headword": f in exact,
                      "resolves_to": form_to_lemma.get(f),
                      "entry": summarize(exact[f]) if f in exact else None}
                  for f in forms},
        "unknown": {u: {"found": u in exact or u in form_to_lemma} for u in unknown},
        "keyword": {"query": args.keyword,
                    "top": [{"headword": h, "token_overlap": s}
                            for s, h in keyword_hits[:args.top]]},
    }
    print(json.dumps(report, ensure_ascii=False, indent=2))
    failures = [w for w in words if w not in exact]
    failures += [u for u in unknown if report["unknown"][u]["found"]]
    if failures:
        print(f"spot check failures: {failures}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
