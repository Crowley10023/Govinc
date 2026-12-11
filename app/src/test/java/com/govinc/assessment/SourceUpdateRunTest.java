package com.govinc.assessment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.docimport.AiUpdateAudit;
import com.govinc.assessment.docimport.AiUpdateAuditRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 1, documents: several files in one run, the compile stage with the current answer and comment, the write-back
 * rules, the comment rewrite checks, the concurrent-change guard, idempotence, undo and "nothing is stored". The AI layer is a
 * recording mock (no network).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:sourceupdate;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SourceUpdateRunTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentImportService importService;
    @Autowired private AiUpdateAuditRepository auditRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockBean private OpenAIUtil openAIUtil;

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private SecurityCatalog catalog;
    private Long none;
    private Long partly;
    private Long full;
    private List<Long> c;

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");
    private static final RequestPostProcessor ISM = user("ism").roles("INFORMATION_SECURITY_MANAGER");
    private static final Pattern CONTROL_LINE = Pattern.compile("(?m)^- id=(\\d+) \\|");
    private static final Pattern LOG_BLOCK_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    @BeforeAll
    void setUp() {
        if (userRepository.findByEmail("admin@example.com").isEmpty()) {
            User admin = new User("admin", "", "admin@example.com");
            admin.setRole(Role.ADMIN);
            userRepository.save(admin);
        }
        if (userRepository.findByEmail("ism@local").isEmpty()) {
            User ism = new User("Ines", "Security", "ism@local");
            ism.setRole(Role.INFORMATION_SECURITY_MANAGER);
            userRepository.save(ism);
        }
        MaturityAnswer a0 = new MaturityAnswer("Not implemented", "Nothing in place");
        a0.setRating(0);
        a0 = maturityAnswerRepository.save(a0);
        MaturityAnswer a1 = new MaturityAnswer("Partly implemented", "Some practice");
        a1.setRating(50);
        a1 = maturityAnswerRepository.save(a1);
        MaturityAnswer a2 = new MaturityAnswer("Implemented", "Fully in place");
        a2.setRating(100);
        a2 = maturityAnswerRepository.save(a2);
        none = a0.getId();
        partly = a1.getId();
        full = a2.getId();
        MaturityModel model = new MaturityModel();
        model.setName("Update test model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(a0, a1, a2)));
        model = maturityModelRepository.save(model);
        List<SecurityControl> controls = new ArrayList<>();
        String[] names = { "Password policy", "Backup", "Visitor management", "Encryption", "Logging" };
        for (int i = 0; i < names.length; i++) {
            controls.add(controlRepository.save(new SecurityControl(names[i], "Detail of " + names[i], "UPD-" + (i + 1))));
        }
        c = controls.stream().map(SecurityControl::getId).toList();
        catalog = new SecurityCatalog();
        catalog.setName("Update test catalog");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(controls));
        catalog = catalogRepository.save(catalog);
    }

    @BeforeEach
    void clearPrompts() {
        prompts.clear();
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private Long newAssessment(AssessmentStatus status) {
        return assessmentRepository.save(new Assessment(catalog, LocalDate.now(), "Update test " + System.nanoTime(), status)).getId();
    }

    private Long newAssessment() {
        return newAssessment(AssessmentStatus.OPEN);
    }

    private void ai(Function<String, String> script) {
        when(openAIUtil.askAI(anyString(), anyBoolean())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(0);
            prompts.add(prompt);
            return script.apply(prompt);
        });
    }

    private static boolean stageA(String p) {
        return p.contains("DOCUMENT TEXT");
    }

    private static boolean compile(String p) {
        return p.contains("is being UPDATED from new evidence");
    }

    private static boolean condense(String p) {
        return p.startsWith("Shorten the following");
    }

    private List<String> compilePrompts() {
        return prompts.stream().filter(SourceUpdateRunTest::compile).toList();
    }

    private static List<Long> controlsIn(String prompt) {
        List<Long> ids = new ArrayList<>();
        Matcher m = CONTROL_LINE.matcher(prompt);
        while (m.find()) ids.add(Long.parseLong(m.group(1)));
        return ids;
    }

    /** Stage A reply: what the document with the given marker says per control {answerId, confidence, covered, comment}. */
    private static String stageAReply(String prompt, Map<String, Map<Long, Object[]>> byMarker) {
        Map<Long, Object[]> says = Map.of();
        for (Map.Entry<String, Map<Long, Object[]>> e : byMarker.entrySet()) {
            if (prompt.contains(e.getKey())) says = e.getValue();
        }
        JSONArray array = new JSONArray();
        for (long id : controlsIn(prompt)) {
            Object[] v = says.getOrDefault(id, new Object[] { null, 0.0, false, "" });
            array.put(new JSONObject().put("controlId", id).put("answerId", v[0] == null ? JSONObject.NULL : v[0]).put("confidence", v[1])
                    .put("covered", v[2]).put("comment", v[3]).put("source", "Section 4").put("quote", ""));
        }
        return array.toString();
    }

    private static JSONObject compiled(long controlId, Long answerId, double confidence, String comment, String note) {
        JSONObject o = new JSONObject().put("controlId", controlId).put("answerId", answerId == null ? JSONObject.NULL : answerId)
                .put("confidence", confidence).put("conflict", false).put("logNote", note).put("shortenedReason", "").put("sources", new JSONArray());
        if (comment != null) o.put("comment", comment);
        return o;
    }

    private static String compileReply(String prompt, Map<Long, JSONObject> byControl) {
        JSONArray array = new JSONArray();
        for (long id : controlsIn(prompt)) {
            array.put(byControl.getOrDefault(id, compiled(id, null, 0.0, null, "nothing new")));
        }
        return array.toString();
    }

    /** What a careful model does with a control it has nothing to add to: the current comment is returned as it is. */
    private static String currentCommentOf(String prompt, long controlId) {
        Matcher m = Pattern.compile("(?s)- id=" + controlId + " \\|.*?CURRENT COMMENT:\\s*(?:\\(empty\\)|\\n\\s*<<<COMMENT\\n(.*?)\\n\\s*COMMENT>>>)").matcher(prompt);
        return m.find() && m.group(1) != null ? m.group(1) : "";
    }

    private JsonNode json(org.springframework.test.web.servlet.ResultActions actions, int expectedStatus) throws Exception {
        String body = actions.andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private JsonNode upload(Long assessmentId, Locale locale, String... nameAndText) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/assessment/{id}/import/upload", assessmentId);
        for (int i = 0; i < nameAndText.length; i += 2) {
            request.file(new MockMultipartFile("file", nameAndText[i], "text/plain", nameAndText[i + 1].getBytes(StandardCharsets.UTF_8)));
        }
        return json(mockMvc.perform(request.with(csrf()).with(ADMIN).locale(locale)), 202);
    }

    private JsonNode run(Long assessmentId, String... nameAndText) throws Exception {
        return waitFor(assessmentId, upload(assessmentId, Locale.ENGLISH, nameAndText).get("jobId").asText());
    }

    private JsonNode waitFor(Long assessmentId, String jobId) throws Exception {
        for (int i = 0; i < 300; i++) {
            JsonNode job = json(mockMvc.perform(get("/assessment/{id}/import/jobs/{job}", assessmentId, jobId).with(ADMIN)), 200);
            if (List.of("DONE", "FAILED", "CANCELLED").contains(job.get("state").asText())) return job;
            Thread.sleep(100);
        }
        throw new AssertionError("job " + jobId + " did not finish");
    }

    private void seed(Long assessmentId, long controlId, Long answerId, String comment) throws Exception {
        JSONObject item = new JSONObject().put("controlId", controlId).put("answerId", answerId == null ? JSONObject.NULL : answerId).put("comment", comment);
        mockMvc.perform(post("/assessment/{id}/import/apply", assessmentId).with(csrf()).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content(new JSONObject().put("overwrite", true).put("items", new JSONArray().put(item)).toString())).andExpect(status().isOk());
    }

    private com.govinc.assessment.docimport.DocumentAnalyzer.Existing stored(Long assessmentId, long controlId) {
        return importService.existingOf(assessmentId).get(controlId);
    }

    private static JsonNode result(JsonNode job, long controlId) {
        for (JsonNode r : job.get("results")) if (r.get("controlId").asLong() == controlId) return r;
        throw new AssertionError("no result for control " + controlId);
    }

    private static final String OLD_C1 = "Original C1 comment: according to the interviewee the password policy exists and is reviewed every year.";
    private static final String OLD_C2 = "Original C2 comment: backups are made nightly according to the interviewee.";

    // ---- tests -----------------------------------------------------------------------------------------------------

    @Test
    void threeDocumentsInOneRunGiveOneResultListAndTheRequestCarriesTheCurrentAnswerAndComment() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, OLD_C1);
        seed(aid, c.get(1), none, OLD_C2);
        ai(prompt -> {
            if (stageA(prompt)) {
                return stageAReply(prompt, Map.of(
                        "ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Alpha: the policy exists." }, c.get(1), new Object[] { partly, 0.7, true, "Alpha: backups exist." }),
                        "BETA-DOC", Map.of(c.get(0), new Object[] { full, 0.8, true, "Beta: policy approved." }),
                        "GAMMA-DOC", Map.of(c.get(0), new Object[] { null, 0.0, true, "Gamma: related remarks." })));
            }
            return compileReply(prompt, Map.of(
                    c.get(0), compiled(c.get(0), full, 0.9, OLD_C1 + " Two documents confirm the policy (section 4).", "Policy confirmed by two documents."),
                    c.get(1), compiled(c.get(1), partly, 0.7, OLD_C2 + " A document confirms the backups.", "Backup evidence found.")));
        });

        JsonNode job = run(aid, "alpha.txt", "ALPHA-DOC alpha text", "beta.txt", "BETA-DOC beta text", "gamma.txt", "GAMMA-DOC gamma text");

        assertThat(job.get("state").asText()).isEqualTo("DONE");
        assertThat(job.get("files")).hasSize(3).allSatisfy(f -> assertThat(f.get("state").asText()).isEqualTo("DONE"));
        assertThat(job.get("sourcesUsed").asInt()).isEqualTo(3);
        JsonNode summary = job.get("summary");
        assertThat(summary.get("total").asInt()).isEqualTo(5);
        assertThat(summary.get("answerChanged").asInt()).isEqualTo(2);
        assertThat(summary.get("unchanged").asInt()).isEqualTo(3);
        assertThat(job.get("canUndo").asBoolean()).isTrue();

        // the compile request contains the current answer and comment of every compiled control and the findings of all documents
        String request = String.join("\n", compilePrompts());
        assertThat(request).contains("CURRENT ANSWER: id=" + partly + " | name=Partly implemented").contains(OLD_C1)
                .contains("CURRENT ANSWER: id=" + none + " | name=Not implemented").contains(OLD_C2)
                .contains("Document 1: answerId=" + full).contains("Document 2: answerId=" + full).contains("Document 3: related information only");
        assertThat(controlsIn(request)).containsExactlyInAnyOrder(c.get(0), c.get(1));

        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(full);
        assertThat(stored(aid, c.get(0)).comment()).startsWith(OLD_C1 + " Two documents confirm the policy (section 4).\n\nDocument analysis, ")
                .contains(":\nAnswer changed: Partly implemented → Implemented. Policy confirmed by two documents.")
                .doesNotContain("alpha.txt");
        assertThat(LOG_BLOCK_DATE.matcher(stored(aid, c.get(0)).comment()).find()).isTrue();
        assertThat(stored(aid, c.get(1)).answerId()).isEqualTo(partly);
        assertThat(result(job, c.get(0)).get("oldAnswerName").asText()).isEqualTo("Partly implemented");
        assertThat(result(job, c.get(0)).get("newAnswerName").asText()).isEqualTo("Implemented");
        assertThat(result(job, c.get(2)).get("reason").asText()).isEqualTo("NOT_COVERED");
        assertThat(stored(aid, c.get(2))).isNull();
    }

    @Test
    void conflictingDocumentsKeepTheAnswerAndTheCommentNamesTheConflict() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, OLD_C1);
        ai(prompt -> stageA(prompt)
                ? stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Alpha: fully in place." }),
                        "BETA-DOC", Map.of(c.get(0), new Object[] { none, 0.8, true, "Beta: nothing in place." })))
                : compileReply(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.95, OLD_C1 + " Document 1 says fully in place, Document 2 says nothing in place.", "Documents contradict each other."))));

        JsonNode job = run(aid, "a.txt", "ALPHA-DOC a", "b.txt", "BETA-DOC b");

        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("CONFLICT");
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(partly);
        assertThat(stored(aid, c.get(0)).comment()).contains("Document 1 says fully in place, Document 2 says nothing in place.").doesNotContain("Answer changed");
        assertThat(job.get("summary").get("conflict").asInt()).isEqualTo(1);
    }

    @Test
    void anAnswerChangesOnlyAtOrAboveTheConfidenceThreshold() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, OLD_C1);
        seed(aid, c.get(1), partly, OLD_C2);
        ai(prompt -> stageA(prompt)
                ? stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Fully." }, c.get(1), new Object[] { full, 0.9, true, "Fully." })))
                : compileReply(prompt, Map.of(
                        c.get(0), compiled(c.get(0), full, 0.55, OLD_C1 + " Possibly fully implemented (low confidence).", "Low confidence."),
                        c.get(1), compiled(c.get(1), full, 0.6, OLD_C2 + " Fully implemented.", "Confirmed."))));

        JsonNode job = run(aid, "a.txt", "ALPHA-DOC a");

        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(partly);
        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("COMMENT_UPDATED");
        assertThat(result(job, c.get(0)).get("reason").asText()).isEqualTo("LOW_CONFIDENCE");
        assertThat(stored(aid, c.get(1)).answerId()).isEqualTo(full);
        assertThat(result(job, c.get(1)).get("status").asText()).isEqualTo("ANSWER_CHANGED");
    }

    @Test
    void notApplicableControlsAreSkippedAndNeverSentToTheAi() throws Exception {
        Long aid = newAssessment();
        mockMvc.perform(post("/assessment/{id}/control/{cid}/not-applicable", aid, c.get(2)).with(csrf()).with(ISM)
                .contentType(MediaType.APPLICATION_JSON).content("{\"notApplicable\":true}")).andExpect(status().isOk());
        ai(prompt -> stageA(prompt)
                ? stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(2), new Object[] { full, 0.9, true, "Fully." }, c.get(0), new Object[] { full, 0.9, true, "Fully." })))
                : compileReply(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.9, "New comment for C1.", "Found."),
                        c.get(2), compiled(c.get(2), full, 0.9, "Must never be written.", "x"))));

        JsonNode job = run(aid, "a.txt", "ALPHA-DOC a");

        assertThat(result(job, c.get(2)).get("status").asText()).isEqualTo("SKIPPED");
        assertThat(prompts).noneMatch(p -> controlsIn(p).contains(c.get(2)));
        assertThat(stored(aid, c.get(2))).isNull();
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(full);
    }

    @Test
    void aControlEditedWhileTheRunWasWorkingIsNeverOverwritten() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, "Interviewee wrote this.");
        ai(prompt -> {
            if (stageA(prompt)) return stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Fully." })));
            try {
                // the interviewee edits the comment while the compile call is running
                mockMvc.perform(put("/assessment/{id}/control/{cid}/comment", aid, c.get(0)).with(csrf()).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Interviewee edited meanwhile.\"}")).andExpect(status().isOk());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return compileReply(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.9, "Interviewee wrote this. Documents confirm.", "Confirmed.")));
        });

        JsonNode job = run(aid, "a.txt", "ALPHA-DOC a");

        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("CHANGED_MEANWHILE");
        assertThat(result(job, c.get(0)).get("written").asBoolean()).isFalse();
        assertThat(stored(aid, c.get(0)).comment()).isEqualTo("Interviewee edited meanwhile.");
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(partly);
        assertThat(job.get("canUndo").asBoolean()).isFalse();
    }

    @Test
    void rewritesThatFailTheServerChecksLeaveTheControlUntouchedAndAreReported() throws Exception {
        Long aid = newAssessment();
        String[] old = new String[5];
        for (int i = 0; i < 5; i++) {
            old[i] = ("Old comment " + (i + 1) + ": " + "the interviewee described the practice in detail. ".repeat(6)).strip();
            seed(aid, c.get(i), partly, old[i]);
        }
        String huge = ("word ".repeat(2_300)).strip();
        Map<Long, Object[]> allFull = Map.of(c.get(0), new Object[] { full, 0.9, true, "x" }, c.get(1), new Object[] { full, 0.9, true, "x" },
                c.get(2), new Object[] { full, 0.9, true, "x" }, c.get(3), new Object[] { full, 0.9, true, "x" }, c.get(4), new Object[] { full, 0.9, true, "x" });
        int[] condensing = { 0 };
        ai(prompt -> {
            if (stageA(prompt)) return stageAReply(prompt, Map.of("ALPHA-DOC", allFull));
            if (condense(prompt)) {
                // control 4 can be condensed, control 5 comes back still too long
                condensing[0]++;
                return prompt.contains("MARK-FIT") ? "Condensed comment that fits. ".repeat(50).strip() : huge;
            }
            return compileReply(prompt, Map.of(
                    c.get(0), compiled(c.get(0), full, 0.9, "   ", "Empty rewrite."),
                    c.get(1), compiled(c.get(1), full, 0.9, "Too short.", "Short rewrite."),
                    c.get(2), compiled(c.get(2), full, 0.9, old[2] + " Ask [person-9].", "Unknown placeholder."),
                    c.get(3), compiled(c.get(3), full, 0.9, huge + " MARK-FIT", "Too long, condensable."),
                    c.get(4), compiled(c.get(4), full, 0.9, huge, "Too long, not condensable.")));
        });

        JsonNode job = run(aid, "a.txt", "ALPHA-DOC a");

        assertThat(result(job, c.get(0)).get("status").asText()).isEqualTo("REWRITE_REJECTED");
        assertThat(result(job, c.get(0)).get("reason").asText()).isEqualTo("EMPTY_REWRITE");
        assertThat(result(job, c.get(1)).get("reason").asText()).isEqualTo("TOO_SHORT");
        assertThat(result(job, c.get(2)).get("reason").asText()).isEqualTo("UNKNOWN_PLACEHOLDER");
        assertThat(result(job, c.get(4)).get("status").asText()).isEqualTo("REWRITE_REJECTED");
        assertThat(result(job, c.get(4)).get("reason").asText()).isEqualTo("TOO_LONG");
        for (int i : new int[] { 0, 1, 2, 4 }) {
            assertThat(stored(aid, c.get(i)).comment()).as("control %d untouched", i + 1).isEqualTo(old[i]);
            assertThat(stored(aid, c.get(i)).answerId()).isEqualTo(partly);
        }
        // one condense retry per too-long control, and the condensed one is written within the limit
        assertThat(condensing[0]).isEqualTo(2);
        assertThat(result(job, c.get(3)).get("status").asText()).isEqualTo("ANSWER_CHANGED");
        assertThat(stored(aid, c.get(3)).comment().length()).isLessThanOrEqualTo(AssessmentControlAnswer.COMMENT_MAX_LENGTH);
        assertThat(stored(aid, c.get(3)).comment()).contains("Condensed comment that fits.").contains("Answer changed: Partly implemented → Implemented.");
        assertThat(job.get("summary").get("rewriteRejected").asInt()).isEqualTo(4);
    }

    @Test
    void repeatingTheSameRunChangesAndAddsNothing() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, OLD_C1);
        ai(prompt -> {
            if (stageA(prompt)) return stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Fully." })));
            // a careful model returns the current comment when there is nothing new; the first time it adds what the document says
            String current = currentCommentOf(prompt, c.get(0));
            boolean first = current.equals(OLD_C1);
            return compileReply(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.9, first ? OLD_C1 + " The policy is confirmed (section 4)." : current, "Policy confirmed.")));
        });

        JsonNode first = run(aid, "a.txt", "ALPHA-DOC a");
        assertThat(first.get("summary").get("written").asInt()).isEqualTo(1);
        var afterFirst = stored(aid, c.get(0));

        JsonNode second = run(aid, "a.txt", "ALPHA-DOC a");
        assertThat(second.get("summary").get("written").asInt()).isZero();
        assertThat(second.get("summary").get("answerChanged").asInt()).isZero();
        assertThat(second.get("canUndo").asBoolean()).isFalse();
        assertThat(stored(aid, c.get(0))).isEqualTo(afterFirst);
        assertThat(stored(aid, c.get(0)).comment().split("Document analysis, ", -1)).hasSize(2);
    }

    @Test
    void undoRestoresTheOriginalAnswersAndCommentsOfTheChangedControlsOnly() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, OLD_C1);
        seed(aid, c.get(1), none, OLD_C2);
        ai(prompt -> stageA(prompt)
                ? stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Fully." }, c.get(1), new Object[] { partly, 0.8, true, "Partly." })))
                : compileReply(prompt, Map.of(
                        c.get(0), compiled(c.get(0), full, 0.9, OLD_C1 + " Confirmed.", "Confirmed."),
                        c.get(1), compiled(c.get(1), partly, 0.8, OLD_C2 + " Partly confirmed.", "Partly."))));
        JsonNode job = run(aid, "a.txt", "ALPHA-DOC a");
        String jobId = job.get("jobId").asText();
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(full);

        // a control that was edited after the run is not touched by the undo
        mockMvc.perform(put("/assessment/{id}/control/{cid}/comment", aid, c.get(1)).with(csrf()).with(ADMIN)
                .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Edited after the run.\"}")).andExpect(status().isOk());

        JsonNode undone = json(mockMvc.perform(post("/assessment/{id}/import/jobs/{job}/undo", aid, jobId).with(csrf()).with(ADMIN)), 200);

        assertThat(undone.get("restored").asInt()).isEqualTo(1);
        assertThat(undone.get("skipped").asInt()).isEqualTo(1);
        assertThat(stored(aid, c.get(0)).answerId()).isEqualTo(partly);
        assertThat(stored(aid, c.get(0)).comment()).isEqualTo(OLD_C1);
        assertThat(stored(aid, c.get(1)).comment()).isEqualTo("Edited after the run.");
        assertThat(result(undone, c.get(0)).get("restored").asBoolean()).isTrue();
        assertThat(undone.get("canUndo").asBoolean()).isFalse();
        // only once
        mockMvc.perform(post("/assessment/{id}/import/jobs/{job}/undo", aid, jobId).with(csrf()).with(ADMIN)).andExpect(status().isConflict());
    }

    @Test
    void nothingAboutTheDocumentsIsStoredAnywhere() throws Exception {
        Long aid = newAssessment();
        ai(prompt -> stageA(prompt)
                ? stageAReply(prompt, Map.of("ZEBRA-QUARTZ-MARKER", Map.of(c.get(0), new Object[] { full, 0.9, true, "Fully." })))
                : compileReply(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.9, "A comment without any document text.", "Section 4 confirms it."))));

        JsonNode job = run(aid, "zebra-quartz-file.txt", "ZEBRA-QUARTZ-MARKER the policy text of the document");

        assertThat(job.toString()).doesNotContain("ZEBRA-QUARTZ-MARKER");
        List<String> hits = new ArrayList<>();
        for (Map<String, Object> column : jdbc.queryForList("SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC' "
                + "AND DATA_TYPE IN ('CHARACTER VARYING', 'CHARACTER LARGE OBJECT', 'CHARACTER')")) {
            String sql = "SELECT COUNT(*) FROM \"" + column.get("TABLE_NAME") + "\" WHERE LOWER(CAST(\"" + column.get("COLUMN_NAME") + "\" AS VARCHAR(100000))) LIKE '%zebra-quartz%'";
            Integer count = jdbc.queryForObject(sql, Integer.class);
            if (count != null && count > 0) hits.add(column.get("TABLE_NAME") + "." + column.get("COLUMN_NAME"));
        }
        assertThat(hits).as("columns that contain document text or the file name").isEmpty();
        List<AiUpdateAudit> audits = auditRepository.findByAssessmentIdOrderByStartedAtDesc(aid);
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getKind()).isEqualTo("DOCUMENTS");
        assertThat(audits.get(0).getOutcome()).isEqualTo("DONE");
        assertThat(audits.get(0).getControlsChanged()).isEqualTo(1);
        assertThat(audits.get(0).getSourcesUsed()).isEqualTo(1);
        assertThat(audits.get(0).getUserEmail()).isEqualTo("admin@example.com");
    }

    @Test
    void theUploadRulesOfMultiFileRunsAreEnforcedOnTheServer() throws Exception {
        Long aid = newAssessment();
        ai(prompt -> "[]");
        // more than 10 files
        MockMultipartHttpServletRequestBuilder many = multipart("/assessment/{id}/import/upload", aid);
        for (int i = 0; i < 11; i++) many.file(new MockMultipartFile("file", "f" + i + ".txt", "text/plain", ("text " + i).getBytes(StandardCharsets.UTF_8)));
        assertThat(json(mockMvc.perform(many.with(csrf()).with(ADMIN)), 400).get("error").asText()).contains("At most 10 documents");

        // a Govinc Excel export among several files is rejected, nothing is started
        byte[] workbook = mockMvc.perform(get("/assessment/{id}/excel", aid).with(ADMIN)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        MockMultipartHttpServletRequestBuilder mixed = multipart("/assessment/{id}/import/upload", aid)
                .file(new MockMultipartFile("file", "export.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbook))
                .file(new MockMultipartFile("file", "policy.txt", "text/plain", "text".getBytes(StandardCharsets.UTF_8)));
        assertThat(json(mockMvc.perform(mixed.with(csrf()).with(ADMIN)), 400).get("error").asText()).contains("export.xlsx").contains("Import it separately");
        assertThat(auditRepository.findByAssessmentIdOrderByStartedAtDesc(aid)).isEmpty();

        // the same rules as the import today: only open assessments
        Long inReview = newAssessment(AssessmentStatus.REVIEW);
        mockMvc.perform(multipart("/assessment/{id}/import/upload", inReview)
                .file(new MockMultipartFile("file", "a.txt", "text/plain", "text".getBytes(StandardCharsets.UTF_8))).with(csrf()).with(ADMIN)).andExpect(status().isConflict());
    }

    @Test
    void theLogNoteHeadingAndAnswerChangeAreWrittenInTheLanguageOfTheUserWhoStartedTheRun() throws Exception {
        Long aid = newAssessment();
        seed(aid, c.get(0), partly, OLD_C1);
        ai(prompt -> stageA(prompt)
                ? stageAReply(prompt, Map.of("ALPHA-DOC", Map.of(c.get(0), new Object[] { full, 0.9, true, "Fully." })))
                : compileReply(prompt, Map.of(c.get(0), compiled(c.get(0), full, 0.9, OLD_C1 + " Bestaetigt.", "Bestaetigt."))));

        JsonNode started = upload(aid, Locale.GERMAN, "a.txt", "ALPHA-DOC a");
        waitFor(aid, started.get("jobId").asText());

        assertThat(stored(aid, c.get(0)).comment()).contains("\n\nDokumentenanalyse, ").contains(":\nAntwort geändert: Partly implemented → Implemented.");
        assertThat(compilePrompts().get(0)).contains("German");
    }

    @Test
    void theCommentColumnHoldsTenThousandCharacters() throws Exception {
        Long aid = newAssessment();
        String longComment = "c".repeat(AssessmentControlAnswer.COMMENT_MAX_LENGTH);
        mockMvc.perform(put("/assessment/{id}/control/{cid}/comment", aid, c.get(0)).with(csrf()).with(ADMIN)
                .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"" + longComment + "\"}")).andExpect(status().isOk());

        assertThat(stored(aid, c.get(0)).comment()).hasSize(10_000);
        Integer length = jdbc.queryForObject("SELECT CHARACTER_MAXIMUM_LENGTH FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = 'ASSESSMENT_CONTROL_ANSWER' AND COLUMN_NAME = 'COMMENT'", Integer.class);
        assertThat(length).isGreaterThanOrEqualTo(10_000);
    }
}
