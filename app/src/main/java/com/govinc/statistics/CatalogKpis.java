package com.govinc.statistics;

import java.util.List;

/**
 * CR-007 point 4: "assessments created / finished per security catalog" for the rolling 12 months including the
 * current month, compared with the 12 months before.
 *
 * @param periodFrom       first month of the period, ISO {@code yyyy-MM}
 * @param periodTo         last (current) month of the period, ISO {@code yyyy-MM}
 * @param months           the 12 months of the period, oldest first, ISO {@code yyyy-MM}
 * @param monthLabels      the same months as localised labels
 * @param total            all assessments (also those without a catalog); {@code catalogId} is null
 * @param catalogs         catalogs with at least one created or finished assessment in the period, most created first
 * @param inactiveCatalogs all other catalogs, by name
 */
public record CatalogKpis(String periodFrom, String periodTo, List<String> months, List<String> monthLabels,
                          Entry total, List<Entry> catalogs, List<InactiveCatalog> inactiveCatalogs) {

    /**
     * Figures of one catalog (or of all assessments).
     *
     * @param created                  assessments with a creation date in the period
     * @param finished                 CLOSED assessments with a close date in the period
     * @param previousCreated          the same for the 12 months before the period
     * @param createdTrend             NEW (none before, some now), UP, DOWN or SAME against the previous 12 months
     * @param createdChangePercent     rounded change in percent; null for NEW
     * @param finishRatePercent        finished / created in percent; null when nothing was created
     * @param monthlyCreated           created per month of the period, oldest first
     */
    public record Entry(Long catalogId, String catalogName, long created, long finished, long previousCreated,
                        long previousFinished, String createdTrend, Integer createdChangePercent, String finishedTrend,
                        Integer finishedChangePercent, Integer finishRatePercent, List<Long> monthlyCreated,
                        List<Long> monthlyFinished) {
    }

    public record InactiveCatalog(Long catalogId, String catalogName) {
    }
}
