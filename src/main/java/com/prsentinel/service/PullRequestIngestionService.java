package com.prsentinel.service;

import com.prsentinel.client.gitlab.GitLabClient;
import com.prsentinel.client.jira.JiraClient;
import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.jira.JiraTicket;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.dto.review.IngestionStatus;
import com.prsentinel.dto.review.PullRequestReviewRequest;
import com.prsentinel.dto.review.PullRequestReviewRequest.AcceptanceCriterion;
import com.prsentinel.dto.review.PullRequestReviewRequest.ChangedFile;
import com.prsentinel.dto.review.PullRequestReviewRequest.DiffSummary;
import com.prsentinel.dto.review.PullRequestReviewRequest.LinkedJiraTicket;
import com.prsentinel.dto.review.PullRequestReviewRequest.ProjectInfo;
import com.prsentinel.dto.review.PullRequestReviewRequest.PullRequestInfo;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook;
import com.prsentinel.exception.PullRequestNotFoundException;
import com.prsentinel.exception.UnsupportedWebhookEventException;
import com.prsentinel.model.JiraKeyMatch;
import com.prsentinel.service.codeanalysis.CodeAnalysisService;
import com.prsentinel.service.review.AiReviewService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Turns a GitLab merge request webhook into a {@link PullRequestReviewRequest}.
 *
 * <p>Steps:
 * <ol>
 *   <li>Check that the event and action are supported.</li>
 *   <li>Fetch the merge request (metadata + diffs) from GitLab.</li>
 *   <li>Find the linked Jira key in branch / title / description.</li>
 *   <li>Fetch the Jira ticket.</li>
 *   <li>Extract acceptance criteria from the ticket.</li>
 *   <li>Analyse the changed Java code (Phase 2, delegated to {@link CodeAnalysisService}).</li>
 *   <li>Assemble the result, including changed files and warnings.</li>
 *   <li>Review it with AI (Phase 3, delegated to {@link AiReviewService}).</li>
 * </ol>
 *
 * <p>Error handling rule: if the pull request itself cannot be processed an exception is thrown
 * (mapped to an HTTP error). If it can be processed but requirement information is incomplete,
 * a result is returned with a non-{@code READY_FOR_REVIEW} status and a warning.
 */
@Service
public class PullRequestIngestionService {

    private static final Logger log = LoggerFactory.getLogger(PullRequestIngestionService.class);

    static final String SUPPORTED_EVENT = "merge_request";
    static final Set<String> SUPPORTED_ACTIONS = Set.of("open", "update");

    private final GitLabClient gitLabClient;
    private final JiraClient jiraClient;
    private final JiraTicketExtractor jiraTicketExtractor;
    private final AcceptanceCriteriaExtractor acceptanceCriteriaExtractor;
    private final CodeAnalysisService codeAnalysisService;
    private final AiReviewService aiReviewService;

    public PullRequestIngestionService(GitLabClient gitLabClient,
                                       JiraClient jiraClient,
                                       JiraTicketExtractor jiraTicketExtractor,
                                       AcceptanceCriteriaExtractor acceptanceCriteriaExtractor,
                                       CodeAnalysisService codeAnalysisService,
                                       AiReviewService aiReviewService) {
        this.gitLabClient = gitLabClient;
        this.jiraClient = jiraClient;
        this.jiraTicketExtractor = jiraTicketExtractor;
        this.acceptanceCriteriaExtractor = acceptanceCriteriaExtractor;
        this.codeAnalysisService = codeAnalysisService;
        this.aiReviewService = aiReviewService;
    }

    public PullRequestReviewRequest ingest(GitLabMergeRequestWebhook webhook) {
        ensureSupported(webhook);

        long projectId = webhook.project().id();
        long iid = webhook.objectAttributes().iid();
        String action = webhook.objectAttributes().action();
        log.info("Ingesting merge request !{} of project {} (action={})", iid, projectId, action);

        // GitLab is the source of truth for MR data; the webhook only tells us which MR changed.
        MergeRequest mergeRequest = gitLabClient.findMergeRequest(projectId, iid)
                .orElseThrow(() -> new PullRequestNotFoundException(projectId, iid));

        List<String> warnings = new ArrayList<>();
        JiraContext jira = resolveJiraContext(mergeRequest, warnings);

        log.info("Merge request !{} of project {} ingested with status {}", iid, projectId, jira.status());

        List<ChangedFile> changedFiles = toChangedFiles(mergeRequest.changes());
        CodeImpactReport codeAnalysis = codeAnalysisService.analyze(mergeRequest);
        PullRequestReviewRequest ingested = new PullRequestReviewRequest(
                jira.status(),
                new ProjectInfo(projectId, webhook.project().name()),
                toPullRequestInfo(mergeRequest, action),
                jira.linkedTicket(),
                jira.acceptanceCriteria(),
                changedFiles,
                toDiffSummary(changedFiles),
                codeAnalysis,
                null,
                List.copyOf(warnings));
        // The AI review works on the complete Phase 1 + 2 result and is added to it.
        return ingested.withAiReview(aiReviewService.review(ingested));
    }

    // ------------------------------------------------------------------ step 1: validation

    private void ensureSupported(GitLabMergeRequestWebhook webhook) {
        if (!SUPPORTED_EVENT.equals(webhook.objectKind())) {
            throw new UnsupportedWebhookEventException(
                    "Unsupported event type '" + webhook.objectKind() + "'. Supported: " + SUPPORTED_EVENT + ".");
        }
        String action = webhook.objectAttributes().action();
        if (!SUPPORTED_ACTIONS.contains(action)) {
            throw new UnsupportedWebhookEventException(
                    "Unsupported merge request action '" + action + "'. Supported: open, update.");
        }
    }

    // ------------------------------------------------------------------ steps 3-5: Jira

    /** The Jira-related part of the result. */
    private record JiraContext(IngestionStatus status,
                               LinkedJiraTicket linkedTicket,
                               List<AcceptanceCriterion> acceptanceCriteria) {
    }

    private JiraContext resolveJiraContext(MergeRequest mergeRequest, List<String> warnings) {
        List<JiraKeyMatch> keys = jiraTicketExtractor.extract(
                mergeRequest.sourceBranch(), mergeRequest.title(), mergeRequest.description());

        if (keys.isEmpty()) {
            warnings.add("No Jira ticket key found in the source branch, title or description.");
            return new JiraContext(IngestionStatus.NO_JIRA_TICKET_LINKED, null, List.of());
        }

        JiraKeyMatch selected = keys.get(0);
        if (keys.size() > 1) {
            List<String> ignored = keys.subList(1, keys.size()).stream().map(JiraKeyMatch::key).toList();
            warnings.add("Multiple Jira keys found. Using " + selected.key() + " (from " + selected.source()
                    + "); ignored: " + String.join(", ", ignored) + ".");
        }

        Optional<JiraTicket> ticket = jiraClient.findTicket(selected.key());
        if (ticket.isEmpty()) {
            warnings.add("Jira ticket " + selected.key() + " was not found.");
            LinkedJiraTicket notFound = new LinkedJiraTicket(
                    selected.key(), selected.source(), false, null, null, null, null);
            return new JiraContext(IngestionStatus.JIRA_TICKET_NOT_FOUND, notFound, List.of());
        }

        JiraTicket found = ticket.get();
        LinkedJiraTicket linked = new LinkedJiraTicket(found.key(), selected.source(), true,
                found.summary(), found.description(), found.status(), found.issueType());

        AcceptanceCriteriaExtractor.Result extraction = acceptanceCriteriaExtractor.extract(found.description());
        List<AcceptanceCriterion> criteria = toAcceptanceCriteria(extraction.criteria());
        if (criteria.isEmpty()) {
            String warning = "Jira ticket " + found.key() + " has no acceptance criteria. " + String.join(" ", extraction.issues());
            List<AcceptanceCriterion> fallback = summaryAsCriterion(found.summary());
            if (!fallback.isEmpty()) {
                warning += " The ticket summary is used as the expected behaviour instead (AC-1).";
            }
            warnings.add(warning);
            return new JiraContext(IngestionStatus.NO_ACCEPTANCE_CRITERIA, linked, fallback);
        }
        // Criteria were found, but parts of the section could not be interpreted: report every extraction issue as a warning.
        extraction.issues().forEach(issue -> warnings.add("Jira ticket " + found.key() + ": " + issue));
        return new JiraContext(IngestionStatus.READY_FOR_REVIEW, linked, criteria);
    }

    /**
     * Fallback for tickets without acceptance criteria: the summary states the expected behaviour (a story) or the
     * problem to fix (a bug), so the change is checked against it as a single criterion. The status stays
     * {@code NO_ACCEPTANCE_CRITERIA}, so it remains visible that the ticket itself has no criteria.
     */
    private static List<AcceptanceCriterion> summaryAsCriterion(String summary) {
        if (summary == null || summary.isBlank()) {
            return List.of();
        }
        return List.of(new AcceptanceCriterion("AC-1",
                "The change addresses the ticket summary: " + summary.strip()));
    }

    private static List<AcceptanceCriterion> toAcceptanceCriteria(List<String> texts) {
        return IntStream.range(0, texts.size())
                .mapToObj(i -> new AcceptanceCriterion("AC-" + (i + 1), texts.get(i)))
                .toList();
    }

    // ------------------------------------------------------------------ step 6: mapping

    private static PullRequestInfo toPullRequestInfo(MergeRequest mr, String action) {
        return new PullRequestInfo(mr.id(), mr.iid(), mr.title(), mr.description(),
                mr.sourceBranch(), mr.targetBranch(), mr.author(), action, mr.headSha());
    }

    /** Each diff is counted exactly once here; the summary reuses these numbers. */
    private static List<ChangedFile> toChangedFiles(List<FileChange> changes) {
        return changes.stream()
                .map(change -> {
                    DiffLineCounter.Counts counts = DiffLineCounter.count(change.diff());
                    return new ChangedFile(pathOf(change), change.changeType(),
                            counts.added(), counts.removed(), change.diff());
                })
                .toList();
    }

    private static DiffSummary toDiffSummary(List<ChangedFile> changedFiles) {
        int added = 0, modified = 0, deleted = 0, linesAdded = 0, linesRemoved = 0;
        for (ChangedFile file : changedFiles) {
            switch (file.changeType()) {
                case ADDED -> added++;
                case MODIFIED -> modified++;
                case DELETED -> deleted++;
            }
            linesAdded += file.linesAdded();
            linesRemoved += file.linesRemoved();
        }
        return new DiffSummary(changedFiles.size(), added, modified, deleted, linesAdded, linesRemoved);
    }

    /** A deleted file only has an old path; every other file is identified by its new path. */
    private static String pathOf(FileChange change) {
        return change.changeType() == FileChangeType.DELETED ? change.oldPath() : change.newPath();
    }
}
