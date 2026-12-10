package com.govinc.process.engine;

import com.govinc.process.definition.graph.GraphNode;

/** Creates the approval request (a governance task for the approver) that pauses a run. */
public interface ApprovalGateway {

    /**
     * @param proposal human-readable list of what will happen on approval
     * @return a reference for the run log, for example the id of the approval task
     */
    String request(RunInfo run, GraphNode node, String proposal);
}
