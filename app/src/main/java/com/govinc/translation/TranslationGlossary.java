package com.govinc.translation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Per-catalog glossary of the content translation. One entry per line:
 * <pre>
 * de: Security control = Sicherheitsmaßnahme     (a term and its translation into one language)
 * ISMS                                             (a term that stays unchanged in every language)
 * </pre>
 * Blank lines and lines starting with {@code #} are ignored.
 */
public final class TranslationGlossary {

    public static final int MAX_LENGTH = 20_000;

    private TranslationGlossary() {
    }

    /** The glossary lines the AI gets for one target language; empty when there are none. */
    public static List<String> promptLines(String glossary, String targetLanguage) {
        List<String> lines = new ArrayList<>();
        if (glossary == null || glossary.isBlank()) return lines;
        String target = targetLanguage == null ? "" : targetLanguage.toLowerCase(Locale.ROOT);
        for (String raw : glossary.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int colon = line.indexOf(':');
            int equals = line.indexOf('=');
            if (equals > 0 && colon > 0 && colon < equals && line.substring(0, colon).strip().matches("[A-Za-z]{2,3}(-[A-Za-z0-9]+)?")) {
                String language = TranslationTypes.normalizeLanguage(line.substring(0, colon));
                String term = line.substring(colon + 1, equals).strip();
                String translation = line.substring(equals + 1).strip();
                if (target.equals(language) && !term.isEmpty() && !translation.isEmpty()) {
                    lines.add("\"" + term + "\" -> \"" + translation + "\"");
                }
            } else if (equals < 0) {
                lines.add("\"" + line + "\" stays unchanged");
            }
        }
        return lines;
    }

    /** Null when the glossary is acceptable, otherwise a short code. */
    public static String validate(String glossary) {
        if (glossary != null && glossary.length() > MAX_LENGTH) return "TOO_LONG";
        return null;
    }
}
