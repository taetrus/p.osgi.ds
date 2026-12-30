package com.kk.pde.ds.mcp.api;

/**
 * What a caller of the registry must know about a tool: its name, its description and its
 * input schema. It is not the tool. Use {@link IMcpToolRegistry#callTool} to call the tool.
 */
public final class ToolInfo {

	private final String name;
	private final String description;
	private final String inputSchema;

	public ToolInfo(String name, String description, String inputSchema) {
		this.name = name;
		this.description = description;
		this.inputSchema = inputSchema;
	}

	/** See {@link IMcpTool#getName()}. */
	public String getName() {
		return name;
	}

	/** See {@link IMcpTool#getDescription()}. */
	public String getDescription() {
		return description;
	}

	/** The JSON Schema as a raw JSON string. See {@link IMcpTool#getInputSchema()}. */
	public String getInputSchema() {
		return inputSchema;
	}
}
