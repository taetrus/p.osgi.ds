package com.kk.pde.ds.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;

/**
 * Tier-1 tests of {@link McpToolRegistry} through the one operation that its callers use: call a
 * tool by name.
 *
 * <p>In the product, SCR calls {@code addTool} and {@code removeTool} when an {@code IMcpTool}
 * service comes or goes. Here the test calls them. A tool is a small lambda, because these tests
 * examine what the registry does with the answer of a tool, not the tool.</p>
 */
class McpToolRegistryTest {

    private static final Map<String, String> NO_ARGUMENTS = Collections.emptyMap();

    private final McpToolRegistry registry = new McpToolRegistry();

    private static IMcpTool tool(final String name, final Function<Map<String, String>, ToolResult> body) {
        return new IMcpTool() {
            @Override public String getName() { return name; }
            @Override public String getDescription() { return "Describes " + name; }
            @Override public String getInputSchema() { return "{\"type\":\"object\"}"; }
            @Override public ToolResult execute(Map<String, String> arguments) { return body.apply(arguments); }
        };
    }

    @Test
    void callsTheToolWithThatName() throws Exception {
        registry.addTool(tool("one", args -> ToolResult.ok("1")));
        registry.addTool(tool("two", args -> ToolResult.ok("2 " + args.get("x"))));

        ToolResult result = registry.callTool("two", Collections.singletonMap("x", "y"));

        assertEquals("2 y", result.getText());
        assertFalse(result.isFailure());
    }

    /** The tool did not fail: no tool ran. So this is an exception and not a tool result. */
    @Test
    void anUnknownNameIsNotAToolResult() {
        IMcpTool one = tool("one", args -> ToolResult.ok("1"));
        registry.addTool(one);
        registry.removeTool(one);

        UnknownToolException e = assertThrows(UnknownToolException.class,
            () -> registry.callTool("one", NO_ARGUMENTS));

        assertEquals("Unknown tool: one", e.getMessage());
    }

    @Test
    void keepsTheFailureAndTheSourcesOfTheTool() throws Exception {
        registry.addTool(tool("fails", args -> ToolResult.failure("Error: x is required")));
        registry.addTool(tool("search", args -> ToolResult.ok("found", Collections.singletonList("a.pdf"))));

        ToolResult failure = registry.callTool("fails", NO_ARGUMENTS);
        ToolResult search = registry.callTool("search", NO_ARGUMENTS);

        assertTrue(failure.isFailure());
        assertEquals("Error: x is required", failure.getText());
        assertEquals(Collections.singletonList("a.pdf"), search.getSources());
    }

    @Test
    void anExceptionOfTheToolIsAFailureWithItsMessage() throws Exception {
        registry.addTool(tool("throws", args -> { throw new IllegalStateException("disk full"); }));

        ToolResult result = registry.callTool("throws", NO_ARGUMENTS);

        assertTrue(result.isFailure());
        assertEquals("Error: disk full", result.getText());
    }

    /** A NullPointerException can have no message. "Error: null" would not help the reader. */
    @Test
    void anExceptionWithNoMessageShowsItsType() throws Exception {
        registry.addTool(tool("throws", args -> { throw new UnsupportedOperationException(); }));

        assertEquals("Error: java.lang.UnsupportedOperationException",
            registry.callTool("throws", NO_ARGUMENTS).getText());
    }

    /** A tool of a different bundle can break the contract. The caller must still get a result. */
    @Test
    void aToolThatReturnsNullIsAFailure() throws Exception {
        registry.addTool(tool("broken", args -> null));

        ToolResult result = registry.callTool("broken", NO_ARGUMENTS);

        assertTrue(result.isFailure());
        assertEquals("Error: the tool 'broken' gave no result", result.getText());
    }

    /**
     * A tool of the contract 1.0 has an {@code execute} that returns a string. If its bundle imports the
     * contract with no version, OSGi starts it, and the JVM throws this error at the first call.
     */
    @Test
    void aToolForADifferentVersionOfTheContractIsAFailure() throws Exception {
        registry.addTool(tool("old", args -> { throw new AbstractMethodError("Receiver class old.Tool ..."); }));

        ToolResult result = registry.callTool("old", NO_ARGUMENTS);

        assertTrue(result.isFailure());
        assertEquals("Error: the tool 'old' does not fit this product. A tool needs version 2.0 of the package"
            + " com.kk.pde.ds.mcp.api (java.lang.AbstractMethodError: Receiver class old.Tool ...)", result.getText());
    }

    @Test
    void aCallWithoutArgumentsGivesTheToolAnEmptyMap() throws Exception {
        registry.addTool(tool("count", args -> ToolResult.ok(args.size() + " argument(s)")));

        assertEquals("0 argument(s)", registry.callTool("count", null).getText());
    }

    @Test
    void describesTheTools() {
        registry.addTool(tool("one", args -> ToolResult.ok("1")));

        assertEquals(1, registry.listTools().size());
        assertEquals("one", registry.listTools().get(0).getName());
        assertEquals("Describes one", registry.listTools().get(0).getDescription());
        assertEquals("{\"type\":\"object\"}", registry.listTools().get(0).getInputSchema());
    }
}
