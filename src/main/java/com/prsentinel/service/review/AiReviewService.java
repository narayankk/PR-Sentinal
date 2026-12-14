package com.prsentinel.service.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.client.llm.LlmClient;
import com.prsentinel.client.llm.LlmException;
import com.prsentinel.dto.llm.LlmRequest;
import com.prsentinel.dto.llm.LlmResponse;
import com.prsentinel.dto.review.AiReview;
import com.prsentinel.dto.review.AiReview.Category;
import com.prsentinel.dto.review.AiReview.Confidence;
import com.prsentinel.dto.review.AiReview.CriterionAssessment;
import com.prsentinel.dto.review.AiReview.CriterionStatus;
import com.prsentinel.dto.review.AiReview.Evidence;
import com.prsentinel.dto.review.AiReview.Finding;
import com.prsentinel.dto.review.AiReview.FindingKind;
import com.prsentinel.dto.review.AiReview.Severity;
import com.prsentinel.dto.review.PullRequestReviewRequest;
import com.prsentinel.dto.review.PullRequestReviewRequest.AcceptanceCriterion;
import com.prsentinel.service.review.ReviewContextBuilder.ReviewContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * AI review of a pull request (Phase 3): builds the review material from the Phase 1 and 2 results, asks the
 * language model for a structured review and grounds the answer in the code.
 *
 * <p>Grounding rules applied to the model's answer:
 * <ul>
 *   <li>every quoted evidence item is checked against the diff and source shown to the model;</li>
 *   <li>a finding without any verified evidence becomes {@code UNVERIFIED} with {@code LOW} confidence;</li>
 *   <li>a criterion assessed as implemented without verified evidence becomes {@code CANNOT_ASSESS};</li>
 *   <li>criteria the model did not assess are reported as {@code CANNOT_ASSESS};</li>
 *   <li>acceptance criterion ids are checked by {@link CriterionReferenceValidator}: unknown entries are ignored,
 *       for duplicates the first entry is used, and unknown references in findings are removed.</li>
 * </ul>
 * Every change is noted in {@code warnings}. The review never fails the ingestion: problems produce a
 * {@code FAILED} review.
 */
@Service
public class AiReviewService {

    private static final Logger log = LoggerFactory.getLogger(AiReviewService.class);

    static final List<String> LIMITATIONS = List.of(
            "Automated static review by a language model: findings are suggestions that need developer confirmation.",
            "The model only sees the diff, the ticket and the source files listed in the review material; "
                    + "it does not compile or run the code.");

    private final Optional<LlmClient> llmClient;
    private final ReviewContextBuilder contextBuilder;
    private final ObjectMapper objectMapper;
    private final String systemPrompt;
    private final Map<String, Object> responseSchema;

    public AiReviewService(Optional<LlmClient> llmClient, ReviewContextBuilder contextBuilder, ObjectMapper objectMapper) {
        this.llmClient = llmClient;
        this.contextBuilder = contextBuilder;
        // Lenient copy: unknown fields in the model's answer are ignored.
        this.objectMapper = objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.systemPrompt = readResource("review/system-prompt.md");
        try {
            this.responseSchema = this.objectMapper.readValue(readResource("review/review-output-schema.json"),
                    new TypeReference<>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid review output schema", e);
        }
    }

    public AiReview review(PullRequestReviewRequest request) {
        if (llmClient.isEmpty()) {
            return AiReview.skipped("AI review is disabled (no LLM client for pr-sentinel.review.provider).");
        }
        boolean hasCriteria = !request.acceptanceCriteria().isEmpty();
        boolean hasAnalysedCode = request.codeAnalysis() != null && !request.codeAnalysis().changedClasses().isEmpty();
        if (!hasCriteria && !hasAnalysedCode) {
            return AiReview.skipped("Nothing to review: no acceptance criteria and no analysed Java code.");
        }

        LlmClient client = llmClient.get();
        long started = System.nanoTime();
        try {
            ReviewContext context = contextBuilder.build(request);
            LlmResponse response = client.generate(new LlmRequest(systemPrompt, context.prompt(), responseSchema));
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            log.info("AI review of merge request !{} by {} took {} ms ({} prompt / {} output tokens)",
                    request.pullRequest().iid(), client.description(), durationMs,
                    response.promptTokens(), response.outputTokens());
            LlmReviewOutput output = objectMapper.readValue(stripCodeFence(response.content()), LlmReviewOutput.class);
            return ground(output, request, context, client.description(), durationMs);
        } catch (LlmException e) {
            return AiReview.failed(e.getMessage(), client.description(), elapsed(started));
        } catch (JsonProcessingException e) {
            return AiReview.failed("The model's answer is not valid review JSON: " + e.getOriginalMessage(),
                    client.description(), elapsed(started));
        } catch (RuntimeException e) {
            log.warn("AI review of merge request !{} failed", request.pullRequest().iid(), e);
            return AiReview.failed("AI review failed: " + e.getMessage(), client.description(), elapsed(started));
        }
    }

    // ------------------------------------------------------------------ grounding

    private static AiReview ground(LlmReviewOutput output, PullRequestReviewRequest request, ReviewContext context,
                                   String model, long durationMs) {
        // 1. Evidence: check every quote of every criterion entry and finding.
        EvidenceVerifier verifier = new EvidenceVerifier(context.sourceLines(), context.diffs());
        List<LlmReviewOutput.Criterion> criterionAnswers = list(output.acceptanceCriteria());
        List<List<Evidence>> criterionEvidence = criterionAnswers.stream()
                .map(answer -> verify(verifier, answer.evidence())).toList();
        List<Finding> findings = new ArrayList<>();
        for (LlmReviewOutput.Finding answer : list(output.findings())) {
            if (trim(answer.title()).isEmpty() && trim(answer.description()).isEmpty()) {
                continue;
            }
            findings.add(toFinding(answer, verifier));
        }

        // 2. Criterion ids: one assessment per ticket criterion; unknown and duplicate entries are reported.
        CriterionReferenceValidator references = new CriterionReferenceValidator(request.acceptanceCriteria());
        List<String> referenceWarnings = new ArrayList<>();
        Map<String, Integer> selected = references.selectAssessments(criterionAnswers, referenceWarnings);

        // 3. One assessment per ticket criterion, in ticket order.
        List<String> warnings = new ArrayList<>();
        List<CriterionAssessment> assessments = new ArrayList<>();
        for (AcceptanceCriterion criterion : request.acceptanceCriteria()) {
            Integer index = selected.get(criterion.id());
            if (index == null) {
                warnings.add(criterion.id() + " was not assessed by the model; reported as CANNOT_ASSESS.");
                assessments.add(new CriterionAssessment(criterion.id(), criterion.text(), CriterionStatus.CANNOT_ASSESS,
                        "Not assessed by the model.", List.of()));
                continue;
            }
            LlmReviewOutput.Criterion answer = criterionAnswers.get(index);
            List<Evidence> evidence = criterionEvidence.get(index);
            CriterionStatus status = parse(CriterionStatus.class, answer.status(), CriterionStatus.CANNOT_ASSESS);
            if ((status == CriterionStatus.IMPLEMENTED || status == CriterionStatus.PARTIALLY_IMPLEMENTED)
                    && evidence.stream().noneMatch(Evidence::verified)) {
                warnings.add(criterion.id() + " was assessed as " + status
                        + " without verifiable evidence; reported as CANNOT_ASSESS.");
                status = CriterionStatus.CANNOT_ASSESS;
            }
            checkConsistency(criterion.id(), status, list(answer.checks())).ifPresent(warnings::add);
            assessments.add(new CriterionAssessment(criterion.id(), criterion.text(), status,
                    explanation(answer), evidence));
        }
        warnings.addAll(referenceWarnings);

        // 4. Findings: most certain and most severe first, numbered, criterion references checked.
        findings.sort(Comparator.comparing(Finding::kind).thenComparing(Finding::severity));
        List<Finding> numbered = new ArrayList<>();
        for (int i = 0; i < findings.size(); i++) {
            Finding f = findings.get(i);
            String id = "F-" + (i + 1);
            String criterionId = references.resolveFindingCriterion(id, f.acceptanceCriterionId(), warnings);
            numbered.add(new Finding(id, f.kind(), f.severity(), f.category(), f.title(), f.description(),
                    criterionId, f.evidence(), f.confidence(), f.verificationNote()));
            if (f.verificationNote() != null && f.verificationNote().startsWith("Downgraded")) {
                warnings.add(id + ": " + f.verificationNote());
            }
        }

        Set<String> limitations = new LinkedHashSet<>(LIMITATIONS);
        limitations.addAll(context.limitations());
        list(output.limitations()).stream().map(AiReviewService::trim).filter(text -> !text.isEmpty())
                .forEach(limitations::add);

        String summary = trim(output.summary()).isEmpty() ? "The model did not provide a summary." : trim(output.summary());
        return new AiReview(AiReview.Status.COMPLETED, summary, model, durationMs, List.copyOf(assessments),
                List.copyOf(numbered), List.copyOf(limitations), List.copyOf(warnings));
    }

    /** The finding with verified evidence; its acceptanceCriterionId is still the model's text (checked later). */
    private static Finding toFinding(LlmReviewOutput.Finding answer, EvidenceVerifier verifier) {
        List<Evidence> evidence = verify(verifier, answer.evidence());
        long verified = evidence.stream().filter(Evidence::verified).count();
        FindingKind kind = parse(FindingKind.class, answer.kind(), FindingKind.UNVERIFIED);
        Confidence confidence = parse(Confidence.class, answer.confidence(), Confidence.LOW);

        String note;
        if (verified == 0 && kind != FindingKind.UNVERIFIED) {
            note = "Downgraded from " + kind + " to UNVERIFIED: none of the quoted evidence was found in the diff or source.";
            kind = FindingKind.UNVERIFIED;
            confidence = Confidence.LOW;
        } else if (evidence.isEmpty()) {
            note = "No evidence quoted.";
        } else {
            note = verified + " of " + evidence.size() + " evidence item(s) found in the diff or source.";
        }

        return new Finding(null, kind, parse(Severity.class, answer.severity(), Severity.LOW),
                parse(Category.class, answer.category(), Category.OTHER), trim(answer.title()),
                trim(answer.description()), answer.acceptanceCriterionId(), evidence, confidence, note);
    }

    /** The model's conclusion, followed by its per-requirement checks and test coverage note (if given). */
    private static String explanation(LlmReviewOutput.Criterion answer) {
        StringBuilder text = new StringBuilder(trim(answer.explanation()));
        for (LlmReviewOutput.Check check : list(answer.checks())) {
            text.append(text.isEmpty() ? "" : "\n").append("- [").append(trim(check.result())).append("] ")
                    .append(trim(check.requirement())).append(": ").append(trim(check.actualBehaviour()));
            if (!trim(check.code()).isEmpty()) {
                text.append(" (").append(trim(check.code())).append(')');
            }
        }
        if (!trim(answer.testCoverage()).isEmpty()) {
            text.append(text.isEmpty() ? "" : "\n").append("Test coverage: ").append(trim(answer.testCoverage()));
        }
        return text.toString();
    }

    /** A warning when the model's own checks contradict its status. The status is not changed. */
    private static Optional<String> checkConsistency(String criterionId, CriterionStatus status,
                                                     List<LlmReviewOutput.Check> checks) {
        long notSatisfied = checks.stream().filter(check -> "NOT_SATISFIED".equalsIgnoreCase(trim(check.result()))).count();
        boolean allSatisfied = !checks.isEmpty()
                && checks.stream().allMatch(check -> "SATISFIED".equalsIgnoreCase(trim(check.result())));
        if (status == CriterionStatus.IMPLEMENTED && notSatisfied > 0) {
            return Optional.of(criterionId + " is IMPLEMENTED although " + notSatisfied
                    + " of the model's own checks are NOT_SATISFIED; the status is kept.");
        }
        if (status == CriterionStatus.NOT_IMPLEMENTED && allSatisfied) {
            return Optional.of(criterionId + " is NOT_IMPLEMENTED although all of the model's own checks are "
                    + "SATISFIED; the status is kept.");
        }
        return Optional.empty();
    }

    private static List<Evidence> verify(EvidenceVerifier verifier, List<LlmReviewOutput.Evidence> quotes) {
        return list(quotes).stream()
                .map(quote -> verifier.verify(quote.filePath(), quote.startLine(), quote.endLine(), quote.snippet()))
                .toList();
    }

    // ------------------------------------------------------------------ helpers

    /** Some models wrap JSON in a Markdown code fence even when asked not to. */
    static String stripCodeFence(String content) {
        String text = content.strip();
        if (text.startsWith("```")) {
            text = text.substring(text.indexOf('\n') + 1);
            int end = text.lastIndexOf("```");
            text = end >= 0 ? text.substring(0, end) : text;
        }
        return text.strip();
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        try {
            return value == null ? fallback : Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static <T> List<T> list(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static String trim(String text) {
        return text == null ? "" : text.trim();
    }

    private static long elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private static String readResource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Missing classpath resource " + path, e);
        }
    }
}
