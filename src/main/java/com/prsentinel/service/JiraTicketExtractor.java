package com.prsentinel.service;

import com.prsentinel.model.JiraKeyMatch;
import com.prsentinel.model.JiraKeySource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Finds Jira issue keys (e.g. {@code DEMO-1001}) in pull request text.
 *
 * <h2>Key format</h2>
 * A project key (an uppercase letter followed by one or more uppercase letters, digits or underscores),
 * a hyphen, and an issue number that does not start with 0. The key must not be glued to other letters
 * or digits: {@code feature/DEMO-1001-epc} matches, {@code XDEMO-1A} does not.
 * Keys are matched case-sensitively, as Jira stores them in uppercase; {@code demo-1001} is not matched.
 *
 * <h2>Avoiding false positives</h2>
 * Many technical terms have the same shape as a Jira key ({@code UTF-8}, {@code SHA-256}, {@code SGTIN-96}).
 * <ul>
 *   <li>If {@code pr-sentinel.jira.project-keys} is configured (e.g. {@code DEMO,SAMPLE}), only keys of those
 *       Jira projects are accepted. This is the reliable option and is recommended.</li>
 *   <li>If it is empty, any key-shaped text is accepted except well-known technical prefixes
 *       ({@link #NON_JIRA_PREFIXES}).</li>
 * </ul>
 *
 * <h2>Precedence (deterministic)</h2>
 * <ol>
 *   <li>Source branch, then title, then description ({@link JiraKeySource} order).</li>
 *   <li>Within one text, left to right.</li>
 *   <li>A key found again later is ignored (no duplicates).</li>
 * </ol>
 * The first element of the returned list is therefore the key to use.
 */
@Component
public class JiraTicketExtractor {

    private static final Pattern JIRA_KEY =
            Pattern.compile("(?<![A-Za-z0-9])([A-Z][A-Z0-9_]+)-([1-9][0-9]*)(?![A-Za-z0-9])");

    /** Prefixes that look like Jira project keys but are well-known technical terms. */
    private static final Set<String> NON_JIRA_PREFIXES = Set.of(
            "UTF", "ISO", "SHA", "MD", "RFC", "HTTP", "TLS", "SSL", "CVE", "JSR", "JEP", "AES", "RSA", "UTC", "GMT");

    /** Upper-case Jira project keys to accept; empty means "accept any". */
    private final Set<String> allowedProjectKeys;

    /**
     * @param projectKeys comma-separated Jira project keys, e.g. "DEMO,SAMPLE"; blank accepts any project key
     */
    public JiraTicketExtractor(@Value("${pr-sentinel.jira.project-keys:}") String projectKeys) {
        this.allowedProjectKeys = Arrays.stream(projectKeys.split(","))
                .map(String::trim)
                .filter(key -> !key.isEmpty())
                .map(String::toUpperCase)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Returns all distinct Jira keys in precedence order (see class documentation).
     * Any argument may be null. Returns an empty list when no key is found.
     */
    public List<JiraKeyMatch> extract(String sourceBranch, String title, String description) {
        // LinkedHashMap keeps insertion order and lets us skip duplicate keys.
        Map<String, JiraKeyMatch> matchesByKey = new LinkedHashMap<>();
        addMatches(matchesByKey, sourceBranch, JiraKeySource.SOURCE_BRANCH);
        addMatches(matchesByKey, title, JiraKeySource.TITLE);
        addMatches(matchesByKey, description, JiraKeySource.DESCRIPTION);
        return List.copyOf(matchesByKey.values());
    }

    private void addMatches(Map<String, JiraKeyMatch> matchesByKey, String text, JiraKeySource source) {
        if (text == null || text.isBlank()) {
            return;
        }
        Matcher matcher = JIRA_KEY.matcher(text);
        while (matcher.find()) {
            String projectKey = matcher.group(1);
            if (!isAcceptedProjectKey(projectKey)) {
                continue;
            }
            String key = matcher.group();
            matchesByKey.putIfAbsent(key, new JiraKeyMatch(key, source));
        }
    }

    private boolean isAcceptedProjectKey(String projectKey) {
        if (!allowedProjectKeys.isEmpty()) {
            return allowedProjectKeys.contains(projectKey);
        }
        return !NON_JIRA_PREFIXES.contains(projectKey);
    }
}
