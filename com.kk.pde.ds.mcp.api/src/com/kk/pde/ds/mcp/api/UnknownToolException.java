package com.kk.pde.ds.mcp.api;

/**
 * No registered tool has the name of the call. This is not a failed tool call, because no tool
 * ran. The exception is checked, so that each caller decides what its user sees.
 */
public class UnknownToolException extends Exception {

	private static final long serialVersionUID = 1L;

	public UnknownToolException(String name) {
		super("Unknown tool: " + name);
	}
}
