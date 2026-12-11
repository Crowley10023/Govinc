package com.govinc.util.websearch;

import java.util.List;

/**
 * Answer of a tool-enabled (web search) AI call: the model's text, the sources the provider reports as cited
 * and the number of searches the model ran.
 */
public record WebSearchResult(String text, List<Citation> citations, int searches) {

    /** One cited web source. */
    public record Citation(String url, String title) {
    }

    public WebSearchResult {
        text = text == null ? "" : text;
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
