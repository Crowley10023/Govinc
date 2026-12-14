package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.QualifiedFeedback;
import com.govinc.assessment.QualifiedFeedbackService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.process.event.AssessmentCreatedEvent;
import com.govinc.process.event.QualifiedFeedbackCreatedEvent;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * CR-006 PE-14: "assessment created" is published once per created assessment (create form, and one per organisation
 * unit of a campaign) and "qualified feedback created" only when a rating is stored for the first time.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_created_events;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessCreatedEventsTest {

    static class Recorder {
        final List<AssessmentCreatedEvent> assessments = new CopyOnWriteArrayList<>();
        final List<QualifiedFeedbackCreatedEvent> feedback = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(AssessmentCreatedEvent event) { assessments.add(event); }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(QualifiedFeedbackCreatedEvent event) { feedback.add(event); }
    }

    @TestConfiguration
    static class RecorderConfig {
        @Bean
        Recorder createdEventRecorder() { return new Recorder(); }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private Recorder recorder;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private OrgUnitRepository orgUnitRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private QualifiedFeedbackService feedbackService;

    private Long catalogId;
    private Long controlId;
    private Long unitA;
    private Long unitB;
    private Long ismId;

    private static RequestPostProcessor ism() { return user("cr-ism").roles("INFORMATION_SECURITY_MANAGER"); }

    @BeforeAll
    void setUp() {
        User ism = new User("cr-ism", "cr-ism", "cr-ism@local");
        ism.setRole(Role.INFORMATION_SECURITY_MANAGER);
        ismId = userRepository.save(ism).getId();
        User other = new User("cr-other", "cr-other", "cr-other@local");
        other.setRole(Role.ASSESSOR);
        userRepository.save(other);
        controlId = controlRepository.save(new SecurityControl("Created Control", "Detail", "CC-1")).getId();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Created Catalog");
        catalogId = catalogRepository.save(catalog).getId();
        unitA = orgUnit("Created Unit A");
        unitB = orgUnit("Created Unit B");
    }

    @BeforeEach
    void clear() {
        recorder.assessments.clear();
        recorder.feedback.clear();
    }

    private Long orgUnit(String name) {
        OrgUnit unit = new OrgUnit();
        unit.setName(name);
        return orgUnitRepository.save(unit).getId();
    }

    @Test
    void theCreateFormPublishesExactlyOneEventAfterTheAssessmentExists() throws Exception {
        mockMvc.perform(post("/assessment/create").with(ism()).with(csrf()).param("catalogId", catalogId.toString()).param("name", "Created One"));
        assertThat(recorder.assessments).hasSize(1);
        AssessmentCreatedEvent event = recorder.assessments.get(0);
        assertThat(assessmentRepository.findById(event.assessmentId())).map(Assessment::getName).contains("Created One");
        assertThat(event.actorId()).isEqualTo(ismId);
    }

    @Test
    void aCampaignPublishesOneEventPerOrganisationUnit() throws Exception {
        mockMvc.perform(post("/assessment/create-campaign").with(ism()).with(csrf()).param("catalogId", catalogId.toString())
                .param("orgUnitIds", unitA.toString(), unitB.toString()));
        assertThat(recorder.assessments).hasSize(2);
        assertThat(recorder.assessments).extracting(AssessmentCreatedEvent::assessmentId).doesNotHaveDuplicates();
    }

    @Test
    void nothingIsPublishedWhenCreationIsDeniedOrNothingIsCreated() throws Exception {
        mockMvc.perform(post("/assessment/create").with(user("cr-other").roles("ASSESSOR")).with(csrf()).param("catalogId", catalogId.toString()));
        mockMvc.perform(post("/assessment/create").with(ism()).with(csrf()).param("catalogId", "999999"));
        assertThat(recorder.assessments).isEmpty();
    }

    @Test
    void qualifiedFeedbackPublishesOnlyForANewRating() {
        Assessment assessment = new Assessment();
        assessment.setName("Created Feedback Assessment");
        assessment = assessmentRepository.save(assessment);
        SecurityControl control = controlRepository.findById(controlId).orElseThrow();

        feedbackService.save(assessment, control, QualifiedFeedback.Rating.values()[0]);
        assertThat(recorder.feedback).hasSize(1);
        assertThat(recorder.feedback.get(0).assessmentId()).isEqualTo(assessment.getId());
        assertThat(recorder.feedback.get(0).controlId()).isEqualTo(controlId);

        QualifiedFeedback.Rating[] ratings = QualifiedFeedback.Rating.values();
        feedbackService.save(assessment, control, ratings[ratings.length - 1]);
        feedbackService.save(assessment, control, null);
        assertThat(recorder.feedback).hasSize(1);
    }
}
