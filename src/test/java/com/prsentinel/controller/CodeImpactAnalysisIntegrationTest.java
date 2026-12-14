package com.prsentinel.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end test of the Phase 2 code impact analysis through {@code POST /api/v1/webhooks/gitlab}, with the mock
 * GitLab, Jira and code source implementations. All properties the assertions depend on are pinned.
 */
@SpringBootTest(properties = {
        "pr-sentinel.jira.project-keys=DEMO",
        "pr-sentinel.gitlab.client=mock",
        "pr-sentinel.jira.client=mock",
        "pr-sentinel.code-source.provider=mock",
        "pr-sentinel.review.provider=disabled"})
@AutoConfigureMockMvc
class CodeImpactAnalysisIntegrationTest {

    private static final String PRODUCT_SERVICE = "com.example.catalog.product.ProductService";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void analysesTheChangedJavaCodeOfASamplePullRequest() throws Exception {
        postWebhook(48)
                .andExpect(status().isOk())
                // Phase 1 result is unchanged
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1004"))
                .andExpect(jsonPath("$.acceptanceCriteria", hasSize(3)))
                .andExpect(jsonPath("$.diffSummary.linesAdded").value(8))
                .andExpect(jsonPath("$.diffSummary.linesRemoved").value(1))
                .andExpect(jsonPath("$.warnings", hasSize(0)))
                // Phase 2
                .andExpect(jsonPath("$.codeAnalysis.status").value("COMPLETED"))
                .andExpect(jsonPath("$.codeAnalysis.repositoryFilesAnalyzed").value(8))
                .andExpect(jsonPath("$.codeAnalysis.changedJavaFiles[0].analysed").value(true))
                .andExpect(jsonPath("$.codeAnalysis.parsedChangedFiles[0].classes[0].methods[*].name")
                        .value(contains("ProductService", "findProduct", "listProducts", "applyDiscount")))
                .andExpect(jsonPath("$.codeAnalysis.changedClasses[*].qualifiedName").value(contains(PRODUCT_SERVICE)))
                .andExpect(jsonPath("$.codeAnalysis.changedClasses[0].changedMethods").value(contains("applyDiscount")))
                .andExpect(jsonPath("$.codeAnalysis.dependenciesUsed[*].qualifiedName").value(contains(
                        "com.example.catalog.product.Product", "com.example.catalog.product.ProductRepository")))
                .andExpect(jsonPath("$.codeAnalysis.potentiallyAffectedClasses[*].qualifiedName").value(contains(
                        "com.example.catalog.web.ProductController")))
                .andExpect(jsonPath("$.codeAnalysis.potentiallyAffectedClasses[0].callsChangedMethods").value(contains(
                        "ProductService.applyDiscount")))
                .andExpect(jsonPath("$.codeAnalysis.potentiallyAffectedTests[*].qualifiedName").value(contains(
                        "com.example.catalog.product.ProductServiceTest")))
                .andExpect(jsonPath("$.codeAnalysis.dependencies[?(@.to == '" + PRODUCT_SERVICE + "')].from").value(
                        containsInAnyOrder("com.example.catalog.product.ProductServiceTest", "com.example.catalog.web.ProductController")))
                .andExpect(jsonPath("$.codeAnalysis.warnings", hasSize(0)))
                .andExpect(jsonPath("$.codeAnalysis.limitations", hasSize(3)));
    }

    @Test
    void skipsCodeAnalysisWhenNoJavaFileChanged() throws Exception {
        postWebhook(49)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_JIRA_TICKET_LINKED"))
                .andExpect(jsonPath("$.codeAnalysis.status").value("SKIPPED"))
                .andExpect(jsonPath("$.codeAnalysis.summary").value("No Java files were changed; Java code analysis was skipped."))
                .andExpect(jsonPath("$.codeAnalysis.changedJavaFiles", hasSize(0)));
    }

    @Test
    void reportsMissingSourcesWithoutChangingThePhase1Result() throws Exception {
        // MR 42 changes com.example.inventory files, which are not part of the mock repository
        postWebhook(42)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.warnings", hasSize(0)))
                .andExpect(jsonPath("$.codeAnalysis.status").value("PARTIAL"))
                .andExpect(jsonPath("$.codeAnalysis.changedJavaFiles", hasSize(4)))
                // the deleted LegacyEpcParser is still checked for remaining references
                .andExpect(jsonPath("$.codeAnalysis.changedClasses[*].qualifiedName").value(contains(
                        "com.example.inventory.legacy.LegacyEpcParser")))
                .andExpect(jsonPath("$.codeAnalysis.warnings[0]").value(startsWith(
                        "Source of changed file src/main/java/com/example/inventory/epc/EpcDecoder.java is not available")));
    }

    private ResultActions postWebhook(long iid) throws Exception {
        String json = """
                {
                  "object_kind": "merge_request",
                  "project": { "id": 101, "name": "catalog-service" },
                  "object_attributes": {
                    "iid": %d,
                    "title": "Webhook title",
                    "source_branch": "some-branch",
                    "target_branch": "main",
                    "action": "open"
                  }
                }
                """.formatted(iid);
        return mockMvc.perform(post("/api/v1/webhooks/gitlab").contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
