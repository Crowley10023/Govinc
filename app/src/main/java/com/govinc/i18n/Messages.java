package com.govinc.i18n;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Server-side translation helper for controllers, services and exporters.
 * Resolves keys from messages*.properties; falls back to the base (English) bundle and, for a missing key,
 * to the supplied default text (never throws). Use {0}, {1} ... placeholders (java.text.MessageFormat) and
 * never concatenate translated fragments into sentences.
 */
@Component("msg")
public class Messages {

    private final MessageSource messageSource;

    public Messages(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    /** Message in the current request locale (LocaleContextHolder); the key itself if it is unknown. */
    public String get(String key, Object... args) {
        return get(LocaleContextHolder.getLocale(), key, args);
    }

    public String get(Locale locale, String key, Object... args) {
        return messageSource.getMessage(key, args, key, locale);
    }

    /** Message in the current locale with an explicit fallback text for a missing key. */
    public String getOrDefault(String key, String fallback, Object... args) {
        return messageSource.getMessage(key, args, fallback, LocaleContextHolder.getLocale());
    }

    /** Message in an explicit locale (e.g. a mail recipient's) with a fallback text for a missing key. */
    public String getOrDefault(Locale locale, String key, String fallback, Object... args) {
        return messageSource.getMessage(key, args, fallback, locale);
    }
}
