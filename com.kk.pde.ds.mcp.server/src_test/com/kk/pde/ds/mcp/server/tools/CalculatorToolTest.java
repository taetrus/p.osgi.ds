package com.kk.pde.ds.mcp.server.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.ToolResult;

/**
 * Tier-1 tests of {@link CalculatorTool}. The interesting part is the output format: a whole
 * number prints without ".0", but only while a {@code long} can hold it exactly.
 */
class CalculatorToolTest {

    private static ToolResult run(String op, String a, String b) {
        Map<String, String> args = new HashMap<>();
        args.put("operation", op);
        args.put("a", a);
        args.put("b", b);
        return new CalculatorTool().execute(args);
    }

    private static String calc(String op, String a, String b) {
        ToolResult result = run(op, a, b);
        assertFalse(result.isFailure(), result.getText());
        return result.getText();
    }

    @Test
    void printsAWholeNumberWithoutDecimals() {
        assertEquals("5", calc("add", "2", "3"));
    }

    @Test
    void printsAFraction() {
        assertEquals("2.5", calc("divide", "5", "2"));
    }

    /** (long) 1e20 is Long.MAX_VALUE: a cast must not change a large result. */
    @Test
    void keepsALargeResultCorrect() {
        assertEquals("1.0E20", calc("multiply", "1e20", "1"));
    }

    @Test
    void divisionByZeroIsAFailure() {
        assertFailure("Error: division by zero", run("divide", "1", "0"));
    }

    @Test
    void aMissingOrInvalidArgumentIsAFailure() {
        assertFailure("Error: a, b, and operation are all required", run("add", "1", null));
        assertFailure("Error: invalid number: For input string: \"two\"", run("add", "1", "two"));
        assertFailure("Error: unknown operation 'power'. Use: add, subtract, multiply, divide",
            run("power", "2", "3"));
    }

    private static void assertFailure(String text, ToolResult result) {
        assertEquals(text, result.getText());
        assertTrue(result.isFailure());
    }
}
