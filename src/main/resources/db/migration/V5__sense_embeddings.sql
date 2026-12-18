-- Stage 2 (vector hybrid retrieval): sense-level embeddings in pgvector.
-- No embedding data in this migration -- vectors are built out of band by
-- scripts/etl/embed_senses.py (batched, resumable, idempotent) and never
-- committed to git or loaded through Flyway.
--
-- Why a separate table instead of dictionary_sense.embedding (V1, vector(1536))?
--   * model provenance: every vector records which model produced it, so a
--     model upgrade is a new set of rows, not an in-place overwrite;
--   * content_hash makes re-runs idempotent (skip senses whose text is
--     unchanged for that model) and detects stale vectors after a re-import;
--   * dimension is chosen for the actual provider (see below), not the
--     1536 placeholder from the skeleton.
-- The V1 column is kept for schema compatibility but is no longer written
-- or read; drop it in a later migration once no deployment references it.
--
-- Dimension: 1024.
--   * Zhipu embedding-3 supports 256/512/1024/2048 via the `dimensions`
--     parameter (default 2048); 1024 is the accuracy/storage balance point
--     and matches common local models (e.g. BGE-M3, also 1024).
--   * pgvector HNSW indexes support at most 2000 dimensions for `vector`,
--     so a 2048-dim column could not use the HNSW index below (it would
--     need halfvec). 1024 keeps the plain vector + HNSW path.
--   * Storage at full ECDICT scale: 866,510 senses x 1024 x 4 bytes
--     ~= 3.5 GB raw, plus HNSW graph overhead. Embed the frequency-ranked
--     core vocabulary first (42k entries / ~67k senses) if that is too much.
--
-- Changing dimension later: pgvector fixes the dimension in the column
-- type, so it is a migration + full re-embed, e.g.
--   ALTER TABLE sense_embedding ALTER COLUMN embedding TYPE vector(512);
--   DELETE FROM sense_embedding;  -- old vectors are the wrong shape
-- then set EMBEDDING_DIMENSION=512 and re-run embed_senses.py.
-- The application refuses to query with a mismatched dimension and
-- degrades to lexical retrieval instead of erroring.

CREATE TABLE sense_embedding (
    sense_id     BIGINT       NOT NULL REFERENCES dictionary_sense(id) ON DELETE CASCADE,
    model        VARCHAR(128) NOT NULL,   -- embedding-3 | hash-demo-v1 | bge-m3 ...
    dimension    INTEGER      NOT NULL DEFAULT 1024 CHECK (dimension = 1024),
    embedding    vector(1024) NOT NULL,
    content_hash CHAR(64)     NOT NULL,   -- sha256 of the embedded sense text
    embedded_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (sense_id, model)
);

-- Cosine-distance HNSW. One active model per deployment is the supported
-- shape: queries filter by model, and a single shared HNSW index serves
-- that filter well when (almost) all rows are the active model. Keeping
-- several full models side by side long-term should use one partial HNSW
-- index per model instead.
CREATE INDEX idx_sense_embedding_hnsw ON sense_embedding
    USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);
CREATE INDEX idx_sense_embedding_model ON sense_embedding (model);

COMMENT ON TABLE sense_embedding IS
    'Sense-level embeddings (stage 2). Built by scripts/etl/embed_senses.py; model + content_hash give provenance and idempotent re-runs.';
COMMENT ON COLUMN dictionary_sense.embedding IS
    'Legacy skeleton column (vector(1536)); superseded by sense_embedding (V5). Not written or read.';

-- Batch embedding bookkeeping, mirroring import_job: one row per
-- embed_senses.py run, checkpointed per batch so an interrupted run is
-- visible and resumable (resume = re-run; finished senses are skipped by
-- content_hash).
CREATE TABLE embedding_job (
    id           BIGSERIAL PRIMARY KEY,
    model        VARCHAR(128) NOT NULL,
    mode         VARCHAR(32)  NOT NULL,   -- hash | openai
    status       VARCHAR(32)  NOT NULL DEFAULT 'running',  -- running | done | failed
    rows_done    INTEGER      NOT NULL DEFAULT 0,
    rows_skipped INTEGER      NOT NULL DEFAULT 0,
    detail       JSONB,
    started_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at  TIMESTAMPTZ
);
CREATE INDEX idx_embedding_job_model_started
    ON embedding_job (model, started_at DESC);
