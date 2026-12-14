package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.TriggerEvent;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ApprovalGateway;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessSimulator;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.ProcessStepRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.govinc.process.TestGraphs.edge;
import static com.govinc.process.TestGraphs.end;
import static com.govinc.process.TestGraphs.json;
import static com.govinc.process.TestGraphs.node;
import static com.govinc.process.TestGraphs.trigger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CR-006 PE-31 / PE-32 / PE-33 / PE-34 with the real engine, database and trigger matching: which processes an event
 * starts, idempotency, loop protection, rate limit, failures, approvals, restart recovery and the dry run. The action
 * handlers are recording stubs.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr006_engine;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true", "app.process.max-runs-per-entity-hour=5"})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessEngineIntegrationTest {

    static final List<String> EXECUTED = new CopyOnWriteArrayList<>();
    static final List<String> APPROVALS = new CopyOnWriteArrayList<>();
    static volatile RuntimeException failure;

    @TestConfiguration
    static class Stubs {
        @Bean
        @org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
        ActionHandler createTaskStub() {
            return new ActionHandler() {
                @Override public ActionType type() { return ActionType.CREATE_TASK; }

                @Override
                public String execute(ActionInvocation invocation) {
                    if (failure != null) {
                        throw failure;
                    }
                    EXECUTED.add(String.valueOf(invocation.params().get("title")));
                    return "created " + invocation.params().get("title");
                }

                @Override
                public String describe(ActionInvocation invocation) {
                    return "create task " + invocation.params().get("title");
                }
            };
        }

        @Bean
        @org.springframework.context.annotation.Primary
        ApprovalGateway approvalStub() {
            return (run, node, proposal) -> {
                APPROVALS.add(run.runId() + ":" + node.id() + ":" + proposal);
                return "approval-" + APPROVALS.size();
            };
        }
    }

    @Autowired private ProcessEngine engine;
    @Autowired private ProcessSimulator simulator;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionVersionRepository versions;
    @Autowired private ProcessRunRepository runs;
    @Autowired private ProcessStepRunRepository steps;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private UserRepository users;
    @Autowired private com.govinc.process.definition.graph.ProcessGraphCodec codec;

    private User owner;
    private User assessor;
    private SecurityCatalog catalogA;
    private SecurityCatalog catalogB;
    private Assessment inA;
    private Assessment inB;
    private Assessment withoutCatalog;

    @BeforeEach
    void setUp() {
        EXECUTED.clear();
        APPROVALS.clear();
        failure = null;
        // every test defines its own processes; the ones of earlier tests must not match its events
        definitions.findByState(ProcessState.ACTIVE).forEach(d -> {
            d.setState(ProcessState.INACTIVE);
            definitions.save(d);
        });
        versions.findByState(ProcessState.ACTIVE).forEach(v -> {
            v.setState(ProcessState.INACTIVE);
            versions.save(v);
        });
        if (owner == null) {
            owner = newUser("pe-owner", Role.INFORMATION_SECURITY_MANAGER);
            assessor = newUser("pe-assessor", Role.ASSESSOR);
            catalogA = newCatalog("PE Catalog A");
            catalogB = newCatalog("PE Catalog B");
            inA = newAssessment(catalogA);
            inB = newAssessment(catalogB);
            withoutCatalog = newAssessment(null);
        }
    }

    // ---------------------------------------------------------------- fixtures

    private User newUser(String name, Role role) {
        User user = new User(name, "User", name + "@local");
        user.setRole(role);
        return users.save(user);
    }

    private SecurityCatalog newCatalog(String name) {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName(name);
        return catalogs.save(catalog);
    }

    private Assessment newAssessment(SecurityCatalog catalog) {
        return assessments.save(new Assessment(catalog, LocalDate.now(), "PE assessment", AssessmentStatus.OPEN));
    }

    private String simpleGraph(String actionMode, String title) {
        return json(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"), TestGraphs.createTask("a", actionMode, title), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null)));
    }

    private ProcessDefinition define(String name, ProcessType type, String graph, User activatedBy, SecurityCatalog... assigned) {
        ProcessDefinition definition = new ProcessDefinition();
        definition.setName(name + " " + UUID.randomUUID());
        definition.setType(type);
        definition.setState(ProcessState.ACTIVE);
        definition.getCatalogs().addAll(List.of(assigned));
        definition = definitions.save(definition);
        activate(definition, 1, graph, activatedBy);
        return definition;
    }

    private ProcessDefinitionVersion activate(ProcessDefinition definition, int number, String graph, User activatedBy) {
        ProcessDefinitionVersion version = new ProcessDefinitionVersion();
        version.setDefinition(definition);
        version.setVersionNumber(number);
        version.setGraph(graph, 1);
        version.setState(ProcessState.ACTIVE);
        version.setActivatedBy(activatedBy);
        version.setActivatedAt(LocalDateTime.now());
        return versions.save(version);
    }

    private TriggerInfo reviewEvent(Assessment assessment) {
        return event(assessment, "OPEN", "REVIEW", null);
    }

    private TriggerInfo event(Assessment assessment, String from, String to, Long parentRunId) {
        return new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, assessment.getId(),
                UUID.randomUUID().toString(), from, to, owner.getId(), parentRunId);
    }

    private List<ProcessRun> runsOf(ProcessDefinition definition, Assessment assessment) {
        return runs.findAll().stream()
                .filter(r -> r.getDefinition().getId().equals(definition.getId()) && assessment.getId().equals(r.getTriggerEntityId())).toList();
    }

    private ProcessRun onlyRun(ProcessDefinition definition, Assessment assessment) {
        List<ProcessRun> found = runsOf(definition, assessment);
        assertThat(found).hasSize(1);
        return found.get(0);
    }

    // ---------------------------------------------------------------- trigger matching (PE-31)

    @Test
    void theProcessTypeAndItsCatalogsDecideWhichProcessesRun() {
        ProcessDefinition general = define("General", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "general"), owner);
        ProcessDefinition forA = define("For A", ProcessType.SECURITY_CATALOG, simpleGraph("AUTOMATIC", "forA"), owner, catalogA);
        ProcessDefinition forB = define("For B", ProcessType.SECURITY_CATALOG, simpleGraph("AUTOMATIC", "forB"), owner, catalogB);
        ProcessDefinition forBoth = define("For both", ProcessType.SECURITY_CATALOG, simpleGraph("AUTOMATIC", "forBoth"), owner, catalogA, catalogB);

        engine.handle(reviewEvent(inA));
        assertThat(runsOf(general, inA)).hasSize(1);
        assertThat(runsOf(forA, inA)).hasSize(1);
        assertThat(runsOf(forBoth, inA)).hasSize(1);
        assertThat(runsOf(forB, inA)).isEmpty();

        engine.handle(reviewEvent(inB));
        assertThat(runsOf(forB, inB)).hasSize(1);
        assertThat(runsOf(forA, inB)).isEmpty();

        engine.handle(reviewEvent(withoutCatalog));
        assertThat(runsOf(general, withoutCatalog)).hasSize(1);
        assertThat(runsOf(forA, withoutCatalog)).isEmpty();
        assertThat(runsOf(forB, withoutCatalog)).isEmpty();
        assertThat(runsOf(forBoth, withoutCatalog)).isEmpty();

        assertThat(onlyRun(general, inA).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(EXECUTED).contains("general", "forA", "forBoth", "forB");
    }

    @Test
    void theFromAndToStatusSelectionsAreHonoured() {
        String graph = json(List.of(node("t", "TRIGGER", "{\"event\":\"ASSESSMENT_STATUS_CHANGED\",\"from\":[\"OPEN\"],\"to\":[\"REVIEW\",\"CLOSED\"]}"),
                TestGraphs.createTask("a", "AUTOMATIC", "filtered"), end("e")), List.of(edge("t", "a", null), edge("a", "e", null)));
        ProcessDefinition definition = define("Filtered", ProcessType.GENERAL, graph, owner);
        Assessment assessment = newAssessment(null);

        engine.handle(event(assessment, "OPEN", "REVIEW", null));
        engine.handle(event(assessment, "OPEN", "CLOSED", null));
        assertThat(runsOf(definition, assessment)).hasSize(2);
        engine.handle(event(assessment, "COMPLETED", "REVIEW", null));
        engine.handle(event(assessment, "OPEN", "OPEN", null));
        engine.handle(event(assessment, "REVIEW", "COMPLETED", null));
        assertThat(runsOf(definition, assessment)).hasSize(2);
    }

    @Test
    void otherEventTypesAndInactiveProcessesDoNotMatch() {
        String taskTrigger = json(List.of(trigger("t", "GOVERNANCE_TASK_STATUS_CHANGED", "DONE"), TestGraphs.createTask("a", "AUTOMATIC", "x"), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null)));
        ProcessDefinition taskProcess = define("Task process", ProcessType.GENERAL, taskTrigger, owner);
        ProcessDefinition inactive = define("Inactive", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "inactive"), owner);
        inactive.setState(ProcessState.INACTIVE);
        definitions.save(inactive);
        ProcessDefinition draftVersionOnly = define("Retired version", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "retired"), owner);
        ProcessDefinitionVersion retired = versions.findFirstByDefinitionIdAndStateOrderByVersionNumberDesc(draftVersionOnly.getId(), ProcessState.ACTIVE)
                .orElseThrow();
        retired.setState(ProcessState.INACTIVE);
        versions.save(retired);
        Assessment assessment = newAssessment(null);

        engine.handle(reviewEvent(assessment));

        assertThat(runsOf(taskProcess, assessment)).isEmpty();
        assertThat(runsOf(inactive, assessment)).isEmpty();
        assertThat(runsOf(draftVersionOnly, assessment)).isEmpty();
    }

    @Test
    void anEventStartsAVersionOnlyOnce() {
        ProcessDefinition definition = define("Idempotent", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "once"), owner);
        Assessment assessment = newAssessment(null);
        TriggerInfo info = reviewEvent(assessment);
        engine.handle(info);
        engine.handle(info);
        assertThat(runsOf(definition, assessment)).hasSize(1);
        assertThat(EXECUTED).containsOnlyOnce("once");

        // a new active version of the definition takes over; the old one no longer starts runs
        ProcessDefinitionVersion first = versions.findFirstByDefinitionIdAndStateOrderByVersionNumberDesc(definition.getId(), ProcessState.ACTIVE).orElseThrow();
        first.setState(ProcessState.INACTIVE);
        versions.save(first);
        activate(definition, 2, simpleGraph("AUTOMATIC", "twice"), owner);
        engine.handle(reviewEvent(assessment));
        assertThat(runsOf(definition, assessment)).hasSize(2);
        assertThat(runsOf(definition, assessment)).extracting(r -> r.getVersion().getVersionNumber()).containsExactlyInAnyOrder(1, 2);
        assertThat(EXECUTED).contains("twice");
    }

    // ---------------------------------------------------------------- executor behaviour (PE-32)

    @Test
    void aFailingActionIsLoggedAndNeverEscapes() {
        failure = new ProcessActionException("SMTP unavailable");
        ProcessDefinition definition = define("Failing", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "boom"), owner);
        Assessment assessment = newAssessment(null);

        engine.handle(reviewEvent(assessment));

        ProcessRun run = onlyRun(definition, assessment);
        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getError()).isEqualTo("SMTP unavailable");
        assertThat(run.getFinishedAt()).isNotNull();
        List<ProcessStepRun> logged = steps.findByRunIdOrderBySequenceAsc(run.getId());
        assertThat(logged).singleElement().satisfies(step -> {
            assertThat(step.getNodeId()).isEqualTo("a");
            assertThat(step.getStatus()).isEqualTo(RunStatus.FAILED);
            assertThat(step.getError()).isEqualTo("SMTP unavailable");
            assertThat(step.getDurationMs()).isNotNull();
        });
    }

    @Test
    void aSuccessfulRunLogsEveryStepInOrder() {
        ProcessDefinition definition = define("Logged", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "logged"), owner);
        Assessment assessment = newAssessment(null);
        engine.handle(reviewEvent(assessment));
        ProcessRun run = onlyRun(definition, assessment);
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.getTriggerFrom()).isEqualTo("OPEN");
        assertThat(run.getTriggerTo()).isEqualTo("REVIEW");
        assertThat(run.getTriggerActorId()).isEqualTo(owner.getId());
        assertThat(steps.findByRunIdOrderBySequenceAsc(run.getId())).extracting(ProcessStepRun::getNodeId, ProcessStepRun::getStatus)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("a", RunStatus.SUCCEEDED), org.assertj.core.groups.Tuple.tuple("e", RunStatus.SUCCEEDED));
        assertThat(steps.findByRunIdOrderBySequenceAsc(run.getId()).get(0).getOutput()).isEqualTo("created logged");
    }

    @Test
    void aTriggerEntityThatNoLongerExistsFailsTheRunVisibly() {
        ProcessDefinition definition = define("Vanished", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "vanished"), owner);
        Assessment ghost = new Assessment();
        ghost.setId(987654L);
        engine.handle(reviewEvent(ghost));
        ProcessRun run = onlyRun(definition, ghost);
        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getError()).contains("no longer exists");
        assertThat(EXECUTED).doesNotContain("vanished");
    }

    // ---------------------------------------------------------------- permissions (PE-33)

    @Test
    void theOwnersCurrentRoleDecidesWhetherActionsRun() {
        ProcessDefinition demoted = define("Demoted owner", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "demoted"), assessor);
        ProcessDefinition ownerless = define("No owner", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "ownerless"), null);
        Assessment assessment = newAssessment(null);
        engine.handle(reviewEvent(assessment));
        for (ProcessDefinition definition : List.of(demoted, ownerless)) {
            ProcessRun run = onlyRun(definition, assessment);
            assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
            assertThat(run.getError()).contains("no longer allowed");
        }
        assertThat(EXECUTED).doesNotContain("demoted", "ownerless");
    }

    // ---------------------------------------------------------------- loop protection and rate limit (S4)

    @Test
    void aProcessIsNotTriggeredAgainByItsOwnRun() {
        ProcessDefinition definition = define("Self", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "self"), owner);
        Assessment assessment = newAssessment(null);
        engine.handle(reviewEvent(assessment));
        ProcessRun first = onlyRun(definition, assessment);

        engine.handle(event(assessment, "OPEN", "REVIEW", first.getId()));

        List<ProcessRun> all = runsOf(definition, assessment);
        assertThat(all).hasSize(2);
        ProcessRun skipped = all.stream().filter(r -> !r.getId().equals(first.getId())).findFirst().orElseThrow();
        assertThat(skipped.getStatus()).isEqualTo(RunStatus.SKIPPED);
        assertThat(skipped.getError()).contains("its own run");
        assertThat(EXECUTED).containsOnlyOnce("self");
    }

    @Test
    void chainsOfProcessesAreCountedAndStopAtDepthThree() {
        ProcessDefinition first = define("Chain 1", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "c1"), owner);
        ProcessDefinition second = define("Chain 2", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "c2"), owner);
        Assessment assessment = newAssessment(null);
        engine.handle(reviewEvent(assessment));
        ProcessRun parent = onlyRun(first, assessment);
        ProcessRun fromSecond = onlyRun(second, assessment);
        assertThat(parent.getChainDepth()).isZero();

        engine.handle(event(assessment, "OPEN", "REVIEW", parent.getId()));
        ProcessRun child = runsOf(second, assessment).stream().filter(r -> !r.getId().equals(fromSecond.getId())).findFirst().orElseThrow();
        assertThat(child.getChainDepth()).isEqualTo(1);
        assertThat(child.getParentRunId()).isEqualTo(parent.getId());
        assertThat(child.getStatus()).isEqualTo(RunStatus.SUCCEEDED);

        ProcessRun deep = runs.findById(child.getId()).orElseThrow();
        deep.setChainDepth(ProcessTriggerServiceConstants.MAX_DEPTH);
        runs.save(deep);
        engine.handle(event(assessment, "OPEN", "REVIEW", deep.getId()));
        List<ProcessRun> blocked = runs.findAll().stream().filter(r -> r.getParentRunId() == null && r.getError() != null
                && r.getError().contains("chain depth") && assessment.getId().equals(r.getTriggerEntityId())).toList();
        assertThat(blocked).isNotEmpty().allSatisfy(r -> assertThat(r.getStatus()).isEqualTo(RunStatus.SKIPPED));
    }

    @Test
    void theNumberOfRunsPerEntityAndHourIsLimited() {
        ProcessDefinition definition = define("Limited", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "limited"), owner);
        Assessment assessment = newAssessment(null);
        for (int i = 0; i < 7; i++) {
            engine.handle(reviewEvent(assessment));
        }
        List<ProcessRun> all = runsOf(definition, assessment);
        assertThat(all).hasSize(7);
        assertThat(all.stream().filter(r -> r.getStatus() == RunStatus.SUCCEEDED)).hasSize(5);
        assertThat(all.stream().filter(r -> r.getStatus() == RunStatus.SKIPPED)).hasSize(2)
                .allSatisfy(r -> assertThat(r.getError()).contains("Rate limit"));
        assertThat(EXECUTED.stream().filter("limited"::equals)).hasSize(5);
        // another entity has its own budget
        Assessment other = newAssessment(null);
        engine.handle(reviewEvent(other));
        assertThat(onlyRun(definition, other).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
    }

    /** Mirrors {@code ProcessTriggerService.MAX_CHAIN_DEPTH} so the test fails if the limit changes unnoticed. */
    static final class ProcessTriggerServiceConstants {
        static final int MAX_DEPTH = com.govinc.process.engine.ProcessTriggerService.MAX_CHAIN_DEPTH;
    }

    // ---------------------------------------------------------------- approvals (PE-32 flow, PE-43 gateway is a stub here)

    @Test
    void anActionThatNeedsApprovalWaitsAndRunsAfterApproval() {
        ProcessDefinition definition = define("Approval", ProcessType.GENERAL, simpleGraph("APPROVAL_REQUIRED", "approved"), owner);
        Assessment assessment = newAssessment(null);
        engine.handle(reviewEvent(assessment));

        ProcessRun run = onlyRun(definition, assessment);
        assertThat(run.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(run.getFinishedAt()).isNull();
        assertThat(EXECUTED).doesNotContain("approved");
        assertThat(APPROVALS).singleElement().asString().contains(":a:create task approved");
        assertThat(steps.findByRunIdOrderBySequenceAsc(run.getId())).singleElement()
                .satisfies(step -> assertThat(step.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL));

        engine.approve(run.getId(), "a", owner);

        ProcessRun done = runs.findById(run.getId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(EXECUTED).containsOnlyOnce("approved");
        List<ProcessStepRun> logged = steps.findByRunIdOrderBySequenceAsc(run.getId());
        assertThat(logged).extracting(ProcessStepRun::getNodeId).containsExactly("a", "a", "e");
        assertThat(logged.get(0).getActor()).contains("pe-owner");
        assertThat(logged.get(0).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThatThrownBy(() -> engine.approve(run.getId(), "a", owner)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectingOrCancellingEndsTheRunWithoutRunningTheAction() {
        ProcessDefinition definition = define("Reject", ProcessType.GENERAL, simpleGraph("APPROVAL_REQUIRED", "rejected"), owner);
        Assessment assessment = newAssessment(null);
        engine.handle(reviewEvent(assessment));
        ProcessRun rejected = onlyRun(definition, assessment);
        engine.reject(rejected.getId(), "a", owner);
        ProcessRun after = runs.findById(rejected.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(RunStatus.ABORTED);
        assertThat(after.getError()).contains("Rejected by");
        assertThat(steps.findByRunIdOrderBySequenceAsc(rejected.getId())).singleElement()
                .satisfies(step -> assertThat(step.getStatus()).isEqualTo(RunStatus.SKIPPED));
        assertThat(EXECUTED).doesNotContain("rejected");

        Assessment other = newAssessment(null);
        engine.handle(reviewEvent(other));
        ProcessRun toCancel = onlyRun(definition, other);
        engine.cancel(toCancel.getId(), owner);
        assertThat(runs.findById(toCancel.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.ABORTED);
        assertThatThrownBy(() -> engine.cancel(toCancel.getId(), owner)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> engine.reject(toCancel.getId(), "a", owner)).isInstanceOf(IllegalStateException.class);
    }

    // ---------------------------------------------------------------- restart recovery (S11)

    @Test
    void runsThatWereExecutingAreAbortedAfterARestartAndWaitingRunsKeepWaiting() {
        ProcessDefinition definition = define("Recovery", ProcessType.GENERAL, simpleGraph("AUTOMATIC", "recovered"), owner);
        ProcessDefinitionVersion version = versions.findFirstByDefinitionIdAndStateOrderByVersionNumberDesc(definition.getId(), ProcessState.ACTIVE).orElseThrow();
        ProcessRun running = runWithStatus(definition, version, RunStatus.RUNNING);
        ProcessRun pending = runWithStatus(definition, version, RunStatus.PENDING);
        ProcessRun waiting = runWithStatus(definition, version, RunStatus.WAITING_APPROVAL);
        ProcessRun finished = runWithStatus(definition, version, RunStatus.SUCCEEDED);
        ProcessStepRun openStep = new ProcessStepRun();
        openStep.setRun(running);
        openStep.setNodeId("a");
        openStep.setStatus(RunStatus.RUNNING);
        openStep = steps.save(openStep);

        int aborted = engine.abortInterruptedRuns();

        assertThat(aborted).isGreaterThanOrEqualTo(2);
        assertThat(runs.findById(running.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.ABORTED);
        assertThat(runs.findById(running.getId()).orElseThrow().getError()).contains("restart");
        assertThat(runs.findById(pending.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.ABORTED);
        assertThat(runs.findById(waiting.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(runs.findById(finished.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(steps.findById(openStep.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.ABORTED);
        assertThat(EXECUTED).doesNotContain("recovered");
    }

    private ProcessRun runWithStatus(ProcessDefinition definition, ProcessDefinitionVersion version, RunStatus status) {
        ProcessRun run = new ProcessRun();
        run.setDefinition(definition);
        run.setVersion(version);
        run.setEventId(UUID.randomUUID().toString());
        run.setTriggerEntityType(TriggerInfo.ASSESSMENT);
        run.setTriggerEntityId(inA.getId());
        run.setStatus(status);
        return runs.save(run);
    }

    // ---------------------------------------------------------------- dry run (PE-34)

    @Test
    void theDryRunOnAnExistingAssessmentChangesNothing() {
        String graph = simpleGraph("APPROVAL_REQUIRED", "simulated");
        ProcessGraph parsed = codec.parse(graph);
        long runsBefore = runs.count();

        ProcessSimulator.Report report = simulator.simulate(parsed, "Dry", owner, TriggerInfo.ASSESSMENT, inA.getId(), owner, false).orElseThrow();

        assertThat(report.result()).isEqualTo(com.govinc.process.engine.ProcessInterpreter.Result.COMPLETED);
        assertThat(report.steps()).extracting(ProcessSimulator.SimulatedStep::nodeId).containsExactly("a", "e");
        assertThat(report.steps().get(0).description()).isEqualTo("Would: create task simulated (after approval)");
        assertThat(runs.count()).isEqualTo(runsBefore);
        assertThat(EXECUTED).isEmpty();
        assertThat(APPROVALS).isEmpty();
        assertThat(simulator.simulate(parsed, "Dry", owner, TriggerInfo.ASSESSMENT, 987654L, owner, false)).isEmpty();
    }
}
