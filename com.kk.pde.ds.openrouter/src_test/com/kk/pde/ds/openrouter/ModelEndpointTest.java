package com.kk.pde.ds.openrouter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.openrouter.ModelEndpointException.Reason;

/**
 * Tests of the HTTP exchange of {@link ModelEndpoint}: what a request contains, and which failure each
 * incorrect answer gives. For the sources of the settings, see {@link ModelEndpointSettingsTest}.
 *
 * <h2>What this class teaches</h2>
 * <p>
 * Do not replace the HTTP call with a fake. The faults of this module were in the HTTP code: for an error
 * status with no body, the JDK gives a null stream, and for a server that does not use HTTP it gives the
 * status -1. A fake would not do that. Thus the seam is the address of the endpoint, and a small server on
 * this computer is there ({@link LocalModelEndpoint}).
 * </p>
 * <p>
 * A test tells the server its next answer, sends one request, and then examines the result and the
 * request that the server got. An answer can also be incomplete or empty: {@code answerRaw} sends each text
 * without a change.
 * </p>
 * <p>
 * Each test gives the key and an empty map as the environment. It must never read the key of the
 * developer: an assertion that fails would print it.
 * </p>
 */
class ModelEndpointTest {

	private LocalModelEndpoint server;

	@BeforeEach
	void start() throws IOException {
		server = new LocalModelEndpoint();
	}

	@AfterEach
	void stop() throws IOException {
		server.close();
	}

	private ModelEndpoint endpoint(String apiKey) {
		return endpoint(apiKey, server.url());
	}

	/** With no environment variables. */
	private static ModelEndpoint endpoint(String apiKey, String baseUrl) {
		return new ModelEndpoint(new SavedSettings(apiKey, "", baseUrl), Collections.emptyMap());
	}

	/** The local server at the address of OpenRouter, so that no test sends a request to the real one. */
	private ModelEndpoint openRouter(String apiKey) {
		return new ModelEndpoint(new SavedSettings(apiKey, "", ""), Collections.emptyMap(), server.url());
	}

	private static Object chat(ModelEndpoint endpoint) throws ModelEndpointException {
		return endpoint.post("/chat/completions", "Test title", "{\"model\":\"m\"}");
	}

	@Test
	void aLocalServerNeedsNoKey() throws Exception {
		server.answer("{\"id\":\"answer-1\"}");

		Object answer = chat(endpoint(""));

		assertEquals("answer-1", Json.getString(answer, "id"));
		assertEquals("{\"model\":\"m\"}", server.requests().get(0).body);
		assertNull(server.requests().get(0).header("Authorization"));
	}

	@Test
	void aPostHasTheHeadersThatOpenRouterKnows() throws Exception {
		server.answer("{}");

		chat(endpoint("sk-1"));

		LocalModelEndpoint.Request request = server.requests().get(0);
		assertTrue(request.head.startsWith("POST /v1/chat/completions "), request.head);
		assertEquals("Bearer sk-1", request.header("Authorization"));
		assertEquals("application/json", request.header("Content-Type"));
		assertEquals("http://localhost:8080", request.header("HTTP-Referer"));
		assertEquals("Test title", request.header("X-Title"));
	}

	@Test
	void aGetHasTheKeyAndAsksForJson() throws Exception {
		server.answer("{\"data\":[]}");

		Object answer = endpoint("sk-1").getModelList();

		assertEquals(Collections.emptyList(), Json.get(answer, "data"));
		LocalModelEndpoint.Request request = server.requests().get(0);
		assertTrue(request.head.startsWith("GET /v1/models "), request.head);
		assertEquals("Bearer sk-1", request.header("Authorization"));
		assertEquals("application/json", request.header("Accept"));
		assertNull(request.header("X-Title"));
	}

	/**
	 * The connection test of the chat is the request for the model list. OpenRouter gives the list for each
	 * key, also for an incorrect one, but it refuses an incorrect key at {@code /key} (measured on 2026-12-29).
	 */
	@Test
	void openRouterRefusesAnIncorrectKeyBeforeTheModelList() {
		server.answerRaw(LocalModelEndpoint.http(401, "{\"error\":{\"message\":\"User not found.\",\"code\":401}}"));
		server.answer("{\"data\":[{\"id\":\"vendor/model\"}]}");

		ModelEndpointException failure = assertThrows(ModelEndpointException.class,
			() -> openRouter("sk-false").getModelList());

		assertFailure(Reason.HTTP_STATUS, 401, "the model endpoint gave HTTP 401: User not found.", failure);
		LocalModelEndpoint.Request request = server.requests().get(0);
		assertTrue(request.head.startsWith("GET /v1/key "), request.head);
		assertEquals("Bearer sk-false", request.header("Authorization"));
	}

	@Test
	void openRouterGivesTheModelListForACorrectKey() throws Exception {
		server.answer("{\"data\":{\"label\":\"sk-or-v1-...\"}}");
		server.answer("{\"data\":[{\"id\":\"vendor/model\"}]}");

		Object list = openRouter("sk-correct").getModelList();

		assertEquals("vendor/model", Json.getString(Json.asList(Json.get(list, "data")).get(0), "id"));
	}

	/** LM Studio, for example, has no {@code /key}. */
	@Test
	void aDifferentEndpointGetsOnlyTheRequestForTheModelList() throws Exception {
		server.answer("{\"data\":[]}");

		endpoint("sk-1").getModelList();

		assertEquals(1, server.requests().size());
		assertTrue(server.requests().get(0).head.startsWith("GET /v1/models "), server.requests().get(0).head);
	}

	/** Give this answer to one request, and return the failure. */
	private ModelEndpointException failureOf(String httpAnswer) {
		server.answerRaw(httpAnswer);
		return assertThrows(ModelEndpointException.class, () -> chat(endpoint("sk-1")));
	}

	private static void assertFailure(Reason reason, int status, String message, ModelEndpointException failure) {
		assertEquals(message, failure.getMessage());
		assertEquals(reason, failure.getReason());
		assertEquals(status, failure.getStatus());
	}

	@Test
	void anErrorStatusIsAFailureWithTheTextOfTheEndpoint() {
		assertFailure(Reason.HTTP_STATUS, 503, "the model endpoint gave HTTP 503: overloaded",
			failureOf(LocalModelEndpoint.http(503, "overloaded")));
	}

	/** The usual form of an error. The user needs the message, not the JSON around it. */
	@Test
	void theMessageOfAnErrorObjectIsTheText() {
		assertFailure(Reason.HTTP_STATUS, 401, "the model endpoint gave HTTP 401: User not found.",
			failureOf(LocalModelEndpoint.http(401, "{\"error\":{\"message\":\"User not found.\",\"code\":401}}")));
	}

	/** "Provider returned error" alone does not say why. OpenRouter puts the reason in error.metadata.raw. */
	@Test
	void theDetailOfAProviderErrorStaysVisible() {
		String body = "{\"error\":{\"message\":\"Provider returned error\",\"code\":429,"
			+ "\"metadata\":{\"raw\":\"model is temporarily rate-limited upstream\"}}}";

		assertFailure(Reason.HTTP_STATUS, 429, "the model endpoint gave HTTP 429: "
			+ "Provider returned error (model is temporarily rate-limited upstream)",
			failureOf(LocalModelEndpoint.http(429, body)));
	}

	/** Some model endpoints give an error with HTTP 200. LM Studio gives a string and not an object. */
	@ParameterizedTest
	@ValueSource(strings = { "{\"error\":{\"message\":\"no credits\"}}", "{\"error\":\"no credits\"}" })
	void anErrorWithASuccessStatusIsAFailure(String body) {
		assertFailure(Reason.HTTP_STATUS, 200, "the model endpoint gave HTTP 200 with an error: no credits",
			failureOf(LocalModelEndpoint.http(200, body)));
	}

	/** For an error status with no body, the JDK gives a null stream. */
	@ParameterizedTest
	@ValueSource(ints = { 200, 401, 500 })
	void anAnswerWithNoBodyIsAFailure(int status) {
		assertFailure(Reason.HTTP_STATUS, status, "the model endpoint gave HTTP " + status + " with no text",
			failureOf(LocalModelEndpoint.http(status, "")));
	}

	/** The status arrived, but the connection ended in the body. The status is still the cause. */
	@Test
	void anErrorStatusWithAnIncompleteBodyKeepsTheStatus() {
		assertFailure(Reason.HTTP_STATUS, 500, "the model endpoint gave HTTP 500 with no text",
			failureOf("HTTP/1.1 500 Test\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n5\r\nhello\r\n"));
	}

	/**
	 * The connection ended before the 500 bytes. The text of the failure depends on the JDK: JDK 21 gives the
	 * part that arrived, and JDK 27 gives an exception.
	 */
	@Test
	void anIncompleteAnswerIsAFailure() {
		String message = failureOf("HTTP/1.1 200 Test\r\nContent-Length: 500\r\nConnection: close\r\n\r\n"
			+ "{\"choices\":[{\"mess").getMessage();

		assertTrue(message.equals("the model endpoint gave HTTP 200 with no JSON: {\"choices\":[{\"mess")
			|| message.startsWith("no answer from the model endpoint ("), message);
	}

	/** A proxy can answer with a full HTML page. The text goes to the user, to a model and to the log. */
	@Test
	void aLongErrorTextIsCutAndStaysOnOneLine() {
		String page = "<html>\n  <body>\n" + String.join("", Collections.nCopies(5000, "x"));

		String message = failureOf(LocalModelEndpoint.http(502, page)).getMessage();

		assertTrue(message.startsWith("the model endpoint gave HTTP 502: <html> <body> xxx"), message);
		assertTrue(message.length() < 1100, "length " + message.length());
	}

	/** The JDK sends a POST a second time when the server closes the connection with no answer. */
	@Test
	void noAnswerIsAFailure() {
		server.answerRaw("");

		ModelEndpointException failure = failureOf("");

		assertEquals(Reason.NO_CONNECTION, failure.getReason());
		assertEquals(0, failure.getStatus());
		assertTrue(failure.getMessage().startsWith("no answer from the model endpoint (java."), failure.getMessage());
	}

	/** For example the port of an SSH server. The JDK then gives the status -1 and no exception. */
	@Test
	void aServerThatDoesNotUseHttpGivesNoAnswer() {
		assertFailure(Reason.NO_CONNECTION, 0, "no answer from the model endpoint (the server does not use HTTP)",
			failureOf("SSH-2.0-OpenSSH_9.9\r\n"));
	}

	@Test
	void noConnectionIsAFailure() throws IOException {
		server.stop();

		ModelEndpointException failure = assertThrows(ModelEndpointException.class, () -> chat(endpoint("")));

		assertEquals(Reason.NO_CONNECTION, failure.getReason());
		assertEquals(0, failure.getStatus());
		assertTrue(failure.getMessage().startsWith("no answer from the model endpoint (java.net.ConnectException"),
			failure.getMessage());
	}

	/**
	 * The JDK refuses a header value with a line break, and it writes the full value into its error text.
	 * The key must not go to a chat, to an HTTP client or to the log.
	 */
	@Test
	void aKeyWithALineBreakIsAFailureThatDoesNotShowTheKey() throws Exception {
		PrintStream console = System.out;
		ByteArrayOutputStream log = new ByteArrayOutputStream();
		System.setOut(new PrintStream(log, true, "UTF-8"));
		ModelEndpointException failure;
		try {
			failure = assertThrows(ModelEndpointException.class, () -> chat(endpoint("secret\nkey")));
		} finally {
			System.setOut(console);
		}

		assertFailure(Reason.NO_CONNECTION, 0,
			"the request is not possible. Examine the API key and the base URL", failure);
		assertNull(failure.getCause(), "a log prints the text of the cause too");
		assertTrue(log.toString("UTF-8").contains("the request is not possible"), "the log shows the failure: " + log);
		assertFalse(log.toString("UTF-8").contains("secret"), log.toString("UTF-8"));
		assertTrue(server.requests().isEmpty(), "no request goes out");
	}

	/** Some servers repeat the refused key. {@code /llm/chat} shows the text to each client. */
	@Test
	void aKeyInTheTextOfTheEndpointIsHidden() {
		server.answerRaw(LocalModelEndpoint.http(401, "{\"error\":{\"message\":\"Incorrect key: sk-1234567890.\"}}"));

		ModelEndpointException failure = assertThrows(ModelEndpointException.class, () -> chat(endpoint("sk-1234567890")));

		assertEquals("the model endpoint gave HTTP 401: Incorrect key: ***.", failure.getMessage());
	}

	/** A person gives a word such as "test" to a local server that ignores the key. The text must stay readable. */
	@Test
	void aShortFalseKeyDoesNotChangeTheText() {
		server.answerRaw(LocalModelEndpoint.http(404, "the latest model is not loaded"));

		ModelEndpointException failure = assertThrows(ModelEndpointException.class, () -> chat(endpoint("test")));

		assertEquals("the model endpoint gave HTTP 404: the latest model is not loaded", failure.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = { "localhost:1234/v1", "no address", "file:///tmp" })
	void anAddressThatIsNotAnHttpAddressIsAFailure(String baseUrl) {
		ModelEndpointException failure = assertThrows(ModelEndpointException.class,
			() -> chat(endpoint("", baseUrl)));

		assertEquals(Reason.NO_CONNECTION, failure.getReason());
	}
}
