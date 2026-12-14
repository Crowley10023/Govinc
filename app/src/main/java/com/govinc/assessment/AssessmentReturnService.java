package com.govinc.assessment;

import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * CR-008 point 6: "Return for rework" = REVIEW to OPEN through {@link AssessmentStatusTransitionService} with a required
 * note for the interviewees and, optionally, a longer life of the direct (external) link. Authorization is the caller's
 * job (creator or assigned ISM, as for the generic status change).
 */
@Service
public class AssessmentReturnService {

    public static final int DEFAULT_EXTEND_DAYS = 7;
    public static final int MAX_EXTEND_DAYS = 90;

    public enum Problem { NOT_FOUND, NOT_IN_REVIEW, NOTE_REQUIRED, NOTE_TOO_LONG, INVALID_DAYS }

    public static class ReturnException extends RuntimeException {
        private final Problem problem;

        public ReturnException(Problem problem) {
            super(problem.name());
            this.problem = problem;
        }

        public Problem problem() { return problem; }
    }

    /** @param linkExpiry the expiry date of the direct link after the return (null without a link) */
    public record Result(LocalDate linkExpiry, boolean linkExtended) { }

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private AssessmentStatusTransitionService transitions;
    @Autowired
    private AssessmentDirectUrlService directUrls;

    /** @param extendDays null or 0 = leave the link alone, otherwise 1 to {@value #MAX_EXTEND_DAYS} days */
    @Transactional
    public Result returnForRework(Long assessmentId, String note, Integer extendDays, User actor) {
        String stripped = note == null ? "" : note.strip();
        if (stripped.isEmpty()) {
            throw new ReturnException(Problem.NOTE_REQUIRED);
        }
        if (stripped.length() > AssessmentStatusHistory.MAX_NOTE_LENGTH) {
            throw new ReturnException(Problem.NOTE_TOO_LONG);
        }
        if (extendDays != null && (extendDays < 0 || extendDays > MAX_EXTEND_DAYS)) {
            throw new ReturnException(Problem.INVALID_DAYS);
        }
        Assessment assessment = assessmentRepository.findByIdForUpdate(assessmentId)
                .orElseThrow(() -> new ReturnException(Problem.NOT_FOUND));
        if (assessment.getStatus() != AssessmentStatus.REVIEW) {
            throw new ReturnException(Problem.NOT_IN_REVIEW);
        }
        boolean extend = extendDays != null && extendDays > 0;
        if (extend) {
            extendLink(assessment, extendDays);
            // creating a link replaces the persistence context content, so continue with a fresh instance
            assessment = assessmentRepository.findById(assessmentId).orElseThrow(() -> new ReturnException(Problem.NOT_FOUND));
        }
        transitions.changeStatus(assessment, AssessmentStatus.OPEN, AssessmentStatusTransitionService.Context.ui(actor).withNote(stripped));
        return new Result(assessment.getAssessmentUrls() == null ? null : assessment.getUrlExpirationDate(), extend);
    }

    /** The existing link runs until at least {@code days} after today or after its current end; without a link a new one is created. */
    private void extendLink(Assessment assessment, int days) {
        if (assessment.getAssessmentUrls() == null || assessment.getAssessmentUrls().getUrl() == null) {
            directUrls.create(assessment.getId(), days);
            return;
        }
        LocalDate today = LocalDate.now();
        LocalDate current = assessment.getUrlExpirationDate();
        LocalDate base = current == null || current.isBefore(today) ? today : current;
        assessment.setUrlExpirationDate(base.plusDays(days));
        assessmentRepository.save(assessment);
    }
}
