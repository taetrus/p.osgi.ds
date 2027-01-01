import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The substitute for the package registry of GitLab, for gitlab-example.ps1. It knows only the three requests of the
 * example pipeline, as the GitLab documentation describes them: "Generic packages" and "Packages API".
 */
public class GitLabPackages {
	private static final Pattern FILE = Pattern.compile("/api/v4/projects/7/packages/generic/([\\w.+-]+)/([\\w.+-]+)/([\\w.+-]+)");
	private static final Map<String, byte[]> files = new LinkedHashMap<>();

	public static void main(String[] args) throws IOException {
		// The search of GitLab also finds a name that only contains the text.
		files.put("old-release-sboms/v9/other.txt", new byte[0]);
		HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), Integer.parseInt(args[0])), 0);
		server.createContext("/", exchange -> {
			byte[] request = exchange.getRequestBody().readAllBytes();
			byte[] answer = "{}".getBytes();
			int status = 404;
			Matcher file = FILE.matcher(exchange.getRequestURI().getPath());
			if (!"test-token".equals(exchange.getRequestHeaders().getFirst("JOB-TOKEN"))) {
				status = 401;
			} else if (file.matches()) {
				String name = file.group(1) + "/" + file.group(2) + "/" + file.group(3);
				if (exchange.getRequestMethod().equals("PUT")) {
					files.put(name, request);
					status = 201;
				} else if (files.containsKey(name)) {
					answer = files.get(name);
					status = 200;
				}
			} else if (exchange.getRequestURI().getPath().equals("/api/v4/projects/7/packages")) {
				answer = list(exchange).getBytes();
				exchange.getResponseHeaders().set("Content-Type", "application/json");
				status = 200;
			}
			System.out.println(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + status);
			exchange.sendResponseHeaders(status, answer.length == 0 ? -1 : answer.length);
			exchange.getResponseBody().write(answer);
			exchange.close();
		});
		server.start();
	}

	/** Each page has one package, so that a job must read more than one page. */
	private static String list(HttpExchange exchange) {
		Map<String, String> query = new LinkedHashMap<>();
		for (String parameter : exchange.getRequestURI().getQuery().split("&")) {
			query.put(parameter.split("=")[0], parameter.split("=")[1]);
		}
		List<String> packages = new ArrayList<>();
		if (query.get("package_type").equals("generic")) {
			files.keySet().stream().map(file -> file.split("/")).filter(file -> file[0].contains(query.get("package_name")))
					.map(file -> "[{\"name\":\"" + file[0] + "\",\"version\":\"" + file[1] + "\"}]").distinct().forEach(packages::add);
		}
		int page = Integer.parseInt(query.get("page"));
		return page <= packages.size() ? packages.get(page - 1) : "[]";
	}
}
