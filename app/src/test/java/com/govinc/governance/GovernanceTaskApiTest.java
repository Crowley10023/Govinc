package com.govinc.governance;

import com.govinc.process.event.GovernanceTaskStatusChangedEvent;
import com.govinc.process.event.StatusChangeOrigin;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CR-008 point 8: {@code PUT /api/tasks/{id}/status} - the task status change of the landing page. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_task_api;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@RecordApplicationEvents
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GovernanceTaskApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private GovernanceTaskRepository taskRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ApplicationEvents events;

    private User owner;
    private User stranger;

    private static RequestPostProcessor admin() { return user("ta-admin").roles("ADMIN"); }
    private static RequestPostProcessor ism() { return user("ta-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor ownerLogin() { return user("ta-owner").roles("ASSESSOR"); }
    private static RequestPostProcessor strangerLogin() { return user("ta-stranger").roles("ASSESSOR"); }

    @BeforeAll
    void setUp() {
        saveUser("ta-admin", Role.ADMIN);
        saveUser("ta-ism", Role.INFORMATION_SECURITY_MANAGER);
        owner = saveUser("ta-owner", Role.ASSESSOR);
        stranger = saveUser("ta-stranger", Role.ASSESSOR);
    }

    private User saveUser(String name, Role role) {
        User user = new User(name, name, name + "@local");
        user.setRole(role);
        return userRepository.save(user);
    }

    private Long newTask(TaskStatus status, User assignee) {
        GovernanceTask task = new GovernanceTask();
        task.setTitle("Task");
        task.setStatus(status);
        task.setAssignedUser(assignee);
        return taskRepository.save(task).getId();
    }

    private TaskStatus statusOf(Long id) {
        return taskRepository.findById(id).orElseThrow().getStatus();
    }

    private ResultActions change(Long id, RequestPostProcessor login, String body) throws Exception {
        return mockMvc.perform(put("/api/tasks/{id}/status", id).with(login).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions change(Long id, RequestPostProcessor login, TaskStatus target) throws Exception {
        return change(id, login, "{\"status\":\"" + target.name() + "\"}");
    }

    @ParameterizedTest
    @EnumSource(TaskStatus.class)
    void assignedUserMayChangeToEveryStatusFromEveryStatusAndGetsTheStoredStatus(TaskStatus target) throws Exception {
        for (TaskStatus from : TaskStatus.values()) {
            Long id = newTask(from, owner);
            change(id, ownerLogin(), target).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(target.name()))
                    .andExpect(jsonPath("$.id").value(id));
            assertThat(statusOf(id)).isEqualTo(target);
        }
    }

    @Test
    void anotherUserGetsForbiddenAndTheTaskIsUntouched() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, owner);
        change(id, strangerLogin(), TaskStatus.DONE).andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("forbidden"));
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IDENTIFIED);
    }

    @Test
    void aTaskWithoutAssigneeIsForbiddenForAssessors() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, null);
        change(id, ownerLogin(), TaskStatus.DONE).andExpect(status().isForbidden());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IDENTIFIED);
    }

    @Test
    void adminAndIsmMayChangeAnyTask() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, stranger);
        change(id, ism(), TaskStatus.IN_PROGRESS).andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IN_PROGRESS);
        change(id, admin(), TaskStatus.DONE).andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.DONE);
        Long unassigned = newTask(TaskStatus.IDENTIFIED, null);
        change(unassigned, ism(), TaskStatus.READY_FOR_APPROVAL).andExpect(status().isOk());
    }

    @Test
    void unknownTaskIs404WithJsonBody() throws Exception {
        change(987654L, ism(), TaskStatus.DONE).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));
        mockMvc.perform(put("/api/tasks/{id}/status", "abc").with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidStatusIs400AndNeverAnErrorPage() throws Exception {
        Long id = newTask(TaskStatus.IN_PROGRESS, owner);
        for (String body : new String[] {"{\"status\":\"NOPE\"}", "{\"status\":\"done\"}", "{\"status\":\"\"}", "{\"status\":null}",
                "{\"status\":5}", "{}", "{\"state\":\"DONE\"}", "not json", "[]", ""}) {
            change(id, ownerLogin(), body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_status"));
        }
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void aRequestWithoutCsrfTokenIsRejected() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, owner);
        mockMvc.perform(put("/api/tasks/{id}/status", id).with(ownerLogin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isForbidden());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IDENTIFIED);
    }

    @Test
    void anonymousRequestsDoNotChangeTheTask() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, owner);
        int httpStatus = mockMvc.perform(put("/api/tasks/{id}/status", id).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}")).andReturn().getResponse().getStatus();
        assertThat(httpStatus).isNotEqualTo(200);
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IDENTIFIED);
    }

    @Test
    void theStatusChangeEventReachesThePublisherLikeOnTheTaskPage() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, owner);
        events.clear();
        change(id, ownerLogin(), TaskStatus.READY_FOR_APPROVAL).andExpect(status().isOk());
        GovernanceTaskStatusChangedEvent event = events.stream(GovernanceTaskStatusChangedEvent.class)
                .filter(e -> id.equals(e.taskId())).findFirst().orElseThrow();
        assertThat(event.from()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(event.to()).isEqualTo(TaskStatus.READY_FOR_APPROVAL);
        assertThat(event.origin()).isEqualTo(StatusChangeOrigin.UI);
        assertThat(event.actorId()).isEqualTo(owner.getId());

        events.clear();
        change(id, ownerLogin(), TaskStatus.READY_FOR_APPROVAL).andExpect(status().isOk());
        assertThat(events.stream(GovernanceTaskStatusChangedEvent.class).filter(e -> id.equals(e.taskId()))).isEmpty();
    }

    @Test
    void theGovernanceEndpointStaysRestrictedToAdminAndIsm() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED, owner);
        mockMvc.perform(put("/governance/tasks/{id}/status", id).with(ownerLogin()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isForbidden());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IDENTIFIED);
    }
}
