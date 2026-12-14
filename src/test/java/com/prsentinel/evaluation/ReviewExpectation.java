package com.prsentinel.evaluation;

import com.prsentinel.dto.review.AiReview.Category;
import com.prsentinel.dto.review.AiReview.CriterionStatus;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Manually defined expected result of the AI review of one mock merge request (evaluation only).
 *
 * @param mergeRequestIid     mock merge request, e.g. 48
 * @param jiraKey             linked ticket, for the report
 * @param criteria            acceptance criterion id → statuses accepted as correct
 * @param expectedFindings    issues a good review reports
 * @param knownFalsePositives issues a good review does not report
 */
public record ReviewExpectation(
        long mergeRequestIid,
        String jiraKey,
        Map<String, Set<CriterionStatus>> criteria,
        List<FindingPattern> expectedFindings,
        List<FindingPattern> knownFalsePositives) {

    /**
     * A finding recognised by keywords in its title or description (case-insensitive).
     *
     * <p>Every entry of {@code keywords} must occur at the start of a word ("test" matches "tests", not "latest");
     * an entry may list alternatives separated by {@code |}.
     * Example: {@code ["negative", "test|tested"]}.
     *
     * @param name       short label for the report
     * @param categories categories accepted as correct (ignored for false positives)
     */
    public record FindingPattern(String name, List<String> keywords, Set<Category> categories) {
    }
}
