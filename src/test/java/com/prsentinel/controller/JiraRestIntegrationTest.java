package com.prsentinel.controller;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The webhook with the mock GitLab and the real Jira client, against a fake Jira Cloud REST API (JDK HTTP server on
 * a random local port) that serves DEMO-1004 in Atlassian Document Format. The result must match the mock-based
 * workflow (same ticket, same three criteria, code analysis unchanged). No real Jira is contacted.
 */
@SpringBootTest(properties = {
        "pr-sentinel.gitlab.client=mock",
        "pr-sentinel.code-source.provider=mock",
        "pr-sentinel.jira.client=rest",
        "pr-sentinel.jira.email=" + JiraRestIntegrationTest.EMAIL,
        "pr-sentinel.jira.api-token=" + JiraRestIntegrationTest.API_TOKEN,
        "pr-sentinel.jira.project-keys=DEMO",
        "pr-sentinel.review.provider=disabled"})
@AutoConfigureMockMvc
class JiraRestIntegrationTest {

    static final String EMAIL = "demo-user@example.com";
    static final String API_TOKEN = "fake-jira-token-for-tests";

    private static final HttpServer jira = startFakeJira();

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void jiraUrl(DynamicPropertyRegistry registry) {
        registry.add("pr-sentinel.jira.base-url", () -> "http://127.0.0.1:" + jira.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        jira.stop(0);
    }

    @Test
    void theWorkflowUsesTheRealJiraIssueAndItsAdfAcceptanceCriteria() throws Exception {
        postWebhook(48) // branch feature/DEMO-1004-discount-limit
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1004"))
                .andExpect(jsonPath("$.jiraTicket.summary").value("Limit product discounts"))
                .andExpect(jsonPath("$.acceptanceCriteria[*].id").value(contains("AC-1", "AC-2", "AC-3")))
                .andExpect(jsonPath("$.acceptanceCriteria[0].text")
                        .value("Discounts above 50 percent are rejected with a validation error."))
                .andExpect(jsonPath("$.acceptanceCriteria[2].text")
                        .value("Discounted prices are rounded to two decimal places (half up)."))
                .andExpect(jsonPath("$.codeAnalysis.status").value("COMPLETED"))
                .andExpect(jsonPath("$.aiReview.status").value("SKIPPED"))
                .andExpect(content().string(not(containsString(API_TOKEN))));
    }

    @Test
    void anIssueUnknownToJiraKeepsTheExistingNotFoundStatus() throws Exception {
        postWebhook(46) // branch with DEMO-9999
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("JIRA_TICKET_NOT_FOUND"));
    }

    @Test
    void jiraAuthenticationFailuresAreReportedAsBadGatewayWithoutCredentials() throws Exception {
        postWebhook(50) // DEMO-1005: the fake answers 401
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.title").value("Jira request failed"))
                .andExpect(jsonPath("$.reason").value("UNAUTHORIZED"))
                .andExpect(content().string(not(containsString(API_TOKEN))))
                .andExpect(content().string(not(containsString(EMAIL))));
    }

    private ResultActions postWebhook(long iid) throws Exception {
        String body = """
                {"object_kind": "merge_request", "project": {"id": 101, "name": "catalog-service"},
                 "object_attributes": {"iid": %d, "title": "t", "source_branch": "b", "target_branch": "main",
                                       "action": "open"}}
                """.formatted(iid);
        return mockMvc.perform(post("/api/v1/webhooks/gitlab").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // ------------------------------------------------------------------ fake Jira Cloud REST API

    private static HttpServer startFakeJira() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", JiraRestIntegrationTest::handle);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        boolean authenticated = exchange.getRequestHeaders().getFirst("Authorization") != null;
        if (!authenticated || path.equals("/rest/api/3/issue/DEMO-1005")) {
            respond(exchange, 401, "{\"errorMessages\":[\"Unauthorized\"]}");
        } else if (path.equals("/rest/api/3/issue/DEMO-1004")) {
            respond(exchange, 200, new ClassPathResource("jira/demo-1004-issue.json").getContentAsString(StandardCharsets.UTF_8));
        } else {
            respond(exchange, 404, "{\"errorMessages\":[\"Issue does not exist or you do not have permission to see it.\"]}");
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
