package com.govinc.assessment.docimport;

import com.govinc.i18n.Messages;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentTextExtractorTest {

    private final DocumentTextExtractor extractor = new DocumentTextExtractor(new Messages(new StaticMessageSource()));

    private static byte[] bytes(XWPFDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.write(out);
        document.close();
        return out.toByteArray();
    }

    @Test
    void wordKeepsHeadingsTablesAndLongTextWithoutCutting() throws IOException {
        XWPFDocument document = new XWPFDocument();
        XWPFParagraph heading = document.createParagraph();
        heading.setStyle("Heading1");
        heading.createRun().setText("Access control policy");
        for (int i = 0; i < 400; i++) {
            XWPFRun run = document.createParagraph().createRun();
            run.setText("Paragraph " + i + " explains how access rights are granted, reviewed and revoked in the organisation.");
        }
        XWPFTable table = document.createTable(2, 2);
        table.getRow(0).getCell(0).setText("Role");
        table.getRow(0).getCell(1).setText("Review cycle");
        table.getRow(1).getCell(0).setText("Administrator");
        table.getRow(1).getCell(1).setText("Quarterly");

        ExtractedDocument result = extractor.extract("policy.docx", bytes(document));

        assertThat(result.text()).startsWith("# Access control policy");
        assertThat(result.text().length()).isGreaterThan(14_000);
        assertThat(result.text()).contains("Paragraph 399 explains").contains("Role | Review cycle").contains("Administrator | Quarterly");
    }

    @Test
    void excelSheetsAreReadAsRows() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Controls");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Topic");
            header.createCell(1).setCellValue("Status");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("Backup");
            row.createCell(1).setCellValue(42);
            workbook.createSheet("Second").createRow(0).createCell(0).setCellValue("Other sheet");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);

            String text = extractor.extract("list.xlsx", out.toByteArray()).text();
            assertThat(text).contains("# Sheet: Controls").contains("Topic | Status").contains("Backup | 42").contains("# Sheet: Second").contains("Other sheet");
        }
    }

    @Test
    void pdfIsReadPageByPageAndReportsThePageCount() throws IOException {
        byte[] pdf;
        try (PDDocument document = new PDDocument()) {
            for (int page = 1; page <= 3; page++) {
                PDPage p = new PDPage();
                document.addPage(p);
                try (PDPageContentStream content = new PDPageContentStream(document, p)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(72, 700);
                    content.showText("Text on page " + page);
                    content.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            pdf = out.toByteArray();
        }
        ExtractedDocument result = extractor.extract("a.pdf", pdf);
        assertThat(result.pages()).isEqualTo(3);
        assertThat(result.text()).contains("[Page 1]").contains("Text on page 2").contains("[Page 3]");
    }

    @Test
    void aPdfWithoutTextGivesAClearMessage() throws IOException {
        byte[] pdf;
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            pdf = out.toByteArray();
        }
        assertThatThrownBy(() -> extractor.extract("scan.pdf", pdf)).isInstanceOf(IOException.class).hasMessageContaining("no extractable text");
    }

    @Test
    void plainTextIsDecodedAsUtf8OrWindows1252() throws IOException {
        assertThat(extractor.extract("a.txt", "Zálohování a šifrování".getBytes(StandardCharsets.UTF_8)).text()).isEqualTo("Zálohování a šifrování");
        assertThat(extractor.extract("b.txt", "Größe der Prüfung".getBytes(Charset.forName("windows-1252"))).text()).isEqualTo("Größe der Prüfung");
    }

    @Test
    void brokenOrEmptyFilesAreReportedInPlainWords() {
        assertThatThrownBy(() -> extractor.extract("x.docx", "not a word file".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IOException.class).hasMessageContaining("not a readable Word document");
        assertThatThrownBy(() -> extractor.extract("empty.txt", new byte[0])).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> extractor.extract("blank.txt", "   \n  ".getBytes(StandardCharsets.UTF_8))).isInstanceOf(IOException.class);
    }
}
