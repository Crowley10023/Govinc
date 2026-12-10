package com.govinc.assessment;

import com.govinc.authorization.AuthorizationService;
import com.govinc.process.event.AssessmentCreatedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Announces a newly created (already saved) assessment to the process engine. */
@Service
public class AssessmentCreatedPublisher {

    @Autowired
    private ApplicationEventPublisher eventPublisher;
    @Autowired
    private AuthorizationService authorizationService;

    @Transactional
    public void created(Assessment assessment) {
        if (assessment == null || assessment.getId() == null) {
            return;
        }
        Long actorId = null;
        try {
            com.govinc.user.User user = authorizationService.getCurrentUser();
            actorId = user == null ? null : user.getId();
        } catch (RuntimeException ignored) {
            // the event is still published without an actor
        }
        eventPublisher.publishEvent(new AssessmentCreatedEvent(UUID.randomUUID(), assessment.getId(), actorId));
    }
}
