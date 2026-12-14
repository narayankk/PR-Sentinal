package com.prsentinel.client.gitlab;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;

/**
 * {@link GitLabClient} for a real GitLab instance (REST API v4), read-only. Two requests per merge request:
 * <ol>
 *   <li>{@code GET /projects/:id/merge_requests/:iid}: metadata, including the head commit SHA</li>
 *   <li>{@code GET /projects/:id/merge_requests/:iid/diffs} (all pages): changed files with unified diffs, which
 *       start at the {@code @@} hunk header like the mock's</li>
 * </ol>
 *
 * <p>Active when {@code pr-sentinel.gitlab.client=rest}. Needs {@code pr-sentinel.gitlab.base-url};
 * {@code pr-sentinel.gitlab.token} is optional (a token with the {@code read_api} scope; without one only public
 * projects are visible).
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.gitlab.client", havingValue = "rest")
public class GitLabRestClient implements GitLabClient {

    private static final Logger log = LoggerFactory.getLogger(GitLabRestClient.class);
    private static final ParameterizedTypeReference<List<GitLabDiff>> DIFFS = new ParameterizedTypeReference<>() { };

    private final GitLabApi api;

    @Autowired
    public GitLabRestClient(RestClient.Builder builder,
                            @Value("${pr-sentinel.gitlab.base-url:}") String baseUrl,
                            @Value("${pr-sentinel.gitlab.token:}") String token,
                            @Value("${pr-sentinel.gitlab.timeout-seconds:30}") int timeoutSeconds) {
        this(new GitLabApi(GitLabApi.configure(builder, baseUrl, token, timeoutSeconds).build(), baseUrl));
    }

    /** For tests: an API helper bound to a mock server. */
    GitLabRestClient(GitLabApi api) {
        this.api = api;
    }

    @Override
    public Optional<MergeRequest> findMergeRequest(long projectId, long iid) {
        Optional<GitLabMergeRequest> found = api.find(GitLabMergeRequest.class,
                "/projects/{projectId}/merge_requests/{iid}", projectId, iid);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        List<GitLabDiff> diffs = api.pages(DIFFS, "/projects/{projectId}/merge_requests/{iid}/diffs", projectId, iid);
        GitLabMergeRequest mr = found.get();
        long incomplete = diffs.stream().filter(GitLabDiff::incomplete).count();
        log.info("Fetched merge request !{} of GitLab project {}: {} changed files{}", iid, projectId, diffs.size(),
                incomplete == 0 ? "" : " (" + incomplete + " without diff content: too large or collapsed)");
        return Optional.of(new MergeRequest(mr.id(), mr.iid(), mr.projectId() != null ? mr.projectId() : projectId,
                mr.title(), mr.description(), mr.sourceBranch(), mr.targetBranch(),
                mr.author() == null ? null : mr.author().username(),
                diffs.stream().map(GitLabRestClient::toFileChange).toList(),
                mr.headSha()));
    }

    private static FileChange toFileChange(GitLabDiff diff) {
        FileChangeType type = diff.newFile() ? FileChangeType.ADDED
                : diff.deletedFile() ? FileChangeType.DELETED
                : FileChangeType.MODIFIED; // also renamed files: oldPath and newPath differ
        return new FileChange(diff.oldPath(), diff.newPath(), type, diff.diff() == null ? "" : diff.diff());
    }

    // ------------------------------------------------------------------ GitLab JSON (only the fields used)

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitLabMergeRequest(long id, long iid, @JsonProperty("project_id") Long projectId, String title,
                              String description, @JsonProperty("source_branch") String sourceBranch,
                              @JsonProperty("target_branch") String targetBranch, Author author, String sha,
                              @JsonProperty("diff_refs") DiffRefs diffRefs) {

        /** The source branch's head commit; diffs and sources are read at this exact commit. */
        String headSha() {
            if (sha != null && !sha.isBlank()) {
                return sha;
            }
            return diffRefs == null ? null : diffRefs.headSha();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Author(String username) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DiffRefs(@JsonProperty("head_sha") String headSha) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitLabDiff(@JsonProperty("old_path") String oldPath, @JsonProperty("new_path") String newPath,
                      String diff, @JsonProperty("new_file") boolean newFile,
                      @JsonProperty("deleted_file") boolean deletedFile,
                      @JsonProperty("too_large") Boolean tooLarge, Boolean collapsed) {

        boolean incomplete() {
            return Boolean.TRUE.equals(tooLarge) || Boolean.TRUE.equals(collapsed);
        }
    }
}
