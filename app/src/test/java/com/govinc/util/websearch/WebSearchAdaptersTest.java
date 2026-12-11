package com.govinc.util.websearch;

import com.govinc.entity.AIProvider;
import com.govinc.entity.OpenAIConfiguration;
import com.govinc.repository.AIPromptCacheRepository;
import com.govinc.repository.AIProviderRepository;
import com.govinc.repository.OpenAIConfigurationRepository;
import com.govinc.util.OpenAIUtil;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The provider adapters of the web search call path against a local mock HTTP server: request shape and citation parsing.
 * No real network is used.
 */
class WebSearchAdaptersTest {

    private record Recorded(String method, String path, com.sun.net.httpserver.Headers headers, String body) {
    }

    private HttpServer server;
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private final List<String> replies = new CopyOnWriteArrayList<>();
    private volatile int status = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), exchange.getRequestHeaders(), body));
            String reply = replies.isEmpty() ? "{}" : replies.remove(0);
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private AIProvider provider(String type, String... settings) {
        AIProvider provider = new AIProvider(type, type + " test");
        provider.setActive(true);
        for (int i = 0; i < settings.length; i += 2) provider.setSetting(settings[i], settings[i + 1]);
        return provider;
    }

    private static final String OPENAI_REPLY = new JSONObject()
            .put("status", "completed")
            .put("output", new JSONArray()
                    .put(new JSONObject().put("type", "web_search_call").put("id", "ws_1").put("status", "completed")
                            .put("action", new JSONObject().put("type", "search").put("query", "acme certification")
                                    .put("sources", new JSONArray().put(new JSONObject().put("type", "url").put("url", "https://acme.example/security")))))
                    .put(new JSONObject().put("type", "web_search_call").put("id", "ws_2").put("status", "completed"))
                    .put(new JSONObject().put("type", "message").put("content", new JSONArray()
                            .put(new JSONObject().put("type", "output_text").put("text", "[{\"controlId\":1}]")
                                    .put("annotations", new JSONArray()
                                            .put(new JSONObject().put("type", "url_citation").put("url", "https://acme.example/iso").put("title", "ISO certificate"))
                                            .put(new JSONObject().put("type", "url_citation").put("url", "https://acme.example/iso").put("title", "duplicate")))))))
            .toString();

    @Test
    void theOpenAiAdapterCallsTheResponsesApiWithTheWebSearchToolAndParsesCitations() {
        replies.add(OPENAI_REPLY);
        OpenAIWebSearchAdapter adapter = new OpenAIWebSearchAdapter(provider("openai", "apiKey", "sk-test", "model", "gpt-4.1", "baseUrl", baseUrl() + "/v1"), new RestTemplate());

        WebSearchResult result = adapter.search("Find public information about Acme", 3);

        Recorded request = requests.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/responses");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer sk-test");
        JSONObject body = new JSONObject(request.body());
        assertThat(body.getString("model")).isEqualTo("gpt-4.1");
        assertThat(body.getString("input")).isEqualTo("Find public information about Acme");
        assertThat(body.getJSONArray("tools").getJSONObject(0).getString("type")).isEqualTo("web_search");
        assertThat(body.getInt("max_tool_calls")).isEqualTo(3);
        assertThat(body.getBoolean("store")).isFalse();
        assertThat(body.getJSONArray("include").getString(0)).isEqualTo("web_search_call.action.sources");

        assertThat(result.text()).isEqualTo("[{\"controlId\":1}]");
        assertThat(result.searches()).isEqualTo(2);
        assertThat(result.citations()).extracting(WebSearchResult.Citation::url)
                .containsExactly("https://acme.example/iso", "https://acme.example/security");
        assertThat(result.citations().get(0).title()).isEqualTo("ISO certificate");
    }

    @Test
    void theAnthropicAdapterCallsTheMessagesApiWithTheWebSearchServerToolAndParsesCitations() {
        replies.add(new JSONObject().put("stop_reason", "end_turn").put("content", new JSONArray()
                .put(new JSONObject().put("type", "server_tool_use").put("id", "s1").put("name", "web_search").put("input", new JSONObject().put("query", "acme")))
                .put(new JSONObject().put("type", "web_search_tool_result").put("tool_use_id", "s1").put("content", new JSONArray()
                        .put(new JSONObject().put("type", "web_search_result").put("url", "https://acme.example/security").put("title", "Security page"))))
                .put(new JSONObject().put("type", "text").put("text", "[{\"controlId\":1}]").put("citations", new JSONArray()
                        .put(new JSONObject().put("type", "web_search_result_location").put("url", "https://acme.example/iso").put("title", "ISO").put("cited_text", "x")))))
                .toString());
        AnthropicAdapter adapter = new AnthropicAdapter(provider("anthropic", "apiKey", "sk-ant-test", "model", "claude-test", "baseUrl", baseUrl()), new RestTemplate());

        WebSearchResult result = adapter.search("Find public information about Acme", 5);

        Recorded request = requests.get(0);
        assertThat(request.path()).isEqualTo("/v1/messages");
        assertThat(request.headers().getFirst("x-api-key")).isEqualTo("sk-ant-test");
        assertThat(request.headers().getFirst("anthropic-version")).isEqualTo("2023-06-01");
        JSONObject body = new JSONObject(request.body());
        assertThat(body.getString("model")).isEqualTo("claude-test");
        assertThat(body.getInt("max_tokens")).isPositive();
        assertThat(body.getJSONArray("messages").getJSONObject(0).getString("content")).isEqualTo("Find public information about Acme");
        JSONObject tool = body.getJSONArray("tools").getJSONObject(0);
        assertThat(tool.getString("type")).isEqualTo("web_search_20250305");
        assertThat(tool.getString("name")).isEqualTo("web_search");
        assertThat(tool.getInt("max_uses")).isEqualTo(5);

        assertThat(result.text()).isEqualTo("[{\"controlId\":1}]");
        assertThat(result.searches()).isEqualTo(1);
        assertThat(result.citations()).extracting(WebSearchResult.Citation::url).containsExactly("https://acme.example/iso", "https://acme.example/security");
    }

    @Test
    void anAnthropicPausedTurnIsContinuedAndThePlainCallSendsNoTool() {
        replies.add(new JSONObject().put("stop_reason", "pause_turn").put("content", new JSONArray()
                .put(new JSONObject().put("type", "server_tool_use").put("id", "s1").put("name", "web_search"))).toString());
        replies.add(new JSONObject().put("stop_reason", "end_turn").put("content", new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", "done"))).toString());
        AnthropicAdapter adapter = new AnthropicAdapter(provider("anthropic", "apiKey", "k", "baseUrl", baseUrl() + "/"), new RestTemplate());

        WebSearchResult result = adapter.search("q", 2);

        assertThat(requests).hasSize(2);
        assertThat(new JSONObject(requests.get(1).body()).getJSONArray("messages")).hasSize(2);
        assertThat(result.text()).isEqualTo("done");
        assertThat(result.searches()).isEqualTo(1);

        requests.clear();
        replies.add(new JSONObject().put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", "plain answer"))).toString());
        assertThat(adapter.complete("hello")).isEqualTo("plain answer");
        assertThat(new JSONObject(requests.get(0).body()).has("tools")).isFalse();
    }

    @Test
    void failuresBecomeAnUnavailableExceptionWithoutPromptOrResponseContent() {
        status = 500;
        replies.add("{\"error\":{\"message\":\"secret prompt echo\"}}");
        OpenAIWebSearchAdapter adapter = new OpenAIWebSearchAdapter(provider("openai", "apiKey", "k", "baseUrl", baseUrl()), new RestTemplate());

        assertThatThrownBy(() -> adapter.search("confidential prompt", 1))
                .isInstanceOf(OpenAIUtil.AiUnavailableException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("confidential", "secret prompt echo");
                    assertThat(((OpenAIUtil.AiUnavailableException) e).getFailure()).isEqualTo(OpenAIUtil.AiFailure.FAILED);
                });

        AIProvider noKey = provider("openai", "baseUrl", baseUrl());
        assertThatThrownBy(() -> new OpenAIWebSearchAdapter(noKey, new RestTemplate()).search("x", 1))
                .isInstanceOf(OpenAIUtil.AiUnavailableException.class);
        status = 200;
        replies.add("{\"status\":\"completed\",\"output\":[]}");
        assertThatThrownBy(() -> adapter.search("x", 1)).isInstanceOf(OpenAIUtil.AiUnavailableException.class);
    }

    // ---- routing and capability in OpenAIUtil ---------------------------------------------------------------------

    private OpenAIUtil utilWith(AIProvider active) {
        OpenAIConfigurationRepository configs = mock(OpenAIConfigurationRepository.class);
        OpenAIConfiguration config = new OpenAIConfiguration();
        config.setActiveProvider(active);
        when(configs.findAll()).thenReturn(active == null ? new ArrayList<>() : List.of(config));
        return new OpenAIUtil(configs, mock(AIProviderRepository.class), mock(AIPromptCacheRepository.class));
    }

    @Test
    void webSearchNeedsAnActiveProviderOfASupportedTypeWithTheSettingSwitchedOn() {
        assertThat(utilWith(null).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.NO_PROVIDER);
        assertThat(utilWith(provider("openai", "apiKey", "k")).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.NOT_ENABLED);
        assertThat(utilWith(provider("openai", "supportsWebSearch", "false")).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.NOT_ENABLED);
        assertThat(utilWith(provider("openai", "supportsWebSearch", "true")).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.AVAILABLE);
        assertThat(utilWith(provider("anthropic", "supportsWebSearch", "true")).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.AVAILABLE);
        // no adapter: the setting alone does not make Ollama or an OpenAI-compatible endpoint searchable
        assertThat(utilWith(provider("ollama", "supportsWebSearch", "true")).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.PROVIDER_UNSUPPORTED);
        assertThat(utilWith(provider("openai-custom", "supportsWebSearch", "true")).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.PROVIDER_UNSUPPORTED);
        AIProvider inactive = provider("openai", "supportsWebSearch", "true");
        inactive.setActive(false);
        assertThat(utilWith(inactive).webSearchStatus()).isEqualTo(OpenAIUtil.WebSearchStatus.NO_PROVIDER);
    }

    @Test
    void withoutSupportTheToolCallFailsClosedAndNeverFallsBackToTheModelAlone() {
        OpenAIUtil unsupported = utilWith(provider("ollama", "supportsWebSearch", "true", "model", "llama", "baseUrl", baseUrl()));
        assertThatThrownBy(() -> unsupported.askWithWebSearch("q", 2)).isInstanceOf(OpenAIUtil.AiUnavailableException.class);
        OpenAIUtil off = utilWith(provider("openai", "apiKey", "k", "baseUrl", baseUrl()));
        assertThatThrownBy(() -> off.askWithWebSearch("q", 2)).isInstanceOf(OpenAIUtil.AiUnavailableException.class);
        assertThat(requests).isEmpty();
    }

    @Test
    void theToolCallPathRoutesToTheAdapterOfTheActiveProvider() {
        replies.add(OPENAI_REPLY);
        OpenAIUtil util = utilWith(provider("openai", "supportsWebSearch", "true", "apiKey", "sk-x", "model", "gpt-test", "baseUrl", baseUrl()));
        WebSearchResult result = util.askWithWebSearch("subject", 2);
        assertThat(requests.get(0).path()).isEqualTo("/responses");
        assertThat(result.citations()).hasSize(2);
        assertThat(util.activeProviderInfo().model()).isEqualTo("gpt-test");
    }

    @Test
    void theAnthropicProviderAnswersPlainCallsToo() {
        replies.add(new JSONObject().put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", "hi"))).toString());
        OpenAIUtil util = utilWith(provider("anthropic", "apiKey", "k", "baseUrl", baseUrl()));
        assertThat(util.askAI("hello", false)).isEqualTo("hi");
        assertThat(requests.get(0).path()).isEqualTo("/v1/messages");
    }
}
