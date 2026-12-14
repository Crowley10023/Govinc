package com.govinc.process.engine;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One executed (or skipped/failed) node of a run. Stores a summary of input and output and, for AI decisions, the
 * AI's rationale - never the prompt.
 */
@Entity
@Table(name = "process_step_runs", indexes = @Index(name = "idx_process_step_run", columnList = "run_id"))
public class ProcessStepRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "run_id")
    private ProcessRun run;

    @Column(nullable = false)
    private int sequence;

    @Column(nullable = false, length = 64)
    private String nodeId;

    @Column(length = 32)
    private String nodeKind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RunStatus status = RunStatus.PENDING;

    @Column(length = 2000)
    private String inputSummary;

    @Column(length = 4000)
    private String output;

    @Column(length = 2000)
    private String error;

    @Column(length = 4000)
    private String aiRationale;

    /** Name of the technical process actor or the approving user. */
    @Column(length = 200)
    private String actor;

    /** The governance task that asks the approver, while the step waits for an approval. */
    private Long approvalTaskId;

    public Long getApprovalTaskId() { return approvalTaskId; }
    public void setApprovalTaskId(Long approvalTaskId) { this.approvalTaskId = approvalTaskId; }

    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private Long durationMs;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ProcessRun getRun() { return run; }
    public void setRun(ProcessRun run) { this.run = run; }

    public int getSequence() { return sequence; }
    public void setSequence(int sequence) { this.sequence = sequence; }

    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }

    public String getNodeKind() { return nodeKind; }
    public void setNodeKind(String nodeKind) { this.nodeKind = nodeKind; }

    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }

    public String getInputSummary() { return inputSummary; }
    public void setInputSummary(String inputSummary) { this.inputSummary = inputSummary; }

    public String getOutput() { return output; }
    public void setOutput(String output) { this.output = output; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public String getAiRationale() { return aiRationale; }
    public void setAiRationale(String aiRationale) { this.aiRationale = aiRationale; }

    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }

    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }

    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
}
