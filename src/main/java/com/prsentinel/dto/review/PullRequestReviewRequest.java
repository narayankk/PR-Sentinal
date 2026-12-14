package com.prsentinel.dto.review;

import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.model.JiraKeySource;

import java.util.List;

/**
 * Everything collected about one pull request, ready to be reviewed in later phases.
 * This is also the JSON response of {@code POST /api/v1/webhooks/gitlab}.
 *
 * <p>The small nested records only exist as parts of this response, so they are kept here
 * instead of in separate files.
 *
 * @param status             ingestion outcome
 * @param project            GitLab project
 * @param pullRequest        merge request metadata
 * @param jiraTicket         linked Jira ticket, or {@code null} when no Jira key was found
 * @param acceptanceCriteria criteria extracted from the Jira ticket (empty if none)
 * @param changedFiles       changed files with diffs
 * @param diffSummary        totals over all changed files
 * @param codeAnalysis       Java code impact analysis (Phase 2); has its own status and warnings
 * @param aiReview           AI review (Phase 3); has its own status and warnings
 * @param warnings           human-readable notes about incomplete or ambiguous requirement data (Phase 1)
 */
public record PullRequestReviewRequest(
        IngestionStatus status,
        ProjectInfo project,
        PullRequestInfo pullRequest,
        LinkedJiraTicket jiraTicket,
        List<AcceptanceCriterion> acceptanceCriteria,
        List<ChangedFile> changedFiles,
        DiffSummary diffSummary,
        CodeImpactReport codeAnalysis,
        AiReview aiReview,
        List<String> warnings) {

    /** A copy with the given AI review. */
    public PullRequestReviewRequest withAiReview(AiReview review) {
        return new PullRequestReviewRequest(status, project, pullRequest, jiraTicket, acceptanceCriteria,
                changedFiles, diffSummary, codeAnalysis, review, warnings);
    }

    public record ProjectInfo(long id, String name) {
    }

    /**
     * @param headSha head commit of the source branch that was analysed and reviewed; {@code null} when unknown
     *                (mock data), then the source branch was used
     */
    public record PullRequestInfo(
            long id,
            long iid,
            String title,
            String description,
            String sourceBranch,
            String targetBranch,
            String author,
            String action,
            String headSha) {

        /** Where the sources were read: the head commit if known, otherwise the source branch. */
        @com.fasterxml.jackson.annotation.JsonIgnore
        public String sourceRef() {
            return headSha != null && !headSha.isBlank() ? headSha : sourceBranch;
        }
    }

    /**
     * @param key        Jira key that was used
     * @param linkedFrom where the key was found (source branch, title or description)
     * @param found      false when the key was found but the ticket does not exist in Jira;
     *                   summary, description, status and issueType are then null
     */
    public record LinkedJiraTicket(
            String key,
            JiraKeySource linkedFrom,
            boolean found,
            String summary,
            String description,
            String status,
            String issueType) {
    }

    /** @param id stable identifier within this ticket, e.g. "AC-1" */
    public record AcceptanceCriterion(String id, String text) {
    }

    public record ChangedFile(
            String path,
            FileChangeType changeType,
            int linesAdded,
            int linesRemoved,
            String diff) {
    }

    public record DiffSummary(
            int filesChanged,
            int filesAdded,
            int filesModified,
            int filesDeleted,
            int linesAdded,
            int linesRemoved) {
    }
}
