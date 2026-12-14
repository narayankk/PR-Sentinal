package com.prsentinel.service.review;

import com.prsentinel.dto.review.PullRequestReviewRequest.AcceptanceCriterion;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Checks the acceptance criterion ids in the model's answer against the criteria of the Jira ticket.
 *
 * <p>Only ids are checked; the model's statuses, reasoning and findings are never changed. Ids are matched
 * ignoring case and surrounding spaces and reported in the ticket's spelling. Every problem is added to the
 * review warnings.
 */
final class CriterionReferenceValidator {

    /** Normalised id → id as written in the ticket, in ticket order. */
    private final Map<String, String> ticketIds = new LinkedHashMap<>();

    CriterionReferenceValidator(List<AcceptanceCriterion> criteria) {
        criteria.forEach(criterion -> ticketIds.putIfAbsent(normalize(criterion.id()), criterion.id()));
    }

    /**
     * Chooses the model's assessment for each ticket criterion.
     *
     * <ul>
     *   <li>unknown or blank ids are ignored;</li>
     *   <li>when a criterion is assessed more than once, the first assessment is used;</li>
     *   <li>criteria without assessment are simply absent from the result.</li>
     * </ul>
     *
     * @param answers the model's criterion entries, in answer order
     * @return ticket id → index of the chosen entry in {@code answers}
     */
    Map<String, Integer> selectAssessments(List<LlmReviewOutput.Criterion> answers, List<String> warnings) {
        Map<String, Integer> selected = new LinkedHashMap<>();
        Map<String, List<String>> statusesById = new LinkedHashMap<>();
        for (int i = 0; i < answers.size(); i++) {
            LlmReviewOutput.Criterion answer = answers.get(i);
            String ticketId = ticketIds.get(normalize(answer.id()));
            if (ticketId == null) {
                warnings.add("The model assessed an unknown acceptance criterion '" + answer.id() + "'; ignored.");
                continue;
            }
            selected.putIfAbsent(ticketId, i);
            statusesById.computeIfAbsent(ticketId, id -> new ArrayList<>()).add(String.valueOf(answer.status()));
        }
        statusesById.forEach((id, statuses) -> {
            if (statuses.size() > 1) {
                boolean conflicting = statuses.stream().distinct().count() > 1;
                warnings.add(id + " was assessed " + statuses.size() + " times by the model"
                        + (conflicting ? " with conflicting statuses " + statuses : "")
                        + "; the first assessment is used.");
            }
        });
        return selected;
    }

    /**
     * @param findingId     e.g. F-2, for the warning
     * @param criterionId   the finding's acceptanceCriterionId as given by the model
     * @return the ticket's id, or null when the finding is unrelated to a criterion or names an unknown one
     */
    String resolveFindingCriterion(String findingId, String criterionId, List<String> warnings) {
        if (criterionId == null || criterionId.isBlank()) {
            return null;
        }
        String ticketId = ticketIds.get(normalize(criterionId));
        if (ticketId == null) {
            warnings.add(findingId + " refers to an unknown acceptance criterion '" + criterionId
                    + "'; the reference was removed, the finding is kept.");
        }
        return ticketId;
    }

    private static String normalize(String id) {
        return Objects.toString(id, "").trim().toUpperCase(Locale.ROOT);
    }
}
