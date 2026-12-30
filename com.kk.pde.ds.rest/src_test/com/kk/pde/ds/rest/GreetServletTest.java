package com.kk.pde.ds.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kk.pde.ds.api.IGreet;

/**
 * Tier-1 tests of the replies to {@code POST /api/greet}, with no HTTP server. Mockito mocks the
 * greeting service, and the request and the response of the servlet container. The tests call
 * {@code doPost} directly: they are in the same package, so a protected method is visible.
 */
class GreetServletTest {

    private final IGreet greet = mock(IGreet.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);
    private final StringWriter reply = new StringWriter();
    private final GreetServlet servlet = new GreetServlet();

    @BeforeEach
    void setUp() throws Exception {
        servlet.setGreetService(greet);
        when(response.getWriter()).thenReturn(new PrintWriter(reply));
    }

    private void post(String body) throws Exception {
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader(body)));
        servlet.doPost(request, response);
    }

    @Test
    void theReplyHasTheBodyWithItsLineBreaks() throws Exception {
        post("one\ntwo");

        assertTrue(reply.toString().startsWith("{\"message\":\"Echo: one\\ntwo\",\"timestamp\":"), reply.toString());
        verify(request).setCharacterEncoding("UTF-8");
        verify(greet).greet();
    }

    /** The limit is 64 KB. The container writes the reply of {@code sendError}. */
    @Test
    void aBodyAboveTheLimitIsRefused() throws Exception {
        post(new String(new char[64 * 1024 + 1]));

        verify(response).sendError(413, "Request too large");
        assertEquals("", reply.toString());
    }

    /** Before the change, the page of the container showed the stack trace. */
    @Test
    void anUnknownCharsetIsABadRequest() throws Exception {
        when(request.getReader()).thenThrow(new UnsupportedEncodingException("nope"));

        servlet.doPost(request, response);

        verify(response).setStatus(400);
        verify(response).setContentType("application/json");
        assertEquals("{\"error\":\"Unknown charset in the Content-Type of the request\"}", reply.toString());
    }

    @Test
    void aFailureOfTheServiceIsAnInternalError() throws Exception {
        doThrow(new IllegalStateException("no \"greeting\"")).when(greet).greet();

        post("x");

        verify(response).setStatus(500);
        assertEquals("{\"error\":\"no \\\"greeting\\\"\"}", reply.toString());
    }
}
