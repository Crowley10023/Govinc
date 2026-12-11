package com.govinc.translation;

import com.govinc.util.OpenAIUtil;
import org.json.JSONException;
import org.json.JSONObject;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** Detects the language of a text with the configured AI provider (used by the import wizard and the catalog editor). */
@Component
public class ContentLanguageDetector {

    /** Detected language code (en, de, ...), its English name and the confidence the AI reported (0..1). */
    public record Detection(String code, String name, double confidence) {
        public Map<String, Object> asMap() {
            Map<String, Object> map = new HashMap<>();
            map.put("detectedLanguage", code);
            map.put("languageName", name);
            map.put("confidence", confidence);
            return map;
        }
    }

    private final OpenAIUtil ai;

    public ContentLanguageDetector(OpenAIUtil ai) {
        this.ai = ai;
    }

    /**
     * @throws OpenAIUtil.AiUnavailableException when the provider is not configured, does not answer or the answer is unusable
     */
    public Detection detect(String content) {
        String answer = OpenAIUtil.requireUsable(ai.askAI(buildPrompt(content)));
        try {
            return parse(answer);
        } catch (JSONException e) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, "unparsable language detection response");
        }
    }

    static String buildPrompt(String content) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Detect the primary language of the following text.\n");
        prompt.append("Respond ONLY with a valid JSON object containing 'detectedLanguage' (language code like 'en', 'de', 'fr'), ");
        prompt.append("'languageName' (full name like 'English'), and 'confidence' (0.0 to 1.0) keys.\n");
        prompt.append("Do not include markdown or any other text.\n\n");
        prompt.append("Text to analyze:\n");
        prompt.append(content).append("\n\n");
        prompt.append("Return format (valid JSON only):\n");
        prompt.append("{\"detectedLanguage\": \"en\", \"languageName\": \"English\", \"confidence\": 0.95}\n\n");
        prompt.append("Important: Return ONLY the JSON object, no explanations or markdown code blocks.");
        return prompt.toString();
    }

    static Detection parse(String response) throws JSONException {
        JSONObject json = new JSONObject(stripFences(response));
        return new Detection(json.optString("detectedLanguage", "unknown"), json.optString("languageName", "Unknown"), json.optDouble("confidence", 0.0));
    }

    /** Removes a markdown code fence the AI may have put around its JSON. */
    static String stripFences(String response) {
        String json = response.strip();
        if (json.contains("```json")) {
            json = json.substring(json.indexOf("```json") + 7);
            if (json.contains("```")) json = json.substring(0, json.indexOf("```"));
        } else if (json.contains("```")) {
            json = json.substring(json.indexOf("```") + 3);
            if (json.contains("```")) json = json.substring(0, json.indexOf("```"));
        }
        return json.strip();
    }
}
