package com.kk.pde.ds.rag.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import com.kk.pde.ds.mcp.api.Json;

/**
 * A small model endpoint on a loopback socket. The tests give its address to
 * {@link OpenAiEmbeddingClient}, so the real HTTP code runs, but no request leaves this computer.
 * It answers {@code /embeddings} with one {@link Fakes.WordEmbeddings} vector for each input,
 * until a test sets a different answer.
 *
 * <p>Why a raw {@link ServerSocket}: see {@code HttpFetchToolTest}.</p>
 */
public final class LocalModelEndpoint implements AutoCloseable {

	/** Gives the full HTTP answer to one request, or null for the usual vectors. */
	public interface Answer {
		String to(List<String> inputs);
	}

	/** An answer that closes the connection and sends nothing. */
	public static final String SILENCE = "";

	private final ServerSocket server;
	private final List<List<String>> requests = new CopyOnWriteArrayList<List<String>>();
	private volatile Answer answer = inputs -> null;

	/** Start the endpoint, and set the {@code openrouter.*} properties to it. */
	public LocalModelEndpoint() throws IOException {
		server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
		System.setProperty("openrouter.base.url", "http://127.0.0.1:" + server.getLocalPort() + "/v1");
		System.setProperty("openrouter.api.key", "test-key");
		Thread t = new Thread(this::serve, "test-model-endpoint");
		t.setDaemon(true);
		t.start();
	}

	public void answer(Answer newAnswer) {
		answer = newAnswer;
	}

	/** An HTTP answer. An empty body gives {@code Content-Length: 0}. */
	public static String http(int status, String body) {
		return "HTTP/1.1 " + status + " Test\r\nContent-Type: application/json\r\nContent-Length: "
			+ body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body;
	}

	/** The inputs of each request, in sequence. */
	public List<List<String>> requests() {
		return requests;
	}

	/** Refuse all connections from now on. The properties stay. */
	public void stop() throws IOException {
		server.close();
	}

	@Override
	public void close() throws IOException {
		stop();
		System.clearProperty("openrouter.base.url");
		System.clearProperty("openrouter.api.key");
	}

	private void serve() {
		while (!server.isClosed()) {
			try (Socket s = server.accept()) {
				List<String> inputs = readInputs(s.getInputStream());
				requests.add(inputs);
				String a = answer.to(inputs);
				OutputStream out = s.getOutputStream();
				out.write((a != null ? a : vectors(inputs)).getBytes(StandardCharsets.UTF_8));
				out.flush();
			} catch (IOException e) {
				// The socket closed at the end of the test, or the client closed the connection.
			}
		}
	}

	/** Read the whole request. Unread bytes at the close make Windows send a reset (see McpClientTest). */
	private static List<String> readInputs(InputStream in) throws IOException {
		StringBuilder head = new StringBuilder();
		int b;
		while (head.indexOf("\r\n\r\n") < 0 && (b = in.read()) != -1) {
			head.append((char) b);
		}
		int length = 0;
		for (String line : head.toString().split("\r\n")) {
			if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
				length = Integer.parseInt(line.substring(15).trim());
			}
		}
		byte[] body = new byte[length];
		int n = 0;
		int read;
		while (n < length && (read = in.read(body, n, length - n)) != -1) {
			n += read;
		}
		List<String> inputs = new ArrayList<String>();
		for (Object input : Json.asList(Json.get(Json.parse(new String(body, StandardCharsets.UTF_8)), "input"))) {
			inputs.add((String) input);
		}
		return inputs;
	}

	private static String vectors(List<String> inputs) {
		List<Object> data = new ArrayList<Object>();
		for (int i = 0; i < inputs.size(); i++) {
			List<Object> vector = new ArrayList<Object>();
			for (float f : Fakes.WordEmbeddings.vector(inputs.get(i))) {
				vector.add(f);
			}
			Map<String, Object> entry = new LinkedHashMap<String, Object>();
			entry.put("index", i);
			entry.put("embedding", vector);
			data.add(entry);
		}
		return http(200, Json.stringify(Collections.singletonMap("data", data)));
	}
}
