package com.kk.pde.ds.rag.internal;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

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
		if (!Files.exists(root)) {
			return IngestResult.notStarted("Path does not exist: " + root);
		}

		List<Path> files = new ArrayList<Path>();
		try {
			collectFiles(root, files);
		} catch (IOException e) {
			return IngestResult.notStarted("Failed to scan path: " + e.getMessage());
		}
		if (files.isEmpty()) {
			return new IngestResult(0, 0, 0, 0, "No supported documents found under " + root);
		}

		int ingested = 0;
		int failed = 0;
		int chunksAdded = 0;
		List<Path> notProcessed = Collections.emptyList();
		StringBuilder detail = new StringBuilder();

		for (Path file : files) {
			if (Thread.currentThread().isInterrupted()) {
				detail.append("  Stopped: the ingest was interrupted.\n");
				break;
			}
			try {
				int added = ingestFile(file, root);
				ingested++;
				chunksAdded += added;
				detail.append("  + ").append(sourceOf(file, root)).append(" -> ")
					.append(added).append(" chunk(s)\n");
			} catch (EmbeddingException e) {
				failed++;
				detail.append("  ! ").append(sourceOf(file, root)).append(" -> ")
					.append(e.getMessage()).append('\n');
				LOG.warn("Failed to ingest {}: {}", file, e.getMessage());
				if (!e.isInputRejected()) {
					// Each remaining file would be parsed (with OCR) only to fail in the same way.
					notProcessed = files.subList(ingested + failed, files.size());
					break;
				}
			} catch (Exception e) {
				failed++;
				detail.append("  ! ").append(sourceOf(file, root)).append(" -> ")
					.append(e.getMessage()).append('\n');
				LOG.warn("Failed to ingest {}", file, e);
			}
		}

		if (!notProcessed.isEmpty()) {
			detail.append("  Stopped: the next file would fail in the same way. These files were not processed:\n");
			for (Path file : notProcessed) {
				detail.append("  - ").append(sourceOf(file, root)).append('\n');
			}
		}

		return new IngestResult(ingested, failed, notProcessed.size(), chunksAdded, detail.toString().trim());
	}

	/**
	 * Parse, chunk, embed and store one file. Returns the number of chunks added.
	 *
	 * <p>The embedding client gives all vectors or throws, <em>before</em> anything is written
	 * to the store. Then one {@link VectorStore#replaceSource} call swaps the old chunks of
	 * this document (same real path) for the new ones. So a failed embedding request leaves
	 * the store untouched, and re-ingesting the same document replaces its chunks rather
	 * than duplicating them.</p>
	 */
	private int ingestFile(Path file, Path root) throws IOException, EmbeddingException {
		String text = parser.extractText(file);
		if (text == null || text.trim().isEmpty()) {
			return 0;
		}
		String source = sourceOf(file, root);
		String key = documentKey(file);
		List<Chunk> chunks = new ArrayList<Chunk>();
		for (Chunk c : chunker.chunk(text, source)) {
			// The chunker knows only the label. The key makes the id unique across folders.
			chunks.add(new Chunk(key + "#" + c.getOrdinal(), c.getText(), c.getSource(),
				c.getOrdinal(), c.getLocation(), key));
		}
		if (chunks.isEmpty()) {
			return 0;
		}

		List<String> texts = new ArrayList<String>(chunks.size());
		for (Chunk c : chunks) {
			texts.add(c.getText());
		}
		// Replace any prior version of this document in one step.
		vectorStore.replaceSource(key, chunks, embeddingClient.embedPassages(texts));
		return chunks.size();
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
	public List<ScoredChunk> search(String query, int topK) throws EmbeddingException {
		if (query == null || query.trim().isEmpty()) {
			return Collections.emptyList();
		}
		return vectorStore.search(embeddingClient.embedQuery(query.trim()), topK);
	}

	@Override
	public int chunkCount() {
		return vectorStore.size();
	}

	private void collectFiles(Path root, List<Path> out) throws IOException {
		if (Files.isRegularFile(root)) {
			if (parser.supports(root)) {
				out.add(root);
			}
			return;
		}
		// walkFileTree (not Files.walk) so a single unreadable file or directory
		// is logged and skipped instead of aborting the entire ingestion.
		Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
				if (attrs.isRegularFile() && parser.supports(p)) {
					out.add(p);
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path p, IOException exc) {
				// Skip the unreadable entry but keep walking the rest of the tree.
				LOG.warn("Skipping unreadable path during ingestion: {} ({})", p, exc.getMessage());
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
