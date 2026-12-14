package com.govinc.assessment.docimport;

import com.govinc.i18n.Messages;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts the complete text of an uploaded document: PDF (per page), Word (headings, tables, headers and footers),
 * Excel (all sheets) and plain text. Headings are kept as structure markers ("# Title") so that later steps can cut the
 * text along sections and the AI can name the section a statement comes from. There is no length limit here.
 */
@Component
public class DocumentTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(DocumentTextExtractor.class);
    private static final Pattern HEADING = Pattern.compile("(?i)(heading|berschrift|nadpis|t.tulo|titre|rubrik)\\s*([1-9])");
    private static final Pattern TITLE = Pattern.compile("(?i)^(title|titel|titre|n.zev|t.tulo)$");

    private final Messages msg;

    public DocumentTextExtractor(Messages msg) {
        this.msg = msg;
    }

    public ExtractedDocument extract(String fileName, byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException(msg.getOrDefault("srv.assessment.import.noFile", "No file uploaded."));
        }
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        ExtractedDocument document;
        if (lower.endsWith(".pdf")) document = guarded("PDF", () -> pdf(data));
        else if (lower.endsWith(".docx")) document = guarded("Word", () -> docx(data));
        else if (lower.endsWith(".doc")) document = guarded("Word", () -> doc(data));
        else if (lower.endsWith(".xlsx") || lower.endsWith(".xls")) document = guarded("Excel", () -> excel(data));
        else document = new ExtractedDocument(decode(data), -1);

        String text = clean(document.text());
        if (text.isBlank()) {
            String key = lower.endsWith(".pdf") ? "srv.assessment.import.noTextPdf" : "srv.assessment.import.noText";
            String fallback = lower.endsWith(".pdf")
                    ? "The PDF contains no extractable text (a scanned document?). Scanned documents are not supported."
                    : "Could not extract any text from {0}";
            throw new IOException(msg.getOrDefault(key, fallback, String.valueOf(fileName)));
        }
        return new ExtractedDocument(text, document.pages());
    }

    /** Parser failures (corrupt or renamed files) carry library jargon: the user gets a plain sentence instead. */
    private ExtractedDocument guarded(String kind, Callable<ExtractedDocument> parser) throws IOException {
        try {
            return parser.call();
        } catch (IOException e) {
            throw e;
        } catch (Exception | NoClassDefFoundError e) {
            log.debug("[import] {} file unreadable: {}", kind, e.getMessage());
            throw new IOException(msg.getOrDefault("srv.assessment.import.unreadable", "The file is not a readable {0} document.", kind));
        }
    }

    private ExtractedDocument pdf(byte[] data) throws IOException {
        StringBuilder out = new StringBuilder();
        try (PDDocument document = Loader.loadPDF(data)) {
            int pages = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document).strip();
                if (text.isEmpty()) continue;
                out.append("\n[Page ").append(page).append("]\n").append(text).append('\n');
            }
            return new ExtractedDocument(out.toString(), pages);
        }
    }

    private ExtractedDocument docx(byte[] data) throws IOException {
        StringBuilder out = new StringBuilder();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(data))) {
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    appendParagraph(out, document, paragraph);
                } else if (element instanceof XWPFTable table) {
                    appendTable(out, table);
                }
            }
            XWPFHeaderFooterPolicy policy = document.getHeaderFooterPolicy();
            if (policy != null) {
                Set<String> extras = new LinkedHashSet<>();
                for (XWPFHeaderFooter part : new XWPFHeaderFooter[] {
                        policy.getDefaultHeader(), policy.getFirstPageHeader(), policy.getEvenPageHeader(),
                        policy.getDefaultFooter(), policy.getFirstPageFooter(), policy.getEvenPageFooter() }) {
                    if (part != null && part.getText() != null && !part.getText().isBlank()) extras.add(part.getText().strip());
                }
                if (!extras.isEmpty()) {
                    out.append("\n[Header/Footer]\n");
                    extras.forEach(e -> out.append(e).append('\n'));
                }
            }
        }
        return new ExtractedDocument(out.toString(), -1);
    }

    private void appendParagraph(StringBuilder out, XWPFDocument document, XWPFParagraph paragraph) {
        String text = paragraph.getText();
        if (text == null || text.isBlank()) return;
        int level = headingLevel(document, paragraph);
        if (level > 0) {
            out.append("\n").append("#".repeat(level)).append(' ').append(text.strip()).append('\n');
        } else {
            out.append(text.strip()).append('\n');
        }
    }

    private void appendTable(StringBuilder out, XWPFTable table) {
        out.append('\n');
        for (XWPFTableRow row : table.getRows()) {
            StringBuilder line = new StringBuilder();
            for (XWPFTableCell cell : row.getTableCells()) {
                if (line.length() > 0) line.append(" | ");
                line.append(cell.getText().replaceAll("\\s+", " ").strip());
            }
            if (line.toString().replace("|", "").isBlank()) continue;
            out.append(line).append('\n');
        }
        out.append('\n');
    }

    private static int headingLevel(XWPFDocument document, XWPFParagraph paragraph) {
        String styleId = paragraph.getStyleID();
        if (styleId == null) return 0;
        String name = styleId;
        try {
            XWPFStyle style = document.getStyles() == null ? null : document.getStyles().getStyle(styleId);
            if (style != null && style.getName() != null) name = style.getName();
        } catch (RuntimeException ignored) {
            // style lookup is best effort
        }
        for (String candidate : new String[] { name, styleId }) {
            Matcher m = HEADING.matcher(candidate);
            if (m.find()) return Math.min(6, Integer.parseInt(m.group(2)));
            if (TITLE.matcher(candidate.strip()).matches()) return 1;
        }
        return 0;
    }

    private ExtractedDocument doc(byte[] data) throws IOException {
        try (HWPFDocument document = new HWPFDocument(new ByteArrayInputStream(data));
             WordExtractor extractor = new WordExtractor(document)) {
            StringBuilder out = new StringBuilder();
            for (String paragraph : extractor.getParagraphText()) {
                if (paragraph != null && !paragraph.isBlank()) out.append(paragraph.strip()).append('\n');
            }
            String header = extractor.getHeaderText();
            String footer = extractor.getFooterText();
            if ((header != null && !header.isBlank()) || (footer != null && !footer.isBlank())) {
                out.append("\n[Header/Footer]\n");
                if (header != null) out.append(header.strip()).append('\n');
                if (footer != null) out.append(footer.strip()).append('\n');
            }
            return new ExtractedDocument(out.toString(), -1);
        }
    }

    private ExtractedDocument excel(byte[] data) throws IOException {
        StringBuilder out = new StringBuilder();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(data))) {
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            for (Sheet sheet : workbook) {
                out.append("\n# Sheet: ").append(sheet.getSheetName()).append('\n');
                for (Row row : sheet) {
                    StringBuilder line = new StringBuilder();
                    boolean any = false;
                    for (Cell cell : row) {
                        String value = cellText(formatter, evaluator, cell);
                        if (line.length() > 0 || cell.getColumnIndex() > 0) line.append(" | ");
                        line.append(value);
                        if (!value.isBlank()) any = true;
                    }
                    if (any) out.append(line.toString().strip()).append('\n');
                }
            }
        }
        return new ExtractedDocument(out.toString(), -1);
    }

    private static String cellText(DataFormatter formatter, FormulaEvaluator evaluator, Cell cell) {
        try {
            return formatter.formatCellValue(cell, evaluator).replaceAll("\\s+", " ").strip();
        } catch (RuntimeException e) {
            try {
                return formatter.formatCellValue(cell).replaceAll("\\s+", " ").strip();
            } catch (RuntimeException ignored) {
                return "";
            }
        }
    }

    /** UTF-8 when valid, else Windows-1252 (typical for text saved by older Windows tools). */
    static String decode(byte[] data) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            return new String(data, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    /** Normalises line breaks and blanks, removes control characters and collapses runs of empty lines. */
    static String clean(String text) {
        if (text == null) return "";
        String cleaned = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ')
                .replaceAll("[\\p{Cntrl}&&[^\n\t]]", "")
                .replaceAll("[ \t]+\n", "\n")
                .replaceAll("\n{3,}", "\n\n");
        return cleaned.strip();
    }
}
