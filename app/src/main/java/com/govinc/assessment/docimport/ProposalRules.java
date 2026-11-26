package com.govinc.assessment.docimport;

import java.text.Normalizer;
import java.util.Locale;

/** Pure rules of the import: confidence tiers, comment length and checking quotes against the document. */
public final class ProposalRules {

    private static final int MIN_QUOTE_CHARS = 8;

    private ProposalRules() {
    }

    /** What the model reported for one control (already parsed, not yet validated). */
    public record Raw(Long answerId, double confidence, boolean covered, String comment, String source, String quote) {
    }

    /**
     * Confidence tiers: at or above {@code high} the answer is proposed and pre-selected, between {@code low} and
     * {@code high} it is proposed but marked low confidence, below {@code low} no answer is proposed.
     * Silence in the document never yields an answer, whatever the model returned.
     */
    public static ImportProposal.Status classify(Raw raw, boolean answerKnown, boolean lowestAnswer,
                                                 ImportProposal.QuoteStatus quoteStatus, ImportSettings settings) {
        boolean answered = raw.answerId() != null && answerKnown && raw.covered() && !(lowestAnswer && raw.confidence() < settings.highConfidence())
                && raw.confidence() >= settings.lowConfidence();
        if (answered) {
            if (raw.confidence() >= settings.highConfidence() && quoteStatus != ImportProposal.QuoteStatus.UNVERIFIED) {
                return ImportProposal.Status.ANSWERED_HIGH;
            }
            return ImportProposal.Status.ANSWERED_LOW;
        }
        return raw.covered() && !isBlank(raw.comment()) ? ImportProposal.Status.COMMENT_ONLY : ImportProposal.Status.NOT_COVERED;
    }

    /** Truncates to {@code max} characters with an ellipsis (never fails on long text). */
    public static String truncate(String text, int max) {
        if (text == null) return "";
        String value = text.strip();
        if (value.length() <= max) return value;
        return value.substring(0, Math.max(0, max - 1)).stripTrailing() + "…";
    }

    /**
     * True when the quote occurs in the document. Case, accents and whitespace are ignored; a quote with an ellipsis
     * ("start … end") is accepted when each of its parts occurs.
     */
    public static boolean quoteOccurs(String normalizedDocument, String quote) {
        if (isBlank(quote)) return false;
        boolean any = false;
        for (String part : quote.split("…|\\.{3}")) {
            String normalized = normalize(part);
            if (normalized.length() < MIN_QUOTE_CHARS) continue;
            any = true;
            if (!normalizedDocument.contains(normalized)) return false;
        }
        return any;
    }

    /** Lower-case, accent-free text with single blanks and no quotation marks: the form used to compare quotes. */
    public static String normalize(String text) {
        if (text == null) return "";
        String value = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        return value.replaceAll("[\"'“”„‚‘’«»]", "").replaceAll("[\\s\\u00A0]+", " ").strip();
    }

    public static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
