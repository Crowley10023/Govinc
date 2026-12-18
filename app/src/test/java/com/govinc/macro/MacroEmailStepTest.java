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
import com.govinc.macro.model.MacroRepository;
import com.govinc.macro.model.UserLandingMacroRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.service.EmailService;
import com.govinc.user.ExternalIntervieweeService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 section 1a (amendment): optional fields of "create assessment" can be empty, a macro has interviewees, and the
 * step "send e-mail" (automatic or asked recipients, AI or own text with a placeholder for the recipient's name, sent
 * after the commit, personalised per recipient).
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_macro_email;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MacroEmailStepTest {

    private static final String BASE = "/api/macros";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private MacroRepository macros;
    @Autowired private UserLandingMacroRepository landingRows;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private OrgUnitRepository orgUnits;
    @Autowired private UserRepository users;
    @Autowired private ExternalIntervieweeService externalInterviewees;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockBean private EmailService emailService;
    @MockBean private OpenAIUtil openAI;
    @SpyBean private AssessmentDirectUrlService directUrlService;

    private Long catalogA;
    private Long unitNorth;
    private Long userA;
    private Long userB;
    private Long userWithoutEmail;

    private static RequestPostProcessor ism() { return user("em-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor assessor() { return user("em-assessor").roles("ASSESSOR"); }

    private Long saveUser(String name, Role role, String email) {
        User u = new User(name, "Tester", email);
        u.setRole(role);
        return users.save(u).getId();
    }

    @BeforeAll
    void setUp() {
        saveUser("em-ism", Role.INFORMATION_SECURITY_MANAGER, "em-ism@local");
        saveUser("em-assessor", Role.ASSESSOR, "em-assessor@local");
        userA = saveUser("em-user-a", Role.ASSESSOR, "em-user-a@local");
        userB = saveUser("em-user-b", Role.ASSESSOR, "em-user-b@local");
        userWithoutEmail = saveUser("em-user-none", Role.ASSESSOR, null);
        SecurityCatalog a = new SecurityCatalog();
        a.setName("EM Catalog A");
        catalogA = catalogs.save(a).getId();
        OrgUnit north = new OrgUnit();
        north.setName("EM Unit North");
        unitNorth = orgUnits.save(north).getId();
    }

    @BeforeEach
    void clean() {
        landingRows.deleteAll();
        macros.deleteAll();
        assessments.deleteAll();
        Mockito.reset(directUrlService);
    }

    // ---------------------------------------------------------------- helpers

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

    private ObjectNode assessmentStep(String name) {
        return step("CREATE_ASSESSMENT", presets(
                "name", field("FIXED", name),
                "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null),
                "complianceCheck", field("FIXED", null),
                "predecessor", field("FIXED", null),
                "guideVisibleInDirect", field("FIXED", null),
                "orgServices", field("FIXED", null),
                "users", field("FIXED", null)));
    }

    private ObjectNode aiContent() {
        ObjectNode content = mapper.createObjectNode();
        content.put("source", "AI");
        content.put("purpose", "assessment");
        return content;
    }

    private ObjectNode ownContent(String subject, String body) {
        ObjectNode content = mapper.createObjectNode();
        content.put("source", "USER");
        content.put("subject", subject);
        content.put("body", body);
        return content;
    }

    private ObjectNode emailStep(String recipientsMode, String link, ObjectNode content, String contentMode) {
        return step("SEND_EMAIL", presets(
                "recipients", field(recipientsMode, null),
                "linkType", field("FIXED", link),
                "content", field(contentMode, content)));
    }

    private ObjectNode people(List<Long> userIds, String... emailsAndNames) {
        ObjectNode node = mapper.createObjectNode();
        ArrayNode ids = node.putArray("users");
        userIds.forEach(ids::add);
        ArrayNode emails = node.putArray("emails");
        for (int i = 0; i < emailsAndNames.length; i += 2) {
            ObjectNode person = emails.addObject();
            person.put("email", emailsAndNames[i]);
            if (emailsAndNames[i + 1] != null) {
                person.put("name", emailsAndNames[i + 1]);
            }
        }
        return node;
    }

    /** The interviewees (if given) are set as fixed interviewees of every create step, where they now belong. */
    private String macroBody(String name, ObjectNode interviewees, ObjectNode... steps) {
        ObjectNode root = mapper.createObjectNode();
        root.put("name", name);
        root.put("active", true);
        ArrayNode array = root.putArray("steps");
        for (ObjectNode s : steps) {
            if (interviewees != null && "CREATE_ASSESSMENT".equals(s.get("type").asText())) {
                ((ObjectNode) s.get("presets").get("fields")).set("interviewees", field("FIXED", interviewees));
            }
            array.add(s);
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

    private long create(String body) throws Exception {
        return call(json(post(BASE).with(ism()).with(csrf()), body), 201).get("id").asLong();
    }

    private JsonNode run(long id, String body, int expectedStatus) throws Exception {
        return call(json(post(BASE + "/" + id + "/run").with(ism()).with(csrf()), body), expectedStatus);
    }

    private List<String> issueKeys(JsonNode error) {
        return StreamSupport.stream(error.get("issues").spliterator(), false).map(i -> i.get("key").asText()).toList();
    }

    private List<Assessment> assessmentsNamed(String prefix) {
        return new TransactionTemplate(transactionManager).execute(s -> assessments.findAll().stream()
                .filter(a -> a.getName() != null && a.getName().startsWith(prefix)).toList());
    }

    private String answersOrgUnit(String extra) {
        return "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}" + (extra == null ? "" : "," + extra) + "}}";
    }

    // ---------------------------------------------------------------- 1. empty optional fields

    @Test
    void optionalFieldsCanBeEmptyWhileTheCatalogAndTheOrganizationalUnitAreAsked() throws Exception {
        ObjectNode create = step("CREATE_ASSESSMENT", presets(
                "name", field("FIXED", "Empty fields {orgUnit}"),
                "catalog", field("ASK", null),
                "orgUnit", field("ASK", null),
                "complianceCheck", field("FIXED", null),
                "predecessor", field("FIXED", null),
                "guideVisibleInDirect", field("FIXED", null),
                "orgServices", field("FIXED", null),
                "users", field("FIXED", null)));
        long id = create(macroBody("Empty optional", null, create));

        JsonNode wizard = call(get(BASE + "/" + id + "/wizard").with(ism()), 200);
        assertThat(StreamSupport.stream(wizard.get("questions").spliterator(), false).map(q -> q.get("field").asText()))
                .containsExactly("catalog", "orgUnit");
        assertThat(StreamSupport.stream(wizard.get("fixed").spliterator(), false).map(f -> f.get("field").asText()))
                .contains("complianceCheck", "predecessor", "orgServices");

        JsonNode preview = call(json(post(BASE + "/" + id + "/preview").with(ism()).with(csrf()),
                "{\"answers\":{\"1\":{\"catalog\":" + catalogA + ",\"orgUnit\":" + unitNorth + "}}}"), 200);
        assertThat(preview.get("valid").asBoolean()).isTrue();
        JsonNode values = preview.get("steps").get(0).get("values");
        for (JsonNode value : values) {
            if (List.of("complianceCheck", "predecessor", "orgServices").contains(value.get("field").asText())) {
                assertThat(value.get("mode").asText()).isEqualTo("FIXED");
                assertThat(value.get("display").isNull()).as(value.get("field").asText()).isTrue();
            }
        }

        JsonNode result = run(id, "{\"answers\":{\"1\":{\"catalog\":" + catalogA + ",\"orgUnit\":" + unitNorth + "}}}", 201);
        long assessmentId = result.get("steps").get(0).get("data").get("assessmentId").asLong();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment created = assessments.findById(assessmentId).orElseThrow();
            assertThat(created.getComplianceCheck()).isNull();
            assertThat(created.getPredecessor()).isNull();
            assertThat(created.getOrgServices()).isEmpty();
        });
    }

    // ---------------------------------------------------------------- 2. interviewees

    @Test
    void aCreateStepHasInterviewees_usersAndFreeEntries() throws Exception {
        long id = create(macroBody("With interviewees", people(List.of(userA), "Pat@Example.org", "Pat Partner", "second@example.org", null),
                assessmentStep("Interviewed {orgUnit}")));
        JsonNode detail = call(get(BASE + "/" + id).with(ism()), 200);
        JsonNode stored = detail.get("steps").get(0).get("presets").get("fields").get("interviewees").get("value");
        assertThat(stored.get("users")).extracting(JsonNode::asLong).containsExactly(userA);
        assertThat(stored.get("emails")).hasSize(2);
        assertThat(stored.get("emails").get(0).get("name").asText()).isEqualTo("Pat Partner");
        assertThat(detail.get("steps").get(0).get("labels").get("interviewees").get(String.valueOf(userA)).asText()).isEqualTo("em-user-a Tester");
        assertThat(detail.get("valid").asBoolean()).isTrue();

        JsonNode result = run(id, answersOrgUnit(null), 201);
        long assessmentId = result.get("steps").get(0).get("data").get("assessmentId").asLong();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment created = assessments.findById(assessmentId).orElseThrow();
            assertThat(created.getInterviewees()).extracting(User::getId).containsExactly(userA);
            assertThat(created.getExternalInterviewees()).extracting(e -> e.getEmail().toLowerCase())
                    .containsExactlyInAnyOrder("pat@example.org", "second@example.org");
        });
    }

    @Test
    void directoryIntervieweesAreProvisionedOnlyOnRunAndAssignedWithoutChangingExistingRoles() throws Exception {
        User existing = new User("Directory", "Existing", "Existing.Directory@example.org");
        existing.setRole(Role.ASSESSMENT_DELEGATE);
        Long existingId = users.save(existing).getId();
        ObjectNode interviewees = people(List.of());
        ArrayNode directory = interviewees.putArray("directoryUsers");
        directory.addObject().put("email", "new.directory@example.org")
                .put("displayName", "Taylor New").put("givenName", "Taylor").put("surname", "New");
        directory.addObject().put("email", "existing.directory@example.org").put("displayName", "Directory Existing");
        ObjectNode createStep = assessmentStep("Directory interviewees");
        ((ObjectNode) createStep.get("presets").get("fields")).set("interviewees", field("ASK", null));
        long id = create(macroBody("Directory user provisioning", null, createStep,
                emailStep("FIXED", "internal", ownContent("Assessment link", "Please review."), "FIXED")));
        ObjectNode body = mapper.createObjectNode();
        ObjectNode answers = body.putObject("answers").putObject("1");
        answers.put("orgUnit", unitNorth);
        answers.set("interviewees", interviewees);

        JsonNode preview = call(json(post(BASE + "/" + id + "/preview").with(ism()).with(csrf()),
                body.toString()), 200);
        assertThat(preview.get("valid").asBoolean()).isTrue();
        assertThat(users.findByEmailIgnoreCase("new.directory@example.org")).isEmpty();
        JsonNode result = run(id, body.toString(), 201);
        long assessmentId = result.get("steps").get(0).get("data").get("assessmentId").asLong();
        User created = users.findByEmailIgnoreCase("new.directory@example.org").orElseThrow();
        assertThat(created.getRole()).isEqualTo(Role.ASSESSOR);
        assertThat(created.getFirstName()).isEqualTo("Taylor");
        assertThat(created.getLastName()).isEqualTo("New");
        assertThat(users.findByEmailIgnoreCase("existing.directory@example.org").orElseThrow().getRole())
                .isEqualTo(Role.ASSESSMENT_DELEGATE);
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment assessment = assessments.findById(assessmentId).orElseThrow();
            assertThat(assessment.getUsers()).extracting(User::getId).contains(created.getId(), existingId);
            assertThat(assessment.getInterviewees()).extracting(User::getId).contains(created.getId(), existingId);
            assertThat(assessment.getExternalInterviewees()).isEmpty();
        });
        verify(emailService).sendEmail(eq("em-ism@local"), eq(List.of("new.directory@example.org")), anyString(), anyString());
    }

    @Test
    void directoryUserCreationRollsBackWhenALaterStepFails() throws Exception {
        ObjectNode interviewees = people(List.of());
        interviewees.putArray("directoryUsers").addObject()
                .put("email", "rollback.directory@example.org").put("displayName", "Rollback User");
        long id = create(macroBody("Directory rollback", interviewees, assessmentStep("Directory rollback"),
                step("CREATE_DIRECT_URL", presets("expiryDays", field("ASK", null)))));
        doThrow(new IllegalStateException("boom")).when(directUrlService).create(any(), any());
        run(id, answersOrgUnit(null), 500);
        assertThat(users.findByEmailIgnoreCase("rollback.directory@example.org")).isEmpty();
        assertThat(assessmentsNamed("Directory rollback")).isEmpty();
    }

    @Test
    void directoryRecipientMustAlsoBeAnAssessmentInterviewee() throws Exception {
        ObjectNode createStep = assessmentStep("Directory recipient");
        long id = create(macroBody("Unassigned directory recipient", null, createStep,
                emailStep("ASK", "internal", ownContent("S", "B"), "FIXED")));
        String answers = "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth
                + "},\"2\":{\"recipients\":{\"directoryUsers\":[{\"email\":\"unassigned@example.org\"}]}}}}";
        JsonNode error = run(id, answers, 422);
        assertThat(issueKeys(error)).contains("macro.validation.recipientsShape");
        assertThat(users.findByEmailIgnoreCase("unassigned@example.org")).isEmpty();
    }

    @Test
    void invalidIntervieweesAreRejected() throws Exception {
        List<ObjectNode> invalid = new ArrayList<>();
        invalid.add(people(List.of(), "not-an-address", null));
        invalid.add(people(List.of(987654L)));
        ObjectNode many = people(List.of());
        for (int i = 0; i < 101; i++) {
            many.withArray("emails").addObject().put("email", "p" + i + "@example.org");
        }
        invalid.add(many);
        ObjectNode longName = people(List.of(), "ok@example.org", "n".repeat(101));
        invalid.add(longName);
        ObjectNode unknownProperty = people(List.of());
        unknownProperty.put("phone", "123");
        invalid.add(unknownProperty);
        for (ObjectNode interviewees : invalid) {
            JsonNode error = call(json(post(BASE).with(ism()).with(csrf()), macroBody("Bad people", interviewees, assessmentStep("x"))), 422);
            assertThat(error.get("issues").get(0).get("field").asText()).isEqualTo("interviewees");
            assertThat(error.get("issues").get(0).get("step").asInt()).isEqualTo(1);
        }
        assertThat(macros.count()).isZero();
    }

    @Test
    void aMacroWhoseIntervieweeUserWasDeletedIsInvalid() throws Exception {
        Long doomed = saveUser("em-doomed", Role.ASSESSOR, "em-doomed@local");
        long id = create(macroBody("Doomed people", people(List.of(doomed)), assessmentStep("x")));
        users.deleteById(doomed);
        JsonNode detail = call(get(BASE + "/" + id).with(ism()), 200);
        assertThat(detail.get("valid").asBoolean()).isFalse();
        assertThat(detail.get("issues").get(0).get("key").asText()).isEqualTo("macro.validation.entityMissing");
        assertThat(detail.get("issues").get(0).get("field").asText()).isEqualTo("interviewees");
    }

    @Test
    void automaticRecipientsNeedInterviewees_askedOrSetInTheCreateStep() throws Exception {
        ObjectNode ownText = ownContent("Subject", "Dear {recipientName}");
        for (String mode : List.of("ASK", "FIXED_VALUE", "DEFAULT_VALUE")) {
            ObjectNode create = assessmentStep("Mode " + mode);
            ObjectNode createFields = (ObjectNode) create.get("presets").get("fields");
            createFields.set("interviewees", mode.equals("ASK") ? field("ASK", null)
                    : field(mode.substring(0, mode.indexOf('_')), people(List.of(userA))));
            create(macroBody("Automatic " + mode, null, create, emailStep("FIXED", "external", ownText, "FIXED")));
        }
        // empty (FIXED without value) or no field at all: refused
        ObjectNode empty = assessmentStep("x");
        ((ObjectNode) empty.get("presets").get("fields")).set("interviewees", field("FIXED", null));
        JsonNode error = call(json(post(BASE).with(ism()).with(csrf()),
                macroBody("Automatic empty", null, empty, emailStep("FIXED", "external", ownText, "FIXED"))), 422);
        assertThat(issueKeys(error)).contains("macro.validation.recipientsNeedInterviewees");
    }

    @Test
    void whenTheIntervieweesAreAskedAndTheRecipientsAreAutomaticAtLeastOneIntervieweeIsRequired() throws Exception {
        ObjectNode create = assessmentStep("Asked {orgUnit}");
        ((ObjectNode) create.get("presets").get("fields")).set("interviewees", field("ASK", null));
        long id = create(macroBody("Asked interviewees", null, create, emailStep("FIXED", "external", ownContent("S", "B {assessmentLink}"), "FIXED")));

        JsonNode wizard = call(get(BASE + "/" + id + "/wizard").with(ism()), 200);
        JsonNode question = StreamSupport.stream(wizard.get("questions").spliterator(), false)
                .filter(q -> q.get("field").asText().equals("interviewees")).findFirst().orElseThrow();
        assertThat(question.get("required").asBoolean()).isTrue();
        assertThat(StreamSupport.stream(wizard.get("questions").spliterator(), false).map(q -> q.get("field").asText()))
                .as("the automatic recipients are not asked").doesNotContain("recipients");

        JsonNode none = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"interviewees\":{\"users\":[],\"emails\":[]}}}}", 422);
        assertThat(issueKeys(none)).contains("macro.validation.intervieweesRequired");
        assertThat(assessmentsNamed("Asked")).isEmpty();

        JsonNode result = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + ",\"interviewees\":{\"users\":[" + userA + "," + userB
                + "],\"emails\":[{\"email\":\"guest@example.org\"}]}}}}", 201);
        assertThat(result.get("steps").get(1).get("data").get("recipientCount").asInt()).isEqualTo(3);
        verify(emailService).sendEmail(eq("em-ism@local"), eq(List.of("em-user-a@local")), anyString(), anyString());
        verify(emailService).sendEmail(eq("em-ism@local"), eq(List.of("em-user-b@local")), anyString(), anyString());
        verify(emailService).sendEmail(eq("em-ism@local"), eq(List.of("guest@example.org")), anyString(), anyString());
    }

    // ---------------------------------------------------------------- 3. validation of the e-mail step

    @Test
    void theEmailStepIsValidatedWhenTheMacroIsSaved() throws Exception {
        ObjectNode ownText = ownContent("Subject", "Dear {recipientName}");
        record Case(String key, String body) { }
        List<Case> cases = List.of(
                new Case("macro.validation.needsEarlierStep",
                        macroBody("A", people(List.of(userA)), emailStep("FIXED", "external", ownText, "FIXED"), assessmentStep("x"))),
                new Case("macro.validation.recipientsNeedInterviewees",
                        macroBody("B", null, assessmentStep("x"), emailStep("FIXED", "external", ownText, "FIXED"))),
                new Case("macro.validation.modeNotAllowed",
                        macroBody("C", people(List.of(userA)), assessmentStep("x"), step("SEND_EMAIL", presets(
                                "recipients", field("DEFAULT", people(List.of(userA))), "linkType", field("FIXED", "external"),
                                "content", field("FIXED", ownText))))),
                new Case("macro.validation.internalLinkNeedsUsers",
                        macroBody("D", people(List.of(userA), "free@example.org", null), assessmentStep("x"),
                                emailStep("FIXED", "internal", ownText, "FIXED"))),
                new Case("macro.validation.contentTextRequired",
                        macroBody("E", people(List.of(userA)), assessmentStep("x"),
                                emailStep("FIXED", "external", ownContent("Only a subject", ""), "FIXED"))),
                new Case("macro.validation.choiceInvalid",
                        macroBody("F", people(List.of(userA)), assessmentStep("x"),
                                emailStep("FIXED", "carrier-pigeon", ownText, "FIXED"))),
                new Case("macro.validation.contentShape",
                        macroBody("G", people(List.of(userA)), assessmentStep("x"),
                                emailStep("FIXED", "external", mapper.createObjectNode().put("source", "ROBOT"), "FIXED"))));
        for (Case c : cases) {
            JsonNode error = call(json(post(BASE).with(ism()).with(csrf()), c.body()), 422);
            assertThat(issueKeys(error)).as(c.key()).contains(c.key());
        }
        assertThat(macros.count()).isZero();

        // ask the user needs no interviewees; an AI text needs no text in the preset
        create(macroBody("Ask", null, assessmentStep("x"), emailStep("ASK", "external", aiContent(), "FIXED")));
    }

    // ---------------------------------------------------------------- 4. running

    @Test
    void automaticMailsGoToEveryIntervieweeAfterTheCommitWithTheirOwnName() throws Exception {
        long id = create(macroBody("Automatic mails",
                people(List.of(userA), "partner@example.org", "Pat Partner", "nameless@example.org", null),
                assessmentStep("Mail {orgUnit}"), emailStep("FIXED", "external", aiContent(), "FIXED")));

        AtomicInteger committedWhenSent = new AtomicInteger(-1);
        doAnswer(invocation -> {
            committedWhenSent.set(assessmentsNamed("Mail ").size());
            return null;
        }).when(emailService).sendEmail(anyString(), any(), anyString(), anyString());

        JsonNode wizard = call(get(BASE + "/" + id + "/wizard").with(ism()), 200);
        assertThat(StreamSupport.stream(wizard.get("questions").spliterator(), false).map(q -> q.get("field").asText()))
                .as("an AI text is always shown as a preview, the fixed recipients are not asked")
                .containsExactly("orgUnit", "content");
        assertThat(StreamSupport.stream(wizard.get("fixed").spliterator(), false).map(f -> f.get("field").asText()))
                .contains("recipients", "linkType", "name", "catalog");

        String draft = "\"content\":{\"subject\":\"Join {assessmentName}\",\"body\":\"Dear {recipientName},\\n\\nplease open {assessmentLink}\\n\\n{senderName}\"}";
        JsonNode result = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"2\":{" + draft + "}}}", 201);

        JsonNode data = result.get("steps").get(1).get("data");
        assertThat(data.get("recipientCount").asInt()).isEqualTo(3);
        assertThat(data.get("sent").asInt()).isEqualTo(3);
        assertThat(data.get("failed")).isEmpty();
        assertThat(committedWhenSent.get()).as("mails are sent after the commit").isEqualTo(1);

        ArgumentCaptor<List<String>> to = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailService, times(3)).sendEmail(eq("em-ism@local"), to.capture(), subject.capture(), body.capture());
        assertThat(to.getAllValues()).containsExactly(List.of("em-user-a@local"), List.of("partner@example.org"), List.of("nameless@example.org"));
        assertThat(subject.getAllValues()).allMatch(s -> s.equals("Join Mail EM Unit North"));
        assertThat(body.getAllValues().get(0)).startsWith("Dear em-user-a Tester,").contains("em-ism Tester");
        assertThat(body.getAllValues().get(1)).startsWith("Dear Pat Partner,");
        assertThat(body.getAllValues().get(2)).startsWith("Dear colleague,");
        for (String text : body.getAllValues()) {
            assertThat(text).doesNotContain("{recipientName}").doesNotContain("{assessmentLink}")
                    .containsPattern("<a href=\"http://localhost/assessment-direct/\\d{100}\">");
        }

        long assessmentId = result.get("steps").get(0).get("data").get("assessmentId").asLong();
        assertThat(externalInterviewees.getEmails(assessmentId)).containsExactly("nameless@example.org", "partner@example.org");
    }

    @Test
    void anAskedRecipientListIsNotPrefilledByTheServerAndOwnTextIsEscaped() throws Exception {
        long id = create(macroBody("Asked mails", people(List.of(userA, userB)),
                assessmentStep("Asked {orgUnit}"), emailStep("ASK", "internal", ownContent("Hello <b>{recipientName}</b>",
                        "Hi {recipientName} <script>alert(1)</script> & {assessmentName}\nLink: {assessmentLink}"), "FIXED")));

        JsonNode wizard = call(get(BASE + "/" + id + "/wizard").with(ism()), 200);
        JsonNode recipientsQuestion = StreamSupport.stream(wizard.get("questions").spliterator(), false)
                .filter(q -> q.get("field").asText().equals("recipients")).findFirst().orElseThrow();
        assertThat(recipientsQuestion.get("mode").asText()).isEqualTo("ASK");
        assertThat(recipientsQuestion.get("kind").asText()).isEqualTo("RECIPIENTS");
        assertThat(recipientsQuestion.get("default").isNull()).as("the wizard proposes the interviewees of the create step").isTrue();
        JsonNode fixedInterviewees = StreamSupport.stream(wizard.get("fixed").spliterator(), false)
                .filter(q -> q.get("field").asText().equals("interviewees")).findFirst().orElseThrow();
        assertThat(fixedInterviewees.get("value").get("users")).extracting(JsonNode::asLong).containsExactly(userA, userB);
        assertThat(fixedInterviewees.get("labels").get(String.valueOf(userA)).asText()).isEqualTo("em-user-a Tester");
        JsonNode link = StreamSupport.stream(wizard.get("fixed").spliterator(), false)
                .filter(q -> q.get("field").asText().equals("linkType")).findFirst().orElseThrow();
        assertThat(link.get("options")).extracting(o -> o.get("value").asText()).containsExactly("internal", "external");

        // nobody chosen: refused before anything is created
        JsonNode none = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"2\":{\"recipients\":{\"users\":[],\"emails\":[]}}}}", 422);
        assertThat(issueKeys(none)).contains("macro.validation.fieldRequired");
        assertThat(assessmentsNamed("Asked")).isEmpty();

        JsonNode result = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"2\":{\"recipients\":{\"users\":[" + userB + "],\"emails\":[]}}}}", 201);
        assertThat(result.get("steps").get(1).get("data").get("sent").asInt()).isEqualTo(1);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendEmail(eq("em-ism@local"), eq(List.of("em-user-b@local")), subject.capture(), body.capture());
        assertThat(subject.getValue()).isEqualTo("Hello <b>em-user-b Tester</b>");
        assertThat(body.getValue()).contains("&lt;script&gt;alert(1)&lt;/script&gt;").contains("&amp; Asked EM Unit North")
                .doesNotContain("<script>").contains("<a href=\"http://localhost/assessment/");
    }

    @Test
    void theInternalLinkIsRefusedForPeopleWhoCannotLogInAndNothingIsCreated() throws Exception {
        long id = create(macroBody("Internal only", null, assessmentStep("Internal {orgUnit}"),
                emailStep("ASK", "internal", ownContent("S", "B {assessmentLink}"), "FIXED")));
        JsonNode error = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"2\":{\"recipients\":{\"users\":[" + userA
                + "],\"emails\":[{\"email\":\"stranger@example.org\"}]}}}}", 422);
        assertThat(issueKeys(error)).contains("macro.validation.internalLinkRestricted");
        assertThat(error.get("issues").get(0).get("message").asText()).contains("stranger@example.org");
        assertThat(assessmentsNamed("Internal")).isEmpty();
        verify(emailService, never()).sendEmail(any(), any(), any(), any());

        JsonNode noAddress = run(id, "{\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "},\"2\":{\"recipients\":{\"users\":[" + userWithoutEmail
                + "],\"emails\":[]}}}}", 422);
        assertThat(issueKeys(noAddress)).contains("macro.validation.recipientNoEmail");
    }

    @Test
    void theAiWritesTheTextOnRunWhenNoDraftWasSent() throws Exception {
        when(openAI.askAI(anyString(), eq(false))).thenReturn("{\"subject\":\"Please join {assessmentName}\",\"body\":\"Dear {recipientName},\\n{assessmentLink}\"}");
        long id = create(macroBody("Ai on run", people(List.of(userA)), assessmentStep("Ai {orgUnit}"),
                emailStep("FIXED", "internal", aiContent(), "FIXED")));
        run(id, answersOrgUnit(null), 201);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendEmail(eq("em-ism@local"), eq(List.of("em-user-a@local")), subject.capture(), any());
        assertThat(subject.getValue()).isEqualTo("Please join Ai EM Unit North");
    }

    @Test
    void aDeliveryErrorAfterTheCommitIsReportedAndDoesNotUndoTheMacro() throws Exception {
        long id = create(macroBody("Smtp down", people(List.of(userA, userB)), assessmentStep("Down {orgUnit}"),
                emailStep("FIXED", "internal", ownContent("S", "B {assessmentLink}"), "FIXED")));
        doThrow(new IllegalStateException("smtp down")).when(emailService)
                .sendEmail(any(), eq(List.of("em-user-a@local")), any(), any());
        JsonNode data = run(id, answersOrgUnit(null), 201).get("steps").get(1).get("data");
        assertThat(data.get("sent").asInt()).isEqualTo(1);
        assertThat(data.get("failed")).hasSize(1);
        assertThat(data.get("failed").get(0).asText()).startsWith("em-user-a@local").contains("smtp down");
        assertThat(assessmentsNamed("Down")).hasSize(1);
    }

    @Test
    void whenALaterStepFailsNoMailIsSent() throws Exception {
        long id = create(macroBody("Mail then url", people(List.of(userA)), assessmentStep("Late {orgUnit}"),
                emailStep("FIXED", "internal", ownContent("S", "B {assessmentLink}"), "FIXED"),
                step("CREATE_DIRECT_URL", presets("expiryDays", field("ASK", null)))));
        doThrow(new IllegalStateException("boom")).when(directUrlService).create(any(), any());
        run(id, answersOrgUnit(null), 500);
        assertThat(assessmentsNamed("Late")).isEmpty();
        verify(emailService, never()).sendEmail(any(), any(), any(), any());
    }

    @Test
    void mailsThatCannotBeDeliveredAreRefusedBeforeAnythingIsCreated() throws Exception {
        long id = create(macroBody("Domain", people(List.of(userA)), assessmentStep("Domain {orgUnit}"),
                emailStep("FIXED", "internal", ownContent("S", "B {assessmentLink}"), "FIXED")));
        doThrow(new IllegalArgumentException("Recipient address 'em-user-a@local' is not in the allowed domain '@corp.example'."))
                .when(emailService).checkDeliverable(any());
        JsonNode error = run(id, answersOrgUnit(null), 422);
        assertThat(issueKeys(error)).contains("macro.validation.emailNotDeliverable");
        assertThat(error.get("issues").get(0).get("message").asText()).contains("@corp.example");
        assertThat(assessmentsNamed("Domain")).isEmpty();
    }

    // ---------------------------------------------------------------- 5. AI preview and rights

    @Test
    void theAiDraftHasPlaceholdersAndNoMarkupAndIsBuiltForTheAssessmentToBeCreated() throws Exception {
        when(openAI.askAI(anyString(), eq(false))).thenReturn("{\"subject\":\"Join {assessmentName}\",\"body\":\"<p>Dear {recipientName},</p><p>{assessmentLink}</p>\"}");
        long id = create(macroBody("Preview", people(List.of(userA)), assessmentStep("Preview {orgUnit}"),
                emailStep("FIXED", "external", aiContent(), "FIXED")));

        JsonNode draft = call(json(post(BASE + "/" + id + "/email-draft").with(ism()).with(csrf()),
                "{\"step\":2,\"purpose\":\"checking\",\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 200);
        assertThat(draft.get("subject").asText()).isEqualTo("Join {assessmentName}");
        assertThat(draft.get("body").asText()).isEqualTo("Dear {recipientName},\n\n{assessmentLink}");
        assertThat(draft.get("purpose").asText()).isEqualTo("checking");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(openAI).askAI(prompt.capture(), eq(false));
        assertThat(prompt.getValue()).contains("Assessment name: Preview EM Unit North").contains("Security catalog: EM Catalog A")
                .contains("{recipientName}").contains("{assessmentLink}").contains("review and check");
        assertThat(assessmentsNamed("Preview")).isEmpty();
        verify(emailService, never()).sendEmail(any(), any(), any(), any());

        call(json(post(BASE + "/" + id + "/email-draft").with(ism()).with(csrf()), "{\"step\":1,\"answers\":{}}"), 400);
        call(json(post(BASE + "/" + id + "/email-draft").with(ism()).with(csrf()), "{\"answers\":{}}"), 400);
    }

    @Test
    void theAiDraftReportsAnUnavailableAiWithoutDetails() throws Exception {
        when(openAI.askAI(anyString(), eq(false))).thenReturn("No AI provider configured. Please configure a provider in AI settings.");
        long id = create(macroBody("No ai", people(List.of(userA)), assessmentStep("No ai {orgUnit}"),
                emailStep("FIXED", "external", aiContent(), "FIXED")));
        JsonNode error = call(json(post(BASE + "/" + id + "/email-draft").with(ism()).with(csrf()),
                "{\"step\":2,\"answers\":{\"1\":{\"orgUnit\":" + unitNorth + "}}}"), 503);
        assertThat(error.get("key").asText()).isEqualTo("macro.error.aiUnavailable");
    }

    @Test
    void usersWhoMayNotSendMailsNeitherSeeNorRunNorDraft() throws Exception {
        long id = create(macroBody("Rights", people(List.of(userA)), assessmentStep("Rights {orgUnit}"),
                emailStep("FIXED", "internal", ownContent("S", "B {assessmentLink}"), "FIXED")));
        call(json(post(BASE + "/" + id + "/email-draft").with(assessor()).with(csrf()), "{\"step\":2,\"answers\":{}}"), 403);
        call(json(post(BASE + "/" + id + "/run").with(assessor()).with(csrf()), answersOrgUnit(null)), 403);
        assertThat(call(get(BASE + "/visible").with(assessor()), 200)).isEmpty();
        assertThat(call(get(BASE + "/visible").with(ism()), 200)).hasSize(1);
        mockMvc.perform(post(BASE + "/" + id + "/email-draft").with(ism())).andExpect(status().isForbidden());
        verify(emailService, never()).sendEmail(any(), any(), any(), any());
        verify(openAI, never()).askAI(anyString(), Mockito.anyBoolean());
    }
}
