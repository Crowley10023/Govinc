package com.govinc;

import com.govinc.assessment.*;
import com.govinc.catalog.*;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.TaskStatus;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-006 PE-01: characterization of the assessment status transitions of the internal UI
 * ({@code /change-status}, {@code /finalize}, {@code /ready-for-review}, {@code /reopen}).
 * Documents today's behaviour, including its inconsistencies, so the later refactoring into a central
 * transition service can be proven behaviour-preserving.
 * <p>
 * CR-007 C7-31: the review task is no longer created inside the transition but by the seeded process "Assessment ready
 * for review" (asynchronously after the commit). The tests that expect the task activate that process and wait for its
 * run; the expected task is unchanged.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_transitions;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssessmentStatusTransitionCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private org.springframework.context.ApplicationContext context;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private GovernanceTaskRepository taskRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;

    private Long catalogId;
    private Set<Long> catalogControlIds;
    private Long adminId;
    private Long ismId;
    private Long creatorId;
    private Long otherId;
    private Long intervieweeId;

    private static RequestPostProcessor admin() { return user("ct-admin").roles("ADMIN"); }
    private static RequestPostProcessor ism() { return user("ct-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor creator() { return user("ct-creator").roles("ASSESSOR"); }
    private static RequestPostProcessor other() { return user("ct-other").roles("ASSESSOR"); }
    private static RequestPostProcessor interviewee() { return user("ct-interviewee").roles("ASSESSOR"); }

    record Snapshot(AssessmentStatus status, LocalDate closeDate, Long closedById, Set<Long> snapshotControlIds) { }

    @BeforeAll
    void setUp() {
        write(() -> {
            adminId = newUser("ct-admin", Role.ADMIN);
            ismId = newUser("ct-ism", Role.INFORMATION_SECURITY_MANAGER);
            creatorId = newUser("ct-creator", Role.ASSESSOR);
            otherId = newUser("ct-other", Role.ASSESSOR);
            intervieweeId = newUser("ct-interviewee", Role.ASSESSOR);

            MaturityAnswer answer = new MaturityAnswer("Managed", "Managed");
            answer.setRating(75);
            answer = maturityAnswerRepository.save(answer);
            MaturityModel model = new MaturityModel();
            model.setName("CT Model");
            model.setDescription("CT");
            model.setMaturityAnswers(new LinkedHashSet<>(List.of(answer)));
            model = maturityModelRepository.save(model);

            List<SecurityControl> controls = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                controls.add(controlRepository.save(new SecurityControl("CT Control " + i, "Detail " + i, "CT-" + i)));
            }
            SecurityCatalog catalog = new SecurityCatalog();
            catalog.setName("CT Catalog");
            catalog.setDescription("CT");
            catalog.setRevision("1.0");
            catalog.setMaturityModel(model);
            catalog.setSecurityControls(new LinkedHashSet<>(controls));
            catalog = catalogRepository.save(catalog);
            catalogId = catalog.getId();
            catalogControlIds = controls.stream().map(SecurityControl::getId).collect(Collectors.toSet());
            return null;
        });
        // CR-007 C7-31: the review task is created by the seeded process, which must be active
        ReviewProcessTestSupport.activateSeededProcess(context, adminId);
    }

    // ---------------------------------------------------------------- /finalize

    @Test
    void finalizeClosesAndStampsCloseDateClosedBySnapshotAndCompletedDate() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, true);
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/" + id));
        Snapshot s = snapshot(id);
        assertThat(s.status()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(s.closeDate()).isEqualTo(LocalDate.now());
        assertThat(s.closedById()).isEqualTo(ismId);
        assertThat(s.snapshotControlIds()).isEqualTo(catalogControlIds);
        assertThat(read(() -> detailsService.findByAssessmentId(id).orElseThrow().getCompletedDate()))
                .isEqualTo(LocalDate.now());
        assertThat(tasksOf(id)).isEmpty();
    }

    @Test
    void finalizeAllowsAdminWithoutBeingAssignedOrCreator() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW, false, false);
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(admin()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(snapshot(id).closedById()).isEqualTo(adminId);
    }

    @Test
    void finalizeWithoutDetailsStillClosesAssessment() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, false, false);
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(read(() -> detailsService.findByAssessmentId(id))).isEmpty();
    }

    @Test
    void finalizeIsDeniedForOtherRolesEvenForTheCreator() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(creator()).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.OPEN);
    }

    @Test
    void finalizeOfUnknownAssessmentRedirects() throws Exception {
        mockMvc.perform(post("/assessment/{id}/finalize", 987654L).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/987654"));
    }

    // ---------------------------------------------------------------- /change-status

    static Stream<org.junit.jupiter.params.provider.Arguments> allStatusPairs() {
        List<org.junit.jupiter.params.provider.Arguments> pairs = new ArrayList<>();
        for (AssessmentStatus from : AssessmentStatus.values()) {
            for (AssessmentStatus to : AssessmentStatus.values()) {
                pairs.add(org.junit.jupiter.params.provider.Arguments.of(from, to));
            }
        }
        return pairs.stream();
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("allStatusPairs")
    void changeStatusAppliesTodaysRulesForEveryPair(AssessmentStatus from, AssessmentStatus to) throws Exception {
        Long id = newAssessment(from, true, false);
        if (from == AssessmentStatus.CLOSED) {
            write(() -> {
                Assessment a = assessmentRepository.findById(id).orElseThrow();
                a.setCloseDate(LocalDate.now().minusDays(3));
                a.setClosedBy(userRepository.findById(creatorId).orElseThrow());
                a.setSnapshotControls(new HashSet<>(controlRepository.findAllById(catalogControlIds)));
                assessmentRepository.save(a);
                return null;
            });
        }
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", to.name()).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/" + id));
        Snapshot s = snapshot(id);
        assertThat(s.status()).isEqualTo(to);
        if (from == to) {
            assertThat(tasksOf(id)).isEmpty();
            if (from == AssessmentStatus.CLOSED) {
                assertThat(s.closeDate()).isEqualTo(LocalDate.now().minusDays(3));
                assertThat(s.closedById()).isEqualTo(creatorId);
            }
            return;
        }
        if (to == AssessmentStatus.CLOSED) {
            assertThat(s.closeDate()).isEqualTo(LocalDate.now());
            assertThat(s.closedById()).isEqualTo(ismId);
            assertThat(s.snapshotControlIds()).isEqualTo(catalogControlIds);
        } else if (from == AssessmentStatus.CLOSED) {
            assertThat(s.closeDate()).isNull();
            assertThat(s.closedById()).isNull();
            assertThat(s.snapshotControlIds()).isEqualTo(catalogControlIds);
        }
        if (to == AssessmentStatus.REVIEW) {
            assertThat(ReviewProcessTestSupport.tasksAfterRun(context, id)).hasSize(1);
        } else {
            assertThat(tasksOf(id)).isEmpty();
        }
    }

    @Test
    void changeStatusToReviewCreatesReviewTaskForTheCreator() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "REVIEW").with(creator()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        List<GovernanceTask> tasks = ReviewProcessTestSupport.tasksAfterRun(context, id);
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getTitle()).isEqualTo("Assessment ready for review: CT assessment " + id);
        assertThat(tasks.get(0).getStatus()).isEqualTo(TaskStatus.IDENTIFIED);
        assertThat(tasks.get(0).getAssignedUser().getId()).isEqualTo(creatorId);
        assertThat(tasks.get(0).getCreatedBy().getId()).isEqualTo(creatorId);
    }

    @Test
    void changeStatusToReviewCreatesNoTaskWithoutCreator() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, false, false);
        write(() -> {
            Assessment a = assessmentRepository.findById(id).orElseThrow();
            a.getUsers().add(userRepository.findById(ismId).orElseThrow());
            assessmentRepository.save(a);
            return null;
        });
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "REVIEW").with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(ReviewProcessTestSupport.tasksAfterRun(context, id)).isEmpty();
    }

    @Test
    void changeStatusAcceptsTrimmedLowerCaseValuesAndIgnoresUnknownOnes() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "bogus").with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/" + id));
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.OPEN);
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "  review ").with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.REVIEW);
    }

    @Test
    void changeStatusWithoutNewStatusMovesForwardOnly() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment/{id}/change-status", id).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(ReviewProcessTestSupport.tasksAfterRun(context, id)).hasSize(1);
        mockMvc.perform(post("/assessment/{id}/change-status", id).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        Snapshot closed = snapshot(id);
        assertThat(closed.status()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(closed.closedById()).isEqualTo(ismId);
        mockMvc.perform(post("/assessment/{id}/change-status", id).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(tasksOf(id)).hasSize(1);

        Long completed = newAssessment(AssessmentStatus.COMPLETED, true, false);
        mockMvc.perform(post("/assessment/{id}/change-status", completed).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(completed).status()).isEqualTo(AssessmentStatus.COMPLETED);
    }

    @Test
    void changeStatusIsAllowedForTheCreatorIncludingClosing() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW, true, false);
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "CLOSED").with(creator()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        Snapshot s = snapshot(id);
        assertThat(s.status()).isEqualTo(AssessmentStatus.CLOSED);
        assertThat(s.closedById()).isEqualTo(creatorId);
    }

    @Test
    void changeStatusIsDeniedForNonCreatorsAndUnassignedManagers() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "REVIEW").with(other()).with(csrf()))
                .andExpect(status().isForbidden());
        // An admin who is neither creator nor assigned to the assessment is denied as well.
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "REVIEW").with(admin()).with(csrf()))
                .andExpect(status().isForbidden());
        write(() -> {
            Assessment a = assessmentRepository.findById(id).orElseThrow();
            a.getUsers().clear();
            assessmentRepository.save(a);
            return null;
        });
        mockMvc.perform(post("/assessment/{id}/change-status", id).param("newStatus", "REVIEW").with(ism()).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.OPEN);
        assertThat(tasksOf(id)).isEmpty();
    }

    @Test
    void changeStatusOfUnknownAssessmentRedirects() throws Exception {
        mockMvc.perform(post("/assessment/{id}/change-status", 987654L).param("newStatus", "REVIEW").with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/987654"));
    }

    // ---------------------------------------------------------------- /ready-for-review

    @Test
    void readyForReviewByIntervieweeMovesOpenToReviewWithTask() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        write(() -> {
            Assessment a = assessmentRepository.findById(id).orElseThrow();
            a.getInterviewees().add(userRepository.findById(intervieweeId).orElseThrow());
            assessmentRepository.save(a);
            return null;
        });
        mockMvc.perform(post("/assessment/{id}/ready-for-review", id).with(interviewee()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/" + id));
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.REVIEW);
        assertThat(ReviewProcessTestSupport.tasksAfterRun(context, id)).hasSize(1);
    }

    @Test
    void readyForReviewIsAllowedForManagersAndDeniedForOtherUsers() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, false);
        mockMvc.perform(post("/assessment/{id}/ready-for-review", id).with(other()).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.OPEN);
        mockMvc.perform(post("/assessment/{id}/ready-for-review", id).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.REVIEW);
    }

    @Test
    void readyForReviewOnlyActsOnOpenAssessments() throws Exception {
        for (AssessmentStatus from : List.of(AssessmentStatus.REVIEW, AssessmentStatus.COMPLETED, AssessmentStatus.CLOSED)) {
            Long id = newAssessment(from, true, false);
            mockMvc.perform(post("/assessment/{id}/ready-for-review", id).with(ism()).with(csrf()))
                    .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/" + id));
            assertThat(snapshot(id).status()).isEqualTo(from);
            assertThat(tasksOf(id)).isEmpty();
        }
    }

    @Test
    void readyForReviewOfUnknownAssessmentRedirects() throws Exception {
        mockMvc.perform(post("/assessment/{id}/ready-for-review", 987654L).with(ism()).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/assessment/987654"));
    }

    // ---------------------------------------------------------------- /reopen

    @Test
    void reopenResetsStatusCloseDateAndSnapshotButKeepsClosedBy() throws Exception {
        Long id = newAssessment(AssessmentStatus.OPEN, true, true);
        mockMvc.perform(post("/assessment/{id}/finalize", id).with(ism()).with(csrf()));
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.CLOSED);

        mockMvc.perform(post("/assessment/{id}/reopen", id).with(ism()).with(csrf()))
                .andExpect(status().isOk());
        Snapshot s = snapshot(id);
        assertThat(s.status()).isEqualTo(AssessmentStatus.OPEN);
        assertThat(s.closeDate()).isNull();
        assertThat(s.snapshotControlIds()).isEmpty();
        // Documented inconsistency: unlike /change-status, reopen does not clear closedBy.
        assertThat(s.closedById()).isEqualTo(ismId);
        assertThat(tasksOf(id)).isEmpty();
    }

    @Test
    void reopenWorksFromAnyStatusAndForUnknownIdsReturnsOk() throws Exception {
        Long id = newAssessment(AssessmentStatus.REVIEW, true, false);
        mockMvc.perform(post("/assessment/{id}/reopen", id).with(admin()).with(csrf())).andExpect(status().isOk());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.OPEN);
        mockMvc.perform(post("/assessment/{id}/reopen", 987654L).with(ism()).with(csrf())).andExpect(status().isOk());
    }

    @Test
    void reopenIsDeniedForOtherRoles() throws Exception {
        Long id = newAssessment(AssessmentStatus.CLOSED, true, false);
        mockMvc.perform(post("/assessment/{id}/reopen", id).with(creator()).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(snapshot(id).status()).isEqualTo(AssessmentStatus.CLOSED);
    }

    // ---------------------------------------------------------------- helpers

    private Long newAssessment(AssessmentStatus status, boolean withCreator, boolean withDetails) {
        return write(() -> {
            Assessment a = new Assessment(catalogRepository.findById(catalogId).orElseThrow(),
                    LocalDate.now(), "CT assessment", status);
            if (withCreator) {
                a.setCreatedBy(userRepository.findById(creatorId).orElseThrow());
            }
            a.getUsers().add(userRepository.findById(ismId).orElseThrow());
            a = assessmentRepository.save(a);
            a.setName("CT assessment " + a.getId());
            a = assessmentRepository.save(a);
            if (withDetails) {
                AssessmentDetails details = new AssessmentDetails();
                details.getAssessments().add(a);
                details.setDate(LocalDate.now());
                detailsService.save(details);
            }
            return a.getId();
        });
    }

    private Long newUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return userRepository.save(u).getId();
    }

    private Snapshot snapshot(Long id) {
        return read(() -> {
            Assessment a = assessmentRepository.findById(id).orElseThrow();
            return new Snapshot(a.getStatus(), a.getCloseDate(),
                    a.getClosedBy() != null ? a.getClosedBy().getId() : null,
                    a.getSnapshotControls().stream().map(SecurityControl::getId).collect(Collectors.toSet()));
        });
    }

    private List<GovernanceTask> tasksOf(Long assessmentId) {
        return read(() -> taskRepository.findAll().stream()
                .filter(t -> t.getAssessment() != null && assessmentId.equals(t.getAssessment().getId()))
                .peek(t -> { t.getAssignedUser(); t.getCreatedBy(); })
                .toList());
    }

    private <T> T read(java.util.function.Supplier<T> work) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(s -> work.get());
    }

    private <T> T write(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(s -> work.get());
    }
}
