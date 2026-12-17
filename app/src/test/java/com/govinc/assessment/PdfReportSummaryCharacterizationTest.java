package com.govinc.assessment;

import com.govinc.catalog.AiSummaryPrompts;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.i18n.Messages;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.organization.OrgServiceAssessmentService;
import com.govinc.user.User;
import com.govinc.util.OpenAIUtil;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.StaticMessageSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CR-007 C7-02 / C7-41: the AI summary in chapter 3 of the PDF report. Since C7-41 it is included whenever an AI
 * provider is configured (before: only with a non-empty global prompt); the instruction is the prompt of the security
 * catalog (else the built-in prompt) and the data is the same as for the management summary. The management summary is
 * covered by {@link ManagementSummaryCharacterizationTest}.
 */
@ExtendWith(MockitoExtension.class)
class PdfReportSummaryCharacterizationTest {

    private static final String HEADING = "Assessment AI-generated summary:";
    private static final String UNAVAILABLE = "AI-generated summary: Not available (OpenAI API not reachable)";

    @Mock OrgServiceAssessmentService orgServiceAssessments;
    @Mock OpenAIUtil openAI;

    private AssessmentReporter reporter;
    private SecurityCatalog catalog;

    @BeforeEach
    void setUp() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        reporter = new AssessmentReporter(orgServiceAssessments, openAI, new Messages(new StaticMessageSource()));
        catalog = new SecurityCatalog();
        catalog.setName("ISO Catalog");
        lenient().when(openAI.isConfigured()).thenReturn(true);
    }

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    private static AssessmentControlAnswer answer(String text) {
        MaturityAnswer maturity = text == null ? null : new MaturityAnswer(text, "d");
        return new AssessmentControlAnswer(new SecurityControl("Control " + text, "d", "r"), maturity);
    }

    private String pdfText(List<AssessmentControlAnswer> answers) throws Exception {
        Assessment assessment = new Assessment();
        assessment.setId(7L);
        assessment.setName("Report Assessment");
        assessment.setSecurityCatalog(catalog);
        byte[] pdf = reporter.createPdfReport(assessment, new AssessmentDetails(), List.<User>of(), null, answers);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
        }
    }

    private String promptSentToAi() {
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(openAI).askAI(prompt.capture(), eq(false));
        return prompt.getValue();
    }

    @Test
    void withoutAConfiguredProviderThereIsNoSummaryAndNoAiCall() throws Exception {
        when(openAI.isConfigured()).thenReturn(false);
        assertThat(pdfText(List.of(answer("Managed")))).doesNotContain(HEADING).doesNotContain("AI-generated summary");
        verify(openAI, never()).askAI(anyString(), anyBoolean());
        verify(openAI, never()).askAI(anyString());
    }

    @Test
    void aConfiguredProviderAddsTheSummaryEvenWithoutACatalogPromptUsingTheBuiltInPrompt() throws Exception {
        when(openAI.askAI(anyString(), anyBoolean())).thenReturn("Everything looks stable.");

        String text = pdfText(List.of(answer("Managed")));

        assertThat(text).contains(HEADING).contains("Everything looks stable.");
        assertThat(promptSentToAi()).contains("Instruction:\n" + AiSummaryPrompts.DEFAULT + "\n");
    }

    @Test
    void theCatalogPromptIsTheInstructionAndTheDataHasTheAnswersWithControlNames() throws Exception {
        catalog.setAiSummaryPrompt("Summarize for the board");
        when(openAI.askAI(anyString(), anyBoolean())).thenReturn("Board text.");

        pdfText(List.of(answer("Managed"), answer(null), answer("Initial")));

        String prompt = promptSentToAi();
        assertThat(prompt).contains("Instruction:\nSummarize for the board\n")
                .doesNotContain(AiSummaryPrompts.DEFAULT)
                .contains("- Return the response as plain text only.")
                .contains("- Write the response in English.");
        assertThat(prompt).contains("Assessment Name: Report Assessment\n")
                .contains("Security Catalog: ISO Catalog\n")
                .contains("- Control Managed: Managed\n")
                .contains("- Control Initial: Initial\n")
                .contains("Total controls: 3, Answered: 2\n")
                .contains("Answer distribution: {Managed=1, Initial=1}\n");
    }

    @Test
    void enabledCiaValuesAreIncludedInThePdfSummaryPrompt() throws Exception {
        catalog.setCiaEnabled(true);
        when(openAI.askAI(anyString(), anyBoolean())).thenReturn("Summary.");
        Assessment assessment = new Assessment();
        assessment.setId(7L);
        assessment.setName("Report Assessment");
        assessment.setSecurityCatalog(catalog);
        assessment.setConfidentiality(ProtectionLevel.HIGH);
        assessment.setIntegrity(ProtectionLevel.MEDIUM);
        assessment.setAvailability(ProtectionLevel.LOW);

        reporter.createPdfReport(assessment, new AssessmentDetails(), List.<User>of(), null, List.of(answer("Managed")));

        assertThat(promptSentToAi())
                .contains("Explicitly account for confidentiality, integrity, availability, and criticality in the summary.")
                .contains("CIA Protection Needs:\n- Confidentiality: HIGH\n- Integrity: MEDIUM\n- Availability: LOW\n- Criticality: HIGH\n");
    }

    @Test
    void whenTheAiCallFailsTheNotAvailableTextReplacesTheSummary() throws Exception {
        when(openAI.askAI(anyString(), anyBoolean())).thenThrow(new IllegalStateException("down"));

        assertThat(pdfText(List.of(answer("Managed")))).contains(HEADING).contains(UNAVAILABLE);
    }

    @Test
    void anErrorTextFromTheProviderIsTreatedAsUnavailableAndNeverPrinted() throws Exception {
        when(openAI.askAI(anyString(), anyBoolean())).thenReturn("No AI provider configured. Please configure a provider in AI settings.");

        String text = pdfText(List.of(answer("Managed")));

        assertThat(text).contains(UNAVAILABLE).doesNotContain("No AI provider configured");
    }

    @Test
    void neitherThePromptNorTheAnswerIsWrittenToTheConsole() throws Exception {
        catalog.setAiSummaryPrompt("Secret instruction text");
        when(openAI.askAI(anyString(), anyBoolean())).thenReturn("Confidential AI answer.");
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream capture = new PrintStream(captured, true, "UTF-8");
        System.setOut(capture);
        System.setErr(capture);
        try {
            pdfText(List.of(answer("Managed")));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
        assertThat(captured.toString("UTF-8")).doesNotContain("Secret instruction text").doesNotContain("Confidential AI answer.");
    }
}
