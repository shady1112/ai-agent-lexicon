package com.shady.lexicon.application;

import com.shady.lexicon.domain.DictionaryEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion (RRF) for hybrid retrieval: merges ranked lists
 * from incomparable scorers (tsvector/trigram lexical rank vs pgvector
 * cosine rank) without score normalization.
 *
 * score(entry) = sum over channels of weight / (k + rank), rank 1-based.
 * k=60 is the value from the original RRF paper and damps the head of
 * each list so agreement between channels beats a single channel's top
 * hit. Entries are deduplicated by (headword, source) -- the same
 * headword from two sources stays two citable pieces of evidence.
 */
public final class RankFusion {

    private RankFusion() {
    }

    public record WeightedList(List<DictionaryEntry> entries, double weight) {
    }

    public static List<DictionaryEntry> fuse(List<WeightedList> channels, int rrfK, int limit) {
        Map<String, DictionaryEntry> byKey = new LinkedHashMap<>();
        Map<String, Double> scores = new LinkedHashMap<>();
        for (WeightedList channel : channels) {
            if (channel == null || channel.entries() == null || channel.weight() <= 0) {
                continue;
            }
            List<DictionaryEntry> entries = channel.entries();
            for (int i = 0; i < entries.size(); i++) {
                DictionaryEntry entry = entries.get(i);
                String key = entry.headword().toLowerCase(java.util.Locale.ROOT)
                        + "|" + entry.sourceCode();
                byKey.putIfAbsent(key, entry);
                scores.merge(key, channel.weight() / (rrfK + i + 1), Double::sum);
            }
        }
        List<Map.Entry<String, Double>> ranked = new ArrayList<>(scores.entrySet());
        // Stable sort: ties keep first-seen (channel, then rank) order.
        ranked.sort(Comparator.comparingDouble(
                (Map.Entry<String, Double> e) -> e.getValue()).reversed());
        List<DictionaryEntry> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : ranked) {
            if (out.size() >= Math.max(1, limit)) break;
            out.add(byKey.get(e.getKey()));
        }
        return out;
    }
}
