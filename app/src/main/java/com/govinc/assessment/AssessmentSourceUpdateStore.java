package com.govinc.assessment;

import com.govinc.assessment.docimport.ControlState;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Database access of the multi-source update (CR-008): reads the current answers and comments of an assessment and writes
 * a run's result control by control. A control is only written when its answer and comment are still those the run read
 * (concurrent-change guard); the "undo" restores the previous values under the same guard.
 *
 * <p>Authorization is checked by the HTTP layer before a run starts (the job thread has no security context). Only OPEN
 * assessments are written, like the manual UI.</p>
 */
@Service
public class AssessmentSourceUpdateStore {

    private static final Logger log = LoggerFactory.getLogger(AssessmentSourceUpdateStore.class);

    public enum Result { WRITTEN, CHANGED_MEANWHILE, NOT_APPLICABLE, NOT_OPEN, FAILED }

    /** Outcome of one write; {@code previous*} are the values before the write (for the undo). */
    public record Outcome(Result result, Long previousAnswerId, String previousComment) {
        static Outcome of(Result result) {
            return new Outcome(result, null, null);
        }
    }

    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService assessmentDetailsService;
    @Autowired private AssessmentControlAnswerRepository assessmentControlAnswerRepository;
    @Autowired private SecurityControlRepository securityControlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private OrgServiceInheritanceCollector inheritanceCollector;
    @Autowired private AssessmentSseService assessmentSseService;
    @Autowired private AssessmentController assessmentController;

    /** True when the assessment exists and is OPEN. */
    @Transactional(readOnly = true)
    public boolean isOpen(Long assessmentId) {
        return assessmentRepository.findById(assessmentId).map(Assessment::isOpen).orElse(false);
    }

    /** Current state of every control of the assessment (one entry per control, also without an answer). */
    @Transactional(readOnly = true)
    public List<ControlState> snapshot(Long assessmentId) {
        Assessment assessment = assessmentRepository.findById(assessmentId).orElse(null);
        if (assessment == null) return List.of();
        Map<Long, OrgServiceInheritance> inherited = inheritanceCollector.collect(assessment);
        Map<Long, AssessmentControlAnswer> local = new HashMap<>();
        assessmentDetailsService.findByAssessmentId(assessmentId).ifPresent(details -> {
            for (AssessmentControlAnswer answer : details.getControlAnswers()) {
                if (answer.getSecurityControl() != null && answer.getSecurityControl().getId() != null) {
                    local.put(answer.getSecurityControl().getId(), answer);
                }
            }
        });
        List<ControlState> states = new ArrayList<>();
        for (SecurityControl control : assessment.getEffectiveControls()) {
            AssessmentControlAnswer stored = local.get(control.getId());
            boolean notApplicable = stored != null && Boolean.TRUE.equals(stored.getIsNotApplicable());
            boolean override = stored != null && Boolean.TRUE.equals(stored.getIsOverride());
            OrgServiceInheritance taken = inherited.get(control.getId());
            boolean locked = taken != null && !override && !notApplicable;
            MaturityAnswer storedAnswer = stored == null ? null : stored.getMaturityAnswer();
            MaturityAnswer shown = locked ? taken.answer : storedAnswer;
            states.add(new ControlState(control.getId(), shown == null ? null : shown.getId(), shown == null ? null : shown.getAnswer(),
                    storedAnswer == null ? null : storedAnswer.getId(), stored == null ? null : stored.getComment(), notApplicable, locked));
        }
        return states;
    }

    /**
     * Writes the new answer and/or comment of a control when the stored answer and comment still equal the expected ones.
     *
     * @param newAnswerId null = keep the answer
     * @param newComment  null = keep the comment
     */
    @Transactional
    public Outcome write(Long assessmentId, Long controlId, Long expectedStoredAnswerId, String expectedComment,
                         Long newAnswerId, String newComment) {
        try {
            return apply(assessmentId, controlId, expectedStoredAnswerId, expectedComment, newAnswerId, newComment, false);
        } catch (RuntimeException e) {
            log.warn("[ai-update] write failed for assessment {} control {}: {}", assessmentId, controlId, e.toString());
            return Outcome.of(Result.FAILED);
        }
    }

    /**
     * Puts back the answer and comment a run replaced, when the control still has the values the run wrote.
     *
     * @param restoreAnswerId null = no answer
     * @param restoreComment  null = no comment
     */
    @Transactional
    public Outcome restore(Long assessmentId, Long controlId, Long writtenAnswerId, String writtenComment,
                           Long restoreAnswerId, String restoreComment) {
        try {
            return apply(assessmentId, controlId, writtenAnswerId, writtenComment, restoreAnswerId, restoreComment, true);
        } catch (RuntimeException e) {
            log.warn("[ai-update] undo failed for assessment {} control {}: {}", assessmentId, controlId, e.toString());
            return Outcome.of(Result.FAILED);
        }
    }

    private Outcome apply(Long assessmentId, Long controlId, Long expectedAnswerId, String expectedComment,
                          Long answerId, String comment, boolean replaceWithNulls) {
        Assessment assessment = assessmentRepository.findById(assessmentId).orElse(null);
        if (assessment == null) return Outcome.of(Result.FAILED);
        if (!assessment.isOpen()) return Outcome.of(Result.NOT_OPEN);

        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(assessmentId);
        AssessmentDetails details = detailsOpt.orElse(null);
        if (details == null) {
            details = new AssessmentDetails();
            Set<Assessment> assessments = new HashSet<>();
            assessments.add(assessment);
            details.setAssessments(assessments);
            details.setDate(LocalDate.now());
        }
        AssessmentControlAnswer found = null;
        for (AssessmentControlAnswer candidate : details.getControlAnswers()) {
            if (candidate.getSecurityControl() != null && controlId.equals(candidate.getSecurityControl().getId())) {
                found = candidate;
                break;
            }
        }
        if (found != null && Boolean.TRUE.equals(found.getIsNotApplicable())) return Outcome.of(Result.NOT_APPLICABLE);

        Long actualAnswerId = found == null || found.getMaturityAnswer() == null ? null : found.getMaturityAnswer().getId();
        String actualComment = found == null ? null : found.getComment();
        if (!Objects.equals(actualAnswerId, expectedAnswerId) || !nz(actualComment).equals(nz(expectedComment))) {
            return Outcome.of(Result.CHANGED_MEANWHILE);
        }

        MaturityAnswer maturityAnswer = null;
        if (answerId != null) {
            maturityAnswer = maturityAnswerRepository.findById(answerId).orElse(null);
            if (maturityAnswer == null) return Outcome.of(Result.FAILED);
        }
        Outcome outcome = new Outcome(Result.WRITTEN, actualAnswerId, actualComment);
        if (found == null) {
            SecurityControl control = securityControlRepository.findById(controlId).orElse(null);
            if (control == null) return Outcome.of(Result.FAILED);
            found = new AssessmentControlAnswer(control, maturityAnswer, comment);
            found = assessmentControlAnswerRepository.save(found);
            details.getControlAnswers().add(found);
        } else {
            if (replaceWithNulls || maturityAnswer != null) found.setMaturityAnswer(maturityAnswer);
            if (replaceWithNulls || comment != null) found.setComment(comment);
            assessmentControlAnswerRepository.save(found);
        }
        assessmentDetailsService.save(details);
        return outcome;
    }

    /** Pushes the changed answers to everybody who has the assessment open (best effort). */
    @Transactional(readOnly = true)
    public void broadcast(Long assessmentId) {
        try {
            assessmentSseService.broadcast(assessmentId, "update", assessmentController.buildUpdatePayloadPublic(assessmentId));
        } catch (Exception e) {
            log.debug("[ai-update] SSE broadcast failed: {}", e.toString());
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
