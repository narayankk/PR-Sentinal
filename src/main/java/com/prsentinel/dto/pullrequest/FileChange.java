package com.prsentinel.dto.pullrequest;

/**
 * One changed file of a merge request, as returned by the GitLab API.
 *
 * @param oldPath    path before the change (same as newPath unless renamed)
 * @param newPath    path after the change
 * @param changeType added, modified or deleted
 * @param diff       unified diff for this file (starting at the first {@code @@} hunk header, like GitLab's API)
 */
public record FileChange(String oldPath, String newPath, FileChangeType changeType, String diff) {
}
