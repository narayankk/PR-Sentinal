package com.prsentinel.evaluation;

import java.util.List;

/**
 * Result of comparing one AI review with its {@link ReviewExpectation}.
 *
 * @param label               which review was evaluated, e.g. a recorded file name or "live"
 * @param incorrectCriteria   e.g. "AC-2: expected [NOT_IMPLEMENTED], actual IMPLEMENTED"
 * @param findingsDetected    expected findings reported with an accepted category, e.g. "Name (F-1)"
 * @param wrongCategory       expected findings reported, but with another category
 * @param findingsMissed      expected findings not reported at all
 * @param falsePositives      known false positives that were reported
 * @param unverifiedEvidence  evidence items whose quote was not found in the code
 * @param failures            reasons why the evaluation did not pass; empty = PASS
 */
public record ReviewEvaluationReport(
        String label,
        long mergeRequestIid,
        String jiraKey,
        String reviewStatus,
        int criteriaEvaluated,
        int criteriaCorrect,
        List<String> incorrectCriteria,
        List<String> findingsDetected,
        List<String> wrongCategory,
        List<String> findingsMissed,
        List<String> falsePositives,
        int evidenceTotal,
        int evidenceVerified,
        List<String> unverifiedEvidence,
        List<String> failures) {

    public boolean passed() {
        return failures.isEmpty();
    }

    public String toText() {
        StringBuilder text = new StringBuilder();
        text.append("=== AI review evaluation: MR !").append(mergeRequestIid).append(" (").append(jiraKey).append(") - ")
                .append(label).append(" ===\n")
                .append("Review status:       ").append(reviewStatus).append('\n')
                .append("Criteria correct:    ").append(criteriaCorrect).append(" of ").append(criteriaEvaluated).append('\n');
        list(text, "INCORRECT criterion", incorrectCriteria);
        text.append("Expected findings:   ").append(findingsDetected.size()).append(" detected, ")
                .append(wrongCategory.size()).append(" wrong category, ").append(findingsMissed.size()).append(" missed\n");
        list(text, "detected", findingsDetected);
        list(text, "WRONG CATEGORY", wrongCategory);
        list(text, "MISSED", findingsMissed);
        text.append("Known false positives reported: ").append(falsePositives.size()).append('\n');
        list(text, "FALSE POSITIVE", falsePositives);
        text.append("Evidence verified:   ").append(evidenceVerified).append(" of ").append(evidenceTotal).append('\n');
        list(text, "UNVERIFIED", unverifiedEvidence);
        text.append("Result:              ").append(passed() ? "PASS" : "FAIL (" + failures.size() + " problem(s))").append('\n');
        return text.toString();
    }

    private static void list(StringBuilder text, String marker, List<String> items) {
        items.forEach(item -> text.append("  [").append(marker).append("] ").append(item).append('\n'));
    }
}
