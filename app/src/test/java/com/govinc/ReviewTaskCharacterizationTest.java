package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentStatusTransitionService;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.TaskStatus;
import com.govinc.process.ProcessFeatureService;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.graph.TriggerEvent;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.service.EmailService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

/**
 * CR-006 PE-03, adapted by CR-007 C7-31: the task for the creator of an assessment that moves to REVIEW (assigned to
 * and created by the creator, linked to the assessment, title cut to 255 characters, mail only for an opted-in creator
 * with an address, sent from the creator's address) is now produced by the seeded process "Assessment ready for review"
 * through the {@code CREATE_TASK} action instead of {@code GovernanceTaskService.createAssessmentReviewTask}. The runs are
 * executed synchronously through the engine here; the asynchronous path from the status transition is covered at the
 * end. New: no creator = SKIPPED step, task texts in the assignee's language, deactivated process / kill switch = no
 * task.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_review_task;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReviewTaskCharacterizationTest {

    @MockBean private EmailService emailService;

    @Autowired private ApplicationContext context;
    @Autowired private ProcessEngine engine;
    @Autowired private ProcessDefinitionService definitionService;
    @Autowired private ProcessFeatureService feature;
    @Autowired private ProcessRunRepository runs;
    @Autowired private AssessmentRepository assessments;
    @Autowired private AssessmentStatusTransitionService transitions;
    @Autowired private UserRepository users;
    @Autowired private PlatformTransactionManager transactionManager;

    private User admin;
    private ProcessDefinition definition;
    private int counter;

    @BeforeAll
    void setUp() {
        admin = users.save(user("rt-admin", "rt-admin@example.com", Role.ADMIN));
        definition = ReviewProcessTestSupport.activateSeededProcess(context, admin.getId());
    }

    @BeforeEach
    void resetMail() {
        reset(emailService);
    }

    private static User user(String name, String email, Role role) {
        User user = new User(name, "User", email);
        user.setRole(role);
        return user;
    }

    private User creator(boolean optIn, String language) {
        User creator = user("rt-creator-" + (++counter), "rt-creator-" + counter + "@example.com", Role.ASSESSOR);
        creator.setMailForNewTasks(optIn);
        creator.setPreferredLanguage(language);
        return users.save(creator);
    }

    private Assessment assessment(String name, User creator) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            Assessment assessment = new Assessment(null, LocalDate.now(), name, AssessmentStatus.REVIEW);
            assessment.setCreatedBy(creator == null ? null : users.findById(creator.getId()).orElseThrow());
            return assessments.save(assessment);
        });
    }

    /** The REVIEW event of the assessment handled by the engine on this thread. */
    private ProcessRun handleReview(Assessment assessment) {
        engine.handle(new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, assessment.getId(),
                UUID.randomUUID().toString(), "OPEN", "REVIEW", null, null));
        return runs.findByTriggerEntityTypeAndTriggerEntityIdOrderByStartedAtDesc(TriggerInfo.ASSESSMENT, assessment.getId())
                .stream().findFirst().orElse(null);
    }

    @Test
    void reviewTaskIsAssignedToAndCreatedByTheAssessmentCreatorAndLinkedToTheAssessment() {
        User creator = creator(false, null);
        Assessment assessment = assessment("Example", creator);

        ProcessRun run = handleReview(assessment);

        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        List<GovernanceTask> tasks = ReviewProcessTestSupport.tasksOf(context, assessment.getId());
        assertThat(tasks).hasSize(1);
        GovernanceTask task = tasks.get(0);
        assertThat(task.getTitle()).isEqualTo("Assessment ready for review: Example");
        assertThat(task.getDescription()).isEqualTo("The assessment 'Example' is ready for review.");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(task.getAssignedUser().getId()).isEqualTo(creator.getId());
        assertThat(task.getCreatedBy().getId()).isEqualTo(creator.getId());
        assertThat(task.getAssessment().getId()).isEqualTo(assessment.getId());
        assertThat(ReviewProcessTestSupport.steps(context, run)).extracting(ProcessStepRun::getNodeKind)
                .containsExactly("ACTION", "END");
    }

    @Test
    void reviewTaskTitleIsTruncatedTo255Characters() {
        Assessment assessment = assessment("x".repeat(255), creator(false, null));

        handleReview(assessment);

        assertThat(ReviewProcessTestSupport.tasksOf(context, assessment.getId())).singleElement()
                .satisfies(task -> assertThat(task.getTitle()).hasSize(255).startsWith("Assessment ready for review: xxx"));
    }

    @Test
    void creatorWithoutMailAddressOrOptInIsNotNotified() throws Exception {
        User noMail = creator(true, null);
        noMail.setEmail("");
        users.save(noMail);
        handleReview(assessment("No address", noMail));
        handleReview(assessment("No opt-in", creator(false, null)));

        verify(emailService, never()).sendEmail(anyString(), anyList(), anyString(), anyString());
    }

    @Test
    void notificationSenderIsTheCreatorOfTheTask() throws Exception {
        User creator = creator(true, null);
        Assessment assessment = assessment("Mail", creator);

        handleReview(assessment);

        verify(emailService).sendEmail(eq(creator.getEmail()), eq(List.of(creator.getEmail())), eq("New task assigned"),
                contains("Assessment ready for review: Mail"));
    }

    @Test
    void taskTextsAndMailAreInTheLanguageOfTheAssignee() throws Exception {
        User creator = creator(true, "de");
        Assessment assessment = assessment("Sprache", creator);

        handleReview(assessment);

        assertThat(ReviewProcessTestSupport.tasksOf(context, assessment.getId())).singleElement().satisfies(task -> {
            assertThat(task.getTitle()).isEqualTo("Assessment bereit zur Prüfung: Sprache");
            assertThat(task.getDescription()).isEqualTo("Das Assessment „Sprache“ ist bereit zur Prüfung.");
        });
        verify(emailService).sendEmail(eq(creator.getEmail()), anyList(), eq("Neue Aufgabe zugewiesen"),
                contains("Assessment bereit zur Pr&uuml;fung: Sprache"));
    }

    @Test
    void withoutCreatorTheStepIsSkippedAndNoTaskIsCreated() {
        Assessment assessment = assessment("Orphan", null);

        ProcessRun run = handleReview(assessment);

        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(ReviewProcessTestSupport.tasksOf(context, assessment.getId())).isEmpty();
        assertThat(ReviewProcessTestSupport.steps(context, run)).filteredOn(step -> "ACTION".equals(step.getNodeKind()))
                .singleElement().satisfies(step -> {
                    assertThat(step.getStatus()).isEqualTo(RunStatus.SKIPPED);
                    assertThat(step.getOutput()).contains("No creator");
                });
    }

    @Test
    void aDeactivatedProcessOrTheKillSwitchCreatesNoTask() {
        definitionService.deactivate(definition.getId(), admin);
        try {
            Assessment assessment = assessment("Off", creator(false, null));
            assertThat(handleReview(assessment)).isNull();
            assertThat(ReviewProcessTestSupport.tasksOf(context, assessment.getId())).isEmpty();
        } finally {
            definitionService.startDraft(definition.getId(), admin);
            definitionService.activate(definition.getId(), admin);
        }

        feature.setKillSwitch(true);
        try {
            Assessment assessment = assessment("Killed", creator(false, null));
            assertThat(handleReview(assessment)).isNull();
            assertThat(ReviewProcessTestSupport.tasksOf(context, assessment.getId())).isEmpty();
        } finally {
            feature.setKillSwitch(false);
        }
    }

    @Test
    void movingToReviewCreatesTheTaskOnlyThroughTheProcess() {
        User creator = creator(false, null);
        Assessment assessment = new TransactionTemplate(transactionManager).execute(status -> {
            Assessment open = new Assessment(null, LocalDate.now(), "Transition", AssessmentStatus.OPEN);
            open.setCreatedBy(users.findById(creator.getId()).orElseThrow());
            return assessments.save(open);
        });

        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                transitions.moveToReview(assessments.findById(assessment.getId()).orElseThrow(),
                        AssessmentStatusTransitionService.Context.ui(admin)));

        ProcessRun run = ReviewProcessTestSupport.awaitFinishedRun(context, assessment.getId());
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.getDefinition().getId()).isEqualTo(definition.getId());
        assertThat(ReviewProcessTestSupport.tasksOf(context, assessment.getId())).hasSize(1);
        assertThat(definitionService.find(definition.getId()).getState()).isEqualTo(ProcessState.ACTIVE);
    }
}
