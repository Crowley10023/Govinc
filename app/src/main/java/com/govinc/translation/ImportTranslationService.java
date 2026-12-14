package com.govinc.translation;

import com.govinc.util.OpenAIUtil;
import org.json.JSONException;
import org.json.JSONObject;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The import-time translation (import wizard: control name, detail and domain are translated before they are saved).
 * Formerly a static in-memory cache in the REST controller; now the results are stored through
 * {@link ContentTranslationService} like all other translations, keyed by the language and the hash of the (normalised)
 * source text, so identical texts are not translated twice, also across restarts and servers. Old entries are dropped
 * after {@code app.translation.import-snippet-ttl-days}.
 */
@Service
public class ImportTranslationService {

    /** The translated texts ({@code name}, {@code detail}, {@code domain}) and whether they all came from the store. */
    public record Result(Map<String, String> translated, boolean cached) {
    }

    private final ContentTranslationService translations;
    private final ContentTranslationRepository repository;
    private final TranslationSettings settings;
    private final OpenAIUtil ai;

    public ImportTranslationService(ContentTranslationService translations, ContentTranslationRepository repository,
                                    TranslationSettings settings, OpenAIUtil ai) {
        this.translations = translations;
        this.repository = repository;
        this.settings = settings;
        this.ai = ai;
    }

    /**
     * @throws OpenAIUtil.AiUnavailableException when the provider is not configured, does not answer or the answer is unusable
     */
    public Result translate(String language, String name, String detail, String domain) {
        String target = TranslationTypes.normalizeLanguage(language) == null ? language.strip().toLowerCase(Locale.ROOT) : TranslationTypes.normalizeLanguage(language);
        repository.deleteOlderThan(TranslationTypes.IMPORT_SNIPPET, LocalDateTime.now().minusDays(settings.importSnippetTtlDays()));

        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("name", normalise(name));
        sources.put("detail", normalise(detail));
        sources.put("domain", normalise(domain));
        Map<String, String> translated = new LinkedHashMap<>();
        boolean allStored = true;
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            if (entry.getValue().isEmpty()) {
                translated.put(entry.getKey(), "");
                continue;
            }
            Optional<ContentTranslation> stored = translations.findStored(TranslationTypes.IMPORT_SNIPPET, 0L, TranslationTypes.hash(entry.getValue()), target);
            if (stored.isPresent() && stored.get().getText() != null) {
                translated.put(entry.getKey(), stored.get().getText());
            } else {
                allStored = false;
            }
        }
        if (allStored) return new Result(translated, true);

        String answer = OpenAIUtil.requireUsable(ai.askAI(buildPrompt(name, detail, domain, TranslationTypes.languageName(target))));
        Map<String, String> fresh;
        try {
            fresh = parse(answer);
        } catch (JSONException e) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, "unparsable translation response");
        }
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            String text = fresh.getOrDefault(entry.getKey(), "");
            if (!entry.getValue().isEmpty() && !text.isBlank()) {
                translations.storeGenerated(TranslationTypes.IMPORT_SNIPPET, 0L, TranslationTypes.hash(entry.getValue()), target, null,
                        entry.getValue(), text, null, null, true);
            }
        }
        return new Result(fresh, false);
    }

    /** Lenient matching: case, surrounding and repeated white space do not matter. */
    static String normalise(String text) {
        return text == null ? "" : text.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    static String buildPrompt(String name, String detail, String domain, String targetLanguage) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Translate the following security control information to ").append(targetLanguage).append(".\n");
        prompt.append("Respond ONLY with a valid JSON object containing 'name', 'detail', and 'domain' keys. Do not include markdown or any other text.\n\n");
        prompt.append("Original security control:\n");
        if (name != null && !name.isEmpty()) prompt.append("Name: ").append(name).append("\n");
        if (detail != null && !detail.isEmpty()) prompt.append("Detail: ").append(detail).append("\n");
        if (domain != null && !domain.isEmpty()) prompt.append("Domain: ").append(domain).append("\n");
        prompt.append("\nReturn format (valid JSON only):\n");
        prompt.append("{\"name\": \"translated name here\", \"detail\": \"translated detail here\", \"domain\": \"translated domain here\"}\n\n");
        prompt.append("Important: Return ONLY the JSON object, no explanations or markdown code blocks.");
        return prompt.toString();
    }

    static Map<String, String> parse(String response) throws JSONException {
        JSONObject json = new JSONObject(ContentLanguageDetector.stripFences(response));
        Map<String, String> result = new LinkedHashMap<>();
        result.put("name", json.optString("name", ""));
        result.put("detail", json.optString("detail", ""));
        result.put("domain", json.optString("domain", ""));
        return result;
    }
}
