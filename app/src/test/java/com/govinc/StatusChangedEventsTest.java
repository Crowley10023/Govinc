package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentUrlsService;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.TaskStatus;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.process.event.GovernanceTaskStatusChangedEvent;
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
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * CR-006 PE-11 / PE-12: exactly one domain event per real status change of an assessment or governance task,
 * delivered after commit, and none when the status is unchanged or the request is rejected.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_events;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StatusChangedEventsTest {

    static class Recorder {
        final List<AssessmentStatusChangedEvent> assessments = new CopyOnWriteArrayList<>();
        final List<GovernanceTaskStatusChangedEvent> tasks = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(AssessmentStatusChangedEvent event) { assessments.add(event); }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void on(GovernanceTaskStatusChangedEvent event) { tasks.add(event); }
    }

    @TestConfiguration
    static class RecorderConfig {
        @Bean
        Recorder statusEventRecorder() { return new Recorder(); }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private Recorder recorder;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentUrlsService urlsService;
    @Autowired private GovernanceTaskRepository taskRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;

    private Long ismId;
    private Long creatorId;

    private static RequestPostProcessor ism() { return user("ev-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor other() { return user("ev-other").roles("ASSESSOR"); }

    @BeforeAll
    void setUp() {
        ismId = newUser("ev-ism", Role.INFORMATION_SECURITY_MANAGER);
        creatorId = newUser("ev-creator", Role.ASSESSOR);
        newUser("ev-other", Role.ASSESSOR);
    }

    @BeforeEach
    void clear() {
        recorder.assessments.clear();
        recorder.tasks.clear();
    }

    // ---------------------------------------------------------------- assessments

    @Test
    void everyRealAssessmentTransitionPublishesExactlyOneEventAfterCommit() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN);
        changeStatus(id, "REVIEW");
        AssessmentStatusChangedEvent first = assertSingle(id, AssessmentStatus.OPEN, AssessmentStatus.REVIEW, StatusChangeOrigin.UI);
        assertThat(first.actorId()).isEqualTo(ismId);
        assertThat(first.processRunId()).isNull();
        assertThat(first.eventId()).isNotNull();
        changeStatus(id, "CLOSED");
        assertSingle(id, AssessmentStatus.REVIEW, AssessmentStatus.CLOSED, StatusChangeOrigin.UI);
        changeStatus(id, "COMPLETED");
        assertSingle(id, AssessmentStatus.CLOSED, AssessmentStatus.COMPLETED, StatusChangeOrigin.UI);
        changeStatus(id, "OPEN");
        assertSingle(id, AssessmentStatus.COMPLETED, AssessmentStatus.OPEN, StatusChangeOrigin.UI);
    }

    @Test
    void finalizeReopenAndReadyForReviewPublishOneEventEach() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN);
        mockMvc.perform(post("/assessment/{id}/ready-for-review", id).with(ism()).with(csrf()));
        assertSingle(id, AssessmentStatus.OPEN, AssessmentStatus.REVIEW, StatusChangeOrigin.UI);
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(ism()).with(csrf()));
        assertSingle(id, AssessmentStatus.REVIEW, AssessmentStatus.CLOSED, StatusChangeOrigin.UI);
        mockMvc.perform(post("/assessment/{id}/reopen", id).with(ism()).with(csrf()));
        assertSingle(id, AssessmentStatus.CLOSED, AssessmentStatus.OPEN, StatusChangeOrigin.UI);
    }

    @Test
    void noEventWhenTheStatusIsUnchangedInvalidOrTheRequestIsRejected() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN);
        changeStatus(id, "OPEN");
        changeStatus(id, "bogus");
        mockMvc.perform(post("/assessment/{id}/reopen", id).with(ism()).with(csrf()));
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(other()).with(csrf()));
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "REVIEW").with(other()).with(csrf()));
        mockMvc.perform(post("/assessment/{id}/ready-for-review", id).with(other()).with(csrf()));
        changeStatus(987654L, "REVIEW");
        assertThat(recorder.assessments).isEmpty();

        Long closed = newAssessment(AssessmentStatus.CLOSED);
        mockMvc.perform(post("/assessment/{id}/finalize", closed).with(ism()).with(csrf()));
        assertThat(recorder.assessments).isEmpty();
    }

    @Test
    void directSubmitPublishesAnEventWithDirectOrigin() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN);
        MaturityAnswer answer = new MaturityAnswer("Managed", "Managed");
        answer.setRating(75);
        answer = maturityAnswerRepository.save(answer);
        SecurityControl control = controlRepository.save(new SecurityControl("EV Control", "Detail", "EV-1"));
        AssessmentDetails details = new AssessmentDetails();
        details.getAssessments().add(assessmentRepository.findById(id).orElseThrow());
        details.getControlAnswers().add(new AssessmentControlAnswer(control, answer));
        detailsService.save(details);
        String url = urlsService.createOrReplaceUrl(id).getUrl();

        mockMvc.perform(post("/assessment-direct/{url}/finalize", url).with(csrf()));
        AssessmentStatusChangedEvent event = assertSingle(id, AssessmentStatus.OPEN, AssessmentStatus.REVIEW, StatusChangeOrigin.DIRECT);
        assertThat(event.actorId()).isNull();
        mockMvc.perform(post("/assessment-direct/{url}/finalize", url).with(csrf()));
        assertThat(recorder.assessments).isEmpty();
    }

    // ---------------------------------------------------------------- governance tasks

    @Test
    void taskStatusEndpointPublishesOneEventPerRealChange() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED);
        taskStatus(id, "DONE");
        assertThat(recorder.tasks).hasSize(1);
        GovernanceTaskStatusChangedEvent event = recorder.tasks.get(0);
        assertThat(event.taskId()).isEqualTo(id);
        assertThat(event.from()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(event.to()).isEqualTo(TaskStatus.DONE);
        assertThat(event.actorId()).isEqualTo(ismId);
        assertThat(event.origin()).isEqualTo(StatusChangeOrigin.UI);
        assertThat(event.processRunId()).isNull();
        assertThat(event.eventId()).isNotNull();

        taskStatus(id, "DONE");
        taskStatus(987654L, "DONE");
        taskStatus(id, "NOPE");
        assertThat(recorder.tasks).hasSize(1);
    }

    @Test
    void taskUpdateEndpointPublishesAnEventOnlyWhenTheStatusChanges() throws Exception {
        Long id = newTask(TaskStatus.IDENTIFIED);
        mockMvc.perform(put("/governance/tasks/{id}", id).with(ism()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Renamed\"}"));
        assertThat(recorder.tasks).isEmpty();
        mockMvc.perform(put("/governance/tasks/{id}", id).with(ism()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Renamed\",\"status\":\"IDENTIFIED\"}"));
        assertThat(recorder.tasks).isEmpty();
        mockMvc.perform(put("/governance/tasks/{id}", id).with(ism()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"IN_PROGRESS\"}"));
        assertThat(recorder.tasks).hasSize(1);
        assertThat(recorder.tasks.get(0).from()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(recorder.tasks.get(0).to()).isEqualTo(TaskStatus.IN_PROGRESS);
        mockMvc.perform(put("/governance/tasks/{id}", id).with(other()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"DONE\"}"));
        assertThat(recorder.tasks).hasSize(1);
    }

    // ---------------------------------------------------------------- helpers

    private void changeStatus(Long id, String status) throws Exception {
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", status).with(ism()).with(csrf()));
    }

    private void taskStatus(Long id, String status) throws Exception {
        mockMvc.perform(put("/governance/tasks/{id}/status", id).with(ism()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + status + "\"}"));
    }

    private AssessmentStatusChangedEvent assertSingle(Long id, AssessmentStatus from, AssessmentStatus to, StatusChangeOrigin origin) {
        assertThat(recorder.assessments).hasSize(1);
        AssessmentStatusChangedEvent event = recorder.assessments.get(0);
        assertThat(event.assessmentId()).isEqualTo(id);
        assertThat(event.from()).isEqualTo(from);
        assertThat(event.to()).isEqualTo(to);
        assertThat(event.origin()).isEqualTo(origin);
        recorder.assessments.clear();
        return event;
    }

    private Long newAssessment(AssessmentStatus status) {
        Assessment a = new Assessment(null, LocalDate.now(), "EV assessment", status);
        a.setCreatedBy(userRepository.findById(creatorId).orElseThrow());
        a.getUsers().add(userRepository.findById(ismId).orElseThrow());
        return assessmentRepository.save(a).getId();
    }

    private Long newTask(TaskStatus status) {
        GovernanceTask task = new GovernanceTask();
        task.setTitle("EV task");
        task.setStatus(status);
        return taskRepository.save(task).getId();
    }

    private Long newUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return userRepository.save(u).getId();
    }
}
