package com.prsentinel.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.dto.review.AiReview;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Evaluates the four recorded real reviews by {@code qwen2.5-coder:7b} (src/test/resources/evaluation/) and prints
 * the reports. The assertions document the known outcome of each recorded run; they do not require the reviews to
 * pass.
 *
 * <p>Run: {@code .\mvnw.cmd test -Dtest=RecordedReviewEvaluationTest}
 */
class RecordedReviewEvaluationTest {

    @Test
    void mr48WithTheInitialPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr48-run1-initial-prompt.json", ReviewExpectations.MR_48);

        assertThat(report.criteriaCorrect()).isEqualTo(3);
        assertThat(report.findingsDetected()).containsExactly("Negative-discount case is not tested (F-2)");
        assertThat(report.findingsMissed()).containsExactly("Rounding test does not exercise rounding");
        assertThat(report.falsePositives()).hasSize(1);
        assertThat(report.passed()).isFalse();
    }

    @Test
    void mr50WithTheInitialPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr50-run1-initial-prompt.json", ReviewExpectations.MR_50);

        assertThat(report.incorrectCriteria())
                .containsExactly("AC-2: expected [PARTIALLY_IMPLEMENTED, NOT_IMPLEMENTED], actual IMPLEMENTED");
        assertThat(report.wrongCategory()).containsExactly(
                "Categories are not sorted alphabetically (F-2): expected [MISSING_REQUIREMENT], actual BUG",
                "No tests for the new category behaviour (F-1): expected [MISSING_TEST], actual BUG");
        assertThat(report.findingsMissed()).containsExactly("Duplicate check is case-sensitive");
        assertThat(report.passed()).isFalse();
    }

    @Test
    void mr48WithThePhase3aPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr48-run2-phase3a-prompt.json", ReviewExpectations.MR_48);

        assertThat(report.criteriaCorrect()).isEqualTo(3);
        assertThat(report.falsePositives()).isEmpty();
        assertThat(report.findingsMissed()).hasSize(2);
        assertThat(report.passed()).isFalse();
    }

    @Test
    void mr50WithThePhase3aPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr50-run2-phase3a-prompt.json", ReviewExpectations.MR_50);

        assertThat(report.incorrectCriteria())
                .containsExactly("AC-2: expected [PARTIALLY_IMPLEMENTED, NOT_IMPLEMENTED], actual IMPLEMENTED");
        assertThat(report.wrongCategory()).containsExactly(
                "Categories are not sorted alphabetically (F-1): expected [MISSING_REQUIREMENT], actual BUG");
        assertThat(report.findingsMissed())
                .containsExactly("Duplicate check is case-sensitive", "No tests for the new category behaviour");
        assertThat(report.passed()).isFalse();
    }

    /** Phase 3C, first prompt version: checks per criterion, but "not found" was treated as UNKNOWN. */
    @Test
    void mr48WithThePhase3cDraftPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr48-run3-phase3c-draft-prompt.json", ReviewExpectations.MR_48);

        assertThat(report.incorrectCriteria()).containsExactly("AC-2: expected [IMPLEMENTED], actual NOT_IMPLEMENTED");
        assertThat(report.findingsDetected()).containsExactly("Negative-discount case is not tested (F-1)");
        assertThat(report.findingsMissed()).containsExactly("Rounding test does not exercise rounding");
        assertThat(report.falsePositives()).isEmpty();
    }

    @Test
    void mr50WithThePhase3cDraftPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr50-run3-phase3c-draft-prompt.json", ReviewExpectations.MR_50);

        assertThat(report.incorrectCriteria()).containsExactly(
                "AC-2: expected [PARTIALLY_IMPLEMENTED, NOT_IMPLEMENTED], actual CANNOT_ASSESS",
                "AC-3: expected [NOT_IMPLEMENTED], actual CANNOT_ASSESS");
        assertThat(report.findingsDetected()).containsExactly("Categories are not sorted alphabetically (F-2)");
        assertThat(report.wrongCategory()).isEmpty();
    }

    /** Phase 3C, final prompt version. */
    @Test
    void mr48WithThePhase3cPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr48-run4-phase3c-prompt.json", ReviewExpectations.MR_48);

        assertThat(report.criteriaCorrect()).isEqualTo(3);
        assertThat(report.findingsMissed())
                .containsExactly("Negative-discount case is not tested", "Rounding test does not exercise rounding");
        assertThat(report.falsePositives()).isEmpty();
        assertThat(report.passed()).isFalse();
    }

    @Test
    void mr50WithThePhase3cPrompt() throws IOException {
        ReviewEvaluationReport report = evaluate("mr50-run4-phase3c-prompt.json", ReviewExpectations.MR_50);

        assertThat(report.criteriaCorrect()).isEqualTo(3); // AC-2 correctly NOT_IMPLEMENTED
        assertThat(report.findingsDetected()).containsExactly("Categories are not sorted alphabetically (F-2)");
        assertThat(report.wrongCategory()).isEmpty();
        // F-1 says "does not handle case-insensitive duplicate detection": right in substance, but outside the
        // expected keywords; the expectation is deliberately not widened.
        assertThat(report.findingsMissed())
                .containsExactly("Duplicate check is case-sensitive", "No tests for the new category behaviour");
        assertThat(report.passed()).isFalse();
    }

    private static ReviewEvaluationReport evaluate(String file, ReviewExpectation expected) throws IOException {
        AiReview review;
        try (InputStream in = new ClassPathResource("evaluation/" + file).getInputStream()) {
            review = new ObjectMapper().readValue(in, AiReview.class);
        }
        ReviewEvaluationReport report = ReviewEvaluator.evaluate("recorded " + file, expected, review);
        System.out.println(report.toText());
        assertThat(report.evidenceVerified()).isEqualTo(report.evidenceTotal()); // all recorded quotes were found
        return report;
    }
}
