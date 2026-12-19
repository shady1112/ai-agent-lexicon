#!/usr/bin/env python3
"""Unit tests for the ETL normalizer/loader (no database needed).

Run: python3 -m unittest scripts/etl/test_etl.py
     (or: python3 scripts/etl/test_etl.py)
The PostgreSQL side (migrations + COPY load + idempotent re-run) is covered
by the CI `etl` job against the committed ECDICT sample.
"""
import json
import pathlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import ecdict_import as ec  # noqa: E402
import load_jsonl as lj  # noqa: E402
import embed_senses as es  # noqa: E402


def row(**kw):
    base = {"word": "run", "phonetic": "rʌn", "definition": "", "translation": "",
            "pos": "", "collins": "", "oxford": "", "tag": "", "bnc": "0",
            "frq": "202", "exchange": "", "detail": "", "audio": ""}
    base.update(kw)
    return base


class NormalizeTest(unittest.TestCase):
    def test_pos_split_and_merge(self):
        rec = ec.normalize(row(
            definition="n. a regular trip\\nv. move fast",
            translation="n. 跑, 赛跑\\nvi. 跑, 奔跑\\nvt. 使跑, 运行\\n[计] 运行",
            exchange="p:ran/i:running/d:run/0:run/1:d/3:runs/s:runs"))
        self.assertEqual(rec["lemma"], "run")
        self.assertEqual(rec["frequency_rank"], 202)
        by_pos = {s["part_of_speech"]: s for s in rec["senses"] if not s.get("register")}
        self.assertEqual(by_pos["noun"]["definition_en"], "a regular trip")
        self.assertEqual(by_pos["noun"]["definition_zh"], "跑, 赛跑")
        # vi + vt merge into one verb sense; English verb gloss joins it.
        self.assertEqual(by_pos["verb"]["definition_en"], "move fast")
        self.assertIn("使跑", by_pos["verb"]["definition_zh"])
        domain = [s for s in rec["senses"] if s.get("register")]
        self.assertEqual(domain[0]["register"], "计")
        self.assertIsNone(domain[0]["definition_en"])
        forms = {(f["form"], f["form_type"]) for f in rec["forms"]}
        self.assertIn(("ran", "past"), forms)
        self.assertIn(("running", "present participle"), forms)
        # self-form (d:run) and duplicate runs (3:/s:) collapse.
        self.assertNotIn("run", {f["form"] for f in rec["forms"]})
        self.assertEqual([f["form"] for f in rec["forms"]].count("runs"), 2)

    def test_lemma_override_ran_children(self):
        ran = ec.normalize(row(word="ran", translation="run的过去式",
                               definition="v move fast by using one's feet",
                               exchange="0:run/1:p/s:rans"))
        self.assertEqual(ran["lemma"], "run")
        self.assertEqual(ran["forms"][0], {"form": "ran", "form_type": "past"})
        self.assertEqual(ran["senses"][0]["part_of_speech"], "verb")
        children = ec.normalize(row(word="children", translation="pl. 孩子, 孩子们",
                                    exchange="0:child/1:s/s:childrens"))
        self.assertEqual(children["lemma"], "child")
        self.assertEqual(children["forms"][0]["form_type"], "plural")
        self.assertEqual(children["senses"][0]["part_of_speech"], "noun")

    def test_chinese_only_row_keeps_en_null(self):
        rec = ec.normalize(row(word="apple", definition="",
                               translation="n. 苹果\\n[医] 苹果", frq="0"))
        self.assertIsNone(rec["senses"][0]["definition_en"])
        self.assertEqual(rec["senses"][0]["definition_zh"], "苹果")
        self.assertIsNone(rec["frequency_rank"])

    def test_empty_row_dropped(self):
        self.assertIsNone(ec.normalize(row(word="zzz", translation="", definition="")))
        self.assertIsNone(ec.normalize(row(word="  ", translation="n. x")))


class LoaderTest(unittest.TestCase):
    def _write_jsonl(self, records):
        tmp = tempfile.NamedTemporaryFile("w", suffix=".jsonl", delete=False,
                                          encoding="utf-8")
        for rec in records:
            tmp.write(json.dumps(rec, ensure_ascii=False) + "\n")
        tmp.close()
        return pathlib.Path(tmp.name)

    def _record(self, headword="run"):
        return {"source": "ecdict", "headword": headword, "lemma": headword,
                "language": "en", "phonetic_uk": "rʌn", "phonetic_us": "rʌn",
                "frequency_rank": 202,
                "forms": [{"form": "ran", "form_type": "past"}],
                "senses": [{"part_of_speech": "verb",
                            "definition_en": "move fast; it's quick",
                            "definition_zh": "跑\t快",
                            "example_en": None, "synonyms": ["dash"],
                            "antonyms": [], "collocations": [],
                            "register": None}]}

    def test_copy_generation_and_dedupe(self):
        src = self._write_jsonl([self._record(), self._record(),
                                 self._record("bank")])
        with tempfile.TemporaryDirectory() as td:
            out_dir = pathlib.Path(td) / "load"
            stats = lj.collections.Counter()
            lj.generate_copy(src, out_dir, batch_size=1, offset=0, limit=0,
                             resume_from_batch=0, dry_run=False, stats=stats)
            self.assertEqual(stats["records"], 2)
            self.assertEqual(stats["duplicate_entries"], 1)
            self.assertEqual(stats["batches"], 2)
            entries = (out_dir / "entries.tsv").read_text(encoding="utf-8")
            senses = (out_dir / "senses.tsv").read_text(encoding="utf-8")
            load_sql = (out_dir / "load.sql").read_text(encoding="utf-8")
            self.assertEqual(len(entries.strip().splitlines()), 2)
            self.assertIn("跑\\t快", senses)          # tab escaped for COPY
            self.assertIn('{"dash"}', senses)
            self.assertIn("checkpoint_batch", load_sql)
            self.assertIn("import_job", load_sql)
            self.assertIn("ON CONFLICT (source_id, headword, language) DO UPDATE",
                          load_sql)
            manifest = json.loads((out_dir / "manifest.json").read_text())
            self.assertEqual(manifest["records"], 2)
            self.assertEqual(len(manifest["input_sha256"]), 64)

    def test_sql_generation_escapes_quotes(self):
        src = self._write_jsonl([self._record()])
        with tempfile.TemporaryDirectory() as td:
            out = pathlib.Path(td) / "load.sql"
            stats = lj.collections.Counter()
            lj.generate_sql(src, out, batch_size=10, offset=0, limit=0,
                            dry_run=False, stats=stats)
            sql = out.read_text(encoding="utf-8")
            self.assertIn("it''s quick", sql)
            self.assertIn("BEGIN;", sql)
            self.assertIn("COMMIT;", sql)

    def test_dry_run_writes_nothing(self):
        src = self._write_jsonl([self._record()])
        with tempfile.TemporaryDirectory() as td:
            out_dir = pathlib.Path(td) / "load"
            stats = lj.collections.Counter()
            lj.generate_copy(src, out_dir, batch_size=10, offset=0, limit=0,
                             resume_from_batch=0, dry_run=True, stats=stats)
            self.assertFalse(out_dir.exists())
            self.assertEqual(stats["records"], 1)


class EmbedSensesTest(unittest.TestCase):
    """Stage 2: hashing-vector spec (shared with Java), sense text, API parsing."""

    def test_sense_text_canonical(self):
        self.assertEqual(
            es.sense_text("run", "verb", "to move fast", "跑", "She runs."),
            "run (verb) to move fast 跑 She runs.")
        self.assertEqual(es.sense_text("apple", "noun", None, "苹果", None),
                         "apple (noun) 苹果")

    def test_hash_embed_deterministic_unit_norm(self):
        v1 = es.hash_embed("serendipity luck chance")
        v2 = es.hash_embed("serendipity luck chance")
        self.assertEqual(v1, v2)
        self.assertEqual(len(v1), 1024)
        self.assertAlmostEqual(sum(x * x for x in v1), 1.0, places=6)
        # Cross-language fixture: HashEmbeddingClientTest asserts the same
        # buckets/values, so Python-stored and Java-query vectors align.
        nonzero = {i: round(x, 6) for i, x in enumerate(v1) if x}
        self.assertEqual(nonzero, {705: 0.57735, 880: -0.57735, 909: 0.57735})

    def test_hash_embed_overlap_not_semantics(self):
        def cos(a, b):
            return sum(x * y for x, y in zip(a, b))
        sense = es.hash_embed("serendipity (noun) finding something valuable by chance")
        self.assertGreater(cos(es.hash_embed("finding valuable chance"), sense), 0.3)
        # Synonyms without shared tokens score ~0: demo vectors, not semantics.
        self.assertAlmostEqual(cos(es.hash_embed("unexpected fortunate discovery"),
                                   sense), 0.0, places=6)
        self.assertEqual(es.hash_embed(""), [0.0] * 1024)
        self.assertGreater(cos(es.hash_embed("意外发现"), es.hash_embed("意外发现美好事物")), 0.3)

    def test_content_hash_stable(self):
        self.assertEqual(es.content_hash("run (verb) 跑"),
                         es.content_hash("run (verb) 跑"))
        self.assertEqual(len(es.content_hash("x")), 64)

    def test_estimate_tokens_order_of_magnitude(self):
        self.assertEqual(es.estimate_tokens(""), 0)
        self.assertGreater(es.estimate_tokens("the luck of finding something"), 3)
        self.assertGreater(es.estimate_tokens("意外发现美好事物的运气"), 3)

    def test_parse_embedding_response_orders_and_validates(self):
        payload = {"data": [{"index": 1, "embedding": [0.0, 1.0]},
                            {"index": 0, "embedding": [1.0, 0.0]}]}
        self.assertEqual(es.parse_embedding_response(payload, 2, 2),
                         [[1.0, 0.0], [0.0, 1.0]])
        with self.assertRaises(ValueError):
            es.parse_embedding_response(payload, 3, 2)
        with self.assertRaises(ValueError):
            es.parse_embedding_response(payload, 2, 1024)

    def test_embedding_request_dimensions_switch(self):
        # Default (SiliconFlow BAAI/bge-m3): no dimensions parameter --
        # bge-m3 rejects it (live-verified 2026-12-19, native 1024 dims).
        body = es.build_embedding_request("BAAI/bge-m3", ["run"], 1024, False)
        self.assertEqual(body, {"model": "BAAI/bge-m3", "input": ["run"]})
        # Zhipu embedding-3 path: dimensions explicitly enabled so it
        # returns 1024 instead of its 2048 default.
        body = es.build_embedding_request("embedding-3", ["run"], 1024, True)
        self.assertEqual(body["dimensions"], 1024)

    def test_zhipu_empty_balance_429_not_retryable(self):
        # Live-verified 2026-12-18: zero-balance embedding -> 429/1113.
        self.assertFalse(es.is_retryable_error(
            429, '{"error":{"code":"1113","message":"balance"}}'))
        self.assertTrue(es.is_retryable_error(
            429, '{"error":{"code":"1305","message":"rate limit"}}'))
        self.assertTrue(es.is_retryable_error(503, ""))
        self.assertFalse(es.is_retryable_error(401, ""))


if __name__ == "__main__":
    unittest.main()
