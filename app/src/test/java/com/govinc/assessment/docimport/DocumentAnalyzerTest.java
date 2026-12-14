package com.govinc.assessment.docimport;

import com.govinc.assessment.docimport.DocumentAnalyzer.AnswerInfo;
import com.govinc.assessment.docimport.DocumentAnalyzer.ControlInfo;
import com.govinc.i18n.Messages;
import com.govinc.util.OpenAIUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Service-level tests of the document analysis with a scripted AI provider: what reaches the AI, confidence tiers,
 * comments, failure reporting and cancellation.
 */
class DocumentAnalyzerTest {

    private static final List<AnswerInfo> ANSWERS = List.of(
            new AnswerInfo(10L, "Not implemented", "Nothing in place", 0),
            new AnswerInfo(11L, "Partly implemented", "Some practice", 50),
            new AnswerInfo(12L, "Implemented", "Fully in place", 100));

    private final Messages messages = new Messages(new StaticMessageSource());
    private final CopyOnWriteArrayList<String> prompts = new CopyOnWriteArrayList<>();

    private static List<ControlInfo> controls(int count) {
        List<ControlInfo> controls = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            controls.add(new ControlInfo((long) i, "C-" + i, "Control " + i + (i == 1 ? " zebra quartz" : ""), "Detail of control " + i));
        }
        return controls;
    }

    private DocumentAnalyzer analyzer(Function<String, String> ai) {
        return analyzer(ImportSettings.defaults(), ai);
    }

    private DocumentAnalyzer analyzer(ImportSettings settings, Function<String, String> ai) {
        OpenAIUtil util = mock(OpenAIUtil.class);
        when(util.askAI(anyString(), anyBoolean())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(0);
            prompts.add(prompt);
            return ai.apply(prompt);
        });
        return new DocumentAnalyzer(util, messages, settings);
    }

    /** Answers every control of the prompt with the given values. */
    private static String reply(String prompt, Long answerId, double confidence, boolean covered, String comment, String quote) {
        JSONArray array = new JSONArray();
        Matcher m = Pattern.compile("(?m)^- id=(\\d+) \\|").matcher(prompt);
        while (m.find()) {
            JSONObject o = new JSONObject();
            o.put("controlId", Long.parseLong(m.group(1)));
            o.put("answerId", answerId == null ? JSONObject.NULL : answerId);
            o.put("confidence", confidence);
            o.put("covered", covered);
            o.put("comment", comment);
            o.put("source", "Section 1");
            o.put("quote", quote);
            array.put(o);
        }
        return array.toString();
    }

    private DocumentAnalyzer.Result run(DocumentAnalyzer analyzer, String text, int controlCount) {
        return analyzer.analyze(new DocumentAnalyzer.Request(text, -1, controls(controlCount), ANSWERS, Locale.ENGLISH, Map.of()), null, () -> false);
    }

    @Test
    void textBeyondTheFormer14000CharactersReachesTheAi() {
        String filler = "General remarks about the organisation and its offices. ";
        String text = filler.repeat(500) + "\n\nThe zebra quartz process is documented and reviewed annually.\n\n" + filler.repeat(100);
        assertThat(text.indexOf("zebra quartz process")).isGreaterThan(14_000);

        DocumentAnalyzer.Result result = run(analyzer(p -> reply(p, 12L, 0.9, true, "Documented.", "")), text, 3);

        assertThat(prompts).isNotEmpty().allSatisfy(p -> assertThat(p).contains("The zebra quartz process is documented and reviewed annually."));
        assertThat(result.summary().mode()).isEqualTo("WHOLE");
        assertThat(result.summary().analysedPercent()).isEqualTo(100);
        assertThat(result.notices()).isEmpty();
    }

    @Test
    void aLongDocumentIsSelectedPerBatchAndTheShortfallIsReported() {
        StringBuilder text = new StringBuilder();
        for (int s = 0; s < 40; s++) {
            text.append("# Topic ").append(s).append("\n");
            text.append(("Topic " + s + " describes unrelated facilities, catering and parking arrangements in detail. ").repeat(12)).append("\n\n");
        }
        text.append("# Zebra\nThe zebra quartz review is performed by the security board every quarter. ").append("zebra quartz ".repeat(10)).append("\n");
        ImportSettings small = ImportSettings.defaults().withContext(6_000, 1_500, 150);

        DocumentAnalyzer.Result result = run(analyzer(small, p -> reply(p, 11L, 0.7, true, "Partly.", "")), text.toString(), 2);

        assertThat(result.summary().mode()).isEqualTo("SELECTED");
        assertThat(prompts.stream().anyMatch(p -> p.contains("The zebra quartz review is performed by the security board"))).isTrue();
        assertThat(prompts).allSatisfy(p -> assertThat(p.length()).isLessThan(6_000 + 7_000));
        assertThat(prompts.get(0)).contains("DOCUMENT OUTLINE");
        assertThat(result.summary().analysedPercent()).isBetween(1, 99);
        assertThat(result.notices()).extracting(DocumentAnalyzer.Notice::code).contains("selected", "notAnalysed");
    }

    @Test
    void confidenceTiersAndAlwaysPresentComments() {
        DocumentAnalyzer analyzer = analyzer(p -> {
            JSONArray array = new JSONArray();
            Object[][] rows = {
                    {1, 12, 0.9, true, "Clear.", ""},
                    {2, 11, 0.45, true, "Partial.", ""},
                    {3, 11, 0.1, true, "Mentioned in passing.", ""},
                    {4, null, 0.0, false, "", ""},
                    {5, null, 0.0, true, "", ""},
            };
            for (Object[] r : rows) {
                JSONObject o = new JSONObject();
                o.put("controlId", ((Integer) r[0]).longValue());
                o.put("answerId", r[1] == null ? JSONObject.NULL : ((Integer) r[1]).longValue());
                o.put("confidence", r[2]);
                o.put("covered", r[3]);
                o.put("comment", r[4]);
                o.put("source", "");
                o.put("quote", r[5]);
                array.put(o);
            }
            return array.toString();
        });

        List<ImportProposal> proposals = run(analyzer, "A document.", 5).proposals();

        assertThat(proposals).extracting(p -> p.status).containsExactly(
                ImportProposal.Status.ANSWERED_HIGH, ImportProposal.Status.ANSWERED_LOW, ImportProposal.Status.COMMENT_ONLY,
                ImportProposal.Status.NOT_COVERED, ImportProposal.Status.NOT_COVERED);
        assertThat(proposals.get(0).proposedAnswerId).isEqualTo(12L);
        assertThat(proposals.get(2).proposedAnswerId).as("below 0.3 no answer is proposed").isNull();
        assertThat(proposals).allSatisfy(p -> assertThat(p.comment).as("comment of control " + p.controlId).isNotBlank());
        assertThat(proposals.get(3).comment).isEqualTo("Not addressed in the document.");
    }

    @Test
    void quotesThatAreNotInTheDocumentAreFlaggedAndRemoved() {
        String document = "Policy 7: All laptops are encrypted with full disk encryption.";
        DocumentAnalyzer analyzer = analyzer(p -> {
            JSONArray array = new JSONArray();
            for (String[] row : new String[][] { {"1", "All laptops are encrypted with full disk encryption."}, {"2", "Every phone is wiped after three failed attempts."} }) {
                JSONObject o = new JSONObject();
                o.put("controlId", Long.parseLong(row[0]));
                o.put("answerId", 12L);
                o.put("confidence", 0.9);
                o.put("covered", true);
                o.put("comment", "Policy 7 covers it.");
                o.put("source", "Policy 7");
                o.put("quote", row[1]);
                array.put(o);
            }
            return array.toString();
        });

        List<ImportProposal> proposals = run(analyzer, document, 2).proposals();

        assertThat(proposals.get(0).quoteStatus).isEqualTo(ImportProposal.QuoteStatus.VERIFIED);
        assertThat(proposals.get(0).status).isEqualTo(ImportProposal.Status.ANSWERED_HIGH);
        assertThat(proposals.get(0).evidence).contains("Policy 7").contains("full disk encryption");
        assertThat(proposals.get(1).quoteStatus).isEqualTo(ImportProposal.QuoteStatus.UNVERIFIED);
        assertThat(proposals.get(1).status).as("unverifiable evidence: proposed, not pre-selected").isEqualTo(ImportProposal.Status.ANSWERED_LOW);
        assertThat(proposals.get(1).evidence).doesNotContain("phone");
    }

    @Test
    void aFailedBatchIsRetriedInSmallerBatchesAndFailuresAreReportedNotHidden() {
        AtomicInteger calls = new AtomicInteger();
        ImportSettings settings = new ImportSettings(48_000, 4_000, 400, 4, 2, 1, 0.6, 0.3, 3_000_000, 400, 800, 120, true);
        DocumentAnalyzer analyzer = analyzer(settings, p -> {
            int n = calls.incrementAndGet();
            long count = Pattern.compile("(?m)^- id=\\d+ \\|").matcher(p).results().count();
            // the first full batch fails; of the retried smaller batches the one containing control 3 keeps failing
            if (n == 1) return "<<this is not json>>";
            if (p.contains("- id=3 |")) return "<<still broken>>";
            return reply(p, 12L, 0.9, true, "Fine.", "");
        });

        DocumentAnalyzer.Result result = run(analyzer, "A document.", 4);

        assertThat(calls.get()).isEqualTo(3);
        assertThat(result.proposals()).extracting(p -> p.status).containsExactly(
                ImportProposal.Status.ANSWERED_HIGH, ImportProposal.Status.ANSWERED_HIGH, ImportProposal.Status.FAILED, ImportProposal.Status.FAILED);
        assertThat(result.proposals().get(2).failureReason).isNotBlank();
        assertThat(result.summary().failed()).isEqualTo(2);
        assertThat(result.summary().notCovered()).as("failures are not 'not covered'").isZero();
        assertThat(result.summary().retriedControls()).isEqualTo(4);
        assertThat(result.notices()).extracting(DocumentAnalyzer.Notice::code).contains("failed");
    }

    @Test
    void controlsMissingInTheAnswerAreRetriedAndThenFailed() {
        DocumentAnalyzer analyzer = analyzer(p -> {
            // the model forgets control 2 every time
            String all = reply(p, 12L, 0.9, true, "Fine.", "");
            JSONArray array = new JSONArray(all);
            JSONArray filtered = new JSONArray();
            for (int i = 0; i < array.length(); i++) if (array.getJSONObject(i).getLong("controlId") != 2) filtered.put(array.getJSONObject(i));
            return filtered.toString();
        });
        List<ImportProposal> proposals = run(analyzer, "A document.", 3).proposals();
        assertThat(proposals).extracting(p -> p.status).containsExactly(
                ImportProposal.Status.ANSWERED_HIGH, ImportProposal.Status.FAILED, ImportProposal.Status.ANSWERED_HIGH);
    }

    @Test
    void anUnconfiguredProviderStopsTheAnalysis() {
        DocumentAnalyzer analyzer = analyzer(p -> "No AI provider configured. Please configure a provider in AI settings.");
        assertThatThrownBy(() -> run(analyzer, "A document.", 3))
                .isInstanceOf(OpenAIUtil.AiUnavailableException.class)
                .extracting(e -> ((OpenAIUtil.AiUnavailableException) e).getFailure()).isEqualTo(OpenAIUtil.AiFailure.NOT_CONFIGURED);
    }

    @Test
    void cancellationStopsBeforeTheNextCall() {
        DocumentAnalyzer analyzer = analyzer(p -> reply(p, 12L, 0.9, true, "Fine.", ""));
        assertThatThrownBy(() -> analyzer.analyze(
                new DocumentAnalyzer.Request("A document.", -1, controls(5), ANSWERS, Locale.ENGLISH, Map.of()), null, () -> true))
                .isInstanceOf(CancellationException.class);
        assertThat(prompts).isEmpty();
    }

    @Test
    void progressIsReportedAndExistingStateIsAttached() {
        List<String> progress = new ArrayList<>();
        DocumentAnalyzer analyzer = analyzer(p -> reply(p, 12L, 0.9, true, "Fine.", ""));
        DocumentAnalyzer.Result result = analyzer.analyze(new DocumentAnalyzer.Request("A document.", -1, controls(3), ANSWERS, Locale.ENGLISH,
                        Map.of(2L, new DocumentAnalyzer.Existing(11L, "Partly implemented", "Old comment"))),
                (done, failed, batchesDone, batchesTotal) -> progress.add(done + "/" + batchesDone + "/" + batchesTotal), () -> false);
        assertThat(progress).isNotEmpty().last().isEqualTo("3/1/1");
        assertThat(result.proposals().get(1).existingAnswerName).isEqualTo("Partly implemented");
        assertThat(result.proposals().get(1).existingComment).isEqualTo("Old comment");
        assertThat(result.proposals().get(0).existingAnswerId).isNull();
    }

    @Test
    void thePromptAsksForCommentsInTheUiLanguageAndForbidsGuessing() {
        analyzer(p -> reply(p, 12L, 0.9, true, "Fine.", ""))
                .analyze(new DocumentAnalyzer.Request("A document.", -1, controls(1), ANSWERS, Locale.GERMAN, Map.of()), null, () -> false);
        assertThat(prompts.get(0)).contains("written in German").contains("NEVER choose the lowest").contains("VERBATIM")
                .contains("MATURITY ANSWERS (choose answerId from here):").contains("description=Some practice");
    }
}
