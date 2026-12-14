package com.govinc.translation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * CR-008 point 5: one translated text of one field of one entity (a control name, a maturity answer description, an
 * interviewee comment, ...) in one language. Unique per (entityType, entityId, fieldName, language). Nobody reads this
 * table directly: consumers go through {@link ContentTranslationService}.
 */
@Entity
@Table(name = "content_translations",
        uniqueConstraints = @UniqueConstraint(name = "uk_content_translation", columnNames = {"entity_type", "entity_id", "field_name", "language"}),
        indexes = {@Index(name = "idx_content_translation_lang", columnList = "entity_type,language")})
public class ContentTranslation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entity_type", nullable = false, length = 30)
    private String entityType;

    @Column(name = "entity_id", nullable = false)
    private Long entityId;

    @Column(name = "field_name", nullable = false, length = 80)
    private String fieldName;

    /** Language of the translation, BCP 47 primary subtag (en, de, fr, es, cs). */
    @Column(nullable = false, length = 10)
    private String language;

    // Large length maps to a TEXT type; a varchar of this size would overflow MariaDB's row size limit.
    @Column(name = "translated_text", length = 100000)
    private String text;

    @Column(name = "source_language", length = 10)
    private String sourceLanguage;

    /** SHA-256 (hex) of the source text the translation was made from. */
    @Column(name = "source_hash", nullable = false, length = 64)
    private String sourceHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private TranslationStatus status = TranslationStatus.MACHINE;

    @Column(length = 60)
    private String provider;

    @Column(length = 120)
    private String model;

    /** Why a generated translation was rejected (a code, never content). */
    @Column(name = "failure_reason", length = 40)
    private String failureReason;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Column(name = "reviewed_by", length = 200)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    public ContentTranslation() {
    }

    public Long getId() { return id; }
    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }
    public Long getEntityId() { return entityId; }
    public void setEntityId(Long entityId) { this.entityId = entityId; }
    public String getFieldName() { return fieldName; }
    public void setFieldName(String fieldName) { this.fieldName = fieldName; }
    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getSourceLanguage() { return sourceLanguage; }
    public void setSourceLanguage(String sourceLanguage) { this.sourceLanguage = sourceLanguage; }
    public String getSourceHash() { return sourceHash; }
    public void setSourceHash(String sourceHash) { this.sourceHash = sourceHash; }
    public TranslationStatus getStatus() { return status; }
    public void setStatus(TranslationStatus status) { this.status = status; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
}
