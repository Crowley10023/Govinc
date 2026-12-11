package com.govinc.translation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Entity types and fields the translation mechanism knows (CR-008 point 5.1); further types can be added here. */
public final class TranslationTypes {

    public static final String CATALOG = "CATALOG";
    public static final String CONTROL = "CONTROL";
    public static final String DOMAIN = "DOMAIN";
    public static final String CAPABILITY = "CAPABILITY";
    public static final String MATURITY_ANSWER = "MATURITY_ANSWER";
    /** An interviewee comment translated on demand for reviewers (entity id = id of the answer row). */
    public static final String ANSWER_COMMENT = "ANSWER_COMMENT";
    /** Text translated while a catalog is imported, before it has an entity id (content addressed: the field is the hash of the text). */
    public static final String IMPORT_SNIPPET = "IMPORT_SNIPPET";

    /** Types translated by the catalog jobs and the lazy fallback. */
    public static final Set<String> CATALOG_TYPES = Set.of(CATALOG, CONTROL, DOMAIN, CAPABILITY, MATURITY_ANSWER);

    /** The five UI languages: the only content languages (decision Q10a). */
    public static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "cs");

    public static final String FIELD_NAME = "name";
    public static final String FIELD_DETAIL = "detail";
    public static final String FIELD_DESCRIPTION = "description";
    public static final String FIELD_HEADLINE = "headline";
    public static final String FIELD_ANSWER = "answer";
    public static final String FIELD_COMMENT = "comment";

    /** A translatable field and the longest text it may hold (the translation must fit the same limit). */
    public record FieldSpec(String type, String field, int maxLength) {
    }

    private static final Map<String, Integer> MAX_LENGTH = Map.ofEntries(
            Map.entry(CATALOG + ":" + FIELD_NAME, 255),
            Map.entry(CATALOG + ":" + FIELD_DESCRIPTION, 50_000),
            Map.entry(CATALOG + ":" + FIELD_HEADLINE, 2_000),
            Map.entry(CONTROL + ":" + FIELD_NAME, 255),
            Map.entry(CONTROL + ":" + FIELD_DETAIL, 10_000),
            Map.entry(DOMAIN + ":" + FIELD_NAME, 255),
            Map.entry(DOMAIN + ":" + FIELD_DESCRIPTION, 5_000),
            Map.entry(CAPABILITY + ":" + FIELD_NAME, 255),
            Map.entry(CAPABILITY + ":" + FIELD_DESCRIPTION, 5_000),
            Map.entry(MATURITY_ANSWER + ":" + FIELD_ANSWER, 255),
            Map.entry(MATURITY_ANSWER + ":" + FIELD_DESCRIPTION, 255),
            Map.entry(ANSWER_COMMENT + ":" + FIELD_COMMENT, 10_000));

    private TranslationTypes() {
    }

    public static int maxLength(String type, String field) {
        return MAX_LENGTH.getOrDefault(type + ":" + field, 10_000);
    }

    public static boolean isKnownField(String type, String field) {
        return MAX_LENGTH.containsKey(type + ":" + field);
    }

    /** Lower-case primary language subtag of a BCP 47 tag or Locale string ("de-CH" -> "de"); null for blank input. */
    public static String normalizeLanguage(String tag) {
        if (tag == null || tag.isBlank()) return null;
        String language = Locale.forLanguageTag(tag.trim().replace('_', '-')).getLanguage();
        return language.isEmpty() ? null : language.toLowerCase(Locale.ROOT);
    }

    public static boolean isContentLanguage(String language) {
        return language != null && LANGUAGES.contains(language);
    }

    /** SHA-256 (hex) of a source text. */
    public static String hash(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** English language name for prompts and messages ("cs" -> "Czech"); the raw code when the JVM does not know it. */
    public static String languageName(String code) {
        if (code == null) return "";
        String name = Locale.forLanguageTag(code.trim()).getDisplayLanguage(Locale.ENGLISH);
        return name.isEmpty() ? code : name;
    }
}
