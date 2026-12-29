package com.kk.pde.ds.rag.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.rag.api.Chunk;
import com.kk.pde.ds.rag.api.DocumentIngestionService;
import com.kk.pde.ds.rag.api.IngestResult;
import com.kk.pde.ds.rag.api.ScoredChunk;
import com.kk.pde.ds.rag.api.SearchResult;

/** Tutorial: test an {@code IMcpTool} through {@code execute(Map)} with a fake service. */
class DocumentSearchToolTest {

	private final Locale original = Locale.getDefault();

	@AfterEach
	void restoreLocale() {
		Locale.setDefault(original);
	}

	/** Records the requested top_k and returns the hits: one hit by default. */
	static class FakeIngestion implements DocumentIngestionService {
		int lastTopK;
		List<ScoredChunk> hits = new ArrayList<ScoredChunk>();

		FakeIngestion() {
			hit("Some text.", "a.txt", 1);
		}

		void hit(String text, String source, int number) {
			hits.add(new ScoredChunk(new Chunk(source + "#" + number, text, source, number - 1, "chunk " + number), 0.8734));
		}

		@Override
		public IngestResult ingestPath(String path) {
			return null;
		}

		@Override
		public SearchResult search(String query, int topK) {
			lastTopK = topK;
			return new SearchResult(hits, 0);
		}

		@Override
		public int chunkCount() {
			return 1;
		}
	}

	private static ToolResult run(DocumentSearchTool tool, String query, String topK) {
		Map<String, String> args = new HashMap<String, String>();
		args.put("query", query);
		if (topK != null) {
			args.put("top_k", topK);
		}
		return tool.execute(args);
	}

	private static DocumentSearchTool tool(FakeIngestion ing) {
		DocumentSearchTool tool = new DocumentSearchTool();
		tool.setIngestion(ing);
		return tool;
	}

	/** The number of passages that the tool asks for. A JSON number also comes as a text: 5.0 for 5 in some clients. */
	@ParameterizedTest
	@CsvSource({ "7,7", "7.0,7", "20,20", "50,20", "99999999999999999999,20", "1,1", "0,5", "-3,5", "' ',5", ",5" })
	void topKHasALowerAndAnUpperLimit(String topK, int expected) {
		FakeIngestion ing = new FakeIngestion();

		ToolResult result = run(tool(ing), "q", topK);

		assertFalse(result.isFailure(), result.getText());
		assertEquals(expected, ing.lastTopK);
	}

	/** Before the change, the search used the default, and the caller did not see the mistake. */
	@ParameterizedTest
	@ValueSource(strings = { "abc", "5.5", "5d", "NaN", "[5]" })
	void aTopKThatIsNotAnIntegerIsAFailure(String topK) {
		FakeIngestion ing = new FakeIngestion();

		ToolResult result = run(tool(ing), "q", topK);

		assertEquals("Error: 'top_k' must be an integer, not '" + topK + "'", result.getText());
		assertTrue(result.isFailure());
		assertEquals(0, ing.lastTopK, "no search");
	}

	/** The sources come from the documents of the hits, not from the text of a passage. */
	@Test
	void theSourcesAreTheDocumentsOfTheHitsEachOneTime() {
		FakeIngestion ing = new FakeIngestion();
		ing.hit("References\n[3] Smith, J. A study of caching.", "b.pdf", 7);
		ing.hit("More text.", "a.txt", 2);

		ToolResult result = run(tool(ing), "q", null);

		assertEquals(Arrays.asList("a.txt", "b.pdf"), result.getSources());
		assertTrue(result.getText().contains("[3] Smith, J."), "the model still gets the passage");
	}

	/** In a German or Turkish locale, String.format("%.3f") writes "0,873". */
	@Test
	void scoreUsesADecimalPointInEveryLocale() {
		Locale.setDefault(Locale.GERMANY);

		String out = run(tool(new FakeIngestion()), "q", null).getText();

		assertTrue(out.contains("(score 0.873)"), out);
	}

	@Test
	void emptyKnowledgeBaseSaysSo() {
		FakeIngestion empty = new FakeIngestion() {
			@Override
			public int chunkCount() {
				return 0;
			}
		};

		ToolResult result = run(tool(empty), "q", null);

		assertTrue(result.getText().startsWith("The document knowledge base is empty"), result.getText());
		assertFalse(result.isFailure(), "an empty document store is not a failure");
	}

	@Test
	void nothingFoundIsNotAFailure() {
		FakeIngestion ing = new FakeIngestion();
		ing.hits.clear();

		ToolResult result = run(tool(ing), "q", null);

		assertEquals("No relevant passages found for: q", result.getText());
		assertFalse(result.isFailure());
		assertEquals(Collections.emptyList(), result.getSources());
	}

	@Test
	void aMissingQueryIsAFailure() {
		ToolResult result = run(tool(new FakeIngestion()), " ", null);

		assertEquals("Error: 'query' is required", result.getText());
		assertTrue(result.isFailure());
	}
}
