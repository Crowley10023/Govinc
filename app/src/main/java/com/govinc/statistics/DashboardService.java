package com.govinc.statistics;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentControlAnswerRepository;
import com.govinc.catalog.SecurityCatalogRepository;


@Service
public class DashboardService {
    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private SecurityCatalogRepository securityCatalogRepository;
    @Autowired
    private AssessmentControlAnswerRepository assessmentControlAnswerRepository;

    private static final DateTimeFormatter DF = DateTimeFormatter.ISO_LOCAL_DATE;

    public DashboardResponse buildDashboard() {
        long assessmentsCount = assessmentRepository.count();

        // "Maturity answers" as the answers given in assessments (AssessmentControlAnswer with maturityAnswer)
        long maturityAnswers = assessmentControlAnswerRepository.findAll().stream()
            .filter(a -> !Boolean.TRUE.equals(a.getIsNotApplicable()) && a.getMaturityAnswer() != null)
            .count();

        // Distribution per catalog (uses countBySecurityCatalogId to avoid loading all assessments twice)
        List<DashboardResponse.CatalogDistribution> distribution = securityCatalogRepository.findAll().stream()
                .map(c -> new DashboardResponse.CatalogDistribution(c.getId(), c.getName(), assessmentRepository.countBySecurityCatalogId(c.getId())))
                .collect(Collectors.toList());

        // Recent assessments (latest 10)
        List<DashboardResponse.RecentAssessment> recent = assessmentRepository.findAll().stream()
                .sorted((a, b) -> b.getCreationDate().compareTo(a.getCreationDate()))
                .limit(10)
                .map(a -> new DashboardResponse.RecentAssessment(a.getId(), a.getName(), a.getCreationDate().format(DF), a.getSecurityCatalog() != null ? a.getSecurityCatalog().getName() : null, a.getStatus() != null ? a.getStatus().name() : null))
                .collect(Collectors.toList());

        // Monthly created assessments for last 12 months
        List<Assessment> allAssessments = assessmentRepository.findAll();
        YearMonth now = YearMonth.now();
        List<DashboardResponse.MonthStat> monthly = new ArrayList<>();

        // Build a map YearMonth -> count for efficiency
        Map<YearMonth, Long> grouped = allAssessments.stream()
                .filter(a -> a.getCreationDate() != null)
                .collect(Collectors.groupingBy(a -> YearMonth.from(a.getCreationDate()), Collectors.counting()));

        IntStream.iterate(11, i -> i - 1).limit(12).forEach(i -> {
            YearMonth ym = now.minusMonths(i);
            long cnt = grouped.getOrDefault(ym, 0L);
            String label = ym.getMonth().getDisplayName(TextStyle.SHORT, LocaleContextHolder.getLocale()) + " " + ym.getYear();
            monthly.add(new DashboardResponse.MonthStat(label, cnt));
        });

        DashboardResponse response = new DashboardResponse(assessmentsCount, maturityAnswers, distribution, recent, monthly);
        response.setCatalogKpis(buildCatalogKpis(now));
        return response;
    }

    /**
     * CR-007 point 4: per catalog the assessments created and finished (CLOSED with a close date) in the rolling
     * 12 months ending with {@code current}, compared with the 12 months before. The counts come from two grouped
     * database queries (catalog, year, month); no assessment is loaded.
     */
    public CatalogKpis buildCatalogKpis(YearMonth current) {
        YearMonth first = current.minusMonths(11);
        LocalDate previousStart = first.minusMonths(12).atDay(1);
        LocalDate periodEnd = current.plusMonths(1).atDay(1);

        Map<Long, Tally> tallies = new HashMap<>();
        for (AssessmentRepository.CatalogMonthCount row : assessmentRepository.countCreatedPerCatalogAndMonth(previousStart, periodEnd)) {
            tallies.computeIfAbsent(row.getCatalogId(), id -> new Tally()).add(first, row, true);
        }
        for (AssessmentRepository.CatalogMonthCount row : assessmentRepository.countFinishedPerCatalogAndMonth(previousStart, periodEnd)) {
            tallies.computeIfAbsent(row.getCatalogId(), id -> new Tally()).add(first, row, false);
        }

        Tally all = new Tally();
        tallies.values().forEach(all::addAll);

        Locale locale = LocaleContextHolder.getLocale();
        List<String> months = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            YearMonth ym = first.plusMonths(i);
            months.add(ym.toString());
            labels.add(ym.getMonth().getDisplayName(TextStyle.SHORT, locale) + " " + ym.getYear());
        }

        List<CatalogKpis.Entry> active = new ArrayList<>();
        List<CatalogKpis.InactiveCatalog> inactive = new ArrayList<>();
        for (SecurityCatalogRepository.SearchRow catalog : securityCatalogRepository.findSearchRows()) {
            Tally tally = tallies.get(catalog.getId());
            if (tally != null && (tally.createdTotal() > 0 || tally.finishedTotal() > 0)) {
                active.add(tally.toEntry(catalog.getId(), catalog.getName()));
            } else {
                inactive.add(new CatalogKpis.InactiveCatalog(catalog.getId(), catalog.getName()));
            }
        }
        Comparator<String> byName = Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);
        active.sort(Comparator.comparingLong(CatalogKpis.Entry::created).reversed()
                .thenComparing(CatalogKpis.Entry::catalogName, byName));
        inactive.sort(Comparator.comparing(CatalogKpis.InactiveCatalog::catalogName, byName));

        return new CatalogKpis(first.toString(), current.toString(), months, labels, all.toEntry(null, null), active, inactive);
    }

    /** Created / finished counts of one catalog: 12 months of the period plus the sums of the 12 months before. */
    private static final class Tally {
        private final long[] created = new long[12];
        private final long[] finished = new long[12];
        private long previousCreated;
        private long previousFinished;

        void add(YearMonth first, AssessmentRepository.CatalogMonthCount row, boolean isCreated) {
            YearMonth month = YearMonth.of(row.getYr(), row.getMo());
            long[] target = isCreated ? created : finished;
            if (month.isBefore(first)) {
                if (isCreated) previousCreated += row.getCnt(); else previousFinished += row.getCnt();
            } else {
                int index = (int) java.time.temporal.ChronoUnit.MONTHS.between(first, month);
                if (index >= 0 && index < 12) target[index] += row.getCnt();
            }
        }

        void addAll(Tally other) {
            for (int i = 0; i < 12; i++) {
                created[i] += other.created[i];
                finished[i] += other.finished[i];
            }
            previousCreated += other.previousCreated;
            previousFinished += other.previousFinished;
        }

        long createdTotal() { return java.util.Arrays.stream(created).sum(); }

        long finishedTotal() { return java.util.Arrays.stream(finished).sum(); }

        CatalogKpis.Entry toEntry(Long catalogId, String catalogName) {
            long c = createdTotal();
            long f = finishedTotal();
            Integer rate = null;
            if (c > 0) {
                rate = Integer.valueOf((int) Math.round(f * 100.0 / c));
            }
            return new CatalogKpis.Entry(catalogId, catalogName, c, f, previousCreated, previousFinished,
                    trend(c, previousCreated), change(c, previousCreated), trend(f, previousFinished), change(f, previousFinished),
                    rate, java.util.Arrays.stream(created).boxed().toList(), java.util.Arrays.stream(finished).boxed().toList());
        }

        private static String trend(long current, long previous) {
            if (previous == 0) return current > 0 ? "NEW" : "SAME";
            return current > previous ? "UP" : current < previous ? "DOWN" : "SAME";
        }

        private static Integer change(long current, long previous) {
            if (previous == 0) {
                return current > 0 ? null : Integer.valueOf(0);
            }
            return Integer.valueOf((int) Math.round((current - previous) * 100.0 / previous));
        }
    }
}
