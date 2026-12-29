package com.kk.pde.ds.rag.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.rag.internal.DocumentIngestionServiceImpl;
import com.kk.pde.ds.rag.internal.Fakes;
import com.kk.pde.ds.rag.internal.InMemoryVectorStore;
import com.kk.pde.ds.rag.internal.SlidingWindowChunker;

/**
 * Tests which ingests are a failure. The tool runs on the real ingestion service with a fake
 * parser and a fake embedding client. The parser cannot read a file that has the name "bad".
 */
class IngestDocumentsToolTest {

	@TempDir
	Path tmp;

	private IngestDocumentsTool tool;

	@BeforeEach
	void setUp() {
		DocumentIngestionServiceImpl service = new DocumentIngestionServiceImpl();
		service.setParser(new Fakes.TextParser() {
			@Override
			public String extractText(Path file) throws IOException {
				if (file.getFileName().toString().startsWith("bad")) {
					throw new IOException("the file is damaged");
				}
				return super.extractText(file);
			}
		});
		SlidingWindowChunker chunker = new SlidingWindowChunker();
		chunker.activate();
		service.setChunker(chunker);
		service.setEmbeddingClient(new Fakes.WordEmbeddings());
		service.setVectorStore(new InMemoryVectorStore());
		tool = new IngestDocumentsTool();
		tool.setIngestion(service);
	}

	private void write(String name) throws IOException {
		Files.write(tmp.resolve(name), "Some text.".getBytes(StandardCharsets.UTF_8));
	}

	private ToolResult ingest(Path path) {
		return tool.execute(Collections.singletonMap("path", path.toString()));
	}

	@Test
	void aMissingPathArgumentIsAFailure() {
		ToolResult result = tool.execute(Collections.<String, String>emptyMap());

		assertEquals("Error: 'path' is required", result.getText());
		assertTrue(result.isFailure());
	}

	@Test
	void aPathThatDoesNotExistIsAFailure() {
		ToolResult result = ingest(tmp.resolve("nope"));

		assertTrue(result.getText().contains("Path does not exist: " + tmp.resolve("nope")), result.getText());
		assertTrue(result.isFailure());
	}

	@Test
	void anIngestInWhichEachFileFailedIsAFailure() throws IOException {
		write("bad1.txt");
		write("bad2.txt");

		ToolResult result = ingest(tmp);

		assertTrue(result.getText().contains("2 failed"), result.getText());
		assertTrue(result.getText().contains("the file is damaged"), result.getText());
		assertTrue(result.isFailure());
	}

	/** The stored file is searchable. The text tells the reader which file failed. */
	@Test
	void anIngestInWhichSomeFilesFailedIsNotAFailure() throws IOException {
		write("bad.txt");
		write("good.txt");

		ToolResult result = ingest(tmp);

		assertTrue(result.getText().startsWith("Ingested 1 file(s), 1 failed"), result.getText());
		assertTrue(result.getText().contains("bad.txt -> the file is damaged"), result.getText());
		assertFalse(result.isFailure());
	}

	/** The path is correct, but it has nothing to ingest. */
	@Test
	void aFolderWithNoSupportedDocumentIsNotAFailure() throws IOException {
		write("photo.xyz");

		ToolResult result = ingest(tmp);

		assertTrue(result.getText().contains("No supported documents found"), result.getText());
		assertFalse(result.isFailure());
	}

	/** Nothing failed, and there is nothing to store. The text tells it to the reader. */
	@Test
	void aFileWithNoTextIsNotAFailure() throws IOException {
		Files.createFile(tmp.resolve("empty.txt"));

		ToolResult result = ingest(tmp);

		assertEquals("Ingested 0 file(s), 0 failed, 1 with no text, 0 chunk(s) added.\n"
			+ "~ empty.txt -> no text, so it is not stored\nKnowledge base now holds 0 chunk(s).", result.getText());
		assertFalse(result.isFailure());
	}

	/** Only the document search reports sources: an ingest stores documents, but uses none. */
	@Test
	void anIngestHasNoSources() throws IOException {
		write("good.txt");

		assertEquals(Collections.emptyList(), ingest(tmp).getSources());
	}
}
