package com.govinc.process;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.process.definition.graph.TriggerEvent;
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
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.govinc.process.TestGraphs.action;
import static com.govinc.process.TestGraphs.edge;
import static com.govinc.process.TestGraphs.end;
import static com.govinc.process.TestGraphs.json;
import static com.govinc.process.TestGraphs.node;
import static com.govinc.process.TestGraphs.trigger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CR-006 PE-50 / PE-51 / PE-52: the REST API of the process editor - authorization, definitions, lookups and runs. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr006_api;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true", "app.process.max-runs-per-entity-hour=3"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessApiTest {

    private static final String BASE = "/api/process-definitions";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private ProcessFeatureService feature;
    @Autowired private ProcessEngine engine;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionVersionRepository versions;
    @Autowired private ProcessRunRepository runs;
    @Autowired private GovernanceTaskRepository tasks;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private UserRepository users;

    private User ism;
    private User admin;
    private SecurityCatalog catalogA;
    private SecurityCatalog catalogB;
    private Assessment inA;
    private Assessment inB;

    private static RequestPostProcessor asAdmin() { return user("api-admin").roles("ADMIN"); }
    private static RequestPostProcessor asIsm() { return user("api-ism").roles("INFORMATION_SECURITY_MANAGER"); }

    @BeforeAll
    void setUpData() {
        ism = newUser("api-ism", Role.INFORMATION_SECURITY_MANAGER);
        admin = newUser("api-admin", Role.ADMIN);
        newUser("api-assessor", Role.ASSESSOR);
        newUser("api-delegate", Role.ASSESSMENT_DELEGATE);
        newUser("api-leader", Role.ORGANISATION_TEAM_LEADER);
        catalogA = newCatalog("API Catalog A");
        catalogB = newCatalog("API Catalog B");
        inA = newAssessment(catalogA);
        inB = newAssessment(catalogB);
    }

    @BeforeEach
    void reset() {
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

    // ---------------------------------------------------------------- fixtures and helpers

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
        Assessment assessment = new Assessment(catalog, LocalDate.now(), "API assessment", AssessmentStatus.OPEN);
        assessment.getUsers().add(ism);
        return assessments.save(assessment);
    }

    private static MockHttpServletRequestBuilder asJson(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(request).andExpect(status().is(expectedStatus)).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? null : mapper.readTree(content);
    }

    private JsonNode createProcess(String type, String catalogIds) throws Exception {
        return call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"Process " + UUID.randomUUID() + "\",\"description\":\"d\",\"type\":\""
                + type + "\",\"catalogIds\":" + catalogIds + "}"), 201);
    }

    private String simpleGraph(String event, String to, String mode, String title) {
        return json(List.of(trigger("t", event, to), action("a", "CREATE_TASK", mode, "{\"title\":\"" + title + "\"}"), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null)));
    }

    private JsonNode saveGraph(long id, String graph, int expectedStatus) throws Exception {
        return call(put(BASE + "/{id}/graph", id).with(asIsm()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(graph), expectedStatus);
    }

    // ---------------------------------------------------------------- authorization (S9)

    @Test
    void onlyAdminAndIsmMayUseTheApi() throws Exception {
        for (String endpoint : List.of(BASE, "/api/process-runs", "/api/process-lookups/meta", "/api/process-lookups/entities?type=USER")) {
            mockMvc.perform(get(endpoint).with(asAdmin())).andExpect(status().isOk());
            mockMvc.perform(get(endpoint).with(asIsm())).andExpect(status().isOk());
            for (String role : List.of("ASSESSOR", "ASSESSMENT_DELEGATE", "ORGANISATION_TEAM_LEADER")) {
                mockMvc.perform(get(endpoint).with(user("api-" + role.toLowerCase()).roles(role))).andExpect(status().isForbidden());
            }
            mockMvc.perform(get(endpoint)).andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(302, 401, 403));
        }
        for (String role : List.of("ASSESSOR", "ASSESSMENT_DELEGATE", "ORGANISATION_TEAM_LEADER")) {
            mockMvc.perform(asJson(post(BASE).with(user("api-x").roles(role)).with(csrf()), "{\"name\":\"x\",\"type\":\"GENERAL\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(definitions.findAll().stream().filter(d -> "x".equals(d.getName()))).isEmpty();
    }

    @Test
    void mutationsRequireACsrfToken() throws Exception {
        mockMvc.perform(asJson(post(BASE).with(asIsm()), "{\"name\":\"no csrf\",\"type\":\"GENERAL\"}")).andExpect(status().isForbidden());
        JsonNode created = createProcess("GENERAL", "[]");
        long id = created.get("id").asLong();
        mockMvc.perform(put(BASE + "/{id}/graph", id).with(asIsm()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/{id}/activate", id).with(asIsm())).andExpect(status().isForbidden());
        mockMvc.perform(delete(BASE + "/{id}", id).with(asIsm())).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- definitions (PE-50)

    @Test
    void createReadUpdateAndDeleteADefinition() throws Exception {
        JsonNode created = createProcess("SECURITY_CATALOG", "[" + catalogA.getId() + "]");
        long id = created.get("id").asLong();
        assertThat(created.get("state").asText()).isEqualTo("DRAFT");
        assertThat(created.get("type").asText()).isEqualTo("SECURITY_CATALOG");
        assertThat(created.get("catalogs")).hasSize(1);
        assertThat(created.get("versions")).hasSize(1);
        assertThat(created.get("working").get("editable").asBoolean()).isTrue();
        assertThat(created.get("working").get("graph").get("nodes")).isEmpty();

        JsonNode updated = call(asJson(put(BASE + "/{id}", id).with(asIsm()).with(csrf()),
                "{\"name\":\"Renamed " + id + "\",\"description\":\"new\",\"catalogIds\":[" + catalogB.getId() + "]}"), 200);
        assertThat(updated.get("name").asText()).isEqualTo("Renamed " + id);
        assertThat(updated.get("catalogs").get(0).get("id").asLong()).isEqualTo(catalogB.getId());

        JsonNode list = call(get(BASE).with(asIsm()), 200);
        assertThat(list.findValuesAsText("name")).contains("Renamed " + id);
        assertThat(call(get(BASE + "/{id}", id).with(asIsm()), 200).get("description").asText()).isEqualTo("new");

        mockMvc.perform(delete(BASE + "/{id}", id).with(asIsm()).with(csrf())).andExpect(status().isNoContent());
        mockMvc.perform(get(BASE + "/{id}", id).with(asIsm())).andExpect(status().isNotFound());
        assertThat(versions.findByDefinitionIdOrderByVersionNumberDesc(id)).isEmpty();
    }

    @Test
    void inputIsValidatedWithLocalisedErrors() throws Exception {
        JsonNode blank = call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"  \",\"type\":\"GENERAL\"}"), 400);
        assertThat(blank.get("key").asText()).isEqualTo("process.error.nameRequired");
        assertThat(blank.get("message").asText()).isNotBlank().isNotEqualTo("process.error.nameRequired");
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"x\"}"), 400).get("key").asText()).isEqualTo("process.error.typeRequired");
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"x\",\"type\":\"BOGUS\"}"), 400).get("key").asText())
                .isEqualTo("process.error.typeRequired");
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"" + "n".repeat(201) + "\",\"type\":\"GENERAL\"}"), 400).get("key").asText())
                .isEqualTo("process.error.nameTooLong");
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"c\",\"type\":\"SECURITY_CATALOG\",\"catalogIds\":[]}"), 400)
                .get("key").asText()).isEqualTo("process.error.catalogsRequired");
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"c\",\"type\":\"SECURITY_CATALOG\",\"catalogIds\":[987654]}"), 400)
                .get("key").asText()).isEqualTo("process.error.catalogMissing");
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"g\",\"type\":\"GENERAL\",\"catalogIds\":[" + catalogA.getId() + "]}"), 400)
                .get("key").asText()).isEqualTo("process.error.catalogsNotAllowed");

        String name = "Unique " + UUID.randomUUID();
        call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"" + name + "\",\"type\":\"GENERAL\"}"), 201);
        assertThat(call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"" + name.toUpperCase() + "\",\"type\":\"GENERAL\"}"), 409)
                .get("key").asText()).isEqualTo("process.error.nameTaken");
        call(asJson(post(BASE).with(asIsm()).with(csrf()), "{\"name\":\"" + name + "\",\"type\":\"SECURITY_CATALOG\",\"catalogIds\":[" + catalogA.getId() + "]}"), 201);
        mockMvc.perform(get(BASE + "/{id}", 987654L).with(asIsm())).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- graph, validation, activation

    @Test
    void theGraphIsStoredInTheDraftAndTheServerChecksItsFormatAndSize() throws Exception {
        long id = createProcess("GENERAL", "[]").get("id").asLong();

        assertThat(saveGraph(id, "{not json", 400).get("key").asText()).isEqualTo("process.validation.graphMalformed");
        assertThat(saveGraph(id, "{\"schemaVersion\":1,\"nodes\":[],\"edges\":[],\"script\":\"x\"}", 400).get("key").asText())
                .isEqualTo("process.validation.graphMalformed");
        assertThat(saveGraph(id, "{\"schemaVersion\":7,\"nodes\":[],\"edges\":[]}", 400).get("key").asText()).isEqualTo("process.validation.graphSchemaVersion");
        assertThat(saveGraph(id, "{\"schemaVersion\":1,\"nodes\":[],\"edges\":[],\"pad\":\"" + "x".repeat(200_001) + "\"}", 400).get("key").asText())
                .isEqualTo("process.validation.graphTooLarge");

        JsonNode saved = saveGraph(id, simpleGraph("ASSESSMENT_STATUS_CHANGED", "REVIEW", "AUTOMATIC", "Saved"), 200);
        assertThat(saved.get("working").get("graph").get("nodes")).hasSize(3);
        assertThat(saved.get("issues")).isEmpty();

        // an incomplete graph can be saved; the findings are returned for the markers
        JsonNode incomplete = saveGraph(id, json(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"), end("e")), List.of()), 200);
        assertThat(incomplete.get("issues")).isNotEmpty();
        assertThat(incomplete.get("issues").findValuesAsText("key")).contains("process.validation.triggerOutgoing", "process.validation.unreachable");
        assertThat(incomplete.get("issues").get(0).get("message").asText()).isNotBlank();
    }

    @Test
    void invalidProcessesCannotBeActivatedAndValidProcessesGoThroughTheirLifeCycle() throws Exception {
        long id = createProcess("SECURITY_CATALOG", "[" + catalogA.getId() + "]").get("id").asLong();
        JsonNode rejected = call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 422);
        assertThat(rejected.get("issues")).isNotEmpty();
        assertThat(rejected.get("key").asText()).isEqualTo("process.error.activateInvalid");
        assertThat(call(post(BASE + "/{id}/validate", id).with(asIsm()).with(csrf()), 200).get("valid").asBoolean()).isFalse();

        saveGraph(id, simpleGraph("ASSESSMENT_STATUS_CHANGED", "REVIEW", "AUTOMATIC", "First"), 200);
        assertThat(call(post(BASE + "/{id}/validate", id).with(asIsm()).with(csrf()), 200).get("valid").asBoolean()).isTrue();

        JsonNode active = call(post(BASE + "/{id}/activate", id).with(asAdmin()).with(csrf()), 200);
        assertThat(active.get("state").asText()).isEqualTo("ACTIVE");
        assertThat(active.get("versions").get(0).get("state").asText()).isEqualTo("ACTIVE");
        assertThat(active.get("versions").get(0).get("activatedBy").asText()).contains("api-admin");
        assertThat(active.get("working").get("editable").asBoolean()).isFalse();
        assertThat(call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 409).get("key").asText()).isEqualTo("process.error.noDraft");
        assertThat(call(asJson(put(BASE + "/{id}", id).with(asIsm()).with(csrf()), "{\"name\":\"Keep " + id + "\",\"catalogIds\":[" + catalogB.getId() + "]}"), 409)
                .get("key").asText()).isEqualTo("process.error.catalogsLocked");
        assertThat(call(delete(BASE + "/{id}", id).with(asIsm()).with(csrf()), 409).get("key").asText()).isEqualTo("process.error.deleteActive");

        // editing an active process creates version 2 as a draft while version 1 stays active
        JsonNode draft = saveGraph(id, simpleGraph("ASSESSMENT_STATUS_CHANGED", "REVIEW", "AUTOMATIC", "Second"), 200);
        assertThat(draft.get("versions")).hasSize(2);
        assertThat(draft.get("versions").get(0).get("versionNumber").asInt()).isEqualTo(2);
        assertThat(draft.get("versions").get(0).get("state").asText()).isEqualTo("DRAFT");
        assertThat(draft.get("versions").get(1).get("state").asText()).isEqualTo("ACTIVE");
        assertThat(draft.get("state").asText()).isEqualTo("ACTIVE");

        JsonNode second = call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 200);
        assertThat(second.get("versions").get(0).get("state").asText()).isEqualTo("ACTIVE");
        assertThat(second.get("versions").get(1).get("state").asText()).isEqualTo("INACTIVE");

        JsonNode inactive = call(post(BASE + "/{id}/deactivate", id).with(asIsm()).with(csrf()), 200);
        assertThat(inactive.get("state").asText()).isEqualTo("INACTIVE");
        assertThat(call(post(BASE + "/{id}/deactivate", id).with(asIsm()).with(csrf()), 409).get("key").asText()).isEqualTo("process.error.notActive");

        // an inactive process is reactivated through a new draft that starts as a copy
        JsonNode copied = call(post(BASE + "/{id}/draft", id).with(asIsm()).with(csrf()), 200);
        assertThat(copied.get("versions").get(0).get("versionNumber").asInt()).isEqualTo(3);
        assertThat(copied.get("working").get("graph").get("nodes")).hasSize(3);
        assertThat(call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 200).get("state").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void aProcessThatRanKeepsItsRunLogAndCannotBeDeleted() throws Exception {
        long id = createProcess("GENERAL", "[]").get("id").asLong();
        saveGraph(id, simpleGraph("ASSESSMENT_STATUS_CHANGED", "REVIEW", "AUTOMATIC", "Ran"), 200);
        call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 200);
        engine.handle(new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, inA.getId(), UUID.randomUUID().toString(),
                "OPEN", "REVIEW", ism.getId(), null));
        call(post(BASE + "/{id}/deactivate", id).with(asIsm()).with(csrf()), 200);
        assertThat(call(delete(BASE + "/{id}", id).with(asIsm()).with(csrf()), 409).get("key").asText()).isEqualTo("process.error.hasRuns");
        JsonNode summary = call(get(BASE).with(asIsm()), 200);
        JsonNode entry = null;
        for (JsonNode node : summary) {
            if (node.get("id").asLong() == id) entry = node;
        }
        assertThat(entry).isNotNull();
        assertThat(entry.get("lastRun").get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(entry.get("activeVersion").isNull()).isTrue();
        assertThat(entry.get("latestVersion").asInt()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- dry run and manual run

    @Test
    void theDryRunSimulatesWithoutSideEffects() throws Exception {
        long id = createProcess("GENERAL", "[]").get("id").asLong();
        saveGraph(id, simpleGraph("MANUAL", null, "APPROVAL_REQUIRED", "Simulated"), 200);
        long tasksBefore = tasks.count();
        long runsBefore = runs.count();

        JsonNode report = call(asJson(post(BASE + "/{id}/dry-run", id).with(asIsm()).with(csrf()),
                "{\"entityType\":\"ASSESSMENT\",\"entityId\":" + inA.getId() + ",\"callAi\":false}"), 200);

        assertThat(report.get("result").asText()).isEqualTo("COMPLETED");
        assertThat(report.get("steps")).hasSize(2);
        assertThat(report.get("steps").get(0).get("description").asText()).startsWith("Would: create the task \"Simulated\"").endsWith("(after approval)");
        assertThat(tasks.count()).isEqualTo(tasksBefore);
        assertThat(runs.count()).isEqualTo(runsBefore);

        assertThat(call(asJson(post(BASE + "/{id}/dry-run", id).with(asIsm()).with(csrf()), "{\"entityType\":\"ASSESSMENT\",\"entityId\":987654}"), 404)
                .get("key").asText()).isEqualTo("process.error.entityNotFound");
        assertThat(call(asJson(post(BASE + "/{id}/dry-run", id).with(asIsm()).with(csrf()), "{\"entityType\":\"USER\",\"entityId\":1}"), 400)
                .get("key").asText()).isEqualTo("process.error.entityType");
        assertThat(call(asJson(post(BASE + "/{id}/dry-run", id).with(asIsm()).with(csrf()), "{\"entityType\":\"ASSESSMENT\"}"), 404)
                .get("key").asText()).isEqualTo("process.error.entityNotFound");
    }

    @Test
    void aManualRunStartsAnActiveProcessOnAnEntityOfItsCatalogs() throws Exception {
        long id = createProcess("SECURITY_CATALOG", "[" + catalogA.getId() + "]").get("id").asLong();
        saveGraph(id, simpleGraph("MANUAL", null, "AUTOMATIC", "Manual " + id), 200);
        String body = "{\"entityType\":\"ASSESSMENT\",\"entityId\":" + inA.getId() + "}";
        assertThat(call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), body), 409).get("key").asText()).isEqualTo("process.error.notActive");
        call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 200);

        JsonNode started = call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), body), 202);
        long runId = started.get("runId").asLong();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(runs.findById(runId).orElseThrow().getStatus()).isEqualTo(RunStatus.SUCCEEDED));
        ProcessRun run = runs.findById(runId).orElseThrow();
        assertThat(run.getTriggerEvent()).isEqualTo("MANUAL");
        assertThat(run.getTriggerActorId()).isEqualTo(ism.getId());
        assertThat(tasks.findAll().stream().filter(t -> ("Manual " + id).equals(t.getTitle()))).hasSize(1);

        assertThat(call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()),
                "{\"entityType\":\"ASSESSMENT\",\"entityId\":" + inB.getId() + "}"), 409).get("key").asText()).isEqualTo("process.error.entityCatalog");
        assertThat(call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), "{\"entityType\":\"ASSESSMENT\",\"entityId\":987654}"), 404)
                .get("key").asText()).isEqualTo("process.error.entityNotFound");

        feature.setKillSwitch(true);
        assertThat(call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), body), 409).get("key").asText()).isEqualTo("process.error.stopped");
        feature.setKillSwitch(false);

        // the per-entity rate limit (3 per hour in this test) applies to manual runs, too
        call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), body), 202);
        call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), body), 202);
        assertThat(call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()), body), 409).get("key").asText()).isEqualTo("process.error.rateLimit");
    }

    @Test
    void aProcessWithoutAManualTriggerCannotBeRunByHand() throws Exception {
        long id = createProcess("GENERAL", "[]").get("id").asLong();
        saveGraph(id, simpleGraph("ASSESSMENT_STATUS_CHANGED", "REVIEW", "AUTOMATIC", "Event only"), 200);
        call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 200);
        assertThat(call(asJson(post(BASE + "/{id}/run", id).with(asIsm()).with(csrf()),
                "{\"entityType\":\"ASSESSMENT\",\"entityId\":" + inA.getId() + "}"), 409).get("key").asText()).isEqualTo("process.error.notManual");
    }

    // ---------------------------------------------------------------- lookups (PE-51)

    @Test
    void theLookupsListStatusesFromTheEnumsWithTranslatedLabels() throws Exception {
        JsonNode meta = call(get("/api/process-lookups/meta").with(asIsm()), 200);
        assertThat(meta.get("assessmentStatuses").findValuesAsText("id")).containsExactlyElementsOf(
                java.util.Arrays.stream(AssessmentStatus.values()).map(Enum::name).toList());
        assertThat(meta.get("taskStatuses").findValuesAsText("id")).containsExactlyElementsOf(
                java.util.Arrays.stream(com.govinc.governance.TaskStatus.values()).map(Enum::name).toList());
        assertThat(meta.get("assessmentStatuses").findValuesAsText("label")).allSatisfy(label -> assertThat(label).isNotBlank());
        assertThat(meta.get("assessmentStatuses").get(0).get("label").asText()).isNotEqualTo("OPEN");
        assertThat(meta.get("triggers").findValuesAsText("id")).contains("ASSESSMENT_STATUS_CHANGED", "GOVERNANCE_TASK_STATUS_CHANGED", "MANUAL");
        assertThat(meta.get("triggers").get(0).get("statusType").asText()).isEqualTo("ASSESSMENT");
        assertThat(meta.get("actions").findValuesAsText("id")).containsExactly("SEND_EMAIL", "CREATE_TASK", "CHANGE_ASSESSMENT_STATUS", "CHANGE_TASK_STATUS");
        assertThat(meta.get("executionModes").findValuesAsText("id")).containsExactly("APPROVAL_REQUIRED", "AUTOMATIC");
        assertThat(meta.get("conditionFields").findValuesAsText("id")).contains("assessment.status", "assessment.answeredRatio", "task.status");
        assertThat(meta.get("placeholders").findValuesAsText("")).isEmpty();
        assertThat(meta.get("placeholders")).hasSizeGreaterThan(5);
        assertThat(meta.get("contextPaths").findValuesAsText("path")).contains("trigger.assessment.createdBy", "run.createdTasks");
        assertThat(meta.get("limits").get("maxNodes").asInt()).isEqualTo(200);
        assertThat(meta.get("aiContextParts").findValuesAsText("id")).contains("COMMENTS", "CONTROL_ANSWERS");
    }

    @Test
    void entitiesCanBeSearchedPerType() throws Exception {
        JsonNode catalogsFound = call(get("/api/process-lookups/entities").param("type", "SECURITY_CATALOG").param("q", "api catalog").with(asIsm()), 200);
        assertThat(catalogsFound.findValuesAsText("label")).anyMatch(l -> l.startsWith("API Catalog A")).anyMatch(l -> l.startsWith("API Catalog B"));
        assertThat(catalogsFound.get(0).get("ref").asText()).startsWith("SECURITY_CATALOG:");
        assertThat(call(get("/api/process-lookups/entities").param("type", "SECURITY_CATALOG").param("q", "does-not-exist-anywhere").with(asIsm()), 200)).isEmpty();
        JsonNode roles = call(get("/api/process-lookups/entities").param("type", "ROLE").with(asIsm()), 200);
        assertThat(roles.findValuesAsText("ref")).contains("ROLE:ADMIN", "ROLE:INFORMATION_SECURITY_MANAGER");
        JsonNode people = call(get("/api/process-lookups/entities").param("type", "USER").param("q", "api-ism").with(asIsm()), 200);
        assertThat(people).hasSize(1);
        assertThat(call(get("/api/process-lookups/entities").param("type", "USER").param("limit", "1").with(asIsm()), 200)).hasSize(1);
        assertThat(call(get("/api/process-lookups/entities").param("type", "NOPE").with(asIsm()), 400).get("key").asText()).isEqualTo("process.error.entityType");
    }

    // ---------------------------------------------------------------- run log and decisions (PE-52)

    private long waitingRun(String approverMode) throws Exception {
        long id = createProcess("GENERAL", "[]").get("id").asLong();
        String graph = json(List.of(trigger("t", "ASSESSMENT_STATUS_CHANGED", "REVIEW"),
                node("a", "ACTION", "{\"action\":\"CREATE_TASK\",\"mode\":\"APPROVAL_REQUIRED\",\"approver\":\"" + approverMode + "\",\"params\":{\"title\":\"After approval " + id + "\"}}"),
                end("e")), List.of(edge("t", "a", null), edge("a", "e", null)));
        saveGraph(id, graph, 200);
        call(post(BASE + "/{id}/activate", id).with(asIsm()).with(csrf()), 200);
        engine.handle(new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, inA.getId(), UUID.randomUUID().toString(),
                "OPEN", "REVIEW", ism.getId(), null));
        return runs.findAll().stream().filter(r -> r.getDefinition().getId() == id).findFirst().orElseThrow().getId();
    }

    @Test
    void theRunLogListsFiltersAndShowsStepDetails() throws Exception {
        long runId = waitingRun("ROLE:ADMIN");
        JsonNode run = call(get("/api/process-runs/{id}", runId).with(asIsm()), 200);
        assertThat(run.get("status").asText()).isEqualTo("WAITING_APPROVAL");
        assertThat(run.get("waitingNodeId").asText()).isEqualTo("a");
        assertThat(run.get("canDecide").asBoolean()).isFalse();
        assertThat(run.get("entityLabel").asText()).isEqualTo("API assessment");
        assertThat(run.get("steps")).hasSize(1);
        assertThat(run.get("steps").get(0).get("approvalTaskId").isNull()).isFalse();
        assertThat(call(get("/api/process-runs/{id}", runId).with(asAdmin()), 200).get("canDecide").asBoolean()).isTrue();

        JsonNode filtered = call(get("/api/process-runs").param("status", "WAITING_APPROVAL").param("definitionId", run.get("definitionId").asText()).with(asIsm()), 200);
        assertThat(filtered.get("total").asLong()).isEqualTo(1);
        assertThat(filtered.get("items").get(0).get("id").asLong()).isEqualTo(runId);
        assertThat(call(get("/api/process-runs").param("status", "SUCCEEDED").param("definitionId", run.get("definitionId").asText()).with(asIsm()), 200)
                .get("total").asLong()).isZero();
        assertThat(call(get("/api/process-runs").param("entityType", "ASSESSMENT").param("entityId", String.valueOf(inA.getId())).param("size", "1")
                .with(asIsm()), 200).get("items")).hasSize(1);
        assertThat(call(get("/api/process-runs").param("status", "NOPE").with(asIsm()), 400).get("key").asText()).isEqualTo("process.error.statusInvalid");
        assertThat(call(get("/api/process-runs/{id}", 987654L).with(asIsm()), 404).get("key").asText()).isEqualTo("process.error.runNotFound");
    }

    @Test
    void onlyAnApproverCanApproveAndTheRunContinuesInTheBackground() throws Exception {
        long runId = waitingRun("ROLE:ADMIN");
        JsonNode denied = call(post("/api/process-runs/{id}/approve", runId).with(asIsm()).with(csrf()), 403);
        assertThat(denied.get("key").asText()).isEqualTo("process.error.notApprover");
        assertThat(runs.findById(runId).orElseThrow().getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);

        call(post("/api/process-runs/{id}/approve", runId).with(asAdmin()).with(csrf()), 202);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(runs.findById(runId).orElseThrow().getStatus()).isEqualTo(RunStatus.SUCCEEDED));
        assertThat(call(post("/api/process-runs/{id}/approve", runId).with(asAdmin()).with(csrf()), 409).get("key").asText()).isEqualTo("process.error.notWaiting");
    }

    @Test
    void anApproverCanRejectAndManagersCanCancelAWaitingRun() throws Exception {
        long toReject = waitingRun("ROLE:INFORMATION_SECURITY_MANAGER");
        JsonNode rejected = call(post("/api/process-runs/{id}/reject", toReject).with(asIsm()).with(csrf()), 200);
        assertThat(rejected.get("status").asText()).isEqualTo("ABORTED");
        assertThat(rejected.get("error").asText()).contains("Rejected by");

        long toCancel = waitingRun("ROLE:ADMIN");
        assertThat(call(post("/api/process-runs/{id}/reject", toCancel).with(asIsm()).with(csrf()), 403).get("key").asText()).isEqualTo("process.error.notApprover");
        JsonNode cancelled = call(post("/api/process-runs/{id}/cancel", toCancel).with(asIsm()).with(csrf()), 200);
        assertThat(cancelled.get("status").asText()).isEqualTo("ABORTED");
        assertThat(call(post("/api/process-runs/{id}/cancel", toCancel).with(asIsm()).with(csrf()), 409).get("key").asText()).isEqualTo("process.error.notWaiting");
    }
}
