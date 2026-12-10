package com.govinc.process.definition;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;

/** CR-007 D7: on start, ACTIVE process definitions with the removed MANUAL trigger are set INACTIVE and logged. */
@Component
public class ManualTriggerRetirement {

    private static final Logger logger = LoggerFactory.getLogger(ManualTriggerRetirement.class);

    @Autowired
    private ProcessDefinitionService service;

    @EventListener(ApplicationReadyEvent.class)
    public void retire() {
        try {
            List<String> names = service.deactivateManualTriggerDefinitions();
            if (!names.isEmpty()) {
                logger.warn("{} process definition(s) with the removed manual trigger were set INACTIVE: {}", names.size(), names);
            }
        } catch (RuntimeException e) {
            logger.warn("Deactivation of process definitions with a manual trigger failed: {}", e.toString());
        }
    }
}
