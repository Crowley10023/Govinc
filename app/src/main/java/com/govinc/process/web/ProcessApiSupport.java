package com.govinc.process.web;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import com.govinc.process.ProcessFeatureService;
import com.govinc.process.ProcessRequestException;
import com.govinc.process.ProcessRequestException.Kind;
import com.govinc.process.definition.graph.ValidationIssue;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared checks and JSON shapes of the process API: feature switch, role, current user and localised findings. */
@Component
public class ProcessApiSupport {

    @Autowired
    private ProcessFeatureService feature;
    @Autowired
    private AuthorizationService authorization;
    @Autowired
    private Messages messages;

    /** The feature must be on (else the API does not exist) and the caller must be ADMIN or ISM (S9). */
    public User requireManager() {
        if (!feature.isEnabled()) {
            throw new ProcessRequestException(Kind.NOT_FOUND, "process.error.disabled");
        }
        if (!authorization.canManageProcesses()) {
            throw new ProcessRequestException(Kind.FORBIDDEN, "process.error.forbidden");
        }
        User user = authorization.getCurrentUser();
        if (user == null) {
            throw new ProcessRequestException(Kind.FORBIDDEN, "process.error.forbidden");
        }
        return user;
    }

    public String message(String key, List<String> args) {
        return messages.getOrDefault(key, key, args.toArray());
    }

    public Map<String, Object> issue(ValidationIssue issue) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("key", issue.messageKey());
        json.put("nodeId", issue.nodeId());
        json.put("args", issue.args());
        json.put("message", message(issue.messageKey(), issue.args()));
        return json;
    }

    public List<Map<String, Object>> issues(List<ValidationIssue> issues) {
        return issues.stream().map(this::issue).toList();
    }

    /** Translated label for an i18n key; the humanised name when no translation exists. */
    public String label(String key, String name) {
        return messages.getOrDefault(key, humanize(name));
    }

    private static String humanize(String name) {
        String text = name.toLowerCase().replace('_', ' ');
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
