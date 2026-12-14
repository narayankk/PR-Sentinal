package com.prsentinel.evaluation;

import com.prsentinel.dto.review.AiReview;
import com.prsentinel.dto.review.AiReview.CriterionAssessment;
import com.prsentinel.dto.review.AiReview.Evidence;
import com.prsentinel.dto.review.AiReview.Finding;
import com.prsentinel.evaluation.ReviewExpectation.FindingPattern;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Compares a finished AI review with a {@link ReviewExpectation}. Read-only: the review is not changed.
 *
 * <p>Findings are matched by keywords (at the start of a word) in their title and description only (not in quoted code, which would match
 * test method names and similar). A review passes when every criterion status is accepted, every expected finding
 * is reported with an accepted category, no known false positive is reported, and all evidence is verified.
 */
public final class ReviewEvaluator {

    private ReviewEvaluator() {
    }

    public static ReviewEvaluationReport evaluate(String label, ReviewExpectation expected, AiReview review) {
        List<String> failures = new ArrayList<>();
        if (review.status() != AiReview.Status.COMPLETED) {
            failures.add("Review status is " + review.status() + ", not COMPLETED.");
        }

        // acceptance criteria
        List<String> incorrectCriteria = new ArrayList<>();
        int correct = 0;
        for (Map.Entry<String, Set<AiReview.CriterionStatus>> entry : new TreeMap<>(expected.criteria()).entrySet()) {
            Optional<CriterionAssessment> actual = review.acceptanceCriteria().stream()
                    .filter(assessment -> entry.getKey().equals(assessment.id())).findFirst();
            String actualStatus = actual.map(assessment -> String.valueOf(assessment.status())).orElse("not assessed");
            if (actual.isPresent() && entry.getValue().contains(actual.get().status())) {
                correct++;
            } else {
                incorrectCriteria.add(entry.getKey() + ": expected " + entry.getValue().stream().sorted().toList()
                        + ", actual " + actualStatus);
            }
        }
        incorrectCriteria.forEach(item -> failures.add("Incorrect criterion assessment " + item));

        // expected findings
        List<String> detected = new ArrayList<>();
        List<String> wrongCategory = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        for (FindingPattern pattern : expected.expectedFindings()) {
            List<Finding> matches = review.findings().stream().filter(finding -> matches(pattern, finding)).toList();
            Optional<Finding> rightCategory = matches.stream()
                    .filter(finding -> pattern.categories().contains(finding.category())).findFirst();
            if (rightCategory.isPresent()) {
                detected.add(pattern.name() + " (" + rightCategory.get().id() + ")");
            } else if (!matches.isEmpty()) {
                wrongCategory.add(pattern.name() + " (" + matches.get(0).id() + "): expected "
                        + pattern.categories().stream().sorted().toList() + ", actual " + matches.get(0).category());
            } else {
                missed.add(pattern.name());
            }
        }
        wrongCategory.forEach(item -> failures.add("Wrong category: " + item));
        missed.forEach(item -> failures.add("Missed expected finding: " + item));

        // known false positives
        List<String> falsePositives = new ArrayList<>();
        for (FindingPattern pattern : expected.knownFalsePositives()) {
            review.findings().stream().filter(finding -> matches(pattern, finding)).findFirst()
                    .ifPresent(finding -> falsePositives.add(pattern.name() + " (" + finding.id() + ": " + finding.title() + ")"));
        }
        falsePositives.forEach(item -> failures.add("Known false positive reported: " + item));

        // evidence
        List<String> unverified = new ArrayList<>();
        int total = 0;
        int verified = 0;
        for (CriterionAssessment assessment : review.acceptanceCriteria()) {
            for (Evidence evidence : assessment.evidence()) {
                total++;
                if (evidence.verified()) verified++; else unverified.add(assessment.id() + ": " + evidence.filePath());
            }
        }
        for (Finding finding : review.findings()) {
            for (Evidence evidence : finding.evidence()) {
                total++;
                if (evidence.verified()) verified++; else unverified.add(finding.id() + ": " + evidence.filePath());
            }
        }
        if (!unverified.isEmpty()) {
            failures.add(unverified.size() + " evidence item(s) not verified.");
        }

        return new ReviewEvaluationReport(label, expected.mergeRequestIid(), expected.jiraKey(),
                String.valueOf(review.status()), expected.criteria().size(), correct, incorrectCriteria, detected,
                wrongCategory, missed, falsePositives, total, verified, unverified, failures);
    }

    /**
     * Every keyword entry must occur in the title or description at the start of a word ("test" matches "tests",
     * not "latest"); "a|b" means a or b.
     */
    static boolean matches(FindingPattern pattern, Finding finding) {
        String text = (Stream.of(finding.title(), finding.description())
                .map(part -> part == null ? "" : part).reduce("", (a, b) -> a + " " + b)).toLowerCase(Locale.ROOT);
        return pattern.keywords().stream().allMatch(entry ->
                Arrays.stream(entry.toLowerCase(Locale.ROOT).split("\\|"))
                        .anyMatch(keyword -> Pattern.compile("\\b" + Pattern.quote(keyword)).matcher(text).find()));
    }
}
