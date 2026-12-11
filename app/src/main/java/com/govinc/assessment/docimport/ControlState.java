package com.govinc.assessment.docimport;

/**
 * Plain data of a control's answer and comment in the assessment at the moment a run reads it.
 *
 * @param answerId       the answer the assessment shows (for a control taken over from an org service: that answer)
 * @param storedAnswerId the answer stored in the assessment (null when none); the value the concurrent-change guard compares
 * @param answerLocked   the answer is taken over from an org service and cannot be changed by a run (only the comment)
 */
public record ControlState(Long controlId, Long answerId, String answerName, Long storedAnswerId, String comment,
                           boolean notApplicable, boolean answerLocked) {

    public String commentOrEmpty() {
        return comment == null ? "" : comment;
    }
}
