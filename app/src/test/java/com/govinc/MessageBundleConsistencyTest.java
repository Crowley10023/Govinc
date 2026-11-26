package com.govinc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the i18n bundles: every language has exactly the keys of the base bundle, placeholders match,
 * keys referenced from templates / client scripts / Java exist, and no key is left unused.
 * Pure file-based test (no Spring context).
 */
class MessageBundleConsistencyTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path JAVA = Path.of("src/main/java");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)[^}]*}");

    private static Properties load(String name) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(RESOURCES.resolve(name), StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return props;
    }

    private static List<Path> languageBundles() throws IOException {
        try (Stream<Path> files = Files.list(RESOURCES)) {
            return files.filter(p -> p.getFileName().toString().matches("messages_[a-z]{2}(_[A-Z]{2})?\\.properties"))
                    .sorted().toList();
        }
    }

    private static Set<String> keys(Properties props) {
        return new TreeSet<>(props.stringPropertyNames());
    }

    private static Set<String> placeholders(String text) {
        Set<String> result = new TreeSet<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) result.add(m.group(1));
        return result;
    }

    @Test
    void everyLanguageHasExactlyTheBaseKeys() throws IOException {
        Properties base = load("messages.properties");
        assertThat(languageBundles()).as("language bundles").isNotEmpty();
        for (Path bundle : languageBundles()) {
            Properties other = load(bundle.getFileName().toString());
            Set<String> missing = keys(base);
            missing.removeAll(other.stringPropertyNames());
            Set<String> extra = keys(other);
            extra.removeAll(base.stringPropertyNames());
            assertThat(missing).as("keys missing in " + bundle.getFileName()).isEmpty();
            assertThat(extra).as("keys only in " + bundle.getFileName()).isEmpty();
        }
    }

    @Test
    void valuesAreNotBlankAndPlaceholdersMatch() throws IOException {
        Properties base = load("messages.properties");
        List<String> problems = new ArrayList<>();
        for (String key : keys(base)) {
            if (base.getProperty(key).isBlank()) problems.add("blank in base: " + key);
        }
        for (Path bundle : languageBundles()) {
            Properties other = load(bundle.getFileName().toString());
            for (String key : keys(other)) {
                String value = other.getProperty(key);
                if (value.isBlank()) problems.add("blank in " + bundle.getFileName() + ": " + key);
                String baseValue = base.getProperty(key);
                if (baseValue != null && !placeholders(baseValue).equals(placeholders(value))) {
                    problems.add("placeholders differ in " + bundle.getFileName() + ": " + key);
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void referencedKeysExistAndNoKeyIsUnused() throws IOException {
        Properties base = load("messages.properties");
        Set<String> defined = keys(base);

        Set<String> used = new LinkedHashSet<>();
        Set<String> dynamicPrefixes = new LinkedHashSet<>();
        Map<String, String> usedIn = new TreeMap<>();

        Pattern thymeleafKey = Pattern.compile("#\\{\\s*([A-Za-z][A-Za-z0-9_.\\-]*)");
        Pattern thymeleafMsg = Pattern.compile("#messages\\.msg\\(\\s*'([A-Za-z][A-Za-z0-9_.\\-]*)'");
        Pattern jsKey = Pattern.compile("(?<![A-Za-z0-9_.$])GX\\.t\\(\\s*['\"]([A-Za-z][A-Za-z0-9_.\\-]*)['\"]");
        Pattern jsBareKey = Pattern.compile("(?<![A-Za-z0-9_.$])(?:t|translate)\\(\\s*['\"]([A-Za-z][A-Za-z0-9_.\\-]*\\.[A-Za-z0-9_.\\-]*)['\"]");
        Pattern javaKey = Pattern.compile("\\.(?:get|getOrDefault)\\(\\s*(?:[A-Za-z_.()]+\\s*,\\s*)?\"([a-z][A-Za-z0-9_.\\-]*\\.[A-Za-z0-9_.\\-]+)\"");
        Pattern prefix = Pattern.compile("['\"]([a-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*\\.)['\"]\\s*\\+");

        Set<String> literals = new LinkedHashSet<>();
        Pattern quoted = Pattern.compile("[\"']([A-Za-z][A-Za-z0-9_.\\-]*\\.[A-Za-z0-9_.\\-]*[A-Za-z0-9_\\-])[\"']");
        scan(RESOURCES.resolve("templates"), ".html", text -> {
            collect(thymeleafKey, text, used, usedIn, "");
            collect(thymeleafMsg, text, used, usedIn, "");
            scanScriptKeys(jsKey, jsBareKey, prefix, text, used, usedIn, dynamicPrefixes);
            collectPrefixes(prefix, text, dynamicPrefixes, "");
            collectLiterals(quoted, text, literals);
        });
        scan(RESOURCES.resolve("static"), ".js", text -> {
            scanScriptKeys(jsKey, jsBareKey, prefix, text, used, usedIn, dynamicPrefixes);
            collectLiterals(quoted, text, literals);
        });
        scan(JAVA, ".java", text -> {
            collect(javaKey, text, used, usedIn, "");
            collectPrefixes(prefix, text, dynamicPrefixes, "");
            collectLiterals(quoted, text, literals);
        });

        // keys referenced but not defined (ignore dynamic lookups and obvious non-keys)
        Set<String> undefined = new TreeSet<>();
        for (String key : used) {
            if (!defined.contains(key) && !key.endsWith(".")) undefined.add(key + "  <- " + usedIn.get(key));
        }
        assertThat(undefined).as("keys used in code but missing in messages.properties").isEmpty();

        Set<String> unused = new TreeSet<>();
        for (String key : defined) {
            if (used.contains(key)) continue;
            boolean dynamic = dynamicPrefixes.stream().anyMatch(key::startsWith);
            boolean literal = literals.contains(key) || (key.startsWith("js.") && literals.contains(key.substring(3)));
            if (!dynamic && !literal) unused.add(key);
        }
        assertThat(unused).as("keys defined but never referenced (delete them or reference them)").isEmpty();
    }

    private interface Scanner { void accept(String text); }

    /**
     * Client-side keys: GX.t('x') maps to js.x. Files that build keys from a prefix (GX.t('area.' + key)) mark the
     * whole js.area.* family as used and their local t('x') helper calls are not treated as full keys.
     */
    private static void scanScriptKeys(Pattern jsKey, Pattern jsBareKey, Pattern prefix, String text,
                                       Set<String> used, Map<String, String> usedIn, Set<String> dynamicPrefixes) {
        collect(jsKey, text, used, usedIn, "js.");
        Set<String> filePrefixes = new LinkedHashSet<>();
        collectPrefixes(prefix, text, filePrefixes, "");
        boolean prefixedHelper = text.contains("GX.t(") && !filePrefixes.isEmpty();
        for (String p : filePrefixes) dynamicPrefixes.add("js." + p);
        if (prefixedHelper) {
            // local helper t(key) -> GX.t('area.' + key): every js.<area>.* key in this file's family is used
            return;
        }
        Matcher m = jsBareKey.matcher(text);
        while (m.find()) {
            String key = "js." + m.group(1);
            used.add(key);
            usedIn.putIfAbsent(key, "code");
        }
    }

    private static void scan(Path root, String suffix, Scanner scanner) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(p -> p.toString().endsWith(suffix)).toList()) {
                scanner.accept(Files.readString(file, StandardCharsets.UTF_8));
            }
        }
    }

    private static void collect(Pattern pattern, String text, Set<String> used, Map<String, String> usedIn, String keyPrefix) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String key = keyPrefix + m.group(1);
            used.add(key);
            usedIn.putIfAbsent(key, "code");
        }
    }

    private static void collectLiterals(Pattern pattern, String text, Set<String> literals) {
        Matcher m = pattern.matcher(text);
        while (m.find()) literals.add(m.group(1));
    }

    private static void collectPrefixes(Pattern pattern, String text, Set<String> prefixes, String keyPrefix) {
        Matcher m = pattern.matcher(text);
        while (m.find()) prefixes.add(keyPrefix + m.group(1));
    }
}
