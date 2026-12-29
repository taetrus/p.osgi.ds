package com.kk.pde.ds.mcp.server.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.ToolResult;

/** Tier-1 tests of the argument checks in the small tools {@code echo} and {@code date_time}. */
class SimpleToolsTest {

    @Test
    void echoRepeatsTheMessage() {
        ToolResult result = new EchoTool().execute(Collections.singletonMap("message", "hi"));

        assertEquals("Echo: hi", result.getText());
        assertFalse(result.isFailure());
    }

    /** The input schema says that {@code message} is required. */
    @Test
    void echoWithoutAMessageIsAFailure() {
        ToolResult result = new EchoTool().execute(Collections.<String, String>emptyMap());

        assertEquals("Error: message is required", result.getText());
        assertTrue(result.isFailure());
    }

    @Test
    void anInvalidDatePatternIsAFailure() {
        ToolResult invalid = new DateTimeTool().execute(Collections.singletonMap("format", "bbb"));
        ToolResult none = new DateTimeTool().execute(Collections.<String, String>emptyMap());

        assertTrue(invalid.getText().startsWith("Error: invalid format pattern 'bbb'"), invalid.getText());
        assertTrue(invalid.isFailure());
        assertFalse(none.isFailure(), "the pattern is optional");
    }
}
