package com.kk.pde.ds.mcp.server.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tier-1 tests of {@link CalculatorTool}. The interesting part is the output format: a whole
 * number prints without ".0", but only while a {@code long} can hold it exactly.
 */
class CalculatorToolTest {

    private static String calc(String op, String a, String b) {
        Map<String, String> args = new HashMap<>();
        args.put("operation", op);
        args.put("a", a);
        args.put("b", b);
        return new CalculatorTool().execute(args);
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
    void reportsDivisionByZero() {
        assertEquals("Error: division by zero", calc("divide", "1", "0"));
    }
}
