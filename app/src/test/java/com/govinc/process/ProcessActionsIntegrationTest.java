package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.entity.EmailConfiguration;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.TaskStatus;
import com.govinc.process.action.ApprovalService;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.graph.TriggerEvent;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.ProcessStepRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.service.EmailService;
import com.govinc.user.ExternalInterviewee;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static com.govinc.process.TestGraphs.action;
import static com.govinc.process.TestGraphs.edge;
import static com.govinc.process.TestGraphs.end;
import static com.govinc.process.TestGraphs.json;
import static com.govinc.process.TestGraphs.node;
import static com.govinc.process.TestGraphs.trigger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CR-006 PE-40 .. PE-46 with the real action handlers, the status services and the approval gateway: e-mail, task
 * creation, assessment and task status changes (including the loop protection of status ping-pong), execution modes,
 * approvals and tasks created before a pause.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr006_actions;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true"})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessActionsIntegrationTest {

    @MockBean private EmailService emailService;

    @Autowired private ProcessEngine engine;
    @Autowired private ApprovalService approvalService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionVersionRepository versions;
    @Autowired private ProcessRunRepository runs;
    @Autowired private ProcessStepRunRepository steps;
    @Autowired private AssessmentRepository assessments;
    @Autowired private GovernanceTaskRepository tasks;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private UserRepository users;
    @Autowired private com.govinc.user.ExternalIntervieweeRepository externals;

    private User owner;
    private User admin;
    private User interviewee;
    private User assessor;
    private SecurityCatalog catalog;

    @BeforeEach
    void setUp() {
        reset(emailService);
        definitions.findByState(ProcessState.ACTIVE).forEach(d -> {
            d.setState(ProcessState.INACTIVE);
            definitions.save(d);
        });
        versions.findByState(ProcessState.ACTIVE).forEach(v -> {
            v.setState(ProcessState.INACTIVE);
            versions.save(v);
        });
        if (owner == null) {
            owner = user("act-owner", Role.INFORMATION_SECURITY_MANAGER);
            admin = user("act-admin", Role.ADMIN);
            interviewee = user("act-interviewee", Role.ASSESSOR);
            assessor = user("act-assessor", Role.ASSESSOR);
            SecurityCatalog c = new SecurityCatalog();
            c.setName("Actions catalog");
            catalog = catalogs.save(c);
        }
    }

    // ---------------------------------------------------------------- fixtures

    private User user(String name, Role role) {
        User user = new User(name, "User", name + "@example.com");
        user.setRole(role);
        return users.save(user);
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(s -> work.get());
    }

    private Assessment assessment(String name, AssessmentStatus status) {
        return tx(() -> {
            Assessment assessment = new Assessment(catalog, LocalDate.now(), name, status);
            assessment.setCreatedBy(users.findById(assessor.getId()).orElseThrow());
            assessment.getUsers().add(users.findById(owner.getId()).orElseThrow());
            assessment.getInterviewees().add(users.findById(interviewee.getId()).orElseThrow());
            assessment.getExternalInterviewees().add(externals.findByEmailIgnoreCase("external@example.com")
                    .orElseGet(() -> externals.save(new ExternalInterviewee("external@example.com"))));
            return assessments.save(assessment);
        });
    }

    private ProcessDefinition define(String name, String graph, User activatedBy) {
        ProcessDefinition definition = new ProcessDefinition();
        definition.setName(name + " " + UUID.randomUUID());
        definition.setType(ProcessType.GENERAL);
        definition.setState(ProcessState.ACTIVE);
        definition = definitions.save(definition);
        ProcessDefinitionVersion version = new ProcessDefinitionVersion();
        version.setDefinition(definition);
        version.setGraph(graph, 1);
        version.setState(ProcessState.ACTIVE);
        version.setActivatedBy(activatedBy);
        version.setActivatedAt(LocalDateTime.now());
        versions.save(version);
        return definition;
    }

    private String simple(String triggerEvent, String to, String actionNode) {
        return json(List.of(trigger("t", triggerEvent, to), actionNode, end("e")), List.of(edge("t", "a", null), edge("a", "e", null)));
    }

    private TriggerInfo assessmentEvent(Assessment assessment, String from, String to) {
        return new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, assessment.getId(), UUID.randomUUID().toString(),
                from, to, admin.getId(), null);
    }

    private List<ProcessRun> runsOf(ProcessDefinition definition) {
        return runs.findAll().stream().filter(r -> r.getDefinition().getId().equals(definition.getId())).toList();
    }

    private ProcessRun onlyRun(ProcessDefinition definition) {
        List<ProcessRun> found = runsOf(definition);
        assertThat(found).hasSize(1);
        return runs.findById(found.get(0).getId()).orElseThrow();
    }

    private List<ProcessStepRun> stepsOf(ProcessRun run) {
        return steps.findByRunIdOrderBySequenceAsc(run.getId());
    }

    // ---------------------------------------------------------------- SEND_EMAIL (PE-40)

    @Test
    void emailGoesToEachRecipientSeparatelyWithEscapedContentAndTheOwnersAddress() throws Exception {
        Assessment assessment = assessment("Q1 <script>alert(1)</script>", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Mail", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "SEND_EMAIL", "AUTOMATIC",
                "{\"recipients\":[\"trigger.assessment.interviewees\",\"trigger.assessment.externalInterviewees\",\"ROLE:ADMIN\",\"USER:" + interviewee.getId()
                        + "\"],\"subject\":\"Review of {assessment.name}\\nBcc: attacker@evil.example\",\"body\":\"Hello {actor.name}, {assessment.name} "
                        + "is now {assessment.status} ({trigger.from} to {trigger.to}). <b>bold</b> {unknown}\"}")), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        ArgumentCaptor<List<String>> to = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailService, times(3)).sendEmail(eq("act-owner@example.com"), to.capture(), subject.capture(), body.capture());
        assertThat(to.getAllValues()).containsExactlyInAnyOrder(List.of("act-interviewee@example.com"), List.of("external@example.com"),
                List.of("act-admin@example.com"));
        assertThat(subject.getValue()).doesNotContain("\n").contains("Review of Q1 <script>").contains("Bcc: attacker@evil.example");
        assertThat(body.getValue()).contains("Hello act-admin User", "is now REVIEW (OPEN to REVIEW)")
                .contains("&lt;script&gt;alert(1)&lt;/script&gt;").contains("&lt;b&gt;bold&lt;/b&gt;").contains("{unknown}")
                .doesNotContain("<script>").doesNotContain("<b>");
        assertThat(stepsOf(run).get(0).getOutput()).contains("Sent").contains("3 recipient(s)");
    }

    @Test
    void noRecipientMeansNoMailAndIsLoggedAsSuch() throws Exception {
        Assessment assessment = assessment("No recipients", AssessmentStatus.REVIEW);
        tx(() -> {
            Assessment a = assessments.findById(assessment.getId()).orElseThrow();
            a.getInterviewees().clear();
            a.getExternalInterviewees().clear();
            return assessments.save(a);
        });
        ProcessDefinition definition = define("Nobody", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "SEND_EMAIL", "AUTOMATIC",
                "{\"recipients\":[\"trigger.assessment.interviewees\"],\"subject\":\"s\",\"body\":\"b\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        verify(emailService, never()).sendEmail(anyString(), anyList(), anyString(), anyString());
        assertThat(stepsOf(onlyRun(definition)).get(0).getOutput()).contains("No recipient");
    }

    @Test
    void aMailThatCannotBeDeliveredFailsTheStepAfterTryingEveryRecipient() throws Exception {
        Assessment assessment = assessment("Mail failure", AssessmentStatus.REVIEW);
        doThrow(new IllegalArgumentException("Recipient address 'external@example.com' is not in the allowed domain"))
                .when(emailService).sendEmail(anyString(), eq(List.of("external@example.com")), anyString(), anyString());
        ProcessDefinition definition = define("Domain", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "SEND_EMAIL", "AUTOMATIC",
                "{\"recipients\":[\"trigger.assessment.externalInterviewees\",\"trigger.assessment.interviewees\"],\"subject\":\"s\",\"body\":\"b\"}")), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getError()).contains("1 of 2 sent").contains("external@example.com").contains("allowed domain");
        verify(emailService).sendEmail(anyString(), eq(List.of("act-interviewee@example.com")), anyString(), anyString());
    }

    @Test
    void theSenderFallsBackToTheConfiguredSmtpAccount() throws Exception {
        User noMail = new User("No", "Mail", "");
        noMail.setRole(Role.INFORMATION_SECURITY_MANAGER);
        noMail = users.save(noMail);
        EmailConfiguration config = new EmailConfiguration();
        config.setSmtpUsername("smtp-account@example.com");
        when(emailService.getConfiguration()).thenReturn(config);
        Assessment assessment = assessment("Sender", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Sender", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "SEND_EMAIL", "AUTOMATIC",
                "{\"recipients\":[\"trigger.assessment.interviewees\"],\"subject\":\"s\",\"body\":\"b\"}")), noMail);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        verify(emailService).sendEmail(eq("smtp-account@example.com"), anyList(), anyString(), anyString());
    }

    // ---------------------------------------------------------------- CREATE_TASK (PE-41)

    @Test
    void aCreatedTaskIsLinkedAssignedDatedAndOwnedByTheProcessOwner() {
        Assessment assessment = assessment("Task source", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Task", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CREATE_TASK", "AUTOMATIC",
                "{\"title\":\"Rework {assessment.name}\",\"description\":\"From {process.name}\",\"assignee\":\"trigger.assessment.createdBy\","
                        + "\"dueInDays\":7,\"catalog\":\"trigger.assessment.securityCatalog\"}")), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        GovernanceTask task = tasks.findAll().stream().filter(t -> "Rework Task source".equals(t.getTitle())).findFirst().orElseThrow();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(task.getAssignedUser().getId()).isEqualTo(assessor.getId());
        assertThat(task.getCreatedBy().getId()).isEqualTo(owner.getId());
        assertThat(task.getAssessment().getId()).isEqualTo(assessment.getId());
        assertThat(task.getSecurityCatalog().getId()).isEqualTo(catalog.getId());
        assertThat(task.getDueDate()).isEqualTo(LocalDate.now().plusDays(7));
        assertThat(task.getDescription()).startsWith("From Task ");
        assertThat(stepsOf(run).get(0).getOutput()).startsWith("created task #" + task.getId());
    }

    @Test
    void aTaskTitleIsCutAt255CharactersAndLinesAreJoined() {
        Assessment assessment = assessment("Long", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Long title", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CREATE_TASK", "AUTOMATIC",
                "{\"title\":\"" + "x".repeat(250) + "\\n{assessment.name}\\nmore\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        GovernanceTask task = tasks.findAll().stream().filter(t -> t.getTitle() != null && t.getTitle().startsWith("xxxx")).findFirst().orElseThrow();
        assertThat(task.getTitle()).hasSize(255).doesNotContain("\n");
    }

    // ---------------------------------------------------------------- CHANGE_ASSESSMENT_STATUS (PE-42)

    @Test
    void aProcessChangesTheAssessmentStatusThroughTheTransitionService() {
        Assessment assessment = assessment("Status", AssessmentStatus.OPEN);
        ProcessDefinition definition = define("To review", simple("ASSESSMENT_CREATED", null, action("a", "CHANGE_ASSESSMENT_STATUS", "AUTOMATIC",
                "{\"targetStatus\":\"REVIEW\"}")), owner);
        engine.handle(new TriggerInfo(TriggerEvent.ASSESSMENT_CREATED, TriggerInfo.ASSESSMENT, assessment.getId(), UUID.randomUUID().toString(), null, null,
                owner.getId(), null));
        // the trigger event is only a vehicle here (the removed MANUAL trigger was used before, CR-007 C7-13)
        assertThat(runsOf(definition)).hasSize(1);
        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        Assessment after = assessments.findById(assessment.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(AssessmentStatus.REVIEW);
        // CR-007 C7-31: the transition no longer creates the review task itself; the seeded review process is inactive in
        // this class, so no review task exists (before: "the existing hard-coded review task still exists next to the process")
        assertThat(tasks.findAll().stream().filter(t -> t.getAssessment() != null && t.getAssessment().getId().equals(assessment.getId())
                && t.getTitle().startsWith("Assessment ready for review"))).isEmpty();
        assertThat(stepsOf(run).get(0).getOutput()).contains("from OPEN to REVIEW");
    }

    @Test
    void closingNeedsApprovalAndTheOwnersPermission() {
        Assessment assessment = assessment("Close", AssessmentStatus.REVIEW);
        ProcessDefinition automatic = define("Auto close", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CHANGE_ASSESSMENT_STATUS",
                "AUTOMATIC", "{\"targetStatus\":\"CLOSED\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        assertThat(onlyRun(automatic).getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(onlyRun(automatic).getError()).contains("always requires approval");
        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);

        definitions.findByState(ProcessState.ACTIVE).forEach(d -> {
            d.setState(ProcessState.INACTIVE);
            definitions.save(d);
        });
        versions.findByState(ProcessState.ACTIVE).forEach(v -> {
            v.setState(ProcessState.INACTIVE);
            versions.save(v);
        });
        ProcessDefinition approved = define("Approved close", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CHANGE_ASSESSMENT_STATUS",
                "APPROVAL_REQUIRED", "{\"targetStatus\":\"CLOSED\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        ProcessRun waiting = onlyRun(approved);
        assertThat(waiting.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);

        engine.approve(waiting.getId(), "a", owner);
        Assessment closed = tx(() -> {
            Assessment a = assessments.findById(assessment.getId()).orElseThrow();
            a.getClosedBy().getId();
            return a;
        });
        assertThat(onlyRun(approved).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(closed.getStatus()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(closed.getClosedBy().getId()).isEqualTo(owner.getId());
        assertThat(closed.getCloseDate()).isEqualTo(LocalDate.now());
    }

    @Test
    void anOwnerWhoMayNotDoItInTheUiCannotDoItEither() {
        // REVIEW -> COMPLETED needs the creator or an assigned manager; the admin is neither
        Assessment assessment = assessment("Not assigned", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Completed", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CHANGE_ASSESSMENT_STATUS",
                "AUTOMATIC", "{\"targetStatus\":\"COMPLETED\"}")), admin);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getError()).contains("may not change this assessment");
        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);
    }

    @Test
    void aProcessThatSwitchesAnAssessmentBackDoesNotTriggerItself() {
        Assessment assessment = assessment("Back to open", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Back", simple("ASSESSMENT_STATUS_CHANGED", null, action("a", "CHANGE_ASSESSMENT_STATUS",
                "AUTOMATIC", "{\"targetStatus\":\"OPEN\"}")), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.OPEN);
        // the status event of the process arrives through the listener and executor; the process must skip itself
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            List<ProcessRun> all = runsOf(definition);
            assertThat(all).hasSize(2);
            assertThat(all).extracting(ProcessRun::getStatus).containsExactlyInAnyOrder(RunStatus.SUCCEEDED, RunStatus.SKIPPED);
        });
        ProcessRun skipped = runsOf(definition).stream().filter(r -> r.getStatus() == RunStatus.SKIPPED).findFirst().orElseThrow();
        assertThat(skipped.getError()).contains("its own run");
        assertThat(skipped.getTriggerFrom()).isEqualTo("REVIEW");
        assertThat(skipped.getTriggerTo()).isEqualTo("OPEN");
    }

    // ---------------------------------------------------------------- CHANGE_TASK_STATUS (PE-45) and ping-pong protection

    @Test
    void aTaskProcessChangesTheLinkedAssessmentAndAnAssessmentProcessChangesATask() {
        Assessment assessment = assessment("Linked", AssessmentStatus.OPEN);
        GovernanceTask task = tx(() -> {
            GovernanceTask t = new GovernanceTask();
            t.setTitle("Linked task");
            t.setAssessment(assessments.findById(assessment.getId()).orElseThrow());
            t.setStatus(TaskStatus.DONE);
            return tasks.save(t);
        });
        ProcessDefinition taskToAssessment = define("Task to assessment", simple("GOVERNANCE_TASK_STATUS_CHANGED", "DONE", action("a",
                "CHANGE_ASSESSMENT_STATUS", "AUTOMATIC", "{\"targetStatus\":\"REVIEW\",\"assessment\":\"trigger.task.assessment\"}")), owner);
        engine.handle(new TriggerInfo(TriggerEvent.GOVERNANCE_TASK_STATUS_CHANGED, TriggerInfo.GOVERNANCE_TASK, task.getId(),
                UUID.randomUUID().toString(), "IN_PROGRESS", "DONE", owner.getId(), null));
        assertThat(onlyRun(taskToAssessment).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);

        tasks.findById(task.getId()).ifPresent(t -> {
            t.setStatus(TaskStatus.IN_PROGRESS);
            tasks.save(t);
        });
        ProcessDefinition assessmentToTask = define("Assessment to task", simple("ASSESSMENT_STATUS_CHANGED", "COMPLETED", action("a",
                "CHANGE_TASK_STATUS", "AUTOMATIC", "{\"targetStatus\":\"DONE\",\"task\":\"GOVERNANCE_TASK:" + task.getId() + "\"}")), owner);
        engine.handle(assessmentEvent(assessment, "REVIEW", "COMPLETED"));
        assertThat(onlyRun(assessmentToTask).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.DONE);
        assertThat(stepsOf(onlyRun(assessmentToTask)).get(0).getOutput()).contains("Set 1 task(s) to DONE");
    }

    @Test
    void aMissingTaskFailsTheStepVisibly() {
        Assessment assessment = assessment("Missing task", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Ghost task", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CHANGE_TASK_STATUS", "AUTOMATIC",
                "{\"targetStatus\":\"DONE\",\"task\":\"GOVERNANCE_TASK:987654\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(onlyRun(definition).getError()).contains("no longer exists");
    }

    @Test
    void statusPingPongBetweenTasksAndAssessmentsStopsAtTheChainDepth() {
        Assessment assessment = assessment("Ping pong", AssessmentStatus.REVIEW);
        GovernanceTask task = tx(() -> {
            GovernanceTask t = new GovernanceTask();
            t.setTitle("Ping pong task");
            t.setAssessment(assessments.findById(assessment.getId()).orElseThrow());
            t.setStatus(TaskStatus.IDENTIFIED);
            return tasks.save(t);
        });
        String taskRef = "GOVERNANCE_TASK:" + task.getId();
        ProcessDefinition p1 = define("P1", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CHANGE_TASK_STATUS", "AUTOMATIC",
                "{\"targetStatus\":\"DONE\",\"task\":\"" + taskRef + "\"}")), owner);
        ProcessDefinition p2 = define("P2", simple("GOVERNANCE_TASK_STATUS_CHANGED", "DONE", action("a", "CHANGE_ASSESSMENT_STATUS", "AUTOMATIC",
                "{\"targetStatus\":\"OPEN\",\"assessment\":\"trigger.task.assessment\"}")), owner);
        ProcessDefinition p3 = define("P3", simple("ASSESSMENT_STATUS_CHANGED", "OPEN", action("a", "CHANGE_TASK_STATUS", "AUTOMATIC",
                "{\"targetStatus\":\"IDENTIFIED\",\"task\":\"" + taskRef + "\"}")), owner);
        ProcessDefinition p4 = define("P4", simple("GOVERNANCE_TASK_STATUS_CHANGED", "IDENTIFIED", action("a", "CHANGE_ASSESSMENT_STATUS",
                "AUTOMATIC", "{\"targetStatus\":\"REVIEW\",\"assessment\":\"trigger.task.assessment\"}")), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        // P1 (depth 0) -> P2 (1) -> P3 (2) -> P4 (3) -> P1 again would be depth 4: blocked
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(runsOf(p4)).hasSize(1);
            assertThat(runsOf(p1)).hasSize(2);
            assertThat(runsOf(p1)).extracting(ProcessRun::getStatus).containsExactlyInAnyOrder(RunStatus.SUCCEEDED, RunStatus.SKIPPED);
        });
        assertThat(runsOf(p1).stream().filter(r -> r.getStatus() == RunStatus.SKIPPED).findFirst().orElseThrow().getError()).contains("chain depth");
        assertThat(runsOf(p2).get(0).getChainDepth()).isEqualTo(1);
        assertThat(runsOf(p3).get(0).getChainDepth()).isEqualTo(2);
        assertThat(runsOf(p4).get(0).getChainDepth()).isEqualTo(3);
        assertThat(List.of(p1, p2, p3, p4)).allSatisfy(p -> assertThat(runsOf(p).stream().filter(r -> r.getStatus() == RunStatus.SUCCEEDED)).hasSize(1));
        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);
    }

    // ---------------------------------------------------------------- approvals and execution modes (PE-43, PE-46)

    @Test
    void anApprovalCreatesATaskForTheApproverAndOnlyApproversMayDecide() {
        Assessment assessment = assessment("Approval", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Approval", json(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"),
                action("a", "CREATE_TASK", "APPROVAL_REQUIRED", "{\"title\":\"After approval\"}"), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null))).replace("\"mode\":\"APPROVAL_REQUIRED\"",
                "\"mode\":\"APPROVAL_REQUIRED\",\"approver\":\"ROLE:ADMIN\""), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(tasks.findAll().stream().filter(t -> "After approval".equals(t.getTitle()))).isEmpty();
        ProcessStepRun waiting = stepsOf(run).get(0);
        assertThat(waiting.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        GovernanceTask approvalTask = tasks.findById(waiting.getApprovalTaskId()).orElseThrow();
        assertThat(approvalTask.getTitle()).startsWith("Approval required: Approval");
        assertThat(approvalTask.getDescription()).contains("create the task \"After approval\"");
        assertThat(approvalTask.getAssignedUser().getId()).isEqualTo(admin.getId());
        assertThat(approvalTask.getStatus()).isEqualTo(TaskStatus.IDENTIFIED);

        assertThat(approvalService.canDecide(admin, run.getId(), "a")).isTrue();
        assertThat(approvalService.canDecide(owner, run.getId(), "a")).isFalse();
        assertThat(approvalService.canDecide(assessor, run.getId(), "a")).isFalse();
        assertThat(approvalService.canDecide(null, run.getId(), "a")).isFalse();

        engine.approve(run.getId(), "a", admin);

        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(tasks.findAll().stream().filter(t -> "After approval".equals(t.getTitle()))).hasSize(1);
        assertThat(tasks.findById(approvalTask.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.DONE);
        ProcessStepRun approved = stepsOf(onlyRun(definition)).get(0);
        assertThat(approved.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(approved.getActor()).contains("act-admin");
    }

    @Test
    void theApproverDefaultsToTheOwnerAndRejectionClosesTheApprovalTask() {
        Assessment assessment = assessment("Default approver", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Default approver", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CREATE_TASK",
                "APPROVAL_REQUIRED", "{\"title\":\"Never created\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        ProcessRun run = onlyRun(definition);
        ProcessStepRun waiting = stepsOf(run).get(0);
        assertThat(tasks.findById(waiting.getApprovalTaskId()).orElseThrow().getAssignedUser().getId()).isEqualTo(owner.getId());
        assertThat(approvalService.canDecide(owner, run.getId(), "a")).isTrue();

        engine.reject(run.getId(), "a", owner);

        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.ABORTED);
        assertThat(tasks.findAll().stream().filter(t -> "Never created".equals(t.getTitle()))).isEmpty();
        assertThat(tasks.findById(waiting.getApprovalTaskId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void tasksCreatedBeforeAnApprovalPauseAreStillReachableAfterwards() {
        Assessment assessment = assessment("Pause", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Pause", json(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"),
                action("create", "CREATE_TASK", "AUTOMATIC", "{\"title\":\"Created before the pause\"}"),
                node("ap", "APPROVAL", "{\"approver\":\"ROLE:ADMIN\"}"),
                action("finish", "CHANGE_TASK_STATUS", "AUTOMATIC", "{\"targetStatus\":\"DONE\",\"task\":\"run.createdTasks\"}"), end("e")),
                List.of(edge("t", "create", null), edge("create", "ap", null), edge("ap", "finish", null), edge("finish", "e", null))), owner);

        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));

        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        GovernanceTask created = tasks.findAll().stream().filter(t -> "Created before the pause".equals(t.getTitle())).findFirst().orElseThrow();
        assertThat(created.getStatus()).isEqualTo(TaskStatus.IDENTIFIED);

        engine.approve(run.getId(), "ap", admin);

        assertThat(onlyRun(definition).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(tasks.findById(created.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.DONE);
        assertThat(stepsOf(onlyRun(definition))).extracting(ProcessStepRun::getNodeId).containsExactly("create", "ap", "finish", "e");
    }

    @Test
    void anApprovalWithoutAnyApproverFailsVisibly() {
        Assessment assessment = assessment("No approver", AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Nobody approves", json(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"),
                node("ap", "APPROVAL", "{\"approver\":\"trigger.assessment.closedBy\"}"), end("e")),
                List.of(edge("t", "ap", null), edge("ap", "e", null))), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getError()).contains("No approver could be resolved");
    }

    @Test
    void automaticAndApprovalModesBehaveDifferently() {
        Assessment assessment = assessment("Modes", AssessmentStatus.REVIEW);
        ProcessDefinition automatic = define("Automatic", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CREATE_TASK", "AUTOMATIC",
                "{\"title\":\"Automatic task\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        assertThat(onlyRun(automatic).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(tasks.findAll().stream().filter(t -> "Automatic task".equals(t.getTitle()))).hasSize(1);
        assertThat(stepsOf(onlyRun(automatic))).extracting(ProcessStepRun::getApprovalTaskId).containsOnlyNulls();
    }

    // ---------------------------------------------------------------- security review: atomic decisions, kill switch

    @Autowired private com.govinc.process.ProcessFeatureService feature;

    private ProcessRun waitingRun(String title) {
        Assessment assessment = assessment("Race " + title, AssessmentStatus.REVIEW);
        ProcessDefinition definition = define("Race " + title, simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CREATE_TASK",
                "APPROVAL_REQUIRED", "{\"title\":\"" + title + "\"}")), owner);
        engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
        ProcessRun run = onlyRun(definition);
        assertThat(run.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        return run;
    }

    @Test
    void aRunCanBeDecidedExactlyOnce() throws Exception {
        ProcessRun run = waitingRun("decided once");
        engine.beginApproval(run.getId(), "a", owner);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.beginApproval(run.getId(), "a", owner)).isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.reject(run.getId(), "a", owner)).isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.cancel(run.getId(), owner)).isInstanceOf(IllegalStateException.class);
        engine.continueRun(run.getId(), "a");
        assertThat(onlyRunById(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(tasksTitled("decided once")).hasSize(1);
    }

    @Test
    void parallelApprovalsRunTheActionsOnlyOnce() throws Exception {
        ProcessRun run = waitingRun("parallel");
        int threads = 6;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger winners = new java.util.concurrent.atomic.AtomicInteger();
        java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    engine.approve(run.getId(), "a", admin);
                    winners.incrementAndGet();
                } catch (IllegalStateException expected) {
                    // lost the race
                }
                return null;
            }));
        }
        start.countDown();
        for (java.util.concurrent.Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertThat(winners.get()).isEqualTo(1);
        assertThat(tasksTitled("parallel")).hasSize(1);
        assertThat(onlyRunById(run).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void anApprovalAndARejectionCannotBothWin() throws Exception {
        ProcessRun run = waitingRun("approve or reject");
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger approved = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger rejected = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.Future<?> a = pool.submit(() -> {
            start.await();
            try { engine.approve(run.getId(), "a", admin); approved.incrementAndGet(); } catch (IllegalStateException ignored) { }
            return null;
        });
        java.util.concurrent.Future<?> r = pool.submit(() -> {
            start.await();
            try { engine.reject(run.getId(), "a", admin); rejected.incrementAndGet(); } catch (IllegalStateException ignored) { }
            return null;
        });
        start.countDown();
        a.get();
        r.get();
        pool.shutdown();
        assertThat(approved.get() + rejected.get()).isEqualTo(1);
        ProcessRun end = onlyRunById(run);
        if (approved.get() == 1) {
            assertThat(end.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
            assertThat(tasksTitled("approve or reject")).hasSize(1);
        } else {
            assertThat(end.getStatus()).isEqualTo(RunStatus.ABORTED);
            assertThat(tasksTitled("approve or reject")).isEmpty();
        }
    }

    @Test
    void theKillSwitchStopsQueuedEventsAndRunsResumedAfterAnApproval() {
        ProcessRun waiting = waitingRun("kill switch");
        feature.setKillSwitch(true);
        try {
            Assessment assessment = assessment("Queued before the switch", AssessmentStatus.REVIEW);
            ProcessDefinition definition = define("Queued", simple("ASSESSMENT_STATUS_CHANGED", "REVIEW", action("a", "CREATE_TASK", "AUTOMATIC",
                    "{\"title\":\"queued\"}")), owner);
            engine.handle(assessmentEvent(assessment, "OPEN", "REVIEW"));
            assertThat(runsOf(definition)).isEmpty();

            engine.approve(waiting.getId(), "a", owner);
            ProcessRun stopped = onlyRunById(waiting);
            assertThat(stopped.getStatus()).isEqualTo(RunStatus.ABORTED);
            assertThat(stopped.getError()).contains("switched off");
            assertThat(tasksTitled("kill switch")).isEmpty();
        } finally {
            feature.setKillSwitch(false);
        }
    }

    private ProcessRun onlyRunById(ProcessRun run) {
        return runs.findById(run.getId()).orElseThrow();
    }

    private List<GovernanceTask> tasksTitled(String title) {
        return tasks.findAll().stream().filter(t -> title.equals(t.getTitle())).toList();
    }
}
