package com.govinc.assessment.docimport;

import com.govinc.assessment.AssessmentControlAnswer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The server rules of the update run: answer thresholds, comment rewrite validation, log note, citations. */
class UpdateRulesTest {

    private static final DocumentAnalyzer.AnswerInfo NONE = new DocumentAnalyzer.AnswerInfo(1L, "Not implemented", "", 0);
    private static final DocumentAnalyzer.AnswerInfo PARTLY = new DocumentAnalyzer.AnswerInfo(2L, "Partly implemented", "", 50);
    private static final DocumentAnalyzer.AnswerInfo FULL = new DocumentAnalyzer.AnswerInfo(3L, "Implemented", "", 100);
    private static final Map<Long, DocumentAnalyzer.AnswerInfo> ANSWERS = Map.of(1L, NONE, 2L, PARTLY, 3L, FULL);

    private static final UpdateRules.Labels LABELS = new UpdateRules.Labels() {
        @Override public String header() { return "Document analysis, 2026-12-10:"; }
        @Override public String answerChanged(String oldName, String newName) { return "Answer changed: " + oldName + " → " + newName + "."; }
        @Override public String noAnswer() { return "no answer"; }
        @Override public String defaultNote() { return "Updated."; }
        @Override public String sourcesLabel() { return "Sources:"; }
    };

    private static UpdateRules.Context docs(boolean conflict, Set<String> placeholders, Map<String, String> restore) {
        return new UpdateRules.Context(ImportSettings.defaults(), SourceUpdateSettings.defaults(), ANSWERS, false, Map.of(), restore, placeholders, conflict, LABELS);
    }

    private static UpdateRules.Context web(Map<String, String> verified) {
        return new UpdateRules.Context(ImportSettings.defaults(), SourceUpdateSettings.defaults(), ANSWERS, true, verified, Map.of(), Set.of(), false, LABELS);
    }

    private static ControlState state(Long answerId, String answerName, String comment) {
        return new ControlState(10L, answerId, answerName, answerId, comment, false, false);
    }

    private static CompiledControl ai(Long answerId, double confidence, String comment, String note) {
        return new CompiledControl(10L, answerId, confidence, false, comment, note, "", List.of());
    }

    private static final String OLD = "According to the interviewee the policy exists. It is reviewed yearly and the board signs it off every time.";

    @Test
    void anAnswerChangeAtOrAboveTheThresholdIsWrittenWithTheRewrittenCommentAndADatedLogNote() {
        UpdateRules.Decision d = UpdateRules.decide(state(2L, "Partly implemented", OLD),
                ai(3L, 0.6, OLD + " Section 4 of the policy confirms the annual review.", "Section 4 confirms the review."), docs(false, Set.of(), Map.of()), false);

        assertThat(d.status()).isEqualTo(UpdateStatus.ANSWER_CHANGED);
        assertThat(d.write()).isTrue();
        assertThat(d.newAnswerId()).isEqualTo(3L);
        assertThat(d.newComment()).startsWith(OLD + " Section 4 of the policy confirms the annual review.")
                .endsWith("\n\nDocument analysis, 2026-12-10:\nAnswer changed: Partly implemented → Implemented. Section 4 confirms the review.");
    }

    @Test
    void belowTheThresholdTheAnswerStaysButTheCommentIsStillUpdated() {
        UpdateRules.Decision d = UpdateRules.decide(state(2L, "Partly implemented", OLD),
                ai(3L, 0.59, OLD + " A document hints at full implementation (low confidence).", "Possible answer Implemented, low confidence."), docs(false, Set.of(), Map.of()), false);

        assertThat(d.status()).isEqualTo(UpdateStatus.COMMENT_UPDATED);
        assertThat(d.newAnswerId()).isNull();
        assertThat(d.reason()).isEqualTo("LOW_CONFIDENCE");
        assertThat(d.newComment()).contains("low confidence").doesNotContain("Answer changed");
    }

    @Test
    void conflictingSourcesKeepTheAnswerAndTheCommentNamesTheConflict() {
        UpdateRules.Decision d = UpdateRules.decide(state(2L, "Partly implemented", OLD),
                ai(3L, 0.95, OLD + " Document 1 says encrypted, Document 2 says not encrypted.", "Documents contradict each other."), docs(true, Set.of(), Map.of()), false);

        assertThat(d.status()).isEqualTo(UpdateStatus.CONFLICT);
        assertThat(d.newAnswerId()).isNull();
        assertThat(d.write()).isTrue();
        assertThat(d.newComment()).contains("Document 1 says encrypted").doesNotContain("Answer changed");
    }

    @Test
    void notApplicableControlsAreSkippedAndAnswerLockedControlsOnlyGetTheComment() {
        ControlState notApplicable = new ControlState(10L, null, null, null, OLD, true, false);
        assertThat(UpdateRules.decide(notApplicable, ai(3L, 1.0, OLD + " x", "n"), docs(false, Set.of(), Map.of()), false).status()).isEqualTo(UpdateStatus.SKIPPED);

        ControlState locked = new ControlState(10L, 2L, "Partly implemented", null, OLD, false, true);
        UpdateRules.Decision d = UpdateRules.decide(locked, ai(3L, 1.0, OLD + " A document confirms more.", "More."), docs(false, Set.of(), Map.of()), false);
        assertThat(d.newAnswerId()).isNull();
        assertThat(d.reason()).isEqualTo("ANSWER_LOCKED");
        assertThat(d.status()).isEqualTo(UpdateStatus.COMMENT_UPDATED);
    }

    @Test
    void nothingNewWritesNothingNotEvenALogNote() {
        UpdateRules.Decision same = UpdateRules.decide(state(2L, "Partly implemented", OLD), ai(2L, 0.9, "  " + OLD.replace(" ", "  ") + " ", "Nothing new."), docs(false, Set.of(), Map.of()), false);
        assertThat(same.write()).isFalse();
        assertThat(same.status()).isEqualTo(UpdateStatus.UNCHANGED);

        // the second run of an unchanged information base: the AI returns the old body without the log block the first run appended
        String withLog = OLD + "\n\nDocument analysis, 2026-12-10:\nAnswer changed: Partly implemented → Implemented. Section 4.";
        UpdateRules.Decision repeat = UpdateRules.decide(state(3L, "Implemented", withLog), ai(3L, 0.9, OLD, "Section 4."), docs(false, Set.of(), Map.of()), false);
        assertThat(repeat.write()).isFalse();
        assertThat(repeat.status()).isEqualTo(UpdateStatus.UNCHANGED);
    }

    @Test
    void anEmptyRewriteOfANonEmptyCommentIsRejected() {
        UpdateRules.Decision d = UpdateRules.decide(state(2L, "Partly implemented", OLD), ai(3L, 0.9, "   ", "Note."), docs(false, Set.of(), Map.of()), false);
        assertThat(d.status()).isEqualTo(UpdateStatus.REWRITE_REJECTED);
        assertThat(d.reason()).isEqualTo("EMPTY_REWRITE");
        assertThat(d.write()).isFalse();
    }

    @Test
    void aRewriteBelowHalfOfTheOldLengthNeedsAnExplanation() {
        String shortRewrite = "Policy exists.";
        UpdateRules.Decision rejected = UpdateRules.decide(state(2L, "Partly implemented", OLD), ai(2L, 0.9, shortRewrite, "Condensed."), docs(false, Set.of(), Map.of()), false);
        assertThat(rejected.status()).isEqualTo(UpdateStatus.REWRITE_REJECTED);
        assertThat(rejected.reason()).isEqualTo("TOO_SHORT");

        CompiledControl explained = new CompiledControl(10L, 2L, 0.9, false, shortRewrite, "Condensed.", "The old text repeated itself", List.of());
        UpdateRules.Decision accepted = UpdateRules.decide(state(2L, "Partly implemented", OLD), explained, docs(false, Set.of(), Map.of()), false);
        assertThat(accepted.status()).isEqualTo(UpdateStatus.COMMENT_UPDATED);
    }

    @Test
    void aCommentOverTheLimitAsksForOneCondenseAndIsRejectedWhenItIsStillTooLong() {
        String huge = "word ".repeat(2_300);
        UpdateRules.Decision first = UpdateRules.decide(state(null, null, ""), ai(3L, 0.9, huge, "Long."), docs(false, Set.of(), Map.of()), false);
        assertThat(first.needsCondense()).isTrue();
        assertThat(first.condenseTo()).isBetween(1_000, AssessmentControlAnswer.COMMENT_MAX_LENGTH);
        assertThat(first.condenseBody()).hasSize(huge.strip().length());

        UpdateRules.Decision second = UpdateRules.decide(state(null, null, ""), ai(3L, 0.9, huge, "Long.").withComment(huge, "condensed"), docs(false, Set.of(), Map.of()), true);
        assertThat(second.status()).isEqualTo(UpdateStatus.REWRITE_REJECTED);
        assertThat(second.reason()).isEqualTo("TOO_LONG");

        String fits = "word ".repeat(800).strip();
        UpdateRules.Decision condensed = UpdateRules.decide(state(null, null, ""), ai(3L, 0.9, huge, "Long.").withComment(fits, "condensed"), docs(false, Set.of(), Map.of()), true);
        assertThat(condensed.write()).isTrue();
        assertThat(condensed.newComment().length()).isLessThanOrEqualTo(AssessmentControlAnswer.COMMENT_MAX_LENGTH);
    }

    @Test
    void placeholdersMustHaveBeenSentAndAreRestoredOnWrite() {
        Map<String, String> restore = Map.of("[person-1]", "Max Muster");
        String current = "According to [person-1] the policy exists. It is reviewed yearly and the board signs it off every single time.";
        CompiledControl cited = new CompiledControl(10L, 2L, 0.9, false, current + " Public information confirms ISO 27001. (source: https://example.org/cert)",
                "Certified.", "", List.of("https://example.org/cert"));
        UpdateRules.Decision restored = UpdateRules.decide(state(2L, "Partly implemented", "According to Max Muster the policy exists. It is reviewed yearly and the board signs it off every single time."),
                cited, new UpdateRules.Context(ImportSettings.defaults(), SourceUpdateSettings.defaults(), ANSWERS, true, Map.of("https://example.org/cert", "https://example.org/cert"),
                        restore, Set.of("[person-1]"), false, LABELS), false);
        assertThat(restored.status()).isEqualTo(UpdateStatus.COMMENT_UPDATED);
        assertThat(restored.newComment()).contains("According to Max Muster the policy exists.").doesNotContain("[person-");

        UpdateRules.Decision unknown = UpdateRules.decide(state(2L, "Partly implemented", OLD),
                ai(2L, 0.9, OLD + " Contact [person-7] for details.", "Note."), docs(false, Set.of(), Map.of()), false);
        assertThat(unknown.status()).isEqualTo(UpdateStatus.REWRITE_REJECTED);
        assertThat(unknown.reason()).isEqualTo("UNKNOWN_PLACEHOLDER");
    }

    @Test
    void anInternetStatementNeedsACitationTheProviderReported() {
        Map<String, String> verified = Map.of("https://example.org/cert", "https://example.org/cert");
        String body = OLD + " The supplier holds an ISO 27001 certificate (source: https://example.org/cert).";

        // no source at all: dropped
        UpdateRules.Decision none = UpdateRules.decide(state(2L, "Partly implemented", OLD), new CompiledControl(10L, 3L, 0.9, false, body, "Cert.", "", List.of()), web(verified), false);
        assertThat(none.write()).isFalse();
        assertThat(none.reason()).isEqualTo("NO_CITATION");

        // a URL the provider never reported: dropped
        UpdateRules.Decision invented = UpdateRules.decide(state(2L, "Partly implemented", OLD),
                new CompiledControl(10L, 3L, 0.9, false, body, "Cert.", "", List.of("https://invented.example/page")), web(verified), false);
        assertThat(invented.write()).isFalse();

        // a cited statement: answer change allowed, URL and label in the log note
        UpdateRules.Decision good = UpdateRules.decide(state(2L, "Partly implemented", OLD),
                new CompiledControl(10L, 3L, 0.9, false, body, "Certificate found.", "", List.of("https://EXAMPLE.org/cert/")), web(verified), false);
        assertThat(good.status()).isEqualTo(UpdateStatus.ANSWER_CHANGED);
        assertThat(good.newComment()).contains("Sources: https://example.org/cert").endsWith("https://example.org/cert");
    }

    @Test
    void aWebRewriteWithAnUnverifiedUrlOrNoUrlInTheAddedTextIsRejected() {
        Map<String, String> verified = Map.of("https://example.org/cert", "https://example.org/cert");
        CompiledControl noUrl = new CompiledControl(10L, null, 0.9, false, OLD + " The supplier is certified.", "Cert.", "", List.of("https://example.org/cert"));
        assertThat(UpdateRules.decide(state(2L, "Partly implemented", OLD), noUrl, web(verified), false).reason()).isEqualTo("UNVERIFIED_URL");

        CompiledControl otherUrl = new CompiledControl(10L, null, 0.9, false,
                OLD + " Certified (source: https://example.org/cert) and audited (source: https://other.example/audit).", "Cert.", "", List.of("https://example.org/cert"));
        assertThat(UpdateRules.decide(state(2L, "Partly implemented", OLD), otherUrl, web(verified), false).reason()).isEqualTo("UNVERIFIED_URL");
    }
}
