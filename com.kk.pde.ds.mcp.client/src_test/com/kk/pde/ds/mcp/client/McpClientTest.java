package com.kk.pde.ds.mcp.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tutorial: a raw loopback {@link ServerSocket} gives a test the exact HTTP answer it needs. */
class McpClientTest {

	@AfterEach
	void clear() {
		System.clearProperty("mcp.server.url");
	}

	/** Answer one request with HTTP 500 and a JSON body, on a free port. Returns the port. */
	private static int serveOne500(final String body) throws IOException {
		final ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
		Thread t = new Thread(() -> {
			try (ServerSocket s = server; Socket c = s.accept()) {
				InputStream in = c.getInputStream();
				byte[] buf = new byte[8192];
				in.read(buf); // the request; its content does not matter here
				byte[] b = body.getBytes(StandardCharsets.UTF_8);
				OutputStream out = c.getOutputStream();
				out.write(("HTTP/1.1 500 Server Error\r\nContent-Type: application/json\r\nContent-Length: "
					+ b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
				out.write(b);
				out.flush();
			} catch (IOException ignored) {
				// the test fails on its own assertions
			}
		}, "test-http-500");
		t.setDaemon(true);
		t.start();
		return server.getLocalPort();
	}

	/** Before the change, the message was only "Server returned HTTP response code: 500". */
	@Test
	void anErrorStatusKeepsTheBody() throws IOException {
		int port = serveOne500("{\"error\":\"boom\"}");

		IOException e = assertThrows(IOException.class,
			() -> new McpClient().send("http://127.0.0.1:" + port + "/mcp", "{}"));

		assertTrue(e.getMessage().contains("HTTP 500"), e.getMessage());
		assertTrue(e.getMessage().contains("boom"), e.getMessage());
	}

	/** Before the change, the thread slept 3 s and then ran the protocol after the stop. */
	@Test
	void stopEndsTheClientThread() throws Exception {
		System.setProperty("mcp.server.url", "http://127.0.0.1:9/mcp");
		McpClient client = new McpClient();

		client.start();
		client.stop();

		Thread t = null;
		for (Thread each : Thread.getAllStackTraces().keySet()) {
			if ("mcp-client".equals(each.getName())) {
				t = each;
			}
		}
		if (t != null) {
			t.join(1000);
			assertFalse(t.isAlive(), "mcp-client still runs after stop()");
		}
	}
}
