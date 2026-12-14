package com.govinc.assessment;

import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Writes the status history (CR-008 point 6) from the same event the process engine listens to. It runs synchronously in
 * the transaction of the transition, so a rolled-back change leaves no history row.
 */
@Component
public class AssessmentStatusHistoryRecorder {

    @Autowired
    private AssessmentStatusHistoryRepository history;
    @Autowired
    private AssessmentRepository assessments;
    @Autowired
    private UserRepository users;

    @EventListener
    public void on(AssessmentStatusChangedEvent event) {
        AssessmentStatusHistory row = new AssessmentStatusHistory();
        row.setAssessment(assessments.getReferenceById(event.assessmentId()));
        row.setFromStatus(event.from());
        row.setToStatus(event.to());
        row.setOrigin(event.origin());
        row.setActorId(event.actorId());
        if (event.actorId() != null) {
            User actor = users.findById(event.actorId()).orElse(null);
            row.setActorName(actor == null ? null : actor.getName());
        }
        row.setNote(normalise(event.note()));
        row.setChangedAt(LocalDateTime.now());
        row.setEventId(event.eventId() == null ? null : event.eventId().toString());
        history.save(row);
    }

    /** Trimmed, empty becomes null, cut to the column length. */
    static String normalise(String note) {
        if (note == null) {
            return null;
        }
        String trimmed = note.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > AssessmentStatusHistory.MAX_NOTE_LENGTH
                ? trimmed.substring(0, AssessmentStatusHistory.MAX_NOTE_LENGTH) : trimmed;
    }
}
