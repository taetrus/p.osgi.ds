package com.kk.pde.ds.mcp.server.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tier-1 test of {@link HttpFetchTool} against a tiny HTTP server on a loopback socket.
 *
 * <p>Why a raw {@link ServerSocket} and not {@code com.sun.net.httpserver}: the bundle compiles
 * against the JavaSE-1.8 profile, and a {@code com.sun} package is not part of that profile. A
 * socket that answers one fixed response is enough to show what the tool does with it.</p>
 *
 * <p>The redirect test is the reason this class exists. A redirect lets a caller reach a URL that
 * the tool never saw (for example an internal address), so the tool must report the redirect and
 * stop there. See SECURITY.md, checklist item 7.</p>
 */
class HttpFetchToolTest {

    private ServerSocket server;
    private final List<String> requestedPaths = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
        server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        Thread t = new Thread(this::serve, "test-http");
        t.setDaemon(true);
        t.start();
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
    }

    /** "/redirect" answers 302 to "/target". Each other path answers 200 with a short body. */
    private void serve() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                String requestLine = in.readLine();
                String line;
                while ((line = in.readLine()) != null && !line.isEmpty()) {
                    // skip the headers
                }
                String path = requestLine.split(" ")[1];
                requestedPaths.add(path);
                String response = "/redirect".equals(path)
                    ? "HTTP/1.1 302 Found\r\nLocation: " + url("/target") + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    : "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello";
                OutputStream out = s.getOutputStream();
                out.write(response.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException e) {
                return; // the socket closed at the end of the test
            }
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getLocalPort() + path;
    }

    @Test
    void returnsStatusAndBody() {
        String result = new HttpFetchTool().execute(Collections.singletonMap("url", url("/page")));

        assertEquals("HTTP 200:\nhello", result);
    }

    @Test
    void doesNotFollowRedirectAndReportsTheLocation() {
        String result = new HttpFetchTool().execute(Collections.singletonMap("url", url("/redirect")));

        assertEquals(Collections.singletonList("/redirect"), requestedPaths, "the tool must not request the redirect target");
        assertTrue(result.startsWith("HTTP 302"), result);
        assertTrue(result.contains("Location: " + url("/target")), result);
    }

    @Test
    void refusesOtherSchemes() {
        String result = new HttpFetchTool().execute(Collections.singletonMap("url", "file:///etc/passwd"));

        assertEquals("Error: only http:// and https:// URLs are allowed", result);
    }
}
