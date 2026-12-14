package com.prsentinel.client.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.prsentinel.client.gitlab.GitLabApi;
import com.prsentinel.client.gitlab.GitLabApiException;
import com.prsentinel.dto.source.SourceFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@link CodeSourceProvider} that reads the Java files of a GitLab repository at a branch or commit, read-only:
 * <ol>
 *   <li>{@code GET /projects/:id/repository/tree?ref=..&recursive=true} (all pages): the file list</li>
 *   <li>{@code GET /projects/:id/repository/files/:path/raw?ref=..} for every {@code .java} file</li>
 * </ol>
 * The analysis passes the merge request's head commit SHA, so analysis and review see exactly the reviewed commit.
 * Results for a commit SHA are cached (a commit never changes), so the AI review reuses the files the analysis
 * loaded instead of downloading them again. More than {@code max-source-files} Java files are refused with an error
 * (the analysis then reports {@code FAILED}): one request per file does not suit large repositories.
 *
 * <p>Active when {@code pr-sentinel.code-source.provider=gitlab}; uses the same {@code pr-sentinel.gitlab.*}
 * settings as {@link com.prsentinel.client.gitlab.GitLabRestClient}.
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.code-source.provider", havingValue = "gitlab")
public class GitLabCodeSourceProvider implements CodeSourceProvider {

    private static final Logger log = LoggerFactory.getLogger(GitLabCodeSourceProvider.class);
    private static final ParameterizedTypeReference<List<TreeEntry>> TREE = new ParameterizedTypeReference<>() { };
    private static final Pattern COMMIT_SHA = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");
    private static final int CACHED_COMMITS = 4;

    private final GitLabApi api;
    private final int maxSourceFiles;
    private final Map<String, List<SourceFile>> cacheByCommit = Collections.synchronizedMap(
            new LinkedHashMap<>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<SourceFile>> eldest) {
                    return size() > CACHED_COMMITS;
                }
            });

    @Autowired
    public GitLabCodeSourceProvider(RestClient.Builder builder,
                                    @Value("${pr-sentinel.gitlab.base-url:}") String baseUrl,
                                    @Value("${pr-sentinel.gitlab.token:}") String token,
                                    @Value("${pr-sentinel.gitlab.timeout-seconds:30}") int timeoutSeconds,
                                    @Value("${pr-sentinel.gitlab.max-source-files:500}") int maxSourceFiles) {
        this(new GitLabApi(GitLabApi.configure(builder, baseUrl, token, timeoutSeconds).build(), baseUrl),
                maxSourceFiles);
    }

    /** For tests: an API helper bound to a mock server. */
    GitLabCodeSourceProvider(GitLabApi api, int maxSourceFiles) {
        this.api = api;
        this.maxSourceFiles = maxSourceFiles;
    }

    @Override
    public List<SourceFile> findJavaSources(long projectId, String ref) {
        String cacheKey = projectId + "@" + ref;
        boolean immutable = ref != null && COMMIT_SHA.matcher(ref).matches();
        if (immutable) {
            List<SourceFile> cached = cacheByCommit.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }

        List<TreeEntry> tree;
        try {
            tree = api.pages(TREE, "/projects/{projectId}/repository/tree?ref={ref}&recursive=true", projectId, ref);
        } catch (GitLabApiException e) {
            if (e.reason() == GitLabApiException.Reason.NOT_FOUND) {
                return List.of(); // unknown project or ref, as the interface specifies
            }
            throw e;
        }
        List<String> javaPaths = tree.stream()
                .filter(entry -> "blob".equals(entry.type()) && entry.path() != null && entry.path().endsWith(".java"))
                .map(TreeEntry::path)
                .sorted()
                .toList();
        if (javaPaths.size() > maxSourceFiles) {
            throw new IllegalStateException("The repository has " + javaPaths.size() + " Java files, more than the "
                    + "configured limit of " + maxSourceFiles + " (pr-sentinel.gitlab.max-source-files).");
        }

        List<SourceFile> files = javaPaths.stream()
                .map(path -> new SourceFile(path,
                        api.text("/projects/{projectId}/repository/files/{path}/raw?ref={ref}", projectId, path, ref)))
                .toList();
        log.info("Loaded {} Java files of GitLab project {} at {}", files.size(), projectId, ref);
        if (immutable) {
            cacheByCommit.put(cacheKey, files);
        }
        return files;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TreeEntry(String path, String type) {
    }
}
