package com.nexus.ai;

import java.util.List;

/**
 * A validated model answer: the Node {@code aiAnalysis} fields.
 */
public record AiDocumentAnalysis(String documentType, String summary, List<String> issues) {

    public AiDocumentAnalysis {
        issues = List.copyOf(issues);
    }
}
