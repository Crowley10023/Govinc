package com.govinc.process.definition;

import com.govinc.user.User;
import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One version of a process graph. Only a DRAFT can change its graph; once activated the graph is immutable and
 * every run references the version it used.
 */
@Entity
@Table(name = "process_definition_versions",
        uniqueConstraints = @UniqueConstraint(name = "uk_process_version_number", columnNames = {"process_definition_id", "version_number"}))
public class ProcessDefinitionVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "process_definition_id")
    private ProcessDefinition definition;

    @Column(name = "version_number", nullable = false)
    private int versionNumber = 1;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProcessState state = ProcessState.DRAFT;

    @Column(nullable = false)
    private int schemaVersion = 1;

    @Column(length = 500000)
    private String graphJson;

    @ManyToOne
    @JoinColumn(name = "created_by_id")
    private User createdBy;
    private LocalDateTime createdAt;

    /** The activating user is the process owner whose permissions bound every action of the version. */
    @ManyToOne
    @JoinColumn(name = "activated_by_id")
    private User activatedBy;
    private LocalDateTime activatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ProcessDefinition getDefinition() { return definition; }
    public void setDefinition(ProcessDefinition definition) { this.definition = definition; }

    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }

    public ProcessState getState() { return state; }
    public void setState(ProcessState state) { this.state = state; }

    public int getSchemaVersion() { return schemaVersion; }

    public String getGraphJson() { return graphJson; }

    public boolean isEditable() { return state == ProcessState.DRAFT; }

    /** @throws IllegalStateException when the version was already published */
    public void setGraph(String graphJson, int schemaVersion) {
        if (!isEditable()) {
            throw new IllegalStateException("Published process versions are immutable");
        }
        this.graphJson = graphJson;
        this.schemaVersion = schemaVersion;
    }

    public User getCreatedBy() { return createdBy; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public User getActivatedBy() { return activatedBy; }
    public void setActivatedBy(User activatedBy) { this.activatedBy = activatedBy; }

    public LocalDateTime getActivatedAt() { return activatedAt; }
    public void setActivatedAt(LocalDateTime activatedAt) { this.activatedAt = activatedAt; }
}
