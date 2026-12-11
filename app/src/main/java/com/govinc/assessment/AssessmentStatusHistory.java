package com.govinc.assessment;

import com.govinc.process.event.StatusChangeOrigin;
import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * CR-008 point 6: one row per real status change of an assessment (who, when, where from, with which note), written from
 * {@code AssessmentStatusChangedEvent}. The actor is kept as id and name snapshot so the row survives the deletion of the
 * user. Rows are removed with the assessment.
 */
@Entity
@Table(name = "assessment_status_history", indexes = @Index(name = "idx_status_history_assessment", columnList = "assessment_id"))
public class AssessmentStatusHistory {

    public static final int MAX_NOTE_LENGTH = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "assessment_id", nullable = false)
    private Assessment assessment;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", nullable = false, length = 20)
    private AssessmentStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 20)
    private AssessmentStatus toStatus;

    @Column(name = "actor_id")
    private Long actorId;

    @Column(name = "actor_name", length = 255)
    private String actorName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private StatusChangeOrigin origin;

    @Column(length = MAX_NOTE_LENGTH)
    private String note;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt = LocalDateTime.now();

    @Column(name = "event_id", length = 64)
    private String eventId;

    public Long getId() { return id; }

    public Assessment getAssessment() { return assessment; }
    public void setAssessment(Assessment assessment) { this.assessment = assessment; }

    public AssessmentStatus getFromStatus() { return fromStatus; }
    public void setFromStatus(AssessmentStatus fromStatus) { this.fromStatus = fromStatus; }

    public AssessmentStatus getToStatus() { return toStatus; }
    public void setToStatus(AssessmentStatus toStatus) { this.toStatus = toStatus; }

    public Long getActorId() { return actorId; }
    public void setActorId(Long actorId) { this.actorId = actorId; }

    public String getActorName() { return actorName; }
    public void setActorName(String actorName) { this.actorName = actorName; }

    public StatusChangeOrigin getOrigin() { return origin; }
    public void setOrigin(StatusChangeOrigin origin) { this.origin = origin; }

    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }

    public LocalDateTime getChangedAt() { return changedAt; }
    public void setChangedAt(LocalDateTime changedAt) { this.changedAt = changedAt; }

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }
}
