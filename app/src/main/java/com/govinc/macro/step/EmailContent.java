package com.govinc.macro.step;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The content of a macro e-mail: written by the AI ({@code source AI}, {@code purpose} tells which mail; subject and
 * text are the draft the user saw in the wizard and are optional in a preset) or by a person ({@code source USER}).
 * The text is plain text with the placeholders of {@code MacroEmailService}.
 * <pre>{"source": "AI", "purpose": "assessment", "subject": "...", "body": "..."}</pre>
 */
public record EmailContent(Source source, String purpose, String subject, String body) {

    public enum Source { AI, USER }

    public static final String PURPOSE_ASSESSMENT = "assessment";
    public static final String PURPOSE_CHECKING = "checking";
    public static final int MAX_SUBJECT = 200;
    public static final int MAX_BODY = 8000;

    private static final Set<String> KEYS = Set.of("source", "purpose", "subject", "body");

    public boolean hasText() {
        return subject != null && !subject.isBlank() && body != null && !body.isBlank();
    }

    /** @throws MacroPresetException with a {@code macro.validation.content*} key when the document is not valid */
    public static EmailContent parse(JsonNode node) {
        if (node == null || !node.isObject() || hasUnknown(node)) {
            throw new MacroPresetException("macro.validation.contentShape");
        }
        Source source;
        try {
            source = Source.valueOf(node.path("source").asText(""));
        } catch (IllegalArgumentException e) {
            throw new MacroPresetException("macro.validation.contentShape");
        }
        String purpose = text(node, "purpose", 20);
        if (source == Source.AI) {
            purpose = purpose == null ? PURPOSE_ASSESSMENT : purpose;
            if (!PURPOSE_ASSESSMENT.equals(purpose) && !PURPOSE_CHECKING.equals(purpose)) {
                throw new MacroPresetException("macro.validation.contentShape");
            }
        } else {
            purpose = null;
        }
        return new EmailContent(source, purpose, blankToNull(text(node, "subject", MAX_SUBJECT)), blankToNull(text(node, "body", MAX_BODY)));
    }

    public ObjectNode toJson() {
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("source", source.name());
        if (purpose != null) {
            root.put("purpose", purpose);
        }
        if (subject != null) {
            root.put("subject", subject);
        }
        if (body != null) {
            root.put("body", body);
        }
        return root;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("source", source.name());
        map.put("purpose", purpose);
        map.put("subject", subject);
        map.put("body", body);
        return map;
    }

    private static String text(JsonNode node, String name, int max) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new MacroPresetException("macro.validation.contentShape");
        }
        String text = value.textValue().trim();
        if (text.length() > max) {
            throw new MacroPresetException("macro.validation.contentTooLong", name, String.valueOf(max));
        }
        return text;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static boolean hasUnknown(JsonNode node) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            if (!KEYS.contains(names.next())) {
                return true;
            }
        }
        return false;
    }
}
