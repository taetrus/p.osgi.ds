package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tests for {@link ModelFetcher}: the text that a person reads after a connection test.
 *
 * <h2>What this class teaches</h2>
 * <p>
 * A window is difficult to test, but its text is not. Before, each failure gave an empty list, and the
 * windows made one text of it: "no models returned". A person could not see if the key, the address or
 * the endpoint was the cause. Now {@link ModelFetcher.Result} has the text, and the windows only show it.
 * Thus these tests need no screen.
 * </p>
 * <p>
 * The answers come from a socket on this computer, so the real HTTP code runs. Each test gives the key
 * and the address: a test must not find the settings of the developer.
 * </p>
 */
class ModelFetcherTest {

	/** The result for an endpoint that gives this answer. */
	private static ModelFetcher.Result fetch(int status, String body) throws IOException {
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			Thread thread = new Thread(() -> answerOneRequest(server, status, body), "test-model-list");
			thread.setDaemon(true);
			thread.start();
			return fetchFrom(server.getLocalPort());
		}
	}

	private static ModelFetcher.Result fetchFrom(int port) {
		return ModelFetcher.fetchModels(
			new ModelEndpoint(new SavedSettings("sk-test", "", "http://127.0.0.1:" + port + "/v1")));
	}

	private static void answerOneRequest(ServerSocket server, int status, String body) {
		try (Socket socket = server.accept()) {
			BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
			String line = in.readLine();
			boolean isModelList = line != null && line.startsWith("GET /v1/models ");
			while (line != null && !line.isEmpty()) {
				line = in.readLine();
			}
			String answer = "HTTP/1.1 " + (isModelList ? status : 404) + " Test\r\nContent-Length: " + body.length()
				+ "\r\nConnection: close\r\n\r\n" + body;
			socket.getOutputStream().write(answer.getBytes(StandardCharsets.US_ASCII));
			socket.getOutputStream().flush();
		} catch (IOException e) {
			// The test closed the socket. The result shows the missing answer.
		}
	}

	/** The regression test: these three causes had the same text. */
	@Test
	void aRefusedKeyNoConnectionAndAnEmptyListHaveDifferentTexts() throws IOException {
		assertEquals("Connection failed: the model endpoint gave HTTP 401: User not found.",
			fetch(401, "{\"error\":{\"message\":\"User not found.\"}}").getFailure());

		int closedPort;
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			closedPort = server.getLocalPort();
		}
		String noConnection = fetchFrom(closedPort).getFailure();
		assertTrue(noConnection.startsWith(
			"Connection failed: no answer from the model endpoint (java.net.ConnectException"), noConnection);

		assertEquals("Connected, but the model endpoint has no models that support tools.",
			fetch(200, "{\"data\":[]}").getFailure());
	}

	/** The chat gives the tools with each request, so a model that cannot use them is of no use. */
	@Test
	void onlyModelsThatSupportToolsAreInTheList() throws IOException {
		ModelFetcher.Result result = fetch(200, "{\"data\":["
			+ "{\"id\":\"vendor/with-tools\",\"supported_parameters\":[\"temperature\",\"tools\"]},"
			+ "{\"id\":\"vendor/without-tools\",\"supported_parameters\":[\"temperature\"]},"
			+ "{\"id\":\"local/does-not-say\"},"
			+ "{\"id\":\"\"},{}]}");

		assertEquals(Arrays.asList("local/does-not-say", "vendor/with-tools"), result.getModels());
		assertEquals("", result.getFailure());
	}

	/** The endpoint answered, so the text must not send the person to the key or the address. */
	@ParameterizedTest
	@ValueSource(strings = {
		"{\"data\":[{\"id\":\"vendor/without-tools\",\"supported_parameters\":[\"temperature\"]}]}",
		"{\"data\":null}", "{}" })
	void anAnswerWithNoModelToSelectIsNotAConnectionFailure(String body) throws IOException {
		ModelFetcher.Result result = fetch(200, body);

		assertTrue(result.getModels().isEmpty());
		assertEquals("Connected, but the model endpoint has no models that support tools.", result.getFailure());
	}
}
