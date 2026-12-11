package com.govinc;

import com.govinc.entity.DatabaseConfig;
import com.govinc.repository.DatabaseConfigRepository;
import com.govinc.service.DatabaseMigrationService;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Schema step 1.6 (CR-008): {@code spring.jpa.hibernate.ddl-auto=update} never widens an existing column, so the comment
 * column of installations created before CR-008 is widened by this migration (VARCHAR(10000), MariaDB).
 */
class CommentColumnMigrationTest {

    private JdbcTemplate jdbc;
    private DatabaseConfigRepository configs;
    private DatabaseMigrationService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        configs = mock(DatabaseConfigRepository.class);
        DatabaseConfig config = new DatabaseConfig();
        config.setVersionKey("schema_version");
        config.setCurrentVersion("1.5");
        when(configs.findByVersionKey("schema_version")).thenReturn(Optional.of(config));
        when(configs.save(org.mockito.ArgumentMatchers.any(DatabaseConfig.class))).thenAnswer(i -> i.getArgument(0));
        service = new DatabaseMigrationService(configs, jdbc, mock(DataSource.class), mock(EntityManagerFactory.class));
    }

    @Test
    void anExistingVarchar4096ColumnIsWidenedAndTheSchemaVersionAdvances() throws Exception {
        when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "varchar", "CHARACTER_MAXIMUM_LENGTH", 4096L)));

        service.migrateTo_1_6();

        verify(jdbc).execute("ALTER TABLE assessment_control_answer MODIFY COLUMN `comment` VARCHAR(10000) NULL");
        assertThat(service.getCurrentVersion()).isEqualTo("1.6");
    }

    @Test
    void aColumnThatIsWideEnoughOrATextColumnIsLeftAlone() throws Exception {
        when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "varchar", "CHARACTER_MAXIMUM_LENGTH", 10000L)));
        service.migrateTo_1_6();
        when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "text", "CHARACTER_MAXIMUM_LENGTH", 65535L)));
        service.migrateTo_1_6();

        verify(jdbc, never()).execute(org.mockito.ArgumentMatchers.startsWith("ALTER TABLE"));
    }

    @Test
    void anEnumMacroStepTypeColumnIsConvertedToVarchar() throws Exception {
        when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "enum")));

        service.migrateTo_1_7();

        verify(jdbc).execute("ALTER TABLE macro_steps MODIFY COLUMN `type` VARCHAR(32) NOT NULL");
        assertThat(service.getCurrentVersion()).isEqualTo("1.7");
    }

    @Test
    void aVarcharMacroStepTypeColumnIsLeftAlone() throws Exception {
        when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "varchar")));

        service.migrateTo_1_7();

        verify(jdbc, never()).execute(org.mockito.ArgumentMatchers.startsWith("ALTER TABLE"));
    }

    @Test
    void theStepIsPartOfTheMigrationPath() {
        assertThat(service.getAvailableMigrations()).anySatisfy(m -> {
            assertThat(m.get("fromVersion")).isEqualTo("1.5");
            assertThat(m.get("toVersion")).isEqualTo("1.6");
            assertThat(m.get("available")).isEqualTo(true);
        });
    }

    @Test
    void upgradingFrom15To17RunsBothStepsInOrder() throws Exception {
        when(jdbc.queryForList(contains("assessment_control_answer")))
                .thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "varchar", "CHARACTER_MAXIMUM_LENGTH", 4096L)));
        when(jdbc.queryForList(contains("macro_steps")))
                .thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "enum")));

        service.executeMigration("1.7");

        var ordered = inOrder(jdbc);
        ordered.verify(jdbc).execute("ALTER TABLE assessment_control_answer MODIFY COLUMN `comment` VARCHAR(10000) NULL");
        ordered.verify(jdbc).execute("ALTER TABLE macro_steps MODIFY COLUMN `type` VARCHAR(32) NOT NULL");
        assertThat(service.getCurrentVersion()).isEqualTo("1.7");
    }

    @Test
    void aFailedFirstStepDoesNotRunTheSecondStepOrAdvanceTheVersion() {
        when(jdbc.queryForList(contains("assessment_control_answer")))
                .thenReturn(List.of(Map.<String, Object>of("DATA_TYPE", "varchar", "CHARACTER_MAXIMUM_LENGTH", 4096L)));
        doThrow(new IllegalStateException("ALTER failed")).when(jdbc)
                .execute("ALTER TABLE assessment_control_answer MODIFY COLUMN `comment` VARCHAR(10000) NULL");

        assertThatThrownBy(() -> service.executeMigration("1.7"))
                .hasMessageContaining("Migration to 1.6 failed");

        verify(jdbc, never()).queryForList(contains("macro_steps"));
        assertThat(service.getCurrentVersion()).isEqualTo("1.5");
    }
}
