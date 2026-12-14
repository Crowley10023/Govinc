package com.govinc.assessment.docimport;

/** Proposal for one security control of the assessment's catalog, as shown in the review table. */
public class ImportProposal {

    /** How far the document supports the control. */
    public enum Status {
        /** Answer proposed with confidence at or above the high threshold: pre-selected in the review. */
        ANSWERED_HIGH,
        /** Answer proposed with medium confidence (or unverifiable evidence): proposed, marked "low confidence", not pre-selected. */
        ANSWERED_LOW,
        /** The document says something relevant, but not enough for an answer: comment only. */
        COMMENT_ONLY,
        /** The document does not address the control. */
        NOT_COVERED,
        /** The analysis of this control failed (AI error, unparsable answer): not the same as "not covered". */
        FAILED
    }

    /** Result of checking the quote the AI gave against the document text. */
    public enum QuoteStatus { NONE, VERIFIED, UNVERIFIED }

    public Long controlId;
    public String controlName;
    public String controlReference;
    public Long proposedAnswerId;
    public String proposedAnswerName;
    public Integer proposedRating;
    public String comment;
    /** Source (section or page) and the verified quote; empty when nothing could be verified. */
    public String evidence;
    public Double confidence;
    public Status status = Status.NOT_COVERED;
    public QuoteStatus quoteStatus = QuoteStatus.NONE;
    public String failureReason;

    /** Current state of the control in the assessment, so the review can show what an apply would replace. */
    public Long existingAnswerId;
    public String existingAnswerName;
    public String existingComment;

    public boolean hasAnswer() {
        return proposedAnswerId != null;
    }
}
