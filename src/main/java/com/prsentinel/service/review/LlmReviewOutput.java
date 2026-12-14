package com.prsentinel.service.review;

import java.util.List;

/**
 * The model's answer as defined by {@code review/review-output-schema.json}. Enum values are kept as strings
 * and validated afterwards, so an unexpected value never makes the whole answer unreadable.
 */
record LlmReviewOutput(String summary, List<Criterion> acceptanceCriteria, List<Finding> findings,
                       List<String> limitations) {

    /**
     * @param checks       the model's check of each required behaviour against the code (reasoning before the status)
     * @param testCoverage the model's note on which provided test covers the criterion
     */
    record Criterion(String id, String status, String explanation, List<Evidence> evidence, List<Check> checks,
                     String testCoverage) {

        Criterion(String id, String status, String explanation, List<Evidence> evidence) {
            this(id, status, explanation, evidence, List.of(), null);
        }
    }

    /** @param result SATISFIED, NOT_SATISFIED or UNKNOWN */
    record Check(String requirement, String code, String actualBehaviour, String result) {
    }

    record Finding(String title, String description, String kind, String severity, String category,
                   String confidence, String acceptanceCriterionId, List<Evidence> evidence) {
    }

    record Evidence(String filePath, Integer startLine, Integer endLine, String snippet) {
    }
}
