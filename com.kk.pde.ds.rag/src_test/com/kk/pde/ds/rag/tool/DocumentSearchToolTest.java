package com.kk.pde.ds.rag.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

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

	/** Records the requested top_k and returns one hit. */
	static class FakeIngestion implements DocumentIngestionService {
		int lastTopK;

		@Override
		public IngestResult ingestPath(String path) {
			return null;
		}

		@Override
		public List<ScoredChunk> search(String query, int topK) {
			lastTopK = topK;
			List<ScoredChunk> hits = new ArrayList<ScoredChunk>();
			hits.add(new ScoredChunk(new Chunk("k#0", "Some text.", "a.txt", 0, "chunk 1"), 0.8734));
			return hits;
		}

		@Override
		public int chunkCount() {
			return 1;
		}
	}

	private static String run(DocumentSearchTool tool, String query, String topK) {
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

	/** In a German or Turkish locale, String.format("%.3f") writes "0,873". */
	@Test
	void scoreUsesADecimalPointInEveryLocale() {
		Locale.setDefault(Locale.GERMANY);

		String out = run(tool(new FakeIngestion()), "q", null);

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

		String out = run(tool(empty), "q", null);

		assertTrue(out.startsWith("The document knowledge base is empty"), out);
	}
}
