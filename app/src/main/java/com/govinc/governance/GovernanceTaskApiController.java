package com.govinc.governance;

import com.govinc.authorization.AuthorizationService;
import com.govinc.process.event.StatusChangeOrigin;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Task status change from the landing page "My tasks" (CR-008 point 8). Unlike {@code /governance/tasks/**}, which is
 * restricted to ADMIN/ISM by the URL rules, every logged-in user reaches this URL; the controller allows the assigned
 * user of the task and users with the governance right and answers JSON errors ({@code {"error": code}}) only.
 */
@RestController
@RequestMapping("/api/tasks")
public class GovernanceTaskApiController {

    @Autowired
    private GovernanceTaskService taskService;

    @Autowired
    private AuthorizationService authorizationService;

    @PutMapping(value = "/{id}/status", produces = "application/json")
    public ResponseEntity<Map<String, Object>> updateStatus(@PathVariable Long id,
                                                            @RequestBody(required = false) Map<String, Object> payload) {
        Optional<GovernanceTask> found = taskService.findById(id);
        if (found.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "not_found");
        }
        User current = authorizationService.getCurrentUser();
        if (!authorizationService.canAccessGovernance() && !isAssignedTo(found.get(), current)) {
            return error(HttpStatus.FORBIDDEN, "forbidden");
        }
        TaskStatus status = parseStatus(payload == null ? null : payload.get("status"));
        if (status == null) {
            return error(HttpStatus.BAD_REQUEST, "invalid_status");
        }
        taskService.changeStatus(id, status, current, StatusChangeOrigin.UI, null);
        // Re-read: the stored value is the truth for the client (a stale view is corrected by it)
        return taskService.findById(id)
                .map(task -> ResponseEntity.ok(Map.<String, Object>of("id", id, "status", task.getStatus().name())))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "not_found"));
    }

    private static boolean isAssignedTo(GovernanceTask task, User user) {
        return user != null && user.getId() != null && task.getAssignedUser() != null
                && Objects.equals(user.getId(), task.getAssignedUser().getId());
    }

    private static TaskStatus parseStatus(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        try {
            return TaskStatus.valueOf(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(Map.of("error", code));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> unreadableBody() {
        return error(HttpStatus.BAD_REQUEST, "invalid_status");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> unsupportedMediaType() {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_media_type");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, Object>> invalidId() {
        return error(HttpStatus.NOT_FOUND, "not_found");
    }
}
