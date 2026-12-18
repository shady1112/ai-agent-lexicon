package com.shady.lexicon.infrastructure.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.infrastructure.embedding.HashEmbeddingClient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory repository over the bundled seed entries
 * (classpath:seed/seed-entries.jsonl, project-authored example data, MIT).
 *
 * This is the no-database degradation path: run with
 * LEXICON_DATA_MODE=seed and SPRING_FLYWAY_ENABLED=false to demo the full
 * routing/retrieval/generation flow without PostgreSQL or Docker.
 * Production uses JdbcDictionaryRepository with ECDICT/Wiktextract imports.
 *
 * Vector search (stage 2): when constructed with a HashEmbeddingClient,
 * sense vectors are precomputed in memory (62 entries, trivial) so the
 * hybrid path demos offline with LEXICON_VECTOR_ENABLED=true and
 * EMBEDDING_MODE=hash. Hash vectors are token overlap, not semantics.
 * With a provider embedding model there are no stored seed vectors, so
 * vectorSearch returns empty and retrieval stays lexical.
 */
public class InMemorySeedDictionaryRepository implements DictionaryRepository {

    private final Map<String, DictionaryEntry> byHeadword = new LinkedHashMap<>();
    private final Map<String, String> formToLemma = new LinkedHashMap<>();
    private final Map<String, List<float[]>> senseVectors = new LinkedHashMap<>();
    private final HashEmbeddingClient hashEmbedder; // nullable

    public InMemorySeedDictionaryRepository() {
        this(loadSeed(), null);
    }

    public InMemorySeedDictionaryRepository(HashEmbeddingClient hashEmbedder) {
        this(loadSeed(), hashEmbedder);
    }

    InMemorySeedDictionaryRepository(List<DictionaryEntry> entries) {
        this.hashEmbedder = null;
        for (DictionaryEntry e : entries) {
            byHeadword.put(e.headword().toLowerCase(Locale.ROOT), e);
        }
    }

    private InMemorySeedDictionaryRepository(SeedData data, HashEmbeddingClient hashEmbedder) {
        this.hashEmbedder = hashEmbedder;
        for (DictionaryEntry e : data.entries()) {
            String key = e.headword().toLowerCase(Locale.ROOT);
            byHeadword.put(key, e);
            if (hashEmbedder != null) {
                List<float[]> vectors = new ArrayList<>();
                for (DictionaryEntry.Sense sense : e.senses()) {
                    vectors.add(hashEmbedder.embed(HashEmbeddingClient.senseText(
                            e.headword(), sense.partOfSpeech(), sense.definitionEn(),
                            sense.definitionZh(), sense.exampleEn())));
                }
                senseVectors.put(key, vectors);
            }
        }
        formToLemma.putAll(data.forms());
    }

    private record SeedData(List<DictionaryEntry> entries, Map<String, String> forms) {
    }

    private static SeedData loadSeed() {
        ObjectMapper mapper = new ObjectMapper();
        List<DictionaryEntry> entries = new ArrayList<>();
        Map<String, String> forms = new LinkedHashMap<>();
        try (InputStream in = InMemorySeedDictionaryRepository.class
                .getResourceAsStream("/seed/seed-entries.jsonl")) {
            if (in == null) {
                throw new IllegalStateException("seed/seed-entries.jsonl not on classpath");
            }
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonNode r = mapper.readTree(line);
                List<DictionaryEntry.Sense> senses = new ArrayList<>();
                for (JsonNode s : r.path("senses")) {
                    senses.add(new DictionaryEntry.Sense(
                            s.path("part_of_speech").asText("unknown"),
                            s.path("definition_en").asText(""),
                            textOrNull(s, "definition_zh"),
                            textOrNull(s, "example_en"),
                            strings(s.path("synonyms")),
                            strings(s.path("antonyms")),
                            strings(s.path("collocations"))));
                }
                String headword = r.path("headword").asText();
                entries.add(new DictionaryEntry(
                        headword,
                        r.path("lemma").asText(headword),
                        textOrNull(r, "phonetic_uk"),
                        textOrNull(r, "phonetic_us"),
                        r.path("source").asText("seed-demo"),
                        senses));
                for (JsonNode f : r.path("forms")) {
                    forms.put(f.path("form").asText().toLowerCase(Locale.ROOT),
                            r.path("lemma").asText(headword));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("failed to load seed entries", e);
        }
        return new SeedData(entries, forms);
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array.isArray()) {
            array.forEach(v -> out.add(v.asText()));
        }
        return out;
    }

    @Override
    public Optional<DictionaryEntry> findByHeadword(String headword) {
        if (headword == null) return Optional.empty();
        return Optional.ofNullable(byHeadword.get(headword.toLowerCase(Locale.ROOT)));
    }

    @Override
    public Optional<String> resolveLemma(String form) {
        if (form == null) return Optional.empty();
        return Optional.ofNullable(formToLemma.get(form.toLowerCase(Locale.ROOT)));
    }

    /** Token-overlap scoring over headword/definitions/examples (BM25 stand-in). */
    @Override
    public List<DictionaryEntry> keywordSearch(String query, int limit) {
        if (query == null || query.isBlank()) return List.of();
        List<String> terms = List.of(query.toLowerCase(Locale.ROOT)
                .split("[^a-z\\u4e00-\\u9fff]+"));
        return byHeadword.values().stream()
                .map(e -> Map.entry(e, score(e, terms)))
                .filter(en -> en.getValue() > 0)
                .sorted(Comparator.comparingInt(
                        (Map.Entry<DictionaryEntry, Integer> en) -> en.getValue()).reversed())
                .limit(Math.max(1, limit))
                .map(Map.Entry::getKey)
                .toList();
    }

    private int score(DictionaryEntry e, List<String> terms) {
        StringBuilder hay = new StringBuilder(e.headword().toLowerCase(Locale.ROOT));
        for (DictionaryEntry.Sense s : e.senses()) {
            hay.append(' ').append(s.definitionEn().toLowerCase(Locale.ROOT));
            if (s.definitionZh() != null) hay.append(' ').append(s.definitionZh());
            if (s.exampleEn() != null) {
                hay.append(' ').append(s.exampleEn().toLowerCase(Locale.ROOT));
            }
        }
        int score = 0;
        for (String term : terms) {
            if (!term.isBlank() && hay.toString().contains(term)) score++;
        }
        return score;
    }

    @Override
    public List<ScoredEntry> vectorSearch(float[] queryEmbedding, String model, int limit) {
        if (hashEmbedder == null || queryEmbedding == null
                || !HashEmbeddingClient.MODEL_NAME.equals(model)
                || queryEmbedding.length != hashEmbedder.dimension()) {
            return List.of();
        }
        List<ScoredEntry> scored = new ArrayList<>();
        for (Map.Entry<String, List<float[]>> e : senseVectors.entrySet()) {
            double best = -1;
            for (float[] vector : e.getValue()) {
                best = Math.max(best, cosine(queryEmbedding, vector));
            }
            scored.add(new ScoredEntry(byHeadword.get(e.getKey()), best));
        }
        scored.sort(Comparator.comparingDouble(ScoredEntry::score).reversed());
        return scored.stream().limit(Math.max(1, limit)).toList();
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0 || normB == 0) return 0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    int size() {
        return byHeadword.size();
    }
}
