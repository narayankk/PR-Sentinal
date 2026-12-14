package com.prsentinel.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.jira.MockJiraClient;
import com.prsentinel.client.llm.OllamaLlmClient;
import com.prsentinel.client.source.MockCodeSourceProvider;
import com.prsentinel.dto.review.AiReview;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook;
import com.prsentinel.service.AcceptanceCriteriaExtractor;
import com.prsentinel.service.JiraTicketExtractor;
import com.prsentinel.service.PullRequestIngestionService;
import com.prsentinel.service.codeanalysis.CodeAnalysisService;
import com.prsentinel.service.codeanalysis.CodeImpactAnalyzer;
import com.prsentinel.service.codeanalysis.JavaSourceParser;
import com.prsentinel.service.review.AiReviewService;
import com.prsentinel.service.review.ReviewContextBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real review of MR 48 and MR 50 against a local Ollama server and prints the evaluation reports.
 * Skipped unless explicitly enabled, so normal builds never need Ollama:
 *
 * <pre>
 * .\mvnw.cmd test "-Dtest=LiveReviewEvaluationTest" "-Dpr-sentinel.evaluation.live=true"
 * </pre>
 *
 * Optional: {@code -Dpr-sentinel.evaluation.model=...} (default {@code qwen2.5-coder:7b}) and
 * {@code -Dpr-sentinel.evaluation.ollama-url=...} (default {@code http://localhost:11434}),
 * {@code -Dpr-sentinel.evaluation.save-dir=...} (saves each review as {@code mr<iid>-live.json}). The test fails only if
 * the review cannot be completed; a review that does not pass the evaluation is reported, not failed.
 */
@EnabledIfSystemProperty(named = "pr-sentinel.evaluation.live", matches = "true")
class LiveReviewEvaluationTest {

    private final MockCodeSourceProvider sources = new MockCodeSourceProvider();
    private final ReviewContextBuilder contextBuilder = new ReviewContextBuilder(sources, 40000, 30000);
    private final OllamaLlmClient ollama = new OllamaLlmClient(RestClient.builder(),
            System.getProperty("pr-sentinel.evaluation.ollama-url", "http://localhost:11434"),
            System.getProperty("pr-sentinel.evaluation.model", "qwen2.5-coder:7b"), 900, 16384);

    @Test
    void mr48() throws IOException {
        evaluateLive(ReviewExpectations.MR_48);
    }

    @Test
    void mr50() throws IOException {
        evaluateLive(ReviewExpectations.MR_50);
    }

    private void evaluateLive(ReviewExpectation expected) throws IOException {
        PullRequestIngestionService ingestion = new PullRequestIngestionService(
                new MockGitLabClient(), new MockJiraClient(), new JiraTicketExtractor("DEMO"),
                new AcceptanceCriteriaExtractor(),
                new CodeAnalysisService(sources, new JavaSourceParser(), new CodeImpactAnalyzer()),
                new AiReviewService(Optional.of(ollama), contextBuilder, new ObjectMapper()));

        AiReview review = ingestion.ingest(new GitLabMergeRequestWebhook("merge_request",
                new GitLabMergeRequestWebhook.Project(MockGitLabClient.PROJECT_ID, "catalog-service"),
                new GitLabMergeRequestWebhook.MergeRequestAttributes(null, expected.mergeRequestIid(), "t", null, "b",
                        "main", "open"))).aiReview();

        ReviewEvaluationReport report = ReviewEvaluator.evaluate("live " + ollama.description(), expected, review);
        System.out.println(report.toText());
        String saveDir = System.getProperty("pr-sentinel.evaluation.save-dir");
        if (saveDir != null) { // e.g. to add the run to src/test/resources/evaluation/
            Path file = Path.of(saveDir, "mr" + expected.mergeRequestIid() + "-live.json");
            Files.createDirectories(file.getParent());
            new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), review);
            System.out.println("Saved " + file.toAbsolutePath());
        }
        assertThat(review.status()).as("review status; warnings: %s", review.warnings())
                .isEqualTo(AiReview.Status.COMPLETED);
    }
}
