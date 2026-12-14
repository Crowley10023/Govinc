package com.govinc.assessment;

import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QualifiedFeedbackService {
    private final QualifiedFeedbackRepository repository;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @org.springframework.beans.factory.annotation.Autowired
    private com.govinc.authorization.AuthorizationService authorization;

    public QualifiedFeedbackService(QualifiedFeedbackRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Map<Long, String> ratings(Long assessmentId) {
        return repository.findByAssessmentId(assessmentId).stream().collect(Collectors.toMap(
                feedback -> feedback.getSecurityControl().getId(), feedback -> feedback.getRating().name()));
    }

    @Transactional
    public void save(Assessment assessment, com.govinc.catalog.SecurityControl control, QualifiedFeedback.Rating rating) {
        var existing = repository.findByAssessmentIdAndSecurityControlId(assessment.getId(), control.getId());
        if (rating == null) {
            existing.ifPresent(repository::delete);
        } else if (existing.isPresent()) {
            existing.get().setRating(rating);
        } else {
            repository.save(new QualifiedFeedback(assessment, control, rating));
            eventPublisher.publishEvent(new com.govinc.process.event.QualifiedFeedbackCreatedEvent(java.util.UUID.randomUUID(),
                    assessment.getId(), control.getId(), rating.name(), currentActorId()));
        }
    }

    private Long currentActorId() {
        try {
            com.govinc.user.User user = authorization.getCurrentUser();
            return user == null ? null : user.getId();
        } catch (RuntimeException e) {
            return null;
        }
    }
}