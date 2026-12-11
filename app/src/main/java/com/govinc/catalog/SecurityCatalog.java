package com.govinc.catalog;

import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.stream.Collectors;

import com.govinc.maturity.MaturityModel;

import jakarta.persistence.*;

@Entity
@EntityListeners(com.govinc.translation.ContentSourceListener.class)
@Table(name = "security_catalogs")
public class SecurityCatalog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    @Column(length = 50000)
    private String description;
    private String revision;

    @Column(length = 2000)
    private String headline;

    @Column(length = 100000)
    private String reportInstructions;

    /** CR-007 point 3: instruction of the AI summaries for this catalog; blank = built-in prompt. */
    // Large length maps to a TEXT type; varchar(4000) overflows MariaDB's row size limit on this table.
    // AiSummaryPrompts.MAX_LENGTH is enforced by validation.
    @Column(length = 100000)
    private String aiSummaryPrompt;

    @Column(nullable = false)
    private boolean versionManaged = false;

    private Boolean qualifiedFeedbackEnabled = false;

    /** CR-008 point 3: assessments of this catalog carry CIA protection needs (null = off, so existing rows need no migration). */
    private Boolean ciaEnabled = false;

    /** CR-008 point 5: language the catalog content is written in (en, de, ...); null = not set, so nothing is translated. */
    @Column(length = 10)
    private String sourceLanguage;

    /** CR-008 point 5: content languages added for this catalog (comma separated); they are kept up to date automatically. */
    @Column(length = 60)
    private String translationLanguages;

    /** CR-008 point 5: optional term list for the translation of this catalog (see TranslationGlossary). */
    // Large length maps to a TEXT type (see aiSummaryPrompt above)
    @Column(length = 100000)
    private String translationGlossary;

    @Column(length = 10000)
    private String wizardControlOrder;

    @Column(length = 64)
    private String wizardControlOrderHash;

    @ManyToMany
    @JoinTable(
        name = "security_catalog_controls",
        joinColumns = @JoinColumn(name = "security_catalog_id"),
        inverseJoinColumns = @JoinColumn(name = "security_control_id")
    )
    private Set<SecurityControl> securityControls = new HashSet<>();

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "maturity_model_id")
    private MaturityModel maturityModel;

    public SecurityCatalog() {}

    public Long getId() {
        return id;
    }
    public void setId(Long id) {
        this.id = id;
    }
    public String getName() {
        return name;
    }
    public void setName(String name) {
        this.name = name;
    }
    public String getDescription() {
        return description;
    }
    public void setDescription(String description) {
        this.description = description;
    }
    public String getRevision() {
        return revision;
    }
    public void setRevision(String revision) {
        this.revision = revision;
    }
    public String getHeadline() {
        return headline;
    }
    public void setHeadline(String headline) {
        this.headline = headline;
    }
    public String getReportInstructions() {
        return reportInstructions;
    }
    public void setReportInstructions(String reportInstructions) {
        this.reportInstructions = reportInstructions;
    }
    public String getAiSummaryPrompt() {
        return aiSummaryPrompt;
    }
    public void setAiSummaryPrompt(String aiSummaryPrompt) {
        this.aiSummaryPrompt = aiSummaryPrompt;
    }
    public boolean isVersionManaged() {
        return versionManaged;
    }
    public void setVersionManaged(boolean versionManaged) {
        this.versionManaged = versionManaged;
    }
    public boolean isQualifiedFeedbackEnabled() {
        return Boolean.TRUE.equals(qualifiedFeedbackEnabled);
    }
    public void setQualifiedFeedbackEnabled(boolean enabled) {
        this.qualifiedFeedbackEnabled = enabled;
    }
    public boolean isCiaEnabled() {
        return Boolean.TRUE.equals(ciaEnabled);
    }
    public void setCiaEnabled(boolean enabled) {
        this.ciaEnabled = enabled;
    }
    public String getSourceLanguage() {
        return sourceLanguage;
    }
    public void setSourceLanguage(String sourceLanguage) {
        this.sourceLanguage = sourceLanguage == null || sourceLanguage.isBlank() ? null : sourceLanguage.strip().toLowerCase(java.util.Locale.ROOT);
    }
    public String getTranslationLanguages() {
        return translationLanguages;
    }
    public void setTranslationLanguages(String translationLanguages) {
        this.translationLanguages = translationLanguages == null || translationLanguages.isBlank() ? null : translationLanguages;
    }
    /** The content languages added for this catalog, in the order they were added. */
    public List<String> translationLanguageList() {
        List<String> languages = new ArrayList<>();
        if (translationLanguages != null) {
            for (String code : translationLanguages.split(",")) {
                if (!code.isBlank()) languages.add(code.strip());
            }
        }
        return languages;
    }
    public String getTranslationGlossary() {
        return translationGlossary;
    }
    public void setTranslationGlossary(String translationGlossary) {
        this.translationGlossary = translationGlossary == null || translationGlossary.isBlank() ? null : translationGlossary;
    }
    public String getWizardControlOrder() {
        return wizardControlOrder;
    }
    public void setWizardControlOrder(String wizardControlOrder) {
        this.wizardControlOrder = wizardControlOrder;
    }
    public String getWizardControlOrderHash() {
        return wizardControlOrderHash;
    }
    public void setWizardControlOrderHash(String wizardControlOrderHash) {
        this.wizardControlOrderHash = wizardControlOrderHash;
    }
    /**
     * Returns security controls sorted by name.
     * @return a list of security controls sorted by name
     */
    public List<SecurityControl> getSecurityControls() {
        return securityControls.stream()
            .sorted(Comparator.comparing(SecurityControl::getName, String.CASE_INSENSITIVE_ORDER))
            .collect(Collectors.toList());
    }
    public void setSecurityControls(Set<SecurityControl> securityControls) {
        this.securityControls = securityControls;
    }

    public MaturityModel getMaturityModel() {
        return maturityModel;
    }
    public void setMaturityModel(MaturityModel maturityModel) {
        this.maturityModel = maturityModel;
    }
}
