package com.govinc.assessment.docimport;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProposalRulesTest {

    private final ImportSettings settings = ImportSettings.defaults();

    private static ProposalRules.Raw raw(Long answer, double confidence, boolean covered, String comment) {
        return new ProposalRules.Raw(answer, confidence, covered, comment, "", "");
    }

    private ImportProposal.Status classify(ProposalRules.Raw raw, boolean lowest, ImportProposal.QuoteStatus quote) {
        return ProposalRules.classify(raw, raw.answerId() != null, lowest, quote, settings);
    }

    @Test
    void confidenceTiersDecideBetweenPreselectedLowAndNoAnswer() {
        assertThat(classify(raw(2L, 0.6, true, "x"), false, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.ANSWERED_HIGH);
        assertThat(classify(raw(2L, 0.95, true, "x"), false, ImportProposal.QuoteStatus.VERIFIED)).isEqualTo(ImportProposal.Status.ANSWERED_HIGH);
        assertThat(classify(raw(2L, 0.59, true, "x"), false, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.ANSWERED_LOW);
        assertThat(classify(raw(2L, 0.3, true, "x"), false, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.ANSWERED_LOW);
        // below 0.3: no answer, the (relevant) comment stays
        assertThat(classify(raw(2L, 0.29, true, "x"), false, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.COMMENT_ONLY);
    }

    @Test
    void silenceNeverYieldsAnAnswer() {
        assertThat(classify(raw(null, 0.0, false, "Not addressed."), false, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.NOT_COVERED);
        // the model picked an answer although it says the document does not cover the control
        assertThat(classify(raw(1L, 0.9, false, "Not addressed."), false, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.NOT_COVERED);
        // the lowest answer with medium confidence is the typical "document is silent" guess
        assertThat(classify(raw(1L, 0.5, true, "x"), true, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.COMMENT_ONLY);
        assertThat(classify(raw(1L, 0.8, true, "x"), true, ImportProposal.QuoteStatus.NONE)).isEqualTo(ImportProposal.Status.ANSWERED_HIGH);
    }

    @Test
    void anUnknownAnswerIdIsNotProposed() {
        assertThat(ProposalRules.classify(raw(99L, 0.9, true, "x"), false, false, ImportProposal.QuoteStatus.NONE, settings))
                .isEqualTo(ImportProposal.Status.COMMENT_ONLY);
    }

    @Test
    void anUnverifiableQuoteDowngradesAHighConfidenceAnswer() {
        assertThat(classify(raw(2L, 0.9, true, "x"), false, ImportProposal.QuoteStatus.UNVERIFIED)).isEqualTo(ImportProposal.Status.ANSWERED_LOW);
    }

    @Test
    void thresholdsAreConfigurable() {
        ImportSettings strict = new ImportSettings(48_000, 4_000, 400, 8, 3, 3, 0.8, 0.5, 3_000_000, 400, 800, 120, true);
        assertThat(ProposalRules.classify(raw(2L, 0.7, true, "x"), true, false, ImportProposal.QuoteStatus.NONE, strict)).isEqualTo(ImportProposal.Status.ANSWERED_LOW);
        assertThat(ProposalRules.classify(raw(2L, 0.4, true, "x"), true, false, ImportProposal.QuoteStatus.NONE, strict)).isEqualTo(ImportProposal.Status.COMMENT_ONLY);
    }

    @Test
    void commentsAreCutWithAnEllipsis() {
        String longComment = "word ".repeat(200);
        String cut = ProposalRules.truncate(longComment, 400);
        assertThat(cut).hasSize(400).endsWith("…");
        assertThat(ProposalRules.truncate("short", 400)).isEqualTo("short");
        assertThat(ProposalRules.truncate(null, 400)).isEmpty();
    }

    @Test
    void quotesAreCheckedAgainstTheDocument() {
        String document = ProposalRules.normalize("Section 4.2 Passwords\nAll passwords must be changed every 90 days.\n\nThe  vault is used for “shared” secrets.");
        assertThat(ProposalRules.quoteOccurs(document, "passwords must be changed every 90 days")).isTrue();
        assertThat(ProposalRules.quoteOccurs(document, "ALL PASSWORDS MUST BE CHANGED")).isTrue();
        assertThat(ProposalRules.quoteOccurs(document, "vault is used for \"shared\" secrets")).isTrue();
        assertThat(ProposalRules.quoteOccurs(document, "All passwords … every 90 days")).isTrue();
        assertThat(ProposalRules.quoteOccurs(document, "passwords are changed every 30 days")).isFalse();
        assertThat(ProposalRules.quoteOccurs(document, "short")).isFalse();
        assertThat(ProposalRules.quoteOccurs(document, "")).isFalse();
    }
}
