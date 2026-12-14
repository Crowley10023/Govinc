package com.govinc.process.event;

import com.govinc.governance.TaskStatus;
import java.util.UUID;

/**
 * Published by {@code GovernanceTaskService} inside the status change's transaction, once per real status change.
 * Listeners that must not run on a rolled-back change use {@code @TransactionalEventListener(AFTER_COMMIT)}.
 */
public record GovernanceTaskStatusChangedEvent(UUID eventId, Long taskId, TaskStatus from, TaskStatus to,
                                               Long actorId, StatusChangeOrigin origin, Long processRunId) {
}
