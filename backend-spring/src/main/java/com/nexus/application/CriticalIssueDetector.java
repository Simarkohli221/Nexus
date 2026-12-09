package com.nexus.application;

import java.util.List;
import java.util.Locale;

/**
 * The Node backend's AI auto-reject rule, unchanged: an AI-reported issue is critical when
 * its lowercase text contains any of these keywords.
 */
public final class CriticalIssueDetector {

    public static final List<String> CRITICAL_KEYWORDS = List.of(
            "fake", "invalid", "mismatch", "not cleared", "pending", "outstanding", "dues", "fine");

    private CriticalIssueDetector() {
    }

    /** The critical issues among {@code issues}, in their original order. */
    public static List<String> criticalIssues(List<String> issues) {
        return issues.stream().filter(CriticalIssueDetector::isCritical).toList();
    }

    public static boolean isCritical(String issue) {
        if (issue == null) {
            return false;
        }
        String text = issue.toLowerCase(Locale.ROOT);
        return CRITICAL_KEYWORDS.stream().anyMatch(text::contains);
    }
}
