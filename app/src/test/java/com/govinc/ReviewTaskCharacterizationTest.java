package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.GovernanceTaskService;
import com.govinc.governance.NewTaskNotification;
import com.govinc.governance.TaskStatus;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * CR-006 PE-03: characterization of the review task created when an assessment moves to REVIEW. The notification
 * opt-in and the listener's error handling are pinned by {@link PersonalSettingsAndTaskNotificationTest}.
 */
@ExtendWith(MockitoExtension.class)
class ReviewTaskCharacterizationTest {
    @Mock GovernanceTaskRepository taskRepository;
    @Mock UserRepository userRepository;
    @Mock ApplicationEventPublisher eventPublisher;
    private GovernanceTaskService taskService;

    @BeforeEach
    void setUp() {
        taskService = new GovernanceTaskService();
        ReflectionTestUtils.setField(taskService, "taskRepository", taskRepository);
        ReflectionTestUtils.setField(taskService, "userRepository", userRepository);
        ReflectionTestUtils.setField(taskService, "eventPublisher", eventPublisher);
        when(taskRepository.save(any(GovernanceTask.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static Assessment assessment(String name, User creator) {
        Assessment assessment = new Assessment();
        assessment.setId(5L);
        assessment.setName(name);
        assessment.setCreatedBy(creator);
        return assessment;
    }

    @Test
    void reviewTaskIsAssignedToAndCreatedByTheAssessmentCreatorAndLinkedToTheAssessment() {
        User creator = new User("Creator", "User", "creator@example.com");
        Assessment assessment = assessment("Example", creator);
        GovernanceTask task = taskService.createAssessmentReviewTask(assessment);
        assertThat(task.getTitle()).isEqualTo("Assessment ready for review: Example");
        assertThat(task.getDescription()).isEqualTo("The assessment 'Example' is ready for review.");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(task.getAssignedUser()).isSameAs(creator);
        assertThat(task.getCreatedBy()).isSameAs(creator);
        assertThat(task.getAssessment()).isSameAs(assessment);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void reviewTaskTitleIsTruncatedTo255Characters() {
        GovernanceTask task = taskService.createAssessmentReviewTask(assessment("x".repeat(400), new User("C", "U", "c@example.com")));
        assertThat(task.getTitle()).hasSize(255).startsWith("Assessment ready for review: xxx");
    }

    @Test
    void creatorWithoutMailAddressOrOptInIsNotNotified() {
        User noMail = new User("C", "U", "");
        noMail.setMailForNewTasks(true);
        taskService.createAssessmentReviewTask(assessment("Example", noMail));
        User noOptIn = new User("C", "U", "c@example.com");
        taskService.createAssessmentReviewTask(assessment("Example", noOptIn));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void notificationSenderIsTheCreatorOfTheTask() {
        User creator = new User("C", "U", "c@example.com");
        creator.setMailForNewTasks(true);
        taskService.createAssessmentReviewTask(assessment("Example", creator));
        verify(eventPublisher).publishEvent(new NewTaskNotification("c@example.com", "c@example.com",
                "Assessment ready for review: Example"));
    }
}
