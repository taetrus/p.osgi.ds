package com.kk.pde.ds.mcp.llm;

import static com.kk.pde.ds.mcp.llm.OpenRouterAgentTest.answer;
import static com.kk.pde.ds.mcp.llm.OpenRouterAgentTest.toolCall;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;
import com.kk.pde.ds.mcp.llm.TurnResult.Cause;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tier-1 tests of {@link Conversation}: which messages stay after a turn, and what it refuses during a turn.
 *
 * <p>A conversation has no method that gives its messages. The next request shows them, because each
 * request contains all messages. So the tests do what the user sees: send a message, then examine what
 * the model endpoint got. {@link LocalModelEndpoint} is that endpoint, on this computer.</p>
 */
class ConversationTest {

    private LocalModelEndpoint server;
    private OpenRouterAgent agent;
    private Conversation conversation;

    @BeforeEach
    void setUp() throws IOException {
        server = new LocalModelEndpoint();
        agent = new OpenRouterAgent();
        useTool(args -> ToolResult.ok("echoed"));
        conversation = agent.newConversation();
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    interface Tool {
        ToolResult execute(Map<String, String> arguments);
    }

    /** Give the model one tool with the name "echo". */
    private void useTool(Tool tool) {
        OpenRouterAgentTest.FakeRegistry registry = new OpenRouterAgentTest.FakeRegistry() {
            @Override public ToolResult callTool(String name, Map<String, String> arguments) throws UnknownToolException {
                return tool.execute(arguments);
            }
        };
        registry.results.put("echo", ToolResult.ok(""));
        agent.setRegistry(registry);
    }

    private ModelEndpoint endpoint() {
        return new ModelEndpoint(new SavedSettings("", "vendor/window", server.url()));
    }

    private TurnResult send(String text) {
        return conversation.send(text, null, endpoint());
    }

    /** The messages of the last request, each as "role: content". A message with tool calls has no content. */
    private List<String> messagesOfTheLastRequest() {
        String request = server.requests().get(server.requests().size() - 1).body;
        List<String> messages = new ArrayList<>();
        for (Object message : Json.asList(Json.get(Json.parse(request), "messages"))) {
            messages.add(Json.getString(message, "role") + ": " + Json.getString(message, "content"));
        }
        return messages;
    }

    /** Before the change, the second request had two user messages in sequence. */
    @Test
    void theRequestAfterAFailedTurnHasOneNewUserMessage() {
        server.answerRaw(LocalModelEndpoint.http(500, "broken"));
        server.answer(answer("stop", "Hello"));

        TurnResult failed = send("first");
        send("second");

        assertEquals(Cause.ENDPOINT, failed.getCause());
        assertEquals(Arrays.asList("user: second"), messagesOfTheLastRequest());
    }

    /** The References footer is for the reader. The model must not see it as its own words. */
    @Test
    void theNextTurnHasTheMessagesOfTheTurnsBeforeItWithNoFooter() {
        server.answer(toolCall("tool_calls", "echo", "{}"));
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        TurnResult first = send("first");
        send("second");

        assertTrue(first.getText().endsWith("**References:** none"), first.getText());
        assertEquals(Arrays.asList("user: first", "assistant: null", "tool: echoed", "assistant: one", "user: second"),
            messagesOfTheLastRequest());
    }

    /** The note is also a text of this application. The conversation has only the words of the model. */
    @Test
    void anAnswerThatTheModelCutShortStaysWithNoNote() {
        server.answer(answer("length", "The first half"));
        server.answer(answer("stop", "and the second"));

        TurnResult first = send("write a long text");
        send("continue");

        assertFalse(first.isFailure());
        assertTrue(first.getText().startsWith("The first half\n\n(The model stopped early: finish_reason=length)"),
            first.getText());
        assertEquals(Arrays.asList("user: write a long text", "assistant: The first half", "user: continue"),
            messagesOfTheLastRequest());
    }

    @Test
    void aFailureRemovesTheToolMessagesOfItsTurnOnly() {
        server.answer(answer("stop", "one"));
        server.answer(toolCall("tool_calls", "echo", "{}"));
        server.answerRaw(LocalModelEndpoint.http(429, "slow down"));
        server.answer(answer("stop", "three"));

        send("first");
        assertTrue(send("second").isFailure());
        send("third");

        assertEquals(Arrays.asList("user: first", "assistant: one", "user: third"), messagesOfTheLastRequest());
    }

    @Test
    void theStepLimitLeavesNoToolMessages() {
        for (int i = 0; i < 10; i++) {
            server.answer(toolCall("tool_calls", "echo", "{}"));
        }
        server.answer(answer("stop", "done"));

        assertEquals(Cause.STEP_LIMIT, send("loop forever").getCause());
        send("again");

        assertEquals(Arrays.asList("user: again"), messagesOfTheLastRequest());
    }

    /** With no text, the conversation has nothing to keep. Two user messages in sequence would be the result. */
    @Test
    void anAnswerWithNoTextIsAFailure() {
        server.answer("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":null}}]}");
        server.answer(answer("stop", " "));
        server.answer(answer("stop", "Hello"));

        TurnResult noContent = send("first");
        TurnResult blank = send("second");
        send("third");

        assertEquals(Cause.NO_ANSWER, noContent.getCause(), noContent.getText());
        assertEquals(Cause.NO_ANSWER, blank.getCause(), blank.getText());
        assertEquals(Arrays.asList("user: third"), messagesOfTheLastRequest());
    }

    /** The registry handles the exceptions of a tool, but not an Error. Both leave the conversation as it was. */
    @Test
    void anExceptionOrAnErrorInATurnLeavesNothing() {
        RuntimeException exception = new IllegalStateException("a fault in the code");
        Error error = new StackOverflowError();
        server.answer(toolCall("tool_calls", "echo", "{}"));
        useTool(args -> { throw exception; });
        assertSame(exception, assertThrows(RuntimeException.class, () -> send("first")));

        server.answer(toolCall("tool_calls", "echo", "{}"));
        useTool(args -> { throw error; });
        assertSame(error, assertThrows(Error.class, () -> send("second")));

        server.answer(answer("stop", "Hello"));
        assertFalse(send("third").isFailure(), "the conversation is free for the next turn");
        assertEquals(Arrays.asList("user: third"), messagesOfTheLastRequest());
    }

    @Test
    @Timeout(20)
    void duringATurnItRefusesASecondTurnAndAClear() throws Exception {
        CountDownLatch toolRuns = new CountDownLatch(1);
        CountDownLatch toolCanEnd = new CountDownLatch(1);
        useTool(args -> {
            toolRuns.countDown();
            try {
                toolCanEnd.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return ToolResult.ok("echoed");
        });
        server.answer(toolCall("tool_calls", "echo", "{}"));
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        // A chat window also runs the turn on a different thread.
        ExecutorService background = Executors.newSingleThreadExecutor();
        try {
            Future<TurnResult> first = background.submit((Callable<TurnResult>) () -> send("first"));
            assertTrue(toolRuns.await(10, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class, () -> send("too early"));
            assertThrows(IllegalStateException.class, () -> conversation.clear());
            toolCanEnd.countDown();

            assertFalse(first.get(10, TimeUnit.SECONDS).isFailure());
        } finally {
            toolCanEnd.countDown();
            background.shutdownNow();
        }
        send("second");

        assertEquals(Arrays.asList("user: first", "assistant: null", "tool: echoed", "assistant: one", "user: second"),
            messagesOfTheLastRequest());
    }

    @Test
    void aClearedConversationStartsAgain() {
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        send("first");
        conversation.clear();
        send("second");

        assertEquals(Arrays.asList("user: second"), messagesOfTheLastRequest());
    }

    @Test
    void refusesAnEmptyMessage() {
        assertThrows(IllegalArgumentException.class, () -> send(" \n"));
        assertThrows(IllegalArgumentException.class, () -> send(null));

        assertEquals(0, server.requests().size());
    }

    @Test
    void usesTheEndpointOfItsCallerAndTheModelOfTheTurn() {
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        conversation.send("first", "", endpoint());
        conversation.send("second", "vendor/session", endpoint());

        assertTrue(server.requests().get(0).body.contains("\"model\":\"vendor/window\""));
        assertTrue(server.requests().get(1).body.contains("\"model\":\"vendor/session\""));
    }

    /** A caller must tell a missing key from a failed endpoint. */
    @Test
    void aMissingKeyHasItsOwnCause() {
        ModelEndpoint noKey = new ModelEndpoint(SavedSettings.NONE);
        // The build removes these settings of the shell. An IDE does not, and then a real request would go out.
        assumeTrue(noKey.getApiKeySource().isEmpty(), "a key is set");
        assumeTrue(noKey.getBaseUrl().startsWith("https://openrouter.ai/"), "a different endpoint is set");

        TurnResult result = conversation.send("hi", null, noKey);

        assertEquals(Cause.NO_KEY, result.getCause());
        assertTrue(result.getText().startsWith("no API key."), result.getText());
    }
}
