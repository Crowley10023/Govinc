package com.govinc.macro.step;

import com.govinc.user.User;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * State shared by the steps of one macro run: who runs it, today's date, the interviewees of the macro, the assessment
 * of the latest creation step and the actions that must wait until the transaction has committed (e-mails).
 */
public final class RunContext {

    private final User actor;
    private final LocalDate today;
    private MacroRecipients.Recipients interviewees = MacroRecipients.Recipients.EMPTY;
    private Long lastAssessmentId;
    private final List<Runnable> afterCommit = new ArrayList<>();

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

    /** The interviewees defined in the macro (the recipients of an automatic e-mail step); never null. */
    public MacroRecipients.Recipients interviewees() {
        return interviewees;
    }

    public void setInterviewees(MacroRecipients.Recipients interviewees) {
        this.interviewees = interviewees == null ? MacroRecipients.Recipients.EMPTY : interviewees;
    }

    /** The assessment created by the latest {@code CREATE_ASSESSMENT} step of this run; null before one has run. */
    public Long lastAssessmentId() {
        return lastAssessmentId;
    }

    public void setLastAssessmentId(Long lastAssessmentId) {
        this.lastAssessmentId = lastAssessmentId;
    }

    /** Registers an action that runs once the macro transaction has committed (never when it rolls back). */
    public void afterCommit(Runnable action) {
        afterCommit.add(action);
    }

    public List<Runnable> afterCommitActions() {
        return List.copyOf(afterCommit);
    }
}
