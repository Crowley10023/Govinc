package com.govinc.governance;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 8: characterization of the "My tasks" card of the landing page before its rows get a status control:
 * which tasks are listed, their order, where the title leads to, the status label and the count badge.
 * The assertions deliberately do not depend on the row's element structure.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_landing_tasks;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LandingTaskListCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private GovernanceTaskRepository taskRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AssessmentRepository assessmentRepository;

    private Long assessmentId;

    @BeforeAll
    void setUp() {
        User owner = saveUser("lt-owner", Role.ASSESSOR);
        User other = saveUser("lt-other", Role.ASSESSOR);
        saveUser("lt-empty", Role.ASSESSOR);
        assessmentId = assessmentRepository.save(new Assessment(null, LocalDate.now(), "Landing task assessment", AssessmentStatus.OPEN)).getId();

        task("Later task", owner, TaskStatus.IN_PROGRESS, LocalDate.now().plusDays(10), null);
        task("Overdue task", owner, TaskStatus.READY_FOR_APPROVAL, LocalDate.now().minusDays(3), assessmentId);
        task("Undated task", owner, TaskStatus.IDENTIFIED, null, null);
        task("Finished task", owner, TaskStatus.DONE, null, null);
        task("Foreign task", other, TaskStatus.IDENTIFIED, null, null);
    }

    private User saveUser(String name, Role role) {
        User user = new User(name, name, name + "@local");
        user.setRole(role);
        return userRepository.save(user);
    }

    private void task(String title, User assignee, TaskStatus status, LocalDate due, Long assessment) {
        GovernanceTask task = new GovernanceTask();
        task.setTitle(title);
        task.setAssignedUser(assignee);
        task.setStatus(status);
        task.setDueDate(due);
        if (assessment != null) task.setAssessment(assessmentRepository.findById(assessment).orElseThrow());
        taskRepository.save(task);
    }

    private String landing(String username) throws Exception {
        return mockMvc.perform(get("/").header("Accept-Language", "en").with(user(username).roles("ASSESSOR")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static String tasksCard(String html) {
        int start = html.indexOf("id=\"gxTasksTitle\"");
        assertThat(start).isPositive();
        int end = html.indexOf("</section>", start);
        return html.substring(start, end);
    }

    @Test
    void listsOnlyTheOpenTasksOfTheCurrentUserSortedByDueDateUndatedLast() throws Exception {
        String card = tasksCard(landing("lt-owner"));
        assertThat(card).contains("Later task", "Overdue task", "Undated task");
        assertThat(card).doesNotContain("Finished task").doesNotContain("Foreign task");
        assertThat(card.indexOf("Overdue task")).isLessThan(card.indexOf("Later task"));
        assertThat(card.indexOf("Later task")).isLessThan(card.indexOf("Undated task"));
    }

    @Test
    void theCountBadgeShowsTheNumberOfOpenTasks() throws Exception {
        assertThat(tasksCard(landing("lt-owner"))).containsPattern("gx-badge--plain\"[^>]*>3<");
    }

    @Test
    void theTitleLinksToTheAssessmentOrTheTaskPage() throws Exception {
        String card = tasksCard(landing("lt-owner"));
        assertThat(card).containsPattern(Pattern.compile("<a[^>]*href=\"/assessment/" + assessmentId + "\"[^>]*>(?:(?!</a>).)*Overdue task", Pattern.DOTALL));
        assertThat(card).containsPattern(Pattern.compile("<a[^>]*href=\"/governance/tasks\"[^>]*>(?:(?!</a>).)*Later task", Pattern.DOTALL));
    }

    @Test
    void showsTheStatusLabelOfEachOpenTaskAndTheDueState() throws Exception {
        String card = tasksCard(landing("lt-owner"));
        assertThat(card).contains("In progress", "Ready for approval", "Identified", "Due ");
    }

    @Test
    void userWithoutOpenTasksSeesTheEmptyState() throws Exception {
        String card = tasksCard(landing("lt-empty"));
        assertThat(card).contains("You are all caught up").doesNotContain("Later task");
        assertThat(card).containsPattern("gx-badge--plain\"[^>]*>0<");
    }
}
