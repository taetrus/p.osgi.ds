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

import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.rag.api.Chunk;
import com.kk.pde.ds.rag.api.DocumentIngestionService;
import com.kk.pde.ds.rag.api.IngestResult;
import com.kk.pde.ds.rag.api.ScoredChunk;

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
		public List<ScoredChunk> search(String query, int topK) {
			lastTopK = topK;
			return hits;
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

	@Test
	void topKAboveTheMaximumIsClampedTo20() {
		FakeIngestion ing = new FakeIngestion();

		run(tool(ing), "q", "50");

		assertEquals(20, ing.lastTopK);
	}

	@Test
	void missingOrBadTopKUsesTheDefault() {
		FakeIngestion ing = new FakeIngestion();
		run(tool(ing), "q", null);
		assertEquals(5, ing.lastTopK);
		run(tool(ing), "q", "abc");
		assertEquals(5, ing.lastTopK);
		run(tool(ing), "q", "0");
		assertEquals(5, ing.lastTopK);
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
