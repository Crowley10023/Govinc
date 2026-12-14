package com.govinc.process;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.entity.GeneralConfig;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessRunRetentionJob;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.ProcessStepRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.service.GeneralConfigService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CR-006 PE-20 / PE-23 / PE-24 / PE-30: persistence of definitions, versions and run logs, the retention job,
 * the table list the generic database backup dumps, and the persisted kill switch.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr006_process;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessPersistenceTest {

    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionVersionRepository versions;
    @Autowired private ProcessRunRepository runs;
    @Autowired private ProcessStepRunRepository steps;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private ProcessRunRetentionJob retentionJob;
    @Autowired private ProcessFeatureService feature;
    @Autowired private GeneralConfigService generalConfigService;
    @Autowired private DataSource dataSource;

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(s -> work.get());
    }

    private ProcessDefinition newDefinition(String name, ProcessType type) {
        ProcessDefinition definition = new ProcessDefinition();
        definition.setName(name);
        definition.setType(type);
        definition.setCreatedAt(LocalDateTime.now());
        return definitions.save(definition);
    }

    private ProcessDefinitionVersion newVersion(ProcessDefinition definition, int number) {
        ProcessDefinitionVersion version = new ProcessDefinitionVersion();
        version.setDefinition(definition);
        version.setVersionNumber(number);
        version.setGraph("{\"schemaVersion\":1,\"nodes\":[],\"edges\":[]}", 1);
        return versions.save(version);
    }

    // ---------------------------------------------------------------- definitions and versions

    @Test
    void definitionKeepsTypeStateAndAssignedCatalogs() {
        Long id = tx(() -> {
            SecurityCatalog catalog = new SecurityCatalog();
            catalog.setName("Persist Catalog");
            catalog = catalogs.save(catalog);
            ProcessDefinition definition = newDefinition("By catalog", ProcessType.SECURITY_CATALOG);
            definition.getCatalogs().add(catalog);
            return definitions.save(definition).getId();
        });
        tx(() -> {
            ProcessDefinition loaded = definitions.findById(id).orElseThrow();
            assertThat(loaded.getType()).isEqualTo(ProcessType.SECURITY_CATALOG);
            assertThat(loaded.getState()).isEqualTo(ProcessState.DRAFT);
            assertThat(loaded.getCatalogs()).extracting(SecurityCatalog::getName).containsExactly("Persist Catalog");
            return null;
        });
    }

    @Test
    void nameIsUniquePerTypeOnly() {
        tx(() -> newDefinition("Same name", ProcessType.GENERAL));
        tx(() -> newDefinition("Same name", ProcessType.SECURITY_CATALOG));
        assertThatThrownBy(() -> tx(() -> {
            newDefinition("Same name", ProcessType.GENERAL);
            definitions.flush();
            return null;
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, "SAME NAME")).isPresent();
    }

    @Test
    void publishedVersionsAreImmutableAndNumbersAreUniquePerDefinition() {
        ProcessDefinition definition = tx(() -> newDefinition("Versioned", ProcessType.GENERAL));
        Long versionId = tx(() -> newVersion(definition, 1).getId());

        tx(() -> {
            ProcessDefinitionVersion version = versions.findById(versionId).orElseThrow();
            assertThat(version.isEditable()).isTrue();
            version.setGraph("{\"schemaVersion\":1,\"nodes\":[],\"edges\":[],\"edited\":true}", 1);
            version.setState(ProcessState.ACTIVE);
            versions.save(version);
            return null;
        });
        tx(() -> {
            ProcessDefinitionVersion version = versions.findById(versionId).orElseThrow();
            assertThat(version.isEditable()).isFalse();
            assertThatThrownBy(() -> version.setGraph("{}", 1)).isInstanceOf(IllegalStateException.class);
            assertThat(version.getGraphJson()).contains("edited");
            assertThat(versions.findFirstByDefinitionIdAndStateOrderByVersionNumberDesc(definition.getId(), ProcessState.ACTIVE)).isPresent();
            return null;
        });
        assertThatThrownBy(() -> tx(() -> {
            newVersion(definition, 1);
            versions.flush();
            return null;
        })).isInstanceOf(DataIntegrityViolationException.class);
        tx(() -> newVersion(definition, 2));
        assertThat(versions.findByDefinitionIdOrderByVersionNumberDesc(definition.getId()))
                .extracting(ProcessDefinitionVersion::getVersionNumber).containsExactly(2, 1);
    }

    // ---------------------------------------------------------------- runs

    private ProcessRun newRun(ProcessDefinition definition, ProcessDefinitionVersion version, String eventId, LocalDateTime startedAt) {
        ProcessRun run = new ProcessRun();
        run.setDefinition(definition);
        run.setVersion(version);
        run.setEventId(eventId);
        run.setTriggerEvent("ASSESSMENT_STATUS_CHANGED");
        run.setTriggerEntityType("ASSESSMENT");
        run.setTriggerEntityId(1L);
        run.setStartedAt(startedAt);
        run.setStatus(RunStatus.SUCCEEDED);
        return runs.save(run);
    }

    private ProcessStepRun newStep(ProcessRun run, int sequence) {
        ProcessStepRun step = new ProcessStepRun();
        step.setRun(run);
        step.setSequence(sequence);
        step.setNodeId("a" + sequence);
        step.setNodeKind("ACTION");
        step.setStatus(RunStatus.SUCCEEDED);
        step.setAiRationale("because");
        return steps.save(step);
    }

    @Test
    void oneRunPerVersionAndEvent() {
        ProcessDefinition definition = tx(() -> newDefinition("Idempotent", ProcessType.GENERAL));
        ProcessDefinitionVersion version = tx(() -> newVersion(definition, 1));
        tx(() -> newRun(definition, version, "event-1", LocalDateTime.now()));
        assertThat(runs.existsByVersionIdAndEventId(version.getId(), "event-1")).isTrue();
        assertThat(runs.existsByVersionIdAndEventId(version.getId(), "event-2")).isFalse();
        assertThatThrownBy(() -> tx(() -> {
            newRun(definition, version, "event-1", LocalDateTime.now());
            runs.flush();
            return null;
        })).isInstanceOf(DataIntegrityViolationException.class);
        // the same event may start the other version of the process
        ProcessDefinitionVersion second = tx(() -> newVersion(definition, 2));
        tx(() -> newRun(definition, second, "event-1", LocalDateTime.now()));
    }

    @Test
    void retentionJobDeletesRunsAndStepsOlderThanTheConfiguredDays() {
        ProcessDefinition definition = tx(() -> newDefinition("Retention", ProcessType.GENERAL));
        ProcessDefinitionVersion version = tx(() -> newVersion(definition, 1));
        LocalDateTime now = LocalDateTime.now();
        Long oldRun = tx(() -> {
            ProcessRun run = newRun(definition, version, "old", now.minusDays(181));
            newStep(run, 1);
            newStep(run, 2);
            return run.getId();
        });
        Long borderRun = tx(() -> newRun(definition, version, "border", now.minusDays(179)).getId());
        Long freshRun = tx(() -> {
            ProcessRun run = newRun(definition, version, "fresh", now);
            newStep(run, 1);
            return run.getId();
        });
        long stepsBefore = steps.count();

        int deleted = retentionJob.deleteExpiredRuns();

        assertThat(deleted).isGreaterThanOrEqualTo(1);
        assertThat(runs.findById(oldRun)).isEmpty();
        assertThat(steps.findByRunIdOrderBySequenceAsc(oldRun)).isEmpty();
        assertThat(steps.count()).isEqualTo(stepsBefore - 2);
        assertThat(runs.findById(borderRun)).isPresent();
        assertThat(runs.findById(freshRun)).isPresent();
        assertThat(steps.findByRunIdOrderBySequenceAsc(freshRun)).hasSize(1);
    }

    @Test
    void theScheduledEntryPointRunsInItsOwnTransaction() {
        // the scheduler calls this method (through the proxy); the bulk deletes need a transaction
        retentionJob.scheduledCleanup();
    }

    @Test
    void retentionDaysAreConfigurable() {
        Instant fixed = Instant.parse("2030-01-31T12:00:00Z");
        ReflectionTestUtils.setField(retentionJob, "retentionDays", 10);
        ReflectionTestUtils.setField(retentionJob, "clock", Clock.fixed(fixed, ZoneId.systemDefault()));
        try {
            ProcessDefinition definition = tx(() -> newDefinition("Retention 10", ProcessType.GENERAL));
            ProcessDefinitionVersion version = tx(() -> newVersion(definition, 1));
            LocalDateTime base = LocalDateTime.ofInstant(fixed, ZoneId.systemDefault());
            Long old = tx(() -> newRun(definition, version, "r-old", base.minusDays(11)).getId());
            Long recent = tx(() -> newRun(definition, version, "r-recent", base.minusDays(9)).getId());
            retentionJob.deleteExpiredRuns();
            assertThat(runs.findById(old)).isEmpty();
            assertThat(runs.findById(recent)).isPresent();
        } finally {
            ReflectionTestUtils.setField(retentionJob, "retentionDays", 180);
            ReflectionTestUtils.setField(retentionJob, "clock", Clock.systemDefaultZone());
        }
    }

    // ---------------------------------------------------------------- backup / restore (PE-24)

    @Test
    void newTablesAreVisibleToTheGenericBackupTableEnumeration() throws Exception {
        Set<String> tables = new HashSet<>();
        try (Connection connection = dataSource.getConnection();
             ResultSet rs = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[] {"TABLE"})) {
            while (rs.next()) {
                tables.add(rs.getString("TABLE_NAME").toLowerCase());
            }
        }
        // DatabaseMigrationService.writeFullDumpUsingJdbc dumps every table returned by this metadata query
        assertThat(tables).contains("process_definitions", "process_definition_versions", "process_definition_catalog",
                "process_runs", "process_step_runs");
    }

    // ---------------------------------------------------------------- feature switch and kill switch (PE-30)

    @Test
    void featureIsOnByDefaultAndTheKillSwitchIsPersisted() {
        assertThat(feature.isEnabled()).isTrue();
        assertThat(feature.isAcceptingRuns()).isTrue();
        assertThat(feature.isKillSwitchOn()).isFalse();
        feature.setKillSwitch(true);
        try {
            GeneralConfig config = generalConfigService.getOrCreate();
            assertThat(config.isProcessKillSwitch()).isTrue();
            assertThat(feature.isKillSwitchOn()).isTrue();
            assertThat(feature.isAcceptingRuns()).isFalse();
        } finally {
            feature.setKillSwitch(false);
        }
        assertThat(generalConfigService.getOrCreate().isProcessKillSwitch()).isFalse();
    }

    @Test
    void killSwitchStopsNewRunsWhenTheFeatureIsOn() {
        ProcessFeatureService enabled = new ProcessFeatureService();
        ReflectionTestUtils.setField(enabled, "enabled", true);
        ReflectionTestUtils.setField(enabled, "generalConfigService", generalConfigService);
        ReflectionTestUtils.setField(enabled, "generalConfigRepository", ReflectionTestUtils.getField(feature, "generalConfigRepository"));
        assertThat(enabled.isAcceptingRuns()).isTrue();
        enabled.setKillSwitch(true);
        try {
            assertThat(enabled.isKillSwitchOn()).isTrue();
            assertThat(enabled.isAcceptingRuns()).isFalse();
            assertThat(enabled.isEnabled()).isTrue();
        } finally {
            enabled.setKillSwitch(false);
        }
        assertThat(enabled.isAcceptingRuns()).isTrue();
    }
}
