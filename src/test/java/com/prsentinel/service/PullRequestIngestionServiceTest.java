package com.prsentinel.service;

import com.prsentinel.client.gitlab.GitLabClient;
import com.prsentinel.client.jira.JiraClient;
import com.prsentinel.dto.jira.JiraTicket;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.dto.review.IngestionStatus;
import com.prsentinel.dto.review.PullRequestReviewRequest;
import com.prsentinel.dto.review.PullRequestReviewRequest.AcceptanceCriterion;
import com.prsentinel.dto.review.PullRequestReviewRequest.DiffSummary;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook.MergeRequestAttributes;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook.Project;
import com.prsentinel.exception.PullRequestNotFoundException;
import com.prsentinel.exception.UnsupportedWebhookEventException;
import com.prsentinel.model.JiraKeySource;
import com.prsentinel.service.codeanalysis.CodeAnalysisService;
import com.prsentinel.service.codeanalysis.CodeImpactAnalyzer;
import com.prsentinel.service.codeanalysis.JavaSourceParser;
import com.prsentinel.service.review.AiReviewService;
import com.prsentinel.service.review.ReviewContextBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit test of the orchestration logic. GitLab and Jira clients are Mockito mocks;
 * the two extractors are real (they are pure functions without dependencies).
 */
@ExtendWith(MockitoExtension.class)
class PullRequestIngestionServiceTest {

    private static final long PROJECT_ID = 7;
    private static final long IID = 3;

    @Mock
    private GitLabClient gitLabClient;

    @Mock
    private JiraClient jiraClient;

    private PullRequestIngestionService service;

    @BeforeEach
    void setUp() {
        service = new PullRequestIngestionService(
                gitLabClient, jiraClient, new JiraTicketExtractor(""), new AcceptanceCriteriaExtractor(),
                new CodeAnalysisService((projectId, ref) -> List.of(), new JavaSourceParser(), new CodeImpactAnalyzer()),
                new AiReviewService(Optional.empty(),
                        new ReviewContextBuilder((projectId, ref) -> List.of(), 40000, 30000), new ObjectMapper()));
    }

    @Test
    void validWebhookWithLinkedTicketIsReadyForReview() {
        givenMergeRequest("feature/ABC-1-login", "Add login", "Adds a login page.");
        when(jiraClient.findTicket("ABC-1")).thenReturn(Optional.of(ticket("ABC-1",
                "Acceptance Criteria:\n1. Users can log in\n2. Wrong passwords are rejected\n")));

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.status()).isEqualTo(IngestionStatus.READY_FOR_REVIEW);
        assertThat(result.project().id()).isEqualTo(PROJECT_ID);
        assertThat(result.project().name()).isEqualTo("demo-project");
        assertThat(result.pullRequest().iid()).isEqualTo(IID);
        assertThat(result.pullRequest().action()).isEqualTo("open");
        assertThat(result.jiraTicket().key()).isEqualTo("ABC-1");
        assertThat(result.jiraTicket().linkedFrom()).isEqualTo(JiraKeySource.SOURCE_BRANCH);
        assertThat(result.jiraTicket().found()).isTrue();
        assertThat(result.acceptanceCriteria()).containsExactly(
                new AcceptanceCriterion("AC-1", "Users can log in"),
                new AcceptanceCriterion("AC-2", "Wrong passwords are rejected"));
        assertThat(result.changedFiles()).hasSize(2);
        assertThat(result.changedFiles().get(1).path()).isEqualTo("Old.java"); // deleted file uses old path
        assertThat(result.diffSummary()).isEqualTo(new DiffSummary(2, 0, 1, 1, 1, 3));
        assertThat(result.warnings()).isEmpty();
    }

    @Test
    void updateActionIsSupported() {
        givenMergeRequest("feature/ABC-1-login", "Add login", null);
        when(jiraClient.findTicket("ABC-1")).thenReturn(Optional.of(ticket("ABC-1", "Acceptance Criteria:\n1. Works\n")));

        assertThat(service.ingest(webhook("merge_request", "update")).status()).isEqualTo(IngestionStatus.READY_FOR_REVIEW);
    }

    @Test
    void throwsWhenPullRequestDoesNotExistInGitLab() {
        when(gitLabClient.findMergeRequest(PROJECT_ID, IID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.ingest(webhook("merge_request", "open")))
                .isInstanceOf(PullRequestNotFoundException.class)
                .hasMessage("Merge request !3 was not found in GitLab project 7.");
        verifyNoInteractions(jiraClient);
    }

    @Test
    void reportsMissingJiraTicketWithoutGuessing() {
        givenMergeRequest("feature/ABC-404-missing", "Something", null);
        when(jiraClient.findTicket("ABC-404")).thenReturn(Optional.empty());

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.status()).isEqualTo(IngestionStatus.JIRA_TICKET_NOT_FOUND);
        assertThat(result.jiraTicket().key()).isEqualTo("ABC-404");
        assertThat(result.jiraTicket().found()).isFalse();
        assertThat(result.jiraTicket().summary()).isNull();
        assertThat(result.acceptanceCriteria()).isEmpty();
        assertThat(result.warnings()).containsExactly("Jira ticket ABC-404 was not found.");
    }

    @Test
    void reportsWhenNoJiraKeyIsFound() {
        givenMergeRequest("refactor/cleanup", "Clean up", "No ticket.");

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.status()).isEqualTo(IngestionStatus.NO_JIRA_TICKET_LINKED);
        assertThat(result.jiraTicket()).isNull();
        assertThat(result.acceptanceCriteria()).isEmpty();
        assertThat(result.changedFiles()).hasSize(2); // PR data is still returned
        assertThat(result.warnings()).containsExactly(
                "No Jira ticket key found in the source branch, title or description.");
        verifyNoInteractions(jiraClient);
    }

    @Test
    void reportsTicketWithoutAcceptanceCriteria() {
        givenMergeRequest("feature/ABC-2-thing", "Thing", null);
        when(jiraClient.findTicket("ABC-2")).thenReturn(Optional.of(ticket("ABC-2", "Just a description.")));

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.status()).isEqualTo(IngestionStatus.NO_ACCEPTANCE_CRITERIA);
        assertThat(result.jiraTicket().found()).isTrue();
        // Without criteria, the ticket summary is checked instead as the single criterion AC-1.
        assertThat(result.acceptanceCriteria()).containsExactly(
                new AcceptanceCriterion("AC-1", "The change addresses the ticket summary: Summary of ABC-2"));
        assertThat(result.warnings()).singleElement().asString()
                .startsWith("Jira ticket ABC-2 has no acceptance criteria.")
                .endsWith("The ticket summary is used as the expected behaviour instead (AC-1).");
    }

    @Test
    void usesHighestPrecedenceKeyAndWarnsAboutOthers() {
        givenMergeRequest("feature/ABC-1-login", "ABC-2: Add login", "See also ABC-3.");
        when(jiraClient.findTicket("ABC-1")).thenReturn(Optional.of(ticket("ABC-1", "Acceptance Criteria:\n1. Works\n")));

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.jiraTicket().key()).isEqualTo("ABC-1");
        assertThat(result.warnings()).containsExactly(
                "Multiple Jira keys found. Using ABC-1 (from SOURCE_BRANCH); ignored: ABC-2, ABC-3.");
        verify(jiraClient, never()).findTicket("ABC-2");
    }

    @Test
    void rejectsUnsupportedAction() {
        assertThatThrownBy(() -> service.ingest(webhook("merge_request", "close")))
                .isInstanceOf(UnsupportedWebhookEventException.class)
                .hasMessage("Unsupported merge request action 'close'. Supported: open, update.");
        verify(gitLabClient, never()).findMergeRequest(anyLong(), anyLong());
    }

    @Test
    void rejectsUnsupportedEventType() {
        assertThatThrownBy(() -> service.ingest(webhook("push", "open")))
                .isInstanceOf(UnsupportedWebhookEventException.class)
                .hasMessage("Unsupported event type 'push'. Supported: merge_request.");
        verifyNoInteractions(gitLabClient);
    }

    // The former countDiffLinesIgnoresFileHeaders test moved to DiffLineCounterTest.ignoresFileHeadersBeforeTheFirstHunk.

    /** B1: per-file counts and the summary come from the same single count and include "--"/"++" content. */
    @Test
    void diffSummaryMatchesPerFileCountsIncludingDoubleDashContent() {
        List<FileChange> changes = List.of(new FileChange("schema.sql", "schema.sql", FileChangeType.MODIFIED,
                "@@ -1,2 +1,2 @@\n--- old comment\n+-- new comment\n SELECT 1;\n"));
        givenMergeRequest("feature/ABC-1-sql", "SQL", null, changes);
        when(jiraClient.findTicket("ABC-1")).thenReturn(Optional.of(ticket("ABC-1", "Acceptance Criteria:\n1. Works\n")));

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.changedFiles().get(0).linesAdded()).isEqualTo(1);
        assertThat(result.changedFiles().get(0).linesRemoved()).isEqualTo(1);
        assertThat(result.diffSummary()).isEqualTo(new DiffSummary(1, 0, 1, 0, 1, 1));
    }

    /** B5: criteria were found, but part of the section was not understood. It must be reported, not dropped. */
    @Test
    void reportsUninterpretedCriteriaTextAsWarningWhileStillReady() {
        givenMergeRequest("feature/ABC-1-login", "Add login", null);
        when(jiraClient.findTicket("ABC-1")).thenReturn(Optional.of(ticket("ABC-1",
                "Acceptance Criteria:\nThe user must be able to:\n1. Log in\n")));

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.status()).isEqualTo(IngestionStatus.READY_FOR_REVIEW);
        assertThat(result.acceptanceCriteria()).containsExactly(new AcceptanceCriterion("AC-1", "Log in"));
        assertThat(result.warnings()).containsExactly("Jira ticket ABC-1: Text in the 'Acceptance Criteria' section "
                + "before the first list item was not treated as a criterion: \"The user must be able to:\"");
    }

    @Test
    void explainsWhyAcceptanceCriteriaAreMissing() {
        givenMergeRequest("feature/ABC-2-thing", "Thing", null);
        when(jiraClient.findTicket("ABC-2")).thenReturn(Optional.of(ticket("ABC-2",
                "Acceptance Criteria:\nGiven a user\nWhen they log in\nThen it works\n")));

        PullRequestReviewRequest result = service.ingest(webhook("merge_request", "open"));

        assertThat(result.status()).isEqualTo(IngestionStatus.NO_ACCEPTANCE_CRITERIA);
        assertThat(result.warnings()).singleElement().asString()
                .startsWith("Jira ticket ABC-2 has no acceptance criteria. Gherkin-style criteria");
    }

    // ------------------------------------------------------------------ helpers

    private void givenMergeRequest(String sourceBranch, String title, String description) {
        givenMergeRequest(sourceBranch, title, description, List.of(
                new FileChange("App.java", "App.java", FileChangeType.MODIFIED, "@@ -1,2 +1,2 @@\n-a\n+b\n c\n"),
                new FileChange("Old.java", "Old.java", FileChangeType.DELETED, "@@ -1,2 +0,0 @@\n-x\n-y\n")));
    }

    private void givenMergeRequest(String sourceBranch, String title, String description, List<FileChange> changes) {
        MergeRequest mergeRequest = new MergeRequest(
                500, IID, PROJECT_ID, title, description, sourceBranch, "main", "dev1", changes);
        when(gitLabClient.findMergeRequest(PROJECT_ID, IID)).thenReturn(Optional.of(mergeRequest));
    }

    private static JiraTicket ticket(String key, String description) {
        return new JiraTicket(key, "Summary of " + key, description, "In Progress", "Story");
    }

    private static GitLabMergeRequestWebhook webhook(String objectKind, String action) {
        return new GitLabMergeRequestWebhook(
                objectKind,
                new Project(PROJECT_ID, "demo-project"),
                new MergeRequestAttributes(500L, IID, "title", null, "feature/x", "main", action));
    }
}
