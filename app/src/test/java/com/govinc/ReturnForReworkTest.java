package com.govinc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentStatusHistory;
import com.govinc.assessment.AssessmentStatusHistoryRepository;
import com.govinc.assessment.AssessmentUrlsService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.entity.GeneralConfig;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.ReturnProcessSeeder;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.EmailService;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.ExternalInterviewee;
import com.govinc.user.ExternalIntervieweeRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 6: "Return for rework" (note, authorization, direct link extension), the status history, the note on the
 * details page and in the direct view, and the seeded process that mails the interviewees (internal and external,
 * in the recipient's language, with the direct link and the ID).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr008_return;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReturnForReworkTest {

    @MockBean private EmailService emailService;

    @Autowired private MockMvc mockMvc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private AssessmentRepository assessments;
    @Autowired private AssessmentStatusHistoryRepository history;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentUrlsService urlsService;
    @Autowired private UserRepository users;
    @Autowired private ExternalIntervieweeRepository externals;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private SecurityControlRepository controls;
    @Autowired private MaturityAnswerRepository maturityAnswers;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionService definitionService;
    @Autowired private ProcessRunRepository runs;
    @Autowired private GeneralConfigService configService;
    @Autowired private GeneralConfigRepository configRepository;

    private Long adminId;
    private Long ismId;
    private Long creatorId;
    private Long intervieweeId;
    private Long catalogId;
    private Long controlId;
    private Long answerId;

    private static RequestPostProcessor ism() { return user("rr-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor creator() { return user("rr-creator").roles("ASSESSOR"); }
    private static RequestPostProcessor other() { return user("rr-other").roles("ASSESSOR"); }
    private static RequestPostProcessor admin() { return user("rr-admin").roles("ADMIN"); }

    @BeforeAll
    void setUp() {
        adminId = newUser("rr-admin", Role.ADMIN);
        ismId = newUser("rr-ism", Role.INFORMATION_SECURITY_MANAGER);
        creatorId = newUser("rr-creator", Role.ASSESSOR);
        newUser("rr-other", Role.ASSESSOR);
        intervieweeId = newUser("rr-interviewee", Role.ASSESSOR);
        tx(() -> {
            MaturityAnswer answer = new MaturityAnswer("Managed", "Managed");
            answer.setRating(75);
            answerId = maturityAnswers.save(answer).getId();
            controlId = controls.save(new SecurityControl("RR Control", "Detail", "RR-1")).getId();
            SecurityCatalog catalog = new SecurityCatalog();
            catalog.setName("RR Catalog");
            catalog.setSecurityControls(new LinkedHashSet<>(List.of(controls.findById(controlId).orElseThrow())));
            catalogId = catalogs.save(catalog).getId();
            return null;
        });
    }

    // ---------------------------------------------------------------- the action

    @Test
    void theNoteIsRequiredAndBoundedAndOnlyAReviewCanBeReturned() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        returnIt(id, "{\"note\":\"   \"}", creator()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.key").value("srv.assessment.return.noteRequired"));
        returnIt(id, "{}", creator()).andExpect(status().isBadRequest());
        returnIt(id, "{\"note\":\"" + "x".repeat(2001) + "\"}", creator()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.key").value("srv.assessment.return.noteTooLong"));
        returnIt(id, "{\"note\":\"Please add evidence\",\"extendLinkDays\":91}", ism()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.key").value("srv.assessment.return.invalidDays"));
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.REVIEW);

        Long open = newAssessment(AssessmentStatus.OPEN);
        returnIt(open, "{\"note\":\"Please add evidence\"}", creator()).andExpect(status().isConflict());
        returnIt(987654L, "{\"note\":\"Please add evidence\"}", creator()).andExpect(status().isNotFound());
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(id)).isEmpty();
    }

    @Test
    void onlyTheCreatorOrAnAssignedManagerMayReturn() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        returnIt(id, "{\"note\":\"Please add evidence\"}", other()).andExpect(status().isForbidden());
        returnIt(id, "{\"note\":\"Please add evidence\"}", admin()).andExpect(status().isForbidden());
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.REVIEW);
        returnIt(id, "{\"note\":\"Please add evidence\"}", creator()).andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.OPEN);
    }

    @Test
    void returnSetsOpenKeepsTheNoteInTheHistoryAndShowsItOnTheDetailsAndInTheDirectView() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        addAnswer(id);
        String url = urlsService.createOrReplaceUrl(id).getUrl();

        returnIt(id, "{\"note\":\"Please add evidence for control RR-1\"}", ism()).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true)).andExpect(jsonPath("$.linkExtended").value(false));

        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.OPEN);
        List<AssessmentStatusHistory> rows = history.findByAssessmentIdOrderByChangedAtDescIdDesc(id);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getFromStatus()).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(rows.get(0).getToStatus()).isEqualTo(AssessmentStatus.OPEN);
        assertThat(rows.get(0).getNote()).isEqualTo("Please add evidence for control RR-1");
        assertThat(rows.get(0).getActorId()).isEqualTo(ismId);
        assertThat(rows.get(0).getActorName()).isEqualTo("rr-ism rr-ism");

        mockMvc.perform(get("/assessment/{id}", id).with(ism())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"return-note-banner\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Please add evidence for control RR-1")));
        mockMvc.perform(get("/assessment/{id}/status-history", id).with(ism())).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].to").value("OPEN"))
                .andExpect(jsonPath("$.entries[0].note").value("Please add evidence for control RR-1"))
                .andExpect(jsonPath("$.entries[0].actor").value("rr-ism rr-ism"));
        mockMvc.perform(get("/assessment/{id}/status-history", id).with(other())).andExpect(status().isForbidden());

        JsonNode direct = json(mockMvc.perform(get("/assessment-direct/{url}/alldata", url)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(direct.get("returnNote").get("note").asText()).isEqualTo("Please add evidence for control RR-1");
        assertThat(direct.get("returnNote").get("by").asText()).isEqualTo("rr-ism rr-ism");
        assertThat(direct.get("isOpen").asBoolean()).isTrue();

        mockMvc.perform(post("/assessment-direct/{url}/finalize", url).with(csrf())).andExpect(status().isOk());
        JsonNode submitted = json(mockMvc.perform(get("/assessment-direct/{url}/alldata", url)).andReturn().getResponse().getContentAsString());
        assertThat(submitted.has("returnNote")).as("the banner ends when the assessment is submitted again").isFalse();
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(id)).hasSize(2);
        mockMvc.perform(get("/assessment/{id}/status-history", id).with(ism())).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].to").value("REVIEW")).andExpect(jsonPath("$.entries[0].origin").value("DIRECT"))
                .andExpect(jsonPath("$.entries[0].actor").value("Interviewee (direct link)"));
    }

    @Test
    void theGenericStatusChangeAcceptsAnOptionalNoteForReviewToOpen() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "OPEN").param("note", "Generic note")
                .with(ism()).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(id)).singleElement()
                .satisfies(row -> assertThat(row.getNote()).isEqualTo("Generic note"));

        Long second = newAssessment(AssessmentStatus.REVIEW);
        mockMvc.perform(post("/assessment/{id}/change-status", second).param("newStatus", "OPEN").with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(second)).singleElement()
                .satisfies(row -> assertThat(row.getNote()).isNull());
    }

    @Test
    void theDirectLinkIsExtendedOrCreatedOnRequestAndOnlyByAManager() throws Exception {
        Long expired = newAssessment(AssessmentStatus.REVIEW);
        urlsService.createOrReplaceUrl(expired);
        setExpiry(expired, LocalDate.now().minusDays(2));
        returnIt(expired, "{\"note\":\"Please revise\",\"extendLinkDays\":10}", ism()).andExpect(status().isOk())
                .andExpect(jsonPath("$.linkExtended").value(true))
                .andExpect(jsonPath("$.linkExpiry").value(LocalDate.now().plusDays(10).toString()));
        assertThat(assessments.findById(expired).orElseThrow().getUrlExpirationDate()).isEqualTo(LocalDate.now().plusDays(10));

        Long valid = newAssessment(AssessmentStatus.REVIEW);
        urlsService.createOrReplaceUrl(valid);
        setExpiry(valid, LocalDate.now().plusDays(3));
        returnIt(valid, "{\"note\":\"Please revise\",\"extendLinkDays\":7}", ism()).andExpect(status().isOk());
        assertThat(assessments.findById(valid).orElseThrow().getUrlExpirationDate()).isEqualTo(LocalDate.now().plusDays(10));

        Long noLink = newAssessment(AssessmentStatus.REVIEW);
        returnIt(noLink, "{\"note\":\"Please revise\",\"extendLinkDays\":5}", ism()).andExpect(status().isOk());
        Assessment created = assessments.findById(noLink).orElseThrow();
        assertThat(created.getAssessmentUrls()).isNotNull();
        assertThat(created.getUrlExpirationDate()).isEqualTo(LocalDate.now().plusDays(5));

        Long denied = newAssessment(AssessmentStatus.REVIEW);
        urlsService.createOrReplaceUrl(denied);
        returnIt(denied, "{\"note\":\"Please revise\",\"extendLinkDays\":5}", creator()).andExpect(status().isForbidden());
        assertThat(statusOf(denied)).as("nothing happens when the extension is not allowed").isEqualTo(AssessmentStatus.REVIEW);
        returnIt(denied, "{\"note\":\"Please revise\"}", creator()).andExpect(status().isOk());
    }

    @Test
    void theReturnTemplateOfTheEmailDialogUsesTheNote() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        returnIt(id, "{\"note\":\"Line 1\\nLine <2>\"}", ism()).andExpect(status().isOk());
        mockMvc.perform(post("/assessment/{id}/email/return-template", id).with(ism()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"baseUrl\":\"https://app.example.test\",\"linkType\":\"internal\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("Please revise: RR assessment (ID " + id + ")"))
                .andExpect(jsonPath("$.body").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("Line 1<br/>Line &lt;2&gt;"),
                        org.hamcrest.Matchers.containsString("https://app.example.test/assessment/" + id))));
        Long reviewOnly = newAssessment(AssessmentStatus.REVIEW);
        mockMvc.perform(post("/assessment/{id}/email/return-template", reviewOnly).with(ism()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isConflict());
        mockMvc.perform(post("/assessment/{id}/email/return-template", id).with(other()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
    }

    @Test
    void deletingAnAssessmentRemovesItsHistory() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        returnIt(id, "{\"note\":\"Please revise\"}", ism()).andExpect(status().isOk());
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(id)).hasSize(1);
        mockMvc.perform(post("/assessment/{id}/delete", id).with(admin()).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(assessments.findById(id)).isEmpty();
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(id)).isEmpty();
    }

    // ---------------------------------------------------------------- the seeded process

    @Test
    void theSeededProcessMailsTheInterviewsInTheirLanguageWithNoteLinkAndId() throws Exception {
        reset(emailService);
        activateSeededProcess();
        GeneralConfig config = configService.getOrCreate();
        config.setExternalAccessUrl("https://govinc.example.test");
        configRepository.save(config);
        tx(() -> {
            User interviewee = users.findById(intervieweeId).orElseThrow();
            interviewee.setPreferredLanguage("de");
            users.save(interviewee);
            return null;
        });
        Long id = newAssessment(AssessmentStatus.REVIEW);
        String token = urlsService.createOrReplaceUrl(id).getUrl();

        returnIt(id, "{\"note\":\"Please add evidence\"}", ism()).andExpect(status().isOk());

        ArgumentCaptor<List<String>> to = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailService, timeout(15_000).times(2)).sendEmail(eq("rr-admin@local"), to.capture(), subject.capture(), body.capture());
        int german = to.getAllValues().indexOf(List.of("rr-interviewee@local"));
        int english = to.getAllValues().indexOf(List.of("ext@example.com"));
        assertThat(german).isGreaterThanOrEqualTo(0);
        assertThat(english).isGreaterThanOrEqualTo(0);
        assertThat(subject.getAllValues().get(german)).isEqualTo("Bitte überarbeiten: RR assessment (ID " + id + ")");
        assertThat(subject.getAllValues().get(english)).isEqualTo("Please revise: RR assessment (ID " + id + ")");
        for (String text : body.getAllValues()) {
            assertThat(text).contains("Please add evidence", "rr-ism", "https://govinc.example.test/assessment-direct/" + token);
        }
        ProcessRun run = awaitRun(id);
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.getTriggerFrom()).isEqualTo("REVIEW");
        assertThat(run.getTriggerTo()).isEqualTo("OPEN");
        assertThat(run.getTriggerNote()).isEqualTo("Please add evidence");
    }

    @Test
    void withTheProcessSwitchedOffTheStatusStillChangesButNobodyIsMailed() throws Exception {
        activateSeededProcess();
        ProcessDefinition definition = definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, ReturnProcessSeeder.NAME).orElseThrow();
        definitionService.deactivate(definition.getId(), users.findById(adminId).orElseThrow());
        reset(emailService);
        Long id = newAssessment(AssessmentStatus.REVIEW);

        returnIt(id, "{\"note\":\"Please add evidence\"}", ism()).andExpect(status().isOk());

        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.OPEN);
        Thread.sleep(500);
        verify(emailService, never()).sendEmail(anyString(), anyList(), anyString(), anyString());
        assertThat(history.findByAssessmentIdOrderByChangedAtDescIdDesc(id)).hasSize(1);
    }

    // ---------------------------------------------------------------- helpers

    private void activateSeededProcess() {
        ProcessDefinition definition = definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, ReturnProcessSeeder.NAME).orElseThrow();
        if (definition.getState() != ProcessState.ACTIVE) {
            definitionService.activate(definition.getId(), users.findById(adminId).orElseThrow());
        }
    }

    private ProcessRun awaitRun(Long assessmentId) {
        return await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100)).until(
                () -> runs.findByTriggerEntityTypeAndTriggerEntityIdOrderByStartedAtDesc("ASSESSMENT", assessmentId).stream()
                        .filter(run -> run.getFinishedAt() != null && run.getDefinition().getName().startsWith(ReturnProcessSeeder.NAME))
                        .findFirst().orElse(null),
                run -> run != null);
    }

    private org.springframework.test.web.servlet.ResultActions returnIt(Long id, String body, RequestPostProcessor who) throws Exception {
        return mockMvc.perform(post("/assessment/{id}/return-for-rework", id).with(who).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static JsonNode json(String text) throws Exception {
        return new ObjectMapper().readTree(text);
    }

    private AssessmentStatus statusOf(Long id) {
        return assessments.findById(id).orElseThrow().getStatus();
    }

    private void setExpiry(Long id, LocalDate date) {
        tx(() -> {
            Assessment a = assessments.findById(id).orElseThrow();
            a.setUrlExpirationDate(date);
            return assessments.save(a);
        });
    }

    private void addAnswer(Long id) {
        tx(() -> {
            AssessmentDetails details = new AssessmentDetails();
            details.getAssessments().add(assessments.findById(id).orElseThrow());
            details.getControlAnswers().add(new AssessmentControlAnswer(controls.findById(controlId).orElseThrow(),
                    maturityAnswers.findById(answerId).orElseThrow()));
            return detailsService.save(details);
        });
    }

    private Long newAssessment(AssessmentStatus status) {
        return tx(() -> {
            Assessment a = new Assessment(catalogs.findById(catalogId).orElseThrow(), LocalDate.now(), "RR assessment", status);
            a.setCreatedBy(users.findById(creatorId).orElseThrow());
            a.getUsers().add(users.findById(ismId).orElseThrow());
            a.getInterviewees().add(users.findById(intervieweeId).orElseThrow());
            a.getExternalInterviewees().add(externals.findByEmailIgnoreCase("ext@example.com")
                    .orElseGet(() -> externals.save(new ExternalInterviewee("ext@example.com"))));
            return assessments.save(a).getId();
        });
    }

    private Long newUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return users.save(u).getId();
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(s -> work.get());
    }
}
