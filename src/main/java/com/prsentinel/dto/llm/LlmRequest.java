package com.prsentinel.dto.llm;

import java.util.Map;

/**
 * One request to a language model.
 *
 * @param systemPrompt   instructions (role, rules, output format)
 * @param userPrompt     the material to work on
 * @param responseSchema JSON schema the answer must follow; implementations pass it to the model when the
 *                       provider supports schema-constrained output, otherwise the prompt alone describes it
 */
public record LlmRequest(String systemPrompt, String userPrompt, Map<String, Object> responseSchema) {
}
