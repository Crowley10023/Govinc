package com.govinc.util;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tiny allow-list sanitiser for AI generated rich text (management summary): keeps only a handful of
 * formatting tags without attributes and escapes everything else, so the result can be rendered
 * with th:utext / innerHTML. Available in templates as {@code @htmlSanitizer}.
 */
@Component("htmlSanitizer")
public class HtmlSanitizer {

    private static final Set<String> ALLOWED = Set.of("p", "br", "ul", "ol", "li", "strong", "em", "h3", "h4", "h5");
    private static final Pattern DROP_BLOCKS = Pattern.compile(
            "<(script|style|iframe|object|embed|svg|math|noscript|template)\\b[\\s\\S]*?(</\\1\\s*>|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMMENTS = Pattern.compile("<!--[\\s\\S]*?(-->|$)");
    private static final Pattern TAG = Pattern.compile("<(/?)([a-zA-Z][a-zA-Z0-9]*)[^<>]*>");
    private static final Pattern BARE_AMPERSAND = Pattern.compile("&(?!(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z][a-zA-Z0-9]{1,31});)");
    private static final Pattern FENCE = Pattern.compile("^\\s*```[a-zA-Z]*\\s*|\\s*```\\s*$");

    public String sanitize(String html) {
        return sanitizeSummary(html);
    }

    /** Returns safe HTML (allow-listed tags only, balanced); plain text keeps its line breaks. */
    public static String sanitizeSummary(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String src = FENCE.matcher(html.replace("\r\n", "\n").replace('\r', '\n')).replaceAll("");
        src = DROP_BLOCKS.matcher(src).replaceAll("");
        src = COMMENTS.matcher(src).replaceAll("");
        StringBuilder out = new StringBuilder(src.length() + 16);
        Deque<String> open = new ArrayDeque<>();
        Matcher m = TAG.matcher(src);
        int last = 0;
        boolean hasTags = false;
        while (m.find()) {
            appendText(out, src.substring(last, m.start()));
            last = m.end();
            String name = m.group(2).toLowerCase(Locale.ROOT);
            if (!ALLOWED.contains(name)) {
                continue;
            }
            hasTags = true;
            boolean closing = !m.group(1).isEmpty();
            if ("br".equals(name)) {
                if (!closing) out.append("<br>");
            } else if (!closing) {
                open.push(name);
                out.append('<').append(name).append('>');
            } else if (open.contains(name)) {
                while (!open.isEmpty()) {
                    String top = open.pop();
                    out.append("</").append(top).append('>');
                    if (top.equals(name)) break;
                }
            }
        }
        appendText(out, src.substring(last));
        while (!open.isEmpty()) {
            out.append("</").append(open.pop()).append('>');
        }
        String result = out.toString().trim();
        return hasTags ? result : result.replace("\n", "<br>");
    }

    /** Visible text of a (possibly HTML) summary: tags removed, entities decoded, blocks separated by line breaks. */
    public static String toPlainText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String s = sanitizeSummary(html)
                .replaceAll("(?i)<br>|</p>|</li>|</h[345]>|</ul>|</ol>", "\n")
                .replaceAll("(?i)<li>", "- ")
                .replaceAll("<[^>]+>", "")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&");
        return s.replaceAll("\n{3,}", "\n\n").trim();
    }

    private static void appendText(StringBuilder out, String text) {
        out.append(BARE_AMPERSAND.matcher(text).replaceAll("&amp;").replace("<", "&lt;").replace(">", "&gt;"));
    }
}
