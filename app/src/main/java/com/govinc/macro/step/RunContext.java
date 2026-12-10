package com.govinc.macro.step;

import com.govinc.user.User;

import java.time.LocalDate;

/** State shared by the steps of one macro run: who runs it, today's date and the assessment of the latest creation step. */
public final class RunContext {

    private final User actor;
    private final LocalDate today;
    private Long lastAssessmentId;

    public RunContext(User actor, LocalDate today) {
        this.actor = actor;
        this.today = today;
    }

    public User actor() {
        return actor;
    }

    public LocalDate today() {
        return today;
    }

    /** The assessment created by the latest {@code CREATE_ASSESSMENT} step of this run; null before one has run. */
    public Long lastAssessmentId() {
        return lastAssessmentId;
    }

    public void setLastAssessmentId(Long lastAssessmentId) {
        this.lastAssessmentId = lastAssessmentId;
    }
}
