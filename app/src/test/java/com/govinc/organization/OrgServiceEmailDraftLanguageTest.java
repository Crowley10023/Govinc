package com.govinc.organization;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/** F-38: the org service e-mail draft prompt names the sender's UI language. */
class OrgServiceEmailDraftLanguageTest {

    private static final String LINK = "<a href=\"/x\">Link</a>";

    @Test
    void promptNamesTheSendersLanguage() {
        assertThat(OrgServiceAssessmentController.buildDraftPrompt(Locale.ENGLISH, "Sender", "Svc", LINK))
                .contains("in English, the sender's language");
        assertThat(OrgServiceAssessmentController.buildDraftPrompt(Locale.GERMAN, "Sender", "Svc", LINK))
                .contains("in German, the sender's language");
        assertThat(OrgServiceAssessmentController.buildDraftPrompt(Locale.FRENCH, "Sender", "Svc", LINK))
                .contains("in French, the sender's language")
                .contains("Org service name: Svc").contains("Sender name: Sender").contains(LINK);
    }

    @Test
    void promptWithoutSenderOmitsSenderLine() {
        assertThat(OrgServiceAssessmentController.buildDraftPrompt(Locale.ENGLISH, "", "Svc", LINK))
                .doesNotContain("Sender name:").endsWith("No markdown, no code fences.");
    }
}
