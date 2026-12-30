package com.kk.pde.ds.rag.api;

import java.util.List;

/**
 * Stores chunk embeddings and answers nearest-neighbour queries.
 *
 * <p>Deliberately minimal so the initial in-memory, brute-force implementation
 * can later be swapped for a real vector database (e.g. pgvector) without
 * touching callers.</p>
 */
public interface VectorStore {

	/** Add a chunk and its embedding to the store. */
	void add(Chunk chunk, float[] embedding);

	/**
	 * Add several chunks and their embeddings as one batch. {@code chunks} and
	 * {@code embeddings} must be the same length and are paired by index. Adding a
	 * document's chunks in a single call keeps the store consistent (no half-ingested
	 * document is ever visible) and avoids the per-element copies a naive store pays.
	 *
	 * @throws IllegalArgumentException if a chunk has no vector. The store is then unchanged.
	 */
	void addAll(List<Chunk> chunks, List<float[]> embeddings);

	/**
	 * Replace all chunks of one document with new chunks, in one step: a concurrent
	 * {@link #search} sees either the old chunks or the new ones, never a missing document.
	 *
	 * @param documentKey the {@link Chunk#getDocumentKey()} of the document
	 * @param chunks      the new chunks. An empty list removes the document.
	 * @return the number of old chunks that went away
	 * @throws IllegalArgumentException if a chunk has no vector. The old chunks then stay.
	 */
	int replaceSource(String documentKey, List<Chunk> chunks, List<float[]> embeddings);

	/**
	 * Return the {@code topK} chunks most similar to the query embedding. The search can compare only vectors
	 * of the same length, so the result also has the number of the chunks that it left out.
	 */
	SearchResult search(float[] queryEmbedding, int topK);

	/** Number of chunks currently stored. */
	int size();

	/** Remove everything. */
	void clear();
}
