package com.govinc.assessment;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import com.govinc.user.User;
import com.govinc.util.OpenAIUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

/** F-38: AI-drafted assessment e-mails are written in the sender's UI language (request locale). */
@ExtendWith(MockitoExtension.class)
class AssessmentEmailDraftLanguageTest {

    @Mock AssessmentRepository assessments;
    @Mock AuthorizationService authorization;
    @Mock OpenAIUtil openAI;

    AssessmentEmailRestController controller;

    @BeforeEach
    void setUp() {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("mail.draft.assessment.subject.checking", Locale.GERMAN, "Bitte prüfen: {0}");
        source.addMessage("mail.draft.assessment.subject.assessment", Locale.GERMAN, "Handlungsbedarf: {0}");
        source.addMessage("mail.draft.assessment.subject.assessment", Locale.FRENCH, "Action requise : {0}");
        source.addMessage("mail.draft.assessment.linkLabel.assessment", Locale.GERMAN, "Zum Assessment");

        controller = new AssessmentEmailRestController();
        ReflectionTestUtils.setField(controller, "assessmentRepository", assessments);
        ReflectionTestUtils.setField(controller, "authorizationService", authorization);
        ReflectionTestUtils.setField(controller, "openAIUtil", openAI);
        ReflectionTestUtils.setField(controller, "msg", new Messages(source));
        lenient().when(authorization.canCreateAssessment()).thenReturn(true);
        lenient().when(authorization.getCurrentUser()).thenReturn(new User("Sender", "", "sender@example.test"));
        Assessment assessment = new Assessment();
        assessment.setName("Demo");
        lenient().when(assessments.findById(1L)).thenReturn(Optional.of(assessment));
        lenient().when(openAI.askAI(anyString(), anyBoolean())).thenReturn("Plain text, not JSON");
    }

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> generate(Locale locale, String purpose) {
        LocaleContextHolder.setLocale(locale);
        return (Map<String, String>) controller.generateEmailContent(1L, Map.of("purpose", purpose)).getBody();
    }

    private String lastPrompt() {
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(openAI).askAI(prompt.capture(), anyBoolean());
        return prompt.getValue();
    }

    @Test
    void englishKeepsEnglishFallbackSubjectsAndLinkLabel() {
        assertThat(generate(Locale.ENGLISH, "checking")).containsEntry("subject", "Please Review: Demo")
                .containsEntry("body", "Plain text, not JSON");
        assertThat(lastPrompt()).contains("in English, the sender's language")
                .contains(">View Assessment Results</a>").doesNotContain("German");
    }

    @Test
    void englishAssessmentPurposeFallbackSubject() {
        assertThat(generate(Locale.ENGLISH, "assessment")).containsEntry("subject", "Action Required: Demo");
        assertThat(lastPrompt()).contains(">Access the Assessment</a>");
    }

    @Test
    void germanSenderGetsGermanInstructionAndFallbackSubject() {
        assertThat(generate(Locale.GERMAN, "checking")).containsEntry("subject", "Bitte prüfen: Demo");
        assertThat(lastPrompt()).contains("in German, the sender's language")
                .contains("keys \"subject\" and \"body\" in English");
    }

    @Test
    void germanLinkLabelIsLocalisedInPromptAnchor() {
        generate(Locale.GERMAN, "assessment");
        assertThat(lastPrompt()).contains(">Zum Assessment</a>");
    }

    @Test
    void frenchSenderGetsFrenchInstructionAndFallbackSubject() {
        assertThat(generate(Locale.FRENCH, "assessment")).containsEntry("subject", "Action requise : Demo");
        assertThat(lastPrompt()).contains("in French, the sender's language");
    }

    @Test
    void buildPromptNamesTheLanguageForBothPurposes() {
        for (String purpose : new String[]{"assessment", "checking"}) {
            assertThat(AssessmentEmailRestController.buildPrompt(Locale.GERMAN, purpose, "", "", "Demo", "", ""))
                    .contains("in German, the sender's language");
            assertThat(AssessmentEmailRestController.buildPrompt(Locale.FRANCE, purpose, "", "", "Demo", "", ""))
                    .contains("in French, the sender's language");
        }
    }
}
