package com.govinc.catalog;

import com.govinc.translation.ContentLanguageDetector;
import com.govinc.translation.ImportTranslationService;
import com.govinc.util.OpenAIUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * REST API of the import-time helpers of the security control import: language detection and the translation of a control
 * (name, detail, domain) before it is saved. The translation is stored through the content translation mechanism
 * ({@link ImportTranslationService}, CR-008 point 5); the former static in-memory cache is gone. Neither endpoint writes
 * the texts it processes to the log.
 */
@RestController
@RequestMapping("/api/security-control")
public class SecurityControlTranslationRestController {

    @Autowired
    private ContentLanguageDetector languageDetector;

    @Autowired
    private ImportTranslationService importTranslation;

    @Autowired
    private com.govinc.authorization.AuthorizationService authorizationService;

    private boolean isAuthorized() {
        // Only ADMIN and INFORMATION_SECURITY_MANAGER should be able to call translation endpoints
        return authorizationService != null && authorizationService.canAccessSecurityFramework();
    }

    /** Detect the language of security control content. */
    @PostMapping("/detect-language")
    public ResponseEntity<Map<String, Object>> detectLanguage(@RequestBody LanguageDetectionRequest request) {
        if (!isAuthorized()) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "forbidden"));
        }
        Map<String, Object> response = new HashMap<>();
        if (request.getContent() == null || request.getContent().isEmpty()) {
            response.put("success", false);
            response.put("error", "Content is required for language detection");
            return ResponseEntity.badRequest().body(response);
        }
        // an unusable AI answer or provider is turned into a localised 502 / 503 by the GlobalExceptionHandler
        response.put("success", true);
        response.putAll(languageDetector.detect(request.getContent()).asMap());
        return ResponseEntity.ok(response);
    }

    /** Translate security control content to the specified language using the AI; identical texts are answered from the stored translations. */
    @PostMapping("/translate")
    public ResponseEntity<Map<String, Object>> translateControl(@RequestBody TranslationRequest request) {
        if (!isAuthorized()) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "forbidden"));
        }
        Map<String, Object> response = new HashMap<>();
        if (request.getLanguage() == null || request.getLanguage().isEmpty()) {
            response.put("success", false);
            response.put("error", "Language is required");
            return ResponseEntity.badRequest().body(response);
        }
        if ((request.getName() == null || request.getName().isEmpty())
                && (request.getDetail() == null || request.getDetail().isEmpty())
                && (request.getDomain() == null || request.getDomain().isEmpty())) {
            response.put("success", false);
            response.put("error", "At least name, detail, or domain must be provided");
            return ResponseEntity.badRequest().body(response);
        }
        try {
            ImportTranslationService.Result result = importTranslation.translate(request.getLanguage(), request.getName(),
                    request.getDetail(), request.getDomain());
            response.put("success", true);
            response.put("translated", result.translated());
            response.put("language", request.getLanguage());
            response.put("cached", result.cached());
            return ResponseEntity.ok(response);
        } catch (OpenAIUtil.AiUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            response.put("success", false);
            response.put("error", "Translation failed");
            return ResponseEntity.internalServerError().body(response);
        }
    }

    /** Translation request DTO. */
    public static class TranslationRequest {
        private String language;
        private String name;
        private String detail;
        private String domain;

        public String getLanguage() { return language; }
        public void setLanguage(String language) { this.language = language; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDetail() { return detail; }
        public void setDetail(String detail) { this.detail = detail; }
        public String getDomain() { return domain; }
        public void setDomain(String domain) { this.domain = domain; }
    }

    /** Language detection request DTO. */
    public static class LanguageDetectionRequest {
        private String content;
        private String method;

        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public String getMethod() { return method; }
        public void setMethod(String method) { this.method = method; }
    }
}
