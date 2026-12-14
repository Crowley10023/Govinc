package com.govinc.assessment.docimport;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Settings of the multi-source update (CR-008 point 1) next to {@link ImportSettings}: how many documents a run may take,
 * the compile stage, the comment rewrite checks and the limits of "Check internet" ({@code app.ai.import.*}).
 */
@Component
public class SourceUpdateSettings {

    private final int maxFiles;
    private final int maxTotalMb;
    private final int compileBatchSize;
    private final double minCommentRatio;
    private final int webBatchSize;
    private final int webSearchesPerCall;
    private final int webMaxSearchesPerRun;
    private final int webMaxSearchesPerDay;

    public SourceUpdateSettings(
            @Value("${app.ai.import.max-files:10}") int maxFiles,
            @Value("${app.ai.import.max-total-mb:100}") int maxTotalMb,
            @Value("${app.ai.import.compile-batch-size:6}") int compileBatchSize,
            @Value("${app.ai.import.min-comment-ratio:0.5}") double minCommentRatio,
            @Value("${app.ai.import.web.batch-size:4}") int webBatchSize,
            @Value("${app.ai.import.web.searches-per-call:4}") int webSearchesPerCall,
            @Value("${app.ai.import.web.max-searches-per-run:40}") int webMaxSearchesPerRun,
            @Value("${app.ai.import.web.max-searches-per-day:300}") int webMaxSearchesPerDay) {
        this.maxFiles = Math.max(1, maxFiles);
        this.maxTotalMb = Math.max(1, maxTotalMb);
        this.compileBatchSize = Math.max(1, compileBatchSize);
        this.minCommentRatio = Math.max(0.0, Math.min(minCommentRatio, 1.0));
        this.webBatchSize = Math.max(1, webBatchSize);
        this.webSearchesPerCall = Math.max(1, webSearchesPerCall);
        this.webMaxSearchesPerRun = Math.max(1, webMaxSearchesPerRun);
        this.webMaxSearchesPerDay = Math.max(1, webMaxSearchesPerDay);
    }

    /** Defaults, for tests and programmatic use. */
    public static SourceUpdateSettings defaults() {
        return new SourceUpdateSettings(10, 100, 6, 0.5, 4, 4, 40, 300);
    }

    public SourceUpdateSettings withWebLimits(int searchesPerCall, int maxPerRun, int maxPerDay) {
        return new SourceUpdateSettings(maxFiles, maxTotalMb, compileBatchSize, minCommentRatio, webBatchSize,
                searchesPerCall, maxPerRun, maxPerDay);
    }

    public SourceUpdateSettings withCompileBatchSize(int size) {
        return new SourceUpdateSettings(maxFiles, maxTotalMb, size, minCommentRatio, webBatchSize,
                webSearchesPerCall, webMaxSearchesPerRun, webMaxSearchesPerDay);
    }

    /** Maximum number of files in one document run. */
    public int maxFiles() { return maxFiles; }
    /** Maximum total size of the files of one run in MB. */
    public long maxTotalBytes() { return maxTotalMb * 1024L * 1024L; }
    public int compileBatchSize() { return compileBatchSize; }
    /** A rewritten comment shorter than this fraction of the current one needs an explanation (default 0.5). */
    public double minCommentRatio() { return minCommentRatio; }
    public int webBatchSize() { return webBatchSize; }
    public int webSearchesPerCall() { return webSearchesPerCall; }
    public int webMaxSearchesPerRun() { return webMaxSearchesPerRun; }
    public int webMaxSearchesPerDay() { return webMaxSearchesPerDay; }
}
