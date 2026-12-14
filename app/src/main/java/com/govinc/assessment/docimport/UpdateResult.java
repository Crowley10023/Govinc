package com.govinc.assessment.docimport;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Result of an update run: one entry per control, the counts, notices and the undo data. It lives in the job for
 * {@code app.ai.import.job-ttl-minutes}; the previous answers and comments (undo data) are dropped with it.
 */
public final class UpdateResult {

    /** What the run did with one control. {@code previous*} / {@code written*} are the undo data (never sent to the browser). */
    public static final class ControlResult {
        public final Long controlId;
        public final String controlName;
        public final String controlReference;
        public UpdateStatus status = UpdateStatus.UNCHANGED;
        public boolean written;
        public String oldAnswerName;
        public String newAnswerName;
        /** The note that was appended to the comment (without the heading). */
        public String logNote;
        /** Code explaining why less than proposed was written, see the result list texts. */
        public String reason;

        Long previousAnswerId;
        String previousComment;
        Long writtenAnswerId;
        String writtenComment;
        /** Set when the undo restored (true) or could not restore (false) this control. */
        Boolean restored;

        public ControlResult(Long controlId, String controlName, String controlReference) {
            this.controlId = controlId;
            this.controlName = controlName;
            this.controlReference = controlReference;
        }

        public Boolean restored() {
            return restored;
        }
    }

    public record Summary(int total, int answerChanged, int commentUpdated, int conflict, int unchanged, int skipped,
                          int changedMeanwhile, int rewriteRejected, int failed, int written) {
    }

    public record Undo(int restored, int skipped, int failed) {
    }

    public final String kind;
    public final List<ControlResult> controls;
    public final List<DocumentAnalyzer.Notice> notices = new ArrayList<>();
    /** Documents analysed (document runs) or distinct sources cited (internet runs). */
    public int sourcesUsed;
    public int searches;
    public boolean cancelled;
    private volatile Undo undo;

    public UpdateResult(String kind, List<ControlResult> controls) {
        this.kind = kind;
        this.controls = controls;
    }

    public Summary summary() {
        Map<UpdateStatus, Integer> counts = new EnumMap<>(UpdateStatus.class);
        int written = 0;
        for (ControlResult c : controls) {
            counts.merge(c.status, 1, Integer::sum);
            if (c.written) written++;
        }
        return new Summary(controls.size(), counts.getOrDefault(UpdateStatus.ANSWER_CHANGED, 0), counts.getOrDefault(UpdateStatus.COMMENT_UPDATED, 0),
                counts.getOrDefault(UpdateStatus.CONFLICT, 0), counts.getOrDefault(UpdateStatus.UNCHANGED, 0), counts.getOrDefault(UpdateStatus.SKIPPED, 0),
                counts.getOrDefault(UpdateStatus.CHANGED_MEANWHILE, 0), counts.getOrDefault(UpdateStatus.REWRITE_REJECTED, 0),
                counts.getOrDefault(UpdateStatus.FAILED, 0), written);
    }

    /** Controls this run wrote (the ones "Undo this run" can restore). */
    public List<ControlResult> writtenControls() {
        return controls.stream().filter(c -> c.written).toList();
    }

    public boolean canUndo() {
        return undo == null && controls.stream().anyMatch(c -> c.written);
    }

    public Undo undo() {
        return undo;
    }

    void markUndone(Undo outcome) {
        this.undo = outcome;
        // the previous wording is no longer kept once it has been restored
        for (ControlResult c : controls) {
            c.previousComment = null;
            c.writtenComment = null;
        }
    }
}
