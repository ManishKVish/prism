package com.prism.gateway.core;

/**
 * Turns a prompt into a vector of numbers for the response cache.
 *
 * <p>Two sources exist behind this interface: the built-in word matcher
 * ({@link LexicalEmbedding}, which needs no network) and a real embedding model
 * ({@link OpenAiEmbeddingSource}). A cache row records which source made its
 * vector, so a 1536-number vector is never compared with a 512-number one.
 */
public interface EmbeddingSource {

    /** Stable id stored with each cache row, for example {@code openai/text-embedding-3-small}. */
    String modelId();

    /** True when the source is switched on and has a key. */
    boolean available();

    /**
     * The vector for one prompt. Throws when the provider fails, so the caller
     * can fall back to the word matcher for this request.
     */
    float[] embed(String text);
}
