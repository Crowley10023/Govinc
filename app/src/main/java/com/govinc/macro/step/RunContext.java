package com.govinc.macro.step;

import com.govinc.user.User;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * State shared by the steps of one macro run: who runs it, today's date, the interviewees of the latest creation step,
 * the assessment of that step and the actions that must wait until the transaction has committed (e-mails).
 */
public final class RunContext {

    private final User actor;
    private final LocalDate today;
    private MacroRecipients.Recipients assessmentInterviewees = MacroRecipients.Recipients.EMPTY;
    private boolean assessmentIntervieweesRequired;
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

    /** The interviewees (users and free entries) of the latest {@code CREATE_ASSESSMENT} step; never null. */
    public MacroRecipients.Recipients assessmentInterviewees() {
        return assessmentInterviewees;
    }

    public void setAssessmentInterviewees(MacroRecipients.Recipients assessmentInterviewees) {
        this.assessmentInterviewees = assessmentInterviewees == null ? MacroRecipients.Recipients.EMPTY : assessmentInterviewees;
    }

    /** True when a later step (an automatic e-mail) needs at least one interviewee from the create step. */
    public boolean assessmentIntervieweesRequired() {
        return assessmentIntervieweesRequired;
    }

    public void setAssessmentIntervieweesRequired(boolean required) {
        this.assessmentIntervieweesRequired = required;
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
