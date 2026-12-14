package com.govinc.assessment;

import com.govinc.i18n.Messages;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Message keys and English texts of the assessment Excel export that the Excel re-import has to recognise.
 * The export is written in the request locale; the import accepts the labels of every supported language.
 */
final class AssessmentExcelLabels {

    /** Column headers in export order: { message key, English text }. */
    static final String[][] COLUMNS = {
            { "report.excel.col.domain", "Domain" },
            { "report.excel.col.reference", "Reference" },
            { "report.excel.col.controlName", "Control Name" },
            { "report.excel.col.description", "Description" },
            { "report.excel.col.answer", "Answer" },
            { "report.excel.col.score", "Score (%)" },
            { "report.excel.col.source", "Source" },
            { "report.excel.col.comment", "Comment" }
    };

    static final String SOURCE_OVERRIDE_KEY = "report.excel.source.override";
    static final String SOURCE_OVERRIDE = "Override";
    static final String SOURCE_INHERITED_KEY = "report.excel.source.inherited";
    static final String SOURCE_INHERITED = "Inherited from: {0}";

    private static final String SENTINEL = "\u0001";

    private AssessmentExcelLabels() {
    }

    /** Text of {@code key} in every given locale plus the English default; unknown keys are skipped. */
    static Set<String> variants(Messages msg, Collection<Locale> locales, String key, String english, Object... args) {
        Set<String> out = new LinkedHashSet<>();
        out.add(english);
        for (Locale locale : locales) {
            String text = msg.get(locale, key, args);
            if (text != null && !text.equals(key)) out.add(text);
        }
        return out;
    }

    /** Fixed text that precedes the argument in a message such as "Inherited from: {0}". */
    static Set<String> prefixesBeforeArgument(Messages msg, Collection<Locale> locales, String key, String english) {
        Set<String> out = new LinkedHashSet<>();
        for (String text : variants(msg, locales, key, english, SENTINEL)) {
            int idx = text.indexOf(SENTINEL);
            if (idx < 0) idx = text.indexOf("{0}");
            out.add(idx >= 0 ? text.substring(0, idx) : text);
        }
        return out;
    }
}
