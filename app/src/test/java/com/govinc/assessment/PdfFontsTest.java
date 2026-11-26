package com.govinc.assessment;

import com.itextpdf.text.Document;
import com.itextpdf.text.Font;
import com.itextpdf.text.Paragraph;
import com.itextpdf.text.pdf.PdfWriter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class PdfFontsTest {

    private static String roundTrip(Locale locale, String text) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document();
        PdfWriter.getInstance(document, out);
        document.open();
        PdfFonts fonts = PdfFonts.forLocale(locale);
        document.add(new Paragraph(text, fonts.get(12, Font.NORMAL)));
        document.add(new Paragraph(text, fonts.get(12, Font.BOLD)));
        document.add(new Paragraph(text, fonts.get(12, Font.BOLDITALIC)));
        document.close();
        try (PDDocument pdf = Loader.loadPDF(out.toByteArray())) {
            return new PDFTextStripper().getText(pdf);
        }
    }

    @Test
    void czechDiacriticsSurviveInThePdf() throws Exception {
        String text = "Příliš žluťoučký kůň úpěl ďábelské ódy ňuf";
        assertThat(roundTrip(Locale.forLanguageTag("cs"), text)).contains(text);
    }

    @Test
    void spanishAndOtherWesternLanguagesKeepTheBuiltInFont() throws Exception {
        String text = "¿Qué señal envía el ñandú? ¡Más información! Größe, Zugriffsrechte, élève";
        assertThat(roundTrip(Locale.forLanguageTag("es"), text)).contains(text);
        assertThat(roundTrip(Locale.GERMAN, "Größe und Prüfung")).contains("Größe und Prüfung");
    }
}
