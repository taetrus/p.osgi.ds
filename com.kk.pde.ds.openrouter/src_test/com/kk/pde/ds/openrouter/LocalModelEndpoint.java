package com.kk.pde.ds.openrouter;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A small model endpoint on a loopback socket. It answers each request with the next answer that the
 * test gave, and keeps the requests. The real HTTP code runs, but no request leaves this computer.
 *
 * <p>Why a raw {@link ServerSocket}: see {@code HttpFetchToolTest}. A bundle cannot use the test classes of
 * a different bundle, so three bundles have this class: {@code com.kk.pde.ds.openrouter},
 * {@code com.kk.pde.ds.mcp.llm} (the same code) and {@code com.kk.pde.ds.rag} (it gives vectors).</p>
 */
final class LocalModelEndpoint implements AutoCloseable {

	/** One request, as the server got it. */
	static final class Request {
		/** For example {@code POST /v1/chat/completions HTTP/1.1}, then the header lines. */
		final String head;
		final String body;

		Request(String head, String body) {
			this.head = head;
			this.body = body;
		}

		/** The value of the header, or null if the request does not have it. */
		String header(String name) {
			for (String line : head.split("\r\n")) {
				if (line.toLowerCase(Locale.ROOT).startsWith(name.toLowerCase(Locale.ROOT) + ":")) {
					return line.substring(name.length() + 1).trim();
				}
			}
			return null;
		}
	}

	private final ServerSocket server;
	private final Queue<String> answers = new ConcurrentLinkedQueue<String>();
	private final List<Request> requests = new CopyOnWriteArrayList<Request>();

	LocalModelEndpoint() throws IOException {
		server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
		Thread t = new Thread(this::serve, "test-model-endpoint");
		t.setDaemon(true);
		t.start();
	}

	/** The base URL of this endpoint. */
	String url() {
		return "http://127.0.0.1:" + server.getLocalPort() + "/v1";
	}

	/** Answer one more request with HTTP 200 and this JSON. */
	void answer(String json) {
		answerRaw(http(200, json));
	}

	/** Answer one more request with this text, for example an incomplete HTTP answer. */
	void answerRaw(String httpAnswer) {
		answers.add(httpAnswer);
	}

	/** An HTTP answer. An empty body gives {@code Content-Length: 0}. */
	static String http(int status, String body) {
		return "HTTP/1.1 " + status + " Test\r\nContent-Type: application/json\r\nContent-Length: "
			+ body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body;
	}

	List<Request> requests() {
		return requests;
	}

	/** Refuse all connections from now on. */
	void stop() throws IOException {
		server.close();
	}

	@Override
	public void close() throws IOException {
		stop();
	}

	private void serve() {
		while (!server.isClosed()) {
			try (Socket s = server.accept()) {
				requests.add(read(s.getInputStream()));
				String answer = answers.poll();
				s.getOutputStream().write((answer != null ? answer : http(500, "the test gave no answer for this request"))
					.getBytes(StandardCharsets.UTF_8));
				s.getOutputStream().flush();
			} catch (IOException e) {
				// The socket closed at the end of the test, or the client closed the connection.
			}
		}
	}

	/** Read the whole request. Unread bytes at the close make Windows send a reset (see McpClientTest). */
	private static Request read(InputStream in) throws IOException {
		StringBuilder head = new StringBuilder();
		int b;
		while (head.indexOf("\r\n\r\n") < 0 && (b = in.read()) != -1) {
			head.append((char) b);
		}
		String length = new Request(head.toString(), "").header("Content-Length");
		byte[] body = new byte[length == null ? 0 : Integer.parseInt(length)];
		int n = 0;
		int read;
		while (n < body.length && (read = in.read(body, n, body.length - n)) != -1) {
			n += read;
		}
		return new Request(head.toString(), new String(body, StandardCharsets.UTF_8));
	}
}
