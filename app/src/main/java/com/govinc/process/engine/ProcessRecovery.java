package com.govinc.process.engine;

import com.govinc.process.ProcessFeatureService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** S11: runs that were executing when the application stopped are marked ABORTED on start, never re-executed. */
@Component
public class ProcessRecovery {

    private static final Logger logger = LoggerFactory.getLogger(ProcessRecovery.class);

    @Autowired
    private ProcessFeatureService feature;
    @Autowired
    private ProcessEngine engine;

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedRuns() {
        if (!feature.isEnabled()) {
            return;
        }
        try {
            int aborted = engine.abortInterruptedRuns();
            if (aborted > 0) {
                logger.warn("{} process run(s) were interrupted by the restart and marked ABORTED", aborted);
            }
        } catch (RuntimeException e) {
            logger.warn("Process run recovery failed: {}", e.toString());
        }
    }
}
