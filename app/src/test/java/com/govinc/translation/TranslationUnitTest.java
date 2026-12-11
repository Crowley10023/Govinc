package com.govinc.translation;

import com.govinc.util.OpenAIUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** CR-008 point 5: validation of generated translations, glossary lines, batching and parsing (no Spring, no network). */
class TranslationUnitTest {

    private RecordingAi ai;
    private TranslationGenerator generator;

    @BeforeEach
    void setUp() {
        ai = new RecordingAi();
        OpenAIUtil util = mock(OpenAIUtil.class);
        ai.install(util);
        generator = new TranslationGenerator(util, new TranslationSettings(true, 3, 400, 100, 60, 100, 3, 60, 300, 0, 30, false));
    }

    @Test
    void badTranslationsAreRejectedWithAReasonCode() {
        String source = "Passwords must be at least {0} characters long. See https://example.org/policy for <b>details</b>.";
        assertThat(TranslationValidator.validate(source, "(German) Passwörter müssen mindestens {0} Zeichen lang sein. Siehe https://example.org/policy für <b>Details</b>.", 10_000).ok()).isTrue();
        assertThat(TranslationValidator.validate(source, "  ", 10_000).reason()).isEqualTo(TranslationValidator.EMPTY);
        assertThat(TranslationValidator.validate(source, "x".repeat(300), 100).reason()).isEqualTo(TranslationValidator.TOO_LONG);
        assertThat(TranslationValidator.validate(source, "Passwörter müssen lang sein. Siehe https://example.org/policy für <b>Details</b>.", 10_000).reason())
                .as("placeholder {0} lost").isEqualTo(TranslationValidator.PLACEHOLDERS);
        assertThat(TranslationValidator.validate(source, "Siehe {0} https://example.org/other <b>x</b>", 10_000).reason())
                .as("URL changed").isEqualTo(TranslationValidator.PLACEHOLDERS);
        assertThat(TranslationValidator.validate("A rather long sentence that has to be translated properly.", "Ja", 10_000).reason())
                .as("implausibly short").isEqualTo(TranslationValidator.RATIO);
        assertThat(TranslationValidator.validate("The firewall blocks all incoming traffic by default.", "The firewall blocks all incoming traffic by default.", 10_000).reason())
                .as("unchanged sentence").isEqualTo(TranslationValidator.IDENTICAL);
    }

    @Test
    void anUnchangedProperNameIsAcceptedButAnUnchangedSentenceIsNot() {
        assertThat(TranslationValidator.validate("ISMS", "ISMS", 255).ok()).isTrue();
        assertThat(TranslationValidator.validate("Acme Cloud Platform", "Acme Cloud Platform", 255).ok()).isTrue();
        assertThat(TranslationValidator.validate("Access control", "Access control", 255).ok()).as("lower case word: a common noun phrase").isFalse();
        assertThat(TranslationValidator.validate("Backup", "Backup", 255).ok()).as("single token").isTrue();
    }

    @Test
    void glossaryLinesAreFilteredByTargetLanguage() {
        String glossary = "# comment\nde: Security control = Sicherheitsmaßnahme\nfr: Security control = Mesure de sécurité\nISMS\n\nfoo = bar";
        assertThat(TranslationGlossary.promptLines(glossary, "de")).containsExactly("\"Security control\" -> \"Sicherheitsmaßnahme\"", "\"ISMS\" stays unchanged");
        assertThat(TranslationGlossary.promptLines(glossary, "fr")).containsExactly("\"Security control\" -> \"Mesure de sécurité\"", "\"ISMS\" stays unchanged");
        assertThat(TranslationGlossary.promptLines(null, "de")).isEmpty();
        assertThat(TranslationGlossary.validate("x".repeat(TranslationGlossary.MAX_LENGTH + 1))).isEqualTo("TOO_LONG");
    }

    @Test
    void theGlossaryIsPartOfEveryBatchPrompt() {
        List<TranslationGenerator.Item> items = List.of(new TranslationGenerator.Item("a", "Security control", 255), new TranslationGenerator.Item("b", "Asset register", 255));
        List<TranslationGenerator.Outcome> outcomes = new ArrayList<>();
        generator.translate(items, "en", "de", "de: Security control = Sicherheitsmaßnahme", () -> false, outcomes::addAll);
        assertThat(ai.prompts).hasSize(1);
        assertThat(ai.prompts.get(0)).contains("Sicherheitsmaßnahme").contains("English to German").contains("Glossary");
        assertThat(outcomes).allMatch(TranslationGenerator.Outcome::ok);
    }

    @Test
    void textsAreSplitIntoBatchesByCountAndCharacters() {
        List<TranslationGenerator.Item> items = new ArrayList<>();
        for (int i = 0; i < 7; i++) items.add(new TranslationGenerator.Item("k" + i, "Text number " + i, 255));
        assertThat(generator.batches(items)).extracting(List::size).containsExactly(3, 3, 1);
        List<TranslationGenerator.Item> long1 = List.of(new TranslationGenerator.Item("a", "x".repeat(300), 10_000), new TranslationGenerator.Item("b", "y".repeat(300), 10_000));
        assertThat(generator.batches(long1)).as("400 characters per call").hasSize(2);
    }

    @Test
    void aBatchWithPlaceholdersLostIsRejectedPerText() {
        ai.mode = RecordingAi.Mode.DROP_PLACEHOLDERS;
        List<TranslationGenerator.Outcome> outcomes = new ArrayList<>();
        generator.translate(List.of(new TranslationGenerator.Item("a", "Answer {0} of {1} questions", 255), new TranslationGenerator.Item("b", "Plain text without any", 255)),
                "en", "de", null, () -> false, outcomes::addAll);
        assertThat(outcomes).hasSize(2);
        assertThat(outcomes.stream().filter(o -> o.key().equals("a")).findFirst().orElseThrow().failure()).isEqualTo(TranslationValidator.PLACEHOLDERS);
        assertThat(outcomes.stream().filter(o -> o.key().equals("b")).findFirst().orElseThrow().ok()).isTrue();
    }

    @Test
    void anUnusableAnswerIsRetriedOnceInHalvesAndThenReportedAsNoResult() {
        ai.mode = RecordingAi.Mode.GARBAGE;
        List<TranslationGenerator.Outcome> outcomes = new ArrayList<>();
        generator.translate(List.of(new TranslationGenerator.Item("a", "First text here", 255), new TranslationGenerator.Item("b", "Second text here", 255)),
                "en", "de", null, () -> false, outcomes::addAll);
        assertThat(outcomes).extracting(TranslationGenerator.Outcome::failure).containsOnly(TranslationGenerator.NO_RESULT);
        assertThat(ai.calls.get()).as("1 call + 2 retries of one text each, no endless loop").isEqualTo(3);
    }

    @Test
    void aMarkdownFenceAroundTheJsonIsTolerated() {
        assertThat(TranslationGenerator.parse("```json\n{\"translations\":[{\"id\":\"1\",\"text\":\"Hallo\"}]}\n```")).containsEntry("1", "Hallo");
        assertThat(TranslationGenerator.parse("[{\"id\":2,\"text\":\"Welt\"}]")).containsEntry("2", "Welt");
    }

    @Test
    void anUnavailableProviderStopsTheRunWithAnException() {
        OpenAIUtil util = mock(OpenAIUtil.class);
        TranslationGenerator broken = new TranslationGenerator(util, new TranslationSettings(true, 3, 400, 100, 60, 100, 3, 60, 300, 0, 30, false));
        assertThatThrownBy(() -> broken.translate(List.of(new TranslationGenerator.Item("a", "Text", 255)), "en", "de", null, () -> false, o -> { }))
                .isInstanceOf(OpenAIUtil.AiUnavailableException.class);
    }

    @Test
    void cancellingBetweenBatchesStopsTheRun() {
        List<TranslationGenerator.Item> items = new ArrayList<>();
        for (int i = 0; i < 9; i++) items.add(new TranslationGenerator.Item("k" + i, "Text number " + i, 255));
        List<TranslationGenerator.Outcome> outcomes = new ArrayList<>();
        generator.translate(items, "en", "de", null, () -> outcomes.size() >= 3, outcomes::addAll);
        assertThat(outcomes).hasSize(3);
    }

    @Test
    void languageCodesAreNormalisedAndHashesAreSha256() {
        assertThat(TranslationTypes.normalizeLanguage("de-CH")).isEqualTo("de");
        assertThat(TranslationTypes.normalizeLanguage(" CS ")).isEqualTo("cs");
        assertThat(TranslationTypes.normalizeLanguage("")).isNull();
        assertThat(TranslationTypes.isContentLanguage("it")).isFalse();
        assertThat(TranslationTypes.hash("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(TranslationTypes.languageName("cs")).isEqualTo("Czech");
    }
}
