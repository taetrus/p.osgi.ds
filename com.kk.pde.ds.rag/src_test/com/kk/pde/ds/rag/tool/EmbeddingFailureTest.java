package com.kk.pde.ds.rag.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.rag.internal.DocumentIngestionServiceImpl;
import com.kk.pde.ds.rag.internal.Fakes;
import com.kk.pde.ds.rag.internal.InMemoryVectorStore;
import com.kk.pde.ds.rag.internal.LocalModelEndpoint;
import com.kk.pde.ds.rag.internal.OpenAiEmbeddingClient;
import com.kk.pde.ds.rag.internal.SlidingWindowChunker;

/**
 * What the user sees when an embedding request fails. The two RAG tools run on the real service,
 * the real store and the real HTTP code. Only the model endpoint is a small local server.
 */
class EmbeddingFailureTest {

	@TempDir
	Path tmp;

	private LocalModelEndpoint endpoint;
	private final DocumentSearchTool search = new DocumentSearchTool();
	private final IngestDocumentsTool ingest = new IngestDocumentsTool();

	@BeforeEach
	void setUp() throws IOException {
		endpoint = new LocalModelEndpoint();
		SlidingWindowChunker chunker = new SlidingWindowChunker();
		chunker.activate();
		OpenAiEmbeddingClient client = new OpenAiEmbeddingClient();
		client.activate();
		DocumentIngestionServiceImpl service = new DocumentIngestionServiceImpl();
		service.setParser(new Fakes.TextParser());
		service.setChunker(chunker);
		service.setEmbeddingClient(client);
		service.setVectorStore(new InMemoryVectorStore());
		search.setIngestion(service);
		ingest.setIngestion(service);
	}

	@AfterEach
	void tearDown() throws IOException {
		endpoint.close();
	}

	private void write(String name, String text) throws IOException {
		Files.write(tmp.resolve(name), text.getBytes(StandardCharsets.UTF_8));
	}

	private ToolResult ingest() {
		return ingest.execute(Collections.singletonMap("path", tmp.toString()));
	}

	private ToolResult search(String query) {
		return search.execute(Collections.singletonMap("query", query));
	}

	/** Before the change, the text was "No relevant passages found", and it was not a failure. */
	@Test
	void aSearchWithAFailedEmbeddingRequestIsAFailureWithTheCause() throws IOException {
		write("cats.txt", "Cats purr and sleep in the sun.");
		ingest();
		endpoint.answer(inputs -> LocalModelEndpoint.http(401, "{\"error\":{\"message\":\"User not found.\"}}"));

		ToolResult result = search("cats");

		assertTrue(result.isFailure(), result.getText());
		assertTrue(result.getText().contains("HTTP 401"), result.getText());
		assertTrue(result.getText().contains("User not found."), result.getText());
	}

	/** The endpoint gives vectors of this length. A different embedding model gives a different length. */
	private void useAModelWithVectorsOfLength(int length) {
		endpoint.answer(inputs -> {
			String vector = String.join(",", Collections.nCopies(length, "1"));
			StringBuilder data = new StringBuilder();
			for (int i = 0; i < inputs.size(); i++) {
				data.append(i == 0 ? "" : ",").append("{\"index\":" + i + ",\"embedding\":[" + vector + "]}");
			}
			return LocalModelEndpoint.http(200, "{\"data\":[" + data + "]}");
		});
	}

	/**
	 * The user saved a different base URL or started with a different embedding model. Before the change, the
	 * text was "No relevant passages found".
	 */
	@Test
	void aSearchIsAFailureWhenNoStoredPassageFitsTheEmbeddingModel() throws IOException {
		write("cats.txt", "Cats purr and sleep in the sun.");
		write("dogs.txt", "Dogs run.");
		useAModelWithVectorsOfLength(3);
		ingest();
		useAModelWithVectorsOfLength(4);

		ToolResult result = search("cats");

		assertEquals("Error: the document search failed: the 2 stored passage(s) are from a different embedding model."
			+ " Ingest the documents again", result.getText());
		assertTrue(result.isFailure());
	}

	/** The user ingested only one of the documents again. */
	@Test
	void aSearchSaysHowManyPassagesItLeftOut() throws IOException {
		write("cats.txt", "Cats purr and sleep in the sun.");
		write("dogs.txt", "Dogs run.");
		useAModelWithVectorsOfLength(3);
		ingest();
		useAModelWithVectorsOfLength(4);
		ingest.execute(Collections.singletonMap("path", tmp.resolve("cats.txt").toString()));

		ToolResult result = search("cats");

		String text = result.getText();
		assertFalse(result.isFailure(), text);
		assertTrue(text.startsWith("Found 1 relevant passage(s):"), text);
		assertTrue(text.endsWith("\n\nThe search left out 1 stored passage(s), because they are from a different"
			+ " embedding model. Ingest their documents again."), text);
		assertEquals(Collections.singletonList("cats.txt"), result.getSources());

		ingest();
		assertFalse(search("cats").getText().contains("left out"), "after an ingest of all documents");
	}

	/** The text of a stored or failed file is in the request, so the endpoint can select by it. */
	private static LocalModelEndpoint.Answer failOn(String word, int status, String body) {
		return inputs -> inputs.toString().contains(word) ? LocalModelEndpoint.http(status, body) : null;
	}

	@Test
	void anIngestStopsAtTheFirstFailureOfTheModelEndpoint() throws IOException {
		write("a.txt", "Cats purr.");
		write("b.txt", "Rockets burn fuel.");
		write("c.txt", "Camels live in the desert.");
		write("d.txt", "Penguins swim.");
		endpoint.answer(failOn("Rockets", 503, "overloaded"));

		ToolResult result = ingest();

		assertEquals(2, endpoint.requests().size(), "no request for c.txt and d.txt");
		String text = result.getText();
		assertTrue(text.startsWith("Ingested 1 file(s), 1 failed, 2 not processed, 1 chunk(s) added."), text);
		assertTrue(text.contains("+ a.txt -> 1 chunk(s)"), text);
		assertTrue(text.contains("! b.txt -> the model endpoint gave HTTP 503: overloaded"), text);
		assertTrue(text.contains("These files were not processed:\n  - c.txt\n  - d.txt"), text);
		assertTrue(search("cats").getText().contains("Cats purr."), "a.txt stays in the store");
		assertFalse(result.isFailure(), "some files are stored");
	}

	/** Some model endpoints give an error with HTTP 200. The error is not about the text of the file. */
	@Test
	void anErrorWithASuccessStatusStopsTheIngest() throws IOException {
		write("a.txt", "Cats purr.");
		write("b.txt", "Rockets burn fuel.");
		endpoint.answer(inputs -> LocalModelEndpoint.http(200, "{\"error\":{\"message\":\"no credits\"}}"));

		ToolResult result = ingest();

		String text = result.getText();
		assertTrue(text.startsWith("Ingested 0 file(s), 1 failed, 1 not processed, 0 chunk(s) added."), text);
		assertTrue(text.contains("! a.txt -> the model endpoint gave HTTP 200 with an error: no credits"), text);
	}

	/** The endpoint works, but it refuses the text of one file. The other files can succeed. */
	@ParameterizedTest
	@ValueSource(ints = { 400, 413 })
	void aRejectedTextMakesOnlyItsFileFail(int status) throws IOException {
		write("a.txt", "Cats purr.");
		write("b.txt", "Rockets burn fuel.");
		write("c.txt", "Camels live in the desert.");
		endpoint.answer(failOn("Rockets", status, "input too long"));

		ToolResult result = ingest();

		String text = result.getText();
		assertTrue(text.startsWith("Ingested 2 file(s), 1 failed, 2 chunk(s) added."), text);
		assertTrue(text.contains("! b.txt -> the model endpoint gave HTTP " + status + ": input too long"), text);
		assertTrue(text.contains("+ c.txt -> 1 chunk(s)"), text);
		assertFalse(result.isFailure());
	}

	@Test
	void anIngestThatStoresNothingBecauseOfTheModelEndpointIsAFailure() throws IOException {
		write("a.txt", "Cats purr.");
		write("b.txt", "Rockets burn fuel.");
		endpoint.stop();

		ToolResult result = ingest();

		String text = result.getText();
		assertTrue(result.isFailure(), text);
		assertTrue(text.startsWith("Ingested 0 file(s), 1 failed, 1 not processed, 0 chunk(s) added."), text);
		assertTrue(text.contains("! a.txt -> no answer from the model endpoint"), text);
		assertTrue(text.endsWith("Knowledge base now holds 0 chunk(s)."), text);
	}

	/** Before the change, the empty file counted as ingested, so the ingest was not a failure. */
	@Test
	void aFileWithNoTextDoesNotHideThatNothingIsStored() throws IOException {
		write("a-empty.txt", " \n");
		write("b.txt", "Rockets burn fuel.");
		endpoint.answer(failOn("Rockets", 503, "overloaded"));

		ToolResult result = ingest();

		String text = result.getText();
		assertTrue(result.isFailure(), text);
		assertTrue(text.startsWith("Ingested 0 file(s), 1 failed, 1 with no text, 0 chunk(s) added."), text);
		assertTrue(text.contains("~ a-empty.txt -> no text, so it is not stored"), text);
	}

	/** Fail the second request from now, and answer all others. */
	private void failTheSecondRequest(int status) {
		int second = endpoint.requests().size() + 2;
		endpoint.answer(inputs -> endpoint.requests().size() == second ? LocalModelEndpoint.http(status, "") : null);
	}

	/** The client sends 16 passages in one request. This text has 40 paragraphs, too large to share a passage. */
	private static String longText() {
		String filler = String.join(" ", Collections.nCopies(150, "rockets"));
		return String.join("\n\n", Collections.nCopies(40, filler + "."));
	}

	/** Also after HTTP 413, which lets the ingest continue with the next file. */
	@Test
	void afterAFailedBatchNoMoreBatchesOfThatFileGoOut() throws IOException {
		write("long.txt", longText());
		ingest();
		int all = endpoint.requests().size();
		assertTrue(all >= 3, "the file needs three requests or more, not " + all);
		failTheSecondRequest(413);

		ToolResult result = ingest();

		assertTrue(result.isFailure(), result.getText());
		assertEquals(all + 2, endpoint.requests().size(), "the second request failed, and there is no third");
	}

	/** The first batch has its vectors already when the second one fails. The old version must stay. */
	@Test
	void aFileIsStoredCompletelyOrNotAtAll() throws IOException {
		write("doc.txt", "The old text about cats.");
		ingest();
		write("doc.txt", longText());
		failTheSecondRequest(500);

		ToolResult result = ingest();

		assertTrue(result.getText().endsWith("Knowledge base now holds 1 chunk(s)."), result.getText());
		assertTrue(search("cats").getText().contains("The old text about cats."));
	}
}
