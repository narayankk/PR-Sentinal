package com.prsentinel.model;

/**
 * Where a Jira key was found. The declaration order is also the precedence order:
 * a key from the source branch wins over one from the title, which wins over the description.
 */
public enum JiraKeySource {
    SOURCE_BRANCH,
    TITLE,
    DESCRIPTION
}
