package com.govinc.assessment;

import com.govinc.authorization.AuthorizationService;
import com.govinc.entity.GeneralConfig;
import com.govinc.i18n.Messages;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.User;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.plot.SpiderWebPlot;
import org.jfree.data.category.DefaultCategoryDataset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * CR-008 point 3: CIA protection needs of an assessment (confidentiality, integrity, availability, each LOW to CRITICAL or
 * not set). Values are stored and shown only for catalogs with {@code ciaEnabled}; switching the catalog setting off never
 * deletes stored values. The criticality is the highest of the three levels ({@link Assessment#getCriticality()}).
 * <p>
 * The level descriptions are the translated defaults of the bundle unless an administrator set an own text in the general
 * configuration. {@link #renderRadarChart} draws the same spider chart as the UI for the reports (layout: CR-009).
 */
@Service
public class CiaService {

    private static final Logger logger = LoggerFactory.getLogger(CiaService.class);

    public static final int MAX_DESCRIPTION = 500;
    public static final List<String> ATTRIBUTES = List.of("confidentiality", "integrity", "availability");

    public enum Problem { NOT_FOUND, NOT_ENABLED, CLOSED, INVALID_LEVEL }

    public static class CiaException extends RuntimeException {
        private final Problem problem;

        public CiaException(Problem problem) {
            super(problem.name());
            this.problem = problem;
        }

        public Problem problem() { return problem; }
    }

    @Autowired
    private AssessmentRepository assessments;
    @Autowired
    private GeneralConfigService generalConfigService;
    @Autowired
    private Messages msg;
    @Autowired
    private AuthorizationService authorization;
    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    public static boolean isEnabled(Assessment assessment) {
        return assessment != null && assessment.getSecurityCatalog() != null && assessment.getSecurityCatalog().isCiaEnabled();
    }

    /** ADMIN, ISM and the creator of the assessment may edit; nobody once the assessment is closed. */
    public boolean canEdit(Assessment assessment) {
        if (!isEnabled(assessment) || assessment.isClosed()) {
            return false;
        }
        if (authorization.isAdmin() || authorization.isInformationSecurityManager()) {
            return true;
        }
        User user = authorization.getCurrentUser();
        return user != null && assessment.getCreatedBy() != null && user.getId().equals(assessment.getCreatedBy().getId());
    }

    // ---------------------------------------------------------------- texts

    public String label(ProtectionLevel level) {
        return msg.getOrDefault("cia.level." + level.name(), level.name());
    }

    /** The own text of the installation, else the translated default. */
    public String description(ProtectionLevel level) {
        String custom = customDescription(generalConfigService.getOrCreate(), level);
        return custom != null && !custom.isBlank() ? custom.strip() : defaultDescription(level);
    }

    public String defaultDescription(ProtectionLevel level) {
        return msg.getOrDefault("cia.level." + level.name() + ".description", level.name());
    }

    public static String customDescription(GeneralConfig config, ProtectionLevel level) {
        return switch (level) {
            case LOW -> config.getCiaDescriptionLow();
            case MEDIUM -> config.getCiaDescriptionMedium();
            case HIGH -> config.getCiaDescriptionHigh();
            case CRITICAL -> config.getCiaDescriptionCritical();
        };
    }

    public static void setCustomDescription(GeneralConfig config, ProtectionLevel level, String text) {
        String value = text == null || text.isBlank() ? null : text.strip();
        switch (level) {
            case LOW -> config.setCiaDescriptionLow(value);
            case MEDIUM -> config.setCiaDescriptionMedium(value);
            case HIGH -> config.setCiaDescriptionHigh(value);
            case CRITICAL -> config.setCiaDescriptionCritical(value);
        }
    }

    public String axisLabel(String attribute) {
        return msg.getOrDefault("cia.axis." + attribute, attribute);
    }

    // ---------------------------------------------------------------- views

    public static ProtectionLevel valueOf(Assessment assessment, String attribute) {
        return switch (attribute) {
            case "confidentiality" -> assessment.getConfidentiality();
            case "integrity" -> assessment.getIntegrity();
            case "availability" -> assessment.getAvailability();
            default -> null;
        };
    }

    /**
     * The data of the CIA block as a JSON-friendly map: values, criticality, level and axis labels. With
     * {@code withDescriptions} the level descriptions are included (the editing dialog); the direct view gets labels only.
     */
    public Map<String, Object> view(Assessment assessment, boolean canEdit, boolean withDescriptions) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("enabled", isEnabled(assessment));
        view.put("assessmentId", assessment.getId());
        view.put("canEdit", canEdit);
        Map<String, Object> values = new LinkedHashMap<>();
        List<Map<String, Object>> axes = new ArrayList<>();
        for (String attribute : ATTRIBUTES) {
            ProtectionLevel level = valueOf(assessment, attribute);
            values.put(attribute, level == null ? null : level.name());
            Map<String, Object> axis = new LinkedHashMap<>();
            axis.put("id", attribute);
            axis.put("label", axisLabel(attribute));
            axes.add(axis);
        }
        view.put("values", values);
        ProtectionLevel criticality = assessment.getCriticality();
        view.put("criticality", criticality == null ? null : criticality.name());
        view.put("axes", axes);
        List<Map<String, Object>> levels = new ArrayList<>();
        for (ProtectionLevel level : ProtectionLevel.values()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", level.name());
            entry.put("label", label(level));
            entry.put("rank", level.rank());
            if (withDescriptions) {
                entry.put("description", description(level));
            }
            levels.add(entry);
        }
        view.put("levels", levels);
        view.put("notSetLabel", msg.getOrDefault("cia.level.notSet", "Not set"));
        view.put("criticalityLabel", msg.getOrDefault("cia.criticality", "Criticality"));
        view.put("seriesLabel", msg.getOrDefault("cia.chart.series", "Protection need"));
        view.put("maxRank", ProtectionLevel.MAX_RANK);
        return view;
    }

    /** The configuration of the editor without values (create form): levels with descriptions, axes and labels. */
    public String editorConfigJson() {
        Assessment empty = new Assessment();
        Map<String, Object> view = view(empty, true, true);
        view.remove("assessmentId");
        view.remove("enabled");
        try {
            return objectMapper.writeValueAsString(view);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Model attributes of the details page: {@code ciaEnabled}, and for CIA catalogs {@code cia} (the view map for the
     * server-rendered chips), {@code ciaJson} (the same for the script) and {@code canEditCia}.
     */
    public Map<String, Object> detailsAttributes(Assessment assessment) {
        Map<String, Object> model = new LinkedHashMap<>();
        boolean enabled = isEnabled(assessment);
        model.put("ciaEnabled", enabled);
        if (enabled) {
            boolean canEdit = canEdit(assessment);
            Map<String, Object> view = view(assessment, canEdit, true);
            model.put("cia", view);
            model.put("canEditCia", canEdit);
            try {
                model.put("ciaJson", objectMapper.writeValueAsString(view));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }
        return model;
    }

    // ---------------------------------------------------------------- update

    /**
     * Sets the levels given in {@code values} (attribute to level name; null or blank = not set; an attribute that is not in
     * the map stays as it is). Authorization is the caller's job.
     */
    @Transactional
    public Assessment update(Long assessmentId, Map<String, ?> values) {
        Assessment assessment = assessments.findByIdForUpdate(assessmentId).orElseThrow(() -> new CiaException(Problem.NOT_FOUND));
        if (!isEnabled(assessment)) {
            throw new CiaException(Problem.NOT_ENABLED);
        }
        if (assessment.isClosed()) {
            throw new CiaException(Problem.CLOSED);
        }
        Map<String, ProtectionLevel> parsed = new LinkedHashMap<>();
        for (String attribute : ATTRIBUTES) {
            if (!values.containsKey(attribute)) {
                continue;
            }
            Object raw = values.get(attribute);
            if (raw == null || (raw instanceof String s && s.isBlank())) {
                parsed.put(attribute, null);
                continue;
            }
            Optional<ProtectionLevel> level = raw instanceof String s ? ProtectionLevel.parse(s) : Optional.empty();
            if (level.isEmpty()) {
                throw new CiaException(Problem.INVALID_LEVEL);
            }
            parsed.put(attribute, level.get());
        }
        parsed.forEach((attribute, level) -> {
            switch (attribute) {
                case "confidentiality" -> assessment.setConfidentiality(level);
                case "integrity" -> assessment.setIntegrity(level);
                default -> assessment.setAvailability(level);
            }
        });
        logger.info("CIA values of assessment {} updated", assessmentId);
        return assessments.save(assessment);
    }

    // ---------------------------------------------------------------- chart for reports

    /**
     * The spider (radar) chart of the three levels as an image, for reports (CR-009 decides where it goes): scale 0 to 4
     * (not set = 0), the axis labels carry the level names so the chart does not rely on colour. Needs no request context.
     */
    public BufferedImage renderRadarChart(ProtectionLevel confidentiality, ProtectionLevel integrity, ProtectionLevel availability,
                                          Locale locale, int width, int height) {
        ProtectionLevel[] levels = { confidentiality, integrity, availability };
        DefaultCategoryDataset dataset = new DefaultCategoryDataset();
        String series = msg.getOrDefault(locale, "cia.chart.series", "Protection need");
        for (int i = 0; i < ATTRIBUTES.size(); i++) {
            String axis = msg.getOrDefault(locale, "cia.axis." + ATTRIBUTES.get(i), ATTRIBUTES.get(i));
            String level = levels[i] == null ? msg.getOrDefault(locale, "cia.level.notSet", "Not set")
                    : msg.getOrDefault(locale, "cia.level." + levels[i].name(), levels[i].name());
            dataset.addValue(ProtectionLevel.rankOf(levels[i]), series, axis + ": " + level);
        }
        SpiderWebPlot plot = new SpiderWebPlot(dataset);
        plot.setMaxValue(ProtectionLevel.MAX_RANK);
        plot.setSeriesPaint(0, new Color(0x22, 0x74, 0xA5));
        plot.setSeriesOutlinePaint(0, new Color(0x16, 0x4E, 0x6E));
        plot.setLabelFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        plot.setBackgroundPaint(Color.WHITE);
        plot.setOutlineVisible(false);
        JFreeChart chart = new JFreeChart(null, JFreeChart.DEFAULT_TITLE_FONT, plot, false);
        chart.setBackgroundPaint(Color.WHITE);
        return chart.createBufferedImage(Math.max(120, width), Math.max(120, height));
    }

    /** The chart of an assessment, in the given language. */
    public BufferedImage renderRadarChart(Assessment assessment, Locale locale, int width, int height) {
        return renderRadarChart(assessment.getConfidentiality(), assessment.getIntegrity(), assessment.getAvailability(), locale, width, height);
    }
}
