package com.kk.pde.ds.mcp.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.api.ToolInfo;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;

/**
 * Dynamic tool registry that collects all IMcpTool services in the OSGi runtime.
 * Tools can come and go at runtime — the registry tracks them automatically.
 *
 * <p>All tool calls go through {@link #callTool}: it finds the tool, makes a failure from an
 * exception or from a tool that does not fit the contract, and writes the log lines.</p>
 */
@Component(service = IMcpToolRegistry.class)
public class McpToolRegistry implements IMcpToolRegistry {

	private static final Logger LOG = LoggerFactory.getLogger(McpToolRegistry.class);

	/** The version of the package com.kk.pde.ds.mcp.api that this bundle imports. See MANIFEST.MF. */
	private static final String CONTRACT_VERSION = "2.0";

	private final List<IMcpTool> tools = new CopyOnWriteArrayList<IMcpTool>();

	@Activate
	public void activate() {
		LOG.info("McpToolRegistry activated");
	}

	@Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
	public void addTool(IMcpTool tool) {
		tools.add(tool);
		LOG.info("MCP tool registered: {}", tool.getName());
	}

	public void removeTool(IMcpTool tool) {
		tools.remove(tool);
		LOG.info("MCP tool unregistered: {}", tool.getName());
	}

	@Override
	public List<ToolInfo> listTools() {
		List<ToolInfo> infos = new ArrayList<ToolInfo>();
		for (IMcpTool tool : tools) {
			infos.add(new ToolInfo(tool.getName(), tool.getDescription(), tool.getInputSchema()));
		}
		return infos;
	}

	@Override
	public ToolResult callTool(String name, Map<String, String> arguments) throws UnknownToolException {
		// Json.stringify keeps each value from a caller on one line of the log.
		IMcpTool tool = find(name);
		if (tool == null) {
			LOG.warn("Unknown tool: {}", Json.stringify(name));
			throw new UnknownToolException(name);
		}
		Map<String, String> args = arguments != null ? arguments : new LinkedHashMap<String, String>();
		LOG.info("Tool call: {} args={}", name, Json.stringify(args));

		try {
			ToolResult result = tool.execute(args);
			if (result == null) {
				result = ToolResult.failure("Error: the tool '" + name + "' gave no result");
			}
			if (result.isFailure()) {
				LOG.warn("Tool call failed: {}: {}", name, Json.stringify(result.getText()));
			} else {
				LOG.debug("Tool result of {}: {}", name, Json.stringify(result.getText()));
			}
			return result;
		} catch (Exception e) {
			LOG.error("Tool call failed: {}", name, e);
			return ToolResult.failure("Error: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
		} catch (LinkageError e) {
			// For example an AbstractMethodError: the bundle of the tool has an old IMcpTool, but imports the
			// package with no version range. So OSGi could not refuse the bundle.
			LOG.error("Tool call failed: {}", name, e);
			return ToolResult.failure("Error: the tool '" + name + "' does not fit this product. A tool needs version "
				+ CONTRACT_VERSION + " of the package com.kk.pde.ds.mcp.api (" + e + ")");
		}
	}

	private IMcpTool find(String name) {
		for (IMcpTool tool : tools) {
			if (tool.getName().equals(name)) {
				return tool;
			}
		}
		return null;
	}
}
