package com.prsentinel.controller;

import com.prsentinel.client.gitlab.GitLabClient;
import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.jira.JiraClient;
import com.prsentinel.client.jira.MockJiraClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end test of {@code POST /api/v1/webhooks/gitlab}: full Spring context with the real
 * {@code MockGitLabClient} and {@code MockJiraClient} fixtures, called through MockMvc.
 *
 * <p>Every property the assertions depend on is set explicitly. Test properties take precedence over
 * environment variables, so a developer's local {@code PR_SENTINEL_*} variables cannot change the results.
 */
@SpringBootTest(properties = {
        "pr-sentinel.jira.project-keys=DEMO",
        "pr-sentinel.gitlab.client=mock",
        "pr-sentinel.jira.client=mock",
        "pr-sentinel.code-source.provider=mock",
        "pr-sentinel.review.provider=disabled"})
@AutoConfigureMockMvc
class GitLabWebhookIntegrationTest {

    private static final String URL = "/api/v1/webhooks/gitlab";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GitLabClient gitLabClient;

    @Autowired
    private JiraClient jiraClient;

    @Test
    void usesTheMockClients() {
        assertThat(gitLabClient).isInstanceOf(MockGitLabClient.class);
        assertThat(jiraClient).isInstanceOf(MockJiraClient.class);
    }

    @Test
    void ingestsPullRequestWithLinkedTicketEndToEnd() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 42, "open"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.project.id").value(101))
                .andExpect(jsonPath("$.project.name").value("inventory-service"))
                .andExpect(jsonPath("$.pullRequest.iid").value(42))
                .andExpect(jsonPath("$.pullRequest.sourceBranch").value("feature/DEMO-1001-epc-decoding"))
                .andExpect(jsonPath("$.pullRequest.action").value("open"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1001"))
                .andExpect(jsonPath("$.jiraTicket.linkedFrom").value("SOURCE_BRANCH"))
                .andExpect(jsonPath("$.jiraTicket.found").value(true))
                .andExpect(jsonPath("$.jiraTicket.issueType").value("Story"))
                .andExpect(jsonPath("$.acceptanceCriteria", hasSize(4)))
                .andExpect(jsonPath("$.acceptanceCriteria[0].id").value("AC-1"))
                .andExpect(jsonPath("$.acceptanceCriteria[0].text").value(
                        "Given a valid SGTIN-96 EPC hex string, the system decodes the company prefix, "
                                + "item reference and serial number."))
                .andExpect(jsonPath("$.changedFiles[*].changeType").value(contains("ADDED", "MODIFIED", "DELETED", "ADDED")))
                .andExpect(jsonPath("$.changedFiles[2].path").value(
                        "src/main/java/com/example/inventory/legacy/LegacyEpcParser.java"))
                .andExpect(jsonPath("$.changedFiles[0].diff").value(startsWith("@@ -0,0 +1,31 @@")))
                .andExpect(jsonPath("$.diffSummary.filesChanged").value(4))
                .andExpect(jsonPath("$.diffSummary.filesAdded").value(2))
                .andExpect(jsonPath("$.diffSummary.filesModified").value(1))
                .andExpect(jsonPath("$.diffSummary.filesDeleted").value(1))
                .andExpect(jsonPath("$.diffSummary.linesAdded").value(63))
                .andExpect(jsonPath("$.diffSummary.linesRemoved").value(19))
                .andExpect(jsonPath("$.warnings", hasSize(0)));
    }

    @Test
    void documentedSamplePayloadIsAccepted() throws Exception {
        String sample = Files.readString(Path.of("samples/gitlab-merge-request-opened.json"));

        postWebhook(sample)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"));
    }

    @Test
    void linksTicketFromTitle() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 43, "update"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1002"))
                .andExpect(jsonPath("$.jiraTicket.linkedFrom").value("TITLE"))
                .andExpect(jsonPath("$.acceptanceCriteria", hasSize(3)));
    }

    @Test
    void linksTicketFromDescriptionAndReportsMissingAcceptanceCriteria() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 44, "open"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_ACCEPTANCE_CRITERIA"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1003"))
                .andExpect(jsonPath("$.jiraTicket.linkedFrom").value("DESCRIPTION"))
                .andExpect(jsonPath("$.acceptanceCriteria", hasSize(1)))
                .andExpect(jsonPath("$.acceptanceCriteria[0].text")
                        .value("The change addresses the ticket summary: Improve observability of tag reads"))
                .andExpect(jsonPath("$.warnings[0]").value(startsWith("Jira ticket DEMO-1003 has no acceptance criteria.")));
    }

    @Test
    void reportsPullRequestWithoutJiraTicket() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 45, "open"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_JIRA_TICKET_LINKED"))
                .andExpect(jsonPath("$.jiraTicket").value(nullValue()))
                .andExpect(jsonPath("$.changedFiles", hasSize(1)));
    }

    @Test
    void reportsJiraTicketThatDoesNotExist() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 46, "open"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("JIRA_TICKET_NOT_FOUND"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-9999"))
                .andExpect(jsonPath("$.jiraTicket.found").value(false))
                .andExpect(jsonPath("$.warnings[0]").value("Jira ticket DEMO-9999 was not found."));
    }

    @Test
    void appliesPrecedenceWhenMultipleKeysArePresent() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 47, "open"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1001"))
                .andExpect(jsonPath("$.jiraTicket.linkedFrom").value("SOURCE_BRANCH"))
                .andExpect(jsonPath("$.warnings[0]").value(
                        "Multiple Jira keys found. Using DEMO-1001 (from SOURCE_BRANCH); ignored: DEMO-1002, DEMO-1003."));
    }

    @Test
    void returns404WhenPullRequestDoesNotExist() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 999, "open"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Pull request not found"))
                .andExpect(jsonPath("$.detail").value("Merge request !999 was not found in GitLab project 101."));
    }

    @Test
    void returns422ForUnsupportedAction() throws Exception {
        postWebhook(webhookJson("merge_request", 101, 42, "close"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Unsupported webhook event"))
                .andExpect(jsonPath("$.detail").value("Unsupported merge request action 'close'. Supported: open, update."));
    }

    @Test
    void returns422ForUnsupportedEventType() throws Exception {
        postWebhook(webhookJson("push", 101, 42, "open"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Unsupported event type 'push'. Supported: merge_request."));
    }

    @Test
    void returns400WithFieldErrorsForInvalidPayload() throws Exception {
        String invalid = Files.readString(Path.of("samples/gitlab-merge-request-invalid.json"));

        postWebhook(invalid)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Request validation failed."))
                .andExpect(jsonPath("$.errors").value(contains(
                        "object_attributes.source_branch: must not be blank",
                        "object_attributes.title: must not be blank",
                        "project.id: must not be null")));
    }

    /** B2: nested errors use the JSON property names of the request. */
    @Test
    void returns400WithJsonFieldNamesForNestedErrors() throws Exception {
        String invalid = """
                {
                  "object_kind": "",
                  "project": { "id": -5, "name": "inventory-service" },
                  "object_attributes": {
                    "iid": 0,
                    "title": "Title",
                    "source_branch": "feature/x",
                    "target_branch": " ",
                    "action": ""
                  }
                }
                """;

        postWebhook(invalid)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").value(contains(
                        "object_attributes.action: must not be blank",
                        "object_attributes.iid: must be greater than 0",
                        "object_attributes.target_branch: must not be blank",
                        "object_kind: must not be blank",
                        "project.id: must be greater than 0")));
    }

    @Test
    void returns400WhenNestedObjectIsMissing() throws Exception {
        postWebhook("{ \"object_kind\": \"merge_request\", \"project\": { \"id\": 101, \"name\": \"x\" } }")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").value(contains("object_attributes: must not be null")));
    }

    @Test
    void returns400ForMalformedJson() throws Exception {
        postWebhook("{ this is not json")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions postWebhook(String json) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String webhookJson(String objectKind, long projectId, long iid, String action) {
        return """
                {
                  "object_kind": "%s",
                  "project": { "id": %d, "name": "inventory-service" },
                  "object_attributes": {
                    "iid": %d,
                    "title": "Webhook title",
                    "description": "Webhook description",
                    "source_branch": "some-branch",
                    "target_branch": "main",
                    "action": "%s"
                  }
                }
                """.formatted(objectKind, projectId, iid, action);
    }
}
