package com.govinc.macro.step;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Placeholders of the assessment name preset: {@code {date}} (ISO date), {@code {year}}, {@code {month}} (two digits),
 * {@code {orgUnit}}, {@code {catalog}} and {@code {user}} (first and last name of the person who runs the macro).
 */
public final class MacroNamePlaceholders {

    public static final List<String> NAMES = List.of("date", "year", "month", "orgUnit", "catalog", "user");

    private static final Pattern TOKEN = Pattern.compile("\\{([^{}]*)}");

    private MacroNamePlaceholders() { }

    /** Names between braces in the text that are not placeholders (a preset must not contain any). */
    public static Set<String> unknown(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) {
            return result;
        }
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            if (!NAMES.contains(m.group(1))) {
                result.add(m.group(0));
            }
        }
        return result;
    }

    /** Placeholders that are used in the text. */
    public static Set<String> used(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) {
            return result;
        }
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            if (NAMES.contains(m.group(1))) {
                result.add(m.group(1));
            }
        }
        return result;
    }

    /** Replaces the known placeholders by their value (missing = empty); other brace text stays as it is. */
    public static String resolve(String text, Map<String, String> values) {
        if (text == null) {
            return null;
        }
        Matcher m = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String replacement = NAMES.contains(name) ? values.getOrDefault(name, "") : m.group(0);
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }
}
