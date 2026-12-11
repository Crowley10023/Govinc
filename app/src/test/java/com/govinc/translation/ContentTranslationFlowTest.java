package com.govinc.translation;

import com.govinc.catalog.SecurityCapability;
import com.govinc.catalog.SecurityCapabilityRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.catalog.SecurityControlDomainRepository;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.util.OpenAIUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CR-008 point 5: the translation mechanism without the web layer: generation jobs, the stored translations and their
 * statuses, source change detection (STALE and re-translation), manual translations that are never overwritten, the lazy
 * fallback that never waits for the AI, the glossary, enabled languages and what is sent to the AI. The AI layer is a
 * recording fake ({@link RecordingAi}); the background worker is driven by hand ({@code app.translation.queue.autostart=false}).
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr008_translation_flow;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.translation.queue.autostart=false", "app.translation.batch-max-items=4"})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ContentTranslationFlowTest {

    @Autowired private ContentTranslationService service;
    @Autowired private ContentTranslationRepository rows;
    @Autowired private TranslationJobService jobs;
    @Autowired private TranslationQueue queue;
    @Autowired private ContentLanguages contentLanguages;
    @Autowired private ImportTranslationService importTranslation;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private SecurityControlDomainRepository domainRepository;
    @Autowired private SecurityCapabilityRepository capabilityRepository;
    @Autowired private MaturityAnswerRepository answerRepository;
    @Autowired private MaturityModelRepository modelRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockBean private OpenAIUtil openAIUtil;

    private final RecordingAi ai = new RecordingAi();
    private Long catalogId;
    private Long control1;
    private Long control2;
    private Long domainId;
    private Long answerId;
    private Long capabilityId;
    private static final TranslationJobService.Starter MANAGER = new TranslationJobService.Starter(1L, "Manager");

    @BeforeAll
    void setUp() {
        MaturityAnswer answer = new MaturityAnswer("Mostly implemented", "Most of it is in place");
        answer.setRating(75);
        answer = answerRepository.save(answer);
        MaturityAnswer none = new MaturityAnswer("Not implemented", "Nothing is in place");
        none = answerRepository.save(none);
        answerId = answer.getId();
        MaturityModel model = new MaturityModel();
        model.setName("Flow model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(answer, none)));
        model = modelRepository.save(model);
        SecurityControlDomain domain = domainRepository.save(new SecurityControlDomain("Access control", "Who may do what"));
        domainId = domain.getId();
        SecurityControl c1 = new SecurityControl("Password policy", "Passwords are long and unique. Use at least {0} characters.", "FL-1");
        c1.setSecurityControlDomain(domain);
        c1 = controlRepository.save(c1);
        SecurityControl c2 = new SecurityControl("Backup", "Backups are made and tested every month.", "FL-2");
        c2.setSecurityControlDomain(domain);
        c2 = controlRepository.save(c2);
        control1 = c1.getId();
        control2 = c2.getId();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Flow catalog");
        catalog.setDescription("A catalog used to test the translation of content");
        catalog.setHeadline("Please answer every control");
        catalog.setRevision("1.0");
        catalog.setSourceLanguage("en");
        catalog.setReportInstructions("REPORT-INSTRUCTION-XYZ");
        catalog.setAiSummaryPrompt("TOP-SECRET-SUMMARY-PROMPT");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(List.of(c1, c2)));
        catalog = catalogRepository.save(catalog);
        catalogId = catalog.getId();
        SecurityCapability capability = new SecurityCapability();
        capability.setName("Identity capability");
        capability.setDescription("Knows who is who");
        capability.setSecurityCatalog(catalog);
        capabilityId = capabilityRepository.save(capability).getId();
    }

    @BeforeEach
    void resetAi() {
        ai.reset();
        ai.install(openAIUtil);
        rows.deleteAll();
        catalogRepository.updateTranslationLanguages(catalogId, null);
        catalogRepository.updateTranslationGlossary(catalogId, null);
        contentLanguages.set(List.of());
        controlRepository.findById(control1).ifPresent(c -> {
            c.setName("Password policy");
            controlRepository.save(c);
        });
        queue.processNow();
        rows.deleteAll();
        ai.reset();
        ai.install(openAIUtil);
    }

    private TranslationJobService.Job runJob(String language, boolean force) throws InterruptedException {
        TranslationJobService.Job job = jobs.start(catalogId, language, MANAGER, force, true);
        await(job::isFinished, 15_000);
        return job;
    }

    private static void await(BooleanSupplier condition, long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(25);
        assertThat(condition.getAsBoolean()).as("condition reached within " + millis + " ms").isTrue();
    }

    private ContentLookup lookup(String language) {
        SecurityCatalog catalog = catalogRepository.findById(catalogId).orElseThrow();
        ContentLookup lookup = service.lookup(catalogId, catalog.getSourceLanguage(), catalog.translationLanguageList(), language);
        catalogRepositoryScope(lookup);
        return lookup;
    }

    private void catalogRepositoryScope(ContentLookup lookup) {
        lookup.prefetch(TranslationTypes.CONTROL, List.of(control1, control2));
        lookup.prefetch(TranslationTypes.DOMAIN, List.of(domainId));
        lookup.prefetch(TranslationTypes.MATURITY_ANSWER, List.of(answerId));
        lookup.prefetch(TranslationTypes.CATALOG, List.of(catalogId));
        lookup.prefetch(TranslationTypes.CAPABILITY, List.of(capabilityId));
    }

    @Test
    void aJobTranslatesAllCatalogContentAndTheLookupShowsIt() throws Exception {
        TranslationJobService.Estimate estimate = jobs.estimate(catalogId, "de", false);
        assertThat(estimate.texts()).as("catalog 3 + controls 4 + domain 2 + capability 2 + answers 4").isEqualTo(15);
        assertThat(estimate.characters()).isGreaterThan(200);
        assertThat(estimate.batches()).isEqualTo(4);
        assertThat(ai.calls.get()).as("an estimate sends nothing").isZero();

        TranslationJobService.Job job = runJob("de", false);

        assertThat(job.state).isEqualTo(TranslationJobService.State.DONE);
        assertThat(job.translated).isEqualTo(15);
        assertThat(job.failed).isZero();
        assertThat(job.percent()).isEqualTo(100);
        assertThat(catalogRepository.findById(catalogId).orElseThrow().translationLanguageList()).contains("de");
        ContentLookup lookup = lookup("de");
        assertThat(lookup.active()).isTrue();
        Resolved name = lookup.resolve(TranslationTypes.CONTROL, control2, TranslationTypes.FIELD_NAME, "Backup");
        assertThat(name.translated()).isTrue();
        assertThat(name.text()).isEqualTo("(German) Backup");
        assertThat(name.original()).isEqualTo("Backup");
        assertThat(name.status()).isEqualTo(TranslationStatus.MACHINE);
        assertThat(name.machine()).isTrue();
        assertThat(name.stale()).isFalse();
        ContentTranslation stored = rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control2, "name", "de").orElseThrow();
        assertThat(stored.getSourceHash()).isEqualTo(TranslationTypes.hash("Backup"));
        assertThat(stored.getSourceLanguage()).isEqualTo("en");
        assertThat(stored.getProvider()).isEqualTo("openai");
        assertThat(stored.getModel()).isEqualTo("gpt-test");
        // the placeholder of the detail survived
        assertThat(lookup.text(TranslationTypes.CONTROL, control1, "detail", "Passwords are long and unique. Use at least {0} characters."))
                .contains("{0}").startsWith("(German)");
        // a second run has nothing left to do
        assertThat(jobs.estimate(catalogId, "de", false).texts()).isZero();
    }

    @Test
    void generationJobsSendOnlyCatalogContent() throws Exception {
        runJob("de", false);
        assertThat(ai.prompts).isNotEmpty();
        String all = String.join("\n", ai.prompts);
        assertThat(all).contains("Password policy").contains("Mostly implemented").contains("Identity capability").contains("Please answer every control");
        assertThat(all).as("report instructions and AI prompts of the catalog are configuration, not content to translate")
                .doesNotContain("REPORT-INSTRUCTION-XYZ").doesNotContain("TOP-SECRET-SUMMARY-PROMPT");
        // a comment, an answer or a person of an assessment is not catalog content: nothing like it is reachable by a job
        assertThat(all).doesNotContain("SECRET-COMMENT").doesNotContain("@");
    }

    @Test
    void theSourceLanguageIsNeverTranslatedAndAJobNeedsIt() {
        assertThatThrownBy(() -> jobs.start(catalogId, "en", MANAGER, false, true)).isInstanceOf(TranslationJobService.StartException.class)
                .extracting(e -> ((TranslationJobService.StartException) e).code()).isEqualTo("SAME_LANGUAGE");
        assertThatThrownBy(() -> jobs.start(catalogId, "it", MANAGER, false, true)).extracting(e -> ((TranslationJobService.StartException) e).code())
                .isEqualTo("UNSUPPORTED_LANGUAGE");
        catalogRepository.updateSourceLanguage(catalogId, null);
        try {
            assertThatThrownBy(() -> jobs.start(catalogId, "de", MANAGER, false, true)).extracting(e -> ((TranslationJobService.StartException) e).code())
                    .isEqualTo("SOURCE_LANGUAGE_MISSING");
            assertThat(lookup("de").active()).as("no source language, nothing is looked up or translated").isFalse();
        } finally {
            catalogRepository.updateSourceLanguage(catalogId, "en");
        }
        catalogRepository.updateTranslationLanguages(catalogId, "en,de");
        ContentLookup english = lookup("en");
        assertThat(english.active()).isFalse();
        assertThat(english.resolve(TranslationTypes.CONTROL, control2, "name", "Backup").translated()).isFalse();
        assertThat(queue.pendingCount()).isZero();
        assertThat(ai.calls.get()).isZero();
    }

    @Test
    void aChangedSourceMakesTheTranslationStaleAndItIsTranslatedAgainInTheBackground() throws Exception {
        runJob("de", false);
        queue.processNow();

        SecurityControl control = controlRepository.findById(control1).orElseThrow();
        control.setName("Password rules");
        controlRepository.save(control);

        await(() -> rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control1, "name", "de")
                .map(r -> r.getStatus() == TranslationStatus.STALE).orElse(false), 5_000);
        Resolved stale = lookup("de").resolve(TranslationTypes.CONTROL, control1, "name", "Password rules");
        assertThat(stale.translated()).as("the old translation is still shown").isTrue();
        assertThat(stale.text()).isEqualTo("(German) Password policy");
        assertThat(stale.stale()).isTrue();
        assertThat(stale.status()).isEqualTo(TranslationStatus.STALE);
        assertThat(stale.machine()).isTrue();

        queue.processNow();
        ContentTranslation fresh = rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control1, "name", "de").orElseThrow();
        assertThat(fresh.getStatus()).isEqualTo(TranslationStatus.MACHINE);
        assertThat(fresh.getText()).isEqualTo("(German) Password rules");
        assertThat(fresh.getSourceHash()).isEqualTo(TranslationTypes.hash("Password rules"));
        Resolved now = lookup("de").resolve(TranslationTypes.CONTROL, control1, "name", "Password rules");
        assertThat(now.stale()).isFalse();
        assertThat(now.text()).isEqualTo("(German) Password rules");
    }

    @Test
    void aManualTranslationIsNeverOverwrittenByAChangeOrARegeneration() throws Exception {
        runJob("de", false);
        service.saveManual(TranslationTypes.CONTROL, control1, "name", "de", "en", "Password policy", "Kennwortrichtlinie", "Manager");
        ai.prompts.clear();

        SecurityControl control = controlRepository.findById(control1).orElseThrow();
        control.setName("Password rules");
        controlRepository.save(control);
        Thread.sleep(300);
        queue.processNow();
        TranslationJobService.Job job = runJob("de", true);

        ContentTranslation manual = rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control1, "name", "de").orElseThrow();
        assertThat(manual.getStatus()).isEqualTo(TranslationStatus.MANUAL);
        assertThat(manual.getText()).isEqualTo("Kennwortrichtlinie");
        assertThat(manual.getReviewedBy()).isEqualTo("Manager");
        assertThat(ai.promptsContaining("Password rules")).as("a manual text is not even sent to the AI").isEmpty();
        assertThat(job.skipped).isGreaterThanOrEqualTo(1);
        Resolved shown = lookup("de").resolve(TranslationTypes.CONTROL, control1, "name", "Password rules");
        assertThat(shown.text()).isEqualTo("Kennwortrichtlinie");
        assertThat(shown.stale()).as("the manager sees that the original changed").isTrue();
        assertThat(shown.machine()).isFalse();
        assertThat(service.storeGenerated(TranslationTypes.CONTROL, control1, "name", "de", "en", "Password rules", "x", null, null, true))
                .isEqualTo(ContentTranslationService.Stored.SKIPPED_MANUAL);
    }

    @Test
    void aReviewedTranslationIsKeptByARegenerationOfAll() throws Exception {
        runJob("de", false);
        assertThat(service.markReviewed(TranslationTypes.CONTROL, control2, "name", "de", "Backup", "Manager")).isTrue();
        ai.prompts.clear();
        runJob("de", true);
        assertThat(rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control2, "name", "de").orElseThrow().getStatus())
                .isEqualTo(TranslationStatus.REVIEWED);
        assertThat(service.markReviewed(TranslationTypes.CONTROL, control2, "name", "de", "Another text", "Manager")).as("hash of the source must match").isFalse();
    }

    @Test
    void aMissingTranslationShowsTheOriginalAtOnceAndNeverWaitsForTheAi() throws Exception {
        catalogRepository.updateTranslationLanguages(catalogId, "es");
        CountDownLatch gate = new CountDownLatch(1);
        ai.gate = gate;
        ContentLookup lookup = lookup("es");
        assertThat(lookup.active()).isTrue();

        long start = System.nanoTime();
        Resolved first = lookup.resolve(TranslationTypes.CONTROL, control2, "name", "Backup");
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(first.translated()).isFalse();
        assertThat(first.text()).isEqualTo("Backup");
        assertThat(millis).as("the page does not wait for the AI").isLessThan(1_000);
        assertThat(queue.pendingCount()).as("the translation is queued").isEqualTo(1);
        assertThat(ai.calls.get()).isZero();

        // the worker is stuck inside the AI call; pages still answer at once with the original
        Thread worker = new Thread(() -> queue.processNow());
        worker.start();
        await(() -> ai.calls.get() == 1, 5_000);
        long again = System.nanoTime();
        Resolved during = lookup("es").resolve(TranslationTypes.CONTROL, control2, "name", "Backup");
        assertThat(during.translated()).isFalse();
        assertThat((System.nanoTime() - again) / 1_000_000).isLessThan(1_000);

        gate.countDown();
        worker.join(10_000);
        Resolved after = lookup("es").resolve(TranslationTypes.CONTROL, control2, "name", "Backup");
        assertThat(after.translated()).isTrue();
        assertThat(after.text()).isEqualTo("(Spanish) Backup");
    }

    @Test
    void aRejectedTranslationIsRecordedAsFailedAndTheOriginalStaysVisible() throws Exception {
        ai.mode = RecordingAi.Mode.DROP_PLACEHOLDERS;
        TranslationJobService.Job job = runJob("fr", false);

        assertThat(job.failed).isEqualTo(1);
        assertThat(job.translated).isEqualTo(14);
        ContentTranslation failed = rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control1, "detail", "fr").orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(TranslationStatus.FAILED);
        assertThat(failed.getFailureReason()).isEqualTo(TranslationValidator.PLACEHOLDERS);
        assertThat(failed.getText()).isNull();
        String detail = "Passwords are long and unique. Use at least {0} characters.";
        Resolved shown = lookup("fr").resolve(TranslationTypes.CONTROL, control1, "detail", detail);
        assertThat(shown.translated()).isFalse();
        assertThat(shown.text()).isEqualTo(detail);
        assertThat(queue.pendingCount()).as("a failure is not asked again before the retry window has passed").isZero();

        // a later run (explicit regenerate) tries it again
        ai.mode = RecordingAi.Mode.OK;
        TranslationJobService.Job retry = runJob("fr", false);
        assertThat(retry.translated).isEqualTo(1);
        assertThat(rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, control1, "detail", "fr").orElseThrow().getStatus())
                .isEqualTo(TranslationStatus.MACHINE);
    }

    @Test
    void theGlossaryOfTheCatalogIsPassedToTheJobAndTheQueue() throws Exception {
        catalogRepository.updateTranslationGlossary(catalogId, "de: Backup = Datensicherung\nISMS");
        runJob("de", false);
        assertThat(ai.prompts).allMatch(prompt -> prompt.contains("Datensicherung") && prompt.contains("\"ISMS\" stays unchanged"));

        ai.prompts.clear();
        catalogRepository.updateTranslationLanguages(catalogId, "de,cs");
        queue.offer(new TranslationQueue.Request(TranslationTypes.CONTROL, control2, "name", "Backup", "cs", "en", catalogId));
        catalogRepository.updateTranslationGlossary(catalogId, "cs: Backup = Zálohování");
        queue.processNow();
        assertThat(ai.prompts).hasSize(1);
        assertThat(ai.prompts.get(0)).contains("Zálohování");
    }

    @Test
    void cancellingAJobStopsItBetweenBatches() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        ai.gate = gate;
        TranslationJobService.Job job = jobs.start(catalogId, "de", MANAGER, false, true);
        await(() -> ai.calls.get() == 1, 5_000);
        jobs.cancel(job);
        gate.countDown();
        await(job::isFinished, 10_000);

        assertThat(job.state).isEqualTo(TranslationJobService.State.CANCELLED);
        assertThat(job.done).isLessThan(job.total);
        assertThat(ai.calls.get()).as("no batch after the cancel").isEqualTo(1);
    }

    @Test
    void thereIsOneJobPerCatalogAndLanguageAtATime() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        ai.gate = gate;
        TranslationJobService.Job first = jobs.start(catalogId, "fr", MANAGER, false, true);
        try {
            assertThatThrownBy(() -> jobs.start(catalogId, "fr", MANAGER, false, true))
                    .extracting(e -> ((TranslationJobService.StartException) e).code()).isEqualTo("ALREADY_RUNNING");
        } finally {
            gate.countDown();
            await(first::isFinished, 15_000);
        }
    }

    @Test
    void anAdministratorEnablingALanguageTranslatesExistingContentAndLaterChangesToo() throws Exception {
        List<String> added = contentLanguages.set(List.of("fr", "xx"));
        assertThat(added).containsExactly("fr");
        assertThat(contentLanguages.enabled()).containsExactly("fr");

        List<TranslationJobService.Job> started = jobs.startForEnabledLanguage("fr");
        assertThat(started).hasSize(1);
        await(() -> started.get(0).isFinished(), 15_000);
        assertThat(started.get(0).state).isEqualTo(TranslationJobService.State.DONE);
        assertThat(catalogRepository.findById(catalogId).orElseThrow().translationLanguageList()).as("enabled languages are global, not added to the catalog").doesNotContain("fr");
        assertThat(lookup("fr").active()).isTrue();
        assertThat(lookup("fr").text(TranslationTypes.CONTROL, control2, "name", "Backup")).isEqualTo("(French) Backup");
        assertThat(lookup("de").active()).as("de is neither enabled nor added").isFalse();

        // new content afterwards: a control added to the catalog is queued for the enabled languages
        SecurityControl added3 = controlRepository.save(new SecurityControl("Patching", "Patches are installed within a week.", "FL-3"));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            SecurityCatalog catalog = catalogRepository.findById(catalogId).orElseThrow();
            java.util.Set<SecurityControl> controls = new java.util.HashSet<>(catalog.getSecurityControls());
            controls.add(added3);
            catalog.setSecurityControls(controls);
            catalogRepository.save(catalog);
        });
        assertThat(queue.offerMissing(catalogId)).as("name and detail of the new control in French").isEqualTo(2);
        queue.processNow();
        assertThat(rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, added3.getId(), "name", "fr").orElseThrow().getText())
                .isEqualTo("(French) Patching");
        assertThat(rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage(TranslationTypes.CONTROL, added3.getId(), "detail", "fr")).isPresent();
        assertThat(queue.offerMissing(catalogId)).as("nothing left to do").isZero();
        // remove it again, the other tests count 15 texts
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            SecurityCatalog catalog = catalogRepository.findById(catalogId).orElseThrow();
            java.util.Set<SecurityControl> controls = new java.util.HashSet<>(catalog.getSecurityControls());
            controls.removeIf(c -> c.getId().equals(added3.getId()));
            catalog.setSecurityControls(controls);
            catalogRepository.save(catalog);
        });
    }

    @Test
    void deletingALanguageRemovesItsTextsAndStopsKeepingItUpToDate() throws Exception {
        runJob("de", false);
        assertThat(rows.count()).isEqualTo(15);
        int removed = jobs.deleteLanguage(catalogId, "de");
        assertThat(removed).isEqualTo(15);
        assertThat(rows.count()).isZero();
        assertThat(catalogRepository.findById(catalogId).orElseThrow().translationLanguageList()).doesNotContain("de");
        assertThat(lookup("de").active()).isFalse();
    }

    @Test
    void importTimeTranslationIsStoredThroughTheServiceWithoutAStaticCache() {
        ImportTranslationService.Result first = importTranslation.translate("de", "Firewall rules", "All traffic is filtered.", "Network");
        assertThat(first.cached()).isFalse();
        assertThat(first.translated().get("name")).isEqualTo("(German) name");
        int callsAfterFirst = ai.calls.get();
        ImportTranslationService.Result second = importTranslation.translate("de", "  FIREWALL   rules ", "All traffic is filtered.", "Network");
        assertThat(second.cached()).isTrue();
        assertThat(second.translated().get("name")).isEqualTo("(German) name");
        assertThat(ai.calls.get()).isEqualTo(callsAfterFirst);
        List<ContentTranslation> stored = rows.findAll().stream().filter(r -> TranslationTypes.IMPORT_SNIPPET.equals(r.getEntityType())).toList();
        assertThat(stored).hasSize(3);
        assertThat(stored).extracting(ContentTranslation::getFieldName).contains(TranslationTypes.hash("firewall rules"));
        // another language is another entry
        assertThat(importTranslation.translate("fr", "Firewall rules", "All traffic is filtered.", "Network").cached()).isFalse();
    }

    @Test
    void theLookupWithoutCatalogContextUsesOnlyEnabledLanguages() throws Exception {
        assertThat(service.resolve(TranslationTypes.CONTROL, control2, "name", "Backup", "de").translated()).isFalse();
        assertThat(queue.pendingCount()).as("de is not enabled and not added: not looked up, nothing queued").isZero();
        contentLanguages.set(List.of("de"));
        Resolved missing = service.resolve(TranslationTypes.CONTROL, control2, "name", "Backup", "de");
        assertThat(missing.translated()).isFalse();
        assertThat(queue.pendingCount()).as("enabled: the missing text is queued, the caller got the original at once").isEqualTo(1);
        queue.processNow();
        assertThat(service.resolve(TranslationTypes.CONTROL, control2, "name", "Backup", "de").text()).isEqualTo("(German) Backup");
    }
}
