package com.prsentinel.client.embedding;

import java.util.List;

/**
 * Turns text into embedding vectors for semantic code retrieval (Phase 3, RAG). Texts with a similar meaning get
 * vectors that point in a similar direction, even when they share no words.
 *
 * <p>Documents (code chunks to be indexed) and queries (e.g. acceptance criteria) are embedded separately because
 * some models, such as {@code nomic-embed-text}, expect a different task prefix for each.
 *
 * <p>Every returned vector is normalised to length 1, so the cosine similarity of two vectors is their dot product.
 */
public interface EmbeddingClient {

    /**
     * Embeds texts that will be stored in the index.
     *
     * @return one vector per text, in the same order
     * @throws EmbeddingException when the model cannot be reached or returns an unusable answer
     */
    List<float[]> embedDocuments(List<String> texts);

    /**
     * Embeds a search query.
     *
     * @throws EmbeddingException when the model cannot be reached or returns an unusable answer
     */
    float[] embedQuery(String text);

    /**
     * Provider and model, e.g. {@code ollama/nomic-embed-text}. Vectors of different models are not comparable, so
     * an index records this value and is rebuilt when it changes.
     */
    String description();
}
