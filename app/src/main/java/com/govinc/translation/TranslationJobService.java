package com.govinc.translation;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.util.OpenAIUtil;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Background jobs of the translation management (CR-008 point 5.3a/b): "Add language" for a catalog (with progress,
 * cancel and an estimate of the characters sent before it starts), "regenerate all" and the translation of existing
 * content when an administrator enables a content language. Jobs are bounded (queue, items per job, one job per
 * catalog and language) and cancellable; they send catalog content only. Facts go to the log, never text.
 */
@Service
public class TranslationJobService {

    private static final Logger log = LoggerFactory.getLogger(TranslationJobService.class);

    public enum State { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

    /** Who started a job (null user = the system, e.g. when a language is enabled). */
    public record Starter(Long userId, String name) {
        public static final Starter SYSTEM = new Starter(null, "system");
    }

    /** What a job would send before it starts. */
    public record Estimate(int texts, long characters, int batches, int skipped, boolean tooMany) {
    }

    /** State of one job; the volatile fields are written by the job thread and polled by the controller. */
    public static final class Job {
        public final String id = UUID.randomUUID().toString();
        public final Long catalogId;
        public final String language;
        public final String kind;
        public final String startedBy;
        public final Instant created = Instant.now();
        final AtomicBoolean cancelRequested = new AtomicBoolean();
        public volatile State state = State.QUEUED;
        public volatile int total;
        public volatile int done;
        public volatile int translated;
        public volatile int failed;
        public volatile int skipped;
        public volatile long characters;
        public volatile String errorCode;
        public volatile Instant finished;

        Job(Long catalogId, String language, String kind, String startedBy) {
            this.catalogId = catalogId;
            this.language = language;
            this.kind = kind;
            this.startedBy = startedBy;
        }

        public boolean isFinished() {
            return state == State.DONE || state == State.FAILED || state == State.CANCELLED;
        }

        public int percent() {
            return total <= 0 ? (isFinished() ? 100 : 0) : Math.min(100, (int) Math.round(100.0 * done / total));
        }
    }

    /** A refused start: the code is stable (SOURCE_LANGUAGE_MISSING, SAME_LANGUAGE, UNSUPPORTED_LANGUAGE, ALREADY_RUNNING, TOO_MANY, QUEUE_FULL, NOT_FOUND). */
    public static class StartException extends RuntimeException {
        private final String code;

        public StartException(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final CatalogContent catalogContent;
    private final ContentTranslationService service;
    private final TranslationGenerator generator;
    private final TranslationSettings settings;
    private final SecurityCatalogRepository catalogs;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor;

    public TranslationJobService(CatalogContent catalogContent, ContentTranslationService service, TranslationGenerator generator,
                                 TranslationSettings settings, SecurityCatalogRepository catalogs) {
        this.catalogContent = catalogContent;
        this.service = service;
        this.generator = generator;
        this.settings = settings;
        this.catalogs = catalogs;
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(100), runnable -> {
            Thread thread = new Thread(runnable, "translation-job");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    // ---- planning --------------------------------------------------------------------------------------------------

    /** The texts of a catalog that a run for one language would translate. */
    private record Plan(SecurityCatalog catalog, List<CatalogContent.Field> items, int skipped) {
    }

    private Plan plan(Long catalogId, String language, boolean force) {
        SecurityCatalog catalog = catalogs.findById(catalogId).orElseThrow(() -> new StartException("NOT_FOUND"));
        List<CatalogContent.Field> fields = catalogContent.collect(catalogId);
        Map<String, java.util.Set<Long>> ids = new LinkedHashMap<>();
        for (CatalogContent.Field field : fields) ids.computeIfAbsent(field.type(), type -> new java.util.LinkedHashSet<>()).add(field.id());
        Map<String, ContentTranslation> existing = new LinkedHashMap<>();
        for (Map.Entry<String, java.util.Set<Long>> entry : ids.entrySet()) {
            for (ContentTranslation row : service.findAll(entry.getKey(), language, entry.getValue())) {
                existing.put(row.getEntityType() + ":" + row.getEntityId() + ":" + row.getFieldName(), row);
            }
        }
        List<CatalogContent.Field> items = new ArrayList<>();
        int skipped = 0;
        for (CatalogContent.Field field : fields) {
            ContentTranslation row = existing.get(field.key());
            boolean current = row != null && TranslationTypes.hash(field.text()).equals(row.getSourceHash());
            if (row != null && row.getStatus() == TranslationStatus.MANUAL) skipped++;
            else if (row != null && row.getStatus() == TranslationStatus.REVIEWED && current) skipped++;
            else if (!force && row != null && row.getStatus() == TranslationStatus.MACHINE && current) skipped++;
            else items.add(field);
        }
        return new Plan(catalog, items, skipped);
    }

    private void check(SecurityCatalog catalog, String language) {
        if (!TranslationTypes.isContentLanguage(language)) throw new StartException("UNSUPPORTED_LANGUAGE");
        if (catalog.getSourceLanguage() == null) throw new StartException("SOURCE_LANGUAGE_MISSING");
        if (language.equals(catalog.getSourceLanguage())) throw new StartException("SAME_LANGUAGE");
    }

    /** Characters and calls a run would need, so the manager can decide before anything is sent. */
    public Estimate estimate(Long catalogId, String language, boolean force) {
        Plan plan = plan(catalogId, language, force);
        check(plan.catalog(), language);
        long characters = 0;
        List<TranslationGenerator.Item> items = new ArrayList<>();
        for (CatalogContent.Field field : plan.items()) {
            characters += field.text().length();
            items.add(new TranslationGenerator.Item(field.key(), field.text(), field.maxLength()));
        }
        return new Estimate(plan.items().size(), characters, generator.batches(items).size(), plan.skipped(), plan.items().size() > settings.jobMaxItems());
    }

    // ---- start / state ---------------------------------------------------------------------------------------------

    /**
     * Starts "Add language" ({@code force} false: missing, stale and failed texts) or "regenerate all" ({@code force}
     * true: every text except manual and reviewed ones). {@code keepUpToDate} adds the language to the catalog so that new
     * and changed content is translated afterwards.
     */
    public Job start(Long catalogId, String language, Starter starter, boolean force, boolean keepUpToDate) {
        purgeExpired();
        String code = TranslationTypes.normalizeLanguage(language);
        Plan plan = plan(catalogId, code, force);
        check(plan.catalog(), code);
        if (plan.items().size() > settings.jobMaxItems()) throw new StartException("TOO_MANY");
        for (Job existing : jobs.values()) {
            if (!existing.isFinished() && existing.catalogId.equals(catalogId) && existing.language.equals(code)) throw new StartException("ALREADY_RUNNING");
        }
        if (keepUpToDate) addLanguage(plan.catalog(), code);
        Job job = new Job(catalogId, code, force ? "REGENERATE" : "ADD", starter == null ? Starter.SYSTEM.name() : starter.name());
        job.total = plan.items().size();
        job.skipped = plan.skipped();
        jobs.put(job.id, job);
        try {
            executor.execute(() -> run(job, plan));
        } catch (RejectedExecutionException full) {
            jobs.remove(job.id);
            throw new StartException("QUEUE_FULL");
        }
        return job;
    }

    /** Translates the existing content of every catalog into a language an administrator just enabled. */
    public List<Job> startForEnabledLanguage(String language) {
        List<Job> started = new ArrayList<>();
        for (SecurityCatalog catalog : catalogs.findAll()) {
            if (catalog.getSourceLanguage() == null || catalog.getSourceLanguage().equals(language)) continue;
            try {
                if (plan(catalog.getId(), language, false).items().isEmpty()) continue;
                started.add(start(catalog.getId(), language, Starter.SYSTEM, false, false));
            } catch (StartException e) {
                log.info("[translation] enabling {}: catalog {} not translated ({})", language, catalog.getId(), e.code());
            }
        }
        return started;
    }

    /** Like {@link #startForEnabledLanguage} but off the request thread (the plan of every catalog reads its content). */
    public void startForEnabledLanguageAsync(String language) {
        Thread sweep = new Thread(() -> {
            try {
                startForEnabledLanguage(language);
            } catch (RuntimeException e) {
                log.warn("[translation] translating the existing content to {} failed to start: {}", language, e.toString());
            }
        }, "translation-sweep");
        sweep.setDaemon(true);
        sweep.start();
    }

    public Job get(String id) {
        purgeExpired();
        return id == null ? null : jobs.get(id);
    }

    /** The jobs of one catalog, newest first. */
    public List<Job> forCatalog(Long catalogId) {
        purgeExpired();
        List<Job> result = new ArrayList<>();
        for (Job job : jobs.values()) if (job.catalogId.equals(catalogId)) result.add(job);
        result.sort((a, b) -> b.created.compareTo(a.created));
        return result;
    }

    public void cancel(Job job) {
        job.cancelRequested.set(true);
    }

    /** Removes a language of a catalog: its translations, and it is no longer kept up to date. Returns the rows removed. */
    public int deleteLanguage(Long catalogId, String language) {
        String code = TranslationTypes.normalizeLanguage(language);
        for (Job job : jobs.values()) {
            if (!job.isFinished() && job.catalogId.equals(catalogId) && job.language.equals(code)) cancel(job);
        }
        Map<String, java.util.Set<Long>> ids = new LinkedHashMap<>();
        for (CatalogContent.Field field : catalogContent.collect(catalogId)) {
            ids.computeIfAbsent(field.type(), type -> new java.util.LinkedHashSet<>()).add(field.id());
        }
        int removed = 0;
        for (Map.Entry<String, java.util.Set<Long>> entry : ids.entrySet()) removed += service.deleteLanguage(entry.getKey(), code, entry.getValue());
        catalogs.findById(catalogId).ifPresent(catalog -> {
            List<String> languages = catalog.translationLanguageList();
            if (languages.remove(code)) catalogs.updateTranslationLanguages(catalogId, languages.isEmpty() ? null : String.join(",", languages));
        });
        return removed;
    }

    private void addLanguage(SecurityCatalog catalog, String language) {
        List<String> languages = catalog.translationLanguageList();
        if (!languages.contains(language)) {
            languages.add(language);
            catalogs.updateTranslationLanguages(catalog.getId(), String.join(",", languages));
        }
    }

    // ---- run -------------------------------------------------------------------------------------------------------

    private void run(Job job, Plan plan) {
        job.state = State.RUNNING;
        Map<String, CatalogContent.Field> byKey = new LinkedHashMap<>();
        List<TranslationGenerator.Item> items = new ArrayList<>();
        for (CatalogContent.Field field : plan.items()) {
            byKey.put(field.key(), field);
            items.add(new TranslationGenerator.Item(field.key(), field.text(), field.maxLength()));
        }
        String source = plan.catalog().getSourceLanguage();
        String[] provider = generator.provider();
        boolean replaceReviewed = false;
        try {
            generator.translate(items, source, job.language, plan.catalog().getTranslationGlossary(), job.cancelRequested::get, outcomes -> {
                for (TranslationGenerator.Outcome outcome : outcomes) {
                    CatalogContent.Field field = byKey.get(outcome.key());
                    if (field == null) continue;
                    job.characters += field.text().length();
                    if (outcome.ok()) {
                        ContentTranslationService.Stored stored = service.storeGenerated(field.type(), field.id(), field.field(), job.language,
                                source, field.text(), outcome.translation(), provider[0], provider[1], replaceReviewed);
                        if (stored == ContentTranslationService.Stored.SAVED) job.translated++;
                        else job.skipped++;
                    } else {
                        service.storeFailed(field.type(), field.id(), field.field(), job.language, source, field.text(), outcome.failure());
                        job.failed++;
                    }
                    job.done++;
                }
            });
            job.state = job.cancelRequested.get() ? State.CANCELLED : State.DONE;
        } catch (OpenAIUtil.AiUnavailableException e) {
            job.errorCode = e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED ? "AI_NOT_CONFIGURED" : "AI_FAILED";
            job.state = State.FAILED;
        } catch (RuntimeException e) {
            log.warn("[translation] job {} failed: {}", job.id, e.toString());
            job.errorCode = "ERROR";
            job.state = State.FAILED;
        } finally {
            job.finished = Instant.now();
            // facts only: no text of the catalog goes to the log
            log.info("[translation] job={} kind={} catalog={} language={} by={} outcome={} texts={} translated={} failed={} skipped={} characters={}",
                    job.id, job.kind, job.catalogId, job.language, job.startedBy, job.state, job.total, job.translated, job.failed, job.skipped, job.characters);
        }
    }

    private void purgeExpired() {
        Instant limit = Instant.now().minus(Duration.ofMinutes(settings.jobTtlMinutes()));
        jobs.values().removeIf(job -> job.isFinished() && job.finished != null && job.finished.isBefore(limit));
    }

    /** For tests and the page: the newest job of a catalog and language. */
    public Optional<Job> latest(Long catalogId, String language) {
        return forCatalog(catalogId).stream().filter(job -> job.language.equals(language)).findFirst();
    }
}
