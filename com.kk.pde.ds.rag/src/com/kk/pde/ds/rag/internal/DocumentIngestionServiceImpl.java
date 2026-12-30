package com.kk.pde.ds.rag.internal;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.rag.api.Chunk;
import com.kk.pde.ds.rag.api.DocumentIngestionService;
import com.kk.pde.ds.rag.api.DocumentParser;
import com.kk.pde.ds.rag.api.EmbeddingClient;
import com.kk.pde.ds.rag.api.EmbeddingException;
import com.kk.pde.ds.rag.api.IngestResult;
import com.kk.pde.ds.rag.api.ScoredChunk;
import com.kk.pde.ds.rag.api.SearchResult;
import com.kk.pde.ds.rag.api.TextChunker;
import com.kk.pde.ds.rag.api.VectorStore;

/**
 * Orchestrates parse &rarr; chunk &rarr; embed &rarr; store, and serves retrieval
 * queries. Collaborators are injected as OSGi services so any one of them
 * (parser, chunker, embedding backend, vector store) can be swapped independently.
 *
 * <p>If {@code -Drag.docs.dir} is set, its contents are ingested at activation on
 * a background daemon thread — embedding calls are network I/O and must not block
 * the OSGi framework's startup.</p>
 */
@Component(service = DocumentIngestionService.class)
public class DocumentIngestionServiceImpl implements DocumentIngestionService {

	private static final Logger LOG = LoggerFactory.getLogger(DocumentIngestionServiceImpl.class);

	private DocumentParser parser;
	private TextChunker chunker;
	private EmbeddingClient embeddingClient;
	private VectorStore vectorStore;
	/** The -Drag.docs.dir ingest thread, or null. {@link #deactivate()} interrupts it. */
	private volatile Thread startupIngest;

	@Reference
	public void setParser(DocumentParser parser) {
		this.parser = parser;
	}

	@Reference
	public void setChunker(TextChunker chunker) {
		this.chunker = chunker;
	}

	@Reference
	public void setEmbeddingClient(EmbeddingClient embeddingClient) {
		this.embeddingClient = embeddingClient;
	}

	@Reference
	public void setVectorStore(VectorStore vectorStore) {
		this.vectorStore = vectorStore;
	}

	@Activate
	public void activate() {
		LOG.info("DocumentIngestionService activated");
		final String docsDir = System.getProperty("rag.docs.dir", "");
		if (!docsDir.isEmpty()) {
			Thread t = new Thread(new Runnable() {
				@Override
				public void run() {
					LOG.info("Auto-ingesting documents from {}", docsDir);
					IngestResult result = ingestPath(docsDir);
					if (result.isFailure() || result.getFilesNotProcessed() > 0) {
						// No caller gets this result, so the log must also name the files.
						LOG.warn("Auto-ingest did not complete: {}\n{}", result, result.getDetail());
					} else {
						LOG.info("Auto-ingest complete: {}", result);
					}
				}
			}, "rag-startup-ingest");
			t.setDaemon(true);
			startupIngest = t;
			t.start();
		}
	}

	/**
	 * Stop the startup ingest when the bundle stops. The thread finishes the current file and
	 * then stops (see the check in {@link #ingestPath}). Without this, it kept on parsing and
	 * calling the embeddings API for a component that SCR had already disposed.
	 */
	@Deactivate
	public void deactivate() {
		Thread t = startupIngest;
		startupIngest = null;
		if (t != null) {
			t.interrupt();
		}
	}

	@Override
	public IngestResult ingestPath(String path) {
		if (path == null || path.trim().isEmpty()) {
			return IngestResult.notStarted("No path provided.");
		}
		Path root = Paths.get(path.trim());
		// Not !exists(root): that is also true for a path that the product cannot access.
		if (Files.notExists(root)) {
			return IngestResult.notStarted("Path does not exist: " + root);
		}

		List<Path> files = new ArrayList<Path>();
		Map<Path, IOException> unreadable = new TreeMap<Path, IOException>();
		try {
			collectFiles(root, files, unreadable);
		} catch (IOException e) {
			return IngestResult.notStarted("Cannot read " + root + ": " + causeOf(e));
		}
		if (files.isEmpty() && unreadable.isEmpty()) {
			return new IngestResult(0, 0, 0, 0, 0, "No supported documents found under " + root);
		}

		int ingested = 0;
		int failed = unreadable.size();
		int withoutText = 0;
		int chunksAdded = 0;
		StringBuilder detail = new StringBuilder();
		for (Map.Entry<Path, IOException> entry : unreadable.entrySet()) {
			detail.append("  ! ").append(sourceOf(entry.getKey(), root)).append(" -> ")
				.append(causeOf(entry.getValue())).append('\n');
		}
		Deque<Path> notProcessed = new ArrayDeque<Path>(files);
		String stopped = null; // why the ingest stops before the last file

		while (stopped == null && !notProcessed.isEmpty()) {
			if (Thread.currentThread().isInterrupted()) {
				stopped = "the ingest was interrupted";
				continue;
			}
			Path file = notProcessed.remove();
			try {
				List<Chunk> chunks = readChunks(file, root);
				int removed = store(documentKey(file), chunks);
				if (chunks.isEmpty()) {
					withoutText++;
					detail.append("  ~ ").append(sourceOf(file, root)).append(" -> no text, so ").append(removed == 0
						? "it is not stored\n" : "its " + removed + " earlier chunk(s) are removed\n");
				} else {
					ingested++;
					chunksAdded += chunks.size();
					detail.append("  + ").append(sourceOf(file, root)).append(" -> ")
						.append(chunks.size()).append(" chunk(s)\n");
				}
			} catch (EmbeddingException e) {
				failed++;
				detail.append("  ! ").append(sourceOf(file, root)).append(" -> ")
					.append(e.getMessage()).append('\n');
				LOG.warn("Failed to ingest {}: {}", file, e.getMessage());
				if (!e.isInputRejected()) {
					// Each remaining file would be parsed (with OCR) only to fail in the same way.
					stopped = "the next file would fail in the same way";
				}
			} catch (Exception e) {
				failed++;
				detail.append("  ! ").append(sourceOf(file, root)).append(" -> ")
					.append(causeOf(e)).append('\n');
				LOG.warn("Failed to ingest {}", file, e);
			}
		}

		if (!notProcessed.isEmpty()) {
			detail.append("  Stopped: ").append(stopped).append(". These files were not processed:\n");
			for (Path file : notProcessed) {
				detail.append("  - ").append(sourceOf(file, root)).append('\n');
			}
		}

		return new IngestResult(ingested, failed, withoutText, notProcessed.size(), chunksAdded, detail.toString().trim());
	}

	/**
	 * The cause of a failure, for the result. The message of a {@link FileSystemException} with no
	 * reason is only the path, so the name of its class is the cause (AccessDeniedException).
	 */
	private static String causeOf(Exception e) {
		String cause = e instanceof FileSystemException ? ((FileSystemException) e).getReason() : e.getMessage();
		return cause != null ? cause : e.getClass().getSimpleName();
	}

	/** Parse one file and make its chunks. The list is empty if the file has no text. */
	private List<Chunk> readChunks(Path file, Path root) throws IOException {
		List<Chunk> chunks = new ArrayList<Chunk>();
		String text = parser.extractText(file);
		if (text == null || text.trim().isEmpty()) {
			return chunks;
		}
		String key = documentKey(file);
		for (Chunk c : chunker.chunk(text, sourceOf(file, root))) {
			// The chunker knows only the label. The key makes the id unique across folders.
			chunks.add(new Chunk(key + "#" + c.getOrdinal(), c.getText(), c.getSource(),
				c.getOrdinal(), c.getLocation(), key));
		}
		return chunks;
	}

	/**
	 * Embed and store the chunks of one document. Returns the number of its earlier chunks that went away.
	 *
	 * <p>The embedding client gives all vectors or throws, <em>before</em> anything is written
	 * to the store. Then one {@link VectorStore#replaceSource} call swaps the old chunks of
	 * this document (same real path) for the new ones. So a failed embedding request leaves
	 * the store untouched, and re-ingesting the same document replaces its chunks rather
	 * than duplicating them. A document with no text now has no chunks, so its old chunks go away.</p>
	 */
	private int store(String key, List<Chunk> chunks) throws EmbeddingException {
		List<String> texts = new ArrayList<String>(chunks.size());
		for (Chunk c : chunks) {
			texts.add(c.getText());
		}
		return vectorStore.replaceSource(key, chunks, embeddingClient.embedPassages(texts));
	}

	/**
	 * The identity of a file: its real absolute path. The same file reached through another
	 * root, a relative path or a symbolic link gets the same key. Two files with the same
	 * name in different folders get different keys.
	 */
	private static String documentKey(Path file) {
		try {
			return file.toRealPath().toString();
		} catch (IOException e) {
			return file.toAbsolutePath().normalize().toString();
		}
	}

	/**
	 * The source label for a file: its path relative to the ingest root (forward-slashed),
	 * so two same-named files in different sub-folders get distinct ids and citations.
	 * Falls back to the file name when the root is a single file.
	 */
	private static String sourceOf(Path file, Path root) {
		try {
			if (Files.isDirectory(root)) {
				return root.relativize(file).toString().replace('\\', '/');
			}
		} catch (IllegalArgumentException ignored) {
			// file not under root (shouldn't happen) — fall back to the file name
		}
		return file.getFileName().toString();
	}

	@Override
	public SearchResult search(String query, int topK) throws EmbeddingException {
		if (query == null || query.trim().isEmpty()) {
			return new SearchResult(Collections.<ScoredChunk>emptyList(), 0);
		}
		return vectorStore.search(embeddingClient.embedQuery(query.trim()), topK);
	}

	@Override
	public int chunkCount() {
		return vectorStore.size();
	}

	/**
	 * Find the supported files. An entry that is not readable goes into {@code unreadable}, and the
	 * scan continues. If the root itself is not readable, there is nothing to scan: throws.
	 */
	private void collectFiles(Path root, List<Path> out, Map<Path, IOException> unreadable) throws IOException {
		if (Files.isRegularFile(root)) {
			if (parser.supports(root)) {
				out.add(root);
			}
			return;
		}
		// walkFileTree (not Files.walk) so a single unreadable file or directory
		// does not abort the entire ingestion.
		Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
				if (attrs.isRegularFile() && parser.supports(p)) {
					out.add(p);
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path p, IOException exc) throws IOException {
				if (p.equals(root)) {
					throw exc;
				}
				LOG.warn("Skipping unreadable path during ingestion: {} ({})", p, causeOf(exc));
				unreadable.put(p, exc);
				return FileVisitResult.CONTINUE;
			}
		});
		// Deterministic order for reproducible chunk ids.
		Collections.sort(out, new Comparator<Path>() {
			@Override
			public int compare(Path a, Path b) {
				return a.toString().compareTo(b.toString());
			}
		});
	}
}
