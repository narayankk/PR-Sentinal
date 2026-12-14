package com.prsentinel.model;

/**
 * A Jira key found in pull request text.
 *
 * @param key    e.g. "DEMO-1001"
 * @param source where it was found
 */
public record JiraKeyMatch(String key, JiraKeySource source) {
}
