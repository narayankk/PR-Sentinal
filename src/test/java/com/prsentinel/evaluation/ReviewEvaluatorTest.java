package com.prsentinel.evaluation;

import com.prsentinel.dto.review.AiReview;
import com.prsentinel.dto.review.AiReview.Category;
import com.prsentinel.dto.review.AiReview.Confidence;
import com.prsentinel.dto.review.AiReview.CriterionAssessment;
import com.prsentinel.dto.review.AiReview.CriterionStatus;
import com.prsentinel.dto.review.AiReview.Evidence;
import com.prsentinel.dto.review.AiReview.Finding;
import com.prsentinel.dto.review.AiReview.FindingKind;
import com.prsentinel.dto.review.AiReview.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.prsentinel.dto.review.AiReview.CriterionStatus.IMPLEMENTED;
import static com.prsentinel.dto.review.AiReview.CriterionStatus.NOT_IMPLEMENTED;
import static org.assertj.core.api.Assertions.assertThat;

/** The evaluator itself, with small hand-written reviews of MR 50. */
class ReviewEvaluatorTest {

    private static final Evidence VERIFIED = new Evidence("CategoryService.java", 12, 12, "return List.copyOf(categories);", true);

    @Test
    void aCorrectReviewPasses() {
        AiReview review = review(List.of(IMPLEMENTED, NOT_IMPLEMENTED, NOT_IMPLEMENTED), List.of(
                finding("F-1", Category.MISSING_REQUIREMENT, "Duplicate check is case-sensitive", "contains uses equals."),
                finding("F-2", Category.MISSING_REQUIREMENT, "List is not sorted", "Not in alphabetical order."),
                finding("F-3", Category.MISSING_TEST, "No tests added", "addCategory is untested.")));

        ReviewEvaluationReport report = ReviewEvaluator.evaluate("hand-written", ReviewExpectations.MR_50, review);

        assertThat(report.passed()).as(report.toText()).isTrue();
        assertThat(report.criteriaCorrect()).isEqualTo(3);
        assertThat(report.findingsDetected()).hasSize(3);
        assertThat(report.evidenceVerified()).isEqualTo(report.evidenceTotal());
        assertThat(report.toText()).contains("Result:              PASS");
    }

    @Test
    void reportsIncorrectCriteriaWrongCategoriesAndMissedFindingsAsFailures() {
        AiReview review = review(List.of(IMPLEMENTED, IMPLEMENTED, NOT_IMPLEMENTED), List.of(
                finding("F-1", Category.BUG, "Categories are not sorted", "listCategories returns insertion order.")));

        ReviewEvaluationReport report = ReviewEvaluator.evaluate("hand-written", ReviewExpectations.MR_50, review);

        assertThat(report.passed()).isFalse();
        assertThat(report.incorrectCriteria())
                .containsExactly("AC-2: expected [PARTIALLY_IMPLEMENTED, NOT_IMPLEMENTED], actual IMPLEMENTED");
        assertThat(report.wrongCategory())
                .containsExactly("Categories are not sorted alphabetically (F-1): expected [MISSING_REQUIREMENT], actual BUG");
        assertThat(report.findingsMissed())
                .containsExactly("Duplicate check is case-sensitive", "No tests for the new category behaviour");
        assertThat(report.toText()).contains("[INCORRECT criterion] AC-2").contains("Result:              FAIL");
    }

    @Test
    void reportsKnownFalsePositivesAndUnverifiedEvidence() {
        Evidence invented = new Evidence("ProductController.java", 1, 1, "invented", false);
        AiReview review = new AiReview(AiReview.Status.COMPLETED, "s", "m", 1L,
                List.of(assessment("AC-1", IMPLEMENTED), assessment("AC-2", IMPLEMENTED), assessment("AC-3", IMPLEMENTED)),
                List.of(new Finding("F-1", FindingKind.POTENTIAL, Severity.MEDIUM, Category.REGRESSION_RISK,
                        "Regression risk in ProductController", "It does not validate the discount percentage.",
                        null, List.of(invented), Confidence.HIGH, "note")),
                List.of(), List.of());

        ReviewEvaluationReport report = ReviewEvaluator.evaluate("hand-written", ReviewExpectations.MR_48, review);

        assertThat(report.falsePositives()).singleElement().asString().startsWith("ProductController lacks discount validation");
        assertThat(report.unverifiedEvidence()).containsExactly("F-1: ProductController.java");
        assertThat(report.evidenceVerified()).isEqualTo(3);
        assertThat(report.evidenceTotal()).isEqualTo(4);
        assertThat(report.passed()).isFalse();
    }

    @Test
    void matchesKeywordsAtWordStartsOnly() {
        ReviewExpectation.FindingPattern tests = ReviewExpectations.MR_50.expectedFindings().get(2);

        assertThat(ReviewEvaluator.matches(tests, finding("F-1", Category.OTHER, "Missing tests", "x"))).isTrue();
        assertThat(ReviewEvaluator.matches(tests, finding("F-1", Category.OTHER, "Uses the latest list", "x"))).isFalse();
    }

    // ------------------------------------------------------------------ helpers

    private static AiReview review(List<CriterionStatus> statuses, List<Finding> findings) {
        return new AiReview(AiReview.Status.COMPLETED, "s", "m", 1L,
                List.of(assessment("AC-1", statuses.get(0)), assessment("AC-2", statuses.get(1)),
                        assessment("AC-3", statuses.get(2))),
                findings, List.of(), List.of());
    }

    private static CriterionAssessment assessment(String id, CriterionStatus status) {
        return new CriterionAssessment(id, "text", status, "explanation", List.of(VERIFIED));
    }

    private static Finding finding(String id, Category category, String title, String description) {
        return new Finding(id, FindingKind.CONFIRMED, Severity.MEDIUM, category, title, description, null,
                List.of(VERIFIED), Confidence.HIGH, "note");
    }
}
