package com.prsentinel.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Same mock data as {@link GitLabWebhookIntegrationTest}, but with the production default: no Jira project-key
 * allow-list. The property is pinned explicitly (it overrides any PR_SENTINEL_JIRA_PROJECT_KEYS environment
 * variable), so the expected outcome is the same on every machine.
 */
@SpringBootTest(properties = {
        "pr-sentinel.jira.project-keys=",
        "pr-sentinel.gitlab.client=mock",
        "pr-sentinel.jira.client=mock",
        "pr-sentinel.code-source.provider=mock",
        "pr-sentinel.review.provider=disabled"})
@AutoConfigureMockMvc
class JiraProjectKeyDefaultIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void withoutAllowListTechnicalTermInTitleIsReportedButBranchKeyStillWins() throws Exception {
        String webhook = """
                {
                  "object_kind": "merge_request",
                  "project": { "id": 101, "name": "inventory-service" },
                  "object_attributes": {
                    "iid": 42, "title": "t", "source_branch": "b", "target_branch": "main", "action": "open"
                  }
                }
                """;

        mockMvc.perform(post("/api/v1/webhooks/gitlab").contentType(MediaType.APPLICATION_JSON).content(webhook))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1001"))
                .andExpect(jsonPath("$.warnings[0]").value(
                        "Multiple Jira keys found. Using DEMO-1001 (from SOURCE_BRANCH); ignored: SGTIN-96."));
    }
}
