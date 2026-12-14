package com.govinc.process.engine;

import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionVersion;
import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One execution of a process version for one triggering event. The unique (version, event id) pair makes a run
 * idempotent: a redelivered event can never start a second run of the same version.
 */
@Entity
@Table(name = "process_runs",
        uniqueConstraints = @UniqueConstraint(name = "uk_process_run_version_event", columnNames = {"version_id", "event_id"}),
        indexes = {
                @Index(name = "idx_process_run_started_at", columnList = "started_at"),
                @Index(name = "idx_process_run_entity", columnList = "trigger_entity_type, trigger_entity_id")
        })
public class ProcessRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "definition_id")
    private ProcessDefinition definition;

    @ManyToOne(optional = false)
    @JoinColumn(name = "version_id")
    private ProcessDefinitionVersion version;

    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(length = 64)
    private String triggerEvent;

    @Column(name = "trigger_entity_type", length = 64)
    private String triggerEntityType;

    @Column(name = "trigger_entity_id")
    private Long triggerEntityId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RunStatus status = RunStatus.PENDING;

    /** The run that caused the triggering event, if any (loop protection). */
    private Long parentRunId;

    @Column(nullable = false)
    private int chainDepth = 0;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt = LocalDateTime.now();

    private LocalDateTime finishedAt;

    @Column(length = 2000)
    private String error;

    private Long triggerActorId;

    @Column(length = 32)
    private String triggerFrom;

    @Column(length = 32)
    private String triggerTo;

    /** Free text of the triggering status change (return for rework), for {@code {trigger.note}}. */
    @Column(length = 2000)
    private String triggerNote;

    public String getTriggerNote() { return triggerNote; }
    public void setTriggerNote(String triggerNote) { this.triggerNote = triggerNote; }

    public Long getTriggerActorId() { return triggerActorId; }
    public void setTriggerActorId(Long triggerActorId) { this.triggerActorId = triggerActorId; }

    public String getTriggerFrom() { return triggerFrom; }
    public void setTriggerFrom(String triggerFrom) { this.triggerFrom = triggerFrom; }

    public String getTriggerTo() { return triggerTo; }
    public void setTriggerTo(String triggerTo) { this.triggerTo = triggerTo; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ProcessDefinition getDefinition() { return definition; }
    public void setDefinition(ProcessDefinition definition) { this.definition = definition; }

    public ProcessDefinitionVersion getVersion() { return version; }
    public void setVersion(ProcessDefinitionVersion version) { this.version = version; }

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }

    public String getTriggerEvent() { return triggerEvent; }
    public void setTriggerEvent(String triggerEvent) { this.triggerEvent = triggerEvent; }

    public String getTriggerEntityType() { return triggerEntityType; }
    public void setTriggerEntityType(String triggerEntityType) { this.triggerEntityType = triggerEntityType; }

    public Long getTriggerEntityId() { return triggerEntityId; }
    public void setTriggerEntityId(Long triggerEntityId) { this.triggerEntityId = triggerEntityId; }

    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }

    public Long getParentRunId() { return parentRunId; }
    public void setParentRunId(Long parentRunId) { this.parentRunId = parentRunId; }

    public int getChainDepth() { return chainDepth; }
    public void setChainDepth(int chainDepth) { this.chainDepth = chainDepth; }

    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
}
