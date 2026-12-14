package com.prsentinel.client.embedding;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Checks the real embedding model on a small example: the DEMO-1005 acceptance criteria are compared with three
 * methods (sorting, a case-insensitive duplicate check, unrelated HTTP code). Skipped unless explicitly enabled:
 *
 * <pre>
 * .\mvnw.cmd test "-Dtest=LiveOllamaEmbeddingTest" "-Dpr-sentinel.embedding.live=true"
 * </pre>
 *
 * Optional: {@code -Dpr-sentinel.embedding.ollama-url=...} (default {@code http://localhost:11434}).
 *
 * <p>Observed with {@code nomic-embed-text} (2026-12-11): the ordering criterion clearly prefers the sorting code
 * (0.767 vs 0.675 / 0.528), but the duplicate criterion only barely prefers the duplicate check over the sorting code
 * (0.661 vs 0.653). Raw method bodies are a weak match for English requirements, which is why the retrieval adds
 * context to chunks and combines vector search with BM25 and the dependency graph. The test therefore only requires
 * that the unrelated code ranks last for the duplicate criterion.
 */
@EnabledIfSystemProperty(named = "pr-sentinel.embedding.live", matches = "true")
class LiveOllamaEmbeddingTest {

    private static final List<String> CODE = List.of(
            """
            public List<Category> listCategories() {
                List<Category> result = new ArrayList<>(categories);
                result.sort(Comparator.comparing(Category::name));
                return result;
            }""",
            """
            public void addCategory(String name) {
                boolean exists = categories.stream().anyMatch(c -> c.name().equalsIgnoreCase(name));
                if (exists) throw new IllegalArgumentException("Category already exists: " + name);
                categories.add(new Category(name));
            }""",
            """
            private static JdkClientHttpRequestFactory requestFactory(int timeoutSeconds) {
                JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newHttpClient());
                factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
                return factory;
            }""");

    private final EmbeddingClient client = new OllamaEmbeddingClient(RestClient.builder(),
            OllamaEmbeddingClient.Settings.nomic(System.getProperty("pr-sentinel.embedding.ollama-url",
                    "http://localhost:11434")));

    @Test
    void queriesAreClosestToTheCodeThatImplementsThem() {
        List<float[]> code = client.embedDocuments(CODE);
        float[] ordering = client.embedQuery("Categories are always listed in alphabetical order.");
        float[] duplicates = client.embedQuery("Duplicate category names are rejected, regardless of upper or lower case.");

        System.out.printf("ordering   -> sort %.3f, duplicates %.3f, http %.3f%n",
                dot(ordering, code.get(0)), dot(ordering, code.get(1)), dot(ordering, code.get(2)));
        System.out.printf("duplicates -> sort %.3f, duplicates %.3f, http %.3f%n",
                dot(duplicates, code.get(0)), dot(duplicates, code.get(1)), dot(duplicates, code.get(2)));

        assertThat(code).allSatisfy(vector -> assertThat(dot(vector, vector)).isCloseTo(1.0, within(1e-4)));
        assertThat(bestMatch(ordering, code)).isEqualTo(0);
        assertThat(dot(duplicates, code.get(2))).isLessThan(dot(duplicates, code.get(0)))
                .isLessThan(dot(duplicates, code.get(1)));
    }

    private static int bestMatch(float[] query, List<float[]> documents) {
        int best = 0;
        for (int i = 1; i < documents.size(); i++) {
            if (dot(query, documents.get(i)) > dot(query, documents.get(best))) {
                best = i;
            }
        }
        return best;
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += (double) a[i] * b[i];
        }
        return sum;
    }
}
