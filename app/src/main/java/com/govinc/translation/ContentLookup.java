package com.govinc.translation;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lookup of translated texts for one request and one catalog (not thread safe, not shared). Created by
 * {@link ContentTranslationService#lookup}; all consumers (direct view, assessment pages, exports) read content only
 * through {@link #resolve}.
 */
public class ContentLookup {

    private static final Object MISSING = new Object();

    private final ContentTranslationService service;
    private final Long catalogId;
    private final String sourceLanguage;
    private final String language;
    private final boolean active;
    private final Map<String, Object> rows = new HashMap<>();
    private final Set<String> prefetched = new HashSet<>();

    ContentLookup(ContentTranslationService service, Long catalogId, String sourceLanguage, List<String> catalogLanguages, String language) {
        this.service = service;
        this.catalogId = catalogId;
        this.sourceLanguage = sourceLanguage;
        this.language = language;
        // the source language is never translated; a language that is neither enabled nor added for the catalog is not looked up
        this.active = language != null && !language.equals(sourceLanguage) && service.languageActive(language, catalogLanguages)
                && (catalogId == null || sourceLanguage != null);
    }

    /** The requested content language (null when unknown). */
    public String language() {
        return language;
    }

    public String sourceLanguage() {
        return sourceLanguage;
    }

    /** True when texts are looked up: the requested language is a content language that differs from the source language. */
    public boolean active() {
        return active;
    }

    /** Loads the translations of the given entities with one query per 500 ids, so that {@link #resolve} needs no query. */
    public void prefetch(String type, Collection<Long> ids) {
        if (!active || ids == null || ids.isEmpty()) return;
        for (ContentTranslation row : service.findAll(type, language, ids)) {
            rows.put(key(row.getEntityType(), row.getEntityId(), row.getFieldName()), row);
        }
        prefetched.add(type);
        for (Long id : ids) {
            for (String field : List.of(TranslationTypes.FIELD_NAME, TranslationTypes.FIELD_DETAIL, TranslationTypes.FIELD_DESCRIPTION,
                    TranslationTypes.FIELD_HEADLINE, TranslationTypes.FIELD_ANSWER, TranslationTypes.FIELD_COMMENT)) {
                rows.putIfAbsent(key(type, id, field), MISSING);
            }
        }
    }

    /**
     * The text to show: the translation when its source hash matches, the old translation flagged stale after a source
     * change, otherwise the original (and the missing translation is queued; this call never waits for the AI).
     */
    public Resolved resolve(String type, Long id, String field, String sourceText) {
        if (sourceText == null || sourceText.isBlank() || !active || id == null) return Resolved.original(sourceText, sourceLanguage);
        ContentTranslation row = row(type, id, field);
        if (row == null) {
            request(type, id, field, sourceText);
            return Resolved.original(sourceText, sourceLanguage);
        }
        if (row.getStatus() == TranslationStatus.FAILED) {
            if (row.getUpdatedAt().isBefore(LocalDateTime.now().minusMinutes(service.failedRetryMinutes()))) request(type, id, field, sourceText);
            return Resolved.original(sourceText, sourceLanguage);
        }
        if (row.getText() == null || row.getText().isBlank()) return Resolved.original(sourceText, sourceLanguage);
        boolean stale = row.getStatus() == TranslationStatus.STALE || !TranslationTypes.hash(sourceText).equals(row.getSourceHash());
        if (stale && row.getStatus() != TranslationStatus.MANUAL) request(type, id, field, sourceText);
        TranslationStatus status = stale && row.getStatus() != TranslationStatus.MANUAL ? TranslationStatus.STALE : row.getStatus();
        return new Resolved(row.getText(), sourceText, true, stale, status, language, sourceLanguage);
    }

    /** Convenience for places that only need the text. */
    public String text(String type, Long id, String field, String sourceText) {
        return resolve(type, id, field, sourceText).text();
    }

    private ContentTranslation row(String type, Long id, String field) {
        String key = key(type, id, field);
        Object cached = rows.get(key);
        if (cached == MISSING) return null;
        if (cached instanceof ContentTranslation row) return row;
        if (prefetched.contains(type)) {
            rows.put(key, MISSING);
            return null;
        }
        ContentTranslation row = service.find(type, id, field, language).orElse(null);
        rows.put(key, row == null ? MISSING : row);
        return row;
    }

    private void request(String type, Long id, String field, String sourceText) {
        if (!service.automatic()) return;
        TranslationQueue queue = service.queue();
        if (queue != null) queue.offer(new TranslationQueue.Request(type, id, field, sourceText, language, sourceLanguage, catalogId));
    }

    private static String key(String type, Long id, String field) {
        return type + ":" + id + ":" + field;
    }
}
