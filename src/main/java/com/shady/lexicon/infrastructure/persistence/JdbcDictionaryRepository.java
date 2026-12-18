package com.shady.lexicon.infrastructure.persistence;

import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.domain.DictionaryEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PostgreSQL implementation: exact + trigram fuzzy + tsvector keyword search.
 * Vector search uses pgvector cosine distance when embeddings exist.
 */
@Repository
public class JdbcDictionaryRepository implements DictionaryRepository {

    private final JdbcTemplate jdbc;

    public JdbcDictionaryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
        List<DictionaryEntry> rows = query(ENTRY_SQL +
                " WHERE lower(e.headword) = lower(?) OR lower(e.lemma) = lower(?) ORDER BY s.sense_order",
                headword, headword);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<String> resolveLemma(String form) {
        List<String> rows = jdbc.queryForList(
                "SELECT lemma FROM word_form WHERE lower(form) = lower(?) LIMIT 1",
                String.class, form);
        return rows.stream().findFirst();
    }

    @Override
    public List<DictionaryEntry> keywordSearch(String query, int limit) {
        return query(ENTRY_SQL + """
                 WHERE e.id IN (
                     SELECT entry_id FROM dictionary_sense
                     WHERE search_tsv @@ plainto_tsquery('english', ?)
                     LIMIT ?)
                 ORDER BY s.sense_order
                """, query, limit);
    }

    @Override
    public List<DictionaryEntry> vectorSearch(float[] queryEmbedding, int limit) {
        // pgvector: ORDER BY embedding <=> ?::vector (cosine distance).
        StringBuilder vec = new StringBuilder("[");
        for (int i = 0; i < queryEmbedding.length; i++) {
            if (i > 0) vec.append(',');
            vec.append(queryEmbedding[i]);
        }
        vec.append(']');
        return query(ENTRY_SQL + """
                 WHERE e.id IN (
                     SELECT entry_id FROM dictionary_sense
                     WHERE embedding IS NOT NULL
                     ORDER BY embedding <=> ?::vector
                     LIMIT ?)
                 ORDER BY s.sense_order
                """, vec.toString(), limit);
    }

    private List<DictionaryEntry> query(String sql, Object... args) {
        Map<String, DictionaryEntry> byHeadword = new LinkedHashMap<>();
        Map<String, List<DictionaryEntry.Sense>> senses = new LinkedHashMap<>();
        jdbc.query(sql, rs -> {
            String headword = rs.getString("headword");
            // Extract columns first: rs.getString throws SQLException, which
            // cannot be thrown from inside a computeIfAbsent lambda.
            String lemma = rs.getString("lemma");
            String phoneticUk = rs.getString("phonetic_uk");
            String phoneticUs = rs.getString("phonetic_us");
            String sourceCode = rs.getString("source_code");
            List<DictionaryEntry.Sense> entrySenses =
                    senses.computeIfAbsent(headword, k -> new ArrayList<>());
            byHeadword.computeIfAbsent(headword, h -> new DictionaryEntry(
                    h, lemma, phoneticUk, phoneticUs, sourceCode, entrySenses));
            if (rs.getString("part_of_speech") != null) {
                senses.get(headword).add(new DictionaryEntry.Sense(
                        rs.getString("part_of_speech"),
                        rs.getString("definition_en"),
                        rs.getString("definition_zh"),
                        rs.getString("example_en"),
                        toList(rs.getArray("synonyms")),
                        toList(rs.getArray("antonyms")),
                        toList(rs.getArray("collocations"))));
            }
        }, args);
        return new ArrayList<>(byHeadword.values());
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
