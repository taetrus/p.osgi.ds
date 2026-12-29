package com.kk.pde.ds.mcp.server.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

import com.kk.pde.ds.mcp.api.ToolResult;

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

    /** The answer to each path. "/silent" closes the connection with no answer. */
    private String answerTo(String path) {
        switch (path) {
            case "/redirect":
                return "HTTP/1.1 302 Found\r\nLocation: " + url("/target") + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            case "/missing":
                return "HTTP/1.1 404 Not Found\r\nContent-Length: 7\r\nConnection: close\r\n\r\nno page";
            case "/broken":
                return "HTTP/1.1 500 Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            case "/half":
                return "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n5\r\nhello\r\n";
            case "/silent":
                return "";
            case "/no-http":
                return "SSH-2.0-OpenSSH_9.9\r\n";
            default:
                return "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello";
        }
    }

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
                OutputStream out = s.getOutputStream();
                out.write(answerTo(path).getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException e) {
                return; // the socket closed at the end of the test
            }
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getLocalPort() + path;
    }

    private static ToolResult fetch(String url) {
        return new HttpFetchTool().execute(Collections.singletonMap("url", url));
    }

    @Test
    void returnsStatusAndBody() {
        ToolResult result = fetch(url("/page"));

        assertEquals("HTTP 200:\nhello", result.getText());
        assertFalse(result.isFailure());
    }

    /** The server answered. What it said is the result of the call, whatever the status. */
    @Test
    void anErrorStatusIsNotAFailure() {
        ToolResult notFound = fetch(url("/missing"));
        ToolResult serverError = fetch(url("/broken"));

        assertEquals("HTTP 404:\nno page", notFound.getText());
        assertFalse(notFound.isFailure());
        assertTrue(serverError.getText().startsWith("HTTP 500"), serverError.getText());
        assertFalse(serverError.isFailure());
    }

    @Test
    void noAnswerIsAFailure() throws IOException {
        ToolResult silent = fetch(url("/silent"));
        String page = url("/page");
        server.close();
        ToolResult refused = fetch(page);

        assertTrue(silent.isFailure(), silent.getText());
        assertTrue(refused.isFailure(), refused.getText());
        assertTrue(refused.getText().startsWith("Error fetching " + page + ": "), refused.getText());
    }

    /** For example the port of an SSH server. The JDK then gives the status -1 and no exception. */
    @Test
    void aServerThatDoesNotUseHttpIsAFailure() {
        ToolResult result = fetch(url("/no-http"));

        assertEquals("Error fetching " + url("/no-http") + ": the server does not use HTTP", result.getText());
        assertTrue(result.isFailure());
    }

    @Test
    void doesNotFollowRedirectAndReportsTheLocation() {
        ToolResult result = fetch(url("/redirect"));

        assertEquals(Collections.singletonList("/redirect"), requestedPaths, "the tool must not request the redirect target");
        assertTrue(result.getText().startsWith("HTTP 302"), result.getText());
        assertTrue(result.getText().contains("Location: " + url("/target")), result.getText());
        assertFalse(result.isFailure());
    }

    /** The status arrived, but the connection ended in the body. That is an answer, not a failure. */
    @Test
    void anIncompleteBodyKeepsTheStatus() {
        ToolResult result = fetch(url("/half"));

        assertTrue(result.getText().startsWith("HTTP 200"), result.getText());
        assertFalse(result.isFailure());
    }

    @Test
    void aMissingOrInvalidUrlIsAFailure() {
        ToolResult missing = new HttpFetchTool().execute(Collections.<String, String>emptyMap());
        ToolResult file = fetch("file:///etc/passwd");

        assertEquals("Error: url is required", missing.getText());
        assertTrue(missing.isFailure());
        assertEquals("Error: only http:// and https:// URLs are allowed", file.getText());
        assertTrue(file.isFailure());
    }
}
