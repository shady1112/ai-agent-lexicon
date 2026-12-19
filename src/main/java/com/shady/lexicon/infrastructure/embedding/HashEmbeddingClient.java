package com.shady.lexicon.infrastructure.embedding;

import com.shady.lexicon.application.EmbeddingPort;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline deterministic bag-of-words hashing vectors. DEMO ONLY.
 *
 * Similarity here is weighted token overlap, NOT semantics: "unexpected
 * fortunate discovery" scores ~0 against serendipity's definition, while a
 * query repeating the gloss words scores high. The point is to exercise
 * the whole pgvector path (storage, HNSW, RRF fusion, score floor,
 * degradation) with no API key and no cost -- and to give CI a stable
 * vector fixture. Production semantic search needs a real model through
 * OpenAiCompatibleEmbeddingAdapter (SiliconFlow bge-m3 or a local model).
 *
 * Known limits, measured 2026-12-18 on 10k stored hash vectors: the
 * vectors are sparse and near-orthogonal, so HNSW approximate recall is
 * poor (exact scan ranked the true neighbour first at 0.565, HNSW missed
 * it entirely even at ef_search=200), and the best spurious cosine for an
 * unknown word reached ~0.33. Hence the higher default score floor in
 * hash mode, and hence: never present hash mode as semantic search.
 *
 * The hashing spec (tokens, FNV-1a 32-bit, signed buckets, L2 norm) is
 * shared byte-for-byte with scripts/etl/embed_senses.py so stored vectors
 * and query vectors align. A cross-language fixture test pins both sides.
 */
public class HashEmbeddingClient implements EmbeddingPort {

    public static final String MODEL_NAME = "hash-demo-v1";

    private static final Pattern EN_TOKEN = Pattern.compile("[a-z0-9]+");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]+");

    private final int dimension;

    public HashEmbeddingClient(int dimension) {
        this.dimension = dimension <= 0 ? 1024 : dimension;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String modelName() {
        return MODEL_NAME;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public boolean isSemantic() {
        return false;
    }

    @Override
    public Optional<float[]> embedQuery(String text) {
        return Optional.of(embed(text));
    }

    @Override
    public List<float[]> embedAll(List<String> texts) {
        List<float[]> out = new ArrayList<>(texts.size());
        for (String text : texts) {
            out.add(embed(text));
        }
        return out;
    }

    /** Signed feature hashing; identical algorithm to embed_senses.py. */
    public float[] embed(String text) {
        float[] vec = new float[dimension];
        for (String token : tokens(text)) {
            int h = 0x811c9dc5; // FNV-1a 32-bit offset basis (2166136261)
            for (byte b : token.getBytes(StandardCharsets.UTF_8)) {
                h ^= (b & 0xff);
                h *= 0x01000193; // FNV prime 16777619; int overflow is intended
            }
            int bucket = (int) ((h & 0xffffffffL) % dimension);
            vec[bucket] += ((h >>> 16) & 1) == 0 ? 1.0f : -1.0f;
        }
        double norm = 0;
        for (float v : vec) norm += (double) v * v;
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < vec.length; i++) {
                vec[i] = (float) (vec[i] / norm);
            }
        }
        return vec;
    }

    /** EN word tokens + CJK unigrams/bigrams, lowercased. */
    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        Matcher en = EN_TOKEN.matcher(lowered);
        while (en.find()) {
            out.add(en.group());
        }
        Matcher cjk = CJK_RUN.matcher(lowered);
        while (cjk.find()) {
            String run = cjk.group();
            for (int i = 0; i < run.length(); i++) {
                out.add(run.substring(i, i + 1));
                if (i + 1 < run.length()) {
                    out.add(run.substring(i, i + 2));
                }
            }
        }
        return out;
    }

    /** Canonical embedded sense text; same construction as embed_senses.py. */
    public static String senseText(String headword, String partOfSpeech,
                                   String definitionEn, String definitionZh,
                                   String exampleEn) {
        String joined = String.join(" ",
                nullToEmpty(headword),
                partOfSpeech == null || partOfSpeech.isBlank() ? "" : "(" + partOfSpeech + ")",
                nullToEmpty(definitionEn),
                nullToEmpty(definitionZh),
                nullToEmpty(exampleEn));
        return joined.replaceAll("\\s+", " ").trim();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
