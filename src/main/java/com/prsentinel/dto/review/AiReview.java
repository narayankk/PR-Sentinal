package com.prsentinel.dto.review;

import java.util.List;

/**
 * AI review of a pull request (Phase 3). Part of the webhook response ({@code aiReview}); independent of the
 * ingestion status (Phase 1) and the code analysis status (Phase 2).
 *
 * <p>Every evidence item was checked against the real diff and source ({@link Evidence#verified()}). Findings
 * without any verified evidence are never reported as {@code CONFIRMED} or {@code POTENTIAL}.
 *
 * @param status             outcome of the review
 * @param summary            short overall assessment
 * @param model              provider/model that produced the review, null if no model was called
 * @param durationMs         time spent on the model call, null if no model was called
 * @param acceptanceCriteria one assessment per acceptance criterion of the ticket, in ticket order
 * @param findings           issues found, most certain and most severe first; may be empty
 * @param limitations        what the review could not take into account
 * @param warnings           processing notes (downgraded findings, omitted sources) and errors
 */
public record AiReview(
        Status status,
        String summary,
        String model,
        Long durationMs,
        List<CriterionAssessment> acceptanceCriteria,
        List<Finding> findings,
        List<String> limitations,
        List<String> warnings) {

    public enum Status {
        /** The model was called and its answer processed. */
        COMPLETED,
        /** No review was attempted (AI review disabled or nothing to review). */
        SKIPPED,
        /** The review was attempted but failed (model unreachable, invalid answer, ...). */
        FAILED
    }

    public enum CriterionStatus { IMPLEMENTED, PARTIALLY_IMPLEMENTED, NOT_IMPLEMENTED, CANNOT_ASSESS }

    /** How certain a finding is: observed in the code, possible problem, or concern that cannot be verified. */
    public enum FindingKind { CONFIRMED, POTENTIAL, UNVERIFIED }

    public enum Severity { HIGH, MEDIUM, LOW, INFO }

    public enum Category { MISSING_REQUIREMENT, BUG, SUSPICIOUS_IMPLEMENTATION, REGRESSION_RISK, MISSING_TEST, OTHER }

    public enum Confidence { HIGH, MEDIUM, LOW }

    public static AiReview skipped(String reason) {
        return new AiReview(Status.SKIPPED, reason, null, null, List.of(), List.of(), List.of(), List.of());
    }

    public static AiReview failed(String reason, String model, Long durationMs) {
        return new AiReview(Status.FAILED, "AI review failed; Phase 1 and Phase 2 results are unaffected.", model,
                durationMs, List.of(), List.of(), List.of(), List.of(reason));
    }

    /**
     * @param id          acceptance criterion id, e.g. AC-1
     * @param text        criterion text
     * @param status      assessment
     * @param explanation reasoning, including why it cannot be assessed
     * @param evidence    supporting code
     */
    public record CriterionAssessment(String id, String text, CriterionStatus status, String explanation,
                                      List<Evidence> evidence) {
    }

    /**
     * @param id                    F-1, F-2, ...
     * @param acceptanceCriterionId related acceptance criterion, if any
     * @param verificationNote      result of the evidence check, e.g. why the finding was downgraded
     */
    public record Finding(
            String id,
            FindingKind kind,
            Severity severity,
            Category category,
            String title,
            String description,
            String acceptanceCriterionId,
            List<Evidence> evidence,
            Confidence confidence,
            String verificationNote) {
    }

    /**
     * A quote from the diff or source.
     *
     * @param filePath  repository path
     * @param startLine first line in the new file version (corrected to the actual location when the quote was found)
     * @param endLine   last line
     * @param snippet   quoted code
     * @param verified  true when the snippet was found in that file's source or diff
     */
    public record Evidence(String filePath, Integer startLine, Integer endLine, String snippet, boolean verified) {
    }
}
