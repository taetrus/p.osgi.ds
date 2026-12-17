package com.kk.pde.ds.rag.api;

/**
 * An immutable slice of a source document, the unit that gets embedded, stored
 * and retrieved. Carries enough source metadata to cite the originating
 * document in an answer.
 */
public final class Chunk {

	private final String id;
	private final String text;
	private final String source;
	private final int ordinal;
	private final String location;
	private final String documentKey;

	/**
	 * @param id       globally-unique chunk id (e.g. "report.pdf#3")
	 * @param text     the chunk text
	 * @param source   originating document name (filename)
	 * @param ordinal  0-based index of this chunk within its document
	 * @param location human-readable location for citation (e.g. "chunk 4")
	 */
	public Chunk(String id, String text, String source, int ordinal, String location) {
		this.id = id;
		this.text = text;
		this.source = source;
		this.ordinal = ordinal;
		this.location = location;
		this.documentKey = source;
	}

	public Chunk(String id, String text, String source, int ordinal, String location, String documentKey) {
		this.id = id;
		this.text = text;
		this.source = source;
		this.ordinal = ordinal;
		this.location = location;
		this.documentKey = documentKey;
	}

	/**
	 * The identity of the document: the real absolute path for an ingested file. Two files
	 * with the same {@link #getSource() source label} in different folders have different keys.
	 * The 5-argument constructor uses the source as the key.
	 */
	public String getDocumentKey() {
		return documentKey;
	}

	public String getId() {
		return id;
	}

	public String getText() {
		return text;
	}

	public String getSource() {
		return source;
	}

	public int getOrdinal() {
		return ordinal;
	}

	public String getLocation() {
		return location;
	}

	/** A short "source (location)" label for citing this chunk in an answer. */
	public String getCitation() {
		return source + " (" + location + ")";
	}

	@Override
	public String toString() {
		return "Chunk[" + id + "]";
	}
}
