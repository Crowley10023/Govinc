package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentControlAnswerRepository;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-01: characterization of {@code POST /assessment/create} before the creation logic is extracted into a
 * service. Pins what the server does today, including the lenient parts (unknown ids are ignored, the compliance
 * check is not checked against the catalog, the organisation unit is optional). The published event, the denied
 * ASSESSOR without event and the unknown catalog are already covered by
 * {@link com.govinc.process.ProcessCreatedEventsTest} and {@link GovincIntegrationTest}.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_creation;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssessmentCreationCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentControlAnswerRepository answerRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private ComplianceCheckRepository complianceCheckRepository;
    @Autowired private OrgUnitRepository orgUnitRepository;
    @Autowired private OrgServiceRepository orgServiceRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long catalogId;
    private Long otherCatalogId;
    private Long checkId;
    private Long otherCatalogCheckId;
    private Long unitId;
    private Long serviceAId;
    private Long serviceBId;
    private Long userAId;
    private Long userBId;
    private Long ismId;
    private Long controlId;
    private Long maturityAnswerId;

    private static RequestPostProcessor admin() { return user("c7-admin").roles("ADMIN"); }

    private static RequestPostProcessor ism() { return user("c7-ism").roles("INFORMATION_SECURITY_MANAGER"); }

    private User saveUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return userRepository.save(u);
    }

    @BeforeAll
    void setUp() {
        saveUser("c7-admin", Role.ADMIN);
        ismId = saveUser("c7-ism", Role.INFORMATION_SECURITY_MANAGER).getId();
        saveUser("c7-assessor", Role.ASSESSOR);
        saveUser("c7-delegate", Role.ASSESSMENT_DELEGATE);
        saveUser("c7-leader", Role.ORGANISATION_TEAM_LEADER);
        userAId = saveUser("c7-user-a", Role.ASSESSOR).getId();
        userBId = saveUser("c7-user-b", Role.ASSESSOR).getId();

        controlId = controlRepository.save(new SecurityControl("C7 Control", "Detail", "C7-1")).getId();
        MaturityAnswer answer = new MaturityAnswer("C7 Answer", "Described");
        answer.setRating(50);
        maturityAnswerId = maturityAnswerRepository.save(answer).getId();

        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("C7 Catalog");
        catalogId = catalogRepository.save(catalog).getId();
        SecurityCatalog other = new SecurityCatalog();
        other.setName("C7 Other Catalog");
        other = catalogRepository.save(other);
        otherCatalogId = other.getId();

        checkId = complianceCheck("C7 Check", catalogRepository.findById(catalogId).orElseThrow());
        otherCatalogCheckId = complianceCheck("C7 Other Check", other);

        OrgUnit unit = new OrgUnit();
        unit.setName("C7 Unit (North)");
        unitId = orgUnitRepository.save(unit).getId();
        serviceAId = orgServiceRepository.save(new OrgService("C7 Service A", "a")).getId();
        serviceBId = orgServiceRepository.save(new OrgService("C7 Service B", "b")).getId();
    }

    private Long complianceCheck(String name, SecurityCatalog catalog) {
        ComplianceCheck check = new ComplianceCheck();
        check.setName(name);
        check.setSecurityCatalog(catalog);
        return complianceCheckRepository.save(check).getId();
    }

    private record Snap(Long id, AssessmentStatus status, LocalDate creationDate, Long createdById, Long catalogId,
                        Long orgUnitId, Long checkId, Long predecessorId, boolean guide, Set<Long> serviceIds,
                        Set<Long> userIds) { }

    private Snap snap(String name) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(s -> {
            Assessment a = assessmentRepository.findAll().stream().filter(x -> name.equals(x.getName())).findFirst()
                    .orElseThrow(() -> new AssertionError("no assessment named " + name));
            return new Snap(a.getId(), a.getStatus(), a.getCreationDate(),
                    a.getCreatedBy() == null ? null : a.getCreatedBy().getId(),
                    a.getSecurityCatalog() == null ? null : a.getSecurityCatalog().getId(),
                    a.getOrgUnit() == null ? null : a.getOrgUnit().getId(),
                    a.getComplianceCheck() == null ? null : a.getComplianceCheck().getId(),
                    a.getPredecessor() == null ? null : a.getPredecessor().getId(),
                    a.isGuideVisibleInDirect(),
                    a.getOrgServices().stream().map(OrgService::getId).collect(Collectors.toSet()),
                    a.getUsers().stream().map(User::getId).collect(Collectors.toSet()));
        });
    }

    private MockHttpServletRequestBuilder create(RequestPostProcessor who) {
        return post("/assessment/create").with(who).with(csrf());
    }

    private long countAll() { return assessmentRepository.count(); }

    @Test
    void adminAndIsmCreateAnOpenAssessmentAndAreRedirectedToIt() throws Exception {
        mockMvc.perform(create(admin()).param("catalogId", catalogId.toString()).param("name", "C7 By Admin"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/assessment/*"));
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 By Ism"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/assessment/*"));

        Snap byIsm = snap("C7 By Ism");
        assertThat(byIsm.status()).isEqualTo(AssessmentStatus.OPEN);
        assertThat(byIsm.creationDate()).isEqualTo(LocalDate.now());
        assertThat(byIsm.createdById()).isEqualTo(ismId);
        assertThat(snap("C7 By Admin").catalogId()).isEqualTo(catalogId);
    }

    @Test
    void everyOtherRoleIsForbiddenAndNothingIsCreated() throws Exception {
        long before = countAll();
        Map<String, String> usersByRole = Map.of("ORGANISATION_TEAM_LEADER", "c7-leader",
                "ASSESSMENT_DELEGATE", "c7-delegate", "ASSESSOR", "c7-assessor");
        usersByRole.forEach((role, username) -> {
            try {
                mockMvc.perform(create(user(username).roles(role))
                                .param("catalogId", catalogId.toString()).param("name", "C7 Forbidden " + role))
                        .andExpect(status().isForbidden());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(countAll()).isEqualTo(before);
    }

    @Test
    void theCatalogIdIsRequiredButNameAndOrgUnitAreNot() throws Exception {
        long before = countAll();
        mockMvc.perform(create(ism())).andExpect(result ->
                assertThat(result.getResponse().getStatus()).as("no redirect to a created assessment").isNotEqualTo(302));
        assertThat(countAll()).isEqualTo(before);

        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()))
                .andExpect(status().is3xxRedirection());
        assertThat(countAll()).isEqualTo(before + 1);
        Assessment created = assessmentRepository.findAll().stream()
                .filter(a -> a.getName().equals("Assessment_" + LocalDate.now())).findFirst().orElseThrow();
        assertThat(created.getName()).isEqualTo("Assessment_" + LocalDate.now());
        assertThat(created.getOrgUnit()).isNull();
    }

    @Test
    void aBlankNameIsGeneratedFromTheOrgUnitName() throws Exception {
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "   ")
                .param("orgUnitId", unitId.toString()));
        String generated = "C7_Unit_North__" + LocalDate.now();
        assertThat(assessmentRepository.findAll()).extracting(Assessment::getName).contains(generated);
        assertThat(snap(generated).orgUnitId()).isEqualTo(unitId);
    }

    @Test
    void aGivenNameIsTrimmed() throws Exception {
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "  C7 Trimmed  "));
        assertThat(assessmentRepository.findAll()).extracting(Assessment::getName).contains("C7 Trimmed");
    }

    @Test
    void allOptionalFieldsAreStored() throws Exception {
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 Full")
                .param("orgUnitId", unitId.toString())
                .param("complianceCheckId", checkId.toString())
                .param("guideVisibleInDirect", "true")
                .param("orgServiceIds", serviceAId.toString(), serviceBId.toString())
                .param("userIds", userAId.toString(), userBId.toString()))
                .andExpect(status().is3xxRedirection());

        Snap full = snap("C7 Full");
        assertThat(full.orgUnitId()).isEqualTo(unitId);
        assertThat(full.checkId()).isEqualTo(checkId);
        assertThat(full.guide()).isTrue();
        assertThat(full.serviceIds()).containsExactlyInAnyOrder(serviceAId, serviceBId);
        assertThat(full.userIds()).containsExactlyInAnyOrder(userAId, userBId);
    }

    @Test
    void theGuideFlagDefaultsToFalse() throws Exception {
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 No Guide"));
        assertThat(snap("C7 No Guide").guide()).isFalse();
    }

    @Test
    void unknownReferenceIdsAreIgnoredAndTheAssessmentIsStillCreated() throws Exception {
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 Unknown Refs")
                .param("orgUnitId", "999999").param("complianceCheckId", "999999").param("predecessorId", "999999")
                .param("orgServiceIds", "999999", serviceAId.toString())
                .param("userIds", "999999", userAId.toString()))
                .andExpect(status().is3xxRedirection());

        Snap snap = snap("C7 Unknown Refs");
        assertThat(snap.orgUnitId()).isNull();
        assertThat(snap.checkId()).isNull();
        assertThat(snap.predecessorId()).isNull();
        assertThat(snap.serviceIds()).containsExactly(serviceAId);
        assertThat(snap.userIds()).containsExactly(userAId);
    }

    @Test
    void aComplianceCheckOfAnotherCatalogIsNotRejectedOnTheServer() throws Exception {
        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 Foreign Check")
                .param("complianceCheckId", otherCatalogCheckId.toString()))
                .andExpect(status().is3xxRedirection());

        Snap snap = snap("C7 Foreign Check");
        assertThat(snap.checkId()).isEqualTo(otherCatalogCheckId);
        assertThat(snap.catalogId()).isEqualTo(catalogId).isNotEqualTo(otherCatalogId);
    }

    @Test
    void thePredecessorIsLinkedAndItsAnswersAreCopiedAsIndependentRows() throws Exception {
        Long predecessorId = new TransactionTemplate(transactionManager).execute(s -> {
            Assessment predecessor = new Assessment();
            predecessor.setName("C7 Predecessor");
            predecessor.setCreationDate(LocalDate.now());
            predecessor = assessmentRepository.save(predecessor);
            AssessmentControlAnswer answer = new AssessmentControlAnswer(
                    controlRepository.findById(controlId).orElseThrow(),
                    maturityAnswerRepository.findById(maturityAnswerId).orElseThrow(), "kept comment");
            answer.setIsOverride(true);
            answer = answerRepository.save(answer);
            AssessmentDetails details = new AssessmentDetails();
            Set<Assessment> assessments = new HashSet<>();
            assessments.add(predecessor);
            details.setAssessments(assessments);
            details.setDate(LocalDate.now());
            details.setControlAnswers(new HashSet<>(Set.of(answer)));
            detailsService.save(details);
            return predecessor.getId();
        });

        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 Successor")
                .param("predecessorId", predecessorId.toString()))
                .andExpect(status().is3xxRedirection());

        assertThat(snap("C7 Successor").predecessorId()).isEqualTo(predecessorId);
        Long successorId = snap("C7 Successor").id();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Optional<AssessmentDetails> predecessorDetails = detailsService.findByAssessmentId(predecessorId);
            Optional<AssessmentDetails> successorDetails = detailsService.findByAssessmentId(successorId);
            assertThat(successorDetails).isPresent();
            assertThat(successorDetails.get().getId()).isNotEqualTo(predecessorDetails.orElseThrow().getId());
            assertThat(successorDetails.get().getControlAnswers()).hasSize(1);
            AssessmentControlAnswer copy = successorDetails.get().getControlAnswers().iterator().next();
            AssessmentControlAnswer original = predecessorDetails.get().getControlAnswers().iterator().next();
            assertThat(copy.getId()).isNotEqualTo(original.getId());
            assertThat(copy.getSecurityControl().getId()).isEqualTo(controlId);
            assertThat(copy.getMaturityAnswer().getId()).isEqualTo(maturityAnswerId);
            assertThat(copy.getComment()).isEqualTo("kept comment");
            assertThat(copy.getIsOverride()).isTrue();
        });
    }

    @Test
    void aPredecessorWithoutAnswersOnlyLinksTheAssessments() throws Exception {
        Long predecessorId = new TransactionTemplate(transactionManager).execute(s -> {
            Assessment predecessor = new Assessment();
            predecessor.setName("C7 Empty Predecessor");
            predecessor.setCreationDate(LocalDate.now());
            return assessmentRepository.save(predecessor).getId();
        });

        mockMvc.perform(create(ism()).param("catalogId", catalogId.toString()).param("name", "C7 Empty Successor")
                .param("predecessorId", predecessorId.toString()))
                .andExpect(status().is3xxRedirection());

        Snap empty = snap("C7 Empty Successor");
        assertThat(empty.predecessorId()).isEqualTo(predecessorId);
        assertThat(detailsService.findByAssessmentId(empty.id())).isEmpty();
    }
}
