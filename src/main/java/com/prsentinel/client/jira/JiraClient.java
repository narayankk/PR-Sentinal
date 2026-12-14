package com.prsentinel.client.jira;

import com.prsentinel.dto.jira.JiraTicket;

import java.util.Optional;

/**
 * Read access to Jira issues.
 *
 * <p>Implementations, selected with {@code pr-sentinel.jira.client}: {@link MockJiraClient} ({@code mock},
 * default) and {@link JiraRestClient} ({@code rest}, Jira Cloud REST API v3, read-only).
 */
public interface JiraClient {

    /**
     * @param key issue key, e.g. "DEMO-1001"
     * @return the ticket, or empty if no issue has this key
     */
    Optional<JiraTicket> findTicket(String key);
}
