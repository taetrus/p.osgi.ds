package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.api.ToolInfo;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.llm.OpenRouterAgent;
import com.kk.pde.ds.mcp.llm.TurnResult;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tier-1 tests of {@link ChatService}: which model and which endpoint a turn of the window uses.
 *
 * <p>Only the request shows it. So the test does what the window does, and a socket on this computer is the
 * model endpoint. The agent, the conversation and the settings are real, with a temporary settings file.</p>
 */
class ChatServiceTest {

	@TempDir
	File folder;

	private final BlockingQueue<String> requests = new ArrayBlockingQueue<String>(10);
	private ServerSocket server;
	private ChatConfig config;
	private ChatService service;

	@BeforeEach
	void setUp() throws IOException {
		server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
		Thread thread = new Thread(this::answerRequests, "test-model-endpoint");
		thread.setDaemon(true);
		thread.start();
		config = new ChatConfig(new File(folder, "chatbot.properties"));
		OpenRouterAgent agent = new OpenRouterAgent();
		agent.setRegistry(new NoTools());
		service = new ChatService();
		service.setAgent(agent);
		service.start(config);
	}

	@AfterEach
	void tearDown() throws IOException {
		server.close();
	}

	private static final class NoTools implements IMcpToolRegistry {
		@Override
		public List<ToolInfo> listTools() {
			return Collections.emptyList();
		}

		@Override
		public ToolResult callTool(String name, Map<String, String> arguments) {
			throw new IllegalStateException("there are no tools");
		}
	}

	private void answerRequests() {
		String json = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"Hello\"}}]}";
		while (!server.isClosed()) {
			try (Socket socket = server.accept()) {
				requests.add(readBody(socket.getInputStream()));
				socket.getOutputStream().write(("HTTP/1.1 200 Test\r\nContent-Length: " + json.length()
					+ "\r\nConnection: close\r\n\r\n" + json).getBytes(StandardCharsets.US_ASCII));
			} catch (IOException e) {
				// The test closed the socket. The result of the turn shows the missing answer.
			}
		}
	}

	private static String readBody(InputStream in) throws IOException {
		StringBuilder text = new StringBuilder();
		int body = -1;
		int length = 0;
		int b;
		while ((body < 0 || text.length() < body + length) && (b = in.read()) != -1) {
			text.append((char) b);
			if (body < 0 && text.indexOf("\r\n\r\n") > 0) {
				body = text.length();
				length = Integer.parseInt(text.toString().replaceAll("(?is).*\r\ncontent-length: *(\\d+)\r\n.*", "$1"));
			}
		}
		return text.substring(body);
	}

	/** Send one message in the window. Returns the model of the request. */
	private String modelOfTheNextTurn() throws InterruptedException {
		TurnResult result = service.send("hi");
		assertTrue(result.getText().startsWith("Hello"), result.getText());
		return Json.getString(Json.parse(requests.poll(10, TimeUnit.SECONDS)), "model");
	}

	@Test
	void aTurnUsesTheSessionModelUntilASave() throws Exception {
		String url = "http://127.0.0.1:" + server.getLocalPort() + "/v1";
		config.save(new SavedSettings("", "vendor/saved", url));
		assertEquals("vendor/saved", modelOfTheNextTurn());

		config.setSessionModel("vendor/picked");
		assertEquals("vendor/picked", modelOfTheNextTurn());

		config.save(new SavedSettings("", "vendor/new", url));
		assertEquals("vendor/new", modelOfTheNextTurn());
	}
}
