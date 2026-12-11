package com.govinc.translation;

import com.govinc.util.OpenAIUtil;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Batched AI translation with a structured JSON answer (CR-008 point 5.3): several texts per call, the per-catalog
 * glossary with every batch, placeholders / HTML / URLs kept, every result validated ({@link TranslationValidator}).
 * It sends exactly the texts it is given and writes nothing to the log but counts.
 */
@Component
public class TranslationGenerator {

    private static final Logger log = LoggerFactory.getLogger(TranslationGenerator.class);

    /** A text to translate; {@code key} identifies it in the answer. */
    public record Item(String key, String text, int maxLength) {
    }

    /** Result for one text: the translation, or the reason it was rejected / not delivered. */
    public record Outcome(String key, String translation, String failure) {
        public boolean ok() {
            return failure == null;
        }
    }

    public static final String NO_RESULT = "NO_RESULT";

    private final OpenAIUtil ai;
    private final TranslationSettings settings;

    public TranslationGenerator(OpenAIUtil ai, TranslationSettings settings) {
        this.ai = ai;
        this.settings = settings;
    }

    /** Type and model of the active provider, for the record kept with a translation (never a secret); {null, null} when unknown. */
    public String[] provider() {
        try {
            OpenAIUtil.ProviderInfo info = ai.activeProviderInfo();
            return info == null ? new String[] {null, null} : new String[] {info.type(), info.model()};
        } catch (RuntimeException e) {
            return new String[] {null, null};
        }
    }

    /** Splits the items into AI calls of at most {@code batch-max-items} texts / {@code batch-max-chars} characters. */
    public List<List<Item>> batches(List<Item> items) {
        List<List<Item>> batches = new ArrayList<>();
        List<Item> current = new ArrayList<>();
        int chars = 0;
        for (Item item : items) {
            int length = item.text().length();
            if (!current.isEmpty() && (current.size() >= settings.batchMaxItems() || chars + length > settings.batchMaxChars())) {
                batches.add(current);
                current = new ArrayList<>();
                chars = 0;
            }
            current.add(item);
            chars += length;
        }
        if (!current.isEmpty()) batches.add(current);
        return batches;
    }

    /**
     * Translates all items batch by batch; {@code onBatch} receives the outcomes of each finished batch (so a job can
     * store them and report progress). Stops between batches when {@code cancelled} turns true.
     *
     * @throws OpenAIUtil.AiUnavailableException when the provider is not configured or does not answer
     */
    public void translate(List<Item> items, String sourceLanguage, String targetLanguage, String glossary,
                          BooleanSupplier cancelled, Consumer<List<Outcome>> onBatch) {
        for (List<Item> batch : batches(items)) {
            if (cancelled != null && cancelled.getAsBoolean()) return;
            onBatch.accept(translateBatch(batch, sourceLanguage, targetLanguage, glossary, 1));
        }
    }

    List<Outcome> translateBatch(List<Item> batch, String sourceLanguage, String targetLanguage, String glossary, int retriesLeft) {
        Map<String, String> answered = callAi(batch, sourceLanguage, targetLanguage, glossary);
        List<Outcome> outcomes = new ArrayList<>();
        List<Item> missing = new ArrayList<>();
        for (Item item : batch) {
            String translated = answered.get(item.key());
            if (translated == null) {
                missing.add(item);
                continue;
            }
            TranslationValidator.Result result = TranslationValidator.validate(item.text(), translated, item.maxLength());
            outcomes.add(new Outcome(item.key(), result.ok() ? translated : null, result.ok() ? null : result.reason()));
        }
        if (!missing.isEmpty()) {
            if (retriesLeft > 0) {
                // the answer was unparsable or incomplete: one more try, in halves so a single odd text cannot spoil the batch
                int half = Math.max(1, (missing.size() + 1) / 2);
                for (int from = 0; from < missing.size(); from += half) {
                    outcomes.addAll(translateBatch(missing.subList(from, Math.min(missing.size(), from + half)),
                            sourceLanguage, targetLanguage, glossary, retriesLeft - 1));
                }
            } else {
                for (Item item : missing) outcomes.add(new Outcome(item.key(), null, NO_RESULT));
            }
        }
        return outcomes;
    }

    private Map<String, String> callAi(List<Item> batch, String sourceLanguage, String targetLanguage, String glossary) {
        String prompt = buildPrompt(batch, sourceLanguage, targetLanguage, glossary);
        String answer = OpenAIUtil.requireUsable(ai.askAI(prompt, false));
        try {
            return parse(answer);
        } catch (JSONException e) {
            log.debug("[translation] unparsable AI answer for a batch of {} texts", batch.size());
            return Map.of();
        }
    }

    String buildPrompt(List<Item> batch, String sourceLanguage, String targetLanguage, String glossary) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are a professional translator of information security questionnaires.\n");
        prompt.append("Translate each text below from ").append(sourceLanguage == null || sourceLanguage.isBlank()
                ? "its language" : TranslationTypes.languageName(sourceLanguage));
        prompt.append(" to ").append(TranslationTypes.languageName(targetLanguage)).append(".\n");
        prompt.append("Rules:\n");
        prompt.append("- Keep placeholders such as {0}, {name}, {{name}}, ${name}, %s, all HTML tags and all URLs exactly unchanged.\n");
        prompt.append("- Keep line breaks, lists and numbering. Do not add, omit or explain anything.\n");
        prompt.append("- Proper names, product names and abbreviations stay unchanged.\n");
        prompt.append("- Keep each translation within its \"maxLength\" characters.\n");
        List<String> glossaryLines = TranslationGlossary.promptLines(glossary, targetLanguage);
        if (!glossaryLines.isEmpty()) {
            prompt.append("Glossary (use these translations consistently):\n");
            for (String line : glossaryLines) prompt.append("- ").append(line).append('\n');
        }
        prompt.append("Respond ONLY with a valid JSON object of this form and nothing else (no markdown):\n");
        prompt.append("{\"translations\":[{\"id\":\"<id>\",\"text\":\"<translation>\"}]}\n");
        prompt.append("Texts (JSON):\n");
        JSONArray texts = new JSONArray();
        for (Item item : batch) {
            texts.put(new JSONObject().put("id", item.key()).put("text", item.text()).put("maxLength", item.maxLength()));
        }
        prompt.append(texts);
        return prompt.toString();
    }

    static Map<String, String> parse(String answer) throws JSONException {
        String json = answer.strip();
        int fence = json.indexOf("```");
        if (fence >= 0) {
            int start = json.indexOf('\n', fence);
            int end = json.indexOf("```", fence + 3);
            if (start >= 0 && end > start) json = json.substring(start + 1, end).strip();
        }
        JSONArray array;
        if (json.startsWith("[")) {
            array = new JSONArray(json);
        } else {
            array = new JSONObject(json).getJSONArray("translations");
        }
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = array.getJSONObject(i);
            String id = entry.opt("id") == null ? null : String.valueOf(entry.get("id"));
            if (id != null && entry.has("text") && !entry.isNull("text")) result.put(id, entry.getString("text"));
        }
        return result;
    }
}
