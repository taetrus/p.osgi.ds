package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.lang.reflect.InvocationTargetException;
import java.util.Collections;

import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.kk.pde.ds.mcp.llm.TurnResult;
import com.kk.pde.ds.mcp.llm.TurnResult.Cause;

/**
 * Tier-1 tests of what {@link ChatPanel} shows for the result of a turn.
 *
 * <p>The panel is only a Swing component, so it needs no window and no screen: the build runs these tests
 * headless. Swing requires that one thread changes the components, the event dispatch thread (EDT). Thus the
 * tests call the panel on the EDT, and also read its text there.</p>
 */
@Timeout(20)
class ChatPanelTest {

    private ChatPanel panel;
    private StyledDocument document;

    @BeforeEach
    void setUp() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel = new ChatPanel();
            document = ((JTextPane) panel.getViewport().getView()).getStyledDocument();
        });
    }

    private String text() throws InterruptedException, InvocationTargetException {
        String[] text = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                text[0] = document.getText(0, document.getLength());
            } catch (BadLocationException e) {
                throw new IllegalStateException(e);
            }
        });
        return text[0];
    }

    /** Show one turn, and wait for its result: the panel prepares an answer on a background thread. */
    private void showTurn(String userMessage, TurnResult result, String expected) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.addUserMessage(userMessage);
            panel.addResult(result);
        });
        while (!text().contains(expected)) {
            Thread.sleep(10);
        }
    }

    private Color colorOf(String part) throws Exception {
        int position = text().indexOf(part);
        Color[] color = new Color[1];
        SwingUtilities.invokeAndWait(() ->
            color[0] = StyleConstants.getForeground(document.getCharacterElement(position).getAttributes()));
        return color[0];
    }

    /** Before the change, a failure was a text below "Assistant:", with the color of an answer. */
    @Test
    void aFailureLooksDifferentFromAnAnswer() throws Exception {
        showTurn("first", TurnResult.answer("Hello", Collections.<String>emptyList()), "Hello");
        assertTrue(text().contains("\nAssistant:\n"), text());
        Color colorOfAnAnswer = colorOf("Hello");
        SwingUtilities.invokeAndWait(() -> panel.clear());

        showTurn("second", TurnResult.failure(Cause.ENDPOINT, "the endpoint is broken"), "the endpoint is broken");

        assertFalse(text().contains("Assistant:"), text());
        assertTrue(text().contains("\nFailed:\n"), text());
        assertNotEquals(colorOfAnAnswer, colorOf("the endpoint is broken"));
    }

    /** The message is not in the conversation, but the user can read it and send it again. */
    @Test
    void theTextOfTheUserStaysVisibleAfterAFailure() throws Exception {
        showTurn("my long question", TurnResult.failure(Cause.STEP_LIMIT, "too many steps"), "too many steps");

        assertTrue(text().contains("\nYou:\nmy long question\n"), text());
    }

    /** A failure is not Markdown. For example, an address or a tool name can have underscores. */
    @Test
    void showsTheTextOfAFailureWithNoChange() throws Exception {
        showTurn("hi", TurnResult.failure(Cause.ENDPOINT, "HTTP 404: no `model` *a_b_c*"), "HTTP 404");

        assertTrue(text().contains("HTTP 404: no `model` *a_b_c*\n"), text());
    }
}
