package com.govinc.assessment;

import com.itextpdf.text.BaseColor;
import com.itextpdf.text.Font;
import com.itextpdf.text.pdf.BaseFont;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fonts of the PDF report. The built-in Helvetica only has the Western European code page (enough for English, German,
 * French and Spanish); languages with other letters (Czech: ě č ř ů ď ť ň) get the embedded DejaVu Sans
 * (src/main/resources/fonts, free license in DejaVu-LICENSE.txt) so that diacritics render correctly.
 */
final class PdfFonts {

    private static final Set<String> WESTERN = Set.of("en", "de", "fr", "es", "it", "pt", "nl");
    private static final ConcurrentHashMap<String, BaseFont> CACHE = new ConcurrentHashMap<>();

    private final boolean unicode;

    private PdfFonts(boolean unicode) {
        this.unicode = unicode;
    }

    static PdfFonts forLocale(Locale locale) {
        return new PdfFonts(locale != null && !locale.getLanguage().isEmpty() && !WESTERN.contains(locale.getLanguage()));
    }

    Font get(float size, int style) {
        return get(size, style, null);
    }

    Font get(float size, int style, BaseColor color) {
        if (!unicode) {
            return color == null ? new Font(Font.FontFamily.HELVETICA, size, style) : new Font(Font.FontFamily.HELVETICA, size, style, color);
        }
        try {
            BaseFont base = base(style);
            // the style is carried by the font file, so it is not applied a second time
            return color == null ? new Font(base, size, Font.NORMAL) : new Font(base, size, Font.NORMAL, color);
        } catch (IOException | com.itextpdf.text.DocumentException e) {
            return color == null ? new Font(Font.FontFamily.HELVETICA, size, style) : new Font(Font.FontFamily.HELVETICA, size, style, color);
        }
    }

    private static BaseFont base(int style) throws IOException, com.itextpdf.text.DocumentException {
        boolean bold = (style & Font.BOLD) != 0;
        boolean italic = (style & Font.ITALIC) != 0;
        String file = "DejaVuSans" + (bold ? "-Bold" : "") + (italic ? (bold ? "Oblique" : "-Oblique") : "") + ".ttf";
        BaseFont cached = CACHE.get(file);
        if (cached != null) return cached;
        try (InputStream in = PdfFonts.class.getResourceAsStream("/fonts/" + file)) {
            if (in == null) throw new IOException("font resource missing: " + file);
            BaseFont created = BaseFont.createFont(file, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, in.readAllBytes(), null);
            CACHE.put(file, created);
            return created;
        }
    }
}
