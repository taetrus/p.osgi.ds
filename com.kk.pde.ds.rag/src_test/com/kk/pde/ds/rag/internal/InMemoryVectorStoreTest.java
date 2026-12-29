package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.kk.pde.ds.rag.api.Chunk;
import com.kk.pde.ds.rag.api.ScoredChunk;
import com.kk.pde.ds.rag.api.SearchResult;

/** Tutorial: a plain class behind an OSGi service interface needs no framework to test. */
class InMemoryVectorStoreTest {

	private final InMemoryVectorStore store = new InMemoryVectorStore();

	private static Chunk chunk(String key, int ordinal) {
		return new Chunk(key + "#" + ordinal, "text " + ordinal, "label", ordinal, "chunk " + (ordinal + 1), key);
	}

	@Test
	void searchRanksByCosineAndHonorsTopK() {
		store.add(chunk("/a", 0), new float[] { 1, 0 });
		store.add(chunk("/b", 0), new float[] { 0.7f, 0.7f });
		store.add(chunk("/c", 0), new float[] { 0, 1 });

		List<ScoredChunk> hits = store.search(new float[] { 1, 0 }, 2).getHits();

		assertEquals(2, hits.size());
		assertEquals("/a", hits.get(0).getChunk().getDocumentKey());
		assertEquals("/b", hits.get(1).getChunk().getDocumentKey());
		assertEquals(1.0, hits.get(0).getScore(), 1e-6);
	}

	@Test
	void theResultCountsTheVectorsOfADifferentLength() {
		store.add(chunk("/a", 0), new float[] { 1, 0, 0 });
		store.add(chunk("/b", 0), new float[] { 1, 0 });

		SearchResult two = store.search(new float[] { 1, 0 }, 5);
		SearchResult four = store.search(new float[] { 1, 0, 0, 0 }, 5);

		assertEquals("/b", two.getHits().get(0).getChunk().getDocumentKey());
		assertEquals(1, two.getChunksLeftOut());
		assertTrue(four.getHits().isEmpty());
		assertEquals(2, four.getChunksLeftOut());
	}

	@Test
	void replaceSourceChangesOnlyThatDocument() {
		store.addAll(Arrays.asList(chunk("/a", 0), chunk("/a", 1)), Arrays.asList(new float[] { 1 }, new float[] { 1 }));
		store.add(chunk("/b", 0), new float[] { 1 });

		store.replaceSource("/a", Arrays.asList(chunk("/a", 0)), Arrays.asList(new float[] { 1 }));

		assertEquals(2, store.size());
		int a = 0;
		for (ScoredChunk s : store.search(new float[] { 1 }, 10).getHits()) {
			if ("/a".equals(s.getChunk().getDocumentKey())) {
				a++;
			}
		}
		assertEquals(1, a);
	}

	/** A document is stored completely or not at all, also if an embedding client gives too few vectors. */
	@Test
	void aMissingVectorIsRefusedAndTheOldDocumentStays() {
		store.replaceSource("/a", Arrays.asList(chunk("/a", 0)), Arrays.asList(new float[] { 1 }));
		List<Chunk> two = Arrays.asList(chunk("/a", 0), chunk("/a", 1));

		assertThrows(IllegalArgumentException.class,
			() -> store.replaceSource("/a", two, Arrays.asList(new float[] { 1 })));
		assertThrows(IllegalArgumentException.class,
			() -> store.replaceSource("/a", two, Arrays.asList(new float[] { 1 }, null)));
		assertThrows(IllegalArgumentException.class,
			() -> store.replaceSource("/a", two, Arrays.asList(new float[] { 1 }, new float[0])));

		assertEquals(1, store.size());
	}
}
