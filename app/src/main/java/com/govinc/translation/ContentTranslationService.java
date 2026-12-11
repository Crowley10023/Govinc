package com.govinc.translation;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Storage and lookup of translated content (CR-008 point 5.2, decision D7): a stored, hash-checked cache, never a
 * request-time blocking call. {@link #resolve} is the only lookup consumers use: it returns the stored translation when
 * its source hash matches, the old translation with a "stale" flag when the source changed, and otherwise the original
 * text at once while the missing translation is queued for the background worker. The source language is never translated.
 */
@Service
public class ContentTranslationService {

    /** What happened to a text a generator or a manager wanted to store. */
    public enum Stored { SAVED, SKIPPED_MANUAL, SKIPPED_REVIEWED }

    private final ContentTranslationRepository repository;
    private final ContentLanguages contentLanguages;
    private final TranslationSettings settings;
    private final ObjectProvider<TranslationQueue> queue;

    public ContentTranslationService(ContentTranslationRepository repository, ContentLanguages contentLanguages,
                                     TranslationSettings settings, ObjectProvider<TranslationQueue> queue) {
        this.repository = repository;
        this.contentLanguages = contentLanguages;
        this.settings = settings;
        this.queue = queue;
    }

    // ---- lookup --------------------------------------------------------------------------------------------------

    /**
     * The text to show for one field in {@code language}: the translation when its source hash matches, the old
     * translation (flagged stale) after a source change, otherwise {@code sourceText} (the missing translation is queued).
     * Without a catalog context the source language is taken from the stored translation, so this overload is for single
     * lookups; pages use {@link #lookup} (one prefetch per request, source language known).
     */
    public Resolved resolve(String type, Long id, String field, String sourceText, String language) {
        return lookup(null, null, null, language).resolve(type, id, field, sourceText);
    }

    /**
     * A per-request lookup for one catalog: the source language and the languages that are kept up to date decide
     * whether translations are looked up at all; the rows are prefetched per entity type with {@link ContentLookup#prefetch}.
     */
    public ContentLookup lookup(Long catalogId, String sourceLanguage, List<String> catalogLanguages, String language) {
        return new ContentLookup(this, catalogId, TranslationTypes.normalizeLanguage(sourceLanguage), catalogLanguages,
                TranslationTypes.normalizeLanguage(language));
    }

    boolean languageActive(String language, List<String> catalogLanguages) {
        if (language == null || !TranslationTypes.isContentLanguage(language)) return false;
        return contentLanguages.isEnabled(language) || (catalogLanguages != null && catalogLanguages.contains(language));
    }

    boolean automatic() {
        return settings.enabled();
    }

    TranslationQueue queue() {
        return queue.getIfAvailable();
    }

    Optional<ContentTranslation> find(String type, Long id, String field, String language) {
        return repository.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(type, id, field, language);
    }

    List<ContentTranslation> findAll(String type, String language, Collection<Long> ids) {
        List<ContentTranslation> rows = new ArrayList<>();
        List<Long> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 500) {
            rows.addAll(repository.findByEntityTypeAndLanguageAndEntityIdIn(type, language, all.subList(from, Math.min(all.size(), from + 500))));
        }
        return rows;
    }

    /** All translations (every language) of the given entities of one type. */
    public List<ContentTranslation> findAllLanguages(String type, Collection<Long> ids) {
        List<ContentTranslation> rows = new ArrayList<>();
        List<Long> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 500) {
            rows.addAll(repository.findByEntityTypeAndEntityIdIn(type, all.subList(from, Math.min(all.size(), from + 500))));
        }
        return rows;
    }

    public Optional<ContentTranslation> findStored(String type, Long id, String field, String language) {
        return find(type, id, field, language);
    }

    // ---- storing -------------------------------------------------------------------------------------------------

    /**
     * Stores a generated translation. A manual translation is never overwritten; a reviewed one only when
     * {@code replaceReviewed} is set and only for an explicit regeneration.
     */
    // not @Transactional: a concurrent insert must fail inside its own repository transaction so that the retry can run
    public Stored storeGenerated(String type, Long id, String field, String language, String sourceLanguage, String sourceText,
                                 String translation, String provider, String model, boolean replaceReviewed) {
        String hash = TranslationTypes.hash(sourceText);
        for (int attempt = 0; ; attempt++) {
            ContentTranslation row = find(type, id, field, language).orElse(null);
            if (row != null && row.getStatus() == TranslationStatus.MANUAL) return Stored.SKIPPED_MANUAL;
            if (row != null && row.getStatus() == TranslationStatus.REVIEWED && !replaceReviewed && hash.equals(row.getSourceHash())) {
                return Stored.SKIPPED_REVIEWED;
            }
            if (row == null) row = newRow(type, id, field, language);
            row.setText(translation);
            row.setSourceLanguage(sourceLanguage);
            row.setSourceHash(hash);
            row.setStatus(TranslationStatus.MACHINE);
            row.setProvider(provider);
            row.setModel(model);
            row.setFailureReason(null);
            row.setReviewedBy(null);
            row.setReviewedAt(null);
            row.setUpdatedAt(LocalDateTime.now());
            try {
                repository.saveAndFlush(row);
                return Stored.SAVED;
            } catch (DataIntegrityViolationException concurrent) {
                // another thread stored the same text at the same time: update its row instead
                if (attempt >= 1) throw concurrent;
            }
        }
    }

    /**
     * Records that no usable translation could be produced for a text. An existing usable translation is left as it is;
     * the record only stops the lazy fallback from asking again before {@code app.translation.failed-retry-minutes}.
     */
    public void storeFailed(String type, Long id, String field, String language, String sourceLanguage, String sourceText, String reason) {
        ContentTranslation row = find(type, id, field, language).orElse(null);
        if (row != null && row.getStatus() != TranslationStatus.FAILED) return;
        if (row == null) row = newRow(type, id, field, language);
        row.setText(null);
        row.setSourceLanguage(sourceLanguage);
        row.setSourceHash(TranslationTypes.hash(sourceText));
        row.setStatus(TranslationStatus.FAILED);
        row.setFailureReason(reason == null ? null : reason.length() > 40 ? reason.substring(0, 40) : reason);
        row.setUpdatedAt(LocalDateTime.now());
        try {
            repository.saveAndFlush(row);
        } catch (DataIntegrityViolationException concurrent) {
            // a concurrent writer won: its row is as good as ours
        }
    }

    /**
     * A translation typed in by a manager: becomes MANUAL, is never overwritten by a regeneration and is valid for the
     * current source text.
     */
    @Transactional
    public ContentTranslation saveManual(String type, Long id, String field, String language, String sourceLanguage, String sourceText,
                                         String text, String reviewer) {
        ContentTranslation row = find(type, id, field, language).orElseGet(() -> newRow(type, id, field, language));
        row.setText(text.strip());
        row.setSourceLanguage(sourceLanguage);
        row.setSourceHash(TranslationTypes.hash(sourceText));
        row.setStatus(TranslationStatus.MANUAL);
        row.setFailureReason(null);
        row.setReviewedBy(reviewer);
        row.setReviewedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
        return repository.save(row);
    }

    /** A manager confirms a machine translation (only for the current source text). Returns false when there is nothing to confirm. */
    @Transactional
    public boolean markReviewed(String type, Long id, String field, String language, String sourceText, String reviewer) {
        ContentTranslation row = find(type, id, field, language).orElse(null);
        if (row == null || row.getText() == null || row.getText().isBlank()) return false;
        if (row.getStatus() != TranslationStatus.MACHINE && row.getStatus() != TranslationStatus.STALE) return false;
        if (!TranslationTypes.hash(sourceText).equals(row.getSourceHash())) return false;
        row.setStatus(TranslationStatus.REVIEWED);
        row.setReviewedBy(reviewer);
        row.setReviewedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
        repository.save(row);
        return true;
    }

    /**
     * The source texts of one entity changed (or the entity was just saved): translations whose hash no longer matches
     * become STALE (MACHINE, REVIEWED) or are dropped (FAILED, and texts that are now blank); manual translations are
     * kept as they are. Returns the translations that must be regenerated.
     */
    @Transactional
    public List<ContentTranslation> sourceChanged(String type, Long id, Map<String, String> currentTexts) {
        List<ContentTranslation> toRegenerate = new ArrayList<>();
        for (ContentTranslation row : repository.findByEntityTypeAndEntityId(type, id)) {
            if (!currentTexts.containsKey(row.getFieldName())) continue;
            String current = currentTexts.get(row.getFieldName());
            if (current == null || current.isBlank()) {
                repository.delete(row);
                continue;
            }
            if (TranslationTypes.hash(current).equals(row.getSourceHash())) continue;
            switch (row.getStatus()) {
                case MACHINE, REVIEWED -> {
                    row.setStatus(TranslationStatus.STALE);
                    row.setUpdatedAt(LocalDateTime.now());
                    repository.save(row);
                    toRegenerate.add(row);
                }
                case STALE -> toRegenerate.add(row);
                case FAILED -> repository.delete(row);
                case MANUAL -> {
                    // kept: a manager typed it; the manager sees "source changed" on the translations page
                }
            }
        }
        return toRegenerate;
    }

    // ---- removal -------------------------------------------------------------------------------------------------

    /** Deletes the translations of one language for the given entities of one type; returns the number of rows removed. */
    @Transactional
    public int deleteLanguage(String type, String language, Collection<Long> ids) {
        int removed = 0;
        List<Long> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 500) {
            removed += repository.deleteLanguage(type, language, all.subList(from, Math.min(all.size(), from + 500)));
        }
        return removed;
    }

    @Transactional
    public int deleteEntity(String type, Long id) {
        return repository.deleteEntity(type, id);
    }

    @Transactional
    public int deleteOne(String type, Long id, String field, String language) {
        Optional<ContentTranslation> row = find(type, id, field, language);
        row.ifPresent(repository::delete);
        return row.isPresent() ? 1 : 0;
    }

    int failedRetryMinutes() {
        return settings.failedRetryMinutes();
    }

    private static ContentTranslation newRow(String type, Long id, String field, String language) {
        ContentTranslation row = new ContentTranslation();
        row.setEntityType(type);
        row.setEntityId(id);
        row.setFieldName(field);
        row.setLanguage(language);
        row.setSourceHash("");
        return row;
    }
}
