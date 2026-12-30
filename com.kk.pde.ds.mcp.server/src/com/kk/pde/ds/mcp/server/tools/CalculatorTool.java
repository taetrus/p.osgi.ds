package com.kk.pde.ds.mcp.server.tools;

import java.util.Map;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.ToolResult;

@Component(service = IMcpTool.class)
public class CalculatorTool implements IMcpTool {

	private static final Logger LOG = LoggerFactory.getLogger(CalculatorTool.class);

	@Activate
	public void activate() {
		LOG.info("CalculatorTool activated");
	}

	@Override
	public String getName() {
		return "calculator";
	}

	@Override
	public String getDescription() {
		return "Evaluates simple math: add, subtract, multiply, divide two numbers";
	}

	@Override
	public String getInputSchema() {
		return "{\"type\":\"object\",\"properties\":{" +
			"\"a\":{\"type\":\"string\",\"description\":\"First number\"}," +
			"\"b\":{\"type\":\"string\",\"description\":\"Second number\"}," +
			"\"operation\":{\"type\":\"string\",\"description\":\"One of: add, subtract, multiply, divide\"}" +
			"},\"required\":[\"a\",\"b\",\"operation\"]}";
	}

	@Override
	public ToolResult execute(Map<String, String> arguments) {
		String aStr = arguments.get("a");
		String bStr = arguments.get("b");
		String op = arguments.get("operation");

		if (aStr == null || bStr == null || op == null) {
			return ToolResult.failure("Error: a, b, and operation are all required");
		}

		double a, b;
		try {
			a = Double.parseDouble(aStr);
			b = Double.parseDouble(bStr);
		} catch (NumberFormatException e) {
			return ToolResult.failure("Error: invalid number: " + e.getMessage());
		}

		double result;
		switch (op.toLowerCase()) {
			case "add":
				result = a + b;
				break;
			case "subtract":
				result = a - b;
				break;
			case "multiply":
				result = a * b;
				break;
			case "divide":
				if (b == 0) {
					return ToolResult.failure("Error: division by zero");
				}
				result = a / b;
				break;
			default:
				return ToolResult.failure("Error: unknown operation '" + op + "'. Use: add, subtract, multiply, divide");
		}

		// Show a whole number without ".0", but only while a long holds it exactly:
		// (long) 1e20 would give Long.MAX_VALUE.
		if (result == Math.floor(result) && Math.abs(result) < 1e15) {
			return ToolResult.ok(String.valueOf((long) result));
		}
		return ToolResult.ok(String.valueOf(result));
	}
}
