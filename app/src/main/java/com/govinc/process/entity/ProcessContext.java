package com.govinc.process.entity;

import com.govinc.assessment.Assessment;
import com.govinc.governance.GovernanceTask;
import com.govinc.user.User;

import java.util.ArrayList;
import java.util.List;

/** The data a running process sees: the triggering entities, the actor and what the run created so far. */
public final class ProcessContext {
    private final Assessment assessment;
    private final GovernanceTask task;
    private final User actor;
    private final List<GovernanceTask> createdTasks = new ArrayList<>();
    private String triggerFrom;
    private String triggerTo;

    public ProcessContext(Assessment assessment, GovernanceTask task, User actor) {
        this.assessment = assessment;
        this.task = task;
        this.actor = actor;
    }

    /** The statuses of the triggering change, for the {@code {trigger.from}} / {@code {trigger.to}} placeholders. */
    public ProcessContext withTrigger(String from, String to) {
        this.triggerFrom = from;
        this.triggerTo = to;
        return this;
    }

    public String triggerFrom() { return triggerFrom; }
    public String triggerTo() { return triggerTo; }

    public Assessment assessment() { return assessment; }
    public GovernanceTask task() { return task; }
    public User actor() { return actor; }
    public List<GovernanceTask> createdTasks() { return createdTasks; }
}
