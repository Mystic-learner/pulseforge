package com.pulseforge.service;

import com.pulseforge.model.RunStatus;
import com.pulseforge.repository.RunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class StartupRecovery implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(StartupRecovery.class);
    private static final String INTERRUPTED_REASON = "Interrupted: server restarted during run";

    private final RunRepository runs;

    public StartupRecovery(RunRepository runs) {
        this.runs = runs;
    }

    @Override
    public void run(ApplicationArguments args) {
        int recovered = runs.failOrphanedRuns(INTERRUPTED_REASON);
        if (recovered > 0) {
            log.warn("Recovered {} orphaned RUNNING run(s) → FAILED on startup", recovered);
        }
    }
}
