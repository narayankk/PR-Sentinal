package com.prsentinel.client.gitlab;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.DefaultUriBuilderFactory;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Small read-only helper for the GitLab REST API v4, shared by {@link GitLabRestClient} and
 * {@link com.prsentinel.client.source.GitLabCodeSourceProvider}. It only sends {@code GET} requests.
 *
 * <ul>
 *   <li>The access token is sent in the {@code PRIVATE-TOKEN} header. It is never logged or put into URLs or
 *       exception messages.</li>
 *   <li>URI variables are fully encoded, so a file path {@code src/main/A.java} becomes {@code src%2Fmain%2FA.java}
 *       as GitLab requires.</li>
 *   <li>Errors are translated into {@link GitLabApiException} with a safe message.</li>
 * </ul>
 */
public class GitLabApi {

    private static final Logger log = LoggerFactory.getLogger(GitLabApi.class);

    static final int PER_PAGE = 100;
    /** Safety limit for paginated lists: 100 pages of 100 entries. */
    static final int MAX_PAGES = 100;

    private final RestClient restClient;
    private final String baseUrl;

    public GitLabApi(RestClient restClient, String baseUrl) {
        this.restClient = restClient;
        this.baseUrl = normalise(baseUrl);
    }

    /**
     * Prepares a RestClient builder for GitLab: base URL {@code <baseUrl>/api/v4}, encoding of URI variables, token
     * header (if a token is given) and timeouts.
     *
     * @throws IllegalStateException if the base URL is missing
     */
    public static RestClient.Builder configure(RestClient.Builder builder, String baseUrl, String token,
                                               int timeoutSeconds) {
        String url = normalise(baseUrl);
        DefaultUriBuilderFactory uriFactory = new DefaultUriBuilderFactory(url + "/api/v4");
        uriFactory.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.VALUES_ONLY);

        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        builder.uriBuilderFactory(uriFactory).requestFactory(requestFactory);
        if (token != null && !token.isBlank()) {
            builder.defaultHeader("PRIVATE-TOKEN", token.strip());
            log.info("GitLab API at {} (access token configured)", url);
        } else {
            log.info("GitLab API at {} without an access token: only public projects are accessible", url);
        }
        if (url.startsWith("http://") && !url.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?")) {
            log.warn("The GitLab base URL uses plain http: the access token is sent unencrypted");
        }
        return builder;
    }

    /** GET a single resource; HTTP 404 gives an empty result. */
    public <T> Optional<T> find(Class<T> type, String path, Object... variables) {
        try {
            return Optional.ofNullable(restClient.get().uri(path, variables).retrieve().body(type));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw translate(e, path);
        }
    }

    /** GET a raw text resource, e.g. a file's content. */
    public String text(String path, Object... variables) {
        try {
            String body = restClient.get().uri(path, variables).retrieve().body(String.class);
            return body == null ? "" : body;
        } catch (RestClientException e) {
            throw translate(e, path);
        }
    }

    /** GET all pages of a list (offset pagination, following GitLab's {@code X-Next-Page} header). */
    public <T> List<T> pages(ParameterizedTypeReference<List<T>> type, String path, Object... variables) {
        String pagedPath = path + (path.contains("?") ? "&" : "?") + "per_page=" + PER_PAGE + "&page={page}";
        Object[] pageVariables = Arrays.copyOf(variables, variables.length + 1);
        List<T> all = new ArrayList<>();
        String page = "1";
        for (int count = 0; page != null && !page.isBlank(); count++) {
            if (count == MAX_PAGES) {
                throw new GitLabApiException(GitLabApiException.Reason.ERROR, "GitLab list " + path
                        + " has more than " + (MAX_PAGES * PER_PAGE) + " entries; this is not supported.", null);
            }
            pageVariables[variables.length] = page;
            ResponseEntity<List<T>> response;
            try {
                response = restClient.get().uri(pagedPath, pageVariables).retrieve().toEntity(type);
            } catch (RestClientException e) {
                throw translate(e, path);
            }
            if (response.getBody() != null) {
                all.addAll(response.getBody());
            }
            page = response.getHeaders().getFirst("X-Next-Page");
        }
        return all;
    }

    /** Builds a safe message: status and endpoint template only, never headers or response bodies. */
    GitLabApiException translate(RestClientException e, String path) {
        String endpoint = "GET " + path.replaceAll("\\?.*", "");
        if (e instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            return switch (status) {
                case 401 -> new GitLabApiException(GitLabApiException.Reason.UNAUTHORIZED,
                        "GitLab rejected the request (HTTP 401): the access token is missing, invalid or expired.", null);
                case 403 -> new GitLabApiException(GitLabApiException.Reason.FORBIDDEN,
                        "GitLab denied access (HTTP 403) to " + endpoint
                                + ": the token needs the read_api scope and at least Reporter access to the project.", null);
                case 404 -> new GitLabApiException(GitLabApiException.Reason.NOT_FOUND,
                        "GitLab returned HTTP 404 for " + endpoint
                                + " (it does not exist or the token cannot access the project).", null);
                case 429 -> {
                    Long retryAfter = retryAfter(response);
                    yield new GitLabApiException(GitLabApiException.Reason.RATE_LIMITED,
                            "GitLab rate limit reached (HTTP 429)"
                                    + (retryAfter == null ? "." : "; retry after " + retryAfter + " seconds."), retryAfter);
                }
                default -> new GitLabApiException(status >= 500 ? GitLabApiException.Reason.UNAVAILABLE
                        : GitLabApiException.Reason.ERROR, "GitLab returned HTTP " + status + " for " + endpoint + ".", null);
            };
        }
        if (e instanceof ResourceAccessException) {
            return new GitLabApiException(GitLabApiException.Reason.UNREACHABLE,
                    "GitLab at " + baseUrl + " could not be reached (connection failed or timed out).", null);
        }
        return new GitLabApiException(GitLabApiException.Reason.ERROR,
                "Unexpected GitLab response for " + endpoint + ".", null);
    }

    private static Long retryAfter(RestClientResponseException response) {
        String value = response.getResponseHeaders() == null ? null
                : response.getResponseHeaders().getFirst("Retry-After");
        try {
            return value == null ? null : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null; // an HTTP date instead of seconds; not needed for the happy path
        }
    }

    private static String normalise(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("The GitLab base URL is not configured: set pr-sentinel.gitlab.base-url "
                    + "(e.g. in config/application-local.yml), e.g. https://gitlab.example.com");
        }
        return baseUrl.strip().replaceAll("/+$", "").replaceAll("/api/v4$", "");
    }
}
