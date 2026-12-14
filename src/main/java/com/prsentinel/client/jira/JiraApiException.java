package com.prsentinel.client.jira;

/**
 * A Jira REST API call failed. The message is safe to show to API callers: it never contains credentials, the
 * authorization header or response bodies.
 */
public class JiraApiException extends RuntimeException {

    /** What went wrong, so callers can choose an HTTP status or a retry. */
    public enum Reason {
        /** HTTP 401: email or API token missing, invalid or revoked. */
        UNAUTHORIZED,
        /** HTTP 403: the account lacks the permission for the request. */
        FORBIDDEN,
        /** HTTP 429: Jira rate limit reached. */
        RATE_LIMITED,
        /** HTTP 5xx from Jira. */
        UNAVAILABLE,
        /** Connection failed or timed out. */
        UNREACHABLE,
        /** Anything else: other HTTP status, or a response that could not be read. */
        ERROR
    }

    private final Reason reason;
    private final Long retryAfterSeconds;

    public JiraApiException(Reason reason, String message, Long retryAfterSeconds) {
        super(message);
        this.reason = reason;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Reason reason() {
        return reason;
    }

    /** Seconds to wait before retrying, from Jira's {@code Retry-After} header; {@code null} if not given. */
    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
