package com.govinc.process.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.ExecutionMode;
import com.govinc.process.definition.graph.GraphEdge;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.entity.ProcessContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Walks a validated graph from its trigger: conditions pick a branch, actions and AI decisions run through their
 * {@link ActionHandler}s, approvals pause the walk. The same walk serves real runs, resumption after an approval and
 * the side-effect-free dry run. A failing step ends the walk and is recorded; it never throws to the caller.
 */
@Component
public class ProcessInterpreter {

    public static final int MAX_STEPS = 100;
    private static final int MAX_STORED_OUTPUT = 4000;

    public enum Mode { REAL, DRY_RUN }

    public enum Result { COMPLETED, WAITING_APPROVAL, FAILED }

    /**
     * @param resumeNodeId the node whose approval was just granted (REAL) or null to start at the trigger
     * @param callAi in a dry run: really ask the AI for its proposal
     * @param deadlineNanos {@link System#nanoTime()} value after which the walk stops with a timeout
     */
    public record Options(Mode mode, String resumeNodeId, boolean callAi, LocalDate today, long deadlineNanos) { }

    public record Outcome(Result result, String error) {
        static Outcome of(Result result) { return new Outcome(result, null); }
    }

    /** Receives the steps as they happen so the run log survives a crash. */
    public interface StepRecorder {
        Object begin(GraphNode node, String inputSummary);

        void finish(Object handle, RunStatus status, String output, String error, String rationale);

        /** Output stored by the step of the node that is waiting for approval (the AI proposal). */
        Optional<String> storedOutput(String nodeId);
    }

    @Autowired
    private ConditionEvaluator conditions;
    @Autowired
    private ProcessPermissionService permissions;
    @Autowired(required = false)
    private List<ActionHandler> handlerList = List.of();
    @Autowired
    private ObjectProvider<AiDecisionHandler> aiHandler;
    @Autowired
    private ObjectProvider<ApprovalGateway> approvalGateway;

    private final ObjectMapper mapper = new ObjectMapper();

    public Outcome interpret(ProcessGraph graph, ProcessContext context, RunInfo run, Options options, StepRecorder recorder) {
        Map<ActionType, ActionHandler> handlers = new EnumMap<>(ActionType.class);
        handlerList.forEach(handler -> handlers.putIfAbsent(handler.type(), handler));

        GraphNode node;
        if (options.resumeNodeId() != null) {
            node = graph.node(options.resumeNodeId()).orElse(null);
        } else {
            List<GraphNode> triggers = graph.nodesOfKind(NodeKind.TRIGGER);
            node = triggers.size() == 1 ? next(graph, triggers.get(0), null) : null;
        }
        int steps = 0;
        while (node != null) {
            if (++steps > MAX_STEPS) {
                return new Outcome(Result.FAILED, "The process exceeded " + MAX_STEPS + " steps");
            }
            if (System.nanoTime() > options.deadlineNanos()) {
                return new Outcome(Result.FAILED, "The process run timed out");
            }
            boolean resumed = node.id().equals(options.resumeNodeId());
            Object handle = null;
            try {
                switch (node.kind()) {
                    case END -> {
                        handle = recorder.begin(node, "End");
                        recorder.finish(handle, RunStatus.SUCCEEDED, null, null, null);
                        return Outcome.of(Result.COMPLETED);
                    }
                    case CONDITION -> {
                        handle = recorder.begin(node, "Condition");
                        boolean result = conditions.evaluate(node, context, options.today());
                        recorder.finish(handle, RunStatus.SUCCEEDED, String.valueOf(result), null, null);
                        node = next(graph, node, String.valueOf(result));
                        continue;
                    }
                    case APPROVAL -> {
                        if (!resumed) {
                            handle = recorder.begin(node, "Approval by " + node.text("approver"));
                            if (options.mode() == Mode.DRY_RUN) {
                                recorder.finish(handle, RunStatus.SUCCEEDED, "Would ask " + node.text("approver") + " for approval", null, null);
                            } else {
                                String reference = gateway().request(run, node, "Approve to continue the process " + run.processName());
                                recorder.finish(handle, RunStatus.WAITING_APPROVAL, reference, null, null);
                                return Outcome.of(Result.WAITING_APPROVAL);
                            }
                        }
                        node = next(graph, node, null);
                        continue;
                    }
                    case ACTION -> {
                        ActionType type = ActionType.valueOf(node.text("action"));
                        ActionInvocation invocation = new ActionInvocation(type, params(node.config().get("params")), context, run,
                                ExecutionMode.valueOf(node.text("mode")));
                        handle = recorder.begin(node, type.name());
                        ActionHandler handler = handler(handlers, type);
                        if (options.mode() == Mode.DRY_RUN) {
                            requireOwnerMayAct(run);
                            recorder.finish(handle, RunStatus.SUCCEEDED, "Would: " + handler.describe(invocation)
                                    + approvalNote(node), null, null);
                        } else if (invocation.mode() == ExecutionMode.APPROVAL_REQUIRED && !resumed) {
                            String reference = gateway().request(run, node, handler.describe(invocation));
                            recorder.finish(handle, RunStatus.WAITING_APPROVAL, reference, null, null);
                            return Outcome.of(Result.WAITING_APPROVAL);
                        } else {
                            requireOwnerMayAct(run);
                            try {
                                recorder.finish(handle, RunStatus.SUCCEEDED, handler.execute(invocation), null, null);
                            } catch (ProcessActionSkippedException skipped) {
                                recorder.finish(handle, RunStatus.SKIPPED, skipped.getMessage(), null, null);
                            }
                        }
                        node = next(graph, node, null);
                        continue;
                    }
                    case AI_DECISION -> {
                        Outcome waiting = aiDecision(node, context, run, options, recorder, handlers, resumed);
                        if (waiting != null) {
                            return waiting;
                        }
                        node = next(graph, node, null);
                        continue;
                    }
                    default -> throw new ProcessActionException("Unknown node kind " + node.kind());
                }
            } catch (RuntimeException e) {
                String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                if (handle == null) {
                    handle = recorder.begin(node, String.valueOf(node.kind()));
                }
                recorder.finish(handle, RunStatus.FAILED, null, message, null);
                return new Outcome(Result.FAILED, message);
            }
        }
        return Outcome.of(Result.COMPLETED);
    }

    /** Returns a final outcome when the walk must stop here (waiting for approval or failure), null to continue. */
    private Outcome aiDecision(GraphNode node, ProcessContext context, RunInfo run, Options options, StepRecorder recorder,
                               Map<ActionType, ActionHandler> handlers, boolean resumed) {
        Object handle = recorder.begin(node, "AI decision");
        try {
            return aiDecision(node, context, run, options, recorder, handlers, resumed, handle);
        } catch (RuntimeException e) {
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            recorder.finish(handle, RunStatus.FAILED, null, message, null);
            return new Outcome(Result.FAILED, message);
        }
    }

    private Outcome aiDecision(GraphNode node, ProcessContext context, RunInfo run, Options options, StepRecorder recorder,
                               Map<ActionType, ActionHandler> handlers, boolean resumed, Object handle) {
        ExecutionMode mode = ExecutionMode.valueOf(node.text("mode"));
        List<AiDecision> decisions;
        if (resumed) {
            decisions = readDecisions(recorder.storedOutput(node.id()).orElseThrow(
                    () -> new ProcessActionException("The approved AI proposal is no longer available")));
        } else if (options.mode() == Mode.DRY_RUN && !options.callAi()) {
            recorder.finish(handle, RunStatus.SUCCEEDED, "The AI was not asked in this simulation", null, null);
            return null;
        } else {
            AiDecisionHandler ai = aiHandler.getIfAvailable();
            if (ai == null) {
                throw new ProcessActionException("The AI is not available");
            }
            decisions = ai.decide(node, context, run);
        }
        String rationale = decisions.stream().map(AiDecision::rationale).filter(r -> r != null && !r.isBlank())
                .collect(Collectors.joining(" | "));
        if (decisions.isEmpty()) {
            recorder.finish(handle, RunStatus.SUCCEEDED, "The AI proposed no action", null, rationale);
            return null;
        }
        List<String> described = new ArrayList<>();
        for (AiDecision decision : decisions) {
            ActionInvocation invocation = new ActionInvocation(decision.action(), decision.params(), context, run, mode);
            described.add(handler(handlers, decision.action()).describe(invocation));
        }
        if (options.mode() == Mode.DRY_RUN) {
            recorder.finish(handle, RunStatus.SUCCEEDED, "Would: " + String.join("; ", described) + approvalNote(node), null, rationale);
            return null;
        }
        if (mode == ExecutionMode.APPROVAL_REQUIRED && !resumed) {
            String stored = writeDecisions(decisions);
            String reference = gateway().request(run, node, String.join("\n", described));
            recorder.finish(handle, RunStatus.WAITING_APPROVAL, stored, null, rationale);
            return Outcome.of(Result.WAITING_APPROVAL);
        }
        requireOwnerMayAct(run);
        List<String> done = new ArrayList<>();
        for (AiDecision decision : decisions) {
            ActionInvocation invocation = new ActionInvocation(decision.action(), decision.params(), context, run, mode);
            try {
                done.add(handler(handlers, decision.action()).execute(invocation));
            } catch (ProcessActionSkippedException skipped) {
                done.add("skipped: " + skipped.getMessage());
            }
        }
        recorder.finish(handle, RunStatus.SUCCEEDED, String.join("; ", done), null, rationale);
        return null;
    }

    private void requireOwnerMayAct(RunInfo run) {
        if (!permissions.mayRunGeneralAction(run.owner())) {
            throw new ProcessActionException("The process owner is no longer allowed to run actions");
        }
    }

    private ApprovalGateway gateway() {
        ApprovalGateway gateway = approvalGateway.getIfAvailable();
        if (gateway == null) {
            throw new ProcessActionException("Approvals are not available");
        }
        return gateway;
    }

    private static ActionHandler handler(Map<ActionType, ActionHandler> handlers, ActionType type) {
        ActionHandler handler = handlers.get(type);
        if (handler == null) {
            throw new ProcessActionException("The action " + type + " is not available");
        }
        return handler;
    }

    private static String approvalNote(GraphNode node) {
        return "APPROVAL_REQUIRED".equals(node.text("mode")) ? " (after approval)" : "";
    }

    private static GraphNode next(ProcessGraph graph, GraphNode node, String branch) {
        List<GraphEdge> out = graph.outgoing(node.id());
        for (GraphEdge edge : out) {
            if (branch == null || branch.equals(edge.branch())) {
                return graph.node(edge.to()).orElse(null);
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private String writeDecisions(List<AiDecision> decisions) {
        try {
            String json = mapper.writeValueAsString(decisions);
            if (json.length() > MAX_STORED_OUTPUT) {
                throw new ProcessActionException("The AI proposal is too large to store");
            }
            return json;
        } catch (JsonProcessingException e) {
            throw new ProcessActionException("The AI proposal could not be stored", e);
        }
    }

    private List<AiDecision> readDecisions(String json) {
        try {
            return mapper.readValue(json, new TypeReference<List<AiDecision>>() { });
        } catch (JsonProcessingException e) {
            throw new ProcessActionException("The stored AI proposal could not be read", e);
        }
    }
}
