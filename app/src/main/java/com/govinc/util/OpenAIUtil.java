package com.govinc.util;

import com.govinc.entity.AIProvider;
import com.govinc.entity.OpenAIConfiguration;
import com.govinc.entity.AIPromptCache;
import com.govinc.repository.AIProviderRepository;
import com.govinc.repository.OpenAIConfigurationRepository;
import com.govinc.repository.AIPromptCacheRepository;
import com.govinc.util.websearch.AnthropicAdapter;
import com.govinc.util.websearch.OpenAIWebSearchAdapter;
import com.govinc.util.websearch.WebSearchAdapter;
import com.govinc.util.websearch.WebSearchResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.http.*;
import org.json.JSONObject;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/**
 * OpenAIUtil handles AI requests by routing them to the configured active
 * provider.
 * Supports multiple providers: OpenAI, Ollama, etc.
 */
@Component
public class OpenAIUtil {
    private static final Logger log = LoggerFactory.getLogger(OpenAIUtil.class);

    private final OpenAIConfigurationRepository configRepository;
    private final AIProviderRepository providerRepository;
    private final AIPromptCacheRepository cacheRepository;

    @org.springframework.beans.factory.annotation.Value("${app.ai.timeout-seconds:120}")
    private int timeoutSeconds = 120;

    /** Longer prompts (whole documents) are never kept in the prompt cache. */
    @org.springframework.beans.factory.annotation.Value("${app.ai.cache.max-prompt-chars:20000}")
    private int maxCachedPromptChars = 20_000;

    @Autowired
    public OpenAIUtil(OpenAIConfigurationRepository configRepository, AIProviderRepository providerRepository,
            AIPromptCacheRepository cacheRepository) {
        this.configRepository = configRepository;
        this.providerRepository = providerRepository;
        this.cacheRepository = cacheRepository;
    }

    public String askAI(String prompt) {
        return askAI(prompt, true);
    }

    /** Why an AI call could not deliver a usable answer. */
    public enum AiFailure { NOT_CONFIGURED, FAILED }

    /**
     * Thrown by {@link #askAIOrThrow} when no (usable) AI answer is available. The message is technical (log only);
     * the HTTP layer (GlobalExceptionHandler) turns it into a localised 503 / 502 response.
     */
    public static class AiUnavailableException extends RuntimeException {
        private final AiFailure failure;

        public AiUnavailableException(AiFailure failure, String technicalMessage) {
            super(technicalMessage);
            this.failure = failure;
        }

        public AiFailure getFailure() {
            return failure;
        }
    }

    /** askAI never throws: it reports problems as plain text. These are the prefixes of those texts. */
    private static final String[] NOT_CONFIGURED_PREFIXES = {
            "No AI provider configured", "The configured AI provider", "No OpenAI API key", "No Ollama model",
            "No API key configured", "No Anthropic API key", "Unsupported AI provider" };
    private static final String[] FAILURE_PREFIXES = {
            "Error calling ", "OpenAI API response: 401", "OpenAI returned code", "OpenAI Custom API error", "Ollama returned code",
            "Anthropic provider not yet" };

    /** True when the text returned by {@link #askAI} is one of its own error / "not configured" messages. */
    public static boolean isErrorResult(String result) {
        return failureOf(result) != null;
    }

    /** The kind of failure a text returned by {@link #askAI} reports; null when it is a regular answer. */
    public static AiFailure failureOf(String result) {
        if (result == null || result.isBlank()) {
            return AiFailure.FAILED;
        }
        for (String prefix : NOT_CONFIGURED_PREFIXES) {
            if (result.startsWith(prefix)) {
                return AiFailure.NOT_CONFIGURED;
            }
        }
        for (String prefix : FAILURE_PREFIXES) {
            if (result.startsWith(prefix)) {
                return AiFailure.FAILED;
            }
        }
        return null;
    }

    /** True when an active provider is configured (it may still be unreachable). */
    public boolean isConfigured() {
        OpenAIConfiguration config = configRepository.findAll().stream().findFirst().orElse(null);
        return config != null && config.getActiveProvider() != null && config.getActiveProvider().isActive();
    }

    /** Like {@link #askAI(String, boolean)} but throws {@link AiUnavailableException} instead of returning an error text. */
    public String askAIOrThrow(String prompt, boolean cache) {
        return requireUsable(askAI(prompt, cache));
    }

    /**
     * Returns the text of an {@link #askAI} call when it is a real answer and throws {@link AiUnavailableException}
     * when it is one of askAI's error / "not configured" messages (or empty).
     */
    public static String requireUsable(String result) {
        AiFailure failure = failureOf(result);
        if (failure != null) {
            throw new AiUnavailableException(failure, result == null || result.isBlank() ? "empty AI response" : result);
        }
        return result;
    }

    public String askAIOrThrow(String prompt) {
        return askAIOrThrow(prompt, true);
    }

    private RestTemplate newRestTemplate() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(Math.max(1, timeoutSeconds) * 1000);
        return new RestTemplate(factory);
    }

    /**
     * Main method to ask AI using the active provider
     * Checks cache first for exact prompt matches before making API calls
     */
    public String askAI(String prompt, boolean cache) {
        log.debug("AI request ({} characters, cache={})", prompt == null ? 0 : prompt.length(), cache);
        OpenAIConfiguration config = configRepository.findAll().stream().findFirst().orElse(null);

        if (config == null || config.getActiveProvider() == null) {
            return "No AI provider configured. Please configure a provider in AI settings.";
        }

        AIProvider provider = config.getActiveProvider();

        if (!provider.isActive()) {
            return "The configured AI provider (" + provider.getDisplayName() + ") is not active.";
        }

        // Documents are sent to the provider but not retained: oversized prompts bypass the cache
        cache = cache && prompt != null && prompt.length() <= maxCachedPromptChars;

        // Check cache for exact prompt match
        if (cache) {
            String cachedResult = getCachedResponse(prompt, provider.getName());
            if (cachedResult != null) {
                log.debug("AI cache hit ({} characters)", cachedResult.length());
                return cachedResult;
            }
        }

        String result = routeToProvider(prompt, provider);
        log.debug("AI response received ({} characters)", result == null ? 0 : result.length());

        // Cache the result if it's not an error
        if (cache && !isErrorResult(result)) {
            cacheResponse(prompt, result, provider.getName());
        }

        return result;
    }

    /**
     * Return a short description of charting capabilities that can be included in
     * prompts so the AI knows what chart types the system can generate.
     * Currently supported chart types: pie, bar, line.
     *
     * The AI may include a "chart" object in the JSON it returns with the
     * following schema:
     * {
     *   "type": "pie|bar|line",
     *   "title": "Chart title",
     *   "data": { "labels": ["A","B"], "values": [10,20] },
     *   "options": { "width": 600, "height": 400 }
     * }
     *
     * The report generator will attempt to render such charts using JFreeChart.
     */
    public String getChartCapabilities() {
        return "Available chart types: pie, bar, line.\n" +
               "If you want a chart included in the report, include a \"chart\" object in the section JSON with the following schema:\n" +
               "{\n" +
               "  \"type\": \"pie|bar|line\",\n" +
               "  \"title\": \"Chart title\",\n" +
               "  \"data\": { \"labels\": [\"A\", \"B\"], \"values\": [10, 20] },\n" +
               "  \"options\": { \"width\": 600, \"height\": 400 }\n" +
               "}\n" +
               "The report generator will render the chart using JFreeChart and embed it into the Word report.";
    }

    /**
     * Check cache for an exact prompt match
     * Uses SHA-256 hash for exact matching
     */
    private String getCachedResponse(String prompt, String providerName) {
        try {
            String hash = hashPrompt(prompt);
            Optional<AIPromptCache> cached = cacheRepository.findByPromptHashAndProviderName(hash, providerName);
            if (cached.isPresent()) {
                AIPromptCache cache = cached.get();
                cache.recordHit();
                cacheRepository.save(cache);
                return cache.getResponse();
            }
        } catch (Exception e) {
            log.warn("Error checking AI cache: {}", e.getMessage());
        }
        return null;
    }

    /**
     * Cache a prompt and its response
     */
    private void cacheResponse(String prompt, String response, String providerName) {
        try {
            String hash = hashPrompt(prompt);

            // Check if already exists
            Optional<AIPromptCache> existing = cacheRepository.findByPromptHashAndProviderName(hash, providerName);
            if (existing.isPresent()) {
                AIPromptCache cache = existing.get();
                cache.recordHit();
                cacheRepository.save(cache);
            } else {
                AIPromptCache cache = new AIPromptCache(prompt, hash, response, providerName);
                cacheRepository.save(cache);
                log.debug("AI response cached ({} characters)", response == null ? 0 : response.length());
            }
        } catch (Exception e) {
            log.warn("Error caching AI response: {}", e.getMessage());
        }
    }

    /**
     * Generate SHA-256 hash of prompt for exact matching
     */
    private String hashPrompt(String prompt) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(prompt.getBytes(StandardCharsets.UTF_8));
        StringBuilder hexString = new StringBuilder();
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1)
                hexString.append('0');
            hexString.append(hex);
        }
        return hexString.toString();
    }

    /**
     * Routes the AI request to the appropriate provider based on the provider type
     */
    private String routeToProvider(String prompt, AIProvider provider) {
        String providerName = provider.getName();

        if ("openai".equalsIgnoreCase(providerName)) {
            return askOpenAI(prompt, provider);
        } else if ("openai-custom".equalsIgnoreCase(providerName)) {
            return askOpenAICustom(prompt, provider);
        } else if ("ollama".equalsIgnoreCase(providerName)) {
            return askOllama(prompt, provider);
        } else if ("anthropic".equalsIgnoreCase(providerName)) {
            return askAnthropic(prompt, provider);
        } else {
            return "Unsupported AI provider: " + providerName;
        }
    }

    /**
     * Call OpenAI API
     */
    private String askOpenAI(String prompt, AIProvider provider) {
        try {
            String apiKey = provider.getSetting("apiKey");
            String model = provider.getSetting("model");
            String baseUrl = provider.getSetting("baseUrl");

            if (apiKey == null || apiKey.trim().isEmpty()) {
                return "No OpenAI API key configured. Please set the API key in provider settings.";
            }

            if (model == null || model.trim().isEmpty()) {
                model = "gpt-3.5-turbo";
            }

            if (baseUrl == null || baseUrl.trim().isEmpty()) {
                baseUrl = "https://api.openai.com/v1";
            }

            RestTemplate restTemplate = newRestTemplate();
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(apiKey.trim());

            JSONObject requestObj = new JSONObject();
            requestObj.put("model", model);
            requestObj.put("messages", List.of(Map.of("role", "user", "content", prompt)));

            String url = baseUrl + "/chat/completions";
            HttpEntity<String> entity = new HttpEntity<>(requestObj.toString(), headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                JSONObject body = new JSONObject(response.getBody());
                return body.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
            } else if (response.getStatusCode().value() == 401) {
                String body = response.getBody();
                String errorMsg = "OpenAI API response: 401 Unauthorized. Your API key is likely missing, invalid, or not active.";
                if (body != null && !body.isEmpty()) {
                    try {
                        JSONObject errorObj = new JSONObject(body);
                        if (errorObj.has("error")) {
                            errorMsg += " Details: " + errorObj.getJSONObject("error").optString("message", body);
                        } else {
                            errorMsg += " Response: " + body;
                        }
                    } catch (Exception e) {
                        errorMsg += " Response: " + body;
                    }
                }
                return errorMsg;
            } else {
                String body = response.getBody();
                String errorMsg = "OpenAI returned code: " + response.getStatusCode();
                if (body != null && !body.isEmpty()) {
                    try {
                        JSONObject errorObj = new JSONObject(body);
                        if (errorObj.has("error")) {
                            errorMsg += ". Error: " + errorObj.getJSONObject("error").optString("message", body);
                        } else {
                            errorMsg += ". Response: " + body;
                        }
                    } catch (Exception e) {
                        errorMsg += ". Response: " + body;
                    }
                }
                return errorMsg;
            }
        } catch (HttpClientErrorException e) {
            String errorMsg = "Error calling OpenAI: " + e.getStatusCode();
            String body = e.getResponseBodyAsString();
            if (body != null && !body.isEmpty()) {
                try {
                    JSONObject errorObj = new JSONObject(body);
                    if (errorObj.has("error")) {
                        errorMsg += ". " + errorObj.getJSONObject("error").optString("message", body);
                    } else {
                        errorMsg += ". Response: " + body;
                    }
                } catch (Exception ex) {
                    errorMsg += ". Response: " + body;
                }
            }
            return errorMsg;
        } catch (Exception e) {
            return "Error calling OpenAI: " + e.getMessage();
        }
    }

    /**
     * Call Ollama API
     */
    private String askOllama(String prompt, AIProvider provider) {
        try {
            String model = provider.getSetting("model");
            String baseUrl = provider.getSetting("baseUrl");

            if (model == null || model.trim().isEmpty()) {
                return "No Ollama model configured. Please set the model in provider settings.";
            }

            if (baseUrl == null || baseUrl.trim().isEmpty()) {
                baseUrl = "http://localhost:11434";
            }

            RestTemplate restTemplate = newRestTemplate();
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            JSONObject requestObj = new JSONObject();
            requestObj.put("model", model);
            requestObj.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            // Set stream to false to get the complete response in one go, not streaming
            // tokens
            requestObj.put("stream", false);

            String url = baseUrl + "/api/chat";
            HttpEntity<String> entity = new HttpEntity<>(requestObj.toString(), headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                JSONObject body = new JSONObject(response.getBody());
                if (body.has("message") && body.getJSONObject("message").has("content")) {
                    return body.getJSONObject("message").getString("content");
                } else if (body.has("message") && body.getJSONObject("message").has("text")) {
                    return body.getJSONObject("message").getString("text");
                }
            } else {
                return "Ollama returned code: " + response.getStatusCode();
            }
        } catch (Exception e) {
            return "Error calling Ollama: " + e.getMessage();
        }
        return "";
    }

    /**
     * Call OpenAI-compatible API with custom headers and configuration
     * Supports proprietary OpenAI-compatible APIs that use custom authentication
     * headers
     */
    private String askOpenAICustom(String prompt, AIProvider provider) {
        String errorMsg = "OpenAI Custom API error";
        try {
            String apiKey = provider.getSetting("apiKey");
            String model = provider.getSetting("model");
            String baseUrl = provider.getSetting("baseUrl");
            String headerName = provider.getSetting("headerName");
            String maxTokens = provider.getSetting("maxTokens");

            if (apiKey == null || apiKey.trim().isEmpty()) {
                return "No API key configured for OpenAI Custom provider.";
            }

            if (model == null || model.trim().isEmpty()) {
                model = "gpt-3.5-turbo";
            }

            if (baseUrl == null || baseUrl.trim().isEmpty()) {
                baseUrl = "https://api.openai.com/v1";
            }

            // Default to "api-key" header if not specified, but allow customization
            if (headerName == null || headerName.trim().isEmpty()) {
                headerName = "api-key";
            }

            RestTemplate restTemplate = newRestTemplate();
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set(headerName, apiKey.trim());

            JSONObject requestObj = new JSONObject();
            requestObj.put("model", model);
            requestObj.put("messages", List.of(Map.of("role", "user", "content", prompt)));

            // Add max_completion_tokens if configured
            if (maxTokens != null && !maxTokens.trim().isEmpty()) {
                try {
                    requestObj.put("max_completion_tokens", Integer.parseInt(maxTokens));
                } catch (NumberFormatException e) {
                    // Ignore if not a valid number
                }
            }

            String url = baseUrl + "/chat/completions";
            HttpEntity<String> entity = new HttpEntity<>(requestObj.toString(), headers);

            // The request (API key header, prompt) and the raw response are deliberately not echoed into error texts
            ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                JSONObject body = new JSONObject(response.getBody());
                return body.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
            } else if (response.getStatusCode().value() == 401) {
                String body = response.getBody();
                if (body != null && !body.isEmpty()) {
                    try {
                        JSONObject errorObj = new JSONObject(body);
                        if (errorObj.has("error")) {
                            errorMsg += " Details: " + errorObj.getJSONObject("error").optString("message", body);
                        } else {
                            errorMsg += " Response: " + body;
                        }
                    } catch (Exception e) {
                        errorMsg += " Response: " + body;
                    }
                }
                return errorMsg;
            } else {
                String body = response.getBody();
                errorMsg += response.getStatusCode();
                if (body != null && !body.isEmpty()) {
                    errorMsg += "body \n\n" + body;
                    try {
                        JSONObject errorObj = new JSONObject(body);
                        if (errorObj.has("error")) {
                            errorMsg += ". Error: " + errorObj.getJSONObject("error").optString("message", body);
                        } else {
                            errorMsg += ". Response: " + body;
                        }
                    } catch (Exception e) {
                        errorMsg += ". Response: " + body;
                    }
                }
                return errorMsg;
            }
        } catch (HttpClientErrorException e) {
            errorMsg += e.getStatusCode();
            String body = e.getResponseBodyAsString();
            if (body != null && !body.isEmpty()) {
                try {
                    JSONObject errorObj = new JSONObject(body);
                    if (errorObj.has("error")) {
                        errorMsg += ". " + errorObj.getJSONObject("error").optString("message", body);
                    } else {
                        errorMsg += ". Response: " + body;
                    }
                } catch (Exception ex) {
                    errorMsg += ". Response: " + body;
                }
            }
            return errorMsg;
        } catch (Exception e) {
            return "Error calling OpenAI Custom API: " + e.getMessage();
        }
    }

    /**
     * Call the Anthropic Messages API (see {@link AnthropicAdapter}).
     */
    private String askAnthropic(String prompt, AIProvider provider) {
        try {
            return new AnthropicAdapter(provider, newRestTemplate()).complete(prompt);
        } catch (AiUnavailableException e) {
            return e.getFailure() == AiFailure.NOT_CONFIGURED
                    ? "No Anthropic API key configured."
                    : "Error calling Anthropic: " + e.getMessage();
        } catch (Exception e) {
            return "Error calling Anthropic: " + e.getMessage();
        }
    }

    // ------------------------------------------------------------------------------------------------------
    // Web search (tool-enabled call path, CR-008 point 1.4)
    // ------------------------------------------------------------------------------------------------------

    /** Name of the provider setting that switches the web search feature on (default off). */
    public static final String SETTING_SUPPORTS_WEB_SEARCH = "supportsWebSearch";

    /** Whether "Check internet" can run with the active provider, and if not why. */
    public enum WebSearchStatus {
        AVAILABLE,
        /** No active provider is configured. */
        NO_PROVIDER,
        /** The provider type can search, but an administrator has not confirmed "Supports web search". */
        NOT_ENABLED,
        /** The provider type (Ollama, OpenAI custom) has no web search adapter. */
        PROVIDER_UNSUPPORTED
    }

    /** Provider types that have a web search adapter. */
    private static boolean hasWebSearchAdapter(AIProvider provider) {
        return "openai".equalsIgnoreCase(provider.getName()) || "anthropic".equalsIgnoreCase(provider.getName());
    }

    public static boolean isWebSearchEnabled(AIProvider provider) {
        return provider != null && "true".equalsIgnoreCase(String.valueOf(provider.getSetting(SETTING_SUPPORTS_WEB_SEARCH)).trim());
    }

    private AIProvider activeProvider() {
        OpenAIConfiguration config = configRepository.findAll().stream().findFirst().orElse(null);
        AIProvider provider = config == null ? null : config.getActiveProvider();
        return provider != null && provider.isActive() ? provider : null;
    }

    public WebSearchStatus webSearchStatus() {
        AIProvider provider = activeProvider();
        if (provider == null) return WebSearchStatus.NO_PROVIDER;
        if (!hasWebSearchAdapter(provider)) return WebSearchStatus.PROVIDER_UNSUPPORTED;
        return isWebSearchEnabled(provider) ? WebSearchStatus.AVAILABLE : WebSearchStatus.NOT_ENABLED;
    }

    /** Type and model of the active provider (for the audit record); never contains secrets. */
    public record ProviderInfo(String type, String displayName, String model) {
    }

    public ProviderInfo activeProviderInfo() {
        AIProvider provider = activeProvider();
        return provider == null ? null : new ProviderInfo(provider.getName(), provider.getDisplayName(), provider.getSetting("model"));
    }

    /**
     * Sends the prompt to the active provider with its web search tool enabled and returns the answer with the
     * citations. There is no fallback to a plain model call: without provider support this throws
     * {@link AiUnavailableException} ({@link AiFailure#NOT_CONFIGURED}).
     */
    public WebSearchResult askWithWebSearch(String prompt, int maxSearches) {
        AIProvider provider = activeProvider();
        if (webSearchStatus() != WebSearchStatus.AVAILABLE) {
            throw new AiUnavailableException(AiFailure.NOT_CONFIGURED, "web search is not available for the active provider");
        }
        log.debug("AI web search request ({} characters, max {} searches)", prompt == null ? 0 : prompt.length(), maxSearches);
        WebSearchAdapter adapter = "anthropic".equalsIgnoreCase(provider.getName())
                ? new AnthropicAdapter(provider, newRestTemplate())
                : new OpenAIWebSearchAdapter(provider, newRestTemplate());
        return adapter.search(prompt, maxSearches);
    }

    /**
     * Get the currently active provider
     */
    public AIProvider getActiveProvider() {
        return providerRepository.findFirstByActiveTrue().orElse(null);
    }

    /**
     * Get all configured providers
     */
    public List<AIProvider> getAllProviders() {
        return providerRepository.findAll();
    }
}
