package com.kk.pde.ds.rag.internal;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.ModelEndpointException;
import com.kk.pde.ds.openrouter.SavedSettings;
import com.kk.pde.ds.rag.api.EmbeddingClient;
import com.kk.pde.ds.rag.api.EmbeddingException;

/**
 * {@link EmbeddingClient} for an OpenAI-compatible {@code /v1/embeddings} endpoint.
 *
 * <p>{@link ModelEndpoint} owns the API key, the base URL, the HTTP exchange and the failures. This
 * class knows only the JSON of an embedding request, the embedding model and its prefixes.</p>
 *
 * <p>The embedding model defaults to {@code intfloat/multilingual-e5-large} and
 * applies E5 role prefixes ("query:" / "passage:"), both overridable. For a model
 * that does not use prefixes (e.g. qwen3-embedding), blank the prefixes via
 * {@code -Drag.embedding.query.prefix=} / {@code -Drag.embedding.passage.prefix=}.</p>
 */
@Component(service = EmbeddingClient.class)
public class OpenAiEmbeddingClient implements EmbeddingClient {

	private static final Logger LOG = LoggerFactory.getLogger(OpenAiEmbeddingClient.class);

	private static final String DEFAULT_MODEL = "intfloat/multilingual-e5-large";
	private static final String DEFAULT_QUERY_PREFIX = "query: ";
	private static final String DEFAULT_PASSAGE_PREFIX = "passage: ";

	/** Keep request bodies modest; embed passages in batches of this size. */
	private static final int BATCH_SIZE = 16;

	/** The name of this application for the model endpoint. */
	private static final String TITLE = "OSGi RAG";

	private final File settingsFile;
	private String model;
	private String queryPrefix;
	private String passagePrefix;

	public OpenAiEmbeddingClient() {
		this(SavedSettings.FILE);
	}

	/** Use a specific settings file. Package-private so that a test can use a temporary file. */
	OpenAiEmbeddingClient(File settingsFile) {
		this.settingsFile = settingsFile;
	}

	@Activate
	public void activate() {
		this.model = resolve("openrouter.embeddings.model", "OPENROUTER_EMBEDDINGS_MODEL", DEFAULT_MODEL);
		this.queryPrefix = System.getProperty("rag.embedding.query.prefix", DEFAULT_QUERY_PREFIX);
		this.passagePrefix = System.getProperty("rag.embedding.passage.prefix", DEFAULT_PASSAGE_PREFIX);
		LOG.info("OpenAiEmbeddingClient activated (model={})", model);
	}

	@Override
	public float[] embedQuery(String query) throws EmbeddingException {
		return embed(endpoint(), Collections.singletonList(queryPrefix + query)).get(0);
	}

	@Override
	public List<float[]> embedPassages(List<String> passages) throws EmbeddingException {
		List<float[]> out = new ArrayList<float[]>();
		if (passages == null || passages.isEmpty()) {
			return out;
		}
		ModelEndpoint endpoint = endpoint();
		for (int start = 0; start < passages.size(); start += BATCH_SIZE) {
			int end = Math.min(start + BATCH_SIZE, passages.size());
			List<String> batch = new ArrayList<String>(end - start);
			for (int i = start; i < end; i++) {
				batch.add(passagePrefix + passages.get(i));
			}
			out.addAll(embed(endpoint, batch));
		}
		return out;
	}

	// ---- core --------------------------------------------------------------

	/**
	 * A new endpoint for each query and for each file. So a setting that the user saves applies to the next
	 * one, without a restart. All batches of one file use the same endpoint, because vectors of two endpoints
	 * do not fit together.
	 */
	private ModelEndpoint endpoint() {
		return new ModelEndpoint(SavedSettings.read(settingsFile));
	}

	/** One request. Gives one vector for each input, or throws. */
	private List<float[]> embed(ModelEndpoint endpoint, List<String> inputs) throws EmbeddingException {
		Object answer;
		try {
			answer = endpoint.post("/embeddings", TITLE, buildRequest(inputs));
		} catch (ModelEndpointException e) {
			// 400: for example too many tokens. 413: the request is too large. All others are not about the inputs.
			throw new EmbeddingException(e.getMessage(), e.getStatus() == 400 || e.getStatus() == 413);
		}
		try {
			return parseEmbeddings(answer, inputs.size());
		} catch (RuntimeException e) {
			throw new EmbeddingException("the model endpoint gave no usable answer: " + e.getMessage());
		}
	}

	private String buildRequest(List<String> inputs) {
		StringBuilder sb = new StringBuilder("{");
		sb.append("\"model\":\"").append(Json.escape(model)).append("\",");
		sb.append("\"input\":[");
		for (int i = 0; i < inputs.size(); i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append('"').append(Json.escape(inputs.get(i))).append('"');
		}
		sb.append("]}");
		return sb.toString();
	}

	private static List<float[]> parseEmbeddings(Object answer, int expected) {
		List<Object> data = Json.asList(Json.get(answer, "data"));
		if (data == null) {
			throw new IllegalStateException("no 'data' field");
		}
		// Place each vector at its reported "index" rather than trusting array order.
		// The OpenAI embeddings contract guarantees an index per entry; honoring it
		// keeps chunks aligned with their vectors even if the server reorders or drops
		// entries. Any gap or out-of-range index fails the whole batch rather than
		// silently mis-storing.
		float[][] slots = new float[expected][];
		for (Object item : data) {
			Map<String, Object> entry = Json.asObject(item);
			if (entry == null) {
				throw new IllegalStateException("data entry is not an object");
			}
			Object idxVal = entry.get("index");
			if (!(idxVal instanceof Number)) {
				throw new IllegalStateException("data entry missing numeric 'index'");
			}
			int index = ((Number) idxVal).intValue();
			if (index < 0 || index >= expected) {
				throw new IllegalStateException("embedding index " + index + " out of range [0," + expected + ")");
			}
			if (slots[index] != null) {
				throw new IllegalStateException("duplicate embedding index " + index);
			}
			List<Object> vec = Json.asList(entry.get("embedding"));
			if (vec == null) {
				throw new IllegalStateException("missing 'embedding' in data entry");
			}
			if (vec.isEmpty()) {
				throw new IllegalStateException("empty embedding for index " + index);
			}
			float[] arr = new float[vec.size()];
			for (int k = 0; k < vec.size(); k++) {
				arr[k] = ((Number) vec.get(k)).floatValue();
			}
			slots[index] = arr;
		}
		List<float[]> result = new ArrayList<float[]>(expected);
		for (int i = 0; i < expected; i++) {
			if (slots[i] == null) {
				throw new IllegalStateException("missing embedding for index " + i
					+ " (got " + data.size() + " of " + expected + ")");
			}
			result.add(slots[i]);
		}
		return result;
	}

	private static String resolve(String sysProp, String envVar, String def) {
		String v = System.getProperty(sysProp, "");
		if (!v.isEmpty()) {
			return v;
		}
		String env = System.getenv(envVar);
		return (env != null && !env.isEmpty()) ? env : def;
	}
}
