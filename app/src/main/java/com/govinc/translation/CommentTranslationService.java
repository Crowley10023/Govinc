package com.govinc.translation;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.util.OpenAIUtil;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * On-demand translation of an interviewee comment for a reviewer (CR-008 point 5.4, decision Q10d). The comment is sent to
 * the AI provider only when this is called, i.e. on an explicit click; the result is cached as a
 * {@link ContentTranslation} (type {@code ANSWER_COMMENT}, entity id = id of the answer row, hash of the comment), so
 * clicking again does not send anything. The original comment is never changed and the translation is not part of any
 * direct-view payload. Neither the comment nor the prompt goes to the log.
 */
@Service
public class CommentTranslationService {

    private static final Logger log = LoggerFactory.getLogger(CommentTranslationService.class);

    /** A comment and its translation. {@code unchanged}: the AI returned the comment as it is (it is already in the target language). */
    public record Result(String comment, String translation, String language, boolean cached, boolean unchanged) {
    }

    /** Why nothing was translated: NO_COMMENT, NOT_FOUND or UNSUPPORTED_LANGUAGE. */
    public static class RefusedException extends RuntimeException {
        private final String code;

        public RefusedException(String code) {
            super(code);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private record Located(Long answerId, String comment) {
    }

    private final AssessmentRepository assessments;
    private final AssessmentDetailsService details;
    private final ContentTranslationService translations;
    private final TranslationGenerator generator;
    private final OpenAIUtil ai;
    private final org.springframework.transaction.support.TransactionTemplate readOnly;

    public CommentTranslationService(AssessmentRepository assessments, AssessmentDetailsService details, ContentTranslationService translations,
                                     TranslationGenerator generator, OpenAIUtil ai,
                                     org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.assessments = assessments;
        this.details = details;
        this.translations = translations;
        this.generator = generator;
        this.ai = ai;
        this.readOnly = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /**
     * Translates (or returns the cached translation of) the comment of one control of one assessment into {@code language}.
     * The caller has checked that the user may open the assessment.
     *
     * @throws RefusedException                  when there is no such comment or the language is not a content language
     * @throws OpenAIUtil.AiUnavailableException when the provider is not configured, does not answer or the answer is unusable
     */
    public Result translate(Long assessmentId, Long controlId, String language) {
        String target = TranslationTypes.normalizeLanguage(language);
        if (!TranslationTypes.isContentLanguage(target)) throw new RefusedException("UNSUPPORTED_LANGUAGE");
        Located located = readOnly.execute(status -> locate(assessmentId, controlId));
        String hash = TranslationTypes.hash(located.comment());
        Optional<ContentTranslation> stored = translations.findStored(TranslationTypes.ANSWER_COMMENT, located.answerId(), TranslationTypes.FIELD_COMMENT, target);
        if (stored.isPresent() && hash.equals(stored.get().getSourceHash()) && stored.get().getText() != null
                && stored.get().getStatus() != TranslationStatus.FAILED) {
            return new Result(located.comment(), stored.get().getText(), target, true, stored.get().getText().strip().equals(located.comment().strip()));
        }

        String answer = OpenAIUtil.requireUsable(ai.askAI(buildPrompt(located.comment(), target), false));
        String translated;
        try {
            translated = new JSONObject(ContentLanguageDetector.stripFences(answer)).optString("translation", "");
        } catch (JSONException e) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, "unparsable comment translation");
        }
        TranslationValidator.Result check = TranslationValidator.validate(located.comment(), translated,
                TranslationTypes.maxLength(TranslationTypes.ANSWER_COMMENT, TranslationTypes.FIELD_COMMENT));
        boolean unchanged = !check.ok() && TranslationValidator.IDENTICAL.equals(check.reason());
        if (!check.ok() && !unchanged) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, "comment translation rejected: " + check.reason());
        }
        String[] provider = generator.provider();
        translations.storeGenerated(TranslationTypes.ANSWER_COMMENT, located.answerId(), TranslationTypes.FIELD_COMMENT, target, null,
                located.comment(), translated, provider[0], provider[1], true);
        log.info("[translation] comment of assessment {} control {} translated to {} on request", assessmentId, controlId, target);
        return new Result(located.comment(), translated, target, false, unchanged);
    }

    private Located locate(Long assessmentId, Long controlId) {
        Assessment assessment = assessments.findById(assessmentId).orElseThrow(() -> new RefusedException("NOT_FOUND"));
        AssessmentDetails assessmentDetails = details.findByAssessmentId(assessment.getId()).orElseThrow(() -> new RefusedException("NO_COMMENT"));
        for (AssessmentControlAnswer answer : assessmentDetails.getControlAnswers()) {
            if (answer.getSecurityControl() != null && answer.getSecurityControl().getId().equals(controlId)) {
                String comment = answer.getComment();
                if (comment == null || comment.isBlank()) throw new RefusedException("NO_COMMENT");
                return new Located(answer.getId(), comment);
            }
        }
        throw new RefusedException("NO_COMMENT");
    }

    static String buildPrompt(String comment, String targetLanguage) {
        String language = TranslationTypes.languageName(targetLanguage);
        return "Translate the following comment from an assessment of an information security questionnaire to " + language + ".\n"
                + "If it is already written in " + language + ", return it unchanged. Keep names, numbers, URLs, line breaks and formatting. "
                + "Do not add, omit or explain anything.\n"
                + "Respond ONLY with a valid JSON object of this form and nothing else (no markdown): {\"translation\": \"<translated comment>\"}\n"
                + "Comment (JSON string): " + JSONObject.quote(comment);
    }
}
