package com.prsentinel.client.jira;

import com.fasterxml.jackson.databind.JsonNode;
import com.prsentinel.dto.jira.JiraTicket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.DefaultUriBuilderFactory;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;

/**
 * {@link JiraClient} for Jira Cloud (REST API v3), read-only: one request per issue,
 * {@code GET /rest/api/3/issue/{key}?fields=summary,description,status,issuetype[,<acceptance criteria field>]}.
 *
 * <p>The description is in Atlassian Document Format and is converted to plain text ({@link AdfText}) so that the
 * existing {@link com.prsentinel.service.AcceptanceCriteriaExtractor} can read it. If the project keeps acceptance
 * criteria in a custom field ({@code pr-sentinel.jira.acceptance-criteria-field}, e.g. {@code customfield_10035}),
 * that field is appended to the description as an "Acceptance Criteria" section.
 *
 * <p>Authentication: HTTP Basic with the account's email address and an Atlassian API token. They are sent only in
 * the {@code Authorization} header and never logged or put into messages. Without them, only issues visible to
 * anonymous users can be read.
 *
 * <p>Active when {@code pr-sentinel.jira.client=rest}; requires {@code pr-sentinel.jira.base-url}.
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.jira.client", havingValue = "rest")
public class JiraRestClient implements JiraClient {

    private static final Logger log = LoggerFactory.getLogger(JiraRestClient.class);
    private static final String BASE_FIELDS = "summary,description,status,issuetype";

    private final RestClient restClient;
    private final String baseUrl;
    private final String acceptanceCriteriaField;

    @Autowired
    public JiraRestClient(RestClient.Builder builder,
                          @Value("${pr-sentinel.jira.base-url:}") String baseUrl,
                          @Value("${pr-sentinel.jira.email:}") String email,
                          @Value("${pr-sentinel.jira.api-token:}") String apiToken,
                          @Value("${pr-sentinel.jira.timeout-seconds:30}") int timeoutSeconds,
                          @Value("${pr-sentinel.jira.acceptance-criteria-field:}") String acceptanceCriteriaField) {
        this(configure(builder, baseUrl, email, apiToken, timeoutSeconds).build(), baseUrl, acceptanceCriteriaField);
    }

    /** For tests: a RestClient bound to a mock server (prepared with {@link #configure}). */
    JiraRestClient(RestClient restClient, String baseUrl, String acceptanceCriteriaField) {
        this.restClient = restClient;
        this.baseUrl = normalise(baseUrl);
        this.acceptanceCriteriaField = acceptanceCriteriaField == null ? "" : acceptanceCriteriaField.strip();
    }

    /**
     * Prepares a RestClient builder for Jira: base URL, encoding of URI variables, Basic authentication (if email
     * and token are given), JSON accept header and timeouts.
     *
     * @throws IllegalStateException if the base URL is missing
     */
    static RestClient.Builder configure(RestClient.Builder builder, String baseUrl, String email, String apiToken,
                                        int timeoutSeconds) {
        String url = normalise(baseUrl);
        DefaultUriBuilderFactory uriFactory = new DefaultUriBuilderFactory(url);
        uriFactory.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.VALUES_ONLY);

        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        builder.uriBuilderFactory(uriFactory).requestFactory(requestFactory)
                .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE);
        if (email != null && !email.isBlank() && apiToken != null && !apiToken.isBlank()) {
            builder.defaultHeaders(headers -> headers.setBasicAuth(email.strip(), apiToken.strip()));
            log.info("Jira API at {} (credentials configured)", url);
        } else {
            log.info("Jira API at {} without credentials: only issues visible to anonymous users are accessible", url);
        }
        if (url.startsWith("http://") && !url.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?")) {
            log.warn("The Jira base URL uses plain http: the credentials are sent unencrypted");
        }
        return builder;
    }

    @Override
    public Optional<JiraTicket> findTicket(String key) {
        String fields = acceptanceCriteriaField.isEmpty() ? BASE_FIELDS : BASE_FIELDS + "," + acceptanceCriteriaField;
        JsonNode issue;
        try {
            issue = restClient.get().uri("/rest/api/3/issue/{key}?fields={fields}", key, fields)
                    .retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty(); // also returned by Jira when the account cannot see the issue
        } catch (RestClientException e) {
            throw translate(e);
        }
        if (issue == null || !issue.path("fields").isObject()) {
            throw new JiraApiException(JiraApiException.Reason.ERROR,
                    "Unexpected Jira response for issue " + key + ": no issue fields.", null);
        }
        JsonNode issueFields = issue.get("fields");
        JiraTicket ticket = new JiraTicket(
                issue.path("key").asText(key),
                issueFields.path("summary").asText(null),
                description(issueFields),
                issueFields.path("status").path("name").asText(null),
                issueFields.path("issuetype").path("name").asText(null));
        log.info("Fetched Jira issue {} ({}, {})", ticket.key(), ticket.issueType(), ticket.status());
        return Optional.of(ticket);
    }

    /** Description as plain text, plus the acceptance criteria custom field (if configured and filled in). */
    private String description(JsonNode fields) {
        String description = AdfText.toText(fields.get("description"));
        if (acceptanceCriteriaField.isEmpty()) {
            return description;
        }
        String criteria = AdfText.toText(fields.get(acceptanceCriteriaField));
        if (criteria == null || criteria.isBlank()) {
            return description;
        }
        String section = criteria.toLowerCase().contains("acceptance criteria") ? criteria
                : "Acceptance Criteria:\n" + criteria;
        return description == null || description.isBlank() ? section : description + "\n\n" + section;
    }

    /** Safe message: status and issue endpoint only, never headers or response bodies. */
    private JiraApiException translate(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            return switch (status) {
                case 401 -> new JiraApiException(JiraApiException.Reason.UNAUTHORIZED,
                        "Jira rejected the request (HTTP 401): the email or API token is missing, invalid or revoked.", null);
                case 403 -> new JiraApiException(JiraApiException.Reason.FORBIDDEN,
                        "Jira denied access (HTTP 403): the account needs the Browse projects permission.", null);
                case 429 -> {
                    Long retryAfter = retryAfter(response);
                    yield new JiraApiException(JiraApiException.Reason.RATE_LIMITED, "Jira rate limit reached (HTTP 429)"
                            + (retryAfter == null ? "." : "; retry after " + retryAfter + " seconds."), retryAfter);
                }
                default -> new JiraApiException(status >= 500 ? JiraApiException.Reason.UNAVAILABLE
                        : JiraApiException.Reason.ERROR, "Jira returned HTTP " + status + " for GET /rest/api/3/issue.", null);
            };
        }
        if (e instanceof ResourceAccessException) {
            return new JiraApiException(JiraApiException.Reason.UNREACHABLE,
                    "Jira at " + baseUrl + " could not be reached (connection failed or timed out).", null);
        }
        return new JiraApiException(JiraApiException.Reason.ERROR, "Unexpected Jira response for GET /rest/api/3/issue.", null);
    }

    private static Long retryAfter(RestClientResponseException response) {
        String value = response.getResponseHeaders() == null ? null : response.getResponseHeaders().getFirst("Retry-After");
        try {
            return value == null ? null : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String normalise(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("The Jira base URL is not configured: set pr-sentinel.jira.base-url "
                    + "(e.g. in config/application-local.yml), e.g. https://your-site.atlassian.net");
        }
        return baseUrl.strip().replaceAll("/+$", "");
    }
}
