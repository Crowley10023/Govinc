package com.govinc.translation;

import com.govinc.util.OpenAIUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.mockito.stubbing.Answer;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

/**
 * Recording stand-in for the AI layer in the translation tests (no network): it answers the batch translation prompt
 * (every text becomes {@code "(<Language>) <text>"}, placeholders untouched), the comment translation prompt and the language
 * detection prompt, and records every prompt, so tests can assert what was sent and how often.
 */
public class RecordingAi {

    /** How the fake translates. */
    public enum Mode { OK, DROP_PLACEHOLDERS, UNCHANGED, GARBAGE }

    public final List<String> prompts = new CopyOnWriteArrayList<>();
    public final AtomicInteger calls = new AtomicInteger();
    public volatile Mode mode = Mode.OK;
    /** When set, every call waits for this latch (at most 10 s) before it answers. */
    public volatile CountDownLatch gate;
    public volatile String detectedLanguage = "en";

    private static final Pattern TARGET = Pattern.compile(" to ([A-Za-z]+)[.\\n]");

    public void install(OpenAIUtil mock) {
        Answer<String> answer = invocation -> respond((String) invocation.getArgument(0));
        // doAnswer(..).when(..) does not call the previously stubbed answer while the stub is replaced
        doAnswer(answer).when(mock).askAI(anyString());
        doAnswer(answer).when(mock).askAI(anyString(), anyBoolean());
        doReturn(new OpenAIUtil.ProviderInfo("openai", "Mock", "gpt-test")).when(mock).activeProviderInfo();
    }

    public void reset() {
        prompts.clear();
        calls.set(0);
        mode = Mode.OK;
        gate = null;
    }

    public List<String> promptsContaining(String text) {
        return prompts.stream().filter(p -> p.contains(text)).toList();
    }

    private String respond(String prompt) throws InterruptedException {
        prompts.add(prompt);
        calls.incrementAndGet();
        CountDownLatch latch = gate;
        if (latch != null) latch.await(10, TimeUnit.SECONDS);
        if (prompt.startsWith("Detect the primary language")) {
            return "{\"detectedLanguage\":\"" + detectedLanguage + "\",\"languageName\":\"Test\",\"confidence\":0.93}";
        }
        Matcher target = TARGET.matcher(prompt);
        String language = target.find() ? target.group(1) : "X";
        if (mode == Mode.GARBAGE) return "this is not json";
        if (prompt.contains("Comment (JSON string):")) {
            String json = prompt.substring(prompt.indexOf("Comment (JSON string):") + "Comment (JSON string):".length()).strip();
            String comment = new JSONArray("[" + json + "]").getString(0);
            return new JSONObject().put("translation", mode == Mode.UNCHANGED ? comment : "(" + language + ") " + comment).toString();
        }
        if (prompt.contains("\"translations\"")) {
            JSONArray texts = new JSONArray(prompt.substring(prompt.indexOf("Texts (JSON):") + "Texts (JSON):".length()).strip());
            JSONArray out = new JSONArray();
            for (int i = 0; i < texts.length(); i++) {
                JSONObject entry = texts.getJSONObject(i);
                String text = entry.getString("text");
                String translated = switch (mode) {
                    case UNCHANGED -> text;
                    case DROP_PLACEHOLDERS -> "(" + language + ") " + text.replaceAll("\\{[0-9A-Za-z_.]+}", "");
                    default -> "(" + language + ") " + text;
                };
                out.put(new JSONObject().put("id", entry.getString("id")).put("text", translated));
            }
            return new JSONObject().put("translations", out).toString();
        }
        // import-time translation (name / detail / domain)
        return "{\"name\":\"(" + language + ") name\",\"detail\":\"(" + language + ") detail\",\"domain\":\"(" + language + ") domain\"}";
    }
}
