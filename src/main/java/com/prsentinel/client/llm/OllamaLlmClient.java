package com.prsentinel.client.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.prsentinel.dto.llm.LlmRequest;
import com.prsentinel.dto.llm.LlmResponse;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link LlmClient} for a local <a href="https://ollama.com">Ollama</a> server (native {@code /api/chat} API).
 *
 * <p>Uses Ollama's structured outputs: the response JSON schema is passed as {@code format}, so the model can only
 * produce JSON of that shape. Temperature 0 keeps answers as repeatable as the model allows. No API key is needed.
 *
 * <p>Active when {@code pr-sentinel.review.provider=ollama} (the default, also used when the property is missing).
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.review.provider", havingValue = "ollama", matchIfMissing = true)
public class OllamaLlmClient implements LlmClient {

    private static final int MAX_ERROR_BODY = 300;
    static final int DEFAULT_MAX_OUTPUT_TOKENS = 3072;
    private static final int DEFAULT_TIMEOUT_SECONDS = 600;

    private final RestClient restClient;
    private final String baseUrl;
    private final String model;
    private final int contextWindow;
    private final int maxOutputTokens;
    private final int timeoutSeconds;

    @Autowired
    public OllamaLlmClient(RestClient.Builder builder,
                           @Value("${pr-sentinel.review.ollama.base-url:http://localhost:11434}") String baseUrl,
                           @Value("${pr-sentinel.review.ollama.model:qwen2.5-coder:7b}") String model,
                           @Value("${pr-sentinel.review.ollama.timeout-seconds:600}") int timeoutSeconds,
                           @Value("${pr-sentinel.review.ollama.context-window:16384}") int contextWindow,
                           @Value("${pr-sentinel.review.ollama.max-output-tokens:3072}") int maxOutputTokens) {
        this(builder.baseUrl(baseUrl).requestFactory(requestFactory(timeoutSeconds)).build(),
                baseUrl, model, contextWindow, maxOutputTokens, timeoutSeconds);
    }

    public OllamaLlmClient(RestClient.Builder builder, String baseUrl, String model, int timeoutSeconds,
                           int contextWindow) {
        this(builder, baseUrl, model, timeoutSeconds, contextWindow, DEFAULT_MAX_OUTPUT_TOKENS);
    }

    /** For tests: a prepared RestClient (e.g. bound to a mock server). */
    OllamaLlmClient(RestClient restClient, String baseUrl, String model, int contextWindow) {
        this(restClient, baseUrl, model, contextWindow, DEFAULT_MAX_OUTPUT_TOKENS, DEFAULT_TIMEOUT_SECONDS);
    }

    OllamaLlmClient(RestClient restClient, String baseUrl, String model, int contextWindow, int maxOutputTokens,
                    int timeoutSeconds) {
        this.restClient = restClient;
        this.baseUrl = baseUrl;
        this.model = model;
        this.contextWindow = contextWindow;
        this.maxOutputTokens = maxOutputTokens;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public LlmResponse generate(LlmRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("messages", List.of(
                Map.of("role", "system", "content", request.systemPrompt()),
                Map.of("role", "user", "content", request.userPrompt())));
        if (request.responseSchema() != null) {
            body.put("format", request.responseSchema());
        }
        // num_predict caps the answer: a small model can otherwise keep generating (or repeat itself) for hours.
        body.put("options", Map.of("temperature", 0, "num_ctx", contextWindow, "num_predict", maxOutputTokens));

        JsonNode response;
        try {
            response = restClient.post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (ResourceAccessException e) {
            if (isReadTimeout(e)) {
                throw new LlmException("Ollama did not finish the review within " + timeoutSeconds + " seconds "
                        + "(pr-sentinel.review.ollama.timeout-seconds). The model is too slow on this machine for "
                        + "this amount of material: raise the timeout, or use a smaller or faster model.", e);
            }
            throw new LlmException("Cannot reach Ollama at " + baseUrl + " (" + e.getMostSpecificCause().getMessage()
                    + "). Start Ollama, or set pr-sentinel.review.provider=disabled.", e);
        } catch (RestClientResponseException e) {
            String hint = e.getStatusCode().value() == 404 ? " Pull the model first: ollama pull " + model : "";
            throw new LlmException("Ollama returned HTTP " + e.getStatusCode().value() + ": "
                    + truncate(e.getResponseBodyAsString()) + "." + hint, e);
        }

        String content = response == null ? null : response.path("message").path("content").asText(null);
        if (content == null || content.isBlank()) {
            throw new LlmException("Ollama returned an empty answer.");
        }
        if ("length".equals(response.path("done_reason").asText())) {
            throw new LlmException("The model's answer was cut off after " + maxOutputTokens + " tokens "
                    + "(pr-sentinel.review.ollama.max-output-tokens), so it is incomplete. A normal review needs far "
                    + "fewer tokens; the model probably repeated itself. Try again or use a different model.");
        }
        return new LlmResponse(content, response.path("model").asText(model),
                intOrNull(response, "prompt_eval_count"), intOrNull(response, "eval_count"));
    }

    @Override
    public String description() {
        return "ollama/" + model;
    }

    private static JdkClientHttpRequestFactory requestFactory(int timeoutSeconds) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return factory;
    }

    /**
     * A read timeout (the model is still working) rather than a connection problem. Spring's JDK client reports it
     * as an {@link HttpTimeoutException} ("Request cancelled"); a failed connection attempt is an
     * {@link HttpConnectTimeoutException} or another I/O error.
     */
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

    private static Integer intOrNull(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asInt() : null;
    }

    private static String truncate(String text) {
        return text.length() <= MAX_ERROR_BODY ? text : text.substring(0, MAX_ERROR_BODY) + "...";
    }
}
