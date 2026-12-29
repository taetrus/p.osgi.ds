package com.kk.pde.ds.mcp.api;

import java.util.List;
import java.util.Map;

/**
 * Lists and calls the available tools. The MCP server and the chat loop use only this
 * interface. They never get an {@link IMcpTool} object, so each call has the same lookup,
 * the same exception handling and the same log lines.
 */
public interface IMcpToolRegistry {

	/** Describe all currently registered tools. */
	List<ToolInfo> listTools();

	/**
	 * Call a tool by name. If the tool throws an exception, the result is a failure with the
	 * message of the exception.
	 *
	 * @param arguments the arguments of the call. {@code null} means no arguments.
	 * @return the tool result, never null
	 * @throws UnknownToolException if no registered tool has this name
	 */
	ToolResult callTool(String name, Map<String, String> arguments) throws UnknownToolException;
}
