package com.govinc.configuration;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentUrlsService;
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
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Local development / UI verification seed data. Only active when {@code app.dev-seed.enabled=true}
 * (default: false, so it is never active in production or in the test suite).
 *
 * <p>Creates (once, idempotent by catalog name) a catalog with a maturity model (5 answers: 0/25/50/75/100),
 * 2 domains x 4 controls, an org unit and 3 assessments (OPEN / REVIEW / OPEN) created by the admin user,
 * each with a direct URL.
 *
 * <p>Why this is a dedicated component and not "just a runner that calls the repositories":
 * <ul>
 *   <li>{@link SecurityCatalog#getSecurityControls()} returns a sorted <em>copy</em>, so
 *       {@code catalog.getSecurityControls().add(..)} silently changes nothing and the join table
 *       {@code security_catalog_controls} stays empty. The owning side must be assigned with
 *       {@code setSecurityControls(Set)}; likewise {@code MaturityModel.setMaturityAnswers(Set)}
 *       (the {@code MaturityAnswer.maturityModels} side is the inverse side and is never written).</li>
 *   <li>Everything is written in one transaction (like {@code AssessmentSnapshotIntegrationTest}) and
 *       is then re-read in a new transaction to log the persisted join-row counts.</li>
 *   <li>It runs on {@link ApplicationReadyEvent} with the lowest precedence, i.e. after the schema was
 *       created by Hibernate and after all other startup listeners (database initialisation, migrations).
 *       No startup code touches the join tables, so rows written here are not dropped later.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "app.dev-seed.enabled", havingValue = "true", matchIfMissing = false)
public class DevSeedData {
    private static final Logger log = LoggerFactory.getLogger(DevSeedData.class);

    static final String CATALOG_NAME = "Dev Seed Catalog";

    private static final int[] RATINGS = {0, 25, 50, 75, 100};
    private static final String[] ANSWER_NAMES = {
            "Not implemented", "Initial", "Partially implemented", "Largely implemented", "Fully implemented"};
    private static final AssessmentStatus[] STATUSES = {
            AssessmentStatus.OPEN, AssessmentStatus.REVIEW, AssessmentStatus.OPEN};

    private final PlatformTransactionManager transactionManager;
    private final SecurityCatalogRepository catalogRepository;
    private final SecurityControlRepository controlRepository;
    private final SecurityControlDomainRepository domainRepository;
    private final MaturityAnswerRepository maturityAnswerRepository;
    private final MaturityModelRepository maturityModelRepository;
    private final OrgUnitRepository orgUnitRepository;
    private final AssessmentRepository assessmentRepository;
    private final UserRepository userRepository;
    private final AssessmentUrlsService assessmentUrlsService;

    @Value("${app.dev-seed.admin-email:admin@example.com}")
    private String adminEmail;

    public DevSeedData(PlatformTransactionManager transactionManager,
                       SecurityCatalogRepository catalogRepository,
                       SecurityControlRepository controlRepository,
                       SecurityControlDomainRepository domainRepository,
                       MaturityAnswerRepository maturityAnswerRepository,
                       MaturityModelRepository maturityModelRepository,
                       OrgUnitRepository orgUnitRepository,
                       AssessmentRepository assessmentRepository,
                       UserRepository userRepository,
                       AssessmentUrlsService assessmentUrlsService) {
        this.transactionManager = transactionManager;
        this.catalogRepository = catalogRepository;
        this.controlRepository = controlRepository;
        this.domainRepository = domainRepository;
        this.maturityAnswerRepository = maturityAnswerRepository;
        this.maturityModelRepository = maturityModelRepository;
        this.orgUnitRepository = orgUnitRepository;
        this.assessmentRepository = assessmentRepository;
        this.userRepository = userRepository;
        this.assessmentUrlsService = assessmentUrlsService;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    public void seed() {
        log.warn("[dev-seed] app.dev-seed.enabled=true: creating development sample data (never use in production)");
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            boolean alreadySeeded = Boolean.TRUE.equals(tx.execute(s ->
                    catalogRepository.findAll().stream().anyMatch(c -> CATALOG_NAME.equals(c.getName()))));
            if (alreadySeeded) {
                log.info("[dev-seed] catalog '{}' already exists - nothing to do", CATALOG_NAME);
                return;
            }

            List<Long> assessmentIds = new ArrayList<>();
            Long catalogId = tx.execute(s -> create(assessmentIds));

            // Direct URLs have their own transactions (AssessmentUrlsService.createOrReplaceUrl).
            for (Long assessmentId : assessmentIds) {
                assessmentUrlsService.createOrReplaceUrl(assessmentId);
            }

            // Re-read in a new transaction/persistence context: proves the join rows are really persisted.
            TransactionTemplate readTx = new TransactionTemplate(transactionManager);
            readTx.setReadOnly(true);
            readTx.executeWithoutResult(s -> {
                SecurityCatalog catalog = catalogRepository.findById(catalogId).orElseThrow();
                long withUrl = assessmentRepository.findAll().stream()
                        .filter(a -> assessmentIds.contains(a.getId()) && a.getAssessmentUrls() != null).count();
                log.info("[dev-seed] persisted: catalog={} controls={} maturityAnswers={} assessments={} directUrls={}",
                        catalog.getName(),
                        catalog.getSecurityControls().size(),
                        catalog.getMaturityModel().getMaturityAnswers().size(),
                        assessmentIds.size(),
                        withUrl);
            });
        } catch (RuntimeException e) {
            log.error("[dev-seed] seeding failed", e);
        }
    }

    private Long create(List<Long> assessmentIds) {
        User admin = userRepository.findByEmail(adminEmail).orElseGet(() -> {
            User created = new User("admin", "", adminEmail);
            created.setRole(Role.ADMIN);
            return userRepository.save(created);
        });

        Set<MaturityAnswer> answers = new LinkedHashSet<>();
        for (int i = 0; i < RATINGS.length; i++) {
            MaturityAnswer answer = new MaturityAnswer(ANSWER_NAMES[i], "Rating " + RATINGS[i] + " %");
            answer.setRating(RATINGS[i]);
            answers.add(maturityAnswerRepository.save(answer));
        }
        MaturityModel model = new MaturityModel();
        model.setName("Dev Seed Maturity Model");
        model.setDescription("Sample maturity model (0/25/50/75/100) for local UI verification");
        model.setMaturityAnswers(answers);
        model = maturityModelRepository.save(model);

        Set<SecurityControl> controls = new LinkedHashSet<>();
        for (int d = 1; d <= 2; d++) {
            SecurityControlDomain domain = domainRepository.save(
                    new SecurityControlDomain("Dev Seed Domain " + d, "Sample domain " + d));
            for (int c = 1; c <= 4; c++) {
                SecurityControl control = new SecurityControl(
                        "Dev Seed Control " + d + "." + c,
                        "Sample control " + d + "." + c + " used for local UI verification.",
                        "DS-" + d + "." + c);
                control.setSecurityControlDomain(domain);
                controls.add(controlRepository.save(control));
            }
        }

        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName(CATALOG_NAME);
        catalog.setDescription("Sample catalog created by app.dev-seed.enabled=true");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(controls);
        catalog = catalogRepository.save(catalog);

        OrgUnit unit = new OrgUnit();
        unit.setName("Dev Seed Org Unit");
        unit = orgUnitRepository.save(unit);

        for (int i = 0; i < STATUSES.length; i++) {
            Assessment assessment = new Assessment(catalog, LocalDate.now(), "Dev Seed Assessment " + (i + 1), STATUSES[i]);
            assessment.setOrgUnit(unit);
            assessment.setCreatedBy(admin);
            assessmentIds.add(assessmentRepository.save(assessment).getId());
        }
        return catalog.getId();
    }
}
