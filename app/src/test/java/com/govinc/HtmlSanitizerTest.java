package com.govinc;

import com.govinc.util.HtmlSanitizer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HtmlSanitizerTest {

    @Test
    void keepsAllowListedFormattingWithoutAttributes() {
        String out = HtmlSanitizer.sanitizeSummary("<p class=\"x\" onclick=\"a()\">Hi <strong>there</strong></p><ul><li>One</li></ul><h3>T</h3>");
        assertThat(out).isEqualTo("<p>Hi <strong>there</strong></p><ul><li>One</li></ul><h3>T</h3>");
    }

    @Test
    void dropsScriptsHandlersAndUnknownTags() {
        String out = HtmlSanitizer.sanitizeSummary(
                "<p>ok</p><script>alert(1)</script><img src=x onerror=alert(2)><a href=\"javascript:alert(3)\">link</a><iframe src=//evil></iframe><!-- c -->");
        assertThat(out).isEqualTo("<p>ok</p>link");
        assertThat(out).doesNotContain("script", "onerror", "javascript", "iframe", "<a");
    }

    @Test
    void escapesStrayAngleBracketsAndAmpersands() {
        assertThat(HtmlSanitizer.sanitizeSummary("<p>a < b & c &amp; d</p><p><img src=x onerror=alert(1)"))
                .isEqualTo("<p>a &lt; b &amp; c &amp; d</p><p>&lt;img src=x onerror=alert(1)</p>");
    }

    @Test
    void balancesTagsAndKeepsPlainTextLineBreaks() {
        assertThat(HtmlSanitizer.sanitizeSummary("<p>open <strong>bold")).isEqualTo("<p>open <strong>bold</strong></p>");
        assertThat(HtmlSanitizer.sanitizeSummary("line1\nline2")).isEqualTo("line1<br>line2");
        assertThat(HtmlSanitizer.sanitizeSummary(null)).isEmpty();
    }

    @Test
    void plainTextForReportsStripsTags() {
        String text = HtmlSanitizer.toPlainText("<p>Intro &amp; scope</p><ul><li>A</li><li>B</li></ul><script>x()</script>");
        assertThat(text).isEqualTo("Intro & scope\n- A\n- B");
    }
}
