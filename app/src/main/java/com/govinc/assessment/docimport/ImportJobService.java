package com.govinc.assessment.docimport;

import com.govinc.i18n.Messages;
import com.govinc.util.OpenAIUtil;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Runs update runs (documents or internet, {@link SourceUpdateEngine}) in the background so that the request returns at
 * once and the dialog can show progress per file and cancel. A job keeps only its result (per-control outcome, counts,
 * notices and the undo data): documents and their text are dropped as soon as they are analysed, the result is kept for
 * {@code app.ai.import.job-ttl-minutes}. Every run is audited ({@link AiUpdateAudit}).
 */
@Service
public class ImportJobService {

    private static final Logger log = LoggerFactory.getLogger(ImportJobService.class);

    public enum State { QUEUED, EXTRACTING, ANALYSING, COMPILING, SEARCHING, DONE, FAILED, CANCELLED }

    /** Who starts a run. */
    public record Starter(String ownerKey, Long userId, String email) {
    }

    /** Progress of one file of a document run. */
    public static final class FileProgress {
        public final String name;
        public volatile String state = "QUEUED";
        public volatile int done;
        public volatile int total;
        public volatile String errorCode;
        public volatile String errorMessage;

        FileProgress(String name) {
            this.name = name;
        }
    }

    /** State of one run; the volatile fields are updated by the job thread and polled by the controller. */
    public static final class Job {
        public final String id = UUID.randomUUID().toString();
        public final Long assessmentId;
        public final String ownerKey;
        public final String kind;
        public final String fileName;
        public final List<FileProgress> files = new CopyOnWriteArrayList<>();
        public final Instant created = Instant.now();
        final AtomicBoolean cancelRequested = new AtomicBoolean();
        public volatile State state = State.QUEUED;
        public volatile int totalControls;
        public volatile int workDone;
        public volatile int workTotal;
        public volatile String errorCode;
        public volatile String errorMessage;
        public volatile UpdateResult result;
        public volatile Instant finished;

        Job(Long assessmentId, String ownerKey, String kind, String fileName) {
            this.assessmentId = assessmentId;
            this.ownerKey = ownerKey;
            this.kind = kind;
            this.fileName = fileName;
        }

        public boolean isFinished() {
            return state == State.DONE || state == State.FAILED || state == State.CANCELLED;
        }

        /** Progress in percent over all files and the compile stage. */
        public int percent() {
            int total = workTotal;
            return total <= 0 ? 0 : Math.min(100, (int) Math.round(100.0 * workDone / total));
        }
    }

    private final SourceUpdateEngine engine;
    private final ImportSettings settings;
    private final Messages msg;
    private final AiUpdateAuditRepository auditRepository;
    private final OpenAIUtil openAIUtil;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor;

    public ImportJobService(SourceUpdateEngine engine, ImportSettings settings, Messages msg, AiUpdateAuditRepository auditRepository,
                            OpenAIUtil openAIUtil) {
        this.engine = engine;
        this.settings = settings;
        this.msg = msg;
        this.auditRepository = auditRepository;
        this.openAIUtil = openAIUtil;
        this.executor = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(20), runnable -> {
            Thread thread = new Thread(runnable, "import-job");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /**
     * Starts a document run; throws {@link java.util.concurrent.RejectedExecutionException} when too many runs are waiting.
     */
    public Job startDocuments(Starter starter, SourceUpdateEngine.RunRequest request, List<SourceUpdateEngine.SourceFile> files) {
        purgeExpired();
        String label = files.size() == 1 ? files.get(0).name() : files.size() + " files";
        Job job = new Job(request.assessmentId(), starter.ownerKey(), "DOCUMENTS", label);
        job.totalControls = request.controls().size();
        files.forEach(f -> job.files.add(new FileProgress(f.name())));
        AiUpdateAudit audit = audit(job, starter, null, null, files.size());
        submit(job, request.locale(), audit, () -> engine.runDocuments(request, files, hooks(job)));
        return job;
    }

    /** Starts an internet run. */
    public Job startWeb(Starter starter, SourceUpdateEngine.RunRequest request, SourceUpdateEngine.WebSubject subject, String attributes) {
        purgeExpired();
        Job job = new Job(request.assessmentId(), starter.ownerKey(), "WEB", null);
        job.totalControls = request.controls().size();
        AiUpdateAudit audit = audit(job, starter, attributes, subject.freeText(), 0);
        submit(job, request.locale(), audit, () -> engine.runWeb(request, subject, hooks(job)));
        return job;
    }

    private void submit(Job job, Locale locale, AiUpdateAudit audit, Supplier<UpdateResult> work) {
        jobs.put(job.id, job);
        try {
            executor.execute(() -> run(job, locale, audit, work));
        } catch (RuntimeException rejected) {
            jobs.remove(job.id);
            throw rejected;
        }
    }

    public Job get(String jobId) {
        purgeExpired();
        return jobId == null ? null : jobs.get(jobId);
    }

    public void cancel(Job job) {
        job.cancelRequested.set(true);
    }

    /** "Undo this run" for a finished job; null when there is nothing to undo (still running, no changes, already undone). */
    public UpdateResult.Undo undo(Job job) {
        synchronized (job) {
            UpdateResult result = job.result;
            if (!job.isFinished() || result == null || !result.canUndo()) return null;
            UpdateResult.Undo undo = engine.undo(job.assessmentId, result);
            markUndone(job.id);
            return undo;
        }
    }

    private SourceUpdateEngine.Hooks hooks(Job job) {
        return new SourceUpdateEngine.Hooks() {
            @Override public void fileState(int index, String state, int done, int total, String errorCode, String errorMessage) {
                if (index < 0 || index >= job.files.size()) return;
                FileProgress file = job.files.get(index);
                file.state = state;
                file.done = done;
                file.total = total;
                file.errorCode = errorCode;
                file.errorMessage = errorMessage;
                if ("EXTRACTING".equals(state)) job.state = State.EXTRACTING;
                else if ("ANALYSING".equals(state)) job.state = State.ANALYSING;
            }

            @Override public void phase(String phase) {
                if ("COMPILING".equals(phase)) job.state = State.COMPILING;
                else if ("SEARCHING".equals(phase)) job.state = State.SEARCHING;
            }

            @Override public void work(int done, int total) {
                job.workDone = done;
                job.workTotal = total;
            }

            @Override public boolean cancelled() {
                return job.cancelRequested.get();
            }
        };
    }

    private void run(Job job, Locale locale, AiUpdateAudit audit, Supplier<UpdateResult> work) {
        LocaleContextHolder.setLocale(locale);
        try {
            if (job.cancelRequested.get()) throw new CancellationException();
            UpdateResult result = work.get();
            if (result.cancelled) {
                // a cancelled run keeps its result when it already changed controls, so that they can be undone
                job.result = result.writtenControls().isEmpty() ? null : result;
                job.state = State.CANCELLED;
            } else {
                job.result = result;
                job.workDone = job.workTotal;
                job.state = State.DONE;
            }
        } catch (CancellationException e) {
            job.state = State.CANCELLED;
        } catch (SourceUpdateEngine.RunFailedException e) {
            fail(job, e.code(), e.getMessage() != null ? e.getMessage()
                    : msg.getOrDefault(locale, "srv.assessment.import.error", "The document could not be analysed. Please try again."));
        } catch (OpenAIUtil.AiUnavailableException e) {
            boolean notConfigured = e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED;
            fail(job, notConfigured ? "AI_NOT_CONFIGURED" : "AI_FAILED", notConfigured
                    ? msg.getOrDefault(locale, "srv.ai.notConfigured", "No AI provider is configured. Ask an administrator to configure and activate one under Configuration > AI.")
                    : msg.getOrDefault(locale, "srv.ai.failed", "The AI provider did not return a usable answer. Please try again later or check the AI configuration."));
        } catch (RuntimeException e) {
            log.warn("[import] job {} failed: {}", job.id, e.toString());
            fail(job, "ERROR", msg.getOrDefault(locale, "srv.assessment.import.error", "The document could not be analysed. Please try again."));
        } finally {
            if (job.finished == null) job.finished = Instant.now();
            finishAudit(job, audit);
            LocaleContextHolder.resetLocaleContext();
        }
    }

    private void fail(Job job, String code, String message) {
        job.errorCode = code;
        job.errorMessage = message;
        job.state = State.FAILED;
    }

    // ---- audit ---------------------------------------------------------------------------------------------------

    private AiUpdateAudit audit(Job job, Starter starter, String attributes, String freeText, int files) {
        AiUpdateAudit audit = new AiUpdateAudit();
        audit.setJobId(job.id);
        audit.setAssessmentId(job.assessmentId);
        audit.setUserId(starter.userId());
        audit.setUserEmail(starter.email());
        audit.setKind(job.kind);
        audit.setStartedAt(job.created);
        audit.setAttributes(attributes);
        audit.setFreeText(freeText);
        audit.setControlsTotal(job.totalControls);
        audit.setSourcesUsed(files);
        try {
            OpenAIUtil.ProviderInfo provider = openAIUtil.activeProviderInfo();
            if (provider != null) {
                audit.setProviderType(provider.type());
                audit.setProviderName(provider.displayName());
                audit.setModel(provider.model());
            }
        } catch (RuntimeException e) {
            log.debug("[ai-update-audit] provider info not available");
        }
        try {
            return auditRepository.save(audit);
        } catch (RuntimeException e) {
            log.warn("[ai-update-audit] could not save the audit record of job {}: {}", job.id, e.toString());
            return audit;
        }
    }

    private void finishAudit(Job job, AiUpdateAudit audit) {
        UpdateResult result = job.result;
        audit.setFinishedAt(job.finished);
        audit.setOutcome(job.state.name());
        if (result != null) {
            audit.setControlsChanged(result.summary().written());
            audit.setSourcesUsed(result.sourcesUsed);
            audit.setSearches(result.searches);
        }
        try {
            auditRepository.save(audit);
        } catch (RuntimeException e) {
            log.warn("[ai-update-audit] could not update the audit record of job {}: {}", job.id, e.toString());
        }
        // facts only: no prompt, comment, document or page content
        log.info("[ai-update-audit] job={} assessment={} user={} userId={} kind={} attributes={} freeText=\"{}\" provider={} model={} outcome={} controls={} changed={} sources={} searches={}",
                job.id, job.assessmentId, audit.getUserEmail(), audit.getUserId(), audit.getKind(), audit.getAttributes(),
                audit.getFreeText() == null ? "" : audit.getFreeText(), audit.getProviderType(), audit.getModel(), audit.getOutcome(),
                audit.getControlsTotal(), audit.getControlsChanged(), audit.getSourcesUsed(), audit.getSearches());
    }

    private void markUndone(String jobId) {
        try {
            auditRepository.findByJobId(jobId).ifPresent(audit -> {
                audit.setUndone(true);
                auditRepository.save(audit);
            });
            log.info("[ai-update-audit] job={} undone", jobId);
        } catch (RuntimeException e) {
            log.warn("[ai-update-audit] could not mark job {} as undone: {}", jobId, e.toString());
        }
    }

    private void purgeExpired() {
        Instant limit = Instant.now().minus(Duration.ofMinutes(settings.jobTtlMinutes()));
        jobs.values().removeIf(job -> job.isFinished() ? job.finished != null && job.finished.isBefore(limit) : job.created.isBefore(limit.minus(Duration.ofHours(6))));
    }
}
