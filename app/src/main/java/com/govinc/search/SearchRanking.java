package com.govinc.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** Shared ranking step of the providers: best score first, per-object authorization only for the hits that are kept. */
final class SearchRanking {

    private SearchRanking() {
    }

    static List<SearchHit> top(List<SearchHit> candidates, int maxHits, Predicate<SearchHit> allowed) {
        List<SearchHit> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparingInt(SearchHit::score).reversed()
                .thenComparing(hit -> hit.title() == null ? "" : hit.title().toLowerCase(Locale.ROOT)));
        List<SearchHit> result = new ArrayList<>();
        for (SearchHit hit : sorted) {
            if (result.size() >= maxHits) break;
            if (allowed == null || allowed.test(hit)) result.add(hit);
        }
        return result;
    }
}
