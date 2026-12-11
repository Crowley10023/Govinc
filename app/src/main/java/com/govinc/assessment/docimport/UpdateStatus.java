package com.govinc.assessment.docimport;

/** Outcome of an update run for one control (result list, section 1.3 of CR-008). */
public enum UpdateStatus {
    /** Nothing was written: not covered by the sources, nothing new, low confidence without a comment change, no citation. */
    UNCHANGED,
    /** A new answer was written (the previous one is named in the log note); the comment was rewritten or got the log note. */
    ANSWER_CHANGED,
    /** The answer stays; the comment was rewritten or got a log note. */
    COMMENT_UPDATED,
    /** The sources contradict each other: the answer stays, the comment names the conflicting statements. */
    CONFLICT,
    /** The control is marked "not applicable". */
    SKIPPED,
    /** The answer or comment was edited after the run had read it: nothing was written. */
    CHANGED_MEANWHILE,
    /** The server checks of the rewritten comment failed: the control is untouched. */
    REWRITE_REJECTED,
    /** The control could not be processed (AI error, limit reached); never reported as "not covered". */
    FAILED
}
