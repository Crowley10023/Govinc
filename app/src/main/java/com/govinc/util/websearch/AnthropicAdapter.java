package com.govinc.util.websearch;

import com.govinc.entity.AIProvider;
import com.govinc.util.OpenAIUtil;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Anthropic adapter: the Messages API ({@code POST {baseUrl}/v1/messages}). {@link #complete} is the plain call;
 * {@link #search} adds the {@code web_search} server tool. Cited sources are the {@code web_search_result_location}
 * citations of the text blocks; the pages the tool retrieved ({@code web_search_tool_result}) are added so that a URL
 * the model names can be checked against pages the provider really retrieved.
 */
public final class AnthropicAdapter implements WebSearchAdapter {

    private static final Logger log = LoggerFactory.getLogger(AnthropicAdapter.class);
    static final String DEFAULT_BASE_URL = "https://api.anthropic.com";
    static final String DEFAULT_MODEL = "claude-sonnet-4-20250514";
    static final String API_VERSION = "2023-06-01";
    private static final int DEFAULT_MAX_TOKENS = 8192;
    private static final int MAX_CONTINUATIONS = 3;

    private final AIProvider provider;
    private final RestTemplate restTemplate;

    public AnthropicAdapter(AIProvider provider, RestTemplate restTemplate) {
        this.provider = provider;
        this.restTemplate = restTemplate;
    }

    /** Plain completion without tools: the text of the answer. */
    public String complete(String prompt) {
        return parse(call(prompt, 0)).text();
    }

    @Override
    public WebSearchResult search(String prompt, int maxSearches) {
        return parse(call(prompt, Math.max(1, maxSearches)));
    }

    /** The responses of one turn: more than one when the server tool paused the turn and it had to be continued. */
    private List<JSONObject> call(String prompt, int maxSearches) {
        String apiKey = provider.getSetting("apiKey");
        if (apiKey == null || apiKey.isBlank()) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.NOT_CONFIGURED, "No Anthropic API key configured");
        }
        String model = OpenAIWebSearchAdapter.blankToDefault(provider.getSetting("model"), DEFAULT_MODEL);
        String baseUrl = OpenAIWebSearchAdapter.blankToDefault(provider.getSetting("baseUrl"), DEFAULT_BASE_URL).replaceAll("/+$", "");
        int maxTokens = DEFAULT_MAX_TOKENS;
        String configured = provider.getSetting("maxTokens");
        if (configured != null && configured.trim().matches("\\d{2,6}")) maxTokens = Integer.parseInt(configured.trim());

        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "user").put("content", prompt));
        List<JSONObject> responses = new ArrayList<>();
        for (int round = 0; round <= MAX_CONTINUATIONS; round++) {
            JSONObject request = new JSONObject();
            request.put("model", model);
            request.put("max_tokens", maxTokens);
            request.put("messages", messages);
            if (maxSearches > 0) {
                request.put("tools", new JSONArray().put(new JSONObject()
                        .put("type", "web_search_20250305").put("name", "web_search").put("max_uses", maxSearches)));
            }
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-api-key", apiKey.trim());
            headers.set("anthropic-version", API_VERSION);
            String body = post(baseUrl + "/v1/messages", new HttpEntity<>(request.toString(), headers));
            JSONObject response;
            try {
                response = new JSONObject(body);
            } catch (JSONException e) {
                throw OpenAIWebSearchAdapter.failed("unparsable Anthropic response");
            }
            responses.add(response);
            if (!"pause_turn".equals(response.optString("stop_reason")) || response.optJSONArray("content") == null) break;
            messages.put(new JSONObject().put("role", "assistant").put("content", response.getJSONArray("content")));
        }
        return responses;
    }

    static WebSearchResult parse(List<JSONObject> responses) {
        StringBuilder text = new StringBuilder();
        Map<String, WebSearchResult.Citation> cited = new LinkedHashMap<>();
        Map<String, WebSearchResult.Citation> retrieved = new LinkedHashMap<>();
        int searches = 0;
        for (JSONObject root : responses) {
            if ("error".equals(root.optString("type"))) {
                throw OpenAIWebSearchAdapter.failed("Anthropic reported an error");
            }
            searches += collect(root, text, cited, retrieved);
        }
        if (text.toString().isBlank()) throw OpenAIWebSearchAdapter.failed("Anthropic returned no text");
        Map<String, WebSearchResult.Citation> merged = new LinkedHashMap<>(cited);
        retrieved.forEach(merged::putIfAbsent);
        return new WebSearchResult(text.toString(), new ArrayList<>(merged.values()), searches);
    }

    private static int collect(JSONObject root, StringBuilder text, Map<String, WebSearchResult.Citation> cited,
                               Map<String, WebSearchResult.Citation> retrieved) {
        int searches = 0;
        JSONArray content = root.optJSONArray("content");
        for (int i = 0; content != null && i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null) continue;
            switch (block.optString("type")) {
                case "text" -> {
                    text.append(block.optString("text"));
                    JSONArray citations = block.optJSONArray("citations");
                    for (int c = 0; citations != null && c < citations.length(); c++) {
                        JSONObject citation = citations.optJSONObject(c);
                        if (citation != null && "web_search_result_location".equals(citation.optString("type"))) {
                            OpenAIWebSearchAdapter.addCitation(cited, citation.optString("url"), citation.optString("title"));
                        }
                    }
                }
                case "server_tool_use" -> {
                    if ("web_search".equals(block.optString("name"))) searches++;
                }
                case "web_search_tool_result" -> {
                    JSONArray results = block.optJSONArray("content");
                    for (int r = 0; results != null && r < results.length(); r++) {
                        JSONObject result = results.optJSONObject(r);
                        if (result != null && "web_search_result".equals(result.optString("type"))) {
                            OpenAIWebSearchAdapter.addCitation(retrieved, result.optString("url"), result.optString("title"));
                        }
                    }
                }
                default -> { }
            }
        }
        return searches;
    }

    private String post(String url, HttpEntity<String> entity) {
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw OpenAIWebSearchAdapter.failed("Anthropic returned " + response.getStatusCode().value());
            }
            return response.getBody();
        } catch (RestClientResponseException e) {
            throw OpenAIWebSearchAdapter.failed("Anthropic returned " + e.getStatusCode().value());
        } catch (OpenAIUtil.AiUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("[ai-web-search] Anthropic call failed: {}", e.getClass().getSimpleName());
            throw OpenAIWebSearchAdapter.failed("Anthropic call failed (" + e.getClass().getSimpleName() + ")");
        }
    }
}
