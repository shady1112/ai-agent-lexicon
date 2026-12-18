package com.shady.lexicon.infrastructure.persistence;

import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.domain.DictionaryEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PostgreSQL implementation (stage 1 lexical + stage 2 vector):
 *   exact headword -> word-form lemma -> keyword (English FTS over
 *   definitions/examples + Chinese-gloss trigram substring) and, when
 *   enabled, pgvector cosine search over sense_embedding (Flyway V5).
 *
 * Ranked channels first resolve entry ids in rank order, then hydrate
 * entries/senses and re-apply that order in Java -- an IN (...) subquery
 * alone would lose the ranking.
 */
public class JdbcDictionaryRepository implements DictionaryRepository {

    private final JdbcTemplate jdbc;
    private final int embeddingDimension;
    private final int efSearch;
    private final TransactionTemplate transactions; // nullable in unit tests

    public JdbcDictionaryRepository(JdbcTemplate jdbc) {
        this(jdbc, 1024, 100, null);
    }

    public JdbcDictionaryRepository(JdbcTemplate jdbc, int embeddingDimension,
                                    int efSearch, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.embeddingDimension = embeddingDimension <= 0 ? 1024 : embeddingDimension;
        this.efSearch = Math.max(10, Math.min(efSearch, 1000));
        this.transactions = txManager == null ? null : new TransactionTemplate(txManager);
    }

    private static final String ENTRY_SQL = """
            SELECT e.id, e.headword, e.lemma, e.phonetic_uk, e.phonetic_us, src.code AS source_code,
                   s.part_of_speech, s.definition_en, s.definition_zh, s.example_en,
                   s.synonyms, s.antonyms, s.collocations
            FROM dictionary_entry e
            JOIN dictionary_source src ON src.id = e.source_id
            LEFT JOIN dictionary_sense s ON s.entry_id = e.id
            """;

    @Override
    public Optional<DictionaryEntry> findByHeadword(String headword) {
        if (headword == null || headword.isBlank()) {
            return Optional.empty();
        }
        // Exact headword only (stage-2 lemma-priority fix): the old
        // "headword = ? OR lemma = ?" matched thin inflected entries
        // (ran/running for "run") in arbitrary order. When several sources
        // carry the headword, prefer the richest entry, then the most
        // frequent, so citations point at the entry actually returned.
        List<Long> ids = jdbc.queryForList("""
                SELECT e.id FROM dictionary_entry e
                WHERE lower(e.headword) = lower(?)
                ORDER BY (SELECT count(*) FROM dictionary_sense s WHERE s.entry_id = e.id) DESC,
                         e.frequency_rank ASC NULLS LAST, e.id
                LIMIT 1
                """, Long.class, headword);
        return ids.isEmpty() ? Optional.empty()
                : fetchEntries(ids).stream().findFirst();
    }

    @Override
    public Optional<String> resolveLemma(String form) {
        if (form == null || form.isBlank()) {
            return Optional.empty();
        }
        List<String> rows = jdbc.queryForList(
                "SELECT lemma FROM word_form WHERE lower(form) = lower(?) LIMIT 1",
                String.class, form);
        return rows.stream().findFirst();
    }

    @Override
    public List<DictionaryEntry> keywordSearch(String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int capped = Math.max(1, Math.min(limit, 100));
        // Lexical channel: English FTS (ts_rank) union Chinese-gloss
        // substring (pg_trgm similarity). The Chinese branch only runs for
        // CJK queries of length >= 2; a whole-question ILIKE simply finds
        // nothing, which is the correct no-evidence outcome.
        boolean cjk = query.codePoints().anyMatch(cp -> cp >= 0x4e00 && cp <= 0x9fff)
                && query.trim().length() >= 2;
        String pattern = "%" + escapeLike(query.trim()) + "%";
        List<Long> ids = jdbc.queryForList("""
                SELECT entry_id FROM (
                    SELECT entry_id,
                           ts_rank(search_tsv, plainto_tsquery('english', ?)) AS score
                    FROM dictionary_sense
                    WHERE search_tsv @@ plainto_tsquery('english', ?)
                    UNION ALL
                    SELECT entry_id, similarity(definition_zh, ?) AS score
                    FROM dictionary_sense
                    WHERE ? AND definition_zh ILIKE ? ESCAPE '\\'
                ) ranked
                GROUP BY entry_id
                ORDER BY max(score) DESC
                LIMIT ?
                """, Long.class, query, query, query, cjk, pattern, capped);
        return fetchEntries(ids);
    }

    @Override
    public List<ScoredEntry> vectorSearch(float[] queryEmbedding, String model, int limit) {
        if (queryEmbedding == null || queryEmbedding.length != embeddingDimension
                || model == null || model.isBlank()) {
            // Dimension/model mismatch is a configuration state: no vector
            // evidence, lexical channel carries on. Never a SQL error.
            return List.of();
        }
        int capped = Math.max(1, Math.min(limit, 100));
        String vec = vectorLiteral(queryEmbedding);
        // Fetch extra senses: several senses of one entry may rank, the
        // entry keeps its best sense score.
        if (transactions != null) {
            List<ScoredEntry> result = transactions.execute(status -> {
                // SET LOCAL needs the transaction; ef_search trades latency
                // for HNSW recall (default 40 is thin at 866k senses).
                jdbc.execute("SET LOCAL hnsw.ef_search = " + efSearch);
                return vectorSearchInTx(vec, model, capped);
            });
            return result == null ? List.of() : result;
        }
        return vectorSearchInTx(vec, model, capped);
    }

    private List<ScoredEntry> vectorSearchInTx(String vec, String model, int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT s.entry_id AS entry_id,
                       1 - (se.embedding <=> ?::vector) AS score
                FROM sense_embedding se
                JOIN dictionary_sense s ON s.id = se.sense_id
                WHERE se.model = ?
                ORDER BY se.embedding <=> ?::vector
                LIMIT ?
                """, vec, model, vec, limit * 4);
        // Rows arrive best-first, so the first sighting of an entry is its
        // best sense; stop once `limit` distinct entries are held.
        Map<Long, Double> bestByEntry = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            long entryId = ((Number) row.get("entry_id")).longValue();
            double score = ((Number) row.get("score")).doubleValue();
            bestByEntry.putIfAbsent(entryId, score);
            if (bestByEntry.size() >= limit) {
                break;
            }
        }
        List<Long> ids = List.copyOf(bestByEntry.keySet());
        Map<Long, DictionaryEntry> entries = fetchEntriesById(ids);
        List<ScoredEntry> out = new ArrayList<>();
        for (Long id : ids) {
            DictionaryEntry entry = entries.get(id);
            if (entry != null) {
                out.add(new ScoredEntry(entry, bestByEntry.get(id)));
            }
        }
        return out;
    }

    /** Hydrate entries with senses, preserving the given id order. */
    private List<DictionaryEntry> fetchEntries(List<Long> ids) {
        Map<Long, DictionaryEntry> byId = fetchEntriesById(ids);
        List<DictionaryEntry> out = new ArrayList<>();
        for (Long id : ids) {
            DictionaryEntry entry = byId.get(id);
            if (entry != null) {
                out.add(entry);
            }
        }
        return out;
    }

    private Map<Long, DictionaryEntry> fetchEntriesById(List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", ids.stream().map(id -> "?").toList());
        Map<Long, DictionaryEntry> byId = new LinkedHashMap<>();
        Map<Long, List<DictionaryEntry.Sense>> senses = new LinkedHashMap<>();
        jdbc.query(ENTRY_SQL + " WHERE e.id IN (" + placeholders + ") ORDER BY s.sense_order",
                rs -> {
                    long entryId = rs.getLong("id");
                    // Extract columns first: rs.getString throws SQLException,
                    // which cannot be thrown from inside a lambda.
                    String headword = rs.getString("headword");
                    String lemma = rs.getString("lemma");
                    String phoneticUk = rs.getString("phonetic_uk");
                    String phoneticUs = rs.getString("phonetic_us");
                    String sourceCode = rs.getString("source_code");
                    List<DictionaryEntry.Sense> entrySenses =
                            senses.computeIfAbsent(entryId, k -> new ArrayList<>());
                    byId.computeIfAbsent(entryId, id -> new DictionaryEntry(
                            headword, lemma, phoneticUk, phoneticUs, sourceCode, entrySenses));
                    if (rs.getString("part_of_speech") != null) {
                        entrySenses.add(new DictionaryEntry.Sense(
                                rs.getString("part_of_speech"),
                                rs.getString("definition_en"),
                                rs.getString("definition_zh"),
                                rs.getString("example_en"),
                                toList(rs.getArray("synonyms")),
                                toList(rs.getArray("antonyms")),
                                toList(rs.getArray("collocations"))));
                    }
                }, ids.toArray());
        return byId;
    }

    static String vectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }

    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private List<String> toList(Array array) {
        if (array == null) return List.of();
        try {
            Object[] values = (Object[]) array.getArray();
            List<String> out = new ArrayList<>(values.length);
            for (Object v : values) out.add(String.valueOf(v));
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }
}
