package com.govinc.macro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentDirectUrlService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.macro.model.MacroRepository;
import com.govinc.macro.model.UserLandingMacroRepository;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.process.event.AssessmentCreatedEvent;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-63: the REST API of macros - authorization per role (IDOR: a user who may not perform every step cannot see,
 * read the wizard of or run a macro), CRUD and validation, the wizard questions, one-transaction runs with rollback and
 * after-commit events, invalid macros and the personal landing selection.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_macro_api;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MacroApiTest {

    static class Recorder {
        final List<AssessmentCreatedEvent> created = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(AssessmentCreatedEvent event) { created.add(event); }
    }

    @TestConfiguration
    static class RecorderConfig {
        @Bean
        Recorder macroCreatedEventRecorder() { return new Recorder(); }
    }

    private static final String BASE = "/api/macros";
    private static final String LANDING = "/api/me/landing-macros";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private Recorder recorder;
    @Autowired private MacroRepository macros;
    @Autowired private UserLandingMacroRepository landingRows;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private ComplianceCheckRepository complianceChecks;
    @Autowired private OrgUnitRepository orgUnits;
    @Autowired private OrgServiceRepository orgServices;
    @Autowired private UserRepository users;
    @Autowired private PlatformTransactionManager transactionManager;
    @SpyBean private AssessmentDirectUrlService directUrlService;

    private Long catalogA;
    private Long catalogB;
    private Long checkA;
    private Long checkB;
    private Long unitNorth;
    private Long unitSouth;
    private Long serviceA;
    private Long userA;
    private Long userB;
    private Long ismId;

    private static RequestPostProcessor admin() { return user("mc-admin").roles("ADMIN"); }
    private static RequestPostProcessor ism() { return user("mc-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor ism2() { return user("mc-ism2").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor assessor() { return user("mc-assessor").roles("ASSESSOR"); }
    private static RequestPostProcessor delegate() { return user("mc-delegate").roles("ASSESSMENT_DELEGATE"); }
    private static RequestPostProcessor leader() { return user("mc-leader").roles("ORGANISATION_TEAM_LEADER"); }

    private Long saveUser(String name, Role role) {
        User u = new User(name, "Tester", name + "@local");
        u.setRole(role);
        return users.save(u).getId();
    }

    @BeforeAll
    void setUp() {
        saveUser("mc-admin", Role.ADMIN);
        ismId = saveUser("mc-ism", Role.INFORMATION_SECURITY_MANAGER);
        saveUser("mc-ism2", Role.INFORMATION_SECURITY_MANAGER);
        saveUser("mc-assessor", Role.ASSESSOR);
        saveUser("mc-delegate", Role.ASSESSMENT_DELEGATE);
        saveUser("mc-leader", Role.ORGANISATION_TEAM_LEADER);
        userA = saveUser("mc-user-a", Role.ASSESSOR);
        userB = saveUser("mc-user-b", Role.ASSESSOR);

        SecurityCatalog a = new SecurityCatalog();
        a.setName("MC Catalog A");
        a = catalogs.save(a);
        catalogA = a.getId();
        SecurityCatalog b = new SecurityCatalog();
        b.setName("MC Catalog B");
        b = catalogs.save(b);
        catalogB = b.getId();
        checkA = check("MC Check A", a);
        checkB = check("MC Check B", b);
        OrgUnit north = new OrgUnit();
        north.setName("MC Unit North");
        unitNorth = orgUnits.save(north).getId();
        OrgUnit south = new OrgUnit();
        south.setName("MC Unit South");
        unitSouth = orgUnits.save(south).getId();
        serviceA = orgServices.save(new OrgService("MC Service A", "a")).getId();
    }

    private Long check(String name, SecurityCatalog catalog) {
        ComplianceCheck check = new ComplianceCheck();
        check.setName(name);
        check.setSecurityCatalog(catalog);
        return complianceChecks.save(check).getId();
    }

    @BeforeEach
    void clean() {
        landingRows.deleteAll();
        macros.deleteAll();
        assessments.deleteAll();
        recorder.created.clear();
    }

    @AfterEach
    void resetSpy() {
        Mockito.reset(directUrlService);
    }

    // ---------------------------------------------------------------- JSON helpers

    private ObjectNode field(String mode, Object value) {
        ObjectNode node = mapper.createObjectNode();
        node.put("mode", mode);
        if (value != null) {
            node.set("value", mapper.valueToTree(value));
        }
        return node;
    }

    private ObjectNode presets(Object... namesAndFields) {
        ObjectNode root = mapper.createObjectNode();
        root.put("schemaVersion", 1);
        ObjectNode fields = root.putObject("fields");
        for (int i = 0; i < namesAndFields.length; i += 2) {
            fields.set((String) namesAndFields[i], (ObjectNode) namesAndFields[i + 1]);
        }
        return root;
    }

    private ObjectNode step(String type, ObjectNode presets) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", type);
        node.set("presets", presets);
        return node;
    }

    private ObjectNode assessmentStep(String namePreset) {
        return step("CREATE_ASSESSMENT", presets(
                "name", field("FIXED", namePreset),
                "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null),
                "users", field("DEFAULT", List.of(userA))));
    }

    private ObjectNode urlStep(Integer days) {
        return step("CREATE_DIRECT_URL", presets("expiryDays", field(days == null ? "ASK" : "FIXED", days)));
    }

    private String macroBody(String name, boolean active, ObjectNode... steps) {
        ObjectNode root = mapper.createObjectNode();
        root.put("name", name);
        root.put("description", "Description of " + name);
        root.put("icon", "shield");
        root.put("active", active);
        ArrayNode array = root.putArray("steps");
        for (ObjectNode step : steps) {
            array.add(step);
        }
        return root.toString();
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(request).andExpect(status().is(expectedStatus)).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return content.isBlank() ? null : mapper.readTree(content);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).characterEncoding("UTF-8").content(body.getBytes(StandardCharsets.UTF_8));
    }

    private long createMacro(String name, ObjectNode... steps) throws Exception {
        return call(json(post(BASE).with(ism()).with(csrf()), macroBody(name, true, steps)), 201).get("id").asLong();
    }

    private long yearlyIso() throws Exception {
        return createMacro("Yearly ISO assessment", assessmentStep("ISO 27001 {year} – {orgUnit}"), urlStep(14));
    }

    private List<String> names(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(n -> n.get("name").asText()).collect(Collectors.toList());
    }

    private List<Assessment> assessmentsNamed(String prefix) {
        return new TransactionTemplate(transactionManager).execute(s -> assessments.findAll().stream()
                .filter(a -> a.getName() != null && a.getName().startsWith(prefix)).toList());
    }

    // ---------------------------------------------------------------- authorization (manage API)

    @Test
    void onlyAdminAndIsmMayManageMacros() throws Exception {
        for (String endpoint : List.of(BASE, BASE + "/meta")) {
            mockMvc.perform(get(endpoint).with(admin())).andExpect(status().isOk());
            mockMvc.perform(get(endpoint).with(ism())).andExpect(status().isOk());
            for (RequestPostProcessor other : List.of(assessor(), delegate(), leader())) {
                mockMvc.perform(get(endpoint).with(other)).andExpect(status().isForbidden());
            }
            mockMvc.perform(get(endpoint)).andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(302, 401, 403));
        }
        long id = yearlyIso();
        String body = macroBody("Hacked", true, assessmentStep("x"), urlStep(1));
        for (RequestPostProcessor other : List.of(assessor(), delegate(), leader())) {
            mockMvc.perform(get(BASE + "/" + id).with(other)).andExpect(status().isForbidden());
            mockMvc.perform(json(post(BASE).with(other).with(csrf()), body)).andExpect(status().isForbidden());
            mockMvc.perform(json(put(BASE + "/" + id).with(other).with(csrf()), body)).andExpect(status().isForbidden());
            mockMvc.perform(delete(BASE + "/" + id).with(other).with(csrf())).andExpect(status().isForbidden());
            mockMvc.perform(json(post(BASE + "/validate").with(other).with(csrf()), body)).andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/lookups/catalogs").with(other)).andExpect(status().isForbidden());
        }
        assertThat(macros.findAll()).extracting(m -> m.getName()).containsExactly("Yearly ISO assessment");
    }

    @Test
    void everyMutationNeedsACsrfToken() throws Exception {
        String body = macroBody("No token", true, assessmentStep("x"));
        mockMvc.perform(json(post(BASE).with(ism()), body)).andExpect(status().isForbidden());
        long id = yearlyIso();
        mockMvc.perform(json(put(BASE + "/" + id).with(ism()), body)).andExpect(status().isForbidden());
        mockMvc.perform(delete(BASE + "/" + id).with(ism())).andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/" + id + "/run").with(ism())).andExpect(status().isForbidden());
        mockMvc.perform(json(put(LANDING).with(ism()), "{\"macroIds\":[]}")).andExpect(status().isForbidden());
        mockMvc.perform(delete(LANDING).with(ism())).andExpect(status().isForbidden());
        assertThat(macros.count()).isEqualTo(1);
        assertThat(assessmentsNamed("ISO 27001")).isEmpty();
    }

    // ---------------------------------------------------------------- CRUD and validation

    @Test
    void aManagerCreatesReadsUpdatesAndDeletesAMacro() throws Exception {
        JsonNode created = call(json(post(BASE).with(ism()).with(csrf()),
                macroBody("Yearly ISO assessment", true, assessmentStep("ISO 27001 {year} – {orgUnit}"), urlStep(14))), 201);
        long id = created.get("id").asLong();
        assertThat(created.get("name").asText()).isEqualTo("Yearly ISO assessment");
        assertThat(created.get("createdBy").asText()).isEqualTo("mc-ism Tester");
        assertThat(created.get("valid").asBoolean()).isTrue();
        assertThat(created.get("steps")).hasSize(2);
        JsonNode first = created.get("steps").get(0);
        assertThat(first.get("position").asInt()).isEqualTo(1);
        assertThat(first.get("typeLabel").asText()).isEqualTo("Create assessment");
        assertThat(first.get("presets").get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(first.get("presets").get("fields").get("catalog").get("value").asLong()).isEqualTo(catalogA);
        assertThat(first.get("labels").get("catalog").get(String.valueOf(catalogA)).asText()).isEqualTo("MC Catalog A");
        assertThat(first.get("labels").get("users").get(String.valueOf(userA)).asText()).isEqualTo("mc-user-a Tester");

        JsonNode list = call(get(BASE).with(admin()), 200);
        assertThat(names(list)).containsExactly("Yearly ISO assessment");
        assertThat(list.get(0).get("stepCount").asInt()).isEqualTo(2);

        JsonNode updated = call(json(put(BASE + "/" + id).with(admin()).with(csrf()),
                macroBody("Yearly ISO assessment", false, urlStep(5))), 422);
        assertThat(updated.get("key").asText()).isEqualTo("macro.error.invalidDefinition");

        JsonNode renamed = call(json(put(BASE + "/" + id).with(admin()).with(csrf()),
                macroBody("Renamed", false, assessmentStep("Only {date}"))), 200);
        assertThat(renamed.get("name").asText()).isEqualTo("Renamed");
        assertThat(renamed.get("active").asBoolean()).isFalse();
        assertThat(renamed.get("steps")).hasSize(1);
        assertThat(renamed.get("modifiedBy").asText()).isEqualTo("mc-admin Tester");
        assertThat(call(get(BASE + "/" + id).with(ism()), 200).get("steps")).hasSize(1);

        mockMvc.perform(delete(BASE + "/" + id).with(ism()).with(csrf())).andExpect(status().isNoContent());
        mockMvc.perform(get(BASE + "/" + id).with(ism())).andExpect(status().isNotFound());
        mockMvc.perform(delete(BASE + "/" + id).with(ism()).with(csrf())).andExpect(status().isNotFound());
    }

    @Test
    void invalidDefinitionsAreRejectedWithFindingsAndNothingIsSaved() throws Exception {
        yearlyIso();
        Map<String, String> bodies = new LinkedHashMap<>();
        bodies.put("macro.validation.nameTaken", macroBody("yearly iso ASSESSMENT", true, assessmentStep("x")));
        bodies.put("macro.validation.nameRequired", macroBody(" ", true, assessmentStep("x")));
        bodies.put("macro.validation.stepsRequired", macroBody("Empty", true));
        bodies.put("macro.validation.needsEarlierStep", macroBody("Url first", true, urlStep(3), assessmentStep("x")));
        bodies.put("macro.validation.namePlaceholder", macroBody("Placeholder", true, assessmentStep("Plan {quarter}")));
        bodies.put("macro.validation.iconUnknown", macroBody("Icon", true, assessmentStep("x")).replace("shield", "skull"));
        bodies.put("macro.validation.fieldUnknown", macroBody("Field", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null),
                        "colour", field("FIXED", "red")))));
        bodies.put("macro.validation.fieldRequired", macroBody("Required", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA)))));
        bodies.put("macro.validation.fieldValueRequired", macroBody("Value", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", null), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null)))));
        bodies.put("macro.validation.entityMissing", macroBody("Missing", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "x"), "catalog", field("FIXED", 987654L), "orgUnit", field("ASK", null)))));
        bodies.put("macro.validation.fixedNeedsFixed", macroBody("Fixed", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "x"), "catalog", field("ASK", null), "orgUnit", field("ASK", null),
                        "complianceCheck", field("FIXED", checkA)))));
        bodies.put("macro.validation.complianceCheckCatalog", macroBody("Check", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null),
                        "complianceCheck", field("FIXED", checkB)))));
        bodies.put("macro.validation.fieldValueType", macroBody("Type", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "x"), "catalog", field("FIXED", "twelve"), "orgUnit", field("ASK", null)))));
        bodies.put("macro.validation.expiryRange", macroBody("Expiry", true, assessmentStep("x"), urlStep(0)));
        bodies.put("macro.validation.stepTypeUnknown", macroBody("Type", true, step("SEND_MAIL", presets())));
        bodies.put("macro.validation.presetsSchemaVersion", macroBody("Version", true, step("CREATE_ASSESSMENT",
                (ObjectNode) presets().put("schemaVersion", 2))));
        ObjectNode[] eleven = new ObjectNode[11];
        java.util.Arrays.fill(eleven, assessmentStep("x"));
        bodies.put("macro.validation.tooManySteps", macroBody("Eleven", true, eleven));

        for (Map.Entry<String, String> entry : bodies.entrySet()) {
            JsonNode error = call(json(post(BASE).with(ism()).with(csrf()), entry.getValue()), 422);
            assertThat(error.get("key").asText()).as(entry.getKey()).isEqualTo("macro.error.invalidDefinition");
            List<String> keys = StreamSupport.stream(error.get("issues").spliterator(), false)
                    .map(i -> i.get("key").asText()).toList();
            assertThat(keys).as(entry.getKey()).contains(entry.getKey());
            assertThat(error.get("issues").get(0).get("message").asText()).isNotBlank().doesNotContain("macro.validation");
        }
        assertThat(macros.count()).isEqualTo(1);

        JsonNode dry = call(json(post(BASE + "/validate").with(ism()).with(csrf()), bodies.get("macro.validation.nameTaken")), 200);
        assertThat(dry.get("valid").asBoolean()).isFalse();
        assertThat(call(json(post(BASE + "/validate").with(ism()).with(csrf()), macroBody("Fresh", true, assessmentStep("x"))), 200)
                .get("valid").asBoolean()).isTrue();
        assertThat(macros.count()).isEqualTo(1);
    }

    @Test
    void presetsAreLimitedTo20KbAndMalformedBodiesAreRefused() throws Exception {
        ObjectNode huge = presets("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null),
                "users", field("FIXED", java.util.stream.LongStream.range(1, 6000).boxed().toList()));
        assertThat(huge.toString().getBytes(StandardCharsets.UTF_8).length).isGreaterThan(20 * 1024);
        JsonNode error = call(json(post(BASE).with(ism()).with(csrf()), macroBody("Huge", true, step("CREATE_ASSESSMENT", huge))), 422);
        assertThat(error.get("issues").get(0).get("key").asText()).isEqualTo("macro.validation.presetsTooLarge");

        call(json(post(BASE).with(ism()).with(csrf()), "{\"name\":"), 400);
        call(json(post(BASE).with(ism()).with(csrf()), "{\"name\":\"x\",\"steps\":[],\"extra\":1}"), 400);
        call(json(post(BASE).with(ism()).with(csrf()), "[]"), 400);
        call(json(post(BASE).with(ism()).with(csrf()), "{\"name\":\"x\",\"steps\":[{\"type\":\"CREATE_ASSESSMENT\",\"presets\":{},\"x\":1}]}"), 400);
        mockMvc.perform(get(BASE + "/abc").with(ism())).andExpect(status().isBadRequest());
        assertThat(macros.count()).isZero();
    }

    @Test
    void anOrgUnitCanBeCreatedFromThePickerOnlyByUsersWhoManageTheOrganization() throws Exception {
        assertThat(call(get(BASE + "/capabilities").with(admin()), 200).get("createOrgUnit").asBoolean()).isTrue();
        mockMvc.perform(get(BASE + "/capabilities").with(assessor())).andExpect(status().isForbidden());

        JsonNode created = call(json(post(BASE + "/orgunits").with(ism()).with(csrf()),
                "{\"name\":\" MC Created \",\"parentId\":" + unitNorth + "}"), 201);
        try {
            assertThat(created.get("label").asText()).isEqualTo("MC Created");
            assertThat(created.get("parentId").asLong()).isEqualTo(unitNorth);
            assertThat(call(get(BASE + "/lookups/orgUnits").param("q", "mc created").with(ism()), 200)).hasSize(1);

            mockMvc.perform(json(post(BASE + "/orgunits").with(ism()).with(csrf()), "{\"name\":\"  \"}")).andExpect(status().isBadRequest());
            mockMvc.perform(json(post(BASE + "/orgunits").with(ism()).with(csrf()), "{\"name\":\"x\",\"parentId\":987654}")).andExpect(status().isNotFound());
            mockMvc.perform(json(post(BASE + "/orgunits").with(assessor()).with(csrf()), "{\"name\":\"x\"}")).andExpect(status().isForbidden());
        } finally {
            orgUnits.deleteById(created.get("id").asLong());
        }
    }

    @Test
    void lookupsOfferTheEntitiesTheEditorNeeds() throws Exception {
        JsonNode catalogList = call(get(BASE + "/lookups/catalogs").param("q", "catalog a").with(ism()), 200);
        assertThat(catalogList).hasSize(1);
        assertThat(catalogList.get(0).get("id").asLong()).isEqualTo(catalogA);
        assertThat(catalogList.get(0).get("label").asText()).isEqualTo("MC Catalog A");
        assertThat(call(get(BASE + "/lookups/complianceChecks").param("catalogId", catalogA.toString()).with(ism()), 200))
                .extracting(n -> n.get("id").asLong()).containsExactly(checkA);
        assertThat(call(get(BASE + "/lookups/complianceChecks").with(ism()), 200)).isEmpty();
        assertThat(call(get(BASE + "/lookups/orgUnits").param("q", "north").with(admin()), 200)).hasSize(1);
        assertThat(call(get(BASE + "/lookups/users").param("q", "mc-user").with(ism()), 200)).hasSize(2);
        assertThat(call(get(BASE + "/lookups/orgServices").with(ism()), 200)).isNotEmpty();
        mockMvc.perform(get(BASE + "/lookups/nothing").with(ism())).andExpect(status().isNotFound());
        JsonNode meta = call(get(BASE + "/meta").with(ism()), 200);
        assertThat(meta.get("limits").get("maxSteps").asInt()).isEqualTo(10);
        assertThat(meta.get("limits").get("maxPresetBytes").asInt()).isEqualTo(20480);
        assertThat(meta.get("stepTypes")).extracting(n -> n.get("type").asText())
                .containsExactly("CREATE_ASSESSMENT", "CREATE_DIRECT_URL", "SEND_EMAIL");
        assertThat(meta.get("placeholders")).extracting(JsonNode::asText)
                .containsExactly("{date}", "{year}", "{month}", "{orgUnit}", "{catalog}", "{user}");
    }

    // ---------------------------------------------------------------- visibility and IDOR

    @Test
    void usersWhoMayNotPerformEveryStepNeitherSeeNorReadNorRunTheMacro() throws Exception {
        long id = yearlyIso();
        assertThat(names(call(get(BASE + "/visible").with(ism()), 200))).containsExactly("Yearly ISO assessment");
        assertThat(names(call(get(BASE + "/visible").with(admin()), 200))).containsExactly("Yearly ISO assessment");
        for (RequestPostProcessor other : List.of(assessor(), delegate(), leader())) {
            assertThat(call(get(BASE + "/visible").with(other), 200)).isEmpty();
            JsonNode wizard = call(get(BASE + "/" + id + "/wizard").with(other), 403);
            assertThat(wizard.get("key").asText()).isEqualTo("macro.error.forbidden");
            call(json(post(BASE + "/" + id + "/preview").with(other).with(csrf()), "{}"), 403);
            call(json(post(BASE + "/" + id + "/run").with(other).with(csrf()),
                    "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 403);
            call(post(BASE + "/" + id + "/run").with(other).with(csrf()), 403);
        }
        assertThat(assessmentsNamed("ISO 27001")).isEmpty();
        assertThat(recorder.created).isEmpty();
        mockMvc.perform(get(BASE + "/999999/wizard").with(ism())).andExpect(status().isNotFound());
        mockMvc.perform(post(BASE + "/999999/run").with(ism()).with(csrf())).andExpect(status().isNotFound());
        mockMvc.perform(get(BASE + "/visible")).andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(302, 401, 403));
    }

    @Test
    void inactiveAndInvalidMacrosAreNotOffered() throws Exception {
        call(json(post(BASE).with(ism()).with(csrf()), macroBody("Switched off", false, assessmentStep("x"))), 201);
        long id = createMacro("On", assessmentStep("x"));
        assertThat(names(call(get(BASE + "/visible").with(ism()), 200))).containsExactly("On");
        long inactive = macros.findByNameIgnoreCase("Switched off").orElseThrow().getId();
        call(json(post(BASE + "/" + inactive + "/run").with(ism()).with(csrf()), "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 409);
        assertThat(assessmentsNamed("x")).isEmpty();
        assertThat(id).isPositive();
    }

    @Test
    void aMacroOfADeletedCatalogIsHiddenForUsersAndMarkedInvalidForManagers() throws Exception {
        SecurityCatalog doomed = new SecurityCatalog();
        doomed.setName("MC Doomed");
        long doomedId = catalogs.save(doomed).getId();
        long id = call(json(post(BASE).with(ism()).with(csrf()), macroBody("Doomed macro", true, step("CREATE_ASSESSMENT",
                presets("name", field("FIXED", "Doomed run"), "catalog", field("FIXED", doomedId), "orgUnit", field("ASK", null))))), 201)
                .get("id").asLong();
        long healthy = createMacro("Healthy macro", assessmentStep("Healthy run"));
        assertThat(names(call(get(BASE + "/visible").with(ism()), 200))).containsExactly("Doomed macro", "Healthy macro");

        catalogs.deleteById(doomedId);

        assertThat(names(call(get(BASE + "/visible").with(ism()), 200))).containsExactly("Healthy macro");
        JsonNode list = call(get(BASE).with(ism()), 200);
        JsonNode entry = StreamSupport.stream(list.spliterator(), false).filter(n -> n.get("id").asLong() == id).findFirst().orElseThrow();
        assertThat(entry.get("valid").asBoolean()).isFalse();
        assertThat(entry.get("issues").get(0).get("key").asText()).isEqualTo("macro.validation.entityMissing");
        assertThat(entry.get("issues").get(0).get("step").asInt()).isEqualTo(1);
        assertThat(entry.get("issues").get(0).get("field").asText()).isEqualTo("catalog");
        assertThat(entry.get("issues").get(0).get("message").asText()).contains("Security catalog");
        assertThat(call(get(BASE + "/" + id).with(ism()), 200).get("valid").asBoolean()).isFalse();
        JsonNode fixedLabels = call(get(BASE + "/" + id).with(ism()), 200).get("steps").get(0).get("labels").get("catalog");
        assertThat(fixedLabels.get(String.valueOf(doomedId)).isNull()).isTrue();

        call(get(BASE + "/" + id + "/wizard").with(ism()), 409);
        call(json(post(BASE + "/" + id + "/preview").with(ism()).with(csrf()), "{}"), 409);
        JsonNode refused = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 409);
        assertThat(refused.get("key").asText()).isEqualTo("macro.error.invalid");
        assertThat(assessmentsNamed("Doomed run")).isEmpty();
        assertThat(healthy).isPositive();
    }

    // ---------------------------------------------------------------- wizard, preview and run

    @Test
    void theWizardAsksOnlyTheFieldsThatAreNotFixedInTheRightOrder() throws Exception {
        long id = call(json(post(BASE).with(ism()).with(csrf()), macroBody("Wizard", true,
                step("CREATE_ASSESSMENT", presets(
                        "name", field("DEFAULT", "Review {orgUnit}"),
                        "catalog", field("DEFAULT", catalogA),
                        "orgUnit", field("ASK", null),
                        "complianceCheck", field("DEFAULT", checkA),
                        "guideVisibleInDirect", field("FIXED", true),
                        "users", field("FIXED", List.of(userA, userB)))),
                urlStep(null))), 201).get("id").asLong();

        JsonNode wizard = call(get(BASE + "/" + id + "/wizard").with(ism()), 200);
        assertThat(wizard.get("macro").get("name").asText()).isEqualTo("Wizard");
        assertThat(wizard.get("steps")).hasSize(2);
        List<String> asked = StreamSupport.stream(wizard.get("questions").spliterator(), false)
                .map(q -> q.get("step").asInt() + ":" + q.get("field").asText()).toList();
        // the name uses {orgUnit}: it is asked after the organizational unit; the compliance check after its catalog
        assertThat(asked).containsExactly("1:catalog", "1:orgUnit", "1:name", "1:complianceCheck", "1:predecessor",
                "1:orgServices", "2:expiryDays");
        JsonNode name = StreamSupport.stream(wizard.get("questions").spliterator(), false)
                .filter(q -> q.get("field").asText().equals("name")).findFirst().orElseThrow();
        assertThat(name.get("mode").asText()).isEqualTo("DEFAULT");
        assertThat(name.get("default").asText()).isEqualTo("Review {orgUnit}");
        assertThat(name.get("dependsOn")).extracting(JsonNode::asText).containsExactly("orgUnit");
        assertThat(name.get("required").asBoolean()).isTrue();
        JsonNode catalog = wizard.get("questions").get(0);
        assertThat(catalog.get("lookup").asText()).isEqualTo("catalogs");
        assertThat(catalog.get("kind").asText()).isEqualTo("ENTITY");
        assertThat(catalog.get("default").asLong()).isEqualTo(catalogA);
        assertThat(catalog.get("defaultLabels").get(String.valueOf(catalogA)).asText()).isEqualTo("MC Catalog A");
        JsonNode check = StreamSupport.stream(wizard.get("questions").spliterator(), false)
                .filter(q -> q.get("field").asText().equals("complianceCheck")).findFirst().orElseThrow();
        assertThat(check.get("dependsOn")).extracting(JsonNode::asText).containsExactly("catalog");
        assertThat(wizard.get("fixed")).extracting(f -> f.get("field").asText()).containsExactlyInAnyOrder("guideVisibleInDirect", "users");
        JsonNode fixedUsers = StreamSupport.stream(wizard.get("fixed").spliterator(), false)
                .filter(f -> f.get("field").asText().equals("users")).findFirst().orElseThrow();
        assertThat(fixedUsers.get("labels").get(String.valueOf(userB)).asText()).isEqualTo("mc-user-b Tester");
    }

    @Test
    void previewResolvesPlaceholdersAndReportsInvalidAnswersWithoutCreatingAnything() throws Exception {
        long id = yearlyIso();
        JsonNode preview = call(json(post(BASE + "/" + id + "/preview").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 200);
        assertThat(preview.get("valid").asBoolean()).isTrue();
        JsonNode values = preview.get("steps").get(0).get("values");
        Map<String, JsonNode> byField = StreamSupport.stream(values.spliterator(), false)
                .collect(Collectors.toMap(v -> v.get("field").asText(), v -> v));
        assertThat(byField.get("name").get("display").asText()).isEqualTo("ISO 27001 " + LocalDate.now().getYear() + " – MC Unit North");
        assertThat(byField.get("name").get("mode").asText()).isEqualTo("FIXED");
        assertThat(byField.get("catalog").get("display").asText()).isEqualTo("MC Catalog A");
        assertThat(byField.get("orgUnit").get("mode").asText()).isEqualTo("ASK");
        assertThat(byField.get("users").get("display")).extracting(JsonNode::asText).containsExactly("mc-user-a Tester");
        assertThat(preview.get("steps").get(1).get("values").get(0).get("value").asInt()).isEqualTo(14);

        JsonNode missing = call(json(post(BASE + "/" + id + "/preview").with(ism()).with(csrf()), "{}"), 200);
        assertThat(missing.get("valid").asBoolean()).isFalse();
        assertThat(missing.get("issues").get(0).get("key").asText()).isEqualTo("macro.validation.fieldRequired");
        assertThat(missing.get("issues").get(0).get("step").asInt()).isEqualTo(1);
        assertThat(missing.get("issues").get(0).get("field").asText()).isEqualTo("orgUnit");
        assertThat(assessmentsNamed("ISO 27001")).isEmpty();
        assertThat(recorder.created).isEmpty();
    }

    @Test
    void runningAMacroCreatesTheAssessmentAndTheDirectUrlAndPublishesTheEventAfterCommit() throws Exception {
        long id = yearlyIso();
        JsonNode result = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitSouth + "}}}"), 201);

        String expectedName = "ISO 27001 " + LocalDate.now().getYear() + " – MC Unit South";
        assertThat(result.get("macroId").asLong()).isEqualTo(id);
        JsonNode first = result.get("steps").get(0);
        assertThat(first.get("type").asText()).isEqualTo("CREATE_ASSESSMENT");
        assertThat(first.get("data").get("name").asText()).isEqualTo(expectedName);
        long assessmentId = first.get("data").get("assessmentId").asLong();
        assertThat(first.get("data").get("url").asText()).isEqualTo("/assessment/" + assessmentId);
        JsonNode second = result.get("steps").get(1);
        assertThat(second.get("type").asText()).isEqualTo("CREATE_DIRECT_URL");
        assertThat(second.get("data").get("assessmentId").asLong()).isEqualTo(assessmentId);
        assertThat(second.get("data").get("directUrl").asText()).startsWith("/assessment-direct/");
        assertThat(second.get("data").get("externalUrl").asText()).endsWith(second.get("data").get("directUrl").asText());
        assertThat(second.get("data").get("expirationDate").asText()).isEqualTo(LocalDate.now().plusDays(14).toString());

        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment created = assessments.findById(assessmentId).orElseThrow();
            assertThat(created.getName()).isEqualTo(expectedName);
            assertThat(created.getSecurityCatalog().getId()).isEqualTo(catalogA);
            assertThat(created.getOrgUnit().getId()).isEqualTo(unitSouth);
            assertThat(created.getCreatedBy().getId()).isEqualTo(ismId);
            assertThat(created.getUsers()).extracting(User::getId).containsExactly(userA);
            assertThat(created.getAssessmentUrls().getUrl()).isEqualTo(second.get("data").get("directUrl").asText().substring("/assessment-direct/".length()));
            assertThat(created.getUrlExpirationDate()).isEqualTo(LocalDate.now().plusDays(14));
        });
        assertThat(recorder.created).hasSize(1);
        assertThat(recorder.created.get(0).assessmentId()).isEqualTo(assessmentId);
        assertThat(recorder.created.get(0).actorId()).isEqualTo(ismId);
    }

    @Test
    void answersOverrideDefaultsButNeverFixedValuesAndAreValidatedStrictly() throws Exception {
        long id = createMacro("Answers", step("CREATE_ASSESSMENT", presets(
                "name", field("DEFAULT", "Default name"),
                "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null),
                "complianceCheck", field("DEFAULT", checkA),
                "users", field("DEFAULT", List.of(userA)),
                "interviewees", field("DEFAULT", java.util.Map.of("users", List.of(userA))),
                "orgServices", field("ASK", null))));
        String ok = "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"name\":\"Typed name\",\"users\":[" + userB + "],\"interviewees\":{\"users\":[" + userB + "],\"emails\":[]},\"orgServices\":["
                + serviceA + "],\"catalog\":" + catalogB + "}}}";
        JsonNode result = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()), ok), 201);
        long assessmentId = result.get("steps").get(0).get("data").get("assessmentId").asLong();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment created = assessments.findById(assessmentId).orElseThrow();
            assertThat(created.getName()).isEqualTo("Typed name");
            assertThat(created.getSecurityCatalog().getId()).as("a fixed value cannot be overridden").isEqualTo(catalogA);
            assertThat(created.getComplianceCheck().getId()).isEqualTo(checkA);
            assertThat(created.getUsers()).extracting(User::getId).containsExactly(userB);
            assertThat(created.getInterviewees()).extracting(User::getId).containsExactly(userB);
            assertThat(created.getOrgServices()).hasSize(1);
        });

        Map<String, String> invalid = new LinkedHashMap<>();
        invalid.put("macro.validation.entityMissing", "{\"answers\":{\"1\":{\"orgUnit\":987654}}}");
        invalid.put("macro.validation.fieldValueType", "{\"answers\":{\"1\":{\"orgUnit\":\"north\"}}}");
        invalid.put("macro.validation.fieldUnknown", "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"colour\":1}}}");
        invalid.put("macro.validation.stepUnknown", "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"7\":{}}}");
        invalid.put("macro.validation.fieldRequired", "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"name\":\"  \"}}}");
        int before = assessments.findAll().size();
        for (Map.Entry<String, String> entry : invalid.entrySet()) {
            JsonNode error = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()), entry.getValue()), 422);
            assertThat(error.get("key").asText()).isEqualTo("macro.error.invalidAnswers");
            assertThat(StreamSupport.stream(error.get("issues").spliterator(), false).map(i -> i.get("key").asText()).toList())
                    .as(entry.getKey()).contains(entry.getKey());
        }
        call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()), "{\"answers\":[]}"), 400);
        assertThat(assessments.findAll()).hasSize(before);
    }

    @Test
    void aDefaultComplianceCheckIsDroppedWhenTheUserChoosesAnotherCatalogAndKeptOtherwise() throws Exception {
        long id = createMacro("Dependent", step("CREATE_ASSESSMENT", presets(
                "name", field("FIXED", "Dependent run"),
                "catalog", field("DEFAULT", catalogA),
                "orgUnit", field("ASK", null),
                "complianceCheck", field("DEFAULT", checkA))));
        JsonNode other = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"catalog\":" + catalogB + "}}}"), 201);
        long otherId = other.get("steps").get(0).get("data").get("assessmentId").asLong();
        JsonNode same = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 201);
        long sameId = same.get("steps").get(0).get("data").get("assessmentId").asLong();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment a = assessments.findById(otherId).orElseThrow();
            assertThat(a.getSecurityCatalog().getId()).isEqualTo(catalogB);
            assertThat(a.getComplianceCheck()).isNull();
            Assessment b = assessments.findById(sameId).orElseThrow();
            assertThat(b.getComplianceCheck().getId()).isEqualTo(checkA);
        });
        // an explicit compliance check of another catalog is refused
        JsonNode error = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"complianceCheck\":" + checkB + "}}}"), 422);
        assertThat(error.get("issues").get(0).get("key").asText()).isEqualTo("macro.validation.complianceCheckCatalog");
    }

    @Test
    void whenTheSecondStepFailsNothingIsCreatedAndNoEventIsPublished() throws Exception {
        long id = yearlyIso();
        doThrow(new IllegalStateException("boom")).when(directUrlService).create(any(), any());

        JsonNode error = call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 500);

        assertThat(error.get("key").asText()).isEqualTo("macro.error.stepFailed");
        assertThat(error.get("args")).extracting(JsonNode::asText).containsExactly("2", "Create direct link");
        assertThat(error.get("message").asText()).contains("Step 2").contains("Nothing was created");
        assertThat(assessmentsNamed("ISO 27001")).isEmpty();
        assertThat(recorder.created).isEmpty();

        Mockito.reset(directUrlService);
        call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()), "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 201);
        assertThat(assessmentsNamed("ISO 27001")).hasSize(1);
        assertThat(recorder.created).hasSize(1);
    }

    @Test
    void aMacroWithTwoCreationStepsCreatesBothOrNone() throws Exception {
        long id = createMacro("Twice", assessmentStep("Twice {orgUnit} one"), assessmentStep("Twice {orgUnit} two"), urlStep(null));
        call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()), "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"2\":{\"orgUnit\":" + unitSouth + "}}}"), 201);
        assertThat(assessmentsNamed("Twice")).extracting(Assessment::getName)
                .containsExactlyInAnyOrder("Twice MC Unit North one", "Twice MC Unit South two");
        assertThat(recorder.created).hasSize(2);
    }

    // ---------------------------------------------------------------- personal landing selection

    private List<String> landingNames(JsonNode landing) {
        return names(landing.get("landing"));
    }

    @Test
    void theDefaultLandingListIsAllVisibleMacrosByNameAndCanBeCustomisedAndReset() throws Exception {
        createMacro("banana", assessmentStep("b"));
        createMacro("Apple", assessmentStep("a"));
        createMacro("cherry", assessmentStep("c"));

        JsonNode initial = call(get(LANDING).with(ism()), 200);
        assertThat(initial.get("customised").asBoolean()).isFalse();
        assertThat(landingNames(initial)).containsExactly("Apple", "banana", "cherry");
        assertThat(initial.get("newCount").asInt()).isZero();
        assertThat(initial.get("landing").get(0).get("steps").get(0).get("typeLabel").asText()).isEqualTo("Create assessment");

        long cherry = macros.findByNameIgnoreCase("cherry").orElseThrow().getId();
        long apple = macros.findByNameIgnoreCase("Apple").orElseThrow().getId();
        JsonNode saved = call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[" + cherry + "," + apple + "]}"), 200);
        assertThat(saved.get("customised").asBoolean()).isTrue();
        assertThat(landingNames(saved)).containsExactly("cherry", "Apple");
        assertThat(names(saved.get("macros"))).containsExactly("cherry", "Apple", "banana");
        assertThat(saved.get("macros").get(2).get("selected").asBoolean()).isFalse();
        assertThat(saved.get("macros").get(2).get("isNew").asBoolean()).isFalse();
        assertThat(landingNames(call(get(LANDING).with(ism()), 200))).containsExactly("cherry", "Apple");

        // a macro created later is only reported as new, not added to a customised list
        createMacro("Dates", assessmentStep("d"));
        JsonNode withNew = call(get(LANDING).with(ism()), 200);
        assertThat(landingNames(withNew)).containsExactly("cherry", "Apple");
        assertThat(withNew.get("newCount").asInt()).isEqualTo(1);
        JsonNode dates = StreamSupport.stream(withNew.get("macros").spliterator(), false)
                .filter(m -> m.get("name").asText().equals("Dates")).findFirst().orElseThrow();
        assertThat(dates.get("isNew").asBoolean()).isTrue();
        assertThat(dates.get("selected").asBoolean()).isFalse();

        // saving again acknowledges the new macro
        JsonNode acknowledged = call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[" + cherry + "]}"), 200);
        assertThat(acknowledged.get("newCount").asInt()).isZero();
        assertThat(landingNames(acknowledged)).containsExactly("cherry");

        JsonNode none = call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[]}"), 200);
        assertThat(none.get("customised").asBoolean()).isTrue();
        assertThat(none.get("landing")).isEmpty();
        assertThat(none.get("macros")).hasSize(4);

        JsonNode reset = call(delete(LANDING).with(ism()).with(csrf()), 200);
        assertThat(reset.get("customised").asBoolean()).isFalse();
        assertThat(landingNames(reset)).containsExactly("Apple", "banana", "cherry", "Dates");
    }

    @Test
    void personalSelectionsAreIsolatedBetweenUsersAndRefuseMacrosTheUserCannotRun() throws Exception {
        createMacro("One", assessmentStep("1"));
        createMacro("Two", assessmentStep("2"));
        long one = macros.findByNameIgnoreCase("One").orElseThrow().getId();
        long two = macros.findByNameIgnoreCase("Two").orElseThrow().getId();

        call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[" + two + "]}"), 200);

        JsonNode other = call(get(LANDING).with(ism2()), 200);
        assertThat(other.get("customised").asBoolean()).isFalse();
        assertThat(landingNames(other)).containsExactly("One", "Two");
        assertThat(landingNames(call(get(LANDING).with(admin()), 200))).containsExactly("One", "Two");
        assertThat(landingNames(call(get(LANDING).with(ism()), 200))).containsExactly("Two");

        // another user saving a list does not touch the first one
        call(json(put(LANDING).with(ism2()).with(csrf()), "{\"macroIds\":[" + one + "," + two + "]}"), 200);
        assertThat(landingNames(call(get(LANDING).with(ism()), 200))).containsExactly("Two");
        assertThat(landingNames(call(get(LANDING).with(ism2()), 200))).containsExactly("One", "Two");

        // an assessor sees nothing, cannot select a macro it cannot run, and the list of others stays as it is
        assertThat(landingNames(call(get(LANDING).with(assessor()), 200))).isEmpty();
        JsonNode refused = call(json(put(LANDING).with(assessor()).with(csrf()), "{\"macroIds\":[" + one + "]}"), 400);
        assertThat(refused.get("key").asText()).isEqualTo("macro.error.selectionInvalid");
        assertThat(landingNames(call(get(LANDING).with(assessor()), 200))).isEmpty();
        call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[999999]}"), 400);
        call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":\"1\"}"), 400);
        call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[1],\"userId\":5}"), 400);
        assertThat(landingNames(call(get(LANDING).with(ism()), 200))).containsExactly("Two");
    }

    @Test
    void deletingAMacroRemovesItFromEveryPersonalSelection() throws Exception {
        createMacro("Keep", assessmentStep("k"));
        createMacro("Drop", assessmentStep("d"));
        long keep = macros.findByNameIgnoreCase("Keep").orElseThrow().getId();
        long drop = macros.findByNameIgnoreCase("Drop").orElseThrow().getId();
        call(json(put(LANDING).with(ism()).with(csrf()), "{\"macroIds\":[" + drop + "," + keep + "]}"), 200);
        call(json(put(LANDING).with(ism2()).with(csrf()), "{\"macroIds\":[" + drop + "]}"), 200);
        assertThat(landingRows.count()).isEqualTo(4);

        mockMvc.perform(delete(BASE + "/" + drop).with(admin()).with(csrf())).andExpect(status().isNoContent());

        assertThat(landingRows.findAll()).allSatisfy(row -> assertThat(row.getMacro().getId()).isEqualTo(keep));
        assertThat(landingNames(call(get(LANDING).with(ism()), 200))).containsExactly("Keep");
        assertThat(landingNames(call(get(LANDING).with(ism2()), 200))).isEmpty();
    }
}
