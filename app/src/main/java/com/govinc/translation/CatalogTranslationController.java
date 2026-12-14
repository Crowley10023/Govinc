package com.govinc.translation;

import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.i18n.I18nService;
import com.govinc.i18n.Messages;
import com.govinc.util.OpenAIUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Catalog management page "Translations" (CR-008 point 5.4) and its API: coverage per language, "Add language" with an
 * estimate, progress and cancel, editing a single text (becomes MANUAL, never overwritten), regenerating one text or all,
 * confirming a machine translation, deleting a language, the source language and the glossary. Everything requires
 * {@code canAccessSecurityFramework()}; every text addressed by the API must belong to the catalog of the URL.
 */
@Controller
@RequestMapping("/security-catalog/{catalogId}/translations")
public class CatalogTranslationController {

    private static final Logger log = LoggerFactory.getLogger(CatalogTranslationController.class);
    private static final int PAGE_SIZE = 25;
    private static final int SAMPLE_CHARS = 1500;

    private final AuthorizationService authorization;
    private final SecurityCatalogRepository catalogs;
    private final CatalogContent catalogContent;
    private final ContentTranslationService service;
    private final TranslationJobService jobs;
    private final TranslationGenerator generator;
    private final ContentLanguageDetector detector;
    private final ContentLanguages contentLanguages;
    private final I18nService i18n;
    private final Messages messages;

    public CatalogTranslationController(AuthorizationService authorization, SecurityCatalogRepository catalogs, CatalogContent catalogContent,
                                        ContentTranslationService service, TranslationJobService jobs, TranslationGenerator generator,
                                        ContentLanguageDetector detector, ContentLanguages contentLanguages, I18nService i18n, Messages messages) {
        this.authorization = authorization;
        this.catalogs = catalogs;
        this.catalogContent = catalogContent;
        this.service = service;
        this.jobs = jobs;
        this.generator = generator;
        this.detector = detector;
        this.contentLanguages = contentLanguages;
        this.i18n = i18n;
        this.messages = messages;
    }

    // ---- page ------------------------------------------------------------------------------------------------------

    @GetMapping
    public String page(@PathVariable Long catalogId, Model model) {
        if (!authorization.canAccessSecurityFramework()) {
            throw new org.springframework.security.access.AccessDeniedException("forbidden");
        }
        Optional<SecurityCatalog> catalog = catalogs.findById(catalogId);
        if (catalog.isEmpty()) return "redirect:/security-catalog/list";
        model.addAttribute("catalog", catalog.get());
        model.addAttribute("contentLanguages", i18n.languages().stream()
                .filter(language -> TranslationTypes.isContentLanguage(TranslationTypes.normalizeLanguage(language.code()))).toList());
        model.addAttribute("glossaryMaxLength", TranslationGlossary.MAX_LENGTH);
        return "catalog-translations";
    }

    // ---- overview --------------------------------------------------------------------------------------------------

    @GetMapping("/overview")
    @ResponseBody
    public ResponseEntity<?> overview(@PathVariable Long catalogId) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        Optional<SecurityCatalog> catalog = catalogs.findById(catalogId);
        if (catalog.isEmpty()) return notFound();
        SecurityCatalog c = catalog.get();
        List<CatalogContent.Field> fields = catalogContent.collect(catalogId);
        Map<String, List<ContentTranslation>> byLanguage = rowsByLanguage(fields);
        List<String> languages = new ArrayList<>(c.translationLanguageList());
        for (String language : byLanguage.keySet()) if (!languages.contains(language)) languages.add(language);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.getId());
        out.put("name", c.getName());
        out.put("sourceLanguage", c.getSourceLanguage());
        out.put("glossary", c.getTranslationGlossary() == null ? "" : c.getTranslationGlossary());
        out.put("enabledLanguages", contentLanguages.enabled());
        out.put("texts", fields.size());
        List<Map<String, Object>> coverage = new ArrayList<>();
        for (String language : languages) {
            coverage.add(coverageOf(language, fields, byLanguage.getOrDefault(language, List.of())));
        }
        out.put("coverage", coverage);
        List<Map<String, Object>> jobList = new ArrayList<>();
        for (TranslationJobService.Job job : jobs.forCatalog(catalogId)) jobList.add(jobJson(job));
        out.put("jobs", jobList);
        return ResponseEntity.ok(out);
    }

    // ---- items -----------------------------------------------------------------------------------------------------

    @GetMapping("/items")
    @ResponseBody
    public ResponseEntity<?> items(@PathVariable Long catalogId, @RequestParam String language,
                                   @RequestParam(defaultValue = "ALL") String status,
                                   @RequestParam(defaultValue = "") String q,
                                   @RequestParam(defaultValue = "0") int page) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        if (catalogs.findById(catalogId).isEmpty()) return notFound();
        String code = TranslationTypes.normalizeLanguage(language);
        if (!TranslationTypes.isContentLanguage(code)) return error(400, "UNSUPPORTED_LANGUAGE");
        List<CatalogContent.Field> fields = catalogContent.collect(catalogId);
        Map<String, ContentTranslation> rows = new LinkedHashMap<>();
        for (ContentTranslation row : rowsByLanguage(fields).getOrDefault(code, List.of())) {
            rows.put(row.getEntityType() + ":" + row.getEntityId() + ":" + row.getFieldName(), row);
        }
        String needle = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> matching = new ArrayList<>();
        for (CatalogContent.Field field : fields) {
            ContentTranslation row = rows.get(field.key());
            String state = stateOf(field, row);
            if (!"ALL".equalsIgnoreCase(status) && !state.equalsIgnoreCase(status)) continue;
            if (!needle.isEmpty() && !field.text().toLowerCase(Locale.ROOT).contains(needle)
                    && !(row != null && row.getText() != null && row.getText().toLowerCase(Locale.ROOT).contains(needle))) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", field.type());
            item.put("id", field.id());
            item.put("field", field.field());
            item.put("source", field.text());
            item.put("translation", row == null || row.getText() == null ? "" : row.getText());
            item.put("status", state);
            item.put("outdated", row != null && !TranslationTypes.hash(field.text()).equals(row.getSourceHash()));
            item.put("reason", row == null ? null : row.getFailureReason());
            item.put("reviewedBy", row == null ? null : row.getReviewedBy());
            item.put("maxLength", field.maxLength());
            matching.add(item);
        }
        int from = Math.max(0, page) * PAGE_SIZE;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", matching.size());
        out.put("page", Math.max(0, page));
        out.put("pageSize", PAGE_SIZE);
        out.put("items", from >= matching.size() ? List.of() : matching.subList(from, Math.min(matching.size(), from + PAGE_SIZE)));
        return ResponseEntity.ok(out);
    }

    // ---- source language, glossary ---------------------------------------------------------------------------------

    @PutMapping("/source-language")
    @ResponseBody
    public ResponseEntity<?> setSourceLanguage(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        if (catalogs.findById(catalogId).isEmpty()) return notFound();
        String code = TranslationTypes.normalizeLanguage(str(body.get("language")));
        if (code != null && !TranslationTypes.isContentLanguage(code)) return error(400, "UNSUPPORTED_LANGUAGE");
        catalogs.updateSourceLanguage(catalogId, code);
        return ResponseEntity.ok(Map.of("success", true, "sourceLanguage", code == null ? "" : code));
    }

    /** Asks the AI which language the catalog is written in (sends a sample of the catalog content only); the manager confirms by saving. */
    @PostMapping("/detect-source")
    @ResponseBody
    public ResponseEntity<?> detectSource(@PathVariable Long catalogId) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        Optional<SecurityCatalog> catalog = catalogs.findById(catalogId);
        if (catalog.isEmpty()) return notFound();
        StringBuilder sample = new StringBuilder();
        for (CatalogContent.Field field : catalogContent.collect(catalogId)) {
            if (sample.length() >= SAMPLE_CHARS) break;
            if (TranslationTypes.FIELD_NAME.equals(field.field()) || TranslationTypes.FIELD_DETAIL.equals(field.field())
                    || TranslationTypes.FIELD_HEADLINE.equals(field.field())) {
                sample.append(field.text(), 0, Math.min(field.text().length(), 300)).append('\n');
            }
        }
        if (sample.isEmpty()) return error(400, "NO_CONTENT");
        ContentLanguageDetector.Detection detection = detector.detect(sample.toString());
        String code = TranslationTypes.normalizeLanguage(detection.code());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("language", TranslationTypes.isContentLanguage(code) ? code : "");
        out.put("detected", detection.code());
        out.put("name", detection.name());
        out.put("confidence", detection.confidence());
        return ResponseEntity.ok(out);
    }

    @PutMapping("/glossary")
    @ResponseBody
    public ResponseEntity<?> setGlossary(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        if (catalogs.findById(catalogId).isEmpty()) return notFound();
        String glossary = str(body.get("glossary"));
        if (TranslationGlossary.validate(glossary) != null) return error(400, "GLOSSARY_TOO_LONG", String.valueOf(TranslationGlossary.MAX_LENGTH));
        catalogs.updateTranslationGlossary(catalogId, glossary == null || glossary.isBlank() ? null : glossary);
        return ResponseEntity.ok(Map.of("success", true));
    }

    // ---- jobs ------------------------------------------------------------------------------------------------------

    @PostMapping("/estimate")
    @ResponseBody
    public ResponseEntity<?> estimate(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        try {
            String language = TranslationTypes.normalizeLanguage(str(body.get("language")));
            boolean force = "REGENERATE".equals(str(body.get("mode")));
            TranslationJobService.Estimate estimate = jobs.estimate(catalogId, language, force);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("texts", estimate.texts());
            out.put("characters", estimate.characters());
            out.put("batches", estimate.batches());
            out.put("skipped", estimate.skipped());
            out.put("tooMany", estimate.tooMany());
            return ResponseEntity.ok(out);
        } catch (TranslationJobService.StartException e) {
            return startError(e);
        }
    }

    @PostMapping("/jobs")
    @ResponseBody
    public ResponseEntity<?> startJob(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        try {
            String language = TranslationTypes.normalizeLanguage(str(body.get("language")));
            boolean force = "REGENERATE".equals(str(body.get("mode")));
            TranslationJobService.Job job = jobs.start(catalogId, language, new TranslationJobService.Starter(null, currentName()), force, true);
            return ResponseEntity.accepted().body(jobJson(job));
        } catch (TranslationJobService.StartException e) {
            return startError(e);
        }
    }

    @GetMapping("/jobs/{jobId}")
    @ResponseBody
    public ResponseEntity<?> job(@PathVariable Long catalogId, @PathVariable String jobId) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        TranslationJobService.Job job = jobs.get(jobId);
        if (job == null || !job.catalogId.equals(catalogId)) return notFound();
        return ResponseEntity.ok(jobJson(job));
    }

    @PostMapping("/jobs/{jobId}/cancel")
    @ResponseBody
    public ResponseEntity<?> cancel(@PathVariable Long catalogId, @PathVariable String jobId) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        TranslationJobService.Job job = jobs.get(jobId);
        if (job == null || !job.catalogId.equals(catalogId)) return notFound();
        jobs.cancel(job);
        return ResponseEntity.ok(jobJson(job));
    }

    @DeleteMapping("/languages/{language}")
    @ResponseBody
    public ResponseEntity<?> deleteLanguage(@PathVariable Long catalogId, @PathVariable String language) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        if (catalogs.findById(catalogId).isEmpty()) return notFound();
        String code = TranslationTypes.normalizeLanguage(language);
        if (!TranslationTypes.isContentLanguage(code)) return error(400, "UNSUPPORTED_LANGUAGE");
        int removed = jobs.deleteLanguage(catalogId, code);
        log.info("[translation] language {} of catalog {} deleted by {} ({} texts)", code, catalogId, currentName(), removed);
        return ResponseEntity.ok(Map.of("success", true, "removed", removed, "stillEnabled", contentLanguages.isEnabled(code)));
    }

    // ---- single texts ----------------------------------------------------------------------------------------------

    @PutMapping("/text")
    @ResponseBody
    public ResponseEntity<?> editText(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        Target target = target(catalogId, body);
        if (target.error != null) return target.error;
        String text = str(body.get("text"));
        if (text == null || text.isBlank()) return error(400, "EMPTY");
        if (text.length() > target.field.maxLength()) return error(400, "TOO_LONG", String.valueOf(target.field.maxLength()));
        service.saveManual(target.field.type(), target.field.id(), target.field.field(), target.language, target.sourceLanguage,
                target.field.text(), text, currentName());
        return ResponseEntity.ok(Map.of("success", true, "status", TranslationStatus.MANUAL.name()));
    }

    @PostMapping("/text/regenerate")
    @ResponseBody
    public ResponseEntity<?> regenerateText(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        Target target = target(catalogId, body);
        if (target.error != null) return target.error;
        Optional<ContentTranslation> existing = service.findStored(target.field.type(), target.field.id(), target.field.field(), target.language);
        if (existing.isPresent() && existing.get().getStatus() == TranslationStatus.MANUAL) return error(409, "MANUAL");
        SecurityCatalog catalog = catalogs.findById(catalogId).orElseThrow();
        List<TranslationGenerator.Outcome> outcomes = generator.translateBatch(
                List.of(new TranslationGenerator.Item("1", target.field.text(), target.field.maxLength())),
                target.sourceLanguage, target.language, catalog.getTranslationGlossary(), 0);
        TranslationGenerator.Outcome outcome = outcomes.get(0);
        if (!outcome.ok()) {
            service.storeFailed(target.field.type(), target.field.id(), target.field.field(), target.language, target.sourceLanguage,
                    target.field.text(), outcome.failure());
            return error(422, "REJECTED", outcome.failure());
        }
        String[] provider = generator.provider();
        ContentTranslationService.Stored stored = service.storeGenerated(target.field.type(), target.field.id(), target.field.field(),
                target.language, target.sourceLanguage, target.field.text(), outcome.translation(), provider[0], provider[1], true);
        if (stored == ContentTranslationService.Stored.SKIPPED_MANUAL) return error(409, "MANUAL");
        return ResponseEntity.ok(Map.of("success", true, "translation", outcome.translation(), "status", TranslationStatus.MACHINE.name()));
    }

    @PostMapping("/text/review")
    @ResponseBody
    public ResponseEntity<?> reviewText(@PathVariable Long catalogId, @RequestBody Map<String, Object> body) {
        if (!authorization.canAccessSecurityFramework()) return forbidden();
        Target target = target(catalogId, body);
        if (target.error != null) return target.error;
        boolean done = service.markReviewed(target.field.type(), target.field.id(), target.field.field(), target.language,
                target.field.text(), currentName());
        return done ? ResponseEntity.ok(Map.of("success", true, "status", TranslationStatus.REVIEWED.name())) : error(409, "NOT_REVIEWABLE");
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private static final class Target {
        CatalogContent.Field field;
        String language;
        String sourceLanguage;
        ResponseEntity<?> error;
    }

    /** Resolves {type,id,field,language} of a request to a text of this catalog, so no other entity can be addressed. */
    private Target target(Long catalogId, Map<String, Object> body) {
        Target target = new Target();
        Optional<SecurityCatalog> catalog = catalogs.findById(catalogId);
        if (catalog.isEmpty()) {
            target.error = notFound();
            return target;
        }
        target.language = TranslationTypes.normalizeLanguage(str(body.get("language")));
        target.sourceLanguage = catalog.get().getSourceLanguage();
        if (!TranslationTypes.isContentLanguage(target.language) || target.language.equals(target.sourceLanguage)) {
            target.error = error(400, "UNSUPPORTED_LANGUAGE");
            return target;
        }
        String type = str(body.get("type"));
        String field = str(body.get("field"));
        Long id = body.get("id") instanceof Number n ? n.longValue() : null;
        for (CatalogContent.Field candidate : catalogContent.collect(catalogId)) {
            if (candidate.id().equals(id) && candidate.type().equals(type) && candidate.field().equals(field)) {
                target.field = candidate;
                return target;
            }
        }
        target.error = notFound();
        return target;
    }

    private Map<String, List<ContentTranslation>> rowsByLanguage(List<CatalogContent.Field> fields) {
        Map<String, java.util.Set<Long>> ids = new LinkedHashMap<>();
        for (CatalogContent.Field field : fields) ids.computeIfAbsent(field.type(), type -> new java.util.LinkedHashSet<>()).add(field.id());
        Map<String, List<ContentTranslation>> byLanguage = new LinkedHashMap<>();
        java.util.Set<String> wanted = new java.util.HashSet<>();
        for (CatalogContent.Field field : fields) wanted.add(field.key());
        for (Map.Entry<String, java.util.Set<Long>> entry : ids.entrySet()) {
            for (ContentTranslation row : service.findAllLanguages(entry.getKey(), entry.getValue())) {
                if (!wanted.contains(row.getEntityType() + ":" + row.getEntityId() + ":" + row.getFieldName())) continue;
                byLanguage.computeIfAbsent(row.getLanguage(), language -> new ArrayList<>()).add(row);
            }
        }
        return byLanguage;
    }

    /** Coverage of one language: how many texts are translated / stale / failed / reviewed / manual / missing. */
    Map<String, Object> coverageOf(String language, List<CatalogContent.Field> fields, List<ContentTranslation> rows) {
        Map<String, ContentTranslation> byKey = new LinkedHashMap<>();
        for (ContentTranslation row : rows) byKey.put(row.getEntityType() + ":" + row.getEntityId() + ":" + row.getFieldName(), row);
        int translated = 0, stale = 0, failed = 0, reviewed = 0, manual = 0, missing = 0;
        for (CatalogContent.Field field : fields) {
            switch (stateOf(field, byKey.get(field.key()))) {
                case "MISSING" -> missing++;
                case "FAILED" -> failed++;
                case "STALE" -> stale++;
                case "REVIEWED" -> { translated++; reviewed++; }
                case "MANUAL" -> { translated++; manual++; }
                default -> translated++;
            }
            ContentTranslation row = byKey.get(field.key());
            if (row != null && row.getStatus() == TranslationStatus.MANUAL && !TranslationTypes.hash(field.text()).equals(row.getSourceHash())) stale++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("language", language);
        out.put("total", fields.size());
        out.put("translated", translated);
        out.put("stale", stale);
        out.put("failed", failed);
        out.put("reviewed", reviewed);
        out.put("manual", manual);
        out.put("missing", missing);
        out.put("percent", fields.isEmpty() ? 0 : Math.round(100.0 * translated / fields.size()));
        out.put("enabled", contentLanguages.isEnabled(language));
        return out;
    }

    /** MISSING, FAILED, STALE, MACHINE, REVIEWED or MANUAL (a manual text whose source changed is still MANUAL, flagged outdated). */
    static String stateOf(CatalogContent.Field field, ContentTranslation row) {
        if (row == null) return "MISSING";
        if (row.getStatus() == TranslationStatus.FAILED) return "FAILED";
        if (row.getStatus() == TranslationStatus.MANUAL) return "MANUAL";
        boolean outdated = !TranslationTypes.hash(field.text()).equals(row.getSourceHash());
        if (row.getStatus() == TranslationStatus.STALE || outdated) return "STALE";
        return row.getStatus().name();
    }

    private Map<String, Object> jobJson(TranslationJobService.Job job) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", job.id);
        out.put("language", job.language);
        out.put("kind", job.kind);
        out.put("state", job.state.name());
        out.put("total", job.total);
        out.put("done", job.done);
        out.put("translated", job.translated);
        out.put("failed", job.failed);
        out.put("skipped", job.skipped);
        out.put("characters", job.characters);
        out.put("percent", job.percent());
        out.put("finished", job.isFinished());
        if (job.errorCode != null) {
            out.put("errorCode", job.errorCode);
            out.put("message", messageFor(job.errorCode));
        }
        return out;
    }

    private ResponseEntity<?> startError(TranslationJobService.StartException e) {
        int status = switch (e.code()) {
            case "NOT_FOUND" -> 404;
            case "ALREADY_RUNNING", "QUEUE_FULL", "SOURCE_LANGUAGE_MISSING" -> 409;
            default -> 400;
        };
        return error(status, e.code());
    }

    private ResponseEntity<?> forbidden() {
        return ResponseEntity.status(403).body(Map.of("error", "FORBIDDEN"));
    }

    private ResponseEntity<?> notFound() {
        return error(404, "NOT_FOUND");
    }

    private ResponseEntity<?> error(int status, String code, String... args) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", messageFor(code, args));
        return ResponseEntity.status(status).body(body);
    }

    private String messageFor(String code, String... args) {
        String key = "srv.translation.error." + code;
        return messages.getOrDefault(key, code, (Object[]) args);
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }

    private String currentName() {
        try {
            var user = authorization.getCurrentUser();
            if (user != null && user.getName() != null) return user.getName();
        } catch (RuntimeException ignored) {
            // fall through to the authentication name
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? "unknown" : authentication.getName();
    }

    /** An AI provider that is not configured or does not answer: reported to the page as a localised 503 / 502. */
    @org.springframework.web.bind.annotation.ExceptionHandler(OpenAIUtil.AiUnavailableException.class)
    @ResponseBody
    public ResponseEntity<?> aiUnavailable(OpenAIUtil.AiUnavailableException e) {
        boolean notConfigured = e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED;
        return error(notConfigured ? 503 : 502, notConfigured ? "AI_NOT_CONFIGURED" : "AI_FAILED");
    }
}
