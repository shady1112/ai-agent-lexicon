-- Lexicon Agent core schema. PostgreSQL 16 + pgvector.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- A dictionary source (open data or licensed adapter). Provenance is first-class.
CREATE TABLE dictionary_source (
    id          BIGSERIAL PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL UNIQUE,        -- wiktextract | wordnet | ecdict | oxford-api
    name        VARCHAR(255) NOT NULL,
    licence     VARCHAR(255) NOT NULL,               -- e.g. CC BY-SA 4.0, MIT, commercial
    homepage    VARCHAR(512),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- One headword entry from one source.
CREATE TABLE dictionary_entry (
    id            BIGSERIAL PRIMARY KEY,
    source_id     BIGINT       NOT NULL REFERENCES dictionary_source(id),
    headword      VARCHAR(255) NOT NULL,
    lemma         VARCHAR(255) NOT NULL,
    language      VARCHAR(16)  NOT NULL DEFAULT 'en',
    phonetic_uk   VARCHAR(255),
    phonetic_us   VARCHAR(255),
    frequency_rank INTEGER,
    raw_json      JSONB,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (source_id, headword, language)
);
CREATE INDEX idx_entry_lemma_trgm ON dictionary_entry USING gin (lemma gin_trgm_ops);
CREATE INDEX idx_entry_headword   ON dictionary_entry (lower(headword));

-- One sense (meaning) of an entry. The unit of retrieval / embedding.
CREATE TABLE dictionary_sense (
    id            BIGSERIAL PRIMARY KEY,
    entry_id      BIGINT       NOT NULL REFERENCES dictionary_entry(id) ON DELETE CASCADE,
    part_of_speech VARCHAR(32) NOT NULL,
    definition_en TEXT         NOT NULL,
    definition_zh TEXT,
    example_en    TEXT,
    example_zh    TEXT,
    synonyms      TEXT[]       NOT NULL DEFAULT '{}',
    antonyms      TEXT[]       NOT NULL DEFAULT '{}',
    collocations  TEXT[]       NOT NULL DEFAULT '{}',
    register      VARCHAR(64),                        -- formal | informal | slang ...
    sense_order   INTEGER      NOT NULL DEFAULT 0,
    embedding     vector(1536),
    search_tsv    TSVECTOR GENERATED ALWAYS AS (
                      to_tsvector('english', coalesce(definition_en,'') || ' ' || coalesce(example_en,''))
                  ) STORED,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_sense_entry ON dictionary_sense (entry_id, sense_order);
CREATE INDEX idx_sense_tsv   ON dictionary_sense USING gin (search_tsv);
-- HNSW vector index (cosine). Build after bulk import for speed.
CREATE INDEX idx_sense_embedding ON dictionary_sense
    USING hnsw (embedding vector_cosine_ops) WITH (m = 16, ef_construction = 64);

-- Word forms -> lemma mapping (ran -> run, children -> child).
CREATE TABLE word_form (
    id        BIGSERIAL PRIMARY KEY,
    form      VARCHAR(255) NOT NULL,
    lemma     VARCHAR(255) NOT NULL,
    language  VARCHAR(16)  NOT NULL DEFAULT 'en',
    form_type VARCHAR(64),                            -- plural | past | comparative ...
    UNIQUE (form, lemma, language)
);
CREATE INDEX idx_word_form_form ON word_form (lower(form));

-- Etymology / word-family relations.
CREATE TABLE word_relation (
    id          BIGSERIAL PRIMARY KEY,
    from_lemma  VARCHAR(255) NOT NULL,
    to_lemma    VARCHAR(255) NOT NULL,
    relation    VARCHAR(64)  NOT NULL,                -- derived_from | family | synonym | antonym
    note        TEXT,
    UNIQUE (from_lemma, to_lemma, relation)
);

-- Multi-tenant API clients.
CREATE TABLE tenant (
    id          UUID PRIMARY KEY,
    name        VARCHAR(255) NOT NULL,
    plan        VARCHAR(32)  NOT NULL DEFAULT 'free',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Conversation + audit trail (also the source for eval sampling).
CREATE TABLE agent_conversation (
    id          UUID PRIMARY KEY,
    tenant_id   UUID REFERENCES tenant(id),
    user_ref    VARCHAR(255),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE agent_message (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES agent_conversation(id) ON DELETE CASCADE,
    role            VARCHAR(16) NOT NULL,             -- user | assistant | tool
    intent          VARCHAR(64),
    content         TEXT NOT NULL,
    tool_calls      JSONB,
    citations       JSONB,
    model           VARCHAR(128),
    prompt_tokens   INTEGER,
    completion_tokens INTEGER,
    latency_ms      INTEGER,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_message_conv ON agent_message (conversation_id, created_at);

-- Import bookkeeping: every ETL run is reproducible and resumable.
CREATE TABLE import_job (
    id          BIGSERIAL PRIMARY KEY,
    source_code VARCHAR(64) NOT NULL,
    status      VARCHAR(32) NOT NULL,                 -- running | done | failed
    rows_in     BIGINT NOT NULL DEFAULT 0,
    rows_out    BIGINT NOT NULL DEFAULT 0,
    started_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ,
    detail      JSONB
);
