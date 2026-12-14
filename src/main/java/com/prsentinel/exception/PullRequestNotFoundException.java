package com.prsentinel.exception;

/** Thrown when GitLab has no merge request for the given project and IID. Mapped to HTTP 404. */
public class PullRequestNotFoundException extends RuntimeException {

    public PullRequestNotFoundException(long projectId, long iid) {
        super("Merge request !" + iid + " was not found in GitLab project " + projectId + ".");
    }
}
