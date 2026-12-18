-- Stage 1 (full ECDICT import): schema support for bulk dictionary data.
-- No dictionary data in this migration -- the ~770k-row ECDICT set is loaded
-- out of band by scripts/etl/load_jsonl.py (COPY staging + batched upsert),
-- never through Flyway.
--
-- 1) Most ECDICT senses have a Chinese gloss but no English definition
--    (~79% of rows), so definition_en must be nullable. It is deliberately
--    NOT back-filled with Chinese text: that would poison English FTS.
ALTER TABLE dictionary_sense ALTER COLUMN definition_en DROP NOT NULL;

-- 2) Full-text index covers the Chinese gloss too ('simple' config: no
--    stemming assumptions for CJK; substring Chinese search uses the trigram
--    index below). Recreating the generated column rewrites the table, so
--    this migration is cheapest before the bulk import.
DROP INDEX IF EXISTS idx_sense_tsv;
ALTER TABLE dictionary_sense DROP COLUMN search_tsv;
ALTER TABLE dictionary_sense ADD COLUMN search_tsv TSVECTOR
    GENERATED ALWAYS AS (
        to_tsvector('english', coalesce(definition_en, '') || ' ' || coalesce(example_en, ''))
        || to_tsvector('simple', coalesce(definition_zh, ''))
    ) STORED;
CREATE INDEX idx_sense_tsv ON dictionary_sense USING gin (search_tsv);

-- 3) Lookup-path indexes at 770k-entry scale:
--    exact headword (idx_entry_headword, V1) + lemma equality for
--    findByHeadword's lower(lemma) branch (V1 only had a trigram index).
CREATE INDEX idx_entry_lemma_lower ON dictionary_entry (lower(lemma));
--    word-form resolution both ways (form -> lemma in V1; lemma -> forms here).
CREATE INDEX idx_word_form_lemma_lower ON word_form (lower(lemma));
--    Chinese-gloss substring search (ILIKE '%...%') via trigram.
CREATE INDEX idx_sense_zh_trgm ON dictionary_sense
    USING gin (definition_zh gin_trgm_ops);
--    Loader idempotency guard: NOT EXISTS on (entry, POS, md5(glosses)).
CREATE INDEX idx_sense_dedupe ON dictionary_sense (
    entry_id, part_of_speech,
    md5(coalesce(definition_en, '')), md5(coalesce(definition_zh, ''))
);
--    Import bookkeeping lookups (latest job per source / checkpoint reads).
CREATE INDEX idx_import_job_source_started
    ON import_job (source_code, started_at DESC);
