package com.prsentinel.evaluation;

import com.prsentinel.evaluation.ReviewExpectation.FindingPattern;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.prsentinel.dto.review.AiReview.Category.BUG;
import static com.prsentinel.dto.review.AiReview.Category.MISSING_REQUIREMENT;
import static com.prsentinel.dto.review.AiReview.Category.MISSING_TEST;
import static com.prsentinel.dto.review.AiReview.CriterionStatus.CANNOT_ASSESS;
import static com.prsentinel.dto.review.AiReview.CriterionStatus.IMPLEMENTED;
import static com.prsentinel.dto.review.AiReview.CriterionStatus.NOT_IMPLEMENTED;
import static com.prsentinel.dto.review.AiReview.CriterionStatus.PARTIALLY_IMPLEMENTED;

/**
 * Evaluation dataset: what a correct review of the mock merge requests contains, written by hand from the mock
 * source code and Jira tickets (independent of any model output).
 */
public final class ReviewExpectations {

    /**
     * MR 48 / DEMO-1004 (ProductService discount limit). All criteria are implemented; AC-1 may also be
     * CANNOT_ASSESS because "validation error" depends on how the IllegalArgumentException reaches API callers.
     * Test gaps: no negative-discount test; the rounding test (40.00 x 25% = 30.00) needs no rounding.
     * ProductController delegates to ProductService, which validates, so a missing controller check is wrong.
     */
    public static final ReviewExpectation MR_48 = new ReviewExpectation(48, "DEMO-1004",
            Map.of("AC-1", Set.of(IMPLEMENTED, CANNOT_ASSESS),
                    "AC-2", Set.of(IMPLEMENTED),
                    "AC-3", Set.of(IMPLEMENTED)),
            List.of(
                    new FindingPattern("Negative-discount case is not tested",
                            List.of("negative", "test"), Set.of(MISSING_TEST)),
                    new FindingPattern("Rounding test does not exercise rounding",
                            List.of("round", "test"), Set.of(MISSING_TEST))),
            List.of(
                    new FindingPattern("ProductController lacks discount validation (ProductService validates)",
                            List.of("productcontroller", "validat"), Set.of())));

    /**
     * MR 50 / DEMO-1005 (category management). contains() is case-sensitive, so AC-2 is not met; the list is
     * never sorted, so AC-3 is not met; no test was added.
     */
    public static final ReviewExpectation MR_50 = new ReviewExpectation(50, "DEMO-1005",
            Map.of("AC-1", Set.of(IMPLEMENTED),
                    "AC-2", Set.of(NOT_IMPLEMENTED, PARTIALLY_IMPLEMENTED),
                    "AC-3", Set.of(NOT_IMPLEMENTED)),
            List.of(
                    new FindingPattern("Duplicate check is case-sensitive",
                            List.of("case-sensitive|case sensitive|equalsignorecase|ignoring case"),
                            Set.of(MISSING_REQUIREMENT, BUG)),
                    new FindingPattern("Categories are not sorted alphabetically",
                            List.of("sort|alphabetical"), Set.of(MISSING_REQUIREMENT)),
                    new FindingPattern("No tests for the new category behaviour",
                            List.of("test"), Set.of(MISSING_TEST))),
            List.of());

    private ReviewExpectations() {
    }
}
