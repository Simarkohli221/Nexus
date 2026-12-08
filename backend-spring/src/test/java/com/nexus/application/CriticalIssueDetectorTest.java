package com.nexus.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CriticalIssueDetectorTest {

    @Test
    void keywordsAreExactlyThoseOfTheNodeBackend() {
        assertThat(CriticalIssueDetector.CRITICAL_KEYWORDS).containsExactly(
                "fake", "invalid", "mismatch", "not cleared", "pending", "outstanding", "dues", "fine");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Document looks FAKE", "Invalid seal", "Name mismatch", "Library NOT CLEARED",
            "Payment pending", "Outstanding balance", "Lab dues remain", "Late fine of 50"})
    void flagsEachKeywordCaseInsensitively(String issue) {
        assertThat(CriticalIssueDetector.isCritical(issue)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Photo slightly blurry", "Stamp present", "", "cleared"})
    void ignoresOtherIssues(String issue) {
        assertThat(CriticalIssueDetector.isCritical(issue)).isFalse();
    }

    @Test
    void substringMatchIsPreservedAsInNode() {
        // Node used String.includes, so "fine" also matches inside "defined"; kept on purpose.
        assertThat(CriticalIssueDetector.isCritical("Signature undefined")).isTrue();
    }

    @Test
    void returnsOnlyCriticalIssuesInOrder() {
        assertThat(CriticalIssueDetector.criticalIssues(List.of("Blurry", "Fake stamp", "OK", "Dues pending")))
                .containsExactly("Fake stamp", "Dues pending");
        assertThat(CriticalIssueDetector.isCritical(null)).isFalse();
    }
}
