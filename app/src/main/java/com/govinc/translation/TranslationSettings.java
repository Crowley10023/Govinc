package com.govinc.translation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Tuning of the content translation ({@code app.translation.*}); every value is bounded so a mistyped property cannot
 * produce an unbounded job or call.
 */
@Component
public class TranslationSettings {

    private final boolean enabled;
    private final int batchMaxItems;
    private final int batchMaxChars;
    private final int jobMaxItems;
    private final int jobTtlMinutes;
    private final int queueMaxPending;
    private final int queueTickSeconds;
    private final int failedRetryMinutes;
    private final int backoffSeconds;
    private final int debounceSeconds;
    private final int importSnippetTtlDays;
    private final boolean autostart;

    public TranslationSettings(
            @Value("${app.translation.enabled:true}") boolean enabled,
            @Value("${app.translation.batch-max-items:15}") int batchMaxItems,
            @Value("${app.translation.batch-max-chars:6000}") int batchMaxChars,
            @Value("${app.translation.job.max-items:20000}") int jobMaxItems,
            @Value("${app.translation.job.ttl-minutes:240}") int jobTtlMinutes,
            @Value("${app.translation.queue.max-pending:2000}") int queueMaxPending,
            @Value("${app.translation.queue.tick-seconds:3}") int queueTickSeconds,
            @Value("${app.translation.failed-retry-minutes:60}") int failedRetryMinutes,
            @Value("${app.translation.backoff-seconds:300}") int backoffSeconds,
            @Value("${app.translation.debounce-seconds:20}") int debounceSeconds,
            @Value("${app.translation.import-snippet-ttl-days:30}") int importSnippetTtlDays,
            @Value("${app.translation.queue.autostart:true}") boolean autostart) {
        this.enabled = enabled;
        this.batchMaxItems = Math.max(1, Math.min(batchMaxItems, 100));
        this.batchMaxChars = Math.max(500, batchMaxChars);
        this.jobMaxItems = Math.max(10, jobMaxItems);
        this.jobTtlMinutes = Math.max(5, jobTtlMinutes);
        this.queueMaxPending = Math.max(10, queueMaxPending);
        this.queueTickSeconds = Math.max(1, queueTickSeconds);
        this.failedRetryMinutes = Math.max(1, failedRetryMinutes);
        this.backoffSeconds = Math.max(1, backoffSeconds);
        this.debounceSeconds = Math.max(0, debounceSeconds);
        this.importSnippetTtlDays = Math.max(1, importSnippetTtlDays);
        this.autostart = autostart;
    }

    /** False switches the automatic translation (lazy fallback, enabled languages, change detection) off; manager actions still work. */
    public boolean enabled() { return enabled; }
    /** Texts per AI call. */
    public int batchMaxItems() { return batchMaxItems; }
    /** Characters of source text per AI call (a single longer text is sent alone). */
    public int batchMaxChars() { return batchMaxChars; }
    /** Texts a single "Add language" job may translate. */
    public int jobMaxItems() { return jobMaxItems; }
    public int jobTtlMinutes() { return jobTtlMinutes; }
    public int queueMaxPending() { return queueMaxPending; }
    public int queueTickSeconds() { return queueTickSeconds; }
    /** A failed translation is not requested again by the lazy fallback before this time has passed. */
    public int failedRetryMinutes() { return failedRetryMinutes; }
    /** Pause of the background queue after the AI provider was unavailable. */
    public int backoffSeconds() { return backoffSeconds; }
    /** Wait before the content of a changed catalog is checked for missing translations. */
    public int debounceSeconds() { return debounceSeconds; }
    public int importSnippetTtlDays() { return importSnippetTtlDays; }
    public boolean autostart() { return autostart; }
}
