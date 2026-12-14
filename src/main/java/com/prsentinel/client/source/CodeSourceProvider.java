package com.prsentinel.client.source;

import com.prsentinel.dto.source.SourceFile;

import java.util.List;

/**
 * Read access to the Java source files of a repository, needed for code impact analysis.
 *
 * <p>The analysis needs more than the changed files: to find classes that depend on a changed class, every Java
 * file of the repository must be parsed. Phase 2 uses {@link MockCodeSourceProvider}. A real implementation
 * (GitLab repository API or a local checkout) can be added later without changes to the analysis.
 */
public interface CodeSourceProvider {

    /**
     * Returns all Java source files of a project at a branch or commit.
     *
     * @param projectId GitLab project id
     * @param ref       branch name or commit SHA; the analysis passes the merge request's source branch
     * @return the Java files ({@code .java}), empty if the project or ref is unknown
     */
    List<SourceFile> findJavaSources(long projectId, String ref);
}
