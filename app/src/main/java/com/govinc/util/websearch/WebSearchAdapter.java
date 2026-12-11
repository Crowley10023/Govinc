package com.govinc.util.websearch;

/**
 * Provider-specific web search call. An adapter knows how its provider's API expresses the search tool and where it
 * puts the citations; it never falls back to a plain model call.
 */
public interface WebSearchAdapter {

    /**
     * Sends the prompt with the provider's web search tool enabled.
     *
     * @param maxSearches upper bound for the searches the model may run in this call
     * @throws com.govinc.util.OpenAIUtil.AiUnavailableException when the call fails (the message never contains the
     *         prompt or the response)
     */
    WebSearchResult search(String prompt, int maxSearches);
}
