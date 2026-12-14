package com.prsentinel.client.llm;

import com.prsentinel.dto.llm.LlmRequest;
import com.prsentinel.dto.llm.LlmResponse;

/**
 * Access to a language model. The review workflow only depends on this interface; provider-specific details
 * (endpoints, request format, structured-output support) stay in the implementation.
 *
 * <p>Phase 3 provides {@link OllamaLlmClient} (local models). Another provider can be added as another
 * implementation selected with {@code pr-sentinel.review.provider}.
 */
public interface LlmClient {

    /**
     * Generates an answer.
     *
     * @throws LlmException when the model cannot be reached or returns an error
     */
    LlmResponse generate(LlmRequest request);

    /** Provider and model for display, e.g. {@code ollama/qwen2.5-coder:7b}. */
    String description();
}
