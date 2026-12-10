package com.govinc.process;

import com.govinc.entity.GeneralConfig;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * CR-006 S1: the global feature switch ({@code app.process.enabled}, default true) and the runtime kill switch.
 * With the feature off no listener, scheduler job or page does any work; with the kill switch on, no new run starts.
 */
@Service
public class ProcessFeatureService {

    @Value("${app.process.enabled:true}")
    private boolean enabled;

    @Autowired
    private GeneralConfigService generalConfigService;

    @Autowired
    private GeneralConfigRepository generalConfigRepository;

    /** Feature configured on: the menu entry and the pages are available. */
    public boolean isEnabled() {
        return enabled;
    }

    /** The kill switch is on; always false (without a database access) while the feature is off. */
    public boolean isKillSwitchOn() {
        return enabled && generalConfigService.getOrCreate().isProcessKillSwitch();
    }

    /** True only when events may start new runs: feature on and kill switch off. */
    public boolean isAcceptingRuns() {
        return enabled && !generalConfigService.getOrCreate().isProcessKillSwitch();
    }

    public void setKillSwitch(boolean on) {
        GeneralConfig config = generalConfigService.getOrCreate();
        config.setProcessKillSwitch(on);
        generalConfigRepository.save(config);
    }
}
