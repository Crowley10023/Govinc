package com.govinc.translation;

/**
 * Answer of {@link ContentTranslationService#resolve}: the text to show and how it came about. When there is no usable
 * translation {@code text} is the original and {@code translated} is false.
 *
 * @param text           the text to show (translation or original)
 * @param original       the source text
 * @param translated     true when {@code text} is a translation
 * @param stale          true when the source changed after the translation was made (the old translation is shown with a hint)
 * @param status         status of the stored translation; null when there is none
 * @param language       language of {@code text}: the content language when translated, otherwise the source language (may be null)
 * @param sourceLanguage language of the original (may be null)
 */
public record Resolved(String text, String original, boolean translated, boolean stale, TranslationStatus status,
                       String language, String sourceLanguage) {

    public static Resolved original(String text, String sourceLanguage) {
        return new Resolved(text, text, false, false, null, sourceLanguage, sourceLanguage);
    }

    /** True for a machine translation nobody has confirmed (MACHINE, or STALE: an outdated machine translation). */
    public boolean machine() {
        return translated && (status == TranslationStatus.MACHINE || status == TranslationStatus.STALE);
    }
}
