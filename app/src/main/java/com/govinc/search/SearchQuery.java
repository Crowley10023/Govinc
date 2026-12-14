package com.govinc.search;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A validated search term. Matching is case- and accent-insensitive, done in memory on already limited rows,
 * so user input is never interpreted as a query pattern (no wildcard or injection surface).
 */
public final class SearchQuery {

    private final String raw;
    private final String normalized;
    private final List<String> terms;

    private SearchQuery(String raw, String normalized, List<String> terms) {
        this.raw = raw;
        this.normalized = normalized;
        this.terms = terms;
    }

    /** Trims, drops control characters and collapses blanks. */
    public static SearchQuery of(String input) {
        String cleaned = input == null ? "" : input.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        String normalized = normalize(cleaned);
        List<String> terms = new ArrayList<>();
        for (String term : normalized.split(" ")) {
            if (!term.isEmpty()) terms.add(term);
        }
        return new SearchQuery(cleaned, normalized, terms);
    }

    /** Lower-case and strip diacritics ("Čeština" and "cestina" are equal). */
    public static String normalize(String value) {
        if (value == null) return "";
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).trim();
    }

    public String raw() {
        return raw;
    }

    public int length() {
        return raw.length();
    }

    public boolean isEmpty() {
        return terms.isEmpty();
    }

    /**
     * Relevance of the candidate or -1 when it does not match. Every term has to occur in one of the fields;
     * exact matches rank before prefix matches, word starts and plain substrings. The first field is the title
     * and weighs more than the secondary fields.
     */
    public int score(String title, String... secondary) {
        if (terms.isEmpty()) return -1;
        String normalizedTitle = normalize(title);
        String[] others = new String[secondary.length];
        for (int i = 0; i < secondary.length; i++) others[i] = normalize(secondary[i]);

        int total = 0;
        for (String term : terms) {
            int best = fieldScore(normalizedTitle, term);
            for (String other : others) best = Math.max(best, fieldScore(other, term) / 2);
            if (best <= 0) return -1;
            total += best;
        }
        if (normalizedTitle.equals(normalized)) total += 100;
        else if (normalizedTitle.startsWith(normalized)) total += 50;
        return total;
    }

    private static int fieldScore(String field, String term) {
        if (field.isEmpty()) return 0;
        if (field.equals(term)) return 100;
        if (field.startsWith(term)) return 80;
        int index = field.indexOf(term);
        while (index >= 0) {
            if (!Character.isLetterOrDigit(field.charAt(index - 1))) return 60;
            index = field.indexOf(term, index + 1);
        }
        return field.contains(term) ? 40 : 0;
    }
}
