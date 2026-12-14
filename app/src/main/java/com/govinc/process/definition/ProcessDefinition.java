package com.govinc.process.definition;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.user.User;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

/** A security process: name, type, assigned catalogs and audit data. The graph lives in the versions. */
@Entity
@Table(name = "process_definitions",
        uniqueConstraints = @UniqueConstraint(name = "uk_process_definition_type_name", columnNames = {"type", "name"}))
public class ProcessDefinition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 2000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ProcessType type = ProcessType.GENERAL;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProcessState state = ProcessState.DRAFT;

    @ManyToMany
    @JoinTable(name = "process_definition_catalog",
            joinColumns = @JoinColumn(name = "process_definition_id"),
            inverseJoinColumns = @JoinColumn(name = "security_catalog_id"))
    private Set<SecurityCatalog> catalogs = new HashSet<>();

    @ManyToOne
    @JoinColumn(name = "created_by_id")
    private User createdBy;
    private LocalDateTime createdAt;

    @ManyToOne
    @JoinColumn(name = "modified_by_id")
    private User modifiedBy;
    private LocalDateTime modifiedAt;

    @ManyToOne
    @JoinColumn(name = "activated_by_id")
    private User activatedBy;
    private LocalDateTime activatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public ProcessType getType() { return type; }
    public void setType(ProcessType type) { this.type = type; }

    public ProcessState getState() { return state; }
    public void setState(ProcessState state) { this.state = state; }

    public Set<SecurityCatalog> getCatalogs() { return catalogs; }
    public void setCatalogs(Set<SecurityCatalog> catalogs) { this.catalogs = catalogs; }

    public User getCreatedBy() { return createdBy; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public User getModifiedBy() { return modifiedBy; }
    public void setModifiedBy(User modifiedBy) { this.modifiedBy = modifiedBy; }

    public LocalDateTime getModifiedAt() { return modifiedAt; }
    public void setModifiedAt(LocalDateTime modifiedAt) { this.modifiedAt = modifiedAt; }

    public User getActivatedBy() { return activatedBy; }
    public void setActivatedBy(User activatedBy) { this.activatedBy = activatedBy; }

    public LocalDateTime getActivatedAt() { return activatedAt; }
    public void setActivatedAt(LocalDateTime activatedAt) { this.activatedAt = activatedAt; }
}
