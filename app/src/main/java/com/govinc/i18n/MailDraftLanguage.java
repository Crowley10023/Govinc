package com.govinc.i18n;

import java.util.Locale;

/**
 * Language instruction for AI-drafted e-mails: the draft is written in the sender's UI language
 * (the request locale at drafting time).
 */
public final class MailDraftLanguage {

    private MailDraftLanguage() {
    }

    /** English name of the locale's language (e.g. "German"); "English" when the locale has no language. */
    public static String languageName(Locale locale) {
        if (locale == null || locale.getLanguage().isEmpty()) {
            return "English";
        }
        return locale.getDisplayLanguage(Locale.ENGLISH);
    }

    /** Prompt line (ending with a line break) that tells the model which language to write in. */
    public static String promptInstruction(Locale locale) {
        return "Write the e-mail (subject, salutation, body and sign-off) in " + languageName(locale)
                + ", the sender's language. Keep the JSON keys \"subject\" and \"body\" in English.\n";
    }
}
