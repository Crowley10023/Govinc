package com.govinc.macro.model;

import jakarta.persistence.*;

/** One step of a macro: its position (1-based), type and the validated preset JSON (schema version 1). */
@Entity
@Table(name = "macro_steps",
        uniqueConstraints = @UniqueConstraint(name = "uk_macro_step_position", columnNames = {"macro_id", "step_position"}))
public class MacroStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "macro_id")
    private Macro macro;

    @Column(name = "step_position", nullable = false)
    private int position;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32, columnDefinition = "VARCHAR(32) NOT NULL")
    private MacroStepType type;

    @Column(nullable = false)
    private int schemaVersion = 1;

    /** At most 20 KB (checked by the preset codec); the column is wider so that the database never truncates. */
    @Column(length = 32000)
    private String presetsJson;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Macro getMacro() { return macro; }
    public void setMacro(Macro macro) { this.macro = macro; }

    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }

    public MacroStepType getType() { return type; }
    public void setType(MacroStepType type) { this.type = type; }

    public int getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(int schemaVersion) { this.schemaVersion = schemaVersion; }

    public String getPresetsJson() { return presetsJson; }
    public void setPresetsJson(String presetsJson) { this.presetsJson = presetsJson; }
}
