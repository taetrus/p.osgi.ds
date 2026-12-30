package com.kk.pde.ds.mcp.server.tools;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.ToolResult;

@Component(service = IMcpTool.class)
public class HttpFetchTool implements IMcpTool {

	private static final Logger LOG = LoggerFactory.getLogger(HttpFetchTool.class);
	private static final int MAX_RESPONSE_CHARS = 4096;

	@Activate
	public void activate() {
		LOG.info("HttpFetchTool activated");
	}

	@Override
	public String getName() {
		return "http_fetch";
	}

	@Override
	public String getDescription() {
		return "Fetches a URL and returns the response body (text, max 4KB). Does not follow redirects.";
	}

	@Override
	public String getInputSchema() {
		return "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\",\"description\":\"URL to fetch (HTTP or HTTPS only)\"}},\"required\":[\"url\"]}";
	}

	@Override
	public ToolResult execute(Map<String, String> arguments) {
		String urlStr = arguments.get("url");
		if (urlStr == null || urlStr.isEmpty()) {
			return ToolResult.failure("Error: url is required");
		}

		// Security: only allow HTTP(S)
		if (!urlStr.toLowerCase().startsWith("http://") && !urlStr.toLowerCase().startsWith("https://")) {
			return ToolResult.failure("Error: only http:// and https:// URLs are allowed");
		}

		HttpURLConnection conn = null;
		int status = 0; // 0: no answer yet
		try {
			URL url = new URL(urlStr);
			conn = (HttpURLConnection) url.openConnection();
			conn.setRequestMethod("GET");
			// A redirect could lead to a URL that the caller did not give (for example an
			// internal address). Report it and stop: see SECURITY.md, checklist item 7.
			conn.setInstanceFollowRedirects(false);
			conn.setConnectTimeout(5000);
			conn.setReadTimeout(5000);
			conn.setRequestProperty("User-Agent", "OSGi-MCP-HttpFetch/1.0");

			status = conn.getResponseCode();
			if (status < 0) {
				throw new IOException("the server does not use HTTP"); // the JDK gives no exception for this
			}
			if (status >= 300 && status < 400) {
				String location = conn.getHeaderField("Location");
				return ToolResult.ok("HTTP " + status + " (redirect not followed)"
					+ (location != null ? "\nLocation: " + location : ""));
			}
			java.io.InputStream stream = (status >= 200 && status < 300)
				? conn.getInputStream() : conn.getErrorStream();
			if (stream == null) {
				// Error response with no body — getErrorStream() is null here; avoid NPE.
				return ToolResult.ok("HTTP " + status + " (no body)");
			}
			BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));

			StringBuilder sb = new StringBuilder();
			char[] buf = new char[1024];
			int totalRead = 0;
			int read;
			while ((read = reader.read(buf)) != -1 && totalRead < MAX_RESPONSE_CHARS) {
				int toAppend = Math.min(read, MAX_RESPONSE_CHARS - totalRead);
				sb.append(buf, 0, toAppend);
				totalRead += toAppend;
			}
			reader.close();

			String truncated = totalRead >= MAX_RESPONSE_CHARS ? " (truncated at 4KB)" : "";
			return ToolResult.ok("HTTP " + status + truncated + ":\n" + sb.toString());

		} catch (IOException e) {
			if (status > 0) {
				// The server answered, so this is not a failure. Only the body is not complete.
				return ToolResult.ok("HTTP " + status + " (body not complete: " + e.getMessage() + ")");
			}
			return ToolResult.failure("Error fetching " + urlStr + ": " + e.getMessage());
		} finally {
			if (conn != null) conn.disconnect();
		}
	}
}
