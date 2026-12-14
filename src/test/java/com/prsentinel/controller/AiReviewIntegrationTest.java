package com.prsentinel.controller;

import com.prsentinel.client.llm.LlmClient;
import com.prsentinel.client.llm.LlmException;
import com.prsentinel.dto.llm.LlmRequest;
import com.prsentinel.dto.llm.LlmResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end: webhook → Phase 1 → Phase 2 → AI review, with a scripted {@link LlmClient} instead of a real model
 * ({@code pr-sentinel.review.provider=disabled} turns off the Ollama client; the test bean takes its place).
 */
@SpringBootTest(properties = {
        "pr-sentinel.jira.project-keys=DEMO",
        "pr-sentinel.gitlab.client=mock",
        "pr-sentinel.jira.client=mock",
        "pr-sentinel.code-source.provider=mock",
        "pr-sentinel.review.provider=disabled"})
@AutoConfigureMockMvc
class AiReviewIntegrationTest {

    /** What the scripted model answers next; a RuntimeException is thrown instead. */
    static final AtomicReference<Object> NEXT_ANSWER = new AtomicReference<>();

    @TestConfiguration
    static class ScriptedModel {
        @Bean
        LlmClient scriptedLlmClient() {
            return new LlmClient() {
                @Override
                public LlmResponse generate(LlmRequest request) {
                    Object answer = NEXT_ANSWER.get();
                    if (answer instanceof RuntimeException e) {
                        throw e;
                    }
                    return new LlmResponse((String) answer, "scripted", null, null);
                }

                @Override
                public String description() {
                    return "test/scripted";
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void addsTheAiReviewToThePhase1And2Result() throws Exception {
        NEXT_ANSWER.set("""
                {"summary":"AC-3 is not implemented.",
                 "acceptanceCriteria":[{"id":"AC-3","status":"NOT_IMPLEMENTED","explanation":"The list is never sorted.",
                   "evidence":[{"filePath":"src/main/java/com/example/catalog/category/CategoryService.java",
                                "startLine":12,"endLine":12,"snippet":"return List.copyOf(categories);"}]}],
                 "findings":[{"title":"Categories are not sorted","description":"listCategories returns insertion order.",
                   "kind":"CONFIRMED","severity":"MEDIUM","category":"MISSING_REQUIREMENT","confidence":"HIGH",
                   "acceptanceCriterionId":"AC-3",
                   "evidence":[{"filePath":"src/main/java/com/example/catalog/category/CategoryService.java",
                                "startLine":12,"endLine":12,"snippet":"return List.copyOf(categories);"}]}],
                 "limitations":[]}
                """);

        postWebhook(50)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.jiraTicket.key").value("DEMO-1005"))
                .andExpect(jsonPath("$.codeAnalysis.status").value("COMPLETED"))
                .andExpect(jsonPath("$.codeAnalysis.changedClasses[0].changedMethods[0]").value("listCategories"))
                .andExpect(jsonPath("$.aiReview.status").value("COMPLETED"))
                .andExpect(jsonPath("$.aiReview.model").value("test/scripted"))
                .andExpect(jsonPath("$.aiReview.acceptanceCriteria", hasSize(3)))
                .andExpect(jsonPath("$.aiReview.acceptanceCriteria[2].status").value("NOT_IMPLEMENTED"))
                .andExpect(jsonPath("$.aiReview.findings[0].kind").value("CONFIRMED"))
                .andExpect(jsonPath("$.aiReview.findings[0].evidence[0].verified").value(true));
    }

    @Test
    void aReviewFailureDoesNotAffectIngestionOrCodeAnalysis() throws Exception {
        NEXT_ANSWER.set(new LlmException("Cannot reach Ollama at http://localhost:11434"));

        postWebhook(48)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.acceptanceCriteria", hasSize(3)))
                .andExpect(jsonPath("$.codeAnalysis.status").value("COMPLETED"))
                .andExpect(jsonPath("$.aiReview.status").value("FAILED"))
                .andExpect(jsonPath("$.aiReview.warnings[0]").value("Cannot reach Ollama at http://localhost:11434"));
    }

    private ResultActions postWebhook(long iid) throws Exception {
        String json = """
                {"object_kind":"merge_request","project":{"id":101,"name":"catalog-service"},
                 "object_attributes":{"iid":%d,"title":"t","source_branch":"b","target_branch":"main","action":"open"}}
                """.formatted(iid);
        return mockMvc.perform(post("/api/v1/webhooks/gitlab").contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
