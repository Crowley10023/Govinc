package com.govinc.assessment.docimport;

import java.util.List;

/**
 * What the compile stage returned for one control (parsed, not yet validated).
 *
 * @param answerId        id of the new answer; null = keep the current answer
 * @param comment         the complete new comment; null = the AI gave none (keep the current one)
 * @param logNote         short note: what is new, why the answer changed or not
 * @param shortenedReason explanation when the AI shortened the comment on purpose
 * @param sources         URLs the statements are based on (internet runs)
 */
public record CompiledControl(Long controlId, Long answerId, double confidence, boolean conflict, String comment,
                              String logNote, String shortenedReason, List<String> sources) {

    public CompiledControl withComment(String newComment, String reason) {
        return new CompiledControl(controlId, answerId, confidence, conflict, newComment, logNote, reason, sources);
    }
}
