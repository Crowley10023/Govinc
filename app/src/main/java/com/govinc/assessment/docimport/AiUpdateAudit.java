package com.govinc.assessment.docimport;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Audit record of an update run (CR-008 section 1.4): who started it, when, with which attributes and free text, which
 * provider and model, and what it did. It never contains a prompt, a comment, a document or page content.
 */
@Entity
@Table(name = "ai_update_audit")
public class AiUpdateAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String jobId;

    @Column(nullable = false)
    private Long assessmentId;

    private Long userId;

    @Column(length = 255)
    private String userEmail;

    /** DOCUMENTS or WEB. */
    @Column(nullable = false, length = 20)
    private String kind;

    @Column(nullable = false)
    private Instant startedAt;

    private Instant finishedAt;

    /** STARTED, DONE, FAILED or CANCELLED. */
    @Column(nullable = false, length = 20)
    private String outcome = "STARTED";

    /** Attributes of the subject that were used, e.g. "ORG_UNIT,ASSESSMENT_NAME" (internet runs). */
    @Column(length = 100)
    private String attributes;

    /** The free text line of the subject (internet runs). */
    @Column(length = 255)
    private String freeText;

    @Column(length = 50)
    private String providerType;

    @Column(length = 255)
    private String providerName;

    @Column(length = 255)
    private String model;

    private int controlsTotal;
    private int controlsChanged;
    /** Documents analysed (document runs) or distinct sources cited (internet runs). */
    private int sourcesUsed;
    private int searches;
    private boolean undone;

    public AiUpdateAudit() {
    }

    public Long getId() { return id; }
    public String getJobId() { return jobId; }
    public void setJobId(String jobId) { this.jobId = jobId; }
    public Long getAssessmentId() { return assessmentId; }
    public void setAssessmentId(Long assessmentId) { this.assessmentId = assessmentId; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getUserEmail() { return userEmail; }
    public void setUserEmail(String userEmail) { this.userEmail = userEmail; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String outcome) { this.outcome = outcome; }
    public String getAttributes() { return attributes; }
    public void setAttributes(String attributes) { this.attributes = attributes; }
    public String getFreeText() { return freeText; }
    public void setFreeText(String freeText) { this.freeText = freeText; }
    public String getProviderType() { return providerType; }
    public void setProviderType(String providerType) { this.providerType = providerType; }
    public String getProviderName() { return providerName; }
    public void setProviderName(String providerName) { this.providerName = providerName; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getControlsTotal() { return controlsTotal; }
    public void setControlsTotal(int controlsTotal) { this.controlsTotal = controlsTotal; }
    public int getControlsChanged() { return controlsChanged; }
    public void setControlsChanged(int controlsChanged) { this.controlsChanged = controlsChanged; }
    public int getSourcesUsed() { return sourcesUsed; }
    public void setSourcesUsed(int sourcesUsed) { this.sourcesUsed = sourcesUsed; }
    public int getSearches() { return searches; }
    public void setSearches(int searches) { this.searches = searches; }
    public boolean isUndone() { return undone; }
    public void setUndone(boolean undone) { this.undone = undone; }
}
