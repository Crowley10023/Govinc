package com.govinc.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "general_config")
public class GeneralConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "config_key", nullable = false, unique = true)
    private String configKey = "default";

    @Column(name = "session_timeout_minutes", nullable = false)
    private int sessionTimeoutMinutes = 30;

    @Column(name = "assessment_url_lifetime_days", nullable = false, columnDefinition = "INT NOT NULL DEFAULT 30")
    private int assessmentUrlLifetimeDays = 30;

    @Column(name = "external_access_url")
    private String externalAccessUrl;

    @Column(name = "default_language", length = 10)
    private String defaultLanguage;

    /** CR-006 S1: when true no new process run is started; set by an administrator at runtime. */
    @Column(name = "process_kill_switch", nullable = false, columnDefinition = "BOOLEAN NOT NULL DEFAULT FALSE")
    private boolean processKillSwitch = false;

    /** CR-007 point 2: set once the built-in "Assessment ready for review" process was seeded; never seeded again. */
    @Column(name = "review_process_seeded", nullable = false, columnDefinition = "BOOLEAN NOT NULL DEFAULT FALSE")
    private boolean reviewProcessSeeded = false;

    /** CR-007 point 3: set once the former global AI summary prompt was copied to the security catalogs. */
    @Column(name = "summary_prompt_migrated", nullable = false, columnDefinition = "BOOLEAN NOT NULL DEFAULT FALSE")
    private boolean summaryPromptMigrated = false;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getConfigKey() { return configKey; }
    public void setConfigKey(String configKey) { this.configKey = configKey; }

    public int getSessionTimeoutMinutes() { return sessionTimeoutMinutes; }
    public void setSessionTimeoutMinutes(int sessionTimeoutMinutes) { this.sessionTimeoutMinutes = sessionTimeoutMinutes; }

    public int getAssessmentUrlLifetimeDays() { return assessmentUrlLifetimeDays; }
    public void setAssessmentUrlLifetimeDays(int assessmentUrlLifetimeDays) { this.assessmentUrlLifetimeDays = assessmentUrlLifetimeDays; }

    public String getExternalAccessUrl() { return externalAccessUrl; }
    public void setExternalAccessUrl(String externalAccessUrl) { this.externalAccessUrl = externalAccessUrl; }

    public String getDefaultLanguage() { return defaultLanguage; }
    public void setDefaultLanguage(String defaultLanguage) { this.defaultLanguage = defaultLanguage; }

    public boolean isProcessKillSwitch() { return processKillSwitch; }
    public void setProcessKillSwitch(boolean processKillSwitch) { this.processKillSwitch = processKillSwitch; }

    public boolean isReviewProcessSeeded() { return reviewProcessSeeded; }
    public void setReviewProcessSeeded(boolean reviewProcessSeeded) { this.reviewProcessSeeded = reviewProcessSeeded; }

    public boolean isSummaryPromptMigrated() { return summaryPromptMigrated; }
    public void setSummaryPromptMigrated(boolean summaryPromptMigrated) { this.summaryPromptMigrated = summaryPromptMigrated; }
}
