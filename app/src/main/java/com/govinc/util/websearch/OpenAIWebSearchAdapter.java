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
import java.util.Map;

/**
 * OpenAI adapter: the Responses API ({@code POST {baseUrl}/responses}) with the {@code web_search} tool.
 * Cited sources are the {@code url_citation} annotations of the answer; the sources the search tool reports for its
 * calls ({@code web_search_call.action.sources}) are added so that a URL the model names can be checked against pages the
 * provider really retrieved. Nothing is stored at the provider ({@code store=false}).
 */
public final class OpenAIWebSearchAdapter implements WebSearchAdapter {

    private static final Logger log = LoggerFactory.getLogger(OpenAIWebSearchAdapter.class);
    static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    static final String DEFAULT_MODEL = "gpt-4.1";

    private final AIProvider provider;
    private final RestTemplate restTemplate;

    public OpenAIWebSearchAdapter(AIProvider provider, RestTemplate restTemplate) {
        this.provider = provider;
        this.restTemplate = restTemplate;
    }

    @Override
    public WebSearchResult search(String prompt, int maxSearches) {
        String apiKey = provider.getSetting("apiKey");
        if (apiKey == null || apiKey.isBlank()) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.NOT_CONFIGURED, "No OpenAI API key configured");
        }
        String model = blankToDefault(provider.getSetting("model"), DEFAULT_MODEL);
        String baseUrl = blankToDefault(provider.getSetting("baseUrl"), DEFAULT_BASE_URL);

        JSONObject request = new JSONObject();
        request.put("model", model);
        request.put("input", prompt);
        request.put("tools", new JSONArray().put(new JSONObject().put("type", "web_search")));
        request.put("tool_choice", "auto");
        request.put("max_tool_calls", Math.max(1, maxSearches));
        request.put("include", new JSONArray().put("web_search_call.action.sources"));
        request.put("store", false);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey.trim());
        String body = post(baseUrl.replaceAll("/+$", "") + "/responses", new HttpEntity<>(request.toString(), headers));
        try {
            return parse(body);
        } catch (JSONException e) {
            throw failed("unparsable OpenAI response");
        }
    }

    static WebSearchResult parse(String responseBody) {
        JSONObject root = new JSONObject(responseBody);
        JSONObject error = root.optJSONObject("error");
        if (error != null) {
            throw failed("OpenAI reported an error (" + error.optString("code", "unknown") + ")");
        }
        if ("failed".equals(root.optString("status"))) {
            throw failed("OpenAI response status failed");
        }
        StringBuilder text = new StringBuilder();
        Map<String, WebSearchResult.Citation> cited = new LinkedHashMap<>();
        Map<String, WebSearchResult.Citation> retrieved = new LinkedHashMap<>();
        int searches = 0;
        JSONArray output = root.optJSONArray("output");
        for (int i = 0; output != null && i < output.length(); i++) {
            JSONObject item = output.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("type");
            if ("web_search_call".equals(type)) {
                searches++;
                JSONObject action = item.optJSONObject("action");
                JSONArray sources = action == null ? null : action.optJSONArray("sources");
                for (int s = 0; sources != null && s < sources.length(); s++) {
                    JSONObject source = sources.optJSONObject(s);
                    if (source != null) addCitation(retrieved, source.optString("url"), source.optString("title"));
                }
            } else if ("message".equals(type)) {
                JSONArray content = item.optJSONArray("content");
                for (int c = 0; content != null && c < content.length(); c++) {
                    JSONObject part = content.optJSONObject(c);
                    if (part == null || !"output_text".equals(part.optString("type"))) continue;
                    if (text.length() > 0) text.append('\n');
                    text.append(part.optString("text"));
                    JSONArray annotations = part.optJSONArray("annotations");
                    for (int a = 0; annotations != null && a < annotations.length(); a++) {
                        JSONObject annotation = annotations.optJSONObject(a);
                        if (annotation != null && "url_citation".equals(annotation.optString("type"))) {
                            addCitation(cited, annotation.optString("url"), annotation.optString("title"));
                        }
                    }
                }
            }
        }
        if (text.toString().isBlank()) throw failed("OpenAI returned no text");
        Map<String, WebSearchResult.Citation> merged = new LinkedHashMap<>(cited);
        retrieved.forEach(merged::putIfAbsent);
        return new WebSearchResult(text.toString(), new ArrayList<>(merged.values()), searches);
    }

    private String post(String url, HttpEntity<String> entity) {
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw failed("OpenAI returned " + response.getStatusCode().value());
            }
            return response.getBody();
        } catch (RestClientResponseException e) {
            throw failed("OpenAI returned " + e.getStatusCode().value());
        } catch (OpenAIUtil.AiUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("[ai-web-search] OpenAI call failed: {}", e.getClass().getSimpleName());
            throw failed("OpenAI call failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    static void addCitation(Map<String, WebSearchResult.Citation> target, String url, String title) {
        if (url == null || url.isBlank()) return;
        target.putIfAbsent(url.strip(), new WebSearchResult.Citation(url.strip(), title == null ? "" : title.strip()));
    }

    static OpenAIUtil.AiUnavailableException failed(String technicalMessage) {
        return new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, technicalMessage);
    }

    static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
