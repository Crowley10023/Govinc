package com.govinc.assessment;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogService;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceService;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitService;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The one place that creates an assessment (CR-007 D2): used by {@code POST /assessment/create} and by the macro step
 * {@code CREATE_ASSESSMENT}. Authorization is the caller's job. The creation is lenient on purpose (unknown ids of
 * optional references are ignored); callers that need stricter rules validate before. The {@link
 * AssessmentCreatedEvent} is published inside the transaction, so it is delivered only if the surrounding transaction
 * commits.
 */
@Service
public class AssessmentCreationService {

    /**
     * Raw creation input of the create form. {@code name} may be blank (a name is generated). The CIA levels (CR-008 point 3,
     * null = not set) are only stored when the catalog has CIA enabled. {@code intervieweeIds} are the internal
     * interviewees of the assessment (may be null).
     */
    public record Request(Long catalogId, String name, Long orgUnitId, List<Long> userIds, List<Long> orgServiceIds,
                          Long predecessorId, Long complianceCheckId, boolean guideVisibleInDirect,
                          ProtectionLevel confidentiality, ProtectionLevel integrity, ProtectionLevel availability,
                          List<Long> intervieweeIds) {

        public Request(Long catalogId, String name, Long orgUnitId, List<Long> userIds, List<Long> orgServiceIds,
                       Long predecessorId, Long complianceCheckId, boolean guideVisibleInDirect,
                       ProtectionLevel confidentiality, ProtectionLevel integrity, ProtectionLevel availability) {
            this(catalogId, name, orgUnitId, userIds, orgServiceIds, predecessorId, complianceCheckId, guideVisibleInDirect,
                    confidentiality, integrity, availability, null);
        }

        public Request(Long catalogId, String name, Long orgUnitId, List<Long> userIds, List<Long> orgServiceIds,
                       Long predecessorId, Long complianceCheckId, boolean guideVisibleInDirect) {
            this(catalogId, name, orgUnitId, userIds, orgServiceIds, predecessorId, complianceCheckId, guideVisibleInDirect,
                    null, null, null, null);
        }
    }

    @Autowired
    private SecurityCatalogService securityCatalogService;
    @Autowired
    private OrgUnitService orgUnitService;
    @Autowired
    private OrgServiceService orgServiceService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private ComplianceCheckRepository complianceCheckRepository;
    @Autowired
    private AssessmentDetailsService assessmentDetailsService;
    @Autowired
    private AssessmentControlAnswerRepository assessmentControlAnswerRepository;
    @Autowired
    private AssessmentCreatedPublisher assessmentCreatedPublisher;

    /** Creates and saves the assessment; empty when the security catalog does not exist (nothing is created then). */
    @Transactional
    public Optional<Assessment> create(Request request, User actor) {
        SecurityCatalog catalog = request.catalogId() == null ? null
                : securityCatalogService.findById(request.catalogId()).orElse(null);
        if (catalog == null) {
            return Optional.empty();
        }
        Assessment assessment = new Assessment();
        String providedName = request.name();
        String assessmentName;
        if (providedName != null && !providedName.trim().isEmpty()) {
            assessmentName = providedName.trim();
        } else {
            assessmentName = "Assessment_" + LocalDate.now();
            if (request.orgUnitId() != null) {
                OrgUnit orgUnit = orgUnitService.getOrgUnit(request.orgUnitId()).orElse(null);
                if (orgUnit != null) {
                    assessmentName = orgUnit.getName().replaceAll("[^a-zA-Z0-9]+", "_") + "_" + LocalDate.now();
                }
            }
        }
        assessment.setName(assessmentName);
        assessment.setSecurityCatalog(catalog);
        assessment.setCreationDate(LocalDate.now());
        assessment.setGuideVisibleInDirect(request.guideVisibleInDirect());
        assessment.setCreatedBy(actor);
        if (catalog.isCiaEnabled()) {
            assessment.setConfidentiality(request.confidentiality());
            assessment.setIntegrity(request.integrity());
            assessment.setAvailability(request.availability());
        }
        if (request.orgUnitId() != null) {
            orgUnitService.getOrgUnit(request.orgUnitId()).ifPresent(assessment::setOrgUnit);
        }
        List<Long> userIds = request.userIds();
        if (userIds != null && !userIds.isEmpty()) {
            Set<User> users = userIds.stream()
                    .map(id -> userRepository.findById(id).orElse(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            assessment.setUsers(users);
        }
        List<Long> intervieweeIds = request.intervieweeIds();
        if (intervieweeIds != null && !intervieweeIds.isEmpty()) {
            assessment.setInterviewees(intervieweeIds.stream()
                    .map(id -> userRepository.findById(id).orElse(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet()));
        }
        List<Long> orgServiceIds = request.orgServiceIds();
        if (orgServiceIds != null && !orgServiceIds.isEmpty()) {
            Set<OrgService> orgServices = orgServiceIds.stream()
                    .map(id -> orgServiceService.getOrgService(id).orElse(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            assessment.setOrgServices(orgServices);
        }
        Assessment predecessor = null;
        if (request.predecessorId() != null) {
            predecessor = assessmentRepository.findById(request.predecessorId()).orElse(null);
            if (predecessor != null) {
                assessment.setPredecessor(predecessor);
            }
        }
        if (request.complianceCheckId() != null) {
            ComplianceCheck check = complianceCheckRepository.findById(request.complianceCheckId()).orElse(null);
            if (check != null) {
                assessment.setComplianceCheck(check);
            }
        }
        assessment = assessmentRepository.save(assessment);

        if (predecessor != null) {
            copyAnswers(predecessor, assessment);
        }

        assessmentCreatedPublisher.created(assessment);
        return Optional.of(assessment);
    }

    private void copyAnswers(Assessment predecessor, Assessment assessment) {
        Optional<AssessmentDetails> predecessorDetails = assessmentDetailsService.findByAssessmentId(predecessor.getId());
        if (predecessorDetails.isEmpty()) {
            return;
        }
        AssessmentDetails newDetails = new AssessmentDetails();
        Set<Assessment> assessments = new HashSet<>();
        assessments.add(assessment);
        newDetails.setAssessments(assessments);
        newDetails.setDate(LocalDate.now());
        Set<AssessmentControlAnswer> copiedAnswers = new HashSet<>();
        for (AssessmentControlAnswer original : predecessorDetails.get().getControlAnswers()) {
            AssessmentControlAnswer copy = new AssessmentControlAnswer(
                    original.getSecurityControl(),
                    original.getMaturityAnswer(),
                    original.getComment());
            copy.setIsOverride(original.getIsOverride());
            copy.setIsNotApplicable(original.getIsNotApplicable());
            copiedAnswers.add(assessmentControlAnswerRepository.save(copy));
        }
        newDetails.setControlAnswers(copiedAnswers);
        assessmentDetailsService.save(newDetails);
    }
}
