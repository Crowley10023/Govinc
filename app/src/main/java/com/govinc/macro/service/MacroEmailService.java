package com.govinc.macro.service;

import com.govinc.i18n.MailDraftLanguage;
import com.govinc.i18n.Messages;
import com.govinc.macro.step.EmailContent;
import com.govinc.util.OpenAIUtil;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text of macro e-mails (CR-007 section 1a): the AI draft and the rendering of the plain text with placeholders.
 * Both the AI and a person write plain text; rendering escapes it, so neither can inject markup (D12). The link is
 * added by the application.
 */
@Service
public class MacroEmailService {

    public static final String RECIPIENT_NAME = "recipientName";
    public static final String ASSESSMENT_NAME = "assessmentName";
    public static final String ASSESSMENT_LINK = "assessmentLink";
    public static final String SENDER_NAME = "senderName";
    public static final List<String> PLACEHOLDERS = List.of(RECIPIENT_NAME, ASSESSMENT_NAME, ASSESSMENT_LINK, SENDER_NAME);

    private static final Pattern TOKEN = Pattern.compile("\\{(recipientName|assessmentName|assessmentLink|senderName)}");

    /** Subject and text of a draft (plain text with placeholders). */
    public record Draft(String subject, String body) { }

    @Autowired
    private OpenAIUtil openAI;
    @Autowired
    private Messages msg;

    // ---------------------------------------------------------------- AI draft

    /**
     * Lets the AI write subject and text for the assessment about to be created, in the language of the current user,
     * with the placeholders {@code {recipientName}}, {@code {assessmentLink}} and {@code {senderName}}.
     *
     * @throws MacroRequestException (UNAVAILABLE) when no AI provider can answer
     */
    public Draft draft(String purpose, String assessmentName, String catalogName) {
        String answer;
        try {
            answer = OpenAIUtil.requireUsable(openAI.askAI(buildPrompt(purpose, assessmentName, catalogName), false));
        } catch (OpenAIUtil.AiUnavailableException e) {
            throw new MacroRequestException(MacroRequestException.Kind.UNAVAILABLE, "macro.error.aiUnavailable");
        }
        String subject = null;
        String body = answer;
        try {
            String cleaned = answer.trim();
            if (cleaned.startsWith("```")) {
                int start = cleaned.indexOf('\n') + 1;
                int end = cleaned.lastIndexOf("```");
                if (end > start) {
                    cleaned = cleaned.substring(start, end).trim();
                }
            }
            JSONObject json = new JSONObject(cleaned);
            subject = json.optString("subject", null);
            body = json.optString("body", answer);
        } catch (Exception notJson) {
            // the raw answer is used as text
        }
        if (subject == null || subject.isBlank()) {
            subject = EmailContent.PURPOSE_CHECKING.equals(purpose)
                    ? msg.get("mail.draft.assessment.subject.checking", assessmentName)
                    : msg.get("mail.draft.assessment.subject.assessment", assessmentName);
        }
        return new Draft(clip(plain(subject).replaceAll("\\s+", " ").trim(), EmailContent.MAX_SUBJECT),
                clip(plain(body).trim(), EmailContent.MAX_BODY));
    }

    private String buildPrompt(String purpose, String assessmentName, String catalogName) {
        boolean checking = EmailContent.PURPOSE_CHECKING.equals(purpose);
        StringBuilder prompt = new StringBuilder();
        prompt.append(checking
                ? "Write a professional and concise e-mail inviting the recipient to review and check the results of a completed security assessment.\n"
                : "Write a professional and motivating e-mail inviting the recipient to participate in a security assessment.\n");
        prompt.append("Assessment name: ").append(assessmentName).append('\n');
        if (catalogName != null && !catalogName.isBlank()) {
            prompt.append("Security catalog: ").append(catalogName).append('\n');
        }
        prompt.append("\nOutput rules for the e-mail text:\n")
                .append("- Plain text only: no HTML and no markdown.\n")
                .append("- Use the placeholder {recipientName} in the salutation; it is replaced for every recipient by the name of that person.\n")
                .append("- Put the placeholder {assessmentLink} on a line of its own where the recipient should open the assessment; it is replaced by a link.\n")
                .append("- Sign off with {senderName}.\n")
                .append("- Do not use any other placeholder and do not invent names or links.\n");
        prompt.append(checking
                ? "The e-mail should thank the recipient for the involvement, invite them to review the results via the link, ask them to verify correctness and give feedback, and be polite and professional.\n"
                : "The e-mail should explain the purpose of the assessment briefly, ask the recipient to complete their part via the link, mention the importance of timely completion, and be polite and professional.\n");
        prompt.append(MailDraftLanguage.promptInstruction(LocaleContextHolder.getLocale()));
        prompt.append("Return ONLY a JSON object with two keys: \"subject\" and \"body\". No markdown, no code fences.");
        return prompt.toString();
    }

    /** Drops markup an AI may have written despite the rules. */
    private static String plain(String text) {
        return text.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</p>", "\n\n").replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">");
    }

    private static String clip(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }

    // ---------------------------------------------------------------- rendering

    /** A subject line: placeholders replaced by their plain values, line breaks removed. */
    public static String renderSubject(String template, Map<String, String> values) {
        Matcher matcher = TOKEN.matcher(template == null ? "" : template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(values.getOrDefault(matcher.group(1), "")));
        }
        matcher.appendTail(out);
        String subject = out.toString().replaceAll("[\\r\\n]+", " ").trim();
        return clip(subject, EmailContent.MAX_SUBJECT);
    }

    /**
     * The HTML body: the text is escaped, line breaks stay (the mail service turns them into {@code <br/>}), the
     * placeholders are replaced by their escaped values and {@code {assessmentLink}} by a hyperlink; a text without the
     * link placeholder gets the link appended.
     */
    public static String renderBody(String template, Map<String, String> values, String linkUrl, String linkLabel) {
        String text = template == null ? "" : template.replace("\r\n", "\n").replace('\r', '\n');
        Matcher matcher = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        int last = 0;
        boolean hasLink = false;
        while (matcher.find()) {
            out.append(escape(text.substring(last, matcher.start())));
            if (ASSESSMENT_LINK.equals(matcher.group(1))) {
                out.append(anchor(linkUrl, linkLabel));
                hasLink = true;
            } else {
                out.append(escape(values.getOrDefault(matcher.group(1), "")));
            }
            last = matcher.end();
        }
        out.append(escape(text.substring(last)));
        if (!hasLink) {
            out.append("\n\n").append(anchor(linkUrl, linkLabel));
        }
        return out.toString();
    }

    private static String anchor(String url, String label) {
        return "<a href=\"" + escape(url) + "\">" + escape(label) + "</a>";
    }

    public static String escape(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** Values of the placeholders of one recipient. */
    public static Map<String, String> values(String recipientName, String assessmentName, String linkUrl, String senderName) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(RECIPIENT_NAME, recipientName);
        values.put(ASSESSMENT_NAME, assessmentName);
        values.put(ASSESSMENT_LINK, linkUrl);
        values.put(SENDER_NAME, senderName);
        return values;
    }
}
