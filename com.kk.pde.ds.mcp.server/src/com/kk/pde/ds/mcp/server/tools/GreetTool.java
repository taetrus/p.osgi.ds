package com.kk.pde.ds.mcp.server.tools;

import java.util.Map;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.api.IGreet;
import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.ToolResult;

/**
 * MCP tool that invokes the OSGi IGreet service.
 * Demonstrates cross-bundle service integration through MCP.
 */
@Component(service = IMcpTool.class)
public class GreetTool implements IMcpTool {

	private static final Logger LOG = LoggerFactory.getLogger(GreetTool.class);

	private IGreet greetService;

	@Activate
	public void activate() {
		LOG.info("GreetTool activated");
	}

	@Reference
	public void setGreetService(IGreet service) {
		this.greetService = service;
	}

	@Override
	public String getName() {
		return "greet";
	}

	@Override
	public String getDescription() {
		return "Invokes the OSGi IGreet service and returns a greeting";
	}

	@Override
	public String getInputSchema() {
		return "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"description\":\"Name to greet\"}},\"required\":[]}";
	}

	@Override
	public ToolResult execute(Map<String, String> arguments) {
		greetService.greet();
		String name = arguments.get("name");
		if (name != null && !name.isEmpty()) {
			return ToolResult.ok("Hello, " + name + "!");
		}
		return ToolResult.ok("Hello from OSGi MCP!");
	}
}
