package com.govinc.assessment;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.assessment.docimport.DocumentAnalyzer;
import com.govinc.assessment.docimport.DocumentTextExtractor;
import com.govinc.assessment.docimport.ExtractedDocument;
import com.govinc.maturity.MaturityModel;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Entry point of the "import answers from a document" feature.
 *
 * <p>Two import paths are supported:</p>
 * <ol>
 *   <li><b>Round-trip Govinc Excel re-import</b> - see {@link #tryParseExportFormat}. When the uploaded workbook matches
 *       the exact column layout produced by the assessment Excel export, answers and comments are read verbatim and written
 *       back without a review step.</li>
 *   <li><b>AI update</b> - every other document is read completely ({@link DocumentTextExtractor}) and interpreted by the
 *       AI ({@link DocumentAnalyzer}, stage A); the findings of all documents are compiled with the current answers and
 *       comments and written back directly, with an "Undo this run" (CR-008, see
 *       {@link com.govinc.assessment.docimport.SourceUpdateEngine} and
 *       {@link com.govinc.assessment.docimport.ImportJobService}).</li>
 * </ol>
 */
@Service
public class AssessmentImportService {

    private static final Logger log = LoggerFactory.getLogger(AssessmentImportService.class);

    @Autowired
    private AssessmentRepository assessmentRepository;

    @Autowired
    private AssessmentDetailsService assessmentDetailsService;

    @Autowired
    private DocumentTextExtractor textExtractor;

    @Autowired
    private DocumentAnalyzer documentAnalyzer;

    @Autowired
    private com.govinc.i18n.Messages reportMsg;
    @Autowired
    private com.govinc.i18n.Messages msg;

    @Autowired
    private com.govinc.i18n.I18nService reportI18n;

    @Autowired
    private com.govinc.translation.TranslatedCatalogIndex translatedIndex;

    /** One row of a re-imported Govinc export workbook, already resolved
     *  to catalog ids. Consumed by the controller to write back answers
     *  without going through the proposal review UI. */
    public static class ExportRow {
        public Long controlId;
        public Long answerId;     // may be null when the export row had no answer
        public String comment;    // never null; empty string clears any existing
        /** Mirrors the workbook's Source column: true for Override rows, false for Direct rows. Inherited rows are filtered out. */
        public boolean isOverride;
    }

    /** Result of attempting to read a file as a Govinc Excel export. */
    public static class ExportImportData {
        /** True if the workbook contains the export's header row. */
        public boolean detected;
        /** Rows that resolved to a catalog control + maturity answer. */
        public List<ExportRow> rows = new ArrayList<>();
        /** Total non-empty data rows seen (including unresolved ones). */
        public int totalRows;
    }

    // ── Public API ─────────────────────────────────────────────────────────

    /** Loads the assessment and returns its associated SecurityCatalog, or
     *  {@code null} if the assessment does not exist or has no catalog with
     *  a maturity model attached. Centralised here so the controller does
     *  not need its own AssessmentRepository dependency. */
    public SecurityCatalog loadCatalogForAssessment(Long assessmentId) {
        if (assessmentId == null) return null;
        return assessmentRepository.findById(assessmentId)
                .map(Assessment::getSecurityCatalog)
                .filter(c -> c != null && c.getMaturityModel() != null)
                .orElse(null);
    }

    /** True when an Assessment with the given id exists. */
    public boolean assessmentExists(Long assessmentId) {
        return assessmentId != null && assessmentRepository.existsById(assessmentId);
    }

    /** The non-personal attributes of an assessment that "Check internet" can use as the search subject (null = not set). */
    public record WebSubjectData(String orgUnit, String assessmentName) {
    }

    public WebSubjectData webSubjectOf(Long assessmentId) {
        return assessmentRepository.findById(assessmentId)
                .map(a -> new WebSubjectData(
                        a.getOrgUnit() == null || a.getOrgUnit().getName() == null || a.getOrgUnit().getName().isBlank() ? null : a.getOrgUnit().getName().strip(),
                        a.getName() == null || a.getName().isBlank() ? null : a.getName().strip()))
                .orElse(new WebSubjectData(null, null));
    }

    /**
     * Convenience wrapper around {@link #tryParseExportFormat(MultipartFile, SecurityCatalog)}
     * that loads the catalog itself from the assessment id. Returns an empty
     * (non-detected) result when the assessment or its catalog is missing.
     */
    public ExportImportData parseExportForAssessment(Long assessmentId, MultipartFile file) throws IOException {
        SecurityCatalog catalog = loadCatalogForAssessment(assessmentId);
        if (catalog == null) return new ExportImportData();
        return tryParseExportFormat(file, catalog);
    }

    /** Plain data of the catalog's controls for the analysis (safe to use on another thread). */
    public List<DocumentAnalyzer.ControlInfo> controlsOf(SecurityCatalog catalog) {
        List<DocumentAnalyzer.ControlInfo> controls = new ArrayList<>();
        for (SecurityControl c : catalog.getSecurityControls()) {
            controls.add(new DocumentAnalyzer.ControlInfo(c.getId(), c.getReference(), c.getName(), c.getDetail()));
        }
        return controls;
    }

    /** Plain data of the catalog's maturity answers, lowest rating first. */
    public List<DocumentAnalyzer.AnswerInfo> answersOf(SecurityCatalog catalog) {
        List<DocumentAnalyzer.AnswerInfo> answers = new ArrayList<>();
        for (MaturityAnswer a : catalog.getMaturityModel().getMaturityAnswers()) {
            answers.add(new DocumentAnalyzer.AnswerInfo(a.getId(), a.getAnswer(), a.getDescription(), a.getRating()));
        }
        answers.sort(Comparator.comparingInt(DocumentAnalyzer.AnswerInfo::rating));
        return answers;
    }

    /** Current answers and comments of the assessment by control id, so the review can show what an apply would replace. */
    public Map<Long, DocumentAnalyzer.Existing> existingOf(Long assessmentId) {
        Map<Long, DocumentAnalyzer.Existing> existing = new HashMap<>();
        assessmentDetailsService.findByAssessmentId(assessmentId).ifPresent(details -> {
            for (AssessmentControlAnswer answer : details.getControlAnswers()) {
                if (answer.getSecurityControl() == null || answer.getSecurityControl().getId() == null) continue;
                MaturityAnswer given = answer.getMaturityAnswer();
                String comment = answer.getComment();
                if (given == null && (comment == null || comment.isBlank())) continue;
                existing.put(answer.getSecurityControl().getId(), new DocumentAnalyzer.Existing(
                        given == null ? null : given.getId(), given == null ? null : given.getAnswer(), comment));
            }
        });
        return existing;
    }

    /**
     * Synchronous analysis of an uploaded document (the web flow runs the same steps as a background job).
     * Throws {@link IOException} when the document cannot be read.
     */
    public DocumentAnalyzer.Result analyzeFile(MultipartFile file, SecurityCatalog catalog, Long assessmentId,
                                               DocumentAnalyzer.Progress progress) throws IOException {
        ExtractedDocument document = textExtractor.extract(file.getOriginalFilename(), file.getBytes());
        return documentAnalyzer.analyze(new DocumentAnalyzer.Request(document.text(), document.pages(), controlsOf(catalog), answersOf(catalog),
                org.springframework.context.i18n.LocaleContextHolder.getLocale(),
                assessmentId == null ? Map.of() : existingOf(assessmentId)), progress, () -> false);
    }

    /** Text of an uploaded document (structure markers included), for callers that only need the text. */
    public String extractText(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IOException(msg.getOrDefault("srv.assessment.import.noFile", "No file uploaded."));
        }
        return textExtractor.extract(file.getOriginalFilename(), file.getBytes()).text();
    }

    // ── Round-trip re-import of the Govinc Excel export ──────────────────

    /**
     * Header labels that identify the Govinc Excel export. When all of these
     * appear in a single row of the workbook, the file is treated as a
     * round-trip re-import and answers/comments are written verbatim — no
     * AI fallback, no review step.
     */
    /**
     * Header labels that the Govinc Excel export writes. The detection
     * routine only requires the subset listed in {@link #EXPORT_REQUIRED_HEADERS};
     * the rest are recognised when present.
     */
    private static final String[] EXPORT_HEADERS = {
            "Domain", "Reference", "Control Name", "Description",
            "Answer", "Score (%)", "Source", "Comment"
    };

    /** Columns whose joint presence in a single row marks the workbook as
     *  a Govinc export (and triggers the round-trip re-import). Kept small
     *  on purpose so manually-edited exports still match. */
    private static final String[] EXPORT_REQUIRED_HEADERS = {
            "Domain", "Reference", "Control Name", "Answer", "Source"
    };

    /**
     * Inspects {@code file} and, when it matches the Govinc Excel export
     * layout, resolves every data row to a catalog control + maturity answer.
     *
     * <p>The returned {@link ExportImportData#rows} contain only rows that
     * successfully resolved against {@code catalog} — unknown controls,
     * unknown maturity answers and rows with no answer cell are skipped.
     * The caller is expected to write them back through the same answer
     * persistence path the apply endpoint uses.</p>
     *
     * <p>If the file is not an .xlsx/.xls or no header row is found,
     * {@link ExportImportData#detected} is {@code false} and the caller
     * should fall back to the AI proposal flow.</p>
     */
    public ExportImportData tryParseExportFormat(MultipartFile file, SecurityCatalog catalog) throws IOException {
        ExportImportData out = new ExportImportData();
        if (file == null || file.isEmpty()) return out;
        String name = file.getOriginalFilename();
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (!(lower.endsWith(".xlsx") || lower.endsWith(".xls"))) {
            return out;
        }
        try (InputStream in = file.getInputStream();
             Workbook wb = WorkbookFactory.create(in)) {
            if (wb.getNumberOfSheets() == 0) return out;
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();

            // Locate the header row. We require Domain + Reference +
            // Control Name + Description (see EXPORT_REQUIRED_HEADERS);
            // any other recognised labels we encounter are remembered so
            // we can read Answer / Comment columns from rows below.
            int headerRowIdx = -1;
            Map<String, Integer> colByLabel = new HashMap<>();
            // The export writes its headers in the exporting user's language; accept every supported one.
            List<Locale> exportLocales = new ArrayList<>(reportI18n.getSupportedLocales());
            exportLocales.add(org.springframework.context.i18n.LocaleContextHolder.getLocale());
            Map<String, Set<String>> headerVariants = new HashMap<>();
            for (String[] col : AssessmentExcelLabels.COLUMNS) {
                headerVariants.put(col[1], AssessmentExcelLabels.variants(reportMsg, exportLocales, col[0], col[1]));
            }
            for (Row r : sheet) {
                Map<String, Integer> found = new HashMap<>();
                for (Cell c : r) {
                    String v = fmt.formatCellValue(c);
                    if (v == null) continue;
                    String s = v.trim();
                    for (String h : EXPORT_HEADERS) {
                        boolean match = false;
                        for (String variant : headerVariants.getOrDefault(h, Set.of(h))) {
                            if (s.equalsIgnoreCase(variant.trim())) { match = true; break; }
                        }
                        if (match) {
                            found.putIfAbsent(h, c.getColumnIndex());
                            break;
                        }
                    }
                }
                boolean hasAllRequired = true;
                for (String required : EXPORT_REQUIRED_HEADERS) {
                    if (!found.containsKey(required)) { hasAllRequired = false; break; }
                }
                if (hasAllRequired) {
                    headerRowIdx = r.getRowNum();
                    colByLabel = found;
                    break;
                }
            }
            if (headerRowIdx < 0) return out;
            out.detected = true;

            // Build catalog lookup maps. Many catalogs (e.g. NIS2) share the
            // same Reference and Control Name across many SecurityControls
            // and only the Description (= SecurityControl.detail) is unique
            // per row. So we:
            //   1. Index by Description as the PRIMARY key (most specific).
            //   2. Index by a composite "ref || name || desc" key for
            //      tie-breaking when descriptions differ in whitespace etc.
            //   3. Only fall back to Reference / Name when they are unique
            //      across the catalog \u2014 otherwise we would silently
            //      collapse N export rows onto the same SecurityControl,
            //      which is exactly the 161-matched/60-written bug.
            Map<String, SecurityControl> ctlByDesc     = new HashMap<>();
            Map<String, SecurityControl> ctlByCompound = new HashMap<>();
            Map<String, SecurityControl> ctlByRef      = new HashMap<>();
            Map<String, SecurityControl> ctlByName     = new HashMap<>();
            Set<String> ambiguousRefs  = new HashSet<>();
            Set<String> ambiguousNames = new HashSet<>();
            Set<String> ambiguousDescs = new HashSet<>();
            for (SecurityControl c : catalog.getSecurityControls()) {
                String kRef  = normaliseKey(c.getReference());
                String kName = normaliseKey(c.getName());
                String kDesc = normaliseKey(c.getDetail());
                if (!kDesc.isEmpty()) {
                    if (ctlByDesc.putIfAbsent(kDesc, c) != null) {
                        ambiguousDescs.add(kDesc);
                    }
                }
                String kCompound = kRef + "||" + kName + "||" + kDesc;
                if (!kCompound.equals("||||")) {
                    ctlByCompound.putIfAbsent(kCompound, c);
                }
                if (!kRef.isEmpty()) {
                    if (ctlByRef.putIfAbsent(kRef, c) != null) {
                        ambiguousRefs.add(kRef);
                    }
                }
                if (!kName.isEmpty()) {
                    if (ctlByName.putIfAbsent(kName, c) != null) {
                        ambiguousNames.add(kName);
                    }
                }
            }
            // Purge ambiguous single-field keys so they cannot be used to
            // resolve a row \u2014 the compound key (or description) must
            // win in that case.
            for (String k : ambiguousRefs)  ctlByRef.remove(k);
            for (String k : ambiguousNames) ctlByName.remove(k);
            for (String k : ambiguousDescs) ctlByDesc.remove(k);
            Map<String, MaturityAnswer> ansByName = new HashMap<>();
            for (MaturityAnswer a : catalog.getMaturityModel().getMaturityAnswers()) {
                String k = normaliseKey(a.getAnswer());
                if (!k.isEmpty()) ansByName.putIfAbsent(k, a);
            }
            // CR-008 point 5: an export written in a content language carries translated texts; they are the fallback
            com.govinc.translation.TranslatedCatalogIndex.Index translated = translatedIndex.build(catalog);
            int refCol  = colByLabel.getOrDefault("Reference", -1);
            int nameCol = colByLabel.getOrDefault("Control Name", -1);
            int descCol = colByLabel.getOrDefault("Description", -1);
            int ansCol  = colByLabel.getOrDefault("Answer", -1);
            int srcCol  = colByLabel.getOrDefault("Source", -1);
            int cmtCol  = colByLabel.getOrDefault("Comment", -1);

            // Track which catalog controls we have already resolved during
            // this import. The Govinc export writes one row per
            // SecurityControl, so a second row hitting the same controlId
            // means we just resolved two distinct export rows to the same
            // catalog entry (typically because Description matching failed
            // and the row collapsed onto a duplicate Reference / Name).
            // Counting that as "matched" would reproduce the historical
            // 161-matched / 60-written discrepancy, so we skip it instead
            // and surface it as totalRows - rows.size().
            Set<Long> seenControlIds = new HashSet<>();
            List<String> inheritedPrefixes = normalisedPrefixes(AssessmentExcelLabels.prefixesBeforeArgument(
                    reportMsg, exportLocales, AssessmentExcelLabels.SOURCE_INHERITED_KEY, AssessmentExcelLabels.SOURCE_INHERITED));
            if (!inheritedPrefixes.contains("inherited from")) inheritedPrefixes.add("inherited from");
            List<String> overridePrefixes = normalisedPrefixes(AssessmentExcelLabels.variants(
                    reportMsg, exportLocales, AssessmentExcelLabels.SOURCE_OVERRIDE_KEY, AssessmentExcelLabels.SOURCE_OVERRIDE));
            for (Row r : sheet) {
                if (r.getRowNum() <= headerRowIdx) continue;
                String ref  = cellText(r, refCol, fmt);
                String cn   = cellText(r, nameCol, fmt);
                String desc = cellText(r, descCol, fmt);
                String ans  = cellText(r, ansCol, fmt);
                String src  = cellText(r, srcCol, fmt);
                String cmt  = cellText(r, cmtCol, fmt);

                boolean hasAnyKey = !normaliseKey(ref).isEmpty()
                        || !normaliseKey(cn).isEmpty()
                        || !normaliseKey(desc).isEmpty();
                if (!hasAnyKey) continue;
                out.totalRows++;

                // Skip rows that were "Not answered" on export.
                if (ans == null || ans.isBlank()) continue;

                // Skip controls inherited from an org service. The org-service
                // supplies the value at runtime; writing a local row would
                // silently flip "taken over" to "direct".
                String srcNorm = normaliseKey(src);
                if (startsWithAny(srcNorm, inheritedPrefixes)) continue;

                SecurityControl ctl = null;
                String kRef  = normaliseKey(ref);
                String kName = normaliseKey(cn);
                String kDesc = normaliseKey(desc);
                // 1) Description is the most specific row identifier in
                //    Govinc exports \u2014 try it first.
                if (!kDesc.isEmpty()) ctl = ctlByDesc.get(kDesc);
                // 2) Composite key disambiguates the (common) case where
                //    Description duplicates exist but the full triple is
                //    unique.
                if (ctl == null) {
                    String kCompound = kRef + "||" + kName + "||" + kDesc;
                    if (!kCompound.equals("||||")) ctl = ctlByCompound.get(kCompound);
                }
                // 3) Reference / Name only when they are globally unique
                //    in the catalog (ambiguous ones were purged above).
                if (ctl == null && !kRef.isEmpty())  ctl = ctlByRef.get(kRef);
                if (ctl == null && !kName.isEmpty()) ctl = ctlByName.get(kName);
                if (ctl == null && !translated.isEmpty()) ctl = translated.resolveControl(ref, cn, desc);
                if (ctl == null) continue;

                MaturityAnswer ma = ansByName.get(normaliseKey(ans));
                if (ma == null && !translated.isEmpty()) ma = translated.resolveAnswer(ans);
                if (ma == null) continue;

                if (!seenControlIds.add(ctl.getId())) {
                    // Two rows resolved to the same catalog control \u2014
                    // do not overwrite the first one. The discrepancy
                    // shows up in the modal as (totalRows - matched).
                    log.debug("[import] duplicate row collapsed onto control id={} (ref='{}', desc='{}')",
                            ctl.getId(), ref, desc);
                    continue;
                }

                ExportRow er = new ExportRow();
                er.controlId = ctl.getId();
                er.answerId  = ma.getId();
                er.comment   = cmt == null ? "" : cmt;
                // Source column "Override (overriding: â€¦)" â†’ isOverride=true.
                // "Direct" / blank / anything else â†’ isOverride=false.
                // ("Inherited from: â€¦" rows were already filtered out above.)
                er.isOverride = startsWithAny(srcNorm, overridePrefixes);
                out.rows.add(er);
            }
        } catch (Exception e) {
            // If reading the workbook fails for any reason, treat it as a
            // non-export file and let the caller fall back to AI parsing.
            log.debug("[import] not an export workbook ({}): {}", name, e.getMessage());
            ExportImportData empty = new ExportImportData();
            return empty;
        }
        return out;
    }

    private static List<String> normalisedPrefixes(Set<String> raw) {
        List<String> out = new ArrayList<>();
        for (String p : raw) {
            String n = normaliseKey(p);
            if (!n.isEmpty() && !out.contains(n)) out.add(n);
        }
        return out;
    }

    private static boolean startsWithAny(String value, List<String> prefixes) {
        for (String p : prefixes) {
            if (value.startsWith(p)) return true;
        }
        return false;
    }

    private static String cellText(Row row, int col, DataFormatter fmt) {
        if (row == null || col < 0) return "";
        Cell c = row.getCell(col);
        if (c == null) return "";
        if (c.getCellType() == CellType.NUMERIC) {
            // Numeric cells (e.g. Score column) — format without trailing .0
            double d = c.getNumericCellValue();
            if (d == Math.floor(d) && !Double.isInfinite(d)) return Long.toString((long) d);
            return Double.toString(d);
        }
        return fmt.formatCellValue(c);
    }

    /**
     * Normalises a string for lenient matching: Unicode NFKC, replaces
     * non-breaking spaces, collapses whitespace, trims, lower-cases.
     * Returns {@code ""} for null/blank input.
     */
    private static String normaliseKey(String s) {
        if (s == null) return "";
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC);
        n = n.replace('\u00A0', ' ');
        n = n.replaceAll("\\s+", " ").trim();
        return n.toLowerCase(Locale.ROOT);
    }
}
