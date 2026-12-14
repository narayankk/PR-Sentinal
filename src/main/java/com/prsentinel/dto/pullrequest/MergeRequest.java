package com.prsentinel.dto.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/**
 * A merge request (pull request) as returned by a {@link com.prsentinel.client.gitlab.GitLabClient}.
 *
 * @param id           global merge request id
 * @param iid          project-scoped merge request number
 * @param projectId    GitLab project id
 * @param title        merge request title
 * @param description  merge request description (may be null)
 * @param sourceBranch branch containing the changes
 * @param targetBranch branch the changes will be merged into
 * @param author       username of the author
 * @param changes      changed files with their diffs
 * @param headSha      head commit of the source branch, or {@code null} when unknown (the mock)
 */
public record MergeRequest(
        long id,
        long iid,
        long projectId,
        String title,
        String description,
        String sourceBranch,
        String targetBranch,
        String author,
        List<FileChange> changes,
        String headSha) {

    /** A merge request without a known head commit (mock data). */
    public MergeRequest(long id, long iid, long projectId, String title, String description, String sourceBranch,
                        String targetBranch, String author, List<FileChange> changes) {
        this(id, iid, projectId, title, description, sourceBranch, targetBranch, author, changes, null);
    }

    /** Where to read the sources: the exact head commit if known, otherwise the source branch. */
    @JsonIgnore
    public String sourceRef() {
        return headSha != null && !headSha.isBlank() ? headSha : sourceBranch;
    }
}
