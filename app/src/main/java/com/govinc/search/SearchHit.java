package com.govinc.search;

/** One search result: a link target with a title and an optional secondary line. {@code score} is only used for ranking. */
public record SearchHit(String id, String title, String subtitle, String url, int score) {
}
