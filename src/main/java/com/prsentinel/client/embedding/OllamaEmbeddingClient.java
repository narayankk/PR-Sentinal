package com.prsentinel.client.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link EmbeddingClient} for a local <a href="https://ollama.com">Ollama</a> server ({@code POST /api/embed}).
 *
 * <p>Texts are sent in batches of {@code batch-size}. Each text gets the configured task prefix
 * ({@code search_document:} for indexed chunks, {@code search_query:} for queries), as {@code nomic-embed-text}
 * expects. Ollama shortens texts longer than the context window ({@code truncate: true}); the chunker keeps chunks
 * well below that limit. The returned vectors are checked (one per text, same dimension, finite, not zero) and
 * normalised to length 1.
 *
 * <p>Active when {@code pr-sentinel.retrieval.embedding.provider=ollama} (the default). No API key is needed.
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.retrieval.embedding.provider", havingValue = "ollama", matchIfMissing = true)
public class OllamaEmbeddingClient implements EmbeddingClient {

    private static final int MAX_ERROR_BODY = 300;

    /**
     * Settings of the client.
     *
     * @param baseUrl        Ollama server, e.g. {@code http://localhost:11434}
     * @param model          embedding model, e.g. {@code nomic-embed-text}
     * @param timeoutSeconds read timeout of one batch request
     * @param batchSize      texts per request
     * @param contextWindow  tokens per text that the model reads ({@code num_ctx}); longer texts are shortened
     * @param documentPrefix task prefix for indexed texts, empty for none
     * @param queryPrefix    task prefix for queries, empty for none
     */
    public record Settings(String baseUrl, String model, int timeoutSeconds, int batchSize, int contextWindow,
                           String documentPrefix, String queryPrefix) {

        public Settings {
            Objects.requireNonNull(baseUrl, "baseUrl");
            Objects.requireNonNull(model, "model");
            if (batchSize < 1) {
                throw new IllegalArgumentException("pr-sentinel.retrieval.embedding.ollama.batch-size must be at least 1");
            }
            documentPrefix = documentPrefix == null ? "" : documentPrefix.strip();
            queryPrefix = queryPrefix == null ? "" : queryPrefix.strip();
        }

        /** Defaults for {@code nomic-embed-text}. */
        public static Settings nomic(String baseUrl) {
            return new Settings(baseUrl, "nomic-embed-text", 120, 32, 8192, "search_document:", "search_query:");
        }
    }

    private final RestClient restClient;
    private final Settings settings;

    @Autowired
    public OllamaEmbeddingClient(
            RestClient.Builder builder,
            @Value("${pr-sentinel.retrieval.embedding.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${pr-sentinel.retrieval.embedding.ollama.model:nomic-embed-text}") String model,
            @Value("${pr-sentinel.retrieval.embedding.ollama.timeout-seconds:120}") int timeoutSeconds,
            @Value("${pr-sentinel.retrieval.embedding.ollama.batch-size:32}") int batchSize,
            @Value("${pr-sentinel.retrieval.embedding.ollama.context-window:8192}") int contextWindow,
            @Value("${pr-sentinel.retrieval.embedding.ollama.document-prefix:search_document:}") String documentPrefix,
            @Value("${pr-sentinel.retrieval.embedding.ollama.query-prefix:search_query:}") String queryPrefix) {
        this(builder, new Settings(baseUrl, model, timeoutSeconds, batchSize, contextWindow, documentPrefix, queryPrefix));
    }

    public OllamaEmbeddingClient(RestClient.Builder builder, Settings settings) {
        this(builder.baseUrl(settings.baseUrl()).requestFactory(requestFactory(settings.timeoutSeconds())).build(),
                settings);
    }

    /** For tests: a prepared RestClient (e.g. bound to a mock server). */
    OllamaEmbeddingClient(RestClient restClient, Settings settings) {
        this.restClient = restClient;
        this.settings = settings;
    }

    @Override
    public List<float[]> embedDocuments(List<String> texts) {
        Objects.requireNonNull(texts, "texts");
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += settings.batchSize()) {
            List<String> batch = texts.subList(start, Math.min(start + settings.batchSize(), texts.size()));
            vectors.addAll(embed(batch.stream().map(text -> prefixed(settings.documentPrefix(), text)).toList()));
        }
        checkSameDimension(vectors);
        return vectors;
    }

    @Override
    public float[] embedQuery(String text) {
        return embed(List.of(prefixed(settings.queryPrefix(), text))).get(0);
    }

    @Override
    public String description() {
        return "ollama/" + settings.model();
    }

    Settings settings() {
        return settings;
    }

    // ------------------------------------------------------------------ request

    private List<float[]> embed(List<String> inputs) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("input", inputs);
        body.put("truncate", true);
        body.put("options", Map.of("num_ctx", settings.contextWindow()));

        JsonNode response;
        try {
            response = restClient.post()
                    .uri("/api/embed")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (ResourceAccessException e) {
            if (isReadTimeout(e)) {
                throw new EmbeddingException("Ollama did not return embeddings for " + inputs.size() + " texts within "
                        + settings.timeoutSeconds() + " seconds (pr-sentinel.retrieval.embedding.ollama.timeout-seconds). "
                        + "Raise the timeout or lower batch-size.", e);
            }
            throw new EmbeddingException("Cannot reach Ollama at " + settings.baseUrl() + " for embeddings ("
                    + e.getMostSpecificCause().getMessage() + "). Start Ollama, or turn retrieval off.", e);
        } catch (RestClientResponseException e) {
            String hint = e.getStatusCode().value() == 404 ? " Pull the model first: ollama pull " + settings.model() : "";
            throw new EmbeddingException("Ollama returned HTTP " + e.getStatusCode().value() + " for embeddings: "
                    + truncate(e.getResponseBodyAsString()) + "." + hint, e);
        }
        return readVectors(response, inputs.size());
    }

    private List<float[]> readVectors(JsonNode response, int expected) {
        JsonNode embeddings = response == null ? null : response.get("embeddings");
        if (embeddings == null || !embeddings.isArray()) {
            throw new EmbeddingException("Ollama's answer contains no embeddings.");
        }
        if (embeddings.size() != expected) {
            throw new EmbeddingException("Ollama returned " + embeddings.size() + " embeddings for " + expected + " texts.");
        }
        List<float[]> vectors = new ArrayList<>(expected);
        for (JsonNode embedding : embeddings) {
            if (!embedding.isArray() || embedding.isEmpty()) {
                throw new EmbeddingException("Ollama returned an empty embedding.");
            }
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) embedding.get(i).asDouble(Double.NaN);
            }
            vectors.add(normalise(vector));
        }
        checkSameDimension(vectors);
        return vectors;
    }

    // ------------------------------------------------------------------ helpers

    /** Scales the vector to length 1, so that cosine similarity equals the dot product. */
    static float[] normalise(float[] vector) {
        double sumOfSquares = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                throw new EmbeddingException("Ollama returned an embedding with an invalid number.");
            }
            sumOfSquares += (double) value * value;
        }
        if (sumOfSquares == 0) {
            throw new EmbeddingException("Ollama returned an all-zero embedding.");
        }
        double length = Math.sqrt(sumOfSquares);
        float[] unit = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            unit[i] = (float) (vector[i] / length);
        }
        return unit;
    }

    private static void checkSameDimension(List<float[]> vectors) {
        for (float[] vector : vectors) {
            if (vector.length != vectors.get(0).length) {
                throw new EmbeddingException("Ollama returned embeddings of different dimensions ("
                        + vectors.get(0).length + " and " + vector.length + ").");
            }
        }
    }

    private static String prefixed(String prefix, String text) {
        Objects.requireNonNull(text, "text");
        return prefix.isEmpty() ? text : prefix + " " + text;
    }

    private static JdkClientHttpRequestFactory requestFactory(int timeoutSeconds) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return factory;
    }

    /** A read timeout (the model is still working) rather than a connection problem; see OllamaLlmClient. */
    private static boolean isReadTimeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException) {
                return false;
            }
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static String truncate(String text) {
        return text.length() <= MAX_ERROR_BODY ? text : text.substring(0, MAX_ERROR_BODY) + "...";
    }
}
