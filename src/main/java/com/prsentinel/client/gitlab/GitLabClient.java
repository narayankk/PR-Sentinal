package com.prsentinel.client.gitlab;

import com.prsentinel.dto.pullrequest.MergeRequest;

import java.util.Optional;

/**
 * Read access to GitLab merge requests.
 *
 * <p>Implementations, selected with {@code pr-sentinel.gitlab.client}: {@link MockGitLabClient} ({@code mock},
 * default) and {@link GitLabRestClient} ({@code rest}, real GitLab REST API, read-only).
 */
public interface GitLabClient {

    /**
     * Fetches a merge request including its changed files and diffs.
     *
     * @return the merge request, or empty if it does not exist
     */
    Optional<MergeRequest> findMergeRequest(long projectId, long iid);
}
