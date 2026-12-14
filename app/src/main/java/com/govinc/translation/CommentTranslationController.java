package com.govinc.translation;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.I18nService;
import com.govinc.i18n.Messages;
import com.govinc.util.OpenAIUtil;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Translate" action per comment on the assessment details (CR-008 point 5.4). Users who may open the assessment can use it;
 * the comment is translated into the UI language of the reviewer and sent to the AI provider only by this call (an
 * explicit click). CSRF protected like every mutation of the application.
 */
@RestController
@RequestMapping("/assessment/{assessmentId}/control/{controlId}/comment-translation")
public class CommentTranslationController {

    private final AuthorizationService authorization;
    private final CommentTranslationService comments;
    private final I18nService i18n;
    private final Messages messages;

    public CommentTranslationController(AuthorizationService authorization, CommentTranslationService comments, I18nService i18n, Messages messages) {
        this.authorization = authorization;
        this.comments = comments;
        this.i18n = i18n;
        this.messages = messages;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> translate(@PathVariable Long assessmentId, @PathVariable Long controlId) {
        if (!authorization.canAccessAssessment(assessmentId)) {
            return error(403, "FORBIDDEN");
        }
        try {
            CommentTranslationService.Result result = comments.translate(assessmentId, controlId, i18n.current().getLanguage());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("translation", result.translation());
            out.put("language", result.language());
            out.put("cached", result.cached());
            out.put("unchanged", result.unchanged());
            return ResponseEntity.ok(out);
        } catch (CommentTranslationService.RefusedException e) {
            return error("NOT_FOUND".equals(e.code()) ? 404 : 400, e.code());
        }
    }

    @ExceptionHandler(OpenAIUtil.AiUnavailableException.class)
    public ResponseEntity<Map<String, Object>> aiUnavailable(OpenAIUtil.AiUnavailableException e) {
        boolean notConfigured = e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED;
        return error(notConfigured ? 503 : 502, notConfigured ? "AI_NOT_CONFIGURED" : "AI_FAILED");
    }

    private ResponseEntity<Map<String, Object>> error(int status, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", messages.getOrDefault("srv.translation.error." + code, code));
        return ResponseEntity.status(status).body(body);
    }
}
