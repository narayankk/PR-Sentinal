package com.prsentinel.client.gitlab;

/**
 * A GitLab REST API call failed. The message is safe to show to API callers: it never contains the access token
 * or response bodies.
 */
public class GitLabApiException extends RuntimeException {

    /** What went wrong, so callers can choose an HTTP status or a retry. */
    public enum Reason {
        /** HTTP 404 for something that should exist (e.g. the diffs of a merge request that was found). */
        NOT_FOUND,
        /** HTTP 401: token missing, invalid, expired or revoked. */
        UNAUTHORIZED,
        /** HTTP 403: token lacks the scope or the role for the request. */
        FORBIDDEN,
        /** HTTP 429: GitLab rate limit reached. */
        RATE_LIMITED,
        /** HTTP 5xx from GitLab. */
        UNAVAILABLE,
        /** Connection failed or timed out. */
        UNREACHABLE,
        /** Anything else (other HTTP status, unreadable response). */
        ERROR
    }

    private final Reason reason;
    private final Long retryAfterSeconds;

    public GitLabApiException(Reason reason, String message, Long retryAfterSeconds) {
        super(message);
        this.reason = reason;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Reason reason() {
        return reason;
    }

    /** Seconds to wait before retrying, from GitLab's {@code Retry-After} header; {@code null} if not given. */
    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
