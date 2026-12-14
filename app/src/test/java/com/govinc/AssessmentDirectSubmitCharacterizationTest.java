package com.govinc;

import com.govinc.assessment.*;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-006 PE-02: characterization of the anonymous submit-for-review of the direct link
 * ({@code POST /assessment-direct/{url}/finalize}). The 200/409 happy path is pinned by
 * {@link AssessmentDirectReviewTaskTest} and {@link AssessmentSnapshotIntegrationTest}; this class
 * adds the remaining outcomes. CR-007 C7-31: the review task now comes from the seeded process "Assessment ready for
 * review" (asynchronous, after the commit), so the tests that expect it activate that process and wait for its run.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_direct;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssessmentDirectSubmitCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private org.springframework.context.ApplicationContext context;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentUrlsService urlsService;
    @Autowired private GovernanceTaskRepository taskRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;

    private Long creatorId;
    private Long controlId;
    private Long answerId;

    @BeforeAll
    void setUp() {
        Long[] adminId = new Long[1];
        write(() -> {
            User admin = new User("ds-admin", "ds-admin", "ds-admin@local");
            admin.setRole(Role.ADMIN);
            adminId[0] = userRepository.save(admin).getId();
            User creator = new User("ds-creator", "ds-creator", "ds-creator@local");
            creator.setRole(Role.ASSESSOR);
            creatorId = userRepository.save(creator).getId();
            controlId = controlRepository.save(new SecurityControl("DS Control", "Detail", "DS-1")).getId();
            MaturityAnswer answer = new MaturityAnswer("Managed", "Managed");
            answer.setRating(75);
            answerId = maturityAnswerRepository.save(answer).getId();
            return null;
        });
        // CR-007 C7-31: the review task is created by the seeded process, which must be active
        ReviewProcessTestSupport.activateSeededProcess(context, adminId[0]);
    }

    @Test
    void unknownLinkReturns404() throws Exception {
        mockMvc.perform(post("/assessment-direct/{url}/finalize", "no-such-link").with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void passwordProtectedLinkRequiresUnlockAndLeavesTheAssessmentUntouched() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, true);
        AssessmentUrls link = urlsService.createOrReplaceUrl(id);
        urlsService.setPassword(link.getId(), "s3cret");
        mockMvc.perform(post("/assessment-direct/{url}/finalize", link.getUrl()).with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.reason").value("password_required"));
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.OPEN);
        assertThat(tasksOf(id)).isEmpty();
    }

    @Test
    void anyStatusOtherThanOpenIsRejectedWith409() throws Exception {
        for (AssessmentStatus status : List.of(AssessmentStatus.REVIEW, AssessmentStatus.COMPLETED, AssessmentStatus.CLOSED)) {
            Long id = newAssessment(status, true, true);
            String url = urlsService.createOrReplaceUrl(id).getUrl();
            mockMvc.perform(post("/assessment-direct/{url}/finalize", url).with(csrf()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false));
            assertThat(statusOf(id)).isEqualTo(status);
            assertThat(tasksOf(id)).isEmpty();
        }
    }

    @Test
    void submitWithoutAnsweredControlIsRejectedWith422() throws Exception {
        Long noDetails = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment-direct/{url}/finalize", urlsService.createOrReplaceUrl(noDetails).getUrl()).with(csrf()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false));
        assertThat(statusOf(noDetails)).isEqualTo(AssessmentStatus.OPEN);

        Long onlyNotApplicable = newAssessment(AssessmentStatus.OPEN, true, false);
        write(() -> {
            AssessmentControlAnswer notApplicable = new AssessmentControlAnswer(
                    controlRepository.findById(controlId).orElseThrow(), maturityAnswerRepository.findById(answerId).orElseThrow());
            notApplicable.setIsNotApplicable(true);
            AssessmentDetails details = new AssessmentDetails();
            details.getAssessments().add(assessmentRepository.findById(onlyNotApplicable).orElseThrow());
            details.getControlAnswers().add(notApplicable);
            detailsService.save(details);
            return null;
        });
        mockMvc.perform(post("/assessment-direct/{url}/finalize", urlsService.createOrReplaceUrl(onlyNotApplicable).getUrl()).with(csrf()))
                .andExpect(status().isUnprocessableEntity());
        assertThat(statusOf(onlyNotApplicable)).isEqualTo(AssessmentStatus.OPEN);
        assertThat(tasksOf(onlyNotApplicable)).isEmpty();
    }

    @Test
    void successfulSubmitMovesToReviewAndCreatesOneTaskForTheCreator() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, true);
        String url = urlsService.createOrReplaceUrl(id).getUrl();
        mockMvc.perform(post("/assessment-direct/{url}/finalize", url).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.REVIEW);
        List<GovernanceTask> tasks = ReviewProcessTestSupport.tasksAfterRun(context, id);
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getAssignedUser().getId()).isEqualTo(creatorId);
        assertThat(tasks.get(0).getTitle()).isEqualTo("Assessment ready for review: DS assessment " + id);
    }

    @Test
    void successfulSubmitWithoutCreatorCreatesNoTask() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, false, true);
        mockMvc.perform(post("/assessment-direct/{url}/finalize", urlsService.createOrReplaceUrl(id).getUrl()).with(csrf()))
                .andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(ReviewProcessTestSupport.tasksAfterRun(context, id)).isEmpty();
    }

    @Test
    void unlockedPasswordSessionCanSubmit() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, true);
        AssessmentUrls link = urlsService.createOrReplaceUrl(id);
        urlsService.setPassword(link.getId(), "s3cret");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("assessmentDirectUnlocked_" + link.getUrl(), sha256("s3cret"));
        mockMvc.perform(post("/assessment-direct/{url}/finalize", link.getUrl()).session(session).with(csrf()))
                .andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo(AssessmentStatus.REVIEW);
    }

    private static String sha256(String value) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        return java.util.HexFormat.of().formatHex(digest.digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private Long newAssessment(AssessmentStatus status, boolean withCreator, boolean withAnswer) {
        return write(() -> {
            Assessment a = new Assessment(null, LocalDate.now(), "DS assessment", status);
            if (withCreator) {
                a.setCreatedBy(userRepository.findById(creatorId).orElseThrow());
            }
            a = assessmentRepository.save(a);
            a.setName("DS assessment " + a.getId());
            a = assessmentRepository.save(a);
            if (withAnswer) {
                AssessmentDetails details = new AssessmentDetails();
                details.getAssessments().add(a);
                details.getControlAnswers().add(new AssessmentControlAnswer(
                        controlRepository.findById(controlId).orElseThrow(), maturityAnswerRepository.findById(answerId).orElseThrow()));
                detailsService.save(details);
            }
            return a.getId();
        });
    }

    private AssessmentStatus statusOf(Long id) {
        return write(() -> assessmentRepository.findById(id).orElseThrow().getStatus());
    }

    private List<GovernanceTask> tasksOf(Long assessmentId) {
        return write(() -> taskRepository.findAll().stream()
                .filter(t -> t.getAssessment() != null && assessmentId.equals(t.getAssessment().getId()))
                .peek(t -> t.getAssignedUser())
                .toList());
    }

    private <T> T write(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(s -> work.get());
    }
}
