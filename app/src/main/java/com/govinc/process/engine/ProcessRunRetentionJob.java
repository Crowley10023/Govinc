package com.govinc.process.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/** Deletes process runs (and their steps) older than {@code app.process.run-retention-days} (default 180). */
@Component
public class ProcessRunRetentionJob {

    private static final Logger logger = LoggerFactory.getLogger(ProcessRunRetentionJob.class);

    @Autowired
    private ProcessRunRepository runRepository;

    @Value("${app.process.run-retention-days:180}")
    private int retentionDays;

    private Clock clock = Clock.systemDefaultZone();

    /** Runs every night, independent of the feature switch so old data never lingers after the feature was turned off. */
    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    public void scheduledCleanup() {
        int deleted = deleteExpiredRuns();
        logger.info("Process run retention: {} run(s) older than {} days deleted", deleted, retentionDays);
    }

    @Transactional
    public int deleteExpiredRuns() {
        LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(Math.max(1, retentionDays));
        runRepository.deleteStepsOlderThan(cutoff);
        return runRepository.deleteRunsOlderThan(cutoff);
    }
}
