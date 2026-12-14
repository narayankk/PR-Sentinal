package com.prsentinel.dto.review;

/**
 * Outcome of ingesting a pull request. Every value except {@link #READY_FOR_REVIEW}
 * means requirement context is incomplete; the reason is also given in {@code warnings}.
 */
public enum IngestionStatus {

    /** Jira ticket found and acceptance criteria extracted. */
    READY_FOR_REVIEW,

    /** No Jira key was found in the source branch, title or description. */
    NO_JIRA_TICKET_LINKED,

    /** A Jira key was found, but the Jira ticket does not exist. */
    JIRA_TICKET_NOT_FOUND,

    /** The Jira ticket exists but has no (parsable) acceptance criteria. */
    NO_ACCEPTANCE_CRITERIA
}
