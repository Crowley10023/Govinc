package com.govinc.macro.step;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The people a macro e-mail goes to: registered users (by id) and freely entered people (address and optional name).
 * JSON (schema of the interviewees of a macro and of the value of a {@code RECIPIENTS} field):
 * <pre>{"users": [3, 4], "emails": [{"email": "a@example.org", "name": "Pat"}]}</pre>
 * Parsing is strict (unknown properties are rejected) and bounded.
 */
public final class MacroRecipients {

    public static final int MAX_ENTRIES = 100;
    public static final int MAX_NAME = 100;
    public static final int MAX_EMAIL = 254;

    private static final Set<String> TOP = Set.of("users", "emails");
    private static final Set<String> PERSON = Set.of("email", "name");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s,;<>\"()\\[\\]\\\\]+@[^@\\s,;<>\"()\\[\\]\\\\]+\\.[^@\\s,;<>\"()\\[\\]\\\\]+$");

    private MacroRecipients() {
    }

    /** A freely entered person; {@code name} may be null. */
    public record Person(String email, String name) { }

    public record Recipients(List<Long> userIds, List<Person> people) {

        public static final Recipients EMPTY = new Recipients(List.of(), List.of());

        public boolean isEmpty() {
            return userIds.isEmpty() && people.isEmpty();
        }

        public int size() {
            return userIds.size() + people.size();
        }

        /** The JSON document (also the canonical stored form). */
        public ObjectNode toJson() {
            ObjectNode root = JsonNodeFactory.instance.objectNode();
            ArrayNode users = root.putArray("users");
            userIds.forEach(users::add);
            ArrayNode emails = root.putArray("emails");
            for (Person person : people) {
                ObjectNode node = emails.addObject();
                node.put("email", person.email());
                if (person.name() != null) {
                    node.put("name", person.name());
                }
            }
            return root;
        }

        /** The same document as plain maps (for the JSON of the preview). */
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("users", userIds);
            map.put("emails", people.stream().map(person -> {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("email", person.email());
                entry.put("name", person.name());
                return entry;
            }).toList());
            return map;
        }
    }

    /**
     * Strict parse; null / JSON null = nobody.
     *
     * @throws MacroPresetException with a {@code macro.validation.recipients*} key when the document is not valid
     */
    public static Recipients parse(JsonNode node) {
        if (node == null || node.isNull()) {
            return Recipients.EMPTY;
        }
        if (!node.isObject() || hasUnknown(node, TOP)) {
            throw new MacroPresetException("macro.validation.recipientsShape");
        }
        Set<Long> ids = new LinkedHashSet<>();
        JsonNode users = node.get("users");
        if (users != null && !users.isNull()) {
            if (!users.isArray() || users.size() > MAX_ENTRIES) {
                throw tooMany(users);
            }
            for (JsonNode id : users) {
                if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) {
                    throw new MacroPresetException("macro.validation.recipientsShape");
                }
                ids.add(id.longValue());
            }
        }
        Map<String, Person> people = new LinkedHashMap<>();
        JsonNode emails = node.get("emails");
        if (emails != null && !emails.isNull()) {
            if (!emails.isArray() || emails.size() > MAX_ENTRIES) {
                throw tooMany(emails);
            }
            for (JsonNode entry : emails) {
                Person person = person(entry);
                people.putIfAbsent(person.email().toLowerCase(Locale.ROOT), person);
            }
        }
        if (ids.size() + people.size() > MAX_ENTRIES) {
            throw new MacroPresetException("macro.validation.recipientsTooMany", String.valueOf(MAX_ENTRIES));
        }
        return new Recipients(new ArrayList<>(ids), new ArrayList<>(people.values()));
    }

    private static Person person(JsonNode entry) {
        if (!entry.isObject() || hasUnknown(entry, PERSON) || !entry.path("email").isTextual()) {
            throw new MacroPresetException("macro.validation.recipientsShape");
        }
        String email = entry.get("email").textValue().trim();
        if (email.length() > MAX_EMAIL || !EMAIL.matcher(email).matches()) {
            throw new MacroPresetException("macro.validation.recipientEmailInvalid", abbreviate(email));
        }
        String name = null;
        JsonNode nameNode = entry.get("name");
        if (nameNode != null && !nameNode.isNull()) {
            if (!nameNode.isTextual()) {
                throw new MacroPresetException("macro.validation.recipientsShape");
            }
            name = nameNode.textValue().trim();
            if (name.length() > MAX_NAME || name.chars().anyMatch(Character::isISOControl)) {
                throw new MacroPresetException("macro.validation.recipientNameInvalid", String.valueOf(MAX_NAME));
            }
            if (name.isEmpty()) {
                name = null;
            }
        }
        return new Person(email, name);
    }

    private static MacroPresetException tooMany(JsonNode node) {
        return node.isArray()
                ? new MacroPresetException("macro.validation.recipientsTooMany", String.valueOf(MAX_ENTRIES))
                : new MacroPresetException("macro.validation.recipientsShape");
    }

    private static boolean hasUnknown(JsonNode node, Set<String> allowed) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                return true;
            }
        }
        return false;
    }

    private static String abbreviate(String text) {
        return text.length() > 60 ? text.substring(0, 60) + "…" : text;
    }
}
