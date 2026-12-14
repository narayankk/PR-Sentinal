package com.prsentinel.dto.source;

/**
 * One source file of a repository, as returned by a {@link com.prsentinel.client.source.CodeSourceProvider}.
 *
 * @param path    path relative to the repository root, e.g. {@code src/main/java/com/example/Foo.java}
 *                (same format as the paths of merge request changes)
 * @param content file content
 */
public record SourceFile(String path, String content) {
}
