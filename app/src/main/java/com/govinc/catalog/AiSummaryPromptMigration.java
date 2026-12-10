package com.govinc.catalog;

import com.govinc.entity.GeneralConfig;
import com.govinc.entity.OpenAIConfiguration;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.repository.OpenAIConfigurationRepository;
import com.govinc.service.GeneralConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * CR-007 point 3: the global AI summary prompt ({@code openai_configuration.summary_prompt}) is no longer edited or
 * used; the prompt is configured per security catalog. Once per installation (marker in {@link GeneralConfig}) a
 * non-empty global prompt is copied to every catalog without an own prompt, so existing PDF summaries keep working.
 * The column stays in the schema (and in old backups, which still restore). The prompt text is never logged, only the
 * number of catalogs.
 */
@Component
public class AiSummaryPromptMigration {

    private static final Logger logger = LoggerFactory.getLogger(AiSummaryPromptMigration.class);

    @Autowired
    private OpenAIConfigurationRepository openAIConfigurationRepository;
    @Autowired
    private SecurityCatalogRepository catalogRepository;
    @Autowired
    private GeneralConfigService generalConfigService;
    @Autowired
    private GeneralConfigRepository generalConfigRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @EventListener(ApplicationReadyEvent.class)
    public void migrateOnStartup() {
        try {
            migrateIfNeeded();
        } catch (RuntimeException e) {
            logger.warn("The global AI summary prompt could not be copied to the security catalogs: {}", e.toString());
        }
    }

    /** @return the number of catalogs that received the former global prompt (0 when nothing was done) */
    public int migrateIfNeeded() {
        Integer copied = new TransactionTemplate(transactionManager).execute(status -> migrate());
        return copied == null ? 0 : copied;
    }

    private int migrate() {
        GeneralConfig config = generalConfigService.getOrCreate();
        if (config.isSummaryPromptMigrated()) {
            return 0;
        }
        int copied = 0;
        String globalPrompt = openAIConfigurationRepository.findAll().stream()
                .map(OpenAIConfiguration::getLegacySummaryPrompt)
                .filter(p -> p != null && !p.isBlank())
                .findFirst().orElse(null);
        if (globalPrompt != null) {
            String prompt = globalPrompt.strip();
            if (prompt.length() > AiSummaryPrompts.MAX_LENGTH) {
                prompt = prompt.substring(0, AiSummaryPrompts.MAX_LENGTH);
            }
            for (SecurityCatalog catalog : catalogRepository.findAll()) {
                if (catalog.getAiSummaryPrompt() == null || catalog.getAiSummaryPrompt().isBlank()) {
                    catalog.setAiSummaryPrompt(prompt);
                    catalogRepository.save(catalog);
                    copied++;
                }
            }
            logger.info("The former global AI summary prompt was copied to {} security catalog(s)", copied);
        }
        config.setSummaryPromptMigrated(true);
        generalConfigRepository.save(config);
        return copied;
    }
}
