package com.govinc.i18n;

import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Message lookup for e-mails: texts are rendered in the recipient's stored language (default language as fallback)
 * using an explicit locale, so it is safe to call from background threads without a request locale.
 */
@Component
public class MailMessages {

    private final UserLanguageService userLanguages;
    private final Messages messages;

    public MailMessages(UserLanguageService userLanguages, Messages messages) {
        this.userLanguages = userLanguages;
        this.messages = messages;
    }

    /** Language of the recipient with the given address. */
    public Locale localeFor(String recipientEmail) {
        return userLanguages.localeForEmail(recipientEmail);
    }

    /** Message in the given locale; the English fallback text is used when the key is not (yet) in the bundle. */
    public String get(Locale locale, String key, String fallback, Object... args) {
        return messages.getOrDefault(locale, key, fallback, args);
    }
}
