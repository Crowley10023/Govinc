package com.govinc.macro.model;

import com.govinc.user.User;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A global, named sequence of steps with preset field values (CR-007 point 1). Managed by ADMIN and ISM; run by every
 * user who may perform all of its steps. Deleting it also removes it from the personal landing selections.
 */
@Entity
@Table(name = "macros", uniqueConstraints = @UniqueConstraint(name = "uk_macro_name", columnNames = "name"))
public class Macro {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 2000)
    private String description;

    /** Name of an icon of the GX icon set, see {@code MacroIcons}. */
    @Column(length = 64)
    private String icon;

    @Column(nullable = false)
    private boolean active = true;

    /** Optional interviewees (users and free addresses), JSON of {@code MacroRecipients}, at most about 20 KB. */
    @Column(length = 8000)
    private String intervieweesJson;

    @OneToMany(mappedBy = "macro", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("position ASC")
    private List<MacroStep> steps = new ArrayList<>();

    @ManyToOne
    @JoinColumn(name = "created_by_id")
    private User createdBy;
    private LocalDateTime createdAt;

    @ManyToOne
    @JoinColumn(name = "modified_by_id")
    private User modifiedBy;
    private LocalDateTime modifiedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public String getIntervieweesJson() { return intervieweesJson; }
    public void setIntervieweesJson(String intervieweesJson) { this.intervieweesJson = intervieweesJson; }

    public List<MacroStep> getSteps() { return steps; }
    public void setSteps(List<MacroStep> steps) { this.steps = steps; }

    public User getCreatedBy() { return createdBy; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public User getModifiedBy() { return modifiedBy; }
    public void setModifiedBy(User modifiedBy) { this.modifiedBy = modifiedBy; }

    public LocalDateTime getModifiedAt() { return modifiedAt; }
    public void setModifiedAt(LocalDateTime modifiedAt) { this.modifiedAt = modifiedAt; }
}
