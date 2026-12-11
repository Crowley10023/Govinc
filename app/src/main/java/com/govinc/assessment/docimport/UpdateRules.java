package com.govinc.assessment.docimport;

import com.govinc.assessment.AssessmentControlAnswer;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure server rules of the update run (CR-008 sections 1.1, 1.2 and 1.4): which answer is written, how the rewritten comment
 * is validated and how the dated log note is appended. The AI only proposes; this class decides.
 */
public final class UpdateRules {

    /** Numbered placeholder of a masked person name or e-mail address. */
    public static final Pattern PLACEHOLDER = Pattern.compile("\\[person-\\d+]");
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"'\\]\\[)(]+");
    private static final int MAX_COMMENT = AssessmentControlAnswer.COMMENT_MAX_LENGTH;
    /** Room kept free when the AI is asked to condense a comment, so the log note always fits. */
    private static final int SAFETY_MARGIN = 20;

    private UpdateRules() {
    }

    /** Localised pieces of the log note (built by the caller in the language of the user who started the run). */
    public interface Labels {
        /** Heading of the log block, e.g. "Document analysis, 2026-12-10:". */
        String header();

        String answerChanged(String oldName, String newName);

        String noAnswer();

        String defaultNote();

        String sourcesLabel();
    }

    /**
     * Run-wide inputs of a decision.
     *
     * @param verifiedUrls     normalised URL -&gt; original URL of the sources the provider reported (internet runs)
     * @param restore          placeholder -&gt; original text (names and e-mail addresses masked in the request)
     * @param sentPlaceholders placeholders that appeared in the request for this control
     * @param sourcesConflict  the document findings contradict each other
     */
    public record Context(ImportSettings importSettings, SourceUpdateSettings updateSettings, Map<Long, DocumentAnalyzer.AnswerInfo> answers,
                          boolean web, Map<String, String> verifiedUrls, Map<String, String> restore,
                          Set<String> sentPlaceholders, boolean sourcesConflict, Labels labels) {
    }

    /**
     * Decision for one control.
     *
     * @param write         the control is written (newComment / newAnswerId)
     * @param newAnswerId   new answer, null = keep
     * @param newComment    complete comment to store (rewrite + log block), null when nothing is written
     * @param logNote       the note that was appended (without heading)
     * @param reason        code explaining why nothing / less was written (see the result list texts), may be null
     * @param needsCondense the final comment exceeds the limit: ask the AI once to condense {@code condenseBody} to at most
     *                      {@code condenseTo} characters and decide again
     */
    public record Decision(UpdateStatus status, boolean write, Long newAnswerId, String newComment, String logNote,
                           String reason, boolean needsCondense, String condenseBody, int condenseTo) {

        static Decision of(UpdateStatus status, String reason) {
            return new Decision(status, false, null, null, null, reason, false, null, 0);
        }
    }

    public static Decision decide(ControlState state, CompiledControl raw, Context ctx, boolean condensed) {
        if (state.notApplicable()) return Decision.of(UpdateStatus.SKIPPED, "NOT_APPLICABLE");
        String current = state.commentOrEmpty();

        // Internet: a statement without a citation the provider reported is dropped
        Map<String, String> mine = new LinkedHashMap<>();
        if (ctx.web()) {
            for (String source : raw.sources() == null ? List.<String>of() : raw.sources()) {
                String key = normalizeUrl(source);
                if (ctx.verifiedUrls().containsKey(key)) mine.put(key, ctx.verifiedUrls().get(key));
            }
            if (mine.isEmpty()) return Decision.of(UpdateStatus.UNCHANGED, "NO_CITATION");
        }

        // Answer
        DocumentAnalyzer.AnswerInfo target = raw.answerId() == null ? null : ctx.answers().get(raw.answerId());
        boolean differs = target != null && !Objects.equals(target.id(), state.answerId());
        boolean conflict = ctx.sourcesConflict() || raw.conflict();
        Long newAnswer = null;
        String reason = null;
        if (differs) {
            if (state.answerLocked()) reason = "ANSWER_LOCKED";
            else if (conflict) reason = "CONFLICT";
            else if (raw.confidence() < ctx.importSettings().highConfidence()) reason = "LOW_CONFIDENCE";
            else newAnswer = target.id();
        }

        // Comment: the AI's complete rewrite, validated
        String body = current;
        if (raw.comment() != null) {
            if (unknownPlaceholder(raw.comment(), ctx) || unknownPlaceholder(nz(raw.logNote()), ctx)) {
                return Decision.of(UpdateStatus.REWRITE_REJECTED, "UNKNOWN_PLACEHOLDER");
            }
            body = restore(raw.comment(), ctx.restore()).strip();
        }
        String normalizedBody = normalize(body);
        String normalizedCurrent = normalize(current);
        boolean commentUnchanged = raw.comment() == null || normalizedBody.equals(normalizedCurrent)
                || (!normalizedBody.isEmpty() && normalizedCurrent.startsWith(normalizedBody));
        if (!commentUnchanged) {
            if (normalizedBody.isEmpty()) return Decision.of(UpdateStatus.REWRITE_REJECTED, "EMPTY_REWRITE");
            boolean explained = raw.shortenedReason() != null && !raw.shortenedReason().isBlank();
            if (!normalizedCurrent.isEmpty() && body.length() < ctx.updateSettings().minCommentRatio() * current.length() && !explained) {
                return Decision.of(UpdateStatus.REWRITE_REJECTED, "TOO_SHORT");
            }
            if (ctx.web() && !citationsAreVerified(body, current, mine, ctx)) {
                return Decision.of(UpdateStatus.REWRITE_REJECTED, "UNVERIFIED_URL");
            }
        }

        if (newAnswer == null && commentUnchanged) {
            return Decision.of(conflict ? UpdateStatus.CONFLICT : UpdateStatus.UNCHANGED, reason == null ? "NOTHING_NEW" : reason);
        }

        String base = commentUnchanged ? current.stripTrailing() : body;
        String note = note(state, raw, newAnswer, ctx, mine);
        String block = ctx.labels().header() + "\n" + note;
        String finalText = base.isBlank() ? block : base + "\n\n" + block;
        if (finalText.length() > MAX_COMMENT) {
            if (condensed) return Decision.of(UpdateStatus.REWRITE_REJECTED, "TOO_LONG");
            int room = MAX_COMMENT - block.length() - 2 - SAFETY_MARGIN;
            if (room < 200) return Decision.of(UpdateStatus.REWRITE_REJECTED, "TOO_LONG");
            return new Decision(null, false, newAnswer, null, note, reason, true, base, room);
        }
        UpdateStatus status = newAnswer != null ? UpdateStatus.ANSWER_CHANGED : conflict ? UpdateStatus.CONFLICT : UpdateStatus.COMMENT_UPDATED;
        return new Decision(status, true, newAnswer, finalText, note, reason, false, null, 0);
    }

    private static String note(ControlState state, CompiledControl raw, Long newAnswer, Context ctx, Map<String, String> sources) {
        StringBuilder text = new StringBuilder();
        if (newAnswer != null) {
            String oldName = state.answerName() == null || state.answerName().isBlank() ? ctx.labels().noAnswer() : state.answerName();
            text.append(ctx.labels().answerChanged(oldName, ctx.answers().get(newAnswer).name())).append(' ');
        }
        String ai = raw.logNote() == null || raw.logNote().isBlank()
                ? ctx.labels().defaultNote()
                : restore(raw.logNote(), ctx.restore()).replaceAll("\\s+", " ").strip();
        text.append(ai);
        String note = ProposalRules.truncate(text.toString(), ctx.importSettings().maxCommentChars());
        if (ctx.web() && !sources.isEmpty()) {
            note += "\n" + ctx.labels().sourcesLabel() + " " + String.join(" ", sources.values());
        }
        return note;
    }

    private static boolean citationsAreVerified(String body, String current, Map<String, String> mine, Context ctx) {
        Set<String> inBody = urls(body);
        if (inBody.stream().noneMatch(mine::containsKey)) return false;
        Set<String> inCurrent = urls(current);
        for (String url : inBody) {
            if (!inCurrent.contains(url) && !ctx.verifiedUrls().containsKey(url)) return false;
        }
        return true;
    }

    private static boolean unknownPlaceholder(String text, Context ctx) {
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            if (!ctx.sentPlaceholders().contains(m.group())) return true;
        }
        return false;
    }

    /** Puts the original names and e-mail addresses back for the placeholders of the request. */
    public static String restore(String text, Map<String, String> restore) {
        if (text == null || restore == null || restore.isEmpty()) return text;
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String original = restore.get(m.group());
            m.appendReplacement(out, Matcher.quoteReplacement(original == null ? m.group() : original));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Normalised URLs found in a text. */
    public static Set<String> urls(String text) {
        Set<String> result = new HashSet<>();
        Matcher m = URL.matcher(text == null ? "" : text);
        while (m.find()) result.add(normalizeUrl(m.group()));
        return result;
    }

    /** Case-insensitive URL without fragment, trailing slash and trailing punctuation: the form used to compare URLs. */
    public static String normalizeUrl(String url) {
        if (url == null) return "";
        String value = url.strip().replaceAll("[.,;:!?]+$", "");
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        return value.replaceAll("/+$", "").toLowerCase(Locale.ROOT);
    }

    /** Whitespace-collapsed text for comparing comments. */
    public static String normalize(String text) {
        return text == null ? "" : text.replaceAll("[\\s\\u00A0]+", " ").strip();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
