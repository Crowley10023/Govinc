package com.govinc.assessment.docimport;

import com.govinc.assessment.AssessmentSourceUpdateStore;
import com.govinc.user.ExternalIntervieweeRepository;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import com.govinc.util.websearch.WebSearchResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Bounds of an internet run (per run, per day), cancel and failure reporting, with mocked AI and store (no Spring). */
class SourceUpdateEngineWebLimitsTest {

    private static final String CERT = "https://acme.example/cert";
    private OpenAIUtil ai;
    private AssessmentSourceUpdateStore store;
    private List<DocumentAnalyzer.ControlInfo> controls;
    private List<DocumentAnalyzer.AnswerInfo> answers;

    @BeforeEach
    void setUp() {
        ai = mock(OpenAIUtil.class);
        store = mock(AssessmentSourceUpdateStore.class);
        controls = new ArrayList<>();
        List<ControlState> states = new ArrayList<>();
        for (long id = 1; id <= 5; id++) {
            controls.add(new DocumentAnalyzer.ControlInfo(id, "REF-" + id, "Control " + id, "Detail"));
            states.add(new ControlState(id, 2L, "Partly", 2L, "Old comment of control " + id + " with enough words in it.", false, false));
        }
        answers = List.of(new DocumentAnalyzer.AnswerInfo(1L, "None", "", 0), new DocumentAnalyzer.AnswerInfo(2L, "Partly", "", 50),
                new DocumentAnalyzer.AnswerInfo(3L, "Full", "", 100));
        when(store.snapshot(anyLong())).thenReturn(states);
        when(store.write(anyLong(), anyLong(), any(), any(), any(), any()))
                .thenReturn(new AssessmentSourceUpdateStore.Outcome(AssessmentSourceUpdateStore.Result.WRITTEN, 2L, "old"));
        when(ai.askWithWebSearch(anyString(), anyInt())).thenAnswer(invocation -> {
            JSONArray array = new JSONArray();
            Matcher m = Pattern.compile("(?m)^- id=(\\d+) \\|").matcher(invocation.<String>getArgument(0));
            while (m.find()) {
                long id = Long.parseLong(m.group(1));
                array.put(new JSONObject().put("controlId", id).put("answerId", 3).put("confidence", 0.9).put("conflict", false)
                        .put("comment", "Old comment of control " + id + " with enough words in it. Public (source: " + CERT + ").")
                        .put("logNote", "Found.").put("shortenedReason", "").put("sources", new JSONArray().put(CERT)));
            }
            return new WebSearchResult(array.toString(), List.of(new WebSearchResult.Citation(CERT, "Cert")), 1);
        });
    }

    private SourceUpdateEngine engine(SourceUpdateSettings settings) {
        PeopleDirectory people = new PeopleDirectory(mock(UserRepository.class), mock(ExternalIntervieweeRepository.class));
        SourceUpdateEngine engine = new SourceUpdateEngine(mock(DocumentTextExtractor.class), mock(DocumentAnalyzer.class), ai, ImportSettings.defaults(),
                settings, store, people, new com.govinc.i18n.Messages(new StaticMessageSource()));
        engine.setToday(() -> LocalDate.of(2031, 3, 1));
        return engine;
    }

    private SourceUpdateEngine.RunRequest request() {
        return new SourceUpdateEngine.RunRequest(7L, Locale.ENGLISH, controls, answers);
    }

    private static final SourceUpdateEngine.WebSubject SUBJECT = new SourceUpdateEngine.WebSubject("Acme", null, null);

    @Test
    void theNumberOfSearchesPerRunIsBoundedAndTheRestIsReportedAsFailedNotAsNotCovered() {
        // one control per call, one search per call, two searches per run
        SourceUpdateEngine engine = engine(new SourceUpdateSettings(10, 100, 6, 0.5, 1, 1, 2, 100));

        UpdateResult result = engine.runWeb(request(), SUBJECT, null);

        verify(ai, times(2)).askWithWebSearch(anyString(), eq(1));
        assertThat(result.controls.subList(0, 2)).allSatisfy(c -> assertThat(c.status).isEqualTo(UpdateStatus.ANSWER_CHANGED));
        assertThat(result.controls.subList(2, 5)).allSatisfy(c -> {
            assertThat(c.status).isEqualTo(UpdateStatus.FAILED);
            assertThat(c.reason).isEqualTo("LIMIT_RUN");
        });
        assertThat(result.searches).isEqualTo(2);
        assertThat(result.sourcesUsed).isEqualTo(1);
    }

    @Test
    void theNumberOfSearchesPerDayIsBoundedForTheWholeInstallationAndStartsAgainTomorrow() {
        SourceUpdateEngine engine = engine(new SourceUpdateSettings(10, 100, 6, 0.5, 1, 1, 100, 3));

        UpdateResult first = engine.runWeb(request(), SUBJECT, null);
        assertThat(first.controls.stream().filter(c -> c.status == UpdateStatus.ANSWER_CHANGED)).hasSize(3);
        assertThat(first.controls.subList(3, 5)).allSatisfy(c -> assertThat(c.reason).isEqualTo("LIMIT_DAY"));
        assertThat(engine.searchesLeftToday()).isZero();

        // another run the same day does not even call the provider
        UpdateResult second = engine.runWeb(request(), SUBJECT, null);
        verify(ai, times(3)).askWithWebSearch(anyString(), anyInt());
        assertThat(second.controls).allSatisfy(c -> assertThat(c.reason).isEqualTo("LIMIT_DAY"));

        engine.setToday(() -> LocalDate.of(2031, 3, 2));
        assertThat(engine.searchesLeftToday()).isEqualTo(3);
    }

    @Test
    void aCancelledRunKeepsWhatItAlreadyWrittenAndLeavesTheRestUntouched() {
        SourceUpdateEngine engine = engine(new SourceUpdateSettings(10, 100, 6, 0.5, 1, 1, 100, 100));
        AtomicInteger calls = new AtomicInteger();
        SourceUpdateEngine.Hooks hooks = new SourceUpdateEngine.Hooks() {
            @Override public void fileState(int index, String state, int done, int total, String errorCode, String errorMessage) { }
            @Override public void phase(String phase) { }
            @Override public void work(int done, int total) { calls.set(done); }
            @Override public boolean cancelled() { return calls.get() >= 2; }
        };

        UpdateResult result = engine.runWeb(request(), SUBJECT, hooks);

        assertThat(result.cancelled).isTrue();
        assertThat(result.writtenControls()).hasSize(2);
        assertThat(result.controls.subList(2, 5)).allSatisfy(c -> {
            assertThat(c.status).isEqualTo(UpdateStatus.UNCHANGED);
            assertThat(c.reason).isEqualTo("CANCELLED");
        });
        assertThat(result.canUndo()).isTrue();
    }

    @Test
    void undoRestoresOnlyWrittenControlsThroughTheGuardedStorePath() {
        SourceUpdateEngine engine = engine(new SourceUpdateSettings(10, 100, 6, 0.5, 4, 4, 100, 100));
        when(store.restore(anyLong(), anyLong(), any(), any(), any(), any()))
                .thenReturn(new AssessmentSourceUpdateStore.Outcome(AssessmentSourceUpdateStore.Result.WRITTEN, null, null))
                .thenReturn(new AssessmentSourceUpdateStore.Outcome(AssessmentSourceUpdateStore.Result.CHANGED_MEANWHILE, null, null))
                .thenThrow(new IllegalStateException("db down"));
        UpdateResult result = engine.runWeb(request(), SUBJECT, null);
        assertThat(result.writtenControls()).hasSize(5);

        UpdateResult.Undo undo = engine.undo(7L, result);

        // the first control is restored, the second was edited since, the others fail (database error): never an exception
        assertThat(undo.restored()).isEqualTo(1);
        assertThat(undo.skipped()).isEqualTo(1);
        assertThat(undo.failed()).isEqualTo(3);
        assertThat(result.canUndo()).isFalse();
        verify(store, times(5)).restore(eq(7L), anyLong(), any(), any(), any(), eq("old"));
    }
}
