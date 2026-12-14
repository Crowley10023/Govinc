package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.TaskStatus;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.AiDecision;
import com.govinc.process.engine.AiDecisionHandler;
import com.govinc.process.engine.ApprovalGateway;
import com.govinc.process.engine.ConditionEvaluator;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.ProcessInterpreter;
import com.govinc.process.engine.ProcessPermissionService;
import com.govinc.process.engine.ProcessSimulator;
import com.govinc.process.engine.RunInfo;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.Role;
import com.govinc.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static com.govinc.process.TestGraphs.edge;
import static com.govinc.process.TestGraphs.end;
import static com.govinc.process.TestGraphs.graph;
import static com.govinc.process.TestGraphs.node;
import static com.govinc.process.TestGraphs.trigger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CR-006 PE-32 / PE-33 / PE-34: the graph walk - branches, modes, approvals, failures, permissions and the dry run. */
class ProcessInterpreterTest {

    /** Records every step; keeps the output of finished steps so a waiting AI proposal can be read back. */
    static final class Log implements ProcessInterpreter.StepRecorder {
        record Step(String nodeId, RunStatus status, String output, String error, String rationale) { }

        final List<Step> steps = new ArrayList<>();

        @Override
        public Object begin(GraphNode node, String inputSummary) {
            return node.id();
        }

        @Override
        public void finish(Object handle, RunStatus status, String output, String error, String rationale) {
            steps.add(new Step((String) handle, status, output, error, rationale));
        }

        @Override
        public Optional<String> storedOutput(String nodeId) {
            return steps.stream().filter(s -> s.nodeId().equals(nodeId) && s.output() != null).reduce((a, b) -> b).map(Step::output);
        }

        List<String> nodeIds() {
            return steps.stream().map(Step::nodeId).toList();
        }
    }

    /** A handler that counts executions and can be made to fail. */
    static final class StubHandler implements ActionHandler {
        final ActionType type;
        final List<ActionInvocation> executed = new ArrayList<>();
        RuntimeException failure;

        StubHandler(ActionType type) {
            this.type = type;
        }

        @Override public ActionType type() { return type; }

        @Override
        public String execute(ActionInvocation invocation) {
            if (failure != null) {
                throw failure;
            }
            executed.add(invocation);
            return "did " + invocation.params();
        }

        @Override
        public String describe(ActionInvocation invocation) {
            return "plan " + invocation.params();
        }
    }

    private final ConditionEvaluator conditions = mock(ConditionEvaluator.class);
    private final StubHandler createTask = new StubHandler(ActionType.CREATE_TASK);
    private final StubHandler changeStatus = new StubHandler(ActionType.CHANGE_ASSESSMENT_STATUS);
    private final List<String> approvals = new ArrayList<>();
    private AiDecisionHandler ai;
    private int aiCalls;
    private ApprovalGateway gateway;
    private ProcessInterpreter interpreter;
    private final User owner = owner(Role.INFORMATION_SECURITY_MANAGER);
    private final ProcessContext context = new ProcessContext(assessment(), null, null);

    private static User owner(Role role) {
        User user = new User("Olga", "Owner", "owner@example.com");
        user.setId(1L);
        user.setRole(role);
        return user;
    }

    private static Assessment assessment() {
        Assessment assessment = new Assessment();
        assessment.setId(5L);
        assessment.setStatus(AssessmentStatus.REVIEW);
        return assessment;
    }

    @SuppressWarnings("unchecked")
    private <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @BeforeEach
    void setUp() {
        gateway = (run, node, proposal) -> {
            approvals.add(node.id() + ": " + proposal);
            return "task-" + approvals.size();
        };
        ai = (node, ctx, run) -> {
            aiCalls++;
            return List.of(new AiDecision(ActionType.CREATE_TASK, Map.of("title", "Rework"), "weak answers", 0.9));
        };
        interpreter = interpreterWith(List.of(createTask, changeStatus), ai, gateway);
    }

    private ProcessInterpreter interpreterWith(List<ActionHandler> handlers, AiDecisionHandler aiHandler, ApprovalGateway approvalGateway) {
        ProcessInterpreter result = new ProcessInterpreter();
        ReflectionTestUtils.setField(result, "conditions", conditions);
        ReflectionTestUtils.setField(result, "permissions", new ProcessPermissionService());
        ReflectionTestUtils.setField(result, "handlerList", handlers);
        ReflectionTestUtils.setField(result, "aiHandler", provider(aiHandler));
        ReflectionTestUtils.setField(result, "approvalGateway", provider(approvalGateway));
        return result;
    }

    private RunInfo run() {
        return new RunInfo(10L, 20L, "Process", owner, 0);
    }

    private ProcessInterpreter.Options real(String resume) {
        return new ProcessInterpreter.Options(ProcessInterpreter.Mode.REAL, resume, false, LocalDate.now(),
                System.nanoTime() + TimeUnit.SECONDS.toNanos(30));
    }

    private ProcessGraph linear(String actionMode) {
        return graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"), TestGraphs.createTask("a", actionMode, "Follow up"), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null)));
    }

    // ---------------------------------------------------------------- walk and branches

    @Test
    void automaticActionRunsAndTheWalkCompletes() {
        Log log = new Log();
        ProcessInterpreter.Outcome outcome = interpreter.interpret(linear("AUTOMATIC"), context, run(), real(null), log);
        assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(createTask.executed).hasSize(1);
        assertThat(log.nodeIds()).containsExactly("a", "e");
        assertThat(log.steps).extracting(Log.Step::status).containsOnly(RunStatus.SUCCEEDED);
    }

    @Test
    void conditionPicksTheBranch() {
        ProcessGraph graph = graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", null),
                node("c", "CONDITION", "{\"rules\":[]}"), TestGraphs.createTask("yes", "AUTOMATIC", "Yes"), end("e1"), end("e2")),
                List.of(edge("t", "c", null), edge("c", "yes", "true"), edge("c", "e2", "false"), edge("yes", "e1", null)));
        when(conditions.evaluate(any(), any(), any())).thenReturn(true, false);

        Log first = new Log();
        interpreter.interpret(graph, context, run(), real(null), first);
        assertThat(first.nodeIds()).containsExactly("c", "yes", "e1");
        assertThat(first.steps.get(0).output()).isEqualTo("true");

        Log second = new Log();
        interpreter.interpret(graph, context, run(), real(null), second);
        assertThat(second.nodeIds()).containsExactly("c", "e2");
        assertThat(createTask.executed).hasSize(1);
    }

    // ---------------------------------------------------------------- approvals

    @Test
    void anActionThatNeedsApprovalPausesAndRunsOnlyAfterApproval() {
        Log log = new Log();
        ProcessInterpreter.Outcome waiting = interpreter.interpret(linear("APPROVAL_REQUIRED"), context, run(), real(null), log);
        assertThat(waiting.result()).isEqualTo(ProcessInterpreter.Result.WAITING_APPROVAL);
        assertThat(createTask.executed).isEmpty();
        assertThat(approvals).hasSize(1);
        assertThat(approvals.get(0)).startsWith("a: plan");
        assertThat(log.steps).singleElement().satisfies(step -> {
            assertThat(step.nodeId()).isEqualTo("a");
            assertThat(step.status()).isEqualTo(RunStatus.WAITING_APPROVAL);
        });

        ProcessInterpreter.Outcome resumed = interpreter.interpret(linear("APPROVAL_REQUIRED"), context, run(), real("a"), log);
        assertThat(resumed.result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(createTask.executed).hasSize(1);
        assertThat(approvals).hasSize(1);
    }

    @Test
    void anApprovalNodePausesAndPassesOnResume() {
        ProcessGraph graph = graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", null), node("ap", "APPROVAL", "{\"approver\":\"ROLE:ADMIN\"}"),
                TestGraphs.createTask("a", "AUTOMATIC", "After approval"), end("e")),
                List.of(edge("t", "ap", null), edge("ap", "a", null), edge("a", "e", null)));
        Log log = new Log();
        assertThat(interpreter.interpret(graph, context, run(), real(null), log).result()).isEqualTo(ProcessInterpreter.Result.WAITING_APPROVAL);
        assertThat(createTask.executed).isEmpty();
        assertThat(interpreter.interpret(graph, context, run(), real("ap"), log).result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(createTask.executed).hasSize(1);
        assertThat(approvals).hasSize(1);
    }

    @Test
    void withoutAnApprovalGatewayTheStepFailsVisibly() {
        ProcessInterpreter noGateway = interpreterWith(List.of(createTask), ai, null);
        Log log = new Log();
        ProcessInterpreter.Outcome outcome = noGateway.interpret(linear("APPROVAL_REQUIRED"), context, run(), real(null), log);
        assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(log.steps).singleElement().satisfies(step -> assertThat(step.error()).contains("Approvals are not available"));
    }

    // ---------------------------------------------------------------- failures and permissions

    @Test
    void aFailingActionEndsTheRunAndLaterStepsDoNotRun() {
        createTask.failure = new ProcessActionException("SMTP unavailable");
        ProcessGraph graph = graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", null), TestGraphs.createTask("a", "AUTOMATIC", "x"),
                TestGraphs.createTask("b", "AUTOMATIC", "y"), end("e")),
                List.of(edge("t", "a", null), edge("a", "b", null), edge("b", "e", null)));
        Log log = new Log();
        ProcessInterpreter.Outcome outcome = interpreter.interpret(graph, context, run(), real(null), log);
        assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(outcome.error()).isEqualTo("SMTP unavailable");
        assertThat(log.steps).singleElement().satisfies(step -> {
            assertThat(step.status()).isEqualTo(RunStatus.FAILED);
            assertThat(step.error()).isEqualTo("SMTP unavailable");
        });
    }

    @Test
    void anUnexpectedExceptionIsRecordedAndNeverEscapes() {
        createTask.failure = new IllegalStateException("boom");
        Log log = new Log();
        ProcessInterpreter.Outcome outcome = interpreter.interpret(linear("AUTOMATIC"), context, run(), real(null), log);
        assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(log.steps).singleElement().satisfies(step -> assertThat(step.error()).isEqualTo("boom"));
    }

    @Test
    void aMissingHandlerFailsTheStep() {
        ProcessInterpreter none = interpreterWith(List.of(), ai, gateway);
        Log log = new Log();
        assertThat(none.interpret(linear("AUTOMATIC"), context, run(), real(null), log).result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(log.steps).singleElement().satisfies(step -> assertThat(step.error()).contains("CREATE_TASK is not available"));
    }

    @Test
    void theOwnersPermissionIsCheckedAtExecutionTime() {
        for (User noLongerAllowed : List.of(owner(Role.ASSESSOR), owner(Role.ASSESSMENT_DELEGATE))) {
            Log log = new Log();
            ProcessInterpreter.Outcome outcome = interpreter.interpret(linear("AUTOMATIC"), context,
                    new RunInfo(10L, 20L, "Process", noLongerAllowed, 0), real(null), log);
            assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.FAILED);
            assertThat(log.steps).singleElement().satisfies(step -> assertThat(step.error()).contains("no longer allowed"));
        }
        Log noOwner = new Log();
        assertThat(interpreter.interpret(linear("AUTOMATIC"), context, new RunInfo(10L, 20L, "Process", null, 0), real(null), noOwner).result())
                .isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(createTask.executed).isEmpty();
    }

    @Test
    void aWalkThatRunsTooLongOrTooFarStops() {
        Log timeout = new Log();
        ProcessInterpreter.Options expired = new ProcessInterpreter.Options(ProcessInterpreter.Mode.REAL, null, false, LocalDate.now(),
                System.nanoTime() - 1);
        ProcessInterpreter.Outcome outcome = interpreter.interpret(linear("AUTOMATIC"), context, run(), expired, timeout);
        assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(outcome.error()).contains("timed out");
        assertThat(createTask.executed).isEmpty();

        // a graph with a cycle (which validation forbids) cannot loop forever
        ProcessGraph cycle = graph(List.of(trigger("t", "MANUAL", null), TestGraphs.createTask("a", "AUTOMATIC", "x"), TestGraphs.createTask("b", "AUTOMATIC", "y")),
                List.of(edge("t", "a", null), edge("a", "b", null), edge("b", "a", null)));
        ProcessInterpreter.Outcome looping = interpreter.interpret(cycle, context, run(), real(null), new Log());
        assertThat(looping.result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(looping.error()).contains("exceeded");
        assertThat(createTask.executed).hasSize(ProcessInterpreter.MAX_STEPS);
    }

    @Test
    void ownerRulesForAssessmentStatusChangesMirrorTheUi() {
        ProcessPermissionService permissions = new ProcessPermissionService();
        Assessment assessment = assessment();
        User ism = owner(Role.INFORMATION_SECURITY_MANAGER);
        assertThat(permissions.mayChangeAssessmentStatus(ism, assessment, AssessmentStatus.CLOSED)).isTrue();
        assertThat(permissions.mayChangeAssessmentStatus(ism, assessment, AssessmentStatus.OPEN)).isTrue();
        // REVIEW -> COMPLETED needs the creator or an assigned manager
        assertThat(permissions.mayChangeAssessmentStatus(ism, assessment, AssessmentStatus.COMPLETED)).isFalse();
        assessment.getUsers().add(ism);
        assertThat(permissions.mayChangeAssessmentStatus(ism, assessment, AssessmentStatus.COMPLETED)).isTrue();
        Assessment open = new Assessment();
        open.setStatus(AssessmentStatus.OPEN);
        assertThat(permissions.mayChangeAssessmentStatus(ism, open, AssessmentStatus.REVIEW)).isTrue();
        assertThat(permissions.mayChangeAssessmentStatus(owner(Role.ASSESSOR), open, AssessmentStatus.REVIEW)).isFalse();
        assertThat(permissions.mayChangeAssessmentStatus(null, open, AssessmentStatus.REVIEW)).isFalse();
        assertThat(permissions.canManage(owner(Role.ADMIN))).isTrue();
        assertThat(permissions.canManage(owner(Role.ORGANISATION_TEAM_LEADER))).isFalse();
    }

    // ---------------------------------------------------------------- AI decision

    private ProcessGraph aiGraph(String mode) {
        return graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", null), node("ai", "AI_DECISION", "{\"instruction\":\"i\",\"mode\":\"" + mode
                + "\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":[{\"action\":\"CREATE_TASK\",\"params\":{\"title\":\"Rework\"}}]}"),
                end("e")), List.of(edge("t", "ai", null), edge("ai", "e", null)));
    }

    @Test
    void automaticAiDecisionsRunDirectlyAndTheRationaleIsRecorded() {
        Log log = new Log();
        ProcessInterpreter.Outcome outcome = interpreter.interpret(aiGraph("AUTOMATIC"), context, run(), real(null), log);
        assertThat(outcome.result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(createTask.executed).hasSize(1);
        assertThat(log.steps.get(0).rationale()).isEqualTo("weak answers");
        assertThat(approvals).isEmpty();
    }

    @Test
    void anAiProposalNeedsApprovalAndIsNotAskedAgainOnResume() {
        Log log = new Log();
        assertThat(interpreter.interpret(aiGraph("APPROVAL_REQUIRED"), context, run(), real(null), log).result())
                .isEqualTo(ProcessInterpreter.Result.WAITING_APPROVAL);
        assertThat(createTask.executed).isEmpty();
        assertThat(aiCalls).isEqualTo(1);
        assertThat(approvals).singleElement().asString().contains("plan");
        assertThat(log.steps.get(0).output()).contains("CREATE_TASK").contains("Rework");

        assertThat(interpreter.interpret(aiGraph("APPROVAL_REQUIRED"), context, run(), real("ai"), log).result())
                .isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(aiCalls).isEqualTo(1);
        assertThat(createTask.executed).hasSize(1);
        assertThat(createTask.executed.get(0).params()).containsEntry("title", "Rework");
    }

    @Test
    void anUnavailableAiFailsTheStepOnceAndLeavesNoOtherStep() {
        ProcessInterpreter noAi = interpreterWith(List.of(createTask), null, gateway);
        Log log = new Log();
        assertThat(noAi.interpret(aiGraph("AUTOMATIC"), context, run(), real(null), log).result()).isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(log.steps).singleElement().satisfies(step -> {
            assertThat(step.nodeId()).isEqualTo("ai");
            assertThat(step.error()).contains("not available");
        });

        AiDecisionHandler failing = (node, ctx, run) -> {
            throw new ProcessActionException("The AI answered with an action that is not allowed");
        };
        Log second = new Log();
        assertThat(interpreterWith(List.of(createTask), failing, gateway).interpret(aiGraph("AUTOMATIC"), context, run(), real(null), second).result())
                .isEqualTo(ProcessInterpreter.Result.FAILED);
        assertThat(second.steps).singleElement().satisfies(step -> assertThat(step.error()).contains("not allowed"));
        assertThat(createTask.executed).isEmpty();
    }

    @Test
    void anAiThatProposesNothingLetsTheProcessContinue() {
        AiDecisionHandler nothing = (node, ctx, run) -> List.of();
        Log log = new Log();
        assertThat(interpreterWith(List.of(createTask), nothing, gateway).interpret(aiGraph("APPROVAL_REQUIRED"), context, run(), real(null), log).result())
                .isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(approvals).isEmpty();
        assertThat(log.nodeIds()).containsExactly("ai", "e");
    }

    // ---------------------------------------------------------------- dry run

    @Test
    void theDryRunDescribesActionsWithoutExecutingAnything() {
        ProcessSimulator simulator = new ProcessSimulator();
        ReflectionTestUtils.setField(simulator, "interpreter", interpreter);
        ProcessSimulator.Report report = simulator.simulate(linear("APPROVAL_REQUIRED"), "Process", owner, context, false);
        assertThat(report.result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(createTask.executed).isEmpty();
        assertThat(approvals).isEmpty();
        assertThat(report.steps()).extracting(ProcessSimulator.SimulatedStep::nodeId).containsExactly("a", "e");
        assertThat(report.steps().get(0).description()).startsWith("Would: plan").endsWith("(after approval)");
    }

    @Test
    void theDryRunReportsAMissingPermissionAndOnlyAsksTheAiOnRequest() {
        ProcessSimulator simulator = new ProcessSimulator();
        ReflectionTestUtils.setField(simulator, "interpreter", interpreter);
        ProcessSimulator.Report denied = simulator.simulate(linear("AUTOMATIC"), "Process", owner(Role.ASSESSOR), context, false);
        assertThat(denied.result()).isEqualTo(ProcessInterpreter.Result.FAILED);

        ProcessSimulator.Report withoutAi = simulator.simulate(aiGraph("AUTOMATIC"), "Process", owner, context, false);
        assertThat(aiCalls).isZero();
        assertThat(withoutAi.steps().get(0).description()).contains("not asked");

        ProcessSimulator.Report withAi = simulator.simulate(aiGraph("AUTOMATIC"), "Process", owner, context, true);
        assertThat(aiCalls).isEqualTo(1);
        assertThat(withAi.steps().get(0).description()).startsWith("Would: plan");
        assertThat(withAi.steps().get(0).rationale()).isEqualTo("weak answers");
        assertThat(createTask.executed).isEmpty();
    }

    @Test
    void theDryRunWalksTheChosenBranchAndPassesApprovalNodesWithoutAskingAnyone() {
        ProcessGraph graph = graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", null), node("c", "CONDITION", "{\"rules\":[]}"),
                node("ap", "APPROVAL", "{\"approver\":\"ROLE:ADMIN\"}"), TestGraphs.createTask("a", "AUTOMATIC", "Yes"), end("e1"), end("e2")),
                List.of(edge("t", "c", null), edge("c", "ap", "true"), edge("c", "e2", "false"), edge("ap", "a", null), edge("a", "e1", null)));
        when(conditions.evaluate(any(), any(), any())).thenReturn(true);
        ProcessSimulator simulator = new ProcessSimulator();
        ReflectionTestUtils.setField(simulator, "interpreter", interpreter);

        ProcessSimulator.Report report = simulator.simulate(graph, "Process", owner, context, false);

        assertThat(report.result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(report.steps()).extracting(ProcessSimulator.SimulatedStep::nodeId).containsExactly("c", "ap", "a", "e1");
        assertThat(report.steps().get(1).description()).contains("Would ask ROLE:ADMIN for approval");
        assertThat(approvals).isEmpty();
        assertThat(createTask.executed).isEmpty();
    }

    @Test
    void aConditionBranchWithoutAConnectionEndsThePathWithoutFailing() {
        ProcessGraph graph = graph(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", null), node("c", "CONDITION", "{\"rules\":[]}"),
                TestGraphs.createTask("yes", "AUTOMATIC", "Yes"), end("e")),
                List.of(edge("t", "c", null), edge("c", "yes", "true"), edge("yes", "e", null)));
        when(conditions.evaluate(any(), any(), any())).thenReturn(false);
        Log log = new Log();

        assertThat(interpreter.interpret(graph, context, run(), real(null), log).result()).isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(log.nodeIds()).containsExactly("c");
        assertThat(createTask.executed).isEmpty();
    }

    @Test
    void theTaskContextIsUsableToo() {
        GovernanceTask task = new GovernanceTask();
        task.setId(9L);
        task.setStatus(TaskStatus.DONE);
        Log log = new Log();
        ProcessContext taskContext = new ProcessContext(null, task, null);
        assertThat(interpreter.interpret(linear("AUTOMATIC"), taskContext, run(), real(null), log).result())
                .isEqualTo(ProcessInterpreter.Result.COMPLETED);
        assertThat(createTask.executed.get(0).context().task()).isSameAs(task);
    }
}
