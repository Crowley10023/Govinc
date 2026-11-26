package com.govinc.assessment.docimport;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Picks the chunks of a long document that are relevant for a group of controls: BM25 ranking of the chunks
 * against the controls' reference, name and description (case- and accent-insensitive). Every control first gets
 * its own best chunks, the rest of the text budget is filled with the best chunks for the whole group.
 */
public final class ChunkSelector {

    private static final double K1 = 1.4;
    private static final double B = 0.75;
    private static final int PER_CONTROL = 2;
    private static final Set<String> STOP = Set.copyOf(List.of(
            "the", "and", "for", "that", "with", "are", "not", "this", "from", "have", "all", "any", "has", "shall", "must",
            "und", "der", "die", "das", "den", "dem", "des", "ein", "eine", "mit", "von", "fur", "auf", "ist", "sind", "oder", "nicht", "zur", "zum",
            "les", "des", "une", "pour", "dans", "est", "sont", "par", "sur", "que", "qui", "aux",
            "los", "las", "una", "para", "con", "por", "del", "que", "como", "son",
            "pro", "jako", "nebo", "kter", "jsou", "byt", "pri", "ale", "tak", "jeho"));

    private ChunkSelector() {
    }

    /**
     * @param chunks      all chunks of the document
     * @param controlText one query text per control of the batch
     * @param budgetChars maximum total length of the selected chunks
     * @return the selected chunks in document order (never empty when there are chunks)
     */
    public static List<DocumentChunker.Chunk> select(List<DocumentChunker.Chunk> chunks, List<String> controlText, int budgetChars) {
        List<DocumentChunker.Chunk> result = new ArrayList<>();
        if (chunks.isEmpty()) return result;

        List<Map<String, Integer>> termFrequencies = new ArrayList<>();
        Map<String, Integer> documentFrequency = new HashMap<>();
        double totalLength = 0;
        for (DocumentChunker.Chunk chunk : chunks) {
            Map<String, Integer> tf = new HashMap<>();
            int length = 0;
            for (String token : tokens(chunk.text())) {
                tf.merge(token, 1, Integer::sum);
                length++;
            }
            tf.keySet().forEach(t -> documentFrequency.merge(t, 1, Integer::sum));
            termFrequencies.add(tf);
            totalLength += length;
        }
        double averageLength = Math.max(1.0, totalLength / chunks.size());

        // per control: best chunks
        Set<Integer> chosen = new LinkedHashSet<>();
        double[] aggregate = new double[chunks.size()];
        for (String text : controlText) {
            Set<String> query = new HashSet<>(tokens(text));
            double[] scores = new double[chunks.size()];
            for (int i = 0; i < chunks.size(); i++) {
                scores[i] = score(query, termFrequencies.get(i), documentFrequency, chunks.size(), chunkLength(termFrequencies.get(i)), averageLength);
                aggregate[i] += scores[i];
            }
            List<Integer> order = ranked(scores);
            int taken = 0;
            for (int index : order) {
                if (scores[index] <= 0 || taken >= PER_CONTROL) break;
                chosen.add(index);
                taken++;
            }
        }
        // then fill with the best chunks for the whole group
        List<Integer> overall = ranked(aggregate);
        for (int index : overall) {
            if (aggregate[index] <= 0) break;
            chosen.add(index);
        }

        int used = 0;
        List<Integer> keep = new ArrayList<>();
        for (int index : chosen) {
            int length = chunks.get(index).text().length();
            if (!keep.isEmpty() && used + length > budgetChars) continue;
            keep.add(index);
            used += length;
        }
        if (keep.isEmpty()) {
            // nothing matches any term: start of the document, as far as the budget allows
            for (DocumentChunker.Chunk chunk : chunks) {
                if (!keep.isEmpty() && used + chunk.text().length() > budgetChars) break;
                keep.add(chunk.index());
                used += chunk.text().length();
            }
        }
        keep.sort(Integer::compare);
        for (int index : keep) result.add(chunks.get(index));
        return result;
    }

    private static int chunkLength(Map<String, Integer> tf) {
        int length = 0;
        for (int count : tf.values()) length += count;
        return length;
    }

    private static List<Integer> ranked(double[] scores) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < scores.length; i++) order.add(i);
        order.sort(Comparator.<Integer>comparingDouble(i -> -scores[i]).thenComparingInt(i -> i));
        return order;
    }

    private static double score(Set<String> query, Map<String, Integer> tf, Map<String, Integer> df, int n, int length, double avg) {
        double score = 0;
        for (String term : query) {
            Integer frequency = tf.get(term);
            if (frequency == null) continue;
            int docs = df.getOrDefault(term, 0);
            double idf = Math.log(1 + (n - docs + 0.5) / (docs + 0.5));
            score += idf * (frequency * (K1 + 1)) / (frequency + K1 * (1 - B + B * length / avg));
        }
        return score;
    }

    static List<String> tokens(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null) return tokens;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        for (String token : normalized.split("[^\\p{L}\\p{N}]+")) {
            if (token.length() < 3 || STOP.contains(token)) continue;
            tokens.add(token);
        }
        return tokens;
    }
}
