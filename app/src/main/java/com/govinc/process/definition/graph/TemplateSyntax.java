package com.govinc.process.definition.graph;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Syntax of e-mail and task templates: {@code {name}} placeholders from a fixed list, no expressions. A literal brace
 * is not supported, so a stray brace is a syntax error.
 */
public final class TemplateSyntax {

    public static final Set<String> PLACEHOLDERS = Set.of(
            "assessment.name", "assessment.link", "assessment.status", "assessment.catalog", "assessment.orgUnit",
            "assessment.id", "assessment.directLink", "trigger.note",
            "task.title", "task.link", "task.status", "trigger.from", "trigger.to",             "actor.name", "process.name");

    private static final Pattern NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9_.]*");

    private TemplateSyntax() { }

    /** The placeholders used by the template, or the offending text (as {@code Optional} error) when it does not parse. */
    public record Result(Set<String> placeholders, Optional<String> error) {
        public boolean ok() { return error.isEmpty(); }
    }

    public static Result parse(String template) {
        Set<String> found = new LinkedHashSet<>();
        if (template == null) {
            return new Result(found, Optional.empty());
        }
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '}') {
                return new Result(found, Optional.of("}"));
            }
            if (c == '{') {
                int end = template.indexOf('}', i + 1);
                if (end < 0) {
                    return new Result(found, Optional.of(template.substring(i, Math.min(template.length(), i + 20))));
                }
                String name = template.substring(i + 1, end);
                if (!NAME.matcher(name).matches() || !PLACEHOLDERS.contains(name)) {
                    return new Result(found, Optional.of("{" + name + "}"));
                }
                found.add(name);
                i = end + 1;
            } else {
                i++;
            }
        }
        return new Result(found, Optional.empty());
    }
}
