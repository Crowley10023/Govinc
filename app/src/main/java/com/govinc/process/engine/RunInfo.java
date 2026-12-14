package com.govinc.process.engine;

import com.govinc.user.User;

/** The run an action belongs to: its id (for loop protection), the process name and the owner whose permissions apply. */
public record RunInfo(Long runId, Long definitionId, String processName, User owner, int chainDepth) {
}
