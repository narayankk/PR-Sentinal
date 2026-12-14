package com.prsentinel.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.client.gitlab.GitLabApiException;
import com.prsentinel.client.jira.JiraApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.List;

/**
 * Central place that converts exceptions into JSON error responses.
 *
 * <p>Responses use Spring's {@link ProblemDetail} (RFC 9457 "problem+json") format, e.g.
 * <pre>{"type":"about:blank","title":"Internal Server Error","status":500,"detail":"...","instance":"/api/v1/..."}</pre>
 *
 * <p>Extending {@link ResponseEntityExceptionHandler} gives correct ProblemDetail responses for
 * standard Spring MVC errors (404 no handler, 405 method not allowed, 400 malformed JSON, ...).
 * On top of that we add field-level validation messages, handlers for our own exceptions,
 * and a catch-all for unexpected exceptions so internal details never leak to clients.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final JsonPropertyPaths jsonPropertyPaths;

    /** Uses Spring Boot's configured ObjectMapper, so error paths match the JSON names Jackson reads. */
    public GlobalExceptionHandler(ObjectMapper objectMapper) {
        this.jsonPropertyPaths = new JsonPropertyPaths(objectMapper);
    }

    /**
     * Bean Validation failed on a {@code @Valid @RequestBody}. Adds an {@code errors} list using the JSON
     * property names of the request, such as {@code ["object_attributes.source_branch: must not be blank"]}
     * (sorted for stable output).
     */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        Object target = ex.getBindingResult().getTarget();
        Class<?> requestType = target == null ? null : target.getClass();

        List<String> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> jsonPropertyPaths.toJsonPath(requestType, error.getField())
                        + ": " + error.getDefaultMessage())
                .sorted()
                .toList();

        ProblemDetail problem = ex.getBody();
        problem.setDetail("Request validation failed.");
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    @ExceptionHandler(UnsupportedWebhookEventException.class)
    public ProblemDetail handleUnsupportedWebhookEvent(UnsupportedWebhookEventException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setTitle("Unsupported webhook event");
        return problem;
    }

    @ExceptionHandler(PullRequestNotFoundException.class)
    public ProblemDetail handlePullRequestNotFound(PullRequestNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Pull request not found");
        return problem;
    }

    /**
     * A GitLab API call failed (real GitLab client only). 503 with {@code Retry-After} for rate limits, otherwise
     * 502 Bad Gateway: the request was valid, the upstream system failed. The message never contains the token.
     */
    @ExceptionHandler(GitLabApiException.class)
    public ResponseEntity<ProblemDetail> handleGitLabApi(GitLabApiException ex) {
        log.warn("GitLab request failed: {}", ex.getMessage());
        HttpStatus status = ex.reason() == GitLabApiException.Reason.RATE_LIMITED
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setTitle("GitLab request failed");
        problem.setProperty("reason", ex.reason().name());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (ex.retryAfterSeconds() != null) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.retryAfterSeconds()));
        }
        return response.body(problem);
    }

    /** A Jira API call failed (real Jira client only). Same mapping as for GitLab: 503 for rate limits, else 502. */
    @ExceptionHandler(JiraApiException.class)
    public ResponseEntity<ProblemDetail> handleJiraApi(JiraApiException ex) {
        log.warn("Jira request failed: {}", ex.getMessage());
        HttpStatus status = ex.reason() == JiraApiException.Reason.RATE_LIMITED
                ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setTitle("Jira request failed");
        problem.setProperty("reason", ex.reason().name());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (ex.retryAfterSeconds() != null) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.retryAfterSeconds()));
        }
        return response.body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred.");
    }
}
