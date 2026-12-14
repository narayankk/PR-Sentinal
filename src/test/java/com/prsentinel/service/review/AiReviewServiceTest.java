package com.prsentinel.service.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.jira.MockJiraClient;
import com.prsentinel.client.llm.LlmClient;
import com.prsentinel.client.llm.LlmException;
import com.prsentinel.client.source.MockCodeSourceProvider;
import com.prsentinel.dto.llm.LlmRequest;
import com.prsentinel.dto.llm.LlmResponse;
import com.prsentinel.dto.review.AiReview;
import com.prsentinel.dto.review.AiReview.CriterionAssessment;
import com.prsentinel.dto.review.AiReview.CriterionStatus;
import com.prsentinel.dto.review.AiReview.Finding;
import com.prsentinel.dto.review.AiReview.FindingKind;
import com.prsentinel.dto.review.PullRequestReviewRequest;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook;
import com.prsentinel.service.AcceptanceCriteriaExtractor;
import com.prsentinel.service.JiraTicketExtractor;
import com.prsentinel.service.PullRequestIngestionService;
import com.prsentinel.service.codeanalysis.CodeAnalysisService;
import com.prsentinel.service.codeanalysis.CodeImpactAnalyzer;
import com.prsentinel.service.codeanalysis.JavaSourceParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The review workflow with a scripted model: the real Phase 1 + 2 result of mock MR 48 goes in, a fixed model
 * answer comes back, and the grounding rules are checked. No real model is called.
 */
class AiReviewServiceTest {

    private static final String SERVICE = "src/main/java/com/example/catalog/product/ProductService.java";
    private static final String TEST = "src/test/java/com/example/catalog/product/ProductServiceTest.java";

    private final MockCodeSourceProvider sources = new MockCodeSourceProvider();
    private final ReviewContextBuilder contextBuilder = new ReviewContextBuilder(sources, 40000, 30000);
    private final List<LlmRequest> requests = new ArrayList<>();

    @Test
    void groundsTheModelAnswerInTheCode() {
        AiReview review = reviewWith(request -> """
                {
                  "summary": "Discount limits are implemented; the negative case is not tested.",
                  "acceptanceCriteria": [
                    { "id": "AC-1", "status": "IMPLEMENTED", "explanation": "Rejected with IllegalArgumentException.",
                      "evidence": [ { "filePath": "%s", "startLine": 1, "endLine": 1,
                                      "snippet": "if (percent.signum() < 0 || percent.compareTo(MAX_DISCOUNT_PERCENT) > 0) {" } ] },
                    { "id": "AC-3", "status": "IMPLEMENTED", "explanation": "Rounded.", "evidence": [] },
                    { "id": "AC-9", "status": "NOT_IMPLEMENTED", "explanation": "Invented.", "evidence": [] }
                  ],
                  "findings": [
                    { "title": "Deletes the product", "description": "Invented problem.", "kind": "CONFIRMED",
                      "severity": "HIGH", "category": "BUG", "confidence": "HIGH", "acceptanceCriterionId": "",
                      "evidence": [ { "filePath": "%s", "startLine": 35, "endLine": 35, "snippet": "productRepository.delete(product);" } ] },
                    { "title": "Negative discounts are not tested", "description": "Only the upper limit is tested.",
                      "kind": "CONFIRMED", "severity": "MEDIUM", "category": "MISSING_TEST", "confidence": "HIGH",
                      "acceptanceCriterionId": "AC-2",
                      "evidence": [ { "filePath": "ProductServiceTest.java", "startLine": 24, "endLine": 26,
                                      "snippet": "void rejectsDiscountAboveTheLimit() {" } ] }
                  ],
                  "limitations": ["How the exception reaches API callers is not shown."]
                }
                """.formatted(SERVICE, SERVICE));

        assertThat(review.status()).isEqualTo(AiReview.Status.COMPLETED);
        assertThat(review.model()).isEqualTo("stub/model");

        // every criterion of the ticket is reported, in ticket order
        assertThat(review.acceptanceCriteria()).extracting(CriterionAssessment::id, CriterionAssessment::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("AC-1", CriterionStatus.IMPLEMENTED),
                        org.assertj.core.groups.Tuple.tuple("AC-2", CriterionStatus.CANNOT_ASSESS),   // not assessed
                        org.assertj.core.groups.Tuple.tuple("AC-3", CriterionStatus.CANNOT_ASSESS));  // no evidence
        // the quote is verified and gets its real line number
        assertThat(review.acceptanceCriteria().get(0).evidence()).singleElement().satisfies(evidence -> {
            assertThat(evidence.verified()).isTrue();
            assertThat(evidence.startLine()).isEqualTo(28);
        });

        // the grounded finding stays CONFIRMED and comes first; the invented one is downgraded
        assertThat(review.findings()).extracting(Finding::id, Finding::kind, Finding::title).containsExactly(
                org.assertj.core.groups.Tuple.tuple("F-1", FindingKind.CONFIRMED, "Negative discounts are not tested"),
                org.assertj.core.groups.Tuple.tuple("F-2", FindingKind.UNVERIFIED, "Deletes the product"));
        assertThat(review.findings().get(0).evidence().get(0).filePath()).isEqualTo(TEST);
        assertThat(review.findings().get(0).acceptanceCriterionId()).isEqualTo("AC-2");
        assertThat(review.findings().get(1).confidence()).isEqualTo(AiReview.Confidence.LOW);

        assertThat(review.warnings()).containsExactly(
                "AC-2 was not assessed by the model; reported as CANNOT_ASSESS.",
                "AC-3 was assessed as IMPLEMENTED without verifiable evidence; reported as CANNOT_ASSESS.",
                "The model assessed an unknown acceptance criterion 'AC-9'; ignored.",
                "F-2: Downgraded from CONFIRMED to UNVERIFIED: none of the quoted evidence was found in the diff or source.");
        assertThat(review.limitations()).contains("How the exception reaches API callers is not shown.");
    }

    @Test
    void validatesCriterionReferencesWithoutChangingTheModelsConclusions() {
        String quote = "{ \"filePath\": \"%s\", \"startLine\": 28, \"endLine\": 28, \"snippet\": \"percent.signum() < 0\" }"
                .formatted(SERVICE);
        AiReview review = reviewWith(request -> """
                {
                  "summary": "s",
                  "acceptanceCriteria": [
                    { "id": "ac-1", "status": "IMPLEMENTED", "explanation": "first", "evidence": [ %1$s ] },
                    { "id": "AC-2", "status": "IMPLEMENTED", "explanation": "e", "evidence": [ %1$s ] },
                    { "id": "AC-3", "status": "CANNOT_ASSESS", "explanation": "e", "evidence": [] },
                    { "id": "AC-1", "status": "NOT_IMPLEMENTED", "explanation": "second", "evidence": [] }
                  ],
                  "findings": [
                    { "title": "t", "description": "d", "kind": "POTENTIAL", "severity": "LOW", "category": "OTHER",
                      "confidence": "LOW", "acceptanceCriterionId": "AC-7", "evidence": [ %1$s ] }
                  ],
                  "limitations": []
                }
                """.formatted(quote));

        assertThat(review.status()).isEqualTo(AiReview.Status.COMPLETED);
        assertThat(review.acceptanceCriteria().get(0)).satisfies(first -> {
            assertThat(first.id()).isEqualTo("AC-1");
            assertThat(first.status()).isEqualTo(CriterionStatus.IMPLEMENTED);
            assertThat(first.explanation()).isEqualTo("first");
        });
        // the finding is kept unchanged except for the invalid reference
        assertThat(review.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.acceptanceCriterionId()).isNull();
            assertThat(finding.kind()).isEqualTo(FindingKind.POTENTIAL);
            assertThat(finding.title()).isEqualTo("t");
        });
        assertThat(review.warnings()).containsExactly(
                "AC-1 was assessed 2 times by the model with conflicting statuses [IMPLEMENTED, NOT_IMPLEMENTED]; "
                        + "the first assessment is used.",
                "F-1 refers to an unknown acceptance criterion 'AC-7'; the reference was removed, the finding is kept.");
    }

    @Test
    void keepsTheModelsChecksInTheExplanationAndWarnsWhenTheyContradictTheStatus() {
        AiReview review = reviewWith(request -> """
                {
                  "summary": "s",
                  "acceptanceCriteria": [
                    { "id": "AC-2",
                      "checks": [
                        { "requirement": "negative values rejected", "code": "ProductService.applyDiscount line 28",
                          "actualBehaviour": "signum() < 0 throws IllegalArgumentException", "result": "SATISFIED" },
                        { "requirement": "error is a validation error", "code": "not found",
                          "actualBehaviour": "unknown", "result": "NOT_SATISFIED" } ],
                      "testCoverage": "No provided test uses a negative value.",
                      "explanation": "Rejected.", "status": "IMPLEMENTED",
                      "evidence": [ { "filePath": "%s", "startLine": 28, "endLine": 28, "snippet": "percent.signum() < 0" } ] }
                  ],
                  "findings": [], "limitations": []
                }
                """.formatted(SERVICE));

        assertThat(review.acceptanceCriteria().get(1).status()).isEqualTo(CriterionStatus.IMPLEMENTED); // not changed
        assertThat(review.acceptanceCriteria().get(1).explanation()).isEqualTo("""
                Rejected.
                - [SATISFIED] negative values rejected: signum() < 0 throws IllegalArgumentException (ProductService.applyDiscount line 28)
                - [NOT_SATISFIED] error is a validation error: unknown (not found)
                Test coverage: No provided test uses a negative value.""");
        assertThat(review.warnings()).contains(
                "AC-2 is IMPLEMENTED although 1 of the model's own checks are NOT_SATISFIED; the status is kept.");
    }

    @Test
    void sendsTicketDiffImpactAndLineNumberedSourcesToTheModel() {
        reviewWith(request -> "{\"summary\":\"ok\",\"acceptanceCriteria\":[],\"findings\":[],\"limitations\":[]}");

        String prompt = requests.get(0).userPrompt();
        assertThat(prompt)
                .contains("AC-2: Negative discounts are rejected.")
                .contains("+        if (percent.signum() < 0 || percent.compareTo(MAX_DISCOUNT_PERCENT) > 0) {")
                .contains("Potentially affected classes (use a changed class): com.example.catalog.web.ProductController")
                .contains("## " + SERVICE + " [changed]")
                .contains("## " + TEST + " [related test]")
                .contains("28:         if (percent.signum() < 0")
                // excerpt: the unrelated listProducts() keeps its signature, its body is left out
                .contains("23:     public List<Product> listProducts() {\n...\n25:     }")
                .doesNotContain("24:         return productRepository.findAll();");
        // the criteria to check come after the source files
        assertThat(prompt.indexOf("# Acceptance criteria to check"))
                .isGreaterThan(prompt.indexOf("## " + TEST + " [related test]"));
        assertThat(requests.get(0).responseSchema()).containsKey("properties");
        assertThat(requests.get(0).systemPrompt()).contains("Do not invent problems.");
    }

    @Test
    void reportsModelFailuresAndInvalidAnswersAsFailedReviews() {
        AiReview unreachable = reviewWith(request -> {
            throw new LlmException("Cannot reach Ollama at http://localhost:11434");
        });
        AiReview invalid = reviewWith(request -> "this is not JSON");

        assertThat(unreachable.status()).isEqualTo(AiReview.Status.FAILED);
        assertThat(unreachable.warnings()).containsExactly("Cannot reach Ollama at http://localhost:11434");
        assertThat(invalid.status()).isEqualTo(AiReview.Status.FAILED);
        assertThat(invalid.warnings().get(0)).startsWith("The model's answer is not valid review JSON");
    }

    @Test
    void skipsWhenDisabledOrWhenThereIsNothingToReview() {
        AiReviewService disabled = new AiReviewService(Optional.empty(), contextBuilder, new ObjectMapper());
        assertThat(disabled.review(ingest(48)).status()).isEqualTo(AiReview.Status.SKIPPED);

        AiReview documentationOnly = service(request -> "{}").review(ingest(49));
        assertThat(documentationOnly.status()).isEqualTo(AiReview.Status.SKIPPED);
        assertThat(documentationOnly.summary()).isEqualTo("Nothing to review: no acceptance criteria and no analysed Java code.");
        assertThat(requests).isEmpty();
    }

    @Test
    void acceptsAnswersWrappedInACodeFence() {
        assertThat(AiReviewService.stripCodeFence("```json\n{\"a\":1}\n```")).isEqualTo("{\"a\":1}");
    }

    // ------------------------------------------------------------------ helpers

    private AiReview reviewWith(Function<LlmRequest, String> model) {
        return service(model).review(ingest(48));
    }

    private AiReviewService service(Function<LlmRequest, String> model) {
        LlmClient client = new LlmClient() {
            @Override
            public LlmResponse generate(LlmRequest request) {
                requests.add(request);
                return new LlmResponse(model.apply(request), "model", null, null);
            }

            @Override
            public String description() {
                return "stub/model";
            }
        };
        return new AiReviewService(Optional.of(client), contextBuilder, new ObjectMapper());
    }

    /** The real Phase 1 + 2 result of a mock merge request, without AI review. */
    private PullRequestReviewRequest ingest(long iid) {
        PullRequestIngestionService ingestion = new PullRequestIngestionService(
                new MockGitLabClient(), new MockJiraClient(), new JiraTicketExtractor("DEMO"),
                new AcceptanceCriteriaExtractor(),
                new CodeAnalysisService(sources, new JavaSourceParser(), new CodeImpactAnalyzer()),
                new AiReviewService(Optional.empty(), contextBuilder, new ObjectMapper()));
        return ingestion.ingest(new GitLabMergeRequestWebhook("merge_request",
                new GitLabMergeRequestWebhook.Project(MockGitLabClient.PROJECT_ID, "catalog-service"),
                new GitLabMergeRequestWebhook.MergeRequestAttributes(null, iid, "t", null, "b", "main", "open")));
    }
}
