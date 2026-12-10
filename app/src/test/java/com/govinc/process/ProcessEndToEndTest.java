package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.TaskStatus;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.govinc.process.TestGraphs.edge;
import static com.govinc.process.TestGraphs.end;
import static com.govinc.process.TestGraphs.json;
import static com.govinc.process.TestGraphs.trigger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-006 acceptance: switching an assessment to REVIEW through the UI starts exactly one run for a process of its
 * catalog and none for another catalog, a general process starts for both, a failing step never affects the status
 * change, and the kill switch stops new runs. The whole path (event, after-commit listener, executor, engine) is real.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr006_e2e;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessEndToEndTest {

    static final List<String> EXECUTED = new CopyOnWriteArrayList<>();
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
                    return "created";
                }

                @Override
                public String describe(ActionInvocation invocation) {
                    return "create task";
                }
            };
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ProcessFeatureService feature;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionVersionRepository versions;
    @Autowired private ProcessRunRepository runs;
    @Autowired private AssessmentRepository assessments;
    @Autowired private GovernanceTaskRepository tasks;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private UserRepository users;

    private User ism;
    private SecurityCatalog catalogA;
    private SecurityCatalog catalogB;

    private static RequestPostProcessor asIsm() {
        return user("e2e-ism").roles("INFORMATION_SECURITY_MANAGER");
    }

    @BeforeAll
    void setUp() {
        ism = new User("e2e-ism", "Manager", "e2e-ism@local");
        ism.setRole(Role.INFORMATION_SECURITY_MANAGER);
        ism = users.save(ism);
        catalogA = catalog("E2E A");
        catalogB = catalog("E2E B");
    }

    @BeforeEach
    void reset() {
        EXECUTED.clear();
        failure = null;
        feature.setKillSwitch(false);
        definitions.findByState(ProcessState.ACTIVE).forEach(d -> {
            d.setState(ProcessState.INACTIVE);
            definitions.save(d);
        });
        versions.findByState(ProcessState.ACTIVE).forEach(v -> {
            v.setState(ProcessState.INACTIVE);
            versions.save(v);
        });
    }

    private SecurityCatalog catalog(String name) {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName(name);
        return catalogs.save(catalog);
    }

    private Assessment assessment(SecurityCatalog catalog) {
        Assessment assessment = new Assessment(catalog, LocalDate.now(), "E2E assessment", AssessmentStatus.OPEN);
        assessment.getUsers().add(ism);
        return assessments.save(assessment);
    }

    private ProcessDefinition define(String title, ProcessType type, String event, String to, SecurityCatalog... assigned) {
        ProcessDefinition definition = new ProcessDefinition();
        definition.setName(title + " " + UUID.randomUUID());
        definition.setType(type);
        definition.setState(ProcessState.ACTIVE);
        definition.getCatalogs().addAll(List.of(assigned));
        definition = definitions.save(definition);
        ProcessDefinitionVersion version = new ProcessDefinitionVersion();
        version.setDefinition(definition);
        version.setGraph(json(List.of(trigger("t", event, to), TestGraphs.createTask("a", "AUTOMATIC", title), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null))), 1);
        version.setState(ProcessState.ACTIVE);
        version.setActivatedBy(ism);
        version.setActivatedAt(LocalDateTime.now());
        versions.save(version);
        return definition;
    }

    private void toReview(Assessment assessment) throws Exception {
        mockMvc.perform(post("/assessment/{id}/change-status", assessment.getId()).param("newStatus", "REVIEW").with(asIsm()).with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    private List<ProcessRun> runsOf(ProcessDefinition definition, Long entityId) {
        return runs.findAll().stream()
                .filter(r -> r.getDefinition().getId().equals(definition.getId()) && entityId.equals(r.getTriggerEntityId())).toList();
    }

    @Test
    void anAssessmentOfTheAssignedCatalogStartsExactlyOneRunAndOtherCatalogsNone() throws Exception {
        ProcessDefinition forA = define("catalog A", ProcessType.SECURITY_CATALOG, "ASSESSMENT_STATUS_CHANGED", "REVIEW", catalogA);
        ProcessDefinition general = define("general", ProcessType.GENERAL, "ASSESSMENT_STATUS_CHANGED", "REVIEW");
        Assessment inA = assessment(catalogA);
        Assessment inB = assessment(catalogB);

        toReview(inA);
        toReview(inB);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(runsOf(forA, inA.getId())).hasSize(1);
            assertThat(runsOf(general, inA.getId())).hasSize(1);
            assertThat(runsOf(general, inB.getId())).hasSize(1);
            assertThat(runsOf(general, inB.getId()).get(0).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
            assertThat(runsOf(forA, inA.getId()).get(0).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        });
        // the general process for B finished, so the catalog A process would have run for B by now if it matched
        assertThat(runsOf(forA, inB.getId())).isEmpty();
        assertThat(assessments.findById(inA.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(EXECUTED).containsExactlyInAnyOrder("catalog A", "general", "general");
    }

    @Test
    void aFailingStepIsVisibleInTheRunLogAndDoesNotAffectTheStatusChange() throws Exception {
        failure = new ProcessActionException("SMTP unavailable");
        ProcessDefinition general = define("failing", ProcessType.GENERAL, "ASSESSMENT_STATUS_CHANGED", "REVIEW");
        Assessment assessment = assessment(catalogA);

        toReview(assessment);

        assertThat(assessments.findById(assessment.getId()).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.REVIEW);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(runsOf(general, assessment.getId())).hasSize(1);
            assertThat(runsOf(general, assessment.getId()).get(0).getStatus()).isEqualTo(RunStatus.FAILED);
        });
        assertThat(runsOf(general, assessment.getId()).get(0).getError()).isEqualTo("SMTP unavailable");
    }

    @Test
    void theKillSwitchStopsNewRunsImmediately() throws Exception {
        ProcessDefinition general = define("kill switch", ProcessType.GENERAL, "ASSESSMENT_STATUS_CHANGED", "REVIEW");
        Assessment stopped = assessment(null);
        feature.setKillSwitch(true);
        toReview(stopped);
        // the listener decides in the request thread: nothing is queued, so there is nothing to wait for
        assertThat(runsOf(general, stopped.getId())).isEmpty();

        feature.setKillSwitch(false);
        Assessment running = assessment(null);
        toReview(running);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(runsOf(general, running.getId())).hasSize(1));
        assertThat(runsOf(general, stopped.getId())).isEmpty();
    }

    @Test
    void aTaskStatusChangeStartsATaskProcess() throws Exception {
        ProcessDefinition forTasks = define("task done", ProcessType.GENERAL, "GOVERNANCE_TASK_STATUS_CHANGED", "DONE");
        GovernanceTask task = new GovernanceTask();
        task.setTitle("E2E task");
        task = tasks.save(task);
        Long taskId = task.getId();

        mockMvc.perform(put("/governance/tasks/{id}/status", taskId).with(asIsm()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"IN_PROGRESS\"}")).andExpect(status().isOk());
        mockMvc.perform(put("/governance/tasks/{id}/status", taskId).with(asIsm()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DONE\"}")).andExpect(status().isOk());

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(runsOf(forTasks, taskId)).hasSize(1));
        ProcessRun run = runsOf(forTasks, taskId).get(0);
        assertThat(run.getTriggerEvent()).isEqualTo("GOVERNANCE_TASK_STATUS_CHANGED");
        assertThat(run.getTriggerFrom()).isEqualTo("IN_PROGRESS");
        assertThat(run.getTriggerTo()).isEqualTo("DONE");
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(runs.findById(run.getId()).orElseThrow().getStatus()).isEqualTo(RunStatus.SUCCEEDED));
        assertThat(tasks.findById(taskId).orElseThrow().getStatus()).isEqualTo(TaskStatus.DONE);
    }
}
