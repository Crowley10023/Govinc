package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentUrlsService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.process.event.StatusChangeOrigin;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 6, phase 0: characterization of the REVIEW to OPEN step and of the direct-view data payload as they are
 * before "return for rework" and the CIA values are added. The assertions only pin what exists today (the direct payload
 * is checked for the presence of its keys, so additions do not break it).
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_return_char;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReturnForReworkCharacterizationTest {

    static class Recorder {
        final List<AssessmentStatusChangedEvent> events = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(AssessmentStatusChangedEvent event) { events.add(event); }
    }

    @TestConfiguration
    static class RecorderConfig {
        @Bean
        Recorder returnEventRecorder() { return new Recorder(); }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private Recorder recorder;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentUrlsService urlsService;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;

    private Long creatorId;
    private Long catalogId;
    private Long controlId;
    private Long answerId;

    private static RequestPostProcessor creator() { return user("rw-creator").roles("INFORMATION_SECURITY_MANAGER"); }

    @BeforeAll
    void setUp() {
        creatorId = newUser("rw-creator", Role.INFORMATION_SECURITY_MANAGER);
        MaturityAnswer answer = new MaturityAnswer("Managed", "Managed");
        answer.setRating(75);
        answer = maturityAnswerRepository.save(answer);
        answerId = answer.getId();
        MaturityModel model = new MaturityModel();
        model.setName("RW Model");
        model.setDescription("RW");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(answer)));
        model = maturityModelRepository.save(model);
        SecurityControl control = controlRepository.save(new SecurityControl("RW Control", "Detail", "RW-1"));
        controlId = control.getId();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("RW Catalog");
        catalog.setDescription("RW");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(List.of(control)));
        catalogId = catalogRepository.save(catalog).getId();
    }

    @BeforeEach
    void clear() {
        recorder.events.clear();
    }

    @Test
    void reviewToOpenThroughChangeStatusPublishesOneUiEventAndKeepsTheDirectLinkUsable() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW);
        String url = urlsService.createOrReplaceUrl(id).getUrl();

        mockMvc.perform(post("/assessment-direct/{url}/answer", url).param("controlId", controlId.toString())
                .param("answerId", answerId.toString())).andExpect(status().isLocked());

        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "OPEN").with(creator()).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(assessmentRepository.findById(id).orElseThrow().getStatus()).isEqualTo(AssessmentStatus.OPEN);
        assertThat(recorder.events).hasSize(1);
        AssessmentStatusChangedEvent event = recorder.events.get(0);
        assertThat(event.assessmentId()).isEqualTo(id);
        assertThat(event.from()).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(event.to()).isEqualTo(AssessmentStatus.OPEN);
        assertThat(event.origin()).isEqualTo(StatusChangeOrigin.UI);
        assertThat(event.actorId()).isEqualTo(creatorId);
        assertThat(urlsService.findByObfuscated(url)).isPresent();

        mockMvc.perform(post("/assessment-direct/{url}/answer", url).param("controlId", controlId.toString())
                .param("answerId", answerId.toString())).andExpect(status().isOk());
    }

    @Test
    void directViewPayloadKeepsItsKeysAndShowsTheStatus() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN);
        AssessmentDetails details = new AssessmentDetails();
        details.getAssessments().add(assessmentRepository.findById(id).orElseThrow());
        details.getControlAnswers().add(new AssessmentControlAnswer(controlRepository.findById(controlId).orElseThrow(),
                maturityAnswerRepository.findById(answerId).orElseThrow()));
        detailsService.save(details);
        String url = urlsService.createOrReplaceUrl(id).getUrl();

        MvcResult result = mockMvc.perform(get("/assessment-direct/{url}/alldata", url)).andExpect(status().isOk()).andReturn();
        JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsString());
        assertThat(json.fieldNames()).toIterable().contains("assessment", "guideVisibleInDirect", "securityCatalogId",
                "catalogHeadline", "qualifiedFeedbackEnabled", "controls", "securityControlDomains", "maturityAnswers",
                "controlAnswers", "controlComments", "notApplicable", "answerSummary", "isOpen");
        assertThat(json.get("assessment").fieldNames()).toIterable().contains("id", "creationDate", "closeDate", "status",
                "name", "orgUnit", "createdBy");
        assertThat(json.get("assessment").get("id").asLong()).isEqualTo(id);
        assertThat(json.get("isOpen").asBoolean()).isTrue();
        assertThat(json.get("controlAnswers").get(controlId.toString()).asText()).isEqualTo("Managed");

        Long reviewId = newAssessment(AssessmentStatus.REVIEW);
        String reviewUrl = urlsService.createOrReplaceUrl(reviewId).getUrl();
        MvcResult review = mockMvc.perform(get("/assessment-direct/{url}/alldata", reviewUrl)).andExpect(status().isOk()).andReturn();
        assertThat(new ObjectMapper().readTree(review.getResponse().getContentAsString()).get("isOpen").asBoolean()).isFalse();
    }

    private Long newAssessment(AssessmentStatus status) {
        Assessment a = new Assessment(catalogRepository.findById(catalogId).orElseThrow(), LocalDate.now(), "RW assessment", status);
        a.setCreatedBy(userRepository.findById(creatorId).orElseThrow());
        a.getUsers().add(userRepository.findById(creatorId).orElseThrow());
        return assessmentRepository.save(a).getId();
    }

    private Long newUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return userRepository.save(u).getId();
    }
}
