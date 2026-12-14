package com.govinc.translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a generated translation against its source (CR-008 point 5.3): not empty, within the length limit of the field,
 * plausible length ratio, the same placeholders / HTML tags / URLs, and not identical to the source unless the source is
 * a proper name. Reports a short code, never content.
 */
public final class TranslationValidator {

    public static final String EMPTY = "EMPTY";
    public static final String TOO_LONG = "TOO_LONG";
    public static final String RATIO = "RATIO";
    public static final String PLACEHOLDERS = "PLACEHOLDERS";
    public static final String IDENTICAL = "IDENTICAL";

    public record Result(boolean ok, String reason) {
        static final Result OK = new Result(true, null);

        static Result fail(String reason) {
            return new Result(false, reason);
        }
    }

    private static final Pattern PROTECTED = Pattern.compile(
            "\\{\\{[^{}]*}}|\\$\\{[^{}]*}|\\{[0-9A-Za-z_.]+}|%(?:\\d+\\$)?[sdf]|</?[A-Za-z][^<>]*>|https?://[^\\s<>\"')]+");

    private static final double MIN_RATIO = 0.25;
    private static final double MAX_RATIO = 4.0;
    private static final int SHORT_TEXT = 15;

    private TranslationValidator() {
    }

    public static Result validate(String source, String translation, int maxLength) {
        if (translation == null || translation.isBlank()) return Result.fail(EMPTY);
        if (translation.length() > maxLength) return Result.fail(TOO_LONG);
        int sourceLength = source == null ? 0 : source.strip().length();
        int length = translation.strip().length();
        if (sourceLength >= SHORT_TEXT) {
            double ratio = (double) length / sourceLength;
            if (ratio < MIN_RATIO || ratio > MAX_RATIO) return Result.fail(RATIO);
        } else if (length > Math.max(60, sourceLength * 6)) {
            return Result.fail(RATIO);
        }
        if (!protectedTokens(source).equals(protectedTokens(translation))) return Result.fail(PLACEHOLDERS);
        if (source != null && translation.strip().equalsIgnoreCase(source.strip()) && !isProperName(source)) return Result.fail(IDENTICAL);
        return Result.OK;
    }

    /** Placeholders, tags and URLs of a text, sorted (their order may change in the translation). */
    static List<String> protectedTokens(String text) {
        List<String> tokens = new ArrayList<>();
        if (text != null) {
            Matcher matcher = PROTECTED.matcher(text);
            while (matcher.find()) tokens.add(matcher.group());
        }
        Collections.sort(tokens);
        return tokens;
    }

    /**
     * A text that may stay as it is in every language: no letters at all, a single token (an acronym, a product name),
     * or a short title case phrase without sentence punctuation ("Acme Cloud Platform").
     */
    static boolean isProperName(String source) {
        if (source == null) return true;
        String text = source.strip();
        if (text.chars().noneMatch(Character::isLetter)) return true;
        String[] words = text.split("\\s+");
        if (words.length == 1) return true;
        if (words.length > 4 || text.matches(".*[.!?;:]$")) return false;
        for (String word : words) {
            char first = word.charAt(0);
            boolean upper = Character.isUpperCase(first) || Character.isDigit(first);
            boolean acronym = word.equals(word.toUpperCase(Locale.ROOT));
            if (!upper && !acronym) return false;
        }
        return true;
    }
}
