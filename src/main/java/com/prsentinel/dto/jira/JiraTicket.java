package com.prsentinel.dto.jira;

/**
 * A Jira issue as returned by a {@link com.prsentinel.client.jira.JiraClient}.
 *
 * <p>Acceptance criteria are not a separate field: like in most Jira projects they are written
 * inside the description and extracted by {@code AcceptanceCriteriaExtractor}.
 *
 * @param key         issue key, e.g. "DEMO-1001"
 * @param summary     one-line title
 * @param description full description text (may contain an "Acceptance Criteria:" section)
 * @param status      workflow status, e.g. "In Progress"
 * @param issueType   e.g. "Story", "Bug", "Task"
 */
public record JiraTicket(String key, String summary, String description, String status, String issueType) {
}
