package com.kk.pde.ds.rag.api;

/** Summary of an ingestion run, suitable for reporting back to a caller/LLM. */
public final class IngestResult {

	private final int filesIngested;
	private final int filesFailed;
	private final int chunksAdded;
	private final String detail;
	private final boolean notStarted;

	public IngestResult(int filesIngested, int filesFailed, int chunksAdded, String detail) {
		this(filesIngested, filesFailed, chunksAdded, detail, false);
	}

	private IngestResult(int filesIngested, int filesFailed, int chunksAdded, String detail, boolean notStarted) {
		this.filesIngested = filesIngested;
		this.filesFailed = filesFailed;
		this.chunksAdded = chunksAdded;
		this.detail = detail;
		this.notStarted = notStarted;
	}

	/** The ingest could not start, for example because the path does not exist. */
	public static IngestResult notStarted(String cause) {
		return new IngestResult(0, 0, 0, cause, true);
	}

	/**
	 * True if the ingest could not start, or if each file failed. An ingest in which only some
	 * files failed is not a failure.
	 */
	public boolean isFailure() {
		return notStarted || (filesIngested == 0 && filesFailed > 0);
	}

	public int getFilesIngested() {
		return filesIngested;
	}

	public int getFilesFailed() {
		return filesFailed;
	}

	public int getChunksAdded() {
		return chunksAdded;
	}

	/** Human-readable, possibly multi-line breakdown (per-file notes, errors). */
	public String getDetail() {
		return detail;
	}

	@Override
	public String toString() {
		return "Ingested " + filesIngested + " file(s), " + filesFailed
			+ " failed, " + chunksAdded + " chunk(s) added.";
	}
}
