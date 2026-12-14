package com.govinc.process.web;

import com.govinc.process.ProcessRequestException;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.graph.GraphFormatException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON errors of the process API: {@code {"key", "message", "args", "issues"}} with a fitting HTTP status. */
@RestControllerAdvice(basePackages = "com.govinc.process.web")
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
public class ProcessApiErrors {

    @Autowired
    private ProcessApiSupport support;

    @ExceptionHandler(ProcessRequestException.class)
    public ResponseEntity<Map<String, Object>> request(ProcessRequestException e) {
        HttpStatus status = switch (e.kind()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case INVALID -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(body(e.messageKey(), e.args(), null));
    }

    @ExceptionHandler(GraphFormatException.class)
    public ResponseEntity<Map<String, Object>> graph(GraphFormatException e) {
        return ResponseEntity.badRequest().body(body(e.messageKey(), e.args(), null));
    }

    @ExceptionHandler(ProcessDefinitionService.InvalidDefinitionException.class)
    public ResponseEntity<Map<String, Object>> invalid(ProcessDefinitionService.InvalidDefinitionException e) {
        return ResponseEntity.unprocessableEntity().body(body("process.error.activateInvalid", List.of(), support.issues(e.issues())));
    }

    private Map<String, Object> body(String key, List<String> args, List<Map<String, Object>> issues) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("key", key);
        json.put("args", args);
        json.put("message", support.message(key, args));
        if (issues != null) {
            json.put("issues", issues);
        }
        return json;
    }
}
