package com.prsentinel.client.source;

import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.dto.source.SourceFile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * In-memory {@link CodeSourceProvider} backed by a small synthetic repository on the classpath
 * ({@code src/main/resources/mock-repository/project-101/}). No network access.
 *
 * <p>The repository belongs to the mock GitLab project {@value MockGitLabClient#PROJECT_ID} and contains a
 * synthetic product catalog:
 * <pre>
 *  catalog.web.ProductController         uses ProductService
 *  catalog.product.ProductService        uses ProductRepository, Product   (changed by mock merge request !48)
 *  catalog.product.ProductRepository     interface
 *  catalog.product.InMemoryProductRepository implements ProductRepository
 *  catalog.product.ProductReportService  uses ProductRepository (not ProductService)
 *  catalog.product.Product               record
 *  catalog.category.CategoryService      unrelated to the above (changed by mock merge request !50)
 *  (test) catalog.product.ProductServiceTest
 * </pre>
 * Simplifications: every branch returns the same files (the state after merge request !48), and the files of the
 * Phase 1 sample merge requests (!42 to !47, package {@code com.example.inventory}) are not included, so their
 * analysis reports the sources as not available.
 *
 * <p>Active when {@code pr-sentinel.code-source.provider=mock} (the default, also used when the property is missing).
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.code-source.provider", havingValue = "mock", matchIfMissing = true)
public class MockCodeSourceProvider implements CodeSourceProvider {

    static final String REPOSITORY_ROOT = "mock-repository/project-" + MockGitLabClient.PROJECT_ID + "/";

    private final List<SourceFile> repository;

    public MockCodeSourceProvider() {
        this.repository = loadRepository();
    }

    @Override
    public List<SourceFile> findJavaSources(long projectId, String ref) {
        return projectId == MockGitLabClient.PROJECT_ID ? repository : List.of();
    }

    private static List<SourceFile> loadRepository() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:" + REPOSITORY_ROOT + "**/*.java");
            List<SourceFile> files = new ArrayList<>();
            for (Resource resource : resources) {
                files.add(new SourceFile(relativePath(resource), resource.getContentAsString(StandardCharsets.UTF_8)));
            }
            files.sort(Comparator.comparing(SourceFile::path));
            return List.copyOf(files);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load the mock repository from the classpath", e);
        }
    }

    /** Works for both directories (IDE, tests) and the packaged jar. */
    private static String relativePath(Resource resource) throws IOException {
        String url = resource.getURL().toString();
        return url.substring(url.lastIndexOf(REPOSITORY_ROOT) + REPOSITORY_ROOT.length());
    }
}
