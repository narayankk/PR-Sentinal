package com.prsentinel.service.review;

import com.prsentinel.dto.review.PullRequestReviewRequest.AcceptanceCriterion;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CriterionReferenceValidatorTest {

    private final CriterionReferenceValidator validator = new CriterionReferenceValidator(List.of(
            new AcceptanceCriterion("AC-1", "first"),
            new AcceptanceCriterion("AC-2", "second")));
    private final List<String> warnings = new ArrayList<>();

    @Test
    void acceptsAValidAnswerWithoutWarnings() {
        Map<String, Integer> selected = validator.selectAssessments(
                List.of(answer("AC-1", "IMPLEMENTED"), answer(" ac-2 ", "NOT_IMPLEMENTED")), warnings);

        assertThat(selected).containsExactly(Map.entry("AC-1", 0), Map.entry("AC-2", 1));
        assertThat(validator.resolveFindingCriterion("F-1", "ac-2", warnings)).isEqualTo("AC-2");
        assertThat(validator.resolveFindingCriterion("F-2", "", warnings)).isNull();
        assertThat(validator.resolveFindingCriterion("F-3", null, warnings)).isNull();
        assertThat(warnings).isEmpty();
    }

    @Test
    void ignoresUnknownAndBlankCriterionIds() {
        Map<String, Integer> selected = validator.selectAssessments(
                List.of(answer("AC-9", "NOT_IMPLEMENTED"), answer("", "IMPLEMENTED"), answer("AC-1", "IMPLEMENTED")),
                warnings);

        assertThat(selected).containsExactly(Map.entry("AC-1", 2));
        assertThat(warnings).containsExactly(
                "The model assessed an unknown acceptance criterion 'AC-9'; ignored.",
                "The model assessed an unknown acceptance criterion ''; ignored.");
    }

    @Test
    void removesUnknownCriterionReferencesFromFindings() {
        assertThat(validator.resolveFindingCriterion("F-2", "AC-7", warnings)).isNull();

        assertThat(warnings).containsExactly(
                "F-2 refers to an unknown acceptance criterion 'AC-7'; the reference was removed, the finding is kept.");
    }

    @Test
    void usesTheFirstOfDuplicateAssessmentsAndReportsConflicts() {
        Map<String, Integer> selected = validator.selectAssessments(List.of(
                answer("AC-1", "IMPLEMENTED"), answer("AC-2", "IMPLEMENTED"),
                answer("AC-1", "NOT_IMPLEMENTED"), answer("AC-2", "IMPLEMENTED")), warnings);

        assertThat(selected).containsExactly(Map.entry("AC-1", 0), Map.entry("AC-2", 1));
        assertThat(warnings).containsExactly(
                "AC-1 was assessed 2 times by the model with conflicting statuses [IMPLEMENTED, NOT_IMPLEMENTED]; "
                        + "the first assessment is used.",
                "AC-2 was assessed 2 times by the model; the first assessment is used.");
    }

    private static LlmReviewOutput.Criterion answer(String id, String status) {
        return new LlmReviewOutput.Criterion(id, status, "explanation", List.of());
    }
}
