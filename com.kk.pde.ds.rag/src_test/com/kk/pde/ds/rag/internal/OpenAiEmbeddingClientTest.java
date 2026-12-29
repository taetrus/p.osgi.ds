package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.openrouter.SavedSettings;
import com.kk.pde.ds.rag.api.EmbeddingException;

/**
 * Tutorial: test a client of a remote API at the address of the API. {@link LocalModelEndpoint} answers
 * as the server would, so a test examines what goes out and what the client makes from the answer. The
 * tests of {@code com.kk.pde.ds.openrouter} examine the HTTP failures, so they are not here again.
 */
class OpenAiEmbeddingClientTest {

	@TempDir
	Path tmp;

	private File settingsFile;
	private OpenAiEmbeddingClient client;
	private LocalModelEndpoint endpoint;

	@BeforeEach
	void setUp() throws IOException {
		endpoint = new LocalModelEndpoint();
		settingsFile = tmp.resolve("chatbot.properties").toFile();
		client = new OpenAiEmbeddingClient(settingsFile);
		client.activate();
	}

	@AfterEach
	void tearDown() throws IOException {
		endpoint.close();
	}

	/** For example LM Studio. Before the change, the text was "no API key", and no request went out. */
	@Test
	void aLocalServerNeedsNoKey() throws Exception {
		float[] vector = client.embedQuery("cats");

		assertArrayEquals(Fakes.WordEmbeddings.vector("query: cats"), vector);
		assertFalse(endpoint.lastRequest().contains("Authorization"), endpoint.lastRequest());
	}

	/** The user saves a key in the chat window while the product runs. */
	@Test
	void aSavedSettingAppliesToTheNextQuery() throws Exception {
		client.embedQuery("cats");
		new SavedSettings("sk-saved", "", "").write(settingsFile);

		client.embedQuery("cats");

		assertTrue(endpoint.lastRequest().contains("\r\nAuthorization: Bearer sk-saved\r\n"), endpoint.lastRequest());
	}

	/** Vectors of two endpoints do not fit together. So a file with two batches does not change its endpoint. */
	@Test
	void allBatchesOfOneFileGoToTheSameEndpoint() throws Exception {
		endpoint.answer(inputs -> {
			saveBaseUrl("http://127.0.0.1:1/v1");
			return null;
		});

		List<float[]> vectors = client.embedPassages(Collections.nCopies(17, "cats"));

		assertEquals(17, vectors.size());
		assertEquals(2, endpoint.requests().size());
	}

	private void saveBaseUrl(String baseUrl) {
		try {
			new SavedSettings("", "", baseUrl).write(settingsFile);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Test
	void theRequestHasTheEmbeddingModelAndTheTitleOfTheDocumentSearch() throws Exception {
		client.embedQuery("cats");

		String request = endpoint.lastRequest();
		assertTrue(request.startsWith("POST /v1/embeddings "), request);
		assertTrue(request.contains("\r\nX-Title: OSGi RAG\r\n"), request);
		assertTrue(request.contains("\"model\":\"intfloat/multilingual-e5-large\""), request);
	}

	@Test
	void theInputsArriveWithTheirPrefixAndAllLetters() throws Exception {
		client.embedPassages(Arrays.asList("say \"hi\"\n", "\u00e7"));

		assertEquals(Arrays.asList(Arrays.asList("passage: say \"hi\"\n", "passage: \u00e7")), endpoint.requests());
	}

	@Test
	void vectorsGoToTheirIndexNotToTheirArrayPosition() throws Exception {
		endpoint.answer(inputs -> LocalModelEndpoint.http(200, "{\"data\":["
			+ "{\"index\":1,\"embedding\":[0.5,-1]},"
			+ "{\"index\":0,\"embedding\":[1,2.25]}]}"));

		List<float[]> v = client.embedPassages(Arrays.asList("a", "b"));

		assertArrayEquals(new float[] { 1f, 2.25f }, v.get(0));
		assertArrayEquals(new float[] { 0.5f, -1f }, v.get(1));
	}

	/** Give this JSON for two passages, and return the text of the failure. */
	private String failureOf(String json) {
		endpoint.answer(inputs -> LocalModelEndpoint.http(200, json));
		return assertThrows(EmbeddingException.class, () -> client.embedPassages(Arrays.asList("a", "b"))).getMessage();
	}

	@Test
	void aMissingIndexFailsTheWholeBatch() {
		assertEquals("the model endpoint gave no usable answer: missing embedding for index 1 (got 1 of 2)",
			failureOf("{\"data\":[{\"index\":0,\"embedding\":[1]}]}"));
	}

	/** The store cannot use an empty vector, so its passage would be lost with no message. */
	@Test
	void anEmptyVectorFailsTheWholeBatch() {
		assertEquals("the model endpoint gave no usable answer: empty embedding for index 0",
			failureOf("{\"data\":[{\"index\":0,\"embedding\":[]},{\"index\":1,\"embedding\":[1]}]}"));
	}

	@Test
	void anAnswerWithNoDataIsAFailure() {
		assertEquals("the model endpoint gave no usable answer: no 'data' field", failureOf("{\"object\":\"list\"}"));
	}
}
