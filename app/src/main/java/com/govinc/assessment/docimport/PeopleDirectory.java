package com.govinc.assessment.docimport;

import com.govinc.user.ExternalInterviewee;
import com.govinc.user.ExternalIntervieweeRepository;
import com.govinc.user.UserRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The people known to the installation (users, which includes interviewees and org unit leaders, and external
 * interviewees): used to reject free text with personal data and to mask names and e-mail addresses in comments before
 * they are sent to a provider with web search (CR-008 section 1.4).
 *
 * <p>This is a safeguard, not a guarantee: names of people who are not in the installation cannot be recognised, and a first
 * name that is also an ordinary word is only matched together with the last name when masking.</p>
 */
@Component
public class PeopleDirectory {

    private static final Pattern EMAIL = Pattern.compile("[\\p{L}\\p{N}._%+\\-]+@[\\p{L}\\p{N}.\\-]+\\.\\p{L}{2,}");
    /** Shortest first or last name that counts as a name on its own in a free text. */
    private static final int MIN_NAME_PART = 3;

    private final UserRepository userRepository;
    private final ExternalIntervieweeRepository externalIntervieweeRepository;

    public PeopleDirectory(UserRepository userRepository, ExternalIntervieweeRepository externalIntervieweeRepository) {
        this.userRepository = userRepository;
        this.externalIntervieweeRepository = externalIntervieweeRepository;
    }

    /** Loads the known people (one query per call; take one snapshot per run or per request). */
    public Snapshot snapshot() {
        List<String[]> people = new ArrayList<>();
        for (UserRepository.SearchRow row : userRepository.findSearchRows()) {
            people.add(new String[] { row.getFirstName(), row.getLastName(), row.getEmail() });
        }
        for (ExternalInterviewee external : externalIntervieweeRepository.findAll()) {
            people.add(new String[] { null, null, external.getEmail() });
        }
        return new Snapshot(people);
    }

    /** Why a free text was refused. */
    public enum Violation { EMAIL, PERSON }

    /** Numbered placeholders of one run: the same person always gets the same number. */
    public static final class MaskTable {
        private final Map<String, String> byKey = new LinkedHashMap<>();
        private final Map<String, String> originals = new LinkedHashMap<>();

        String placeholderFor(String original) {
            String key = original.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
            return byKey.computeIfAbsent(key, k -> {
                String placeholder = "[person-" + (byKey.size() + 1) + "]";
                originals.put(placeholder, original);
                return placeholder;
            });
        }

        /** placeholder -&gt; original text, for {@link UpdateRules#restore}. */
        public Map<String, String> restoreMap() {
            return originals;
        }
    }

    public static final class Snapshot {
        private final Pattern fullNames;
        private final Pattern nameParts;
        private final Pattern maskPattern;
        Snapshot(List<String[]> people) {
            List<String> full = new ArrayList<>();
            List<String> parts = new ArrayList<>();
            for (String[] person : people) {
                String first = clean(person[0]);
                String last = clean(person[1]);
                if (!first.isEmpty() && !last.isEmpty()) {
                    full.add(spaced(first) + "\\s+" + spaced(last));
                    full.add(spaced(last) + "\\s*,?\\s+" + spaced(first));
                }
                if (first.length() >= MIN_NAME_PART) parts.add(Pattern.quote(first));
                if (last.length() >= MIN_NAME_PART) parts.add(Pattern.quote(last));
            }
            this.fullNames = alternation(full);
            this.nameParts = alternation(parts);
            // one pass over e-mail addresses and full names so that the numbers follow the order of appearance
            this.maskPattern = Pattern.compile(fullNames == null ? EMAIL.pattern() : EMAIL.pattern() + "|" + fullNames.pattern(),
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }

        private static String clean(String s) {
            return s == null ? "" : s.strip().replaceAll("\\s+", " ");
        }

        private static String spaced(String name) {
            return java.util.Arrays.stream(name.split(" ")).map(Pattern::quote).collect(Collectors.joining("\\s+"));
        }

        private static Pattern alternation(List<String> terms) {
            if (terms.isEmpty()) return null;
            String joined = terms.stream().distinct().sorted(Comparator.comparingInt(String::length).reversed())
                    .collect(Collectors.joining("|"));
            return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + joined + ")(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }

        /** The first reason why this free text must not be sent, or null. Any e-mail address is refused. */
        public Violation violation(String freeText) {
            if (freeText == null || freeText.isBlank()) return null;
            if (EMAIL.matcher(freeText).find()) return Violation.EMAIL;
            if (fullNames != null && fullNames.matcher(freeText).find()) return Violation.PERSON;
            if (nameParts != null && nameParts.matcher(freeText).find()) return Violation.PERSON;
            return null;
        }

        /**
         * Replaces e-mail addresses (all of them) and known full names by numbered placeholders.
         * The table collects the originals so that the answer can be restored.
         */
        public String mask(String text, MaskTable table) {
            if (text == null || text.isEmpty()) return text;
            return replaceAll(maskPattern, text, table);
        }

        private static String replaceAll(Pattern pattern, String text, MaskTable table) {
            Matcher m = pattern.matcher(text);
            StringBuilder out = new StringBuilder();
            while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(table.placeholderFor(m.group())));
            m.appendTail(out);
            return out.toString();
        }
    }
}
