package com.kk.pde.ds.rag.api;

import java.util.List;

/**
 * Orchestrates the ingestion pipeline (parse &rarr; chunk &rarr; embed &rarr;
 * store) and answers retrieval queries against what has been ingested.
 */
public interface DocumentIngestionService {

	/**
	 * Ingest a single file or, if a directory, every supported document found
	 * underneath it (recursively).
	 *
	 * <p>A file is stored completely or not at all. The ingest stops at the first failure of the
	 * model endpoint and keeps the files that it stored. If the endpoint only refuses the text of
	 * one file (see {@link EmbeddingException#isInputRejected()}), it continues with the next file.</p>
	 *
	 * @param path filesystem path to a file or folder
	 * @return a summary of what was ingested
	 */
	IngestResult ingestPath(String path);

	/**
	 * Embed the query and return the {@code topK} most relevant stored chunks.
	 *
	 * @return the chunks. An empty list means that the store has no match.
	 * @throws EmbeddingException if the embedding request failed, so that nothing was searched
	 */
	List<ScoredChunk> search(String query, int topK) throws EmbeddingException;

	/** Number of chunks currently retrievable. */
	int chunkCount();
}
