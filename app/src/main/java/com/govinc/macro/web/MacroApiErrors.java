package com.govinc.macro.web;

import com.govinc.i18n.Messages;
import com.govinc.macro.service.MacroRequestException;
import com.govinc.macro.service.MacroRunService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON errors of the macro API: {@code {"key", "args", "message", "issues"}} with a fitting HTTP status. The status is
 * set here (not by the global exception handler, which renders some errors as pages with status 200).
 */
@RestControllerAdvice(basePackages = "com.govinc.macro.web")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MacroApiErrors {

    @Autowired
    private Messages messages;
    @Autowired
    private MacroApiMapper mapper;

    @ExceptionHandler(MacroRequestException.class)
    public ResponseEntity<Map<String, Object>> request(MacroRequestException e) {
        HttpStatus status = switch (e.kind()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case INVALID -> HttpStatus.BAD_REQUEST;
            case UNPROCESSABLE -> HttpStatus.UNPROCESSABLE_ENTITY;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(status).body(body(e.messageKey(), e.args(), mapper.issues(e.issues())));
    }

    /** A step failed unexpectedly; the transaction was rolled back, nothing was created. */
    @ExceptionHandler(MacroRunService.StepFailedException.class)
    public ResponseEntity<Map<String, Object>> stepFailed(MacroRunService.StepFailedException e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body("macro.error.stepFailed",
                List.of(String.valueOf(e.position()), mapper.stepTypeLabel(e.type())), List.of()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, Object>> malformed(Exception e) {
        return ResponseEntity.badRequest().body(body("macro.error.requestMalformed", List.of(), List.of()));
    }

    private Map<String, Object> body(String key, List<String> args, List<Map<String, Object>> issues) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("key", key);
        json.put("args", args);
        json.put("message", messages.getOrDefault(key, key, args.toArray()));
        json.put("issues", issues);
        return json;
    }
}
