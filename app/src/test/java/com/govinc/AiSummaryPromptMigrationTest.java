package com.govinc;

import com.govinc.catalog.AiSummaryPromptMigration;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.entity.GeneralConfig;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CR-007 C7-42: the one-time copy of the former global AI summary prompt to the security catalogs. The legacy column
 * {@code openai_configuration.summary_prompt} is no longer edited but stays in the schema, so rows of old backups (which
 * contain the column) still fit.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_prompt_migration;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiSummaryPromptMigrationTest {

    @Autowired private AiSummaryPromptMigration migration;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private GeneralConfigService generalConfigService;
    @Autowired private GeneralConfigRepository generalConfigRepository;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM openai_configuration");
        catalogs.deleteAll();
        GeneralConfig config = generalConfigService.getOrCreate();
        config.setSummaryPromptMigrated(false);
        generalConfigRepository.save(config);
    }

    private Long catalog(String name, String prompt) {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName(name);
        catalog.setAiSummaryPrompt(prompt);
        return catalogs.save(catalog).getId();
    }

    private String promptOf(Long id) {
        return catalogs.findById(id).orElseThrow().getAiSummaryPrompt();
    }

    private boolean migrated() {
        return generalConfigService.getOrCreate().isSummaryPromptMigrated();
    }

    @Test
    void theGlobalPromptIsCopiedOnlyToCatalogsWithoutAnOwnPromptAndOnlyOnce() {
        jdbc.update("INSERT INTO openai_configuration (summary_prompt) VALUES ('  Global board prompt  ')");
        Long none = catalog("M-none", null);
        Long blank = catalog("M-blank", "  ");
        Long own = catalog("M-own", "Own prompt");

        assertThat(migration.migrateIfNeeded()).isEqualTo(2);

        assertThat(promptOf(none)).isEqualTo("Global board prompt");
        assertThat(promptOf(blank)).isEqualTo("Global board prompt");
        assertThat(promptOf(own)).isEqualTo("Own prompt");
        assertThat(migrated()).isTrue();

        // an administrator clears a catalog prompt afterwards; a later start must not bring the old text back
        SecurityCatalog cleared = catalogs.findById(none).orElseThrow();
        cleared.setAiSummaryPrompt(null);
        catalogs.save(cleared);
        assertThat(migration.migrateIfNeeded()).isZero();
        assertThat(promptOf(none)).isNull();
    }

    @Test
    void withoutAGlobalPromptNothingIsCopiedButTheMarkerIsSet() {
        jdbc.update("INSERT INTO openai_configuration (summary_prompt) VALUES ('   ')");
        Long catalog = catalog("M-empty", null);

        assertThat(migration.migrateIfNeeded()).isZero();

        assertThat(promptOf(catalog)).isNull();
        assertThat(migrated()).isTrue();
    }

    @Test
    void withoutAnyAiConfigurationNothingHappensButTheMarkerIsSet() {
        Long catalog = catalog("M-noconfig", null);

        assertThat(migration.migrateIfNeeded()).isZero();

        assertThat(promptOf(catalog)).isNull();
        assertThat(migrated()).isTrue();
    }

    @Test
    void aRowOfAnOldBackupStillFitsTheSchemaAndIsMigrated() {
        // as written by an old dump (columns in table order): INSERT INTO `openai_configuration` VALUES (active_provider_id, id, summary_prompt)
        jdbc.update("INSERT INTO openai_configuration VALUES (NULL, 7, 'Prompt from an old backup')");
        Long catalog = catalog("M-old-backup", null);

        assertThat(migration.migrateIfNeeded()).isEqualTo(1);

        assertThat(promptOf(catalog)).isEqualTo("Prompt from an old backup");
    }
}
