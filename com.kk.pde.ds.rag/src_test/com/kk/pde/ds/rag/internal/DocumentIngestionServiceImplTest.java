package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.rag.api.IngestResult;
import com.kk.pde.ds.rag.api.ScoredChunk;

/**
 * Tutorial: wire a DS component by hand. The test calls the {@code @Reference} setters
 * with real stages (chunker, store) and fakes (parser, embeddings), then calls the methods.
 */
class DocumentIngestionServiceImplTest {

	@TempDir
	Path tmp;

	private DocumentIngestionServiceImpl service;
	private InMemoryVectorStore store;

	@BeforeEach
	void setUp() {
		service = new DocumentIngestionServiceImpl();
		service.setParser(new Fakes.TextParser());
		SlidingWindowChunker chunker = new SlidingWindowChunker();
		chunker.activate();
		service.setChunker(chunker);
		service.setEmbeddingClient(new Fakes.WordEmbeddings());
		store = new InMemoryVectorStore();
		service.setVectorStore(store);
	}

	@AfterEach
	void tearDown() {
		System.clearProperty("rag.docs.dir");
		service.deactivate();
	}

	private Path write(Path dir, String name, String text) throws IOException {
		Files.createDirectories(dir);
		return Files.write(dir.resolve(name), text.getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void ingestThenSearchFindsTheRightFile() throws Exception {
		write(tmp, "cats.txt", "Cats purr and sleep in the sun.");
		write(tmp, "rockets.md", "Rockets burn fuel to reach orbit.");

		IngestResult r = service.ingestPath(tmp.toString());

		assertEquals(2, r.getFilesIngested());
		assertEquals(2, service.chunkCount());
		List<ScoredChunk> hits = service.search("rockets orbit fuel", 1).getHits();
		assertEquals("rockets.md", hits.get(0).getChunk().getSource());
	}

	@Test
	void ingestingTheSameFolderAgainReplacesItsChunks() throws IOException {
		write(tmp, "a.txt", "Alpha text.");

		service.ingestPath(tmp.toString());
		service.ingestPath(tmp.toString());

		assertEquals(1, service.chunkCount());
	}

	/** The user removed the text from the file. A search must not find the old text. */
	@Test
	void aStoredFileThatHasNoTextNowLeavesTheStore() throws Exception {
		write(tmp, "a.txt", "Alpha text.");
		write(tmp, "b.txt", "Beta text.");
		service.ingestPath(tmp.toString());
		write(tmp, "a.txt", "");

		IngestResult r = service.ingestPath(tmp.toString());

		assertEquals(1, service.chunkCount());
		assertEquals("b.txt", service.search("alpha text", 5).getHits().get(0).getChunk().getSource());
		assertTrue(r.getDetail().contains("~ a.txt -> no text, so its 1 earlier chunk(s) are removed"), r.getDetail());
	}

	/**
	 * Two folders can hold a file with the same relative name. Before the change, the
	 * second ingest removed the chunks of the first {@code README.md}.
	 */
	@Test
	void sameFileNameInTwoFoldersKeepsBothDocuments() throws Exception {
		write(tmp.resolve("one"), "README.md", "Penguins live in Antarctica.");
		write(tmp.resolve("two"), "README.md", "Camels live in the desert.");

		service.ingestPath(tmp.resolve("one").toString());
		service.ingestPath(tmp.resolve("two").toString());

		assertEquals(2, service.chunkCount());
		Set<String> texts = new HashSet<String>();
		for (ScoredChunk s : service.search("live", 10).getHits()) {
			texts.add(s.getChunk().getText());
			assertEquals("README.md", s.getChunk().getSource());
		}
		assertTrue(texts.contains("Penguins live in Antarctica."), texts.toString());
		assertTrue(texts.contains("Camels live in the desert."), texts.toString());
	}

	@Test
	void aSingleFileAndItsFolderAreTheSameDocument() throws IOException {
		Path file = write(tmp, "a.txt", "Alpha text.");

		service.ingestPath(file.toString());
		service.ingestPath(tmp.toString());

		assertEquals(1, service.chunkCount());
	}

	@Test
	void missingPathIsReported() {
		IngestResult r = service.ingestPath(tmp.resolve("nope").toString());

		assertEquals(0, r.getFilesIngested());
		assertTrue(r.getDetail().startsWith("Path does not exist"), r.getDetail());
	}

	/**
	 * {@code -Drag.docs.dir} starts a background ingest. When the bundle stops, that
	 * thread must stop too. Before the change, it ingested every file after the stop.
	 */
	@Test
	void deactivateStopsTheStartupIngest() throws Exception {
		for (int i = 0; i < 5; i++) {
			write(tmp, "f" + i + ".txt", "File " + i);
		}
		final CountDownLatch firstFileStarted = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);
		final AtomicInteger parsed = new AtomicInteger();
		service.setParser(new Fakes.TextParser() {
			@Override
			public String extractText(Path file) throws IOException {
				parsed.incrementAndGet();
				firstFileStarted.countDown();
				try {
					release.await(5, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return super.extractText(file);
			}
		});
		System.setProperty("rag.docs.dir", tmp.toString());

		service.activate();
		assertTrue(firstFileStarted.await(5, TimeUnit.SECONDS));
		service.deactivate();
		release.countDown();

		Thread t = findThread("rag-startup-ingest");
		if (t != null) {
			t.join(5000);
			assertFalse(t.isAlive(), "startup ingest thread still runs");
		}
		assertEquals(1, parsed.get(), "files parsed after deactivate");
	}

	/** The log shows this result when the bundle stops. The user then knows which files to ingest again. */
	@Test
	void anInterruptedIngestNamesTheFilesThatItDidNotProcess() throws IOException {
		write(tmp, "a.txt", "Alpha text.");
		write(tmp, "b.txt", "Beta text.");
		write(tmp, "c.txt", "Gamma text.");
		service.setParser(new Fakes.TextParser() {
			@Override
			public String extractText(Path file) throws IOException {
				String text = super.extractText(file);
				Thread.currentThread().interrupt();
				return text;
			}
		});

		IngestResult r;
		try {
			r = service.ingestPath(tmp.toString());
		} finally {
			Thread.interrupted(); // the next test uses this thread too
		}

		assertEquals("Ingested 1 file(s), 0 failed, 2 not processed, 1 chunk(s) added.", r.toString());
		assertTrue(r.getDetail().endsWith("Stopped: the ingest was interrupted. These files were not processed:\n"
			+ "  - b.txt\n  - c.txt"), r.getDetail());
	}

	private static Thread findThread(String name) {
		for (Thread t : Thread.getAllStackTraces().keySet()) {
			if (name.equals(t.getName())) {
				return t;
			}
		}
		return null;
	}
}
