package com.govinc.assessment;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Model attributes of the assessment details page for "return for rework" (CR-008 point 6). */
@Component
public class AssessmentReviewInfo {

    @Autowired
    private AssessmentStatusHistoryRepository historyRepository;

    /** The newest return note of an assessment that is OPEN again after a return and was not submitted since. */
    public Optional<AssessmentStatusHistory> activeReturn(Assessment assessment) {
        if (assessment == null || assessment.getId() == null || assessment.getStatus() != AssessmentStatus.OPEN) {
            return Optional.empty();
        }
        return historyRepository.findFirstByAssessmentIdOrderByIdDesc(assessment.getId())
                .filter(h -> h.getFromStatus() == AssessmentStatus.REVIEW && h.getToStatus() == AssessmentStatus.OPEN
                        && h.getNote() != null && !h.getNote().isBlank());
    }

    /**
     * @param canChangeStatus the viewer is the creator or an assigned ADMIN/ISM (the rule of the status change)
     * @param adminOrIsm      the viewer may create and extend the direct link
     */
    public Map<String, Object> detailsAttributes(Assessment assessment, boolean canChangeStatus, boolean adminOrIsm) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("canReturnForRework", assessment.isReview() && canChangeStatus);
        boolean hasLink = assessment.getAssessmentUrls() != null && assessment.getAssessmentUrls().getUrl() != null;
        boolean hasExternal = assessment.getExternalInterviewees() != null && !assessment.getExternalInterviewees().isEmpty();
        LocalDate expiry = hasLink ? assessment.getUrlExpirationDate() : null;
        LocalDate today = LocalDate.now();
        boolean expired = hasLink && expiry != null && !today.isBefore(expiry);
        boolean expiring = hasLink && expiry != null && !expired && !expiry.isAfter(today.plusDays(AssessmentReturnService.DEFAULT_EXTEND_DAYS));
        boolean offer = adminOrIsm && (hasLink || hasExternal);
        model.put("returnOfferExtend", offer);
        model.put("returnExtendDefault", offer && (!hasLink || expired || expiring));
        model.put("returnLinkExpired", expired);
        model.put("returnLinkMissing", offer && !hasLink);
        model.put("returnLinkExpiry", hasLink && expiry != null ? expiry : null);
        model.put("returnDefaultDays", AssessmentReturnService.DEFAULT_EXTEND_DAYS);
        model.put("returnMaxDays", AssessmentReturnService.MAX_EXTEND_DAYS);
        model.put("returnMaxNote", AssessmentStatusHistory.MAX_NOTE_LENGTH);
        model.put("returnFeedbackHint", assessment.getSecurityCatalog() != null && assessment.getSecurityCatalog().isQualifiedFeedbackEnabled());
        activeReturn(assessment).ifPresent(h -> {
            Map<String, Object> last = new LinkedHashMap<>();
            last.put("note", h.getNote());
            last.put("by", h.getActorName());
            last.put("at", h.getChangedAt());
            model.put("lastReturn", last);
        });
        return model;
    }
}
