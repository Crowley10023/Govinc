package com.govinc.assessment.docimport;

import com.govinc.i18n.Messages;
import com.govinc.util.OpenAIUtil;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs document analyses in the background so that the upload request returns at once and the dialog can show progress
 * and cancel. A job keeps only its result (proposals, summary, notices): the document text is dropped as soon as the
 * analysis ends, results are kept for {@code app.ai.import.job-ttl-minutes}.
 */
@Service
public class ImportJobService {

    private static final Logger log = LoggerFactory.getLogger(ImportJobService.class);

    public enum State { QUEUED, EXTRACTING, ANALYSING, DONE, FAILED, CANCELLED }

    /** State of one analysis; the volatile fields are updated by the job thread and polled by the controller. */
    public static final class Job {
        public final String id = UUID.randomUUID().toString();
        public final Long assessmentId;
        public final String ownerKey;
        public final String fileName;
        public final Instant created = Instant.now();
        final AtomicBoolean cancelRequested = new AtomicBoolean();
        public volatile State state = State.QUEUED;
        public volatile int totalControls;
        public volatile int controlsDone;
        public volatile int controlsFailed;
        public volatile int batchesDone;
        public volatile int batchesTotal;
        public volatile String errorCode;
        public volatile String errorMessage;
        public volatile DocumentAnalyzer.Result result;
        public volatile Instant finished;

        Job(Long assessmentId, String ownerKey, String fileName) {
            this.assessmentId = assessmentId;
            this.ownerKey = ownerKey;
            this.fileName = fileName;
        }

        public boolean isFinished() {
            return state == State.DONE || state == State.FAILED || state == State.CANCELLED;
        }
    }

    private final DocumentTextExtractor extractor;
    private final DocumentAnalyzer analyzer;
    private final ImportSettings settings;
    private final Messages msg;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor;

    public ImportJobService(DocumentTextExtractor extractor, DocumentAnalyzer analyzer, ImportSettings settings, Messages msg) {
        this.extractor = extractor;
        this.analyzer = analyzer;
        this.settings = settings;
        this.msg = msg;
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

    /** Starts the analysis; throws {@link RejectedExecutionException} when too many analyses are waiting. */
    public Job start(Long assessmentId, String ownerKey, String fileName, byte[] data,
                     List<DocumentAnalyzer.ControlInfo> controls, List<DocumentAnalyzer.AnswerInfo> answers,
                     Map<Long, DocumentAnalyzer.Existing> existing, Locale locale) {
        purgeExpired();
        Job job = new Job(assessmentId, ownerKey, fileName);
        job.totalControls = controls.size();
        executor.execute(() -> run(job, data, controls, answers, existing, locale));
        jobs.put(job.id, job);
        return job;
    }

    public Job get(String jobId) {
        purgeExpired();
        return jobId == null ? null : jobs.get(jobId);
    }

    public void cancel(Job job) {
        job.cancelRequested.set(true);
    }

    private void run(Job job, byte[] data, List<DocumentAnalyzer.ControlInfo> controls, List<DocumentAnalyzer.AnswerInfo> answers,
                     Map<Long, DocumentAnalyzer.Existing> existing, Locale locale) {
        LocaleContextHolder.setLocale(locale);
        try {
            if (job.cancelRequested.get()) throw new CancellationException();
            job.state = State.EXTRACTING;
            ExtractedDocument document = extractor.extract(job.fileName, data);
            job.state = State.ANALYSING;
            DocumentAnalyzer.Result result = analyzer.analyze(
                    new DocumentAnalyzer.Request(document.text(), document.pages(), controls, answers, locale, existing),
                    (done, failed, batchesDone, batchesTotal) -> {
                        job.controlsDone = done;
                        job.controlsFailed = failed;
                        job.batchesDone = batchesDone;
                        job.batchesTotal = batchesTotal;
                    },
                    job.cancelRequested::get);
            if (job.cancelRequested.get()) throw new CancellationException();
            if (!controls.isEmpty() && result.summary().failed() == controls.size()) {
                fail(job, "ALL_FAILED", msg.getOrDefault(locale, "srv.assessment.import.allFailed",
                        "None of the {0} controls could be analysed: the AI provider did not return usable answers. Please try again later or check the AI configuration.", controls.size()));
                return;
            }
            job.controlsDone = controls.size();
            job.controlsFailed = result.summary().failed();
            job.result = result;
            job.state = State.DONE;
        } catch (CancellationException e) {
            job.state = State.CANCELLED;
        } catch (OpenAIUtil.AiUnavailableException e) {
            boolean notConfigured = e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED;
            fail(job, notConfigured ? "AI_NOT_CONFIGURED" : "AI_FAILED", notConfigured
                    ? msg.getOrDefault(locale, "srv.ai.notConfigured", "No AI provider is configured. Ask an administrator to configure and activate one under Configuration > AI.")
                    : msg.getOrDefault(locale, "srv.ai.failed", "The AI provider did not return a usable answer. Please try again later or check the AI configuration."));
        } catch (IOException e) {
            fail(job, "UNREADABLE", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[import] job {} failed: {}", job.id, e.toString());
            fail(job, "ERROR", msg.getOrDefault(locale, "srv.assessment.import.error", "The document could not be analysed. Please try again."));
        } finally {
            if (job.finished == null) job.finished = Instant.now();
            LocaleContextHolder.resetLocaleContext();
        }
    }

    private void fail(Job job, String code, String message) {
        job.errorCode = code;
        job.errorMessage = message;
        job.state = State.FAILED;
    }

    private void purgeExpired() {
        Instant limit = Instant.now().minus(Duration.ofMinutes(settings.jobTtlMinutes()));
        jobs.values().removeIf(job -> job.isFinished() ? job.finished != null && job.finished.isBefore(limit) : job.created.isBefore(limit.minus(Duration.ofHours(6))));
    }
}
