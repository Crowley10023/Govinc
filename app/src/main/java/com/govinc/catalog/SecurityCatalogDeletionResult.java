package com.govinc.catalog;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;

import com.govinc.i18n.Messages;

public class SecurityCatalogDeletionResult {
    private boolean success;
    private boolean conflict;
    private String message;
    private Messages messages;
    private List<String> controlsDeleted;
    private List<String> controlsSkipped;
    private List<String> warnings;

    public SecurityCatalogDeletionResult() {
        this.controlsDeleted = new ArrayList<>();
        this.controlsSkipped = new ArrayList<>();
        this.warnings = new ArrayList<>();
    }

    public SecurityCatalogDeletionResult(boolean success, String message) {
        this();
        this.success = success;
        this.message = message;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public List<String> getControlsDeleted() {
        return controlsDeleted;
    }

    public void addControlDeleted(String controlName) {
        this.controlsDeleted.add(controlName);
    }

    public List<String> getControlsSkipped() {
        return controlsSkipped;
    }

    public void addControlSkipped(String controlName) {
        this.controlsSkipped.add(controlName);
    }

    public List<String> getWarnings() {
        return warnings;
    }

    public void addWarning(String warning) {
        this.warnings.add(warning);
    }

    public String getDetailedMessage() {
        StringBuilder sb = new StringBuilder(message);
        
        if (!controlsDeleted.isEmpty()) {
            sb.append("\n\n").append(t("srv.catalog.catalog.deletedControls", "Deleted controls: {0}", String.join(", ", controlsDeleted)));
        }
        
        if (!controlsSkipped.isEmpty()) {
            sb.append("\n\n");
            if (controlsSkipped.size() <= 3) {
                sb.append(t("srv.catalog.catalog.skippedControls", "Controls not deleted (used by other catalogs): {0}",
                        String.join(", ", controlsSkipped)));
            } else {
                sb.append(t("srv.catalog.catalog.skippedControlsMore", "Controls not deleted (used by other catalogs): {0} and {1} more",
                        String.join(", ", controlsSkipped.subList(0, 3)), String.valueOf(controlsSkipped.size() - 3)));
            }
        }
        
        if (!warnings.isEmpty()) {
            sb.append("\n\n").append(t("srv.catalog.catalog.warnings", "Warnings: {0}", String.join("; ", warnings)));
        }
        
        return sb.toString();
    }

    public void useMessages(Messages messages) {
        this.messages = messages;
    }

    public boolean isConflict() {
        return conflict;
    }

    public void setConflict(boolean conflict) {
        this.conflict = conflict;
    }

    private String t(String key, String fallback, Object... args) {
        if (messages != null) {
            return messages.getOrDefault(key, fallback, args);
        }
        return MessageFormat.format(fallback, args);
    }
}