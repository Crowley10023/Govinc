package com.govinc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.statistics.CatalogKpis;
import com.govinc.statistics.DashboardService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-50: assessments created / finished per security catalog for the rolling 12 months with fixed data (period
 * 2020-01 … 2020-12, previous 2019-01 … 2019-12; the numbers are checked against hand counted values). "Finished" =
 * status CLOSED with a close date in the period (D6): reopened assessments (status OPEN, close date cleared) and
 * inconsistent leftovers do not count.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_catalog_kpi;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CatalogKpiStatisticsTest {

    private static final YearMonth CURRENT = YearMonth.of(2020, 12);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private DashboardService dashboardService;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private UserRepository users;
    @Autowired private MockMvc mockMvc;

    private Long catalogA;
    private Long catalogB;
    private Long catalogC;
    private Long catalogD;
    private Long catalogToday;
    private SecurityCatalog catalog(String name) {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName(name);
        return catalogs.save(catalog);
    }

    private void assessment(String name, SecurityCatalog catalog, String created, AssessmentStatus status, String closed) {
        Assessment assessment = new Assessment();
        assessment.setName(name);
        assessment.setSecurityCatalog(catalog);
        assessment.setCreationDate(LocalDate.parse(created));
        assessment.setStatus(status);
        assessment.setCloseDate(closed == null ? null : LocalDate.parse(closed));
        assessments.save(assessment);
    }

    @BeforeAll
    void setUp() {
        User ism = new User("c7-kpi-ism", "c7-kpi-ism", "c7-kpi-ism@local");
        ism.setRole(Role.INFORMATION_SECURITY_MANAGER);
        users.save(ism);

        SecurityCatalog a = catalog("Kpi A");
        SecurityCatalog b = catalog("Kpi B");
        SecurityCatalog c = catalog("Kpi C previous year only");
        SecurityCatalog d = catalog("Kpi D nothing");
        catalogA = a.getId();
        catalogB = b.getId();
        catalogC = c.getId();
        catalogD = d.getId();

        assessment("A1", a, "2020-01-15", AssessmentStatus.OPEN, null);
        assessment("A2", a, "2020-01-31", AssessmentStatus.CLOSED, "2020-03-10");
        assessment("A3", a, "2020-12-01", AssessmentStatus.CLOSED, "2020-12-31");
        assessment("A4 reopened", a, "2020-12-31", AssessmentStatus.OPEN, null);
        assessment("A5", a, "2019-12-31", AssessmentStatus.CLOSED, "2019-12-31");
        assessment("A6", a, "2019-01-01", AssessmentStatus.CLOSED, "2019-06-01");
        assessment("A7 created before", a, "2018-12-31", AssessmentStatus.CLOSED, "2020-05-05");
        assessment("A8 later", a, "2021-01-01", AssessmentStatus.OPEN, null);
        assessment("A9 stale close date", a, "2020-04-04", AssessmentStatus.REVIEW, "2020-04-05");
        assessment("A10 closed without date", a, "2020-04-05", AssessmentStatus.CLOSED, null);
        assessment("B1", b, "2020-06-01", AssessmentStatus.OPEN, null);
        assessment("C1", c, "2019-05-05", AssessmentStatus.CLOSED, "2019-06-06");
        assessment("No catalog", null, "2020-02-02", AssessmentStatus.OPEN, null);

        // outside the fixed 2020 period; used by the API test, which looks at the real current period
        SecurityCatalog today = catalog("Today catalog");
        catalogToday = today.getId();
        assessment("Closed today", today, LocalDate.now().toString(), AssessmentStatus.CLOSED, LocalDate.now().toString());
    }

    private static List<Long> months(long... values) {
        return java.util.Arrays.stream(values).boxed().toList();
    }

    @Test
    void thePeriodIsTheRolling12MonthsIncludingTheCurrentMonth() {
        CatalogKpis kpis = dashboardService.buildCatalogKpis(CURRENT);
        assertThat(kpis.periodFrom()).isEqualTo("2020-01");
        assertThat(kpis.periodTo()).isEqualTo("2020-12");
        assertThat(kpis.months()).hasSize(12).startsWith("2020-01", "2020-02").endsWith("2020-11", "2020-12");
        assertThat(kpis.monthLabels()).hasSize(12);
        assertThat(kpis.monthLabels().get(11)).endsWith(" 2020");
    }

    @Test
    void createdAndFinishedPerCatalogMatchTheHandCountedValues() {
        CatalogKpis.Entry a = dashboardService.buildCatalogKpis(CURRENT).catalogs().get(0);

        assertThat(a.catalogId()).isEqualTo(catalogA);
        assertThat(a.catalogName()).isEqualTo("Kpi A");
        // created in 2020: A1, A2, A3, A4, A9, A10 (A8 is 2021, A7 was created in 2018)
        assertThat(a.created()).isEqualTo(6);
        // finished = CLOSED with a close date in 2020: A2, A3, A7 (A4 reopened, A9 not CLOSED, A10 has no close date)
        assertThat(a.finished()).isEqualTo(3);
        assertThat(a.monthlyCreated()).isEqualTo(months(2, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 2));
        assertThat(a.monthlyFinished()).isEqualTo(months(0, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1));
        assertThat(a.finishRatePercent()).isEqualTo(50);
    }

    @Test
    void theTrendComparesWithThePrevious12Months() {
        CatalogKpis.Entry a = dashboardService.buildCatalogKpis(CURRENT).catalogs().get(0);

        // previous year: created A5, A6; finished A5, A6
        assertThat(a.previousCreated()).isEqualTo(2);
        assertThat(a.previousFinished()).isEqualTo(2);
        assertThat(a.createdTrend()).isEqualTo("UP");
        assertThat(a.createdChangePercent()).isEqualTo(200);
        assertThat(a.finishedTrend()).isEqualTo("UP");
        assertThat(a.finishedChangePercent()).isEqualTo(50);
    }

    @Test
    void aCatalogWithoutAPreviousValueIsNewAndWithoutFinishedHasARateOfZero() {
        CatalogKpis.Entry b = dashboardService.buildCatalogKpis(CURRENT).catalogs().get(1);

        assertThat(b.catalogId()).isEqualTo(catalogB);
        assertThat(b.created()).isEqualTo(1);
        assertThat(b.createdTrend()).isEqualTo("NEW");
        assertThat(b.createdChangePercent()).isNull();
        assertThat(b.finished()).isZero();
        assertThat(b.finishedTrend()).isEqualTo("SAME");
        assertThat(b.finishRatePercent()).isZero();
    }

    @Test
    void catalogsAreSortedByCreatedAndCatalogsWithoutActivityAreListedSeparately() {
        CatalogKpis kpis = dashboardService.buildCatalogKpis(CURRENT);

        assertThat(kpis.catalogs()).extracting(CatalogKpis.Entry::catalogName).containsExactly("Kpi A", "Kpi B");
        // C only has activity in the previous year, D has none, "Today catalog" only today; none of them gets a card
        assertThat(kpis.inactiveCatalogs()).extracting(CatalogKpis.InactiveCatalog::catalogId)
                .containsExactly(catalogC, catalogD, catalogToday);
    }

    @Test
    void theTotalCoversAllAssessmentsAlsoThoseWithoutACatalog() {
        CatalogKpis.Entry total = dashboardService.buildCatalogKpis(CURRENT).total();

        assertThat(total.catalogId()).isNull();
        assertThat(total.created()).isEqualTo(8);            // 6 (A) + B1 + the one without a catalog
        assertThat(total.finished()).isEqualTo(3);
        assertThat(total.previousCreated()).isEqualTo(3);    // A5, A6, C1
        assertThat(total.previousFinished()).isEqualTo(3);
        assertThat(total.finishRatePercent()).isEqualTo(38); // 3 / 8 = 37.5 %
        assertThat(total.monthlyCreated().stream().mapToLong(Long::longValue).sum()).isEqualTo(8);
    }

    @Test
    void aPeriodWithoutAnyAssessmentIsAllZeroWithoutARate() {
        CatalogKpis.Entry total = dashboardService.buildCatalogKpis(YearMonth.of(2000, 6)).total();

        assertThat(total.created()).isZero();
        assertThat(total.finished()).isZero();
        assertThat(total.finishRatePercent()).isNull();
        assertThat(total.createdTrend()).isEqualTo("SAME");
        assertThat(total.createdChangePercent()).isZero();
    }

    @Test
    void theApiCarriesTheBlockForAnIsmAndTodaysAssessmentCountsInTheCurrentMonth() throws Exception {
        String body = mockMvc.perform(get("/api/dashboard").with(user("c7-kpi-ism").roles("INFORMATION_SECURITY_MANAGER"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode kpis = JSON.readTree(body).get("catalogKpis");
        assertThat(kpis.get("months")).hasSize(12);
        assertThat(kpis.get("periodTo").asText()).isEqualTo(YearMonth.now().toString());
        JsonNode card = null;
        for (JsonNode entry : kpis.get("catalogs")) {
            if ("Today catalog".equals(entry.get("catalogName").asText())) {
                card = entry;
            }
        }
        assertThat(card).isNotNull();
        assertThat(card.get("created").asLong()).isEqualTo(1);
        assertThat(card.get("finished").asLong()).isEqualTo(1);
        assertThat(card.get("monthlyCreated").get(11).asLong()).isEqualTo(1);
        assertThat(card.get("finishRatePercent").asInt()).isEqualTo(100);
        assertThat(card.get("createdTrend").asText()).isEqualTo("NEW");
    }

    @Test
    void theStatisticsPageRendersTheCatalogSectionAndItsCardTemplateInTheUserLanguage() throws Exception {
        String en = mockMvc.perform(get("/statistics").with(user("c7-kpi-ism").roles("INFORMATION_SECURITY_MANAGER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(en).contains("id=\"catalogKpiSection\"").contains("id=\"catalogKpiTemplate\"")
                .contains("Assessments per security catalog (last 12 months)")
                .contains("Finish rate").contains("Show data as table");

        String de = mockMvc.perform(get("/statistics").param("lang", "de").with(user("c7-kpi-ism").roles("INFORMATION_SECURITY_MANAGER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(de).contains("Assessments pro Security-Katalog (letzte 12 Monate)").contains("Abschlussquote");
    }

    @Test
    void anAssessorCannotReadTheStatisticsApi() throws Exception {
        mockMvc.perform(get("/api/dashboard").with(user("c7-kpi-assessor").roles("ASSESSOR"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
    }
}
