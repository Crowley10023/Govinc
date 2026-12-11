package com.govinc.translation;

import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.util.OpenAIUtil;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The background side of the lazy fallback (CR-008 point 5.3c): a page that finds a translation missing or stale shows
 * the original at once and offers the text here; one worker thread translates the offered texts in batches, so no
 * request ever waits for the AI. The queue is bounded, de-duplicated and pauses after a provider failure. It also reacts
 * to source changes ({@link #sourceChanged}) and to changed catalogs ({@link #catalogChanged}).
 */
@Component
public class TranslationQueue {

    private static final Logger log = LoggerFactory.getLogger(TranslationQueue.class);

    /** One text that needs a translation. {@code sourceLanguage} and {@code catalogId} may be null. */
    public record Request(String type, Long id, String field, String sourceText, String language, String sourceLanguage, Long catalogId) {
        String key() {
            return type + ":" + id + ":" + field + ":" + language;
        }
    }

    private final TranslationSettings settings;
    private final TranslationGenerator generator;
    private final ContentTranslationService service;
    private final ContentLanguages contentLanguages;
    private final CatalogContent catalogContent;
    private final SecurityCatalogRepository catalogs;
    private final CatalogScopeResolver scopeResolver;

    private final Map<String, Request> pending = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledFuture<?>> debounced = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Instant pausedUntil = Instant.EPOCH;
    private volatile boolean stopped;
    private ScheduledExecutorService scheduler;

    public TranslationQueue(TranslationSettings settings, TranslationGenerator generator, ContentTranslationService service,
                            ContentLanguages contentLanguages, CatalogContent catalogContent, SecurityCatalogRepository catalogs,
                            CatalogScopeResolver scopeResolver) {
        this.settings = settings;
        this.generator = generator;
        this.service = service;
        this.contentLanguages = contentLanguages;
        this.catalogContent = catalogContent;
        this.catalogs = catalogs;
        this.scopeResolver = scopeResolver;
    }

    @PostConstruct
    void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "translation-queue");
            thread.setDaemon(true);
            return thread;
        });
        if (settings.autostart() && settings.enabled()) {
            scheduler.scheduleWithFixedDelay(this::safeProcess, settings.queueTickSeconds(), settings.queueTickSeconds(), TimeUnit.SECONDS);
        }
    }

    @PreDestroy
    void stop() {
        stopped = true;
        scheduler.shutdownNow();
    }

    /** Offers a text for translation; never blocks, drops the offer when the queue is full or automatic translation is off. */
    public boolean offer(Request request) {
        if (!settings.enabled() || stopped || request.sourceText() == null || request.sourceText().isBlank()) return false;
        if (pending.size() >= settings.queueMaxPending() && !pending.containsKey(request.key())) return false;
        pending.put(request.key(), request);
        return true;
    }

    public int pendingCount() {
        return pending.size();
    }

    // ---- change detection ------------------------------------------------------------------------------------------

    /**
     * The source text of an entity was saved: its translations whose hash no longer matches become STALE and are queued
     * for re-translation. Cheap when the entity has no translations.
     */
    public void sourceChanged(String type, Long id, Map<String, String> texts) {
        if (id == null || !settings.enabled()) return;
        List<ContentTranslation> stale = service.sourceChanged(type, id, texts);
        if (stale.isEmpty()) return;
        Long catalogId = scopeResolver.catalogOf(type, id).orElse(null);
        for (ContentTranslation row : stale) {
            String text = texts.get(row.getFieldName());
            offer(new Request(type, id, row.getFieldName(), text, row.getLanguage(), row.getSourceLanguage(), catalogId));
        }
    }

    /** Like {@link #sourceChanged} but on the queue's own thread (called after a commit; never blocks the saving request). */
    public void sourceChangedAsync(String type, Long id, Map<String, String> texts) {
        if (stopped || !settings.enabled() || scheduler == null || scheduler.isShutdown()) return;
        scheduler.execute(() -> {
            try {
                sourceChanged(type, id, texts);
            } catch (RuntimeException e) {
                log.warn("[translation] source change of {} {} could not be processed: {}", type, id, e.toString());
            }
        });
    }

    /**
     * The content of a catalog changed (a control was added, a text edited): after a short pause the texts that have no
     * current translation in the languages kept up to date for the catalog are queued.
     */
    public void catalogChanged(Long catalogId) {
        if (catalogId == null || !settings.enabled() || stopped) return;
        ScheduledFuture<?> previous = debounced.remove(catalogId);
        if (previous != null) previous.cancel(false);
        debounced.put(catalogId, scheduler.schedule(() -> {
            debounced.remove(catalogId);
            try {
                offerMissing(catalogId);
            } catch (RuntimeException e) {
                log.warn("[translation] checking catalog {} for missing translations failed: {}", catalogId, e.toString());
            }
        }, settings.debounceSeconds(), TimeUnit.SECONDS));
    }

    /** Queues the missing and stale texts of one catalog for its active languages; returns the number of texts queued. */
    public int offerMissing(Long catalogId) {
        Optional<CatalogContent.Scope> scope = catalogContent.scope(catalogId);
        if (scope.isEmpty() || scope.get().sourceLanguage() == null) return 0;
        CatalogContent.Scope s = scope.get();
        List<String> languages = new ArrayList<>(s.catalogLanguages());
        for (String enabled : contentLanguages.enabled()) if (!languages.contains(enabled)) languages.add(enabled);
        int offered = 0;
        List<CatalogContent.Field> fields = catalogContent.collect(catalogId);
        for (String language : languages) {
            if (language.equals(s.sourceLanguage())) continue;
            Map<String, ContentTranslation> existing = new LinkedHashMap<>();
            for (Map.Entry<String, java.util.Set<Long>> entry : s.ids().entrySet()) {
                for (ContentTranslation row : service.findAll(entry.getKey(), language, entry.getValue())) {
                    existing.put(row.getEntityType() + ":" + row.getEntityId() + ":" + row.getFieldName(), row);
                }
            }
            for (CatalogContent.Field field : fields) {
                ContentTranslation row = existing.get(field.key());
                if (!needsWork(row, field.text())) continue;
                if (offer(new Request(field.type(), field.id(), field.field(), field.text(), language, s.sourceLanguage(), catalogId))) offered++;
            }
        }
        return offered;
    }

    private boolean needsWork(ContentTranslation row, String sourceText) {
        if (row == null) return true;
        return switch (row.getStatus()) {
            case MANUAL -> false;
            case FAILED -> row.getUpdatedAt().isBefore(java.time.LocalDateTime.now().minusMinutes(settings.failedRetryMinutes()));
            case STALE -> true;
            default -> !TranslationTypes.hash(sourceText).equals(row.getSourceHash());
        };
    }

    // ---- worker --------------------------------------------------------------------------------------------------

    private void safeProcess() {
        try {
            processNow();
        } catch (RuntimeException e) {
            log.warn("[translation] background translation failed: {}", e.toString());
        }
    }

    /**
     * Translates what is queued (one worker run: at most a few batches). Called by the scheduler; tests call it directly.
     * Returns the number of texts handled.
     */
    public int processNow() {
        if (stopped || pending.isEmpty() || Instant.now().isBefore(pausedUntil)) return 0;
        if (!running.compareAndSet(false, true)) return 0;
        try {
            List<Request> drained = drain(settings.batchMaxItems() * 4);
            Map<String, List<Request>> groups = new LinkedHashMap<>();
            for (Request request : drained) {
                groups.computeIfAbsent(request.catalogId() + "|" + request.sourceLanguage() + "|" + request.language(), k -> new ArrayList<>()).add(request);
            }
            int handled = 0;
            for (List<Request> group : groups.values()) {
                try {
                    handled += translateGroup(group);
                } catch (OpenAIUtil.AiUnavailableException e) {
                    // the provider is not usable: pause the queue; the texts are offered again when they are requested again
                    pausedUntil = Instant.now().plusSeconds(settings.backoffSeconds());
                    log.warn("[translation] AI provider unavailable ({}); background translation paused for {} s", e.getFailure(), settings.backoffSeconds());
                    break;
                }
            }
            return handled;
        } finally {
            running.set(false);
        }
    }

    private List<Request> drain(int max) {
        List<Request> drained = new ArrayList<>();
        for (String key : new ArrayList<>(pending.keySet())) {
            if (drained.size() >= max) break;
            Request request = pending.remove(key);
            if (request != null) drained.add(request);
        }
        return drained;
    }

    private int translateGroup(List<Request> group) {
        Request first = group.get(0);
        String glossary = first.catalogId() == null ? null : catalogs.findById(first.catalogId()).map(c -> c.getTranslationGlossary()).orElse(null);
        List<TranslationGenerator.Item> items = new ArrayList<>();
        Map<String, Request> byKey = new LinkedHashMap<>();
        for (Request request : group) {
            Optional<ContentTranslation> row = service.find(request.type(), request.id(), request.field(), request.language());
            if (row.isPresent()) {
                TranslationStatus status = row.get().getStatus();
                if (status == TranslationStatus.MANUAL) continue;
                boolean current = TranslationTypes.hash(request.sourceText()).equals(row.get().getSourceHash());
                if (current && (status == TranslationStatus.MACHINE || status == TranslationStatus.REVIEWED)) continue;
            }
            String key = request.type() + ":" + request.id() + ":" + request.field();
            byKey.put(key, request);
            items.add(new TranslationGenerator.Item(key, request.sourceText(), TranslationTypes.maxLength(request.type(), request.field())));
        }
        if (items.isEmpty()) return 0;
        String[] provider = generator.provider();
        generator.translate(items, first.sourceLanguage(), first.language(), glossary, () -> stopped, outcomes -> {
            for (TranslationGenerator.Outcome outcome : outcomes) {
                Request request = byKey.get(outcome.key());
                if (request == null) continue;
                if (outcome.ok()) {
                    service.storeGenerated(request.type(), request.id(), request.field(), request.language(), request.sourceLanguage(),
                            request.sourceText(), outcome.translation(), provider[0], provider[1], false);
                } else {
                    service.storeFailed(request.type(), request.id(), request.field(), request.language(), request.sourceLanguage(),
                            request.sourceText(), outcome.failure());
                }
            }
        });
        // counts only: no text goes to the log
        log.info("[translation] queue translated {} text(s) to {} for catalog {}", items.size(), first.language(), first.catalogId());
        return items.size();
    }
}
