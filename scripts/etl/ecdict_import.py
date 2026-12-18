#!/usr/bin/env python3
"""Download ECDICT (MIT) and normalize it to canonical JSONL.

ECDICT: https://github.com/skywind3000/ECDICT (MIT License, verified against
the upstream LICENSE file). Default CSV:
https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv
(measured 2026-12-18: 66,009,548 bytes, 770,611 data rows.)

Upstream quirks this normalizer handles (measured on the full file):
  * the `pos` column is empty for every row -- part of speech is parsed from
    gloss-line prefixes instead ("n. ...", "vt. ...", WordNet-style "v ...");
  * ~79% of rows have no English definition, ~0% lack a Chinese gloss, so
    `definition_en` is legitimately null for most senses (never back-filled
    with Chinese text, which would poison English full-text search);
  * glosses are packed with literal "\\n" separators, one gloss per line;
  * domain-tagged Chinese glosses ("[医] ...", "[计] ...", ~442k lines) are
    kept as separate senses with `register` = the domain tag, ordered last;
  * `exchange` carries inflected forms (p/d/i/3/r/t/s), the lemma override
    (0:run on the "ran" row) and the headword's own form type (1:p = past).

Usage:
    # smoke test with the first 1000 usable rows
    python3 scripts/etl/ecdict_import.py --limit 1000 --out data/processed/ecdict-1k.jsonl
    # full download + normalize (raw CSV cached in data/raw/, git-ignored)
    python3 scripts/etl/ecdict_import.py --out data/processed/ecdict.jsonl
    # resume an interrupted normalize from its checkpoint file
    python3 scripts/etl/ecdict_import.py --out data/processed/ecdict.jsonl --resume
    # parse + statistics only, write nothing
    python3 scripts/etl/ecdict_import.py --dry-run
    # extract a small curated sample (the only ECDICT data committed to git)
    python3 scripts/etl/ecdict_import.py --words run,ran,child,children \
        --out data/sample/ecdict-sample.jsonl

Then load with scripts/etl/load_jsonl.py. Raw downloads and normalized output
land in data/raw/ and data/processed/ (both git-ignored); the 770k-row data
set is never committed.
"""
import argparse
import collections
import csv
import hashlib
import json
import pathlib
import re
import sys
import time
import unicodedata
import urllib.request

ECDICT_URL = "https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv"
ROOT = pathlib.Path(__file__).resolve().parents[2]

# ECDICT exchange codes: p=past, d=past participle, i=present participle,
# 3=third person singular, r=comparative, t=superlative, s=plural,
# 0=lemma, 1=form type of the headword itself.
EXCHANGE_TYPES = {
    "p": "past", "d": "past participle", "i": "present participle",
    "3": "third person singular", "r": "comparative", "t": "superlative",
    "s": "plural",
}

# Gloss-line POS prefixes -> canonical part_of_speech. Ambiguous upstream
# codes (p, r, un, na, alt, obs, comb, st, vbl, pla) fall through to
# "unknown" rather than guessing.
POS_MAP = {
    "n": "noun", "pl": "noun",
    "v": "verb", "vt": "verb", "vi": "verb", "imp": "verb", "aux": "verb",
    "a": "adjective", "adj": "adjective", "s": "adjective",
    "adv": "adverb", "prep": "preposition", "conj": "conjunction",
    "pron": "pronoun", "art": "article", "num": "numeral",
    "int": "interjection", "abbr": "abbreviation",
    "pref": "prefix", "suf": "suffix", "suff": "suffix",
}
# "n. gloss" / "vt. gloss" (ECDICT style) or "v gloss" (WordNet style, only
# for unambiguous one/two-letter codes so plain sentences are not misparsed).
POS_DOT_RE = re.compile(r"^([A-Za-z]{1,5})\.\s+(.*)$", re.S)
POS_BARE_RE = re.compile(r"^(n|v|a|s|adv)\s+(.*)$", re.S)
DOMAIN_RE = re.compile(r"^\[([^\]]{1,8})\]\s*(.*)$", re.S)
MAX_GLOSSES_PER_POS = 12
MAX_GLOSS_CHARS = 2000


def _clean(text: str) -> str:
    return unicodedata.normalize("NFC", text or "").strip()


def parse_exchange(exchange: str, headword: str):
    """Return (lemma_override, own_form_type, [{form, form_type}, ...])."""
    lemma_override = None
    own_type = None
    forms = []
    seen = set()
    for part in (exchange or "").split("/"):
        if ":" not in part:
            continue
        code, form = part.split(":", 1)
        form = _clean(form)
        if not form:
            continue
        if code == "0":
            lemma_override = form.lower()
        elif code == "1":
            own_type = EXCHANGE_TYPES.get(form)
        elif code in EXCHANGE_TYPES:
            key = (form.lower(), EXCHANGE_TYPES[code])
            if key not in seen and form.lower() != headword.lower():
                seen.add(key)
                forms.append({"form": form, "form_type": EXCHANGE_TYPES[code]})
    return lemma_override, own_type, forms


def split_glosses(text: str):
    """Split a packed gloss field into POS buckets and domain-tagged lines.

    Returns (by_pos: OrderedDict pos -> [gloss], domain: [(tag, gloss)]).
    """
    by_pos = collections.OrderedDict()
    domain = []
    for raw in (text or "").split("\\n"):
        line = _clean(raw)
        if not line:
            continue
        m = DOMAIN_RE.match(line)
        if m and m.group(2).strip():
            domain.append((m.group(1), _clean(m.group(2))[:MAX_GLOSS_CHARS]))
            continue
        pos, gloss = "unknown", line
        m = POS_DOT_RE.match(line)
        if m and m.group(1).lower() in POS_MAP:
            pos, gloss = POS_MAP[m.group(1).lower()], _clean(m.group(2))
        else:
            m = POS_BARE_RE.match(line)
            if m:
                pos, gloss = POS_MAP[m.group(1)], _clean(m.group(2))
        if not gloss:
            continue
        bucket = by_pos.setdefault(pos, [])
        gloss = gloss[:MAX_GLOSS_CHARS]
        if gloss not in bucket and len(bucket) < MAX_GLOSSES_PER_POS:
            bucket.append(gloss)
    return by_pos, domain


def normalize(row: dict):
    """Map one ECDICT CSV row to the canonical entry record, or None."""
    headword = _clean(row.get("word"))
    if not headword:
        return None
    en_by_pos, _ = split_glosses(row.get("definition"))
    zh_by_pos, domain = split_glosses(row.get("translation"))
    if not en_by_pos and not zh_by_pos and not domain:
        return None

    lemma_override, own_type, forms = parse_exchange(row.get("exchange") or "", headword)
    lemma = lemma_override or headword.lower()
    if lemma != headword.lower():
        # ran -> run, children -> child: make the headword itself resolvable.
        forms.insert(0, {"form": headword, "form_type": own_type or "inflected form"})

    # A lone prefix-less gloss on one side (e.g. ran: zh "run的过去式" next to
    # English verb definitions) belongs to the other side's first POS sense,
    # not to a leading "unknown" sense of its own.
    if set(zh_by_pos) == {"unknown"} and en_by_pos:
        zh_by_pos[next(iter(en_by_pos))] = zh_by_pos.pop("unknown")
    if set(en_by_pos) == {"unknown"} and zh_by_pos:
        en_by_pos[next(iter(zh_by_pos))] = en_by_pos.pop("unknown")

    # Chinese gloss order drives sense order (it is the richer field);
    # English-only parts of speech follow; domain senses go last.
    pos_order = list(zh_by_pos) + [p for p in en_by_pos if p not in zh_by_pos]
    senses = []
    for pos in pos_order:
        senses.append({
            "part_of_speech": pos,
            "definition_en": "; ".join(en_by_pos.get(pos, [])) or None,
            "definition_zh": "；".join(zh_by_pos.get(pos, [])) or None,
        })
    seen_domain = set()
    for tag, gloss in domain:
        if (tag, gloss) in seen_domain:
            continue
        seen_domain.add((tag, gloss))
        senses.append({
            "part_of_speech": "unknown",
            "definition_en": None,
            "definition_zh": gloss,
            "register": tag,
        })

    frq = (row.get("frq") or "").strip()
    phonetic = _clean(row.get("phonetic")) or None
    return {
        "source": "ecdict",
        "licence": "MIT",
        "headword": headword,
        "lemma": lemma,
        "language": "en",
        "phonetic_uk": phonetic,
        "phonetic_us": phonetic,
        "frequency_rank": int(frq) if frq.isdigit() and int(frq) > 0 else None,
        "forms": forms,
        "senses": senses,
    }


def sha256_of(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--csv", help="existing ecdict.csv path (skip download)")
    ap.add_argument("--url", default=ECDICT_URL)
    ap.add_argument("--download", action="store_true",
                    help="re-download even if the cached CSV exists")
    ap.add_argument("--expected-sha256", help="fail if the CSV checksum differs")
    ap.add_argument("--limit", type=int, default=0, help="max kept rows (0 = all)")
    ap.add_argument("--words", help="comma-separated headwords to keep (sample extraction)")
    ap.add_argument("--batch-size", type=int, default=50000,
                    help="rows between checkpoint writes / progress lines")
    ap.add_argument("--resume", action="store_true",
                    help="continue from <out>.checkpoint.json, appending to <out>")
    ap.add_argument("--dry-run", action="store_true",
                    help="parse and report statistics; write no output")
    ap.add_argument("--out", default=str(ROOT / "data/processed/ecdict.jsonl"))
    ap.add_argument("--stats-out", help="also write the stats JSON to this path")
    args = ap.parse_args()

    csv_path = pathlib.Path(args.csv) if args.csv else ROOT / "data/raw/ecdict.csv"
    if not args.csv and (args.download or not csv_path.exists()):
        csv_path.parent.mkdir(parents=True, exist_ok=True)
        print(f"downloading {args.url} -> {csv_path}", file=sys.stderr)
        urllib.request.urlretrieve(args.url, csv_path)
    if not csv_path.exists():
        print(f"error: CSV not found: {csv_path}", file=sys.stderr)
        return 2
    csv_sha = sha256_of(csv_path)
    if args.expected_sha256 and args.expected_sha256.lower() != csv_sha:
        print(f"error: sha256 mismatch: got {csv_sha}", file=sys.stderr)
        return 2

    out = pathlib.Path(args.out)
    checkpoint_path = pathlib.Path(str(out) + ".checkpoint.json")
    words = {w.strip().lower() for w in args.words.split(",") if w.strip()} if args.words else None

    stats = collections.Counter()
    pos_counts = collections.Counter()
    skip_rows = 0
    if args.resume and not args.dry_run:
        if not checkpoint_path.exists() or not out.exists():
            print("error: --resume needs an existing output + checkpoint", file=sys.stderr)
            return 2
        ckpt = json.loads(checkpoint_path.read_text(encoding="utf-8"))
        if ckpt.get("csv_sha256") != csv_sha:
            print("error: checkpoint CSV checksum differs; refusing to resume",
                  file=sys.stderr)
            return 2
        if ckpt.get("done"):
            print(f"already complete: {ckpt}")
            return 0
        skip_rows = ckpt["rows_read"]
        stats.update(ckpt.get("stats", {}))
        pos_counts.update(ckpt.get("pos_counts", {}))
        # A killed run may have flushed buffered lines past the checkpoint;
        # truncate back to exactly the checkpointed kept count so resume
        # never duplicates records.
        kept = stats["kept"]
        with out.open("r+b") as fh:
            offset = 0
            for _ in range(kept):
                line = fh.readline()
                if not line:
                    print("error: output shorter than checkpoint; refusing to resume",
                          file=sys.stderr)
                    return 2
                offset += len(line)
            fh.truncate(offset)
        print(f"resuming after {skip_rows} rows (kept={kept})", file=sys.stderr)

    def write_checkpoint(done: bool):
        if args.dry_run:
            return
        checkpoint_path.parent.mkdir(parents=True, exist_ok=True)
        checkpoint_path.write_text(json.dumps({
            "csv": str(csv_path), "csv_sha256": csv_sha, "out": str(out),
            "rows_read": stats["rows_read"], "done": done,
            "stats": dict(stats), "pos_counts": dict(pos_counts),
        }, ensure_ascii=False, indent=2), encoding="utf-8")

    started = time.time()
    fout = None
    if not args.dry_run:
        out.parent.mkdir(parents=True, exist_ok=True)
        fout = out.open("a" if args.resume else "w", encoding="utf-8")
    try:
        with csv_path.open(encoding="utf-8", newline="") as fin:
            reader = csv.DictReader(fin)
            for index, row in enumerate(reader):
                if index < skip_rows:
                    continue
                stats["rows_read"] += 1
                if words is not None and _clean(row.get("word")).lower() not in words:
                    stats["filtered_out"] += 1
                    continue
                rec = normalize(row)
                if rec is None:
                    stats["dropped_no_gloss"] += 1
                    continue
                stats["kept"] += 1
                stats["senses"] += len(rec["senses"])
                stats["forms"] += len(rec["forms"])
                stats["domain_senses"] += sum(1 for s in rec["senses"] if s.get("register"))
                stats["senses_with_en"] += sum(1 for s in rec["senses"] if s["definition_en"])
                stats["senses_with_zh"] += sum(1 for s in rec["senses"] if s["definition_zh"])
                if rec["lemma"] != rec["headword"].lower():
                    stats["lemma_overrides"] += 1
                for s in rec["senses"]:
                    pos_counts[s["part_of_speech"]] += 1
                if fout is not None:
                    fout.write(json.dumps(rec, ensure_ascii=False) + "\n")
                if stats["rows_read"] % args.batch_size == 0:
                    if fout is not None:
                        fout.flush()
                    write_checkpoint(done=False)
                    print(f"... rows_read={stats['rows_read']} kept={stats['kept']} "
                          f"elapsed={time.time() - started:.1f}s", file=sys.stderr)
                if args.limit and stats["kept"] >= args.limit:
                    break
    finally:
        if fout is not None:
            fout.close()
    # A --limit/--words run is a partial extract, not a resumable full pass.
    write_checkpoint(done=not (args.limit or words))

    result = {
        "source_url": args.url, "csv": str(csv_path),
        "csv_bytes": csv_path.stat().st_size, "csv_sha256": csv_sha,
        "out": None if args.dry_run else str(out),
        "out_bytes": None if args.dry_run else out.stat().st_size,
        "elapsed_seconds": round(time.time() - started, 2),
        **dict(stats),
        "pos_counts": dict(pos_counts.most_common()),
    }
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if args.stats_out:
        p = pathlib.Path(args.stats_out)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
