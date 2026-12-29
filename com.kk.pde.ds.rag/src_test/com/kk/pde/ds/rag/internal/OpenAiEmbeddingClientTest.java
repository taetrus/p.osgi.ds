package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.kk.pde.ds.rag.api.EmbeddingException;

/**
 * Tutorial: two ways to test a client of a remote API. The request body and the response parse
 * are package-private, so a test gives them strings, as the server would. The failure tests use
 * {@link LocalModelEndpoint}, so that the real HTTP code runs: a mock of the connection would not
 * show that an answer with no body gives a null stream.
 */
class OpenAiEmbeddingClientTest {

	private final OpenAiEmbeddingClient client = new OpenAiEmbeddingClient();

	@Test
	void vectorsGoToTheirIndexNotToTheirArrayPosition() {
		String response = "{\"data\":["
			+ "{\"index\":1,\"embedding\":[0.5,-1]},"
			+ "{\"index\":0,\"embedding\":[1,2.25]}]}";

		List<float[]> v = client.parseEmbeddings(response, 2);

		assertArrayEquals(new float[] { 1f, 2.25f }, v.get(0));
		assertArrayEquals(new float[] { 0.5f, -1f }, v.get(1));
	}

	@Test
	void anErrorObjectGivesItsMessage() {
		IllegalStateException e = assertThrows(IllegalStateException.class,
			() -> client.parseEmbeddings("{\"error\":{\"message\":\"model not found\"}}", 1));

		assertTrue(e.getMessage().contains("model not found"), e.getMessage());
	}

	@Test
	void aMissingIndexFailsTheWholeBatch() {
		IllegalStateException e = assertThrows(IllegalStateException.class,
			() -> client.parseEmbeddings("{\"data\":[{\"index\":0,\"embedding\":[1]}]}", 2));

		assertTrue(e.getMessage().contains("missing embedding for index 1"), e.getMessage());
	}

	/** The store cannot use an empty vector, so its passage would be lost with no message. */
	@Test
	void anEmptyVectorFailsTheWholeBatch() {
		IllegalStateException e = assertThrows(IllegalStateException.class,
			() -> client.parseEmbeddings("{\"data\":[{\"index\":0,\"embedding\":[]}]}", 1));

		assertTrue(e.getMessage().contains("empty embedding for index 0"), e.getMessage());
	}

	@Test
	void requestEscapesTheInputs() {
		String body = client.buildRequest(Arrays.asList("say \"hi\"\n", "\u00e7"));

		assertTrue(body.contains("\"input\":[\"say \\\"hi\\\"\\n\",\"\u00e7\"]"), body);
		assertEquals('{', body.charAt(0));
	}

	/** Start an endpoint with this answer, send one query, and return the failure. */
	private EmbeddingException failureOf(String httpAnswer) throws IOException {
		try (LocalModelEndpoint endpoint = new LocalModelEndpoint()) {
			endpoint.answer(inputs -> httpAnswer);
			return assertThrows(EmbeddingException.class, () -> client.embedQuery("q"));
		}
	}

	@Test
	void anErrorStatusWithNoBodyIsAFailure() throws IOException {
		assertEquals("the model endpoint gave HTTP 401 with no text",
			failureOf(LocalModelEndpoint.http(401, "")).getMessage());
	}

	@Test
	void aSuccessStatusWithNoBodyIsAFailure() throws IOException {
		assertEquals("the model endpoint gave HTTP 200 with no text",
			failureOf(LocalModelEndpoint.http(200, "")).getMessage());
	}

	/** The status arrived, but the connection ended in the body. The status is still the cause. */
	@Test
	void anErrorStatusWithAnIncompleteBodyKeepsTheStatus() throws IOException {
		String half = "HTTP/1.1 500 Test\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n5\r\nhello\r\n";

		String cause = failureOf(half).getMessage();

		assertTrue(cause.startsWith("the model endpoint gave HTTP 500"), cause);
	}

	/** A proxy can answer with a full HTML page. The cause goes to the model and to the user. */
	@Test
	void aLongErrorTextIsCut() throws IOException {
		String cause = failureOf(LocalModelEndpoint.http(502, String.join("", Collections.nCopies(5000, "x")))).getMessage();

		assertTrue(cause.startsWith("the model endpoint gave HTTP 502: xxx"), cause);
		assertTrue(cause.length() < 1100, "length " + cause.length());
	}

	/** Some providers give an error with HTTP 200. */
	@Test
	void anErrorObjectWithASuccessStatusIsAFailureWithItsMessage() throws IOException {
		String cause = failureOf(LocalModelEndpoint.http(200, "{\"error\":{\"message\":\"no credits\"}}")).getMessage();

		assertTrue(cause.contains("no credits"), cause);
	}

	@Test
	void noAnswerIsAFailure() throws IOException {
		String cause = failureOf(LocalModelEndpoint.SILENCE).getMessage();

		assertTrue(cause.startsWith("no answer from the model endpoint"), cause);
	}

	@Test
	void noConnectionIsAFailure() throws IOException {
		try (LocalModelEndpoint endpoint = new LocalModelEndpoint()) {
			endpoint.stop();

			String cause = assertThrows(EmbeddingException.class, () -> client.embedQuery("q")).getMessage();

			assertTrue(cause.startsWith("no answer from the model endpoint"), cause);
			assertTrue(cause.contains("ConnectException"), cause);
		}
	}

	/** The pom keeps {@code OPENROUTER_API_KEY} of the shell away from the tests. */
	@Test
	void aMissingKeyIsAFailureAndNoRequestGoesOut() throws IOException {
		try (LocalModelEndpoint endpoint = new LocalModelEndpoint()) {
			System.clearProperty("openrouter.api.key");

			String cause = assertThrows(EmbeddingException.class, () -> client.embedQuery("q")).getMessage();

			assertTrue(cause.contains("OPENROUTER_API_KEY"), cause);
			assertTrue(endpoint.requests().isEmpty(), "requests: " + endpoint.requests());
		}
	}

	/** The JDK writes the full header value into its error text. The key must not go to a chat. */
	@Test
	void aKeyWithALineBreakIsAFailureThatDoesNotShowTheKey() throws IOException {
		try (LocalModelEndpoint endpoint = new LocalModelEndpoint()) {
			System.setProperty("openrouter.api.key", "secret\nkey");

			String cause = assertThrows(EmbeddingException.class, () -> client.embedQuery("q")).getMessage();

			assertFalse(cause.contains("secret"), cause);
		}
	}
}
