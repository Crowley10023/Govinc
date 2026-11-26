package com.govinc.assessment.docimport;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Tuning of the AI document import ({@code app.ai.import.*}). The defaults suit models with a large context window;
 * for small local models lower {@code context-chars} (the document text sent with one batch of controls).
 */
@Component
public class ImportSettings {

    private final int contextChars;
    private final int chunkChars;
    private final int overlapChars;
    private final int batchSize;
    private final int retryBatchSize;
    private final int parallelism;
    private final double highConfidence;
    private final double lowConfidence;
    private final int maxDocumentChars;
    private final int maxCommentChars;
    private final int maxControlDetailChars;
    private final int jobTtlMinutes;
    private final boolean outline;

    public ImportSettings(
            @Value("${app.ai.import.context-chars:48000}") int contextChars,
            @Value("${app.ai.import.chunk-chars:4000}") int chunkChars,
            @Value("${app.ai.import.chunk-overlap-chars:400}") int overlapChars,
            @Value("${app.ai.import.batch-size:8}") int batchSize,
            @Value("${app.ai.import.retry-batch-size:3}") int retryBatchSize,
            @Value("${app.ai.import.parallelism:3}") int parallelism,
            @Value("${app.ai.import.confidence.high:0.6}") double highConfidence,
            @Value("${app.ai.import.confidence.low:0.3}") double lowConfidence,
            @Value("${app.ai.import.max-document-chars:3000000}") int maxDocumentChars,
            @Value("${app.ai.import.max-comment-chars:400}") int maxCommentChars,
            @Value("${app.ai.import.max-control-detail-chars:800}") int maxControlDetailChars,
            @Value("${app.ai.import.job-ttl-minutes:120}") int jobTtlMinutes,
            @Value("${app.ai.import.outline:true}") boolean outline) {
        this.contextChars = Math.max(2_000, contextChars);
        this.chunkChars = Math.max(500, Math.min(chunkChars, this.contextChars / 2));
        this.overlapChars = Math.max(0, Math.min(overlapChars, this.chunkChars / 2));
        this.batchSize = Math.max(1, batchSize);
        this.retryBatchSize = Math.max(1, Math.min(retryBatchSize, this.batchSize));
        this.parallelism = Math.max(1, parallelism);
        this.lowConfidence = Math.max(0.0, Math.min(lowConfidence, 1.0));
        this.highConfidence = Math.max(this.lowConfidence, Math.min(highConfidence, 1.0));
        this.maxDocumentChars = Math.max(10_000, maxDocumentChars);
        this.maxCommentChars = Math.max(50, maxCommentChars);
        this.maxControlDetailChars = Math.max(100, maxControlDetailChars);
        this.jobTtlMinutes = Math.max(1, jobTtlMinutes);
        this.outline = outline;
    }

    /** Defaults, for tests and programmatic use. */
    public static ImportSettings defaults() {
        return new ImportSettings(48_000, 4_000, 400, 8, 3, 3, 0.6, 0.3, 3_000_000, 400, 800, 120, true);
    }

    public ImportSettings withContext(int contextChars, int chunkChars, int overlapChars) {
        return new ImportSettings(contextChars, chunkChars, overlapChars, batchSize, retryBatchSize, parallelism,
                highConfidence, lowConfidence, maxDocumentChars, maxCommentChars, maxControlDetailChars, jobTtlMinutes, outline);
    }

    public int contextChars() { return contextChars; }
    public int chunkChars() { return chunkChars; }
    public int overlapChars() { return overlapChars; }
    public int batchSize() { return batchSize; }
    public int retryBatchSize() { return retryBatchSize; }
    public int parallelism() { return parallelism; }
    public double highConfidence() { return highConfidence; }
    public double lowConfidence() { return lowConfidence; }
    public int maxDocumentChars() { return maxDocumentChars; }
    public int maxCommentChars() { return maxCommentChars; }
    public int maxControlDetailChars() { return maxControlDetailChars; }
    public int jobTtlMinutes() { return jobTtlMinutes; }
    public boolean outline() { return outline; }
}
