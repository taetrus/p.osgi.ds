package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Tutorial: test the JSON contract of a remote API with no network. The request body and the
 * response parse are package-private, so the test gives them strings, as the server would.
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

	@Test
	void requestEscapesTheInputs() {
		String body = client.buildRequest(Arrays.asList("say \"hi\"\n", "\u00e7"));

		assertTrue(body.contains("\"input\":[\"say \\\"hi\\\"\\n\",\"\u00e7\"]"), body);
		assertEquals('{', body.charAt(0));
	}
}
