package com.govinc;

import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.TaskStatus;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * CR-006 PE-05: characterization of every path that changes {@code GovernanceTask.status} today:
 * {@code PUT /governance/tasks/{id}/status} (-> {@code GovernanceTaskService.updateStatus}) and the {@code status}
 * field of {@code PUT /governance/tasks/{id}}. Documents that there is no transition rule and no per-task permission.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_tasks;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GovernanceTaskStatusCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private GovernanceTaskRepository taskRepository;
    @Autowired private UserRepository userRepository;

    private static RequestPostProcessor admin() { return user("gt-admin").roles("ADMIN"); }
    private static RequestPostProcessor ism() { return user("gt-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor assessor() { return user("gt-assessor").roles("ASSESSOR"); }

    @BeforeAll
    void setUp() {
        for (Object[] u : new Object[][] {{"gt-admin", Role.ADMIN}, {"gt-ism", Role.INFORMATION_SECURITY_MANAGER}, {"gt-assessor", Role.ASSESSOR}}) {
            User user = new User((String) u[0], (String) u[0], u[0] + "@local");
            user.setRole((Role) u[1]);
            userRepository.save(user);
        }
    }

    private Long newTask(TaskStatus status) {
        GovernanceTask task = new GovernanceTask();
        task.setTitle("Task");
        task.setStatus(status);
        return taskRepository.save(task).getId();
    }

    private TaskStatus statusOf(Long id) {
        return taskRepository.findById(id).orElseThrow().getStatus();
    }

    @ParameterizedTest
    @EnumSource(TaskStatus.class)
    void statusEndpointAcceptsEveryTargetFromEverySourceStatus(TaskStatus target) throws Exception {
        for (TaskStatus from : TaskStatus.values()) {
            Long id = newTask(from);
            mockMvc.perform(put("/governance/tasks/{id}/status", id).with(ism()).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + target.name() + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("updated"));
            assertThat(statusOf(id)).isEqualTo(target);
        }
    }

    @Test
    void statusEndpointIsAvailableToAdminAndIsmOnly() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED);
        mockMvc.perform(put("/governance/tasks/{id}/status", id).with(admin()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.DONE);
        mockMvc.perform(put("/governance/tasks/{id}/status", id).with(assessor()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isForbidden());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void statusEndpointForUnknownTaskIsASilentNoOp() throws Exception {
        mockMvc.perform(put("/governance/tasks/{id}/status", 987654L).with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("updated"));
    }

    @Test
    void statusEndpointRejectsUnknownStatusValuesWithoutChangingTheTask() throws Exception {
        Long id = newTask(TaskStatus.IN_PROGRESS);
        mockMvc.perform(put("/governance/tasks/{id}/status", id).with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"NOPE\"}"))
                // Documented as-is: the global exception handler renders the error view with HTTP 200.
                .andExpect(status().isOk()).andExpect(view().name("error"));
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void updateEndpointChangesStatusAmongOtherFields() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED);
        mockMvc.perform(put("/governance/tasks/{id}", id).with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Renamed\",\"status\":\"READY_FOR_APPROVAL\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("updated"));
        GovernanceTask task = taskRepository.findById(id).orElseThrow();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.READY_FOR_APPROVAL);
        assertThat(task.getTitle()).isEqualTo("Renamed");
    }

    @Test
    void updateEndpointWithoutStatusKeepsTheStatus() throws Exception {
        Long id = newTask(TaskStatus.IN_PROGRESS);
        mockMvc.perform(put("/governance/tasks/{id}", id).with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"changed\"}"))
                .andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void updateEndpointForUnknownTaskReturns404() throws Exception {
        mockMvc.perform(put("/governance/tasks/{id}", 987654L).with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateEndpointIsDeniedForOtherRolesAndRejectsUnknownStatus() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED);
        mockMvc.perform(put("/governance/tasks/{id}", id).with(assessor()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/governance/tasks/{id}", id).with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"NOPE\"}"))
                .andExpect(status().isOk()).andExpect(view().name("error"));
        assertThat(statusOf(id)).isEqualTo(TaskStatus.IDENTIFIED);
    }
}
