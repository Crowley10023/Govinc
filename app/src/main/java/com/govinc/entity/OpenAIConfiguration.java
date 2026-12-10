package com.govinc.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "openai_configuration")
public class OpenAIConfiguration {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "active_provider_id", nullable = true)
    private AIProvider activeProvider;

    /**
     * Legacy column of the former global AI summary prompt (CR-007 point 3). It is no longer edited or used; it stays
     * mapped so the column also exists in new schemas and the rows of old backups (which contain it) still fit.
     * Only {@code AiSummaryPromptMigration} reads it.
     */
    @Column(name = "summary_prompt", nullable = true, length = 2000)
    private String legacySummaryPrompt;

    public OpenAIConfiguration() {
    }

    /** The former global summary prompt; for the one-time migration to the security catalogs only. */
    public String getLegacySummaryPrompt() {
        return legacySummaryPrompt;
    }

    public Long getId() { 
        return id; 
    }
    
    public void setId(Long id) { 
        this.id = id; 
    }

    public AIProvider getActiveProvider() { 
        return activeProvider; 
    }
    
    public void setActiveProvider(AIProvider activeProvider) { 
        this.activeProvider = activeProvider; 
    }

    /**
     * Convenience method to get the provider name
     */
    public String getProviderName() {
        return activeProvider != null ? activeProvider.getName() : null;
    }

    /**
     * Convenience method to get the provider display name
     */
    public String getProviderDisplayName() {
        return activeProvider != null ? activeProvider.getDisplayName() : "No Provider Selected";
    }
}
