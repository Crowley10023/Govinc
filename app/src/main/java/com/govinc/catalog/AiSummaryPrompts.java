package com.govinc.catalog;

/**
 * CR-007 point 3: the instruction of the AI summaries (management summary and PDF report) is configured per security
 * catalog. A blank catalog prompt falls back to the built-in prompt. The prompt only replaces the <em>instruction</em>;
 * the data and the technical output rules are added by the application.
 */
public final class AiSummaryPrompts {

    public static final String DEFAULT = "Summarize the following security assessment for management: overall security posture, "
            + "key findings, main risks and recommended next steps. Be concise and factual.";

    /** Maximum length of {@link SecurityCatalog#getAiSummaryPrompt()} in characters. */
    public static final int MAX_LENGTH = 4000;

    private AiSummaryPrompts() {
    }

    /** The catalog prompt when it is not blank, else the built-in prompt. */
    public static String resolve(SecurityCatalog catalog) {
        String prompt = catalog != null ? catalog.getAiSummaryPrompt() : null;
        return prompt == null || prompt.isBlank() ? DEFAULT : prompt.strip();
    }
}
