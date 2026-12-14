package com.prsentinel.dto.llm;

/**
 * Answer of a language model.
 *
 * @param content      generated text (JSON when a response schema was requested)
 * @param model        model that produced the answer, e.g. {@code qwen2.5-coder:7b}
 * @param promptTokens tokens read, if reported by the provider
 * @param outputTokens tokens generated, if reported by the provider
 */
public record LlmResponse(String content, String model, Integer promptTokens, Integer outputTokens) {
}
