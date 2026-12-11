package com.govinc.assessment;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.docimport.AiUpdateAudit;
import com.govinc.assessment.docimport.AiUpdateAuditRepository;
import com.govinc.assessment.docimport.SourceUpdateEngine;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.ExternalInterviewee;
import com.govinc.user.ExternalIntervieweeRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import com.govinc.util.websearch.WebSearchResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 1.4, "Check internet": visibility and rights, availability, the subject dialog's server checks, masking of
 * people in the comments sent, the grounding rules, the audit record and the log. The AI layer (including the web search
 * tool call) is a recording mock; the provider adapters are covered by {@code WebSearchAdaptersTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:webupdate;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WebUpdateRunTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ExternalIntervieweeRepository externalIntervieweeRepository;
    @Autowired private OrgUnitRepository orgUnitRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentImportService importService;
    @Autowired private AiUpdateAuditRepository auditRepository;
    @Autowired private SourceUpdateEngine engine;
    @MockBean private OpenAIUtil openAIUtil;

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> webPrompts = new CopyOnWriteArrayList<>();
    private final AtomicInteger day = new AtomicInteger();
    private SecurityCatalog catalog;
    private OrgUnit orgUnit;
    private Long partly;
    private Long full;
    private List<Long> c;

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");
    private static final RequestPostProcessor ISM = user("ism").roles("INFORMATION_SECURITY_MANAGER");
    private static final RequestPostProcessor ASSESSOR = user("assessor").roles("ASSESSOR");
    private static final RequestPostProcessor DELEGATE = user("delegate").roles("ASSESSMENT_DELEGATE");
    private static final Pattern CONTROL_LINE = Pattern.compile("(?m)^- id=(\\d+) \\|");
    private static final String CERT = "https://acme.example/security/iso27001";
    private static final String PAGE_MARKER = "PAGE-CONTENT-MARKER-4711";

    private User person(String first, String last, String email, Role role) {
        User existing = userRepository.findByEmail(email).orElse(null);
        if (existing != null) return existing;
        User u = new User(first, last, email);
        u.setRole(role);
        return userRepository.save(u);
    }

    @BeforeAll
    void setUp() {
        person("admin", "", "admin@example.com", Role.ADMIN);
        person("Ines", "Security", "ism@local", Role.INFORMATION_SECURITY_MANAGER);
        person("Arno", "Assessor", "assessor@local", Role.ASSESSOR);
        person("Dana", "Delegate", "delegate@local", Role.ASSESSMENT_DELEGATE);
        User leader = person("Lena", "Leader", "lena.leader@example.com", Role.ORGANISATION_TEAM_LEADER);
        person("Ivo", "Interviewee", "ivo.interviewee@example.com", Role.ASSESSMENT_DELEGATE);
        externalIntervieweeRepository.save(new ExternalInterviewee("external.contact@vendor.example"));
        orgUnit = orgUnitRepository.save(new OrgUnit("Acme Supplier GmbH", null, leader));

        MaturityAnswer a0 = maturityAnswerRepository.save(answer("Not implemented", 0));
        MaturityAnswer a1 = maturityAnswerRepository.save(answer("Partly implemented", 50));
        MaturityAnswer a2 = maturityAnswerRepository.save(answer("Implemented", 100));
        partly = a1.getId();
        full = a2.getId();
        MaturityModel model = new MaturityModel();
        model.setName("Web update model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(a0, a1, a2)));
        model = maturityModelRepository.save(model);
        List<SecurityControl> controls = new ArrayList<>();
        String[] names = { "Certification", "Backup", "Visitor management", "Encryption", "Logging" };
        for (int i = 0; i < names.length; i++) controls.add(controlRepository.save(new SecurityControl(names[i], "Detail of " + names[i], "WEB-" + (i + 1))));
        c = controls.stream().map(SecurityControl::getId).toList();
        catalog = new SecurityCatalog();
        catalog.setName("Web update catalog");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(controls));
        catalog = catalogRepository.save(catalog);
    }

    private static MaturityAnswer answer(String name, int rating) {
        MaturityAnswer a = new MaturityAnswer(name, name + " description");
        a.setRating(rating);
        return a;
    }

    @BeforeEach
    void supportedByDefault() {
        webPrompts.clear();
        // every test starts a fresh "day" for the per-day limit
        LocalDate today = LocalDate.of(2030, 1, 1).plusDays(day.incrementAndGet());
        engine.setToday(() -> today);
        when(openAIUtil.webSearchStatus()).thenReturn(OpenAIUtil.WebSearchStatus.AVAILABLE);
        when(openAIUtil.activeProviderInfo()).thenReturn(new OpenAIUtil.ProviderInfo("openai", "Mock OpenAI", "gpt-test"));
    }

    private Long newAssessment() {
        Assessment assessment = new Assessment(catalog, LocalDate.now(), "Supplier review " + System.nanoTime(), AssessmentStatus.OPEN);
        assessment.setOrgUnit(orgUnit);
        Set<User> assigned = new HashSet<>();
        assigned.add(userRepository.findByEmail("assessor@local").orElseThrow());
        assigned.add(userRepository.findByEmail("delegate@local").orElseThrow());
        assessment.setUsers(assigned);
        return assessmentRepository.save(assessment).getId();
    }

    private void web(Function<String, WebSearchResult> script) {
        when(openAIUtil.askWithWebSearch(anyString(), anyInt())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(0);
            webPrompts.add(prompt);
            return script.apply(prompt);
        });
    }

    private static List<Long> controlsIn(String prompt) {
        List<Long> ids = new ArrayList<>();
        Matcher m = CONTROL_LINE.matcher(prompt);
        while (m.find()) ids.add(Long.parseLong(m.group(1)));
        return ids;
    }

    private static JSONObject compiled(long controlId, Long answerId, double confidence, String comment, String note, String... sources) {
        JSONObject o = new JSONObject().put("controlId", controlId).put("answerId", answerId == null ? JSONObject.NULL : answerId)
                .put("confidence", confidence).put("conflict", false).put("logNote", note).put("shortenedReason", "").put("sources", new JSONArray(List.of(sources)));
        if (comment != null) o.put("comment", comment);
        return o;
    }

    private static WebSearchResult answerFor(String prompt, Map<Long, JSONObject> byControl, String... citedUrls) {
        JSONArray array = new JSONArray();
        for (long id : controlsIn(prompt)) {
            array.put(byControl.getOrDefault(id, compiled(id, null, 0.0, null, "not found")));
        }
        List<WebSearchResult.Citation> citations = new ArrayList<>();
        for (String url : citedUrls) citations.add(new WebSearchResult.Citation(url, "Page " + url));
        return new WebSearchResult(array.toString() + " " + PAGE_MARKER, citations, 2);
    }

    private JsonNode json(ResultActions actions, int expectedStatus) throws Exception {
        return mapper.readTree(actions.andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ResultActions startWeb(Long aid, RequestPostProcessor who, boolean orgUnitOn, boolean nameOn, String freeText) throws Exception {
        String body = new JSONObject().put("useOrgUnit", orgUnitOn).put("useAssessmentName", nameOn).put("freeText", freeText).toString();
        return mockMvc.perform(post("/assessment/{id}/import/web", aid).with(csrf()).with(who).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode runWeb(Long aid, boolean orgUnitOn, boolean nameOn, String freeText) throws Exception {
        String jobId = json(startWeb(aid, ISM, orgUnitOn, nameOn, freeText), 202).get("jobId").asText();
        for (int i = 0; i < 300; i++) {
            JsonNode job = json(mockMvc.perform(get("/assessment/{id}/import/jobs/{job}", aid, jobId).with(ISM)), 200);
            if (List.of("DONE", "FAILED", "CANCELLED").contains(job.get("state").asText())) return job;
            Thread.sleep(100);
        }
        throw new AssertionError("job did not finish");
    }

    private void seed(Long aid, long controlId, Long answerId, String comment) throws Exception {
        JSONObject item = new JSONObject().put("controlId", controlId).put("answerId", answerId == null ? JSONObject.NULL : answerId).put("comment", comment);
        mockMvc.perform(post("/assessment/{id}/import/apply", aid).with(csrf()).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content(new JSONObject().put("overwrite", true).put("items", new JSONArray().put(item)).toString())).andExpect(status().isOk());
    }

    private com.govinc.assessment.docimport.DocumentAnalyzer.Existing stored(Long aid, long controlId) {
        return importService.existingOf(aid).get(controlId);
    }

    private static JsonNode result(JsonNode job, long controlId) {
        for (JsonNode r : job.get("results")) if (r.get("controlId").asLong() == controlId) return r;
        throw new AssertionError("no result for control " + controlId);
    }

    // ---- visibility, availability, input checks ---------------------------------------------------------------------

    @Test
    void onlyAdminAndIsmMayCheckTheInternet() throws Exception {
        Long aid = newAssessment();
        json(mockMvc.perform(get("/assessment/{id}/import/web/info", aid).with(ADMIN)), 200);
        JsonNode info = json(mockMvc.perform(get("/assessment/{id}/import/web/info", aid).with(ISM)), 200);
        assertThat(info.get("supported").asBoolean()).isTrue();
        assertThat(info.get("freeTextMax").asInt()).isEqualTo(200);
        assertThat(info.get("orgUnit").asText()).isEqualTo("Acme Supplier GmbH");
        assertThat(info.get("assessmentName").asText()).startsWith("Supplier review");

        // users who may answer the assessment but are neither ADMIN nor ISM
        for (RequestPostProcessor other : List.of(ASSESSOR, DELEGATE)) {
            mockMvc.perform(get("/assessment/{id}/import/web/info", aid).with(other)).andExpect(status().isForbidden());
            startWeb(aid, other, true, false, "").andExpect(status().isForbidden());
        }
        verify(openAIUtil, never()).askWithWebSearch(anyString(), anyInt());
    }

    @Test
    void theSearchIsDisabledWithTheReasonWhenTheProviderHasNoWebSearchAndNothingFallsBackToTheModel() throws Exception {
        Long aid = newAssessment();
        for (OpenAIUtil.WebSearchStatus status : List.of(OpenAIUtil.WebSearchStatus.NO_PROVIDER, OpenAIUtil.WebSearchStatus.NOT_ENABLED,
                OpenAIUtil.WebSearchStatus.PROVIDER_UNSUPPORTED)) {
            when(openAIUtil.webSearchStatus()).thenReturn(status);
            JsonNode info = json(mockMvc.perform(get("/assessment/{id}/import/web/info", aid).with(ISM)), 200);
            assertThat(info.get("supported").asBoolean()).isFalse();
            assertThat(info.get("status").asText()).isEqualTo(status.name());
            assertThat(info.get("reason").asText()).isNotBlank();
            assertThat(json(startWeb(aid, ISM, true, false, ""), 409).get("error").asText()).isEqualTo(info.get("reason").asText());
        }
        verify(openAIUtil, never()).askWithWebSearch(anyString(), anyInt());
        verify(openAIUtil, never()).askAI(anyString(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void theFreeTextIsCheckedOnTheServer() throws Exception {
        Long aid = newAssessment();
        String[] refused = {
                "Acme contact ceo@acme.example",                       // any e-mail address
                "external.contact@vendor.example",                    // a known external interviewee
                "Acme Lena Leader",                                   // the org unit leader
                "ivo INTERVIEWEE",                                    // an interviewee, case-insensitive
                "Dana",                                               // a known user, first name only
                "x".repeat(201),                                      // longer than 200 characters
                "two\nlines"                                          // not a single line
        };
        for (String text : refused) {
            JsonNode error = json(startWeb(aid, ISM, true, false, text), 400);
            assertThat(error.get("error").asText()).isNotBlank();
        }
        // nothing selected and no text
        assertThat(json(startWeb(aid, ISM, false, false, "  "), 400).get("error").asText()).contains("at least one");
        verify(openAIUtil, never()).askWithWebSearch(anyString(), anyInt());

        web(prompt -> answerFor(prompt, Map.of()));
        assertThat(json(startWeb(aid, ISM, false, false, "Acme Cloud Platform"), 202).get("jobId").asText()).isNotBlank();
    }

    @Test
    void theSubjectContainsOnlyTheChosenNonPersonalAttributesAndTheControlsAreSentWithoutFurtherConfirmation() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(1), partly, "Backups run nightly.");
        web(prompt -> answerFor(prompt, Map.of()));

        JsonNode job = runWeb(aid, true, false, "Acme Cloud Platform");

        String prompt = webPrompts.get(0);
        assertThat(prompt).contains("Organisation (org unit): Acme Supplier GmbH").contains("Additional search term: Acme Cloud Platform")
                .doesNotContain("Assessment name:").doesNotContain("Lena").doesNotContain("Leader").doesNotContain("admin@example.com");
        assertThat(prompt).contains("NEVER use words from the comments");
        // all (non not-applicable) controls with their current state were sent in one go
        assertThat(webPrompts.stream().flatMap(p -> controlsIn(p).stream()).toList()).containsExactlyInAnyOrderElementsOf(c);
        assertThat(prompt).contains("CURRENT ANSWER: id=" + partly + " | name=Partly implemented").contains("Backups run nightly.");
        assertThat(job.get("kind").asText()).isEqualTo("WEB");
        assertThat(job.get("summary").get("failed").asInt()).isZero();

        // the assessment name is only used when it is ticked
        webPrompts.clear();
        runWeb(aid, false, true, "");
        assertThat(webPrompts.get(0)).contains("Assessment name: Supplier review").doesNotContain("Acme Supplier GmbH");
    }

    // ---- masking, grounding, audit ---------------------------------------------------------------------------------

    @Test
    void namesAndEmailAddressesInTheCommentsAreMaskedInTheRequestAndRestoredOnWrite() throws Exception {
        Long aid = newAssessment();
        String old = "According to Ivo Interviewee the supplier is ISO certified; contact ivo.interviewee@example.com or external.contact@vendor.example for the certificate details.";
        seed(aid, c.get(0), partly, old);
        web(prompt -> answerFor(prompt, Map.of(c.get(0), compiled(c.get(0), null, 0.0,
                "According to [person-1] the supplier is ISO certified; contact [person-2] or [person-3] for the certificate details. The certificate is published (source: " + CERT + ").",
                "Certificate published.", CERT)), CERT));

        JsonNode job = runWeb(aid, true, false, "");

        String request = webPrompts.get(0);
        assertThat(request).doesNotContain("Ivo", "Interviewee", "ivo.interviewee@example.com", "external.contact@vendor.example")
                .contains("According to [person-1] the supplier is ISO certified; contact [person-2] or [person-3]");
        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("COMMENT_UPDATED");
        String comment = stored(aid, c.get(0)).comment();
        assertThat(comment).startsWith("According to Ivo Interviewee the supplier is ISO certified; contact ivo.interviewee@example.com or external.contact@vendor.example for the certificate details.")
                .doesNotContain("[person-");
    }

    @Test
    void aPlaceholderThatWasNotSentRejectsTheRewrite() throws Exception {
        Long aid = newAssessment();
        String old = "According to Ivo Interviewee the supplier is ISO certified and the audit report is kept by the security team.";
        seed(aid, c.get(0), partly, old);
        web(prompt -> answerFor(prompt, Map.of(c.get(0), compiled(c.get(0), null, 0.0,
                "According to [person-1] the supplier is ISO certified and the audit report is kept by the security team. Ask [person-8] (source: " + CERT + ").",
                "Note.", CERT)), CERT));

        JsonNode job = runWeb(aid, true, false, "");

        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("REWRITE_REJECTED");
        assertThat(result(job, c.get(0)).get("reason").asText()).isEqualTo("UNKNOWN_PLACEHOLDER");
        assertThat(stored(aid, c.get(0)).comment()).isEqualTo(old);
    }

    @Test
    void groundingStatementsWithoutACitationAreDroppedAndAnAnswerChangeNeedsOne() throws Exception {
        Long aid = newAssessment();
        for (int i = 0; i < 4; i++) seed(aid, c.get(i), partly, "Old comment " + (i + 1) + " of the interviewee about this control and its practice.");
        String body = " Public information found (source: " + CERT + ").";
        web(prompt -> answerFor(prompt, Map.of(
                // cited and confident: answer changes, log note carries the URL and the label
                c.get(0), compiled(c.get(0), full, 0.9, "Old comment 1 of the interviewee about this control and its practice." + body, "ISO certificate published.", CERT),
                // no citation at all: dropped
                c.get(1), compiled(c.get(1), full, 0.9, "Old comment 2 of the interviewee about this control and its practice." + body, "Believed to be certified."),
                // a URL the provider did not report: dropped
                c.get(2), compiled(c.get(2), full, 0.9, "Old comment 3 of the interviewee about this control and its practice. (source: https://invented.example/x)", "Invented.", "https://invented.example/x"),
                // cited but not confident enough: the answer stays, the comment is updated
                c.get(3), compiled(c.get(3), full, 0.5, "Old comment 4 of the interviewee about this control and its practice." + body, "Weak hint.", CERT)), CERT));

        JsonNode job = runWeb(aid, true, false, "");

        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("ANSWER_CHANGED");
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(full);
        assertThat(stored(aid, c.get(0)).comment()).contains("Public information, not confirmed by the interviewee, ")
                .contains("Answer changed: Partly implemented → Implemented. ISO certificate published.").contains("Sources: " + CERT);
        assertThat(result(job, c.get(1)).get("reason").asText()).isEqualTo("NO_CITATION");
        assertThat(result(job, c.get(2)).get("reason").asText()).isEqualTo("NO_CITATION");
        assertThat(stored(aid, c.get(1)).comment()).isEqualTo("Old comment 2 of the interviewee about this control and its practice.");
        assertThat(stored(aid, c.get(1)).answerId()).isEqualTo(partly);
        assertThat(stored(aid, c.get(2)).comment()).isEqualTo("Old comment 3 of the interviewee about this control and its practice.");
        assertThat(result(job, c.get(3)).get("status").asText()).isEqualTo("COMMENT_UPDATED");
        assertThat(result(job, c.get(3)).get("reason").asText()).isEqualTo("LOW_CONFIDENCE");
        assertThat(stored(aid, c.get(3)).answerId()).isEqualTo(partly);
        // the page content the model saw is never kept
        assertThat(job.toString()).doesNotContain(PAGE_MARKER);
        assertThat(stored(aid, c.get(0)).comment()).doesNotContain(PAGE_MARKER);
        assertThat(job.get("sourcesUsed").asInt()).isEqualTo(1);
        // two calls (five controls in batches of four), each reporting two searches
        assertThat(job.get("searches").asInt()).isEqualTo(4);
    }

    @Test
    void theRunIsAuditedAndTheApplicationLogContainsNoPromptCommentOrPageContent() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("com.govinc.assessment.docimport");
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            Long aid = newAssessment();
            String secretComment = "SECRET-COMMENT-TEXT the interviewee explained the whole backup concept in this comment.";
            seed(aid, c.get(1), partly, secretComment);
            web(prompt -> answerFor(prompt, Map.of(c.get(1), compiled(c.get(1), null, 0.0, secretComment + " Public (source: " + CERT + ").", "Public note.", CERT)), CERT));

            JsonNode job = runWeb(aid, true, true, "Acme Cloud Platform");

            List<AiUpdateAudit> audits = auditRepository.findByAssessmentIdOrderByStartedAtDesc(aid);
            assertThat(audits).hasSize(1);
            AiUpdateAudit audit = audits.get(0);
            assertThat(audit.getKind()).isEqualTo("WEB");
            assertThat(audit.getUserEmail()).isEqualTo("ism@local");
            assertThat(audit.getAttributes()).isEqualTo("ORG_UNIT,ASSESSMENT_NAME");
            assertThat(audit.getFreeText()).isEqualTo("Acme Cloud Platform");
            assertThat(audit.getProviderType()).isEqualTo("openai");
            assertThat(audit.getModel()).isEqualTo("gpt-test");
            assertThat(audit.getOutcome()).isEqualTo("DONE");
            assertThat(audit.getControlsTotal()).isEqualTo(5);
            assertThat(audit.getControlsChanged()).isEqualTo(1);
            assertThat(audit.getSourcesUsed()).isEqualTo(1);
            assertThat(audit.getSearches()).isEqualTo(4);
            assertThat(audit.getStartedAt()).isNotNull();
            assertThat(audit.getFinishedAt()).isNotNull();

            List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(lines).anySatisfy(line -> assertThat(line).contains("[ai-update-audit]").contains("kind=WEB").contains("attributes=ORG_UNIT,ASSESSMENT_NAME")
                    .contains("Acme Cloud Platform").contains("model=gpt-test").contains("changed=1"));
            assertThat(lines).noneMatch(line -> line.contains("SECRET-COMMENT-TEXT") || line.contains(PAGE_MARKER) || line.contains("You are an experienced")
                    || line.contains("CURRENT COMMENT") || line.contains(CERT));
            assertThat(job.get("summary").get("written").asInt()).isEqualTo(1);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
    }

    @Test
    void aFailingSearchIsReportedAsFailedNotAsNotCoveredAndNothingIsWritten() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, "Old comment of the interviewee about the certification of the supplier.");
        when(openAIUtil.askWithWebSearch(anyString(), anyInt())).thenThrow(new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, "boom"));

        JsonNode job = runWeb(aid, true, false, "");

        assertThat(job.get("state").asText()).isEqualTo("DONE");
        assertThat(job.get("summary").get("failed").asInt()).isEqualTo(5);
        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("FAILED");
        assertThat(result(job, c.get(0)).get("reason").asText()).isEqualTo("AI_FAILED");
        assertThat(stored(aid, c.get(0)).comment()).isEqualTo("Old comment of the interviewee about the certification of the supplier.");
        assertThat(auditRepository.findByAssessmentIdOrderByStartedAtDesc(aid).get(0).getControlsChanged()).isZero();
    }

    @Test
    void anInternetRunCanBeUndoneLikeADocumentRun() throws Exception {
        Long aid = newAssessment();
        String old = "Old comment of the interviewee about the certification of the supplier, with enough words.";
        seed(aid, c.get(0), partly, old);
        web(prompt -> answerFor(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.9, old + " Certificate (source: " + CERT + ").", "Certificate.", CERT)), CERT));
        JsonNode job = runWeb(aid, true, false, "");
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(full);

        JsonNode undone = json(mockMvc.perform(post("/assessment/{id}/import/jobs/{job}/undo", aid, job.get("jobId").asText()).with(csrf()).with(ISM)), 200);

        assertThat(undone.get("restored").asInt()).isEqualTo(1);
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(partly);
        assertThat(stored(aid, c.get(0)).comment()).isEqualTo(old);
        assertThat(auditRepository.findByAssessmentIdOrderByStartedAtDesc(aid).get(0).isUndone()).isTrue();
    }
}
