package com.govinc.assessment;

import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.process.event.StatusChangeOrigin;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The single place that changes {@link Assessment#getStatus()}. Callers keep their own authorization checks and
 * responses; every real status change publishes an {@link AssessmentStatusChangedEvent}.
 */
@Service
public class AssessmentStatusTransitionService {

    /**
     * Who triggers a transition, from where, and (for process actions) in which run. {@code note} is the optional text of the
     * person who changes the status (the reason when an assessment is returned for rework).
     */
    public record Context(User actor, StatusChangeOrigin origin, Long processRunId, String note) {
        public Context(User actor, StatusChangeOrigin origin, Long processRunId) {
            this(actor, origin, processRunId, null);
        }

        public static Context ui(User actor) {
            return new Context(actor, StatusChangeOrigin.UI, null, null);
        }

        public static Context direct() {
            return new Context(null, StatusChangeOrigin.DIRECT, null, null);
        }

        public Context withNote(String note) {
            return new Context(actor, origin, processRunId, note);
        }
    }

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private AssessmentDetailsService assessmentDetailsService;
    @Autowired
    private AssessmentControlAnswerRepository assessmentControlAnswerRepository;
    @Autowired
    private SecurityControlRepository securityControlRepository;
    @Autowired
    private OrgServiceInheritanceCollector inheritanceCollector;
    @Autowired
    private ApplicationEventPublisher eventPublisher;

    /** Sets REVIEW; the review task for the creator comes from the seeded process "Assessment ready for review". */
    @Transactional
    public void moveToReview(Assessment assessment, Context context) {
        AssessmentStatus from = assessment.getStatus();
        assessment.setStatus(AssessmentStatus.REVIEW);
        assessmentRepository.save(assessment);
        publishIfChanged(assessment, from, context);
    }

    /** Anonymous submit from the direct link: OPEN to REVIEW, same effects as {@link #moveToReview}. */
    @Transactional
    public void submitFromDirect(Assessment assessment) {
        moveToReview(assessment, Context.direct());
    }

    /** CLOSED state, close date, closing user, frozen control snapshot and frozen org service inheritance. */
    @Transactional
    public void finalize(Assessment assessment, Context context) {
        AssessmentStatus from = assessment.getStatus();
        Long id = assessment.getId();
        assessment.setStatus(AssessmentStatus.CLOSED);
        assessment.setCloseDate(LocalDate.now());
        assessment.setClosedBy(context.actor());
        if (assessment.getSecurityCatalog() != null) {
            assessment.setSnapshotControls(
                new HashSet<>(assessment.getSecurityCatalog().getSecurityControls()));
        }
        Map<Long, OrgServiceInheritance> inheritedAtClose = inheritanceCollector.collect(assessment);
        if (!inheritedAtClose.isEmpty()) {
            Optional<AssessmentDetails> closeDetailsOpt = assessmentDetailsService.findByAssessmentId(id);
            AssessmentDetails closeDetails;
            if (closeDetailsOpt.isPresent()) {
                closeDetails = closeDetailsOpt.get();
            } else {
                closeDetails = new AssessmentDetails();
                Set<Assessment> aSet = new HashSet<>();
                aSet.add(assessment);
                closeDetails.setAssessments(aSet);
                closeDetails.setDate(LocalDate.now());
            }
            Map<Long, AssessmentControlAnswer> closeAnswersMap = new HashMap<>();
            for (AssessmentControlAnswer aca : closeDetails.getControlAnswers()) {
                if (aca.getSecurityControl() != null) {
                    closeAnswersMap.put(aca.getSecurityControl().getId(), aca);
                }
            }
            boolean closeChanged = false;
            for (Map.Entry<Long, OrgServiceInheritance> entry : inheritedAtClose.entrySet()) {
                Long ctrlId = entry.getKey();
                OrgServiceInheritance inh = entry.getValue();
                AssessmentControlAnswer existing = closeAnswersMap.get(ctrlId);
                if (existing != null && Boolean.TRUE.equals(existing.getIsOverride())) {
                    continue;
                }
                if (existing != null && Boolean.TRUE.equals(existing.getIsNotApplicable())) {
                    continue;
                }
                if (existing != null) {
                    Long existingAnswerId = existing.getMaturityAnswer() != null ? existing.getMaturityAnswer().getId() : null;
                    Long inheritedAnswerId = inh.answer != null ? inh.answer.getId() : null;
                    if (!Objects.equals(existingAnswerId, inheritedAnswerId)) {
                        existing.setMaturityAnswer(inh.answer);
                        closeChanged = true;
                    }
                } else {
                    SecurityControl ctrl = securityControlRepository.findById(ctrlId).orElse(null);
                    if (ctrl != null) {
                        AssessmentControlAnswer newAca = new AssessmentControlAnswer(ctrl, inh.answer, inh.comment);
                        newAca = assessmentControlAnswerRepository.save(newAca);
                        closeDetails.getControlAnswers().add(newAca);
                        closeChanged = true;
                    }
                }
            }
            if (closeChanged || !closeDetailsOpt.isPresent()) {
                assessmentDetailsService.save(closeDetails);
            }
        }
        assessmentRepository.save(assessment);
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        if (detailsOpt.isPresent()) {
            AssessmentDetails details = detailsOpt.get();
            details.setCompletedDate(LocalDate.now());
            assessmentDetailsService.save(details);
        }
        publishIfChanged(assessment, from, context);
    }

    /** Moves to an explicit target status; no-op when the status is already the target. */
    @Transactional
    public void changeStatus(Assessment assessment, AssessmentStatus target, Context context) {
        if (target == assessment.getStatus()) {
            return;
        }
        if (target == AssessmentStatus.CLOSED) {
            finalize(assessment, context);
            return;
        }
        AssessmentStatus from = assessment.getStatus();
        // Reverting away from CLOSED: clear close date and closedBy
        if (from == AssessmentStatus.CLOSED) {
            assessment.setCloseDate(null);
            assessment.setClosedBy(null);
        }
        if (target == AssessmentStatus.REVIEW) {
            moveToReview(assessment, context);
        } else {
            assessment.setStatus(target);
            assessmentRepository.save(assessment);
            publishIfChanged(assessment, from, context);
        }
    }

    /** Back to OPEN and live catalog controls. Unlike {@link #changeStatus} this keeps {@code closedBy}. */
    @Transactional
    public void reopen(Assessment assessment, Context context) {
        AssessmentStatus from = assessment.getStatus();
        assessment.setStatus(AssessmentStatus.OPEN);
        assessment.setCloseDate(null);
        // Clear the frozen snapshot so the assessment uses live catalog controls again
        assessment.getSnapshotControls().clear();
        assessmentRepository.save(assessment);
        publishIfChanged(assessment, from, context);
    }

    private void publishIfChanged(Assessment assessment, AssessmentStatus from, Context context) {
        AssessmentStatus to = assessment.getStatus();
        if (from == to) {
            return;
        }
        eventPublisher.publishEvent(new AssessmentStatusChangedEvent(UUID.randomUUID(), assessment.getId(), from, to,
                context.actor() != null ? context.actor().getId() : null, context.origin(), context.processRunId(), AssessmentStatusHistoryRecorder.normalise(context.note())));
    }
}
