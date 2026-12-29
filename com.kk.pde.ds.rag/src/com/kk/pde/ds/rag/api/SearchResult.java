package com.kk.pde.ds.rag.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What a search in the {@link VectorStore} gives: the best chunks, and the number of chunks that it left out. */
public final class SearchResult {

	private final List<ScoredChunk> hits;
	private final int chunksLeftOut;

	public SearchResult(List<ScoredChunk> hits, int chunksLeftOut) {
		this.hits = Collections.unmodifiableList(new ArrayList<ScoredChunk>(hits));
		this.chunksLeftOut = chunksLeftOut;
	}

	/** The best chunks, highest score first. An empty list means that the search found nothing. */
	public List<ScoredChunk> getHits() {
		return hits;
	}

	/**
	 * Stored chunks that the search could not compare with the query, because their vectors have a different
	 * length. They come from a different embedding model. Their documents must be ingested again.
	 */
	public int getChunksLeftOut() {
		return chunksLeftOut;
	}
}
