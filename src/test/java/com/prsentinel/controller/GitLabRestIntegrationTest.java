package com.prsentinel.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.source.MockCodeSourceProvider;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.dto.source.SourceFile;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The webhook with the real GitLab client and the GitLab code source provider, against a fake GitLab REST API
 * (JDK HTTP server on a random local port). The fake serves mock MR 48 and the mock repository in GitLab's JSON
 * format, so the result can be compared with the mock-based Phase 2 test. No real GitLab is contacted.
 */
@SpringBootTest(properties = {
        "pr-sentinel.gitlab.client=rest",
        "pr-sentinel.code-source.provider=gitlab",
        "pr-sentinel.gitlab.token=" + GitLabRestIntegrationTest.TOKEN,
        "pr-sentinel.jira.client=mock",
        "pr-sentinel.jira.project-keys=DEMO",
        "pr-sentinel.review.provider=disabled"})
@AutoConfigureMockMvc
class GitLabRestIntegrationTest {

    static final String TOKEN = "fake-token-for-tests";
    private static final String SHA = "4f1c2b3a4f1c2b3a4f1c2b3a4f1c2b3a4f1c2b3a";
    private static final String API = "/api/v4/projects/101";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final MergeRequest MR_48 = new MockGitLabClient().findMergeRequest(101, 48).orElseThrow();
    private static final List<SourceFile> REPOSITORY = new MockCodeSourceProvider().findJavaSources(101, "any");
    private static final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private static final HttpServer gitLab = startFakeGitLab();

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void gitLabUrl(DynamicPropertyRegistry registry) {
        registry.add("pr-sentinel.gitlab.base-url", () -> "http://127.0.0.1:" + gitLab.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        gitLab.stop(0);
    }

    @BeforeEach
    void clearRequests() {
        requests.clear();
    }

    @Test
    void analysesARealMergeRequestAtItsHeadCommit() throws Exception {
        postWebhook(48)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.pullRequest.headSha").value(SHA))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1004"))
                .andExpect(jsonPath("$.diffSummary.linesAdded").value(8))
                .andExpect(jsonPath("$.codeAnalysis.status").value("COMPLETED"))
                .andExpect(jsonPath("$.codeAnalysis.repositoryFilesAnalyzed").value(8))
                .andExpect(jsonPath("$.codeAnalysis.changedClasses[0].changedMethods").value(contains("applyDiscount")))
                .andExpect(jsonPath("$.codeAnalysis.potentiallyAffectedClasses[*].qualifiedName")
                        .value(contains("com.example.catalog.web.ProductController")))
                .andExpect(jsonPath("$.codeAnalysis.potentiallyAffectedTests[*].qualifiedName")
                        .value(contains("com.example.catalog.product.ProductServiceTest")))
                .andExpect(content().string(not(containsString(TOKEN))));

        assertThat(requests).allSatisfy(request -> assertThat(request).startsWith("GET " + TOKEN + " "));
        assertThat(requests).filteredOn(request -> request.contains("/repository/"))
                .isNotEmpty()
                .allSatisfy(request -> assertThat(request).contains("ref=" + SHA)); // exact commit, not the branch
    }

    @Test
    void reportsAnUnknownMergeRequestAsNotFound() throws Exception {
        postWebhook(999).andExpect(status().isNotFound());
    }

    @Test
    void reportsGitLabAuthenticationErrorsAsBadGatewayWithoutTheToken() throws Exception {
        postWebhook(401)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.title").value("GitLab request failed"))
                .andExpect(jsonPath("$.reason").value("UNAUTHORIZED"))
                .andExpect(content().string(not(containsString(TOKEN))));
    }

    @Test
    void reportsGitLabRateLimitsAsServiceUnavailableWithRetryAfter() throws Exception {
        postWebhook(429)
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.reason").value("RATE_LIMITED"));
    }

    private ResultActions postWebhook(long iid) throws Exception {
        String body = """
                {"object_kind": "merge_request", "project": {"id": 101, "name": "catalog-service"},
                 "object_attributes": {"iid": %d, "title": "t", "source_branch": "b", "target_branch": "main",
                                       "action": "open"}}
                """.formatted(iid);
        return mockMvc.perform(post("/api/v1/webhooks/gitlab").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // ------------------------------------------------------------------ fake GitLab REST API

    private static HttpServer startFakeGitLab() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", GitLabRestIntegrationTest::handle);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getRawPath();
        String query = exchange.getRequestURI().getRawQuery();
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("PRIVATE-TOKEN")
                + " " + path + "?" + query);

        if (path.equals(API + "/merge_requests/48")) {
            respond(exchange, 200, JSON.writeValueAsString(Map.of(
                    "id", MR_48.id(), "iid", 48, "project_id", 101, "title", MR_48.title(),
                    "description", MR_48.description(), "source_branch", MR_48.sourceBranch(),
                    "target_branch", MR_48.targetBranch(), "author", Map.of("username", MR_48.author()),
                    "sha", SHA, "diff_refs", Map.of("head_sha", SHA))), Map.of());
        } else if (path.equals(API + "/merge_requests/48/diffs")) {
            respond(exchange, 200, JSON.writeValueAsString(MR_48.changes().stream().map(GitLabRestIntegrationTest::diff).toList()),
                    Map.of("X-Next-Page", ""));
        } else if (path.equals(API + "/repository/tree")) {
            List<Map<String, String>> tree = Stream.concat(
                    REPOSITORY.stream().map(file -> Map.of("type", "blob", "path", file.path())),
                    Stream.of(Map.of("type", "blob", "path", "README.md"), Map.of("type", "tree", "path", "src"))).toList();
            respond(exchange, 200, JSON.writeValueAsString(tree), Map.of());
        } else if (path.startsWith(API + "/repository/files/") && path.endsWith("/raw")) {
            String file = URLDecoder.decode(path.substring((API + "/repository/files/").length(), path.length() - 4),
                    StandardCharsets.UTF_8);
            String content = REPOSITORY.stream().filter(f -> f.path().equals(file)).map(SourceFile::content)
                    .findFirst().orElse(null);
            respond(exchange, content == null ? 404 : 200, content == null ? "{}" : content, Map.of());
        } else if (path.equals(API + "/merge_requests/401")) {
            respond(exchange, 401, "{\"message\":\"401 Unauthorized\"}", Map.of());
        } else if (path.equals(API + "/merge_requests/429")) {
            respond(exchange, 429, "Retry later", Map.of("Retry-After", "60"));
        } else {
            respond(exchange, 404, "{\"message\":\"404 Not found\"}", Map.of());
        }
    }

    private static Map<String, Object> diff(FileChange change) {
        return Map.of("old_path", change.oldPath(), "new_path", change.newPath(), "diff", change.diff(),
                "new_file", false, "renamed_file", false, "deleted_file", false);
    }

    private static void respond(HttpExchange exchange, int status, String body, Map<String, String> headers)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", body.startsWith("{") || body.startsWith("[")
                ? "application/json" : "text/plain");
        headers.forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
