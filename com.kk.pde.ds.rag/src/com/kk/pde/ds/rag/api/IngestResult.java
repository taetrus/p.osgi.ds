package com.kk.pde.ds.rag.api;

/** Summary of an ingestion run, suitable for reporting back to a caller/LLM. */
public final class IngestResult {

	private final int filesIngested;
	private final int filesFailed;
	private final int filesWithoutText;
	private final int filesNotProcessed;
	private final int chunksAdded;
	private final String detail;
	private final boolean notStarted;

	public IngestResult(int filesIngested, int filesFailed, int filesWithoutText, int filesNotProcessed,
			int chunksAdded, String detail) {
		this(filesIngested, filesFailed, filesWithoutText, filesNotProcessed, chunksAdded, detail, false);
	}

	private IngestResult(int filesIngested, int filesFailed, int filesWithoutText, int filesNotProcessed,
			int chunksAdded, String detail, boolean notStarted) {
		this.filesIngested = filesIngested;
		this.filesFailed = filesFailed;
		this.filesWithoutText = filesWithoutText;
		this.filesNotProcessed = filesNotProcessed;
		this.chunksAdded = chunksAdded;
		this.detail = detail;
		this.notStarted = notStarted;
	}

	/** The ingest could not start, for example because the path does not exist or is not readable. */
	public static IngestResult notStarted(String cause) {
		return new IngestResult(0, 0, 0, 0, 0, cause, true);
	}

	/**
	 * True if the ingest could not start, or if a file failed and no file was stored. An ingest that
	 * stored some files is not a failure, also if the model endpoint stopped it.
	 */
	public boolean isFailure() {
		return notStarted || (filesIngested == 0 && filesFailed > 0);
	}

	/** Files whose text is in the store. */
	public int getFilesIngested() {
		return filesIngested;
	}

	/** Files that failed, and the files and folders that the ingest could not read. */
	public int getFilesFailed() {
		return filesFailed;
	}

	/** Files with no text, for example empty files. They did not fail, but there is nothing to store. */
	public int getFilesWithoutText() {
		return filesWithoutText;
	}

	/** Files that the ingest did not try, because the model endpoint failed before them or the ingest was interrupted. */
	public int getFilesNotProcessed() {
		return filesNotProcessed;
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
			+ " failed, " + (filesWithoutText > 0 ? filesWithoutText + " with no text, " : "")
			+ (filesNotProcessed > 0 ? filesNotProcessed + " not processed, " : "")
			+ chunksAdded + " chunk(s) added.";
	}
}
