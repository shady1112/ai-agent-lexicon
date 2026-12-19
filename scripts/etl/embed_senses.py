#!/usr/bin/env python3
"""Batch-embed dictionary senses into pgvector (stage 2 hybrid retrieval).

Reads senses from PostgreSQL, embeds the canonical sense text
``headword (pos) definition_en definition_zh example_en`` and upserts into
``sense_embedding`` (Flyway V5). Standard library only; database access goes
through the ``psql`` CLI (same as the stage-1 loader), configured via the
usual PG* environment variables or --database-url.

Modes:
  hash    Offline deterministic bag-of-words hashing vectors. DEMO ONLY:
          these capture token overlap, NOT semantics -- a synonym with no
          shared tokens scores ~0. They exist so the full pgvector path
          (storage, HNSW, hybrid fusion, degradation) can be exercised
          with no API key and no cost. Model name: hash-demo-v1.
          The hashing spec is shared byte-for-byte with the Java
          HashEmbeddingClient, so query vectors line up with stored ones.
  openai  Any OpenAI-compatible /embeddings endpoint. Default target is
          SiliconFlow BAAI/bge-m3 (https://api.siliconflow.cn/v1, free
          tier but rate-limited; native 1024 dims; live-verified
          2026-12-19). bge-m3 does NOT accept the `dimensions` parameter
          (SiliconFlow supports it only on Qwen3 models), so it is not
          sent by default. Alternative: Zhipu embedding-3
          (--base-url https://open.bigmodel.cn/api/paas/v4
          --model embedding-3 --send-dimensions; dimensions
          256/512/1024/2048, batch <= 64, ~CNY 0.5 per million tokens,
          account needs balance). DeepSeek's API has no embedding
          endpoint (chat models only, verified 2026-12-18), so the
          generation and embedding providers are deliberately separate.
          A local model server works too, e.g. Ollama with bge-m3:
          --base-url http://localhost:11434/v1 --model bge-m3
          --allow-no-key. The API key comes from EMBEDDING_API_KEY only,
          never argv.

Semantics:
  * Batched by sense-id cursor; each batch is one upsert transaction and
    updates the embedding_job checkpoint row.
  * Idempotent / resumable: a sense whose stored content_hash matches the
    current sense text for the same model is skipped, so re-running after
    an interruption (or after a dictionary re-import) only embeds what is
    missing or changed. --force re-embeds everything.
  * --core-only embeds only frequency-ranked entries first (the ~42k core
    vocabulary, ~67k senses); run it before a full pass to get useful
    coverage for a fraction of the cost, the full pass then skips them.
  * --dry-run scans and reports sense/token/cost estimates, writing
    nothing and calling no API.

Examples:
  # offline demo vectors for seed + sample senses
  python3 scripts/etl/embed_senses.py --mode hash --limit 500
  # cost estimate for the full 866k-sense pass, no writes
  python3 scripts/etl/embed_senses.py --mode openai --dry-run
  # real embeddings, core vocabulary first, then everything
  EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai --core-only
  EMBEDDING_API_KEY=... python3 scripts/etl/embed_senses.py --mode openai
"""
import argparse
import csv
import hashlib
import io
import json
import math
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

HASH_MODEL = "hash-demo-v1"
DEFAULT_DIMENSION = 1024
_MODEL_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/-]*$")
_EN_TOKEN = re.compile(r"[a-z0-9]+")
_CJK_RUN = re.compile(r"[\u4e00-\u9fff]+")


# --------------------------------------------------------------------------
# Canonical sense text + hashing vectors (shared spec with Java)
# --------------------------------------------------------------------------

def sense_text(headword, part_of_speech, definition_en, definition_zh, example_en):
    """The exact text that gets embedded, in Python and in Java alike."""
    parts = [headword or "", f"({part_of_speech})" if part_of_speech else "",
             definition_en or "", definition_zh or "", example_en or ""]
    return re.sub(r"\s+", " ", " ".join(parts)).strip()


def content_hash(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def hash_tokens(text):
    """EN word tokens + CJK unigrams/bigrams, lowercased."""
    lowered = (text or "").lower()
    out = _EN_TOKEN.findall(lowered)
    for run in _CJK_RUN.findall(lowered):
        out.extend(run)
        out.extend(run[i:i + 2] for i in range(len(run) - 1))
    return out


def hash_embed(text, dimension=DEFAULT_DIMENSION):
    """Signed feature hashing (FNV-1a 32-bit), L2-normalized.

    NOT a semantic embedding: similarity == weighted token overlap.
    Must stay identical to HashEmbeddingClient.java.
    """
    vec = [0.0] * dimension
    for token in hash_tokens(text):
        h = 2166136261
        for byte in token.encode("utf-8"):
            h = ((h ^ byte) * 16777619) & 0xFFFFFFFF
        vec[h % dimension] += 1.0 if ((h >> 16) & 1) == 0 else -1.0
    norm = math.sqrt(sum(v * v for v in vec))
    if norm == 0.0:
        return vec
    return [v / norm for v in vec]


def estimate_tokens(text):
    """Rough embedding-token estimate (heuristic, expect +/-30%).

    English words ~1.3 tokens each (subword splitting), CJK characters
    ~0.7 tokens each, everything else ~4 chars/token. Good enough for
    cost order-of-magnitude; the provider's usage field is authoritative.
    """
    if not text:
        return 0
    en_words = len(re.findall(r"[A-Za-z]+", text))
    cjk_chars = sum(len(run) for run in _CJK_RUN.findall(text))
    other = max(0, len(text) - cjk_chars)
    return int(round(en_words * 1.3 + cjk_chars * 0.7 + other / 16.0))


# --------------------------------------------------------------------------
# Provider API (OpenAI-compatible /embeddings)
# --------------------------------------------------------------------------

def parse_embedding_response(payload, expected_count, dimension):
    """Validate + order an /embeddings response. Pure function for tests."""
    data = payload.get("data") if isinstance(payload, dict) else None
    if not isinstance(data, list) or len(data) != expected_count:
        raise ValueError(
            f"embedding response has {len(data) if isinstance(data, list) else 'no'} "
            f"items, expected {expected_count}")
    ordered = sorted(data, key=lambda item: item.get("index", 0))
    vectors = []
    for item in ordered:
        vec = item.get("embedding")
        if not isinstance(vec, list) or len(vec) != dimension:
            raise ValueError(
                f"embedding dimension {len(vec) if isinstance(vec, list) else 'missing'}"
                f" != configured {dimension}; check EMBEDDING_DIMENSION / dimensions param")
        vectors.append([float(v) for v in vec])
    return vectors


def is_retryable_error(status, body_text):
    """429/5xx retry, except Zhipu code 1113 (empty balance, live-verified
    2026-12-18): billing cannot be fixed by retrying, fail fast instead."""
    if status != 429 and status < 500:
        return False
    return status != 429 or '"1113"' not in (body_text or "")


def build_embedding_request(model, texts, dimension, send_dimensions):
    """Request body for /embeddings. Pure function for tests: the
    `dimensions` parameter is only included when explicitly enabled --
    bge-m3 (SiliconFlow/local) rejects it, Zhipu embedding-3 needs it to
    return 1024 instead of its 2048 default."""
    body = {"model": model, "input": texts}
    if send_dimensions:
        body["dimensions"] = dimension
    return body


class OpenAiEmbedder:
    def __init__(self, base_url, api_key, model, dimension,
                 send_dimensions=False, timeout=60, max_retries=5):
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.model = model
        self.dimension = dimension
        self.send_dimensions = send_dimensions
        self.timeout = timeout
        self.max_retries = max_retries
        self.usage_tokens = 0

    def embed_batch(self, texts):
        body = build_embedding_request(self.model, texts, self.dimension,
                                       self.send_dimensions)
        raw = json.dumps(body).encode("utf-8")
        last_error = None
        for attempt in range(self.max_retries + 1):
            request = urllib.request.Request(
                self.base_url + "/embeddings", data=raw, method="POST",
                headers={"Content-Type": "application/json",
                         **({"Authorization": f"Bearer {self.api_key}"}
                            if self.api_key else {})})
            try:
                with urllib.request.urlopen(request, timeout=self.timeout) as resp:
                    payload = json.loads(resp.read().decode("utf-8"))
                usage = payload.get("usage") or {}
                self.usage_tokens += int(usage.get("total_tokens")
                                         or usage.get("prompt_tokens") or 0)
                return parse_embedding_response(payload, len(texts), self.dimension)
            except urllib.error.HTTPError as e:
                last_error = e
                body_text = e.read().decode('utf-8', 'replace')
                if not is_retryable_error(e.code, body_text):
                    raise RuntimeError(
                        f"embedding provider HTTP {e.code}: "
                        f"{body_text[:300]}") from e
                retry_after = e.headers.get("Retry-After") if e.headers else None
                wait = min(float(retry_after), 60.0) if retry_after else min(2 ** attempt, 30)
            except (urllib.error.URLError, TimeoutError) as e:
                last_error = e
                wait = min(2 ** attempt, 30)
            if attempt < self.max_retries:
                print(f"  retry {attempt + 1}/{self.max_retries} after {wait:.0f}s "
                      f"({last_error})", file=sys.stderr)
                time.sleep(wait)
        raise RuntimeError(f"embedding provider failed after retries: {last_error}")


# --------------------------------------------------------------------------
# PostgreSQL access via psql
# --------------------------------------------------------------------------

class Psql:
    def __init__(self, database_url=None):
        self.base = ["psql", "-v", "ON_ERROR_STOP=1", "-q"]
        if database_url:
            self.base.append(database_url)

    def query_csv(self, sql):
        proc = subprocess.run(self.base + ["-c", sql], capture_output=True,
                              text=True, encoding="utf-8")
        if proc.returncode != 0:
            raise RuntimeError(f"psql query failed: {proc.stderr.strip()[:500]}")
        return list(csv.reader(io.StringIO(proc.stdout)))

    def scalar(self, sql):
        proc = subprocess.run(self.base + ["-At", "-c", sql], capture_output=True,
                              text=True, encoding="utf-8")
        if proc.returncode != 0:
            raise RuntimeError(f"psql failed: {proc.stderr.strip()[:500]}")
        return proc.stdout.strip()

    def execute_script(self, sql):
        proc = subprocess.run(self.base, input=sql, capture_output=True,
                              text=True, encoding="utf-8")
        if proc.returncode != 0:
            raise RuntimeError(f"psql script failed: {proc.stderr.strip()[:500]}")


def fetch_batch(psql, model, after_id, batch_size, core_only):
    core = "AND e.frequency_rank IS NOT NULL" if core_only else ""
    sql = (
        "COPY (SELECT s.id, e.headword, s.part_of_speech, "
        "coalesce(s.definition_en,''), coalesce(s.definition_zh,''), "
        "coalesce(s.example_en,''), coalesce(se.content_hash,'') "
        "FROM dictionary_sense s JOIN dictionary_entry e ON e.id = s.entry_id "
        f"LEFT JOIN sense_embedding se ON se.sense_id = s.id AND se.model = '{model}' "
        f"WHERE s.id > {int(after_id)} {core} ORDER BY s.id LIMIT {int(batch_size)}) "
        "TO STDOUT WITH (FORMAT csv)")
    rows = []
    for row in psql.query_csv(sql):
        if len(row) != 7:
            continue
        rows.append({"id": int(row[0]), "headword": row[1], "pos": row[2],
                     "definition_en": row[3], "definition_zh": row[4],
                     "example_en": row[5], "existing_hash": row[6]})
    return rows


def upsert_batch(psql, model, dimension, items):
    """items: list of (sense_id, content_hash, vector). One transaction.

    COPY into a temp staging table, then INSERT..SELECT upsert: parsing
    1024-float literals through INSERT VALUES is far slower at bulk scale.
    """
    lines = ["BEGIN;",
             "CREATE TEMP TABLE sense_embedding_stage ("
             "sense_id BIGINT, model VARCHAR(128), dimension INTEGER, "
             "embedding vector(1024), content_hash CHAR(64)) ON COMMIT DROP;",
             "COPY sense_embedding_stage FROM STDIN WITH (FORMAT csv);"]
    for sense_id, digest, vector in items:
        literal = "[" + ",".join(f"{v:.6g}" for v in vector) + "]"
        lines.append(f'{int(sense_id)},{model},{int(dimension)},"{literal}",{digest}')
    lines += ["\\.",
              "INSERT INTO sense_embedding (sense_id, model, dimension, embedding, content_hash) "
              "SELECT sense_id, model, dimension, embedding, content_hash "
              "FROM sense_embedding_stage "
              "ON CONFLICT (sense_id, model) DO UPDATE SET "
              "dimension = EXCLUDED.dimension, embedding = EXCLUDED.embedding, "
              "content_hash = EXCLUDED.content_hash, embedded_at = now();",
              "COMMIT;"]
    psql.execute_script("\n".join(lines) + "\n")


# --------------------------------------------------------------------------
# Main pipeline
# --------------------------------------------------------------------------

def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--mode", choices=["hash", "openai"], default="hash")
    ap.add_argument("--model", default=None,
                    help="default: hash-demo-v1 (hash) / BAAI/bge-m3 (openai)")
    ap.add_argument("--dimension", type=int, default=DEFAULT_DIMENSION,
                    help="must match the sense_embedding column (V5: 1024)")
    ap.add_argument("--base-url", default=os.environ.get(
        "EMBEDDING_BASE_URL", "https://api.siliconflow.cn/v1"))
    ap.add_argument("--allow-no-key", action="store_true",
                    help="local model servers (Ollama) need no API key")
    ap.add_argument("--send-dimensions", dest="send_dimensions",
                    action="store_true", default=False,
                    help="send the `dimensions` parameter (Zhipu embedding-3 / "
                         "Qwen3 only; bge-m3 rejects it, hence off by default)")
    ap.add_argument("--no-dimensions-param", dest="send_dimensions",
                    action="store_false",
                    help="do not send `dimensions` (the default; kept for "
                         "compatibility with earlier runbooks)")
    ap.add_argument("--timeout", type=float, default=60,
                    help="per-request timeout seconds (free-tier first call "
                         "measured 40.5s, likely cold start)")
    ap.add_argument("--batch-size", type=int, default=2000, help="senses per DB batch")
    ap.add_argument("--api-batch-size", type=int, default=32,
                    help="texts per /embeddings request (keep small on free tiers)")
    ap.add_argument("--limit", type=int, default=0, help="max senses to process (0 = all)")
    ap.add_argument("--core-only", action="store_true",
                    help="only frequency-ranked entries (core vocabulary first)")
    ap.add_argument("--force", action="store_true", help="re-embed even if hash matches")
    ap.add_argument("--rebuild-index", action="store_true",
                    help="drop the HNSW index before the pass and rebuild it after "
                         "(much faster for bulk loads; queries fall back to "
                         "sequential scan while it is absent)")
    ap.add_argument("--dry-run", action="store_true",
                    help="scan + token/cost estimate only; no writes, no API calls")
    ap.add_argument("--price-per-million", type=float, default=0.0,
                    help="CNY per million embedding tokens for the estimate "
                         "(default 0: SiliconFlow bge-m3 free tier; Zhipu "
                         "embedding-3 is ~0.5, verify in console)")
    ap.add_argument("--database-url", default=os.environ.get("DATABASE_URL"))
    args = ap.parse_args()

    model = args.model or (HASH_MODEL if args.mode == "hash" else "BAAI/bge-m3")
    if not _MODEL_RE.match(model):
        ap.error(f"invalid model name: {model!r}")
    if args.mode == "hash" and model != HASH_MODEL:
        print(f"warning: hash vectors stored under model {model!r}; the Java "
              f"query side uses {HASH_MODEL!r} unless EMBEDDING_MODEL matches",
              file=sys.stderr)

    embedder = None
    if args.mode == "openai" and not args.dry_run:
        api_key = os.environ.get("EMBEDDING_API_KEY", "")
        if not api_key and not args.allow_no_key:
            ap.error("EMBEDDING_API_KEY is not set (keys come from the "
                     "environment only); use --allow-no-key for local servers")
        embedder = OpenAiEmbedder(args.base_url, api_key, model, args.dimension,
                                  send_dimensions=args.send_dimensions,
                                  timeout=args.timeout)

    psql = Psql(args.database_url)
    job_id = None
    if not args.dry_run:
        job_id = psql.scalar(
            "INSERT INTO embedding_job (model, mode, detail) VALUES "
            f"('{model}', '{args.mode}', "
            f"'{json.dumps({'core_only': args.core_only, 'dimension': args.dimension, 'force': args.force})}'::jsonb) "
            "RETURNING id")
        print(f"embedding_job {job_id}: model={model} mode={args.mode} "
              f"dimension={args.dimension} core_only={args.core_only}")

    if args.rebuild_index and not args.dry_run:
        print("dropping HNSW index for bulk load (rebuilt at the end)")
        psql.scalar("DROP INDEX IF EXISTS idx_sense_embedding_hnsw")
    done = skipped = scanned = tokens = 0
    after_id = 0
    try:
        while True:
            remaining = args.limit - scanned if args.limit else args.batch_size
            if remaining <= 0:
                break
            rows = fetch_batch(psql, model, after_id,
                               min(args.batch_size, remaining), args.core_only)
            if not rows:
                break
            after_id = rows[-1]["id"]
            scanned += len(rows)
            todo = []
            for row in rows:
                text = sense_text(row["headword"], row["pos"], row["definition_en"],
                                  row["definition_zh"], row["example_en"])
                digest = content_hash(text)
                if not args.force and row["existing_hash"] == digest:
                    skipped += 1
                else:
                    todo.append((row["id"], digest, text))
                    tokens += estimate_tokens(text)
            if todo and not args.dry_run:
                vectors = []
                if args.mode == "hash":
                    vectors = [hash_embed(text, args.dimension) for _, _, text in todo]
                else:
                    for i in range(0, len(todo), args.api_batch_size):
                        chunk = todo[i:i + args.api_batch_size]
                        vectors.extend(embedder.embed_batch([t for _, _, t in chunk]))
                upsert_batch(psql, model, args.dimension,
                             [(sid, digest, vec)
                              for (sid, digest, _), vec in zip(todo, vectors)])
            done += len(todo)
            if job_id:
                psql.scalar(f"UPDATE embedding_job SET rows_done = {done}, "
                            f"rows_skipped = {skipped} WHERE id = {int(job_id)}")
            print(f"  scanned={scanned} embedded={done} skipped={skipped} "
                  f"est_tokens={tokens}")
    except Exception:
        if job_id:
            psql.scalar(f"UPDATE embedding_job SET status = 'failed', "
                        f"rows_done = {done}, rows_skipped = {skipped}, "
                        f"finished_at = now() WHERE id = {int(job_id)}")
        raise

    if args.rebuild_index and not args.dry_run:
        print("rebuilding HNSW index...")
        psql.scalar("CREATE INDEX IF NOT EXISTS idx_sense_embedding_hnsw "
                    "ON sense_embedding USING hnsw (embedding vector_cosine_ops) "
                    "WITH (m = 16, ef_construction = 64)")
    cost = tokens / 1_000_000 * args.price_per_million
    if args.dry_run:
        print(f"dry-run: scanned={scanned} to_embed={done} already_done={skipped} "
              f"est_tokens={tokens} est_cost=CNY {cost:.2f} "
              f"at CNY {args.price_per_million}/M tokens (heuristic, +/-30%)")
    else:
        psql.scalar(f"UPDATE embedding_job SET status = 'done', rows_done = {done}, "
                    f"rows_skipped = {skipped}, finished_at = now() "
                    f"WHERE id = {int(job_id)}")
        usage = f" provider_tokens={embedder.usage_tokens}" if embedder else ""
        print(f"done: embedded={done} skipped={skipped} est_tokens={tokens} "
              f"est_cost=CNY {cost:.2f}{usage}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
