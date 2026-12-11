package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentUrls;
import com.govinc.process.action.TemplateRenderer;
import com.govinc.process.definition.graph.TemplateSyntax;
import com.govinc.process.entity.ProcessContext;
import com.govinc.service.GeneralConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CR-008 points 2 and 6: the template variables {@code assessment.id}, {@code assessment.directLink} and {@code trigger.note}. */
class TemplateRendererPlaceholdersTest {

    private final GeneralConfigService config = mock(GeneralConfigService.class);
    private final TemplateRenderer renderer = new TemplateRenderer();
    private Assessment assessment;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(renderer, "generalConfigService", config);
        when(config.getExternalAccessUrl()).thenReturn("https://govinc.example.test/assessment-direct");
        when(config.buildConfiguredExternalAssessmentDirectUrl("token123")).thenReturn("https://govinc.example.test/assessment-direct/token123");
        assessment = new Assessment();
        assessment.setId(42L);
        assessment.setName("Supplier X");
    }

    private ProcessContext context(String note) {
        return new ProcessContext(assessment, null, null).withTrigger("REVIEW", "OPEN").withNote(note);
    }

    private void link(String token, LocalDate expiry) {
        AssessmentUrls urls = new AssessmentUrls();
        urls.setUrl(token);
        assessment.setAssessmentUrls(urls);
        assessment.setUrlExpirationDate(expiry);
    }

    @Test
    void theNewVariablesAreOfferedAndRendered() {
        assertThat(TemplateSyntax.PLACEHOLDERS).contains("assessment.id", "assessment.directLink", "trigger.note");
        assertThat(TemplateSyntax.parse("ID {assessment.id}: {trigger.note} {assessment.directLink}").ok()).isTrue();

        link("token123", LocalDate.now().plusDays(3));
        assertThat(renderer.text("ID {assessment.id}: {trigger.note} {assessment.directLink}", context("Add evidence"), "p"))
                .isEqualTo("ID 42: Add evidence https://govinc.example.test/assessment-direct/token123");
    }

    @Test
    void theDirectLinkIsEmptyWithoutALinkWhenExpiredOrWithoutConfiguredHost() {
        assertThat(renderer.text("[{assessment.directLink}]", context(null), "p")).isEqualTo("[]");

        link("token123", LocalDate.now());
        assertThat(renderer.text("[{assessment.directLink}]", context(null), "p")).as("expires today").isEqualTo("[]");

        link("token123", LocalDate.now().plusDays(1));
        when(config.buildConfiguredExternalAssessmentDirectUrl("token123")).thenReturn("");
        assertThat(renderer.text("[{assessment.directLink}]", context(null), "p")).as("external access URL not configured").isEqualTo("[]");

        link("token123", null);
        when(config.buildConfiguredExternalAssessmentDirectUrl("token123")).thenReturn("https://govinc.example.test/assessment-direct/token123");
        assertThat(renderer.text("[{assessment.directLink}]", context(null), "p")).as("no expiry date").isEqualTo("[https://govinc.example.test/assessment-direct/token123]");
    }

    @Test
    void theNoteIsEmptyWhenThereIsNone() {
        assertThat(renderer.text("[{trigger.note}]", context(null), "p")).isEqualTo("[]");
        assertThat(renderer.html("{trigger.note}", context("a <b> & c"), "p")).isEqualTo("a &lt;b&gt; &amp; c");
    }
}
