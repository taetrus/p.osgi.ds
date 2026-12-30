package com.kk.pde.ds.rag.api;

import java.util.List;

/**
 * Turns text into dense vectors via an OpenAI-compatible {@code /v1/embeddings}
 * endpoint.
 *
 * <p>Distinguishes queries from passages because asymmetric retrieval models
 * (e.g. the E5 family) were trained with role prefixes ("query:" / "passage:")
 * and degrade noticeably if the wrong role — or none — is used.</p>
 */
public interface EmbeddingClient {

	/**
	 * Embed a search query (applies the configured query role prefix).
	 *
	 * @return the embedding vector, never null
	 * @throws EmbeddingException if the request failed
	 */
	float[] embedQuery(String query) throws EmbeddingException;

	/**
	 * Embed document passages for storage (applies the passage role prefix).
	 * Returns one vector per input, in the same order. An empty list sends no request.
	 *
	 * @throws EmbeddingException if a request failed. There is no partial result.
	 */
	List<float[]> embedPassages(List<String> passages) throws EmbeddingException;
}
