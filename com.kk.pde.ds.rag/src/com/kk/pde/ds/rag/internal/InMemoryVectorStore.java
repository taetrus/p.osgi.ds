package com.kk.pde.ds.rag.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.rag.api.Chunk;
import com.kk.pde.ds.rag.api.ScoredChunk;
import com.kk.pde.ds.rag.api.SearchResult;
import com.kk.pde.ds.rag.api.VectorStore;

/**
 * Brute-force, in-memory {@link VectorStore}: linear cosine similarity over
 * {@code float[]} vectors.
 *
 * <p>Adequate for thousands of chunks and trivially correct, which is what the
 * spec asks for as a starting point. Because it sits behind {@link VectorStore},
 * a pgvector-backed implementation can replace it later without touching any
 * caller. Each vector's L2 norm is cached at insert time so a query only pays for
 * the dot products.</p>
 *
 * <p>Concurrency: reads (search) and writes (ingest) can overlap — the startup
 * auto-ingest runs on a daemon thread while queries arrive. A {@link ReentrantReadWriteLock}
 * lets many searches proceed in parallel while a batch add/remove holds the write
 * lock briefly. (The earlier {@code CopyOnWriteArrayList} copied the whole backing
 * array on every single insert, making a large ingest O(N&sup2;).)</p>
 */
@Component(service = VectorStore.class)
public class InMemoryVectorStore implements VectorStore {

	private static final Logger LOG = LoggerFactory.getLogger(InMemoryVectorStore.class);

	private static final class Entry {
		final Chunk chunk;
		final float[] vector;
		final double norm;

		Entry(Chunk chunk, float[] vector) {
			this.chunk = chunk;
			this.vector = vector;
			this.norm = l2norm(vector);
		}
	}

	private final List<Entry> entries = new ArrayList<Entry>();
	private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

	@Activate
	public void activate() {
		LOG.info("InMemoryVectorStore activated");
	}

	@Override
	public void add(Chunk chunk, float[] embedding) {
		if (chunk == null || embedding == null || embedding.length == 0) {
			return;
		}
		lock.writeLock().lock();
		try {
			entries.add(new Entry(chunk, embedding));
		} finally {
			lock.writeLock().unlock();
		}
	}

	@Override
	public void addAll(List<Chunk> chunks, List<float[]> embeddings) {
		requireVectors(chunks, embeddings);
		lock.writeLock().lock();
		try {
			for (int i = 0; i < chunks.size(); i++) {
				entries.add(new Entry(chunks.get(i), embeddings.get(i)));
			}
		} finally {
			lock.writeLock().unlock();
		}
	}

	@Override
	public int replaceSource(String documentKey, List<Chunk> chunks, List<float[]> embeddings) {
		if (documentKey == null) {
			return 0;
		}
		requireVectors(chunks, embeddings); // before the old chunks go away
		// One write lock for the remove and the add, so a search never sees the document missing.
		lock.writeLock().lock();
		try {
			int before = entries.size();
			Iterator<Entry> it = entries.iterator();
			while (it.hasNext()) {
				if (documentKey.equals(it.next().chunk.getDocumentKey())) {
					it.remove();
				}
			}
			int removed = before - entries.size();
			addAll(chunks, embeddings); // ReentrantReadWriteLock: this thread may lock again
			return removed;
		} finally {
			lock.writeLock().unlock();
		}
	}

	@Override
	public SearchResult search(float[] queryEmbedding, int topK) {
		List<ScoredChunk> results = new ArrayList<ScoredChunk>();
		int leftOut = 0;
		if (queryEmbedding == null || queryEmbedding.length == 0) {
			return new SearchResult(results, leftOut);
		}
		double queryNorm = l2norm(queryEmbedding);
		if (queryNorm == 0.0) {
			return new SearchResult(results, leftOut);
		}

		lock.readLock().lock();
		try {
			for (Entry e : entries) {
				if (e.vector.length != queryEmbedding.length) {
					leftOut++; // for example, the embedding model changed after the ingest
					continue;
				}
				if (e.norm == 0.0) {
					continue;
				}
				double dot = 0.0;
				for (int i = 0; i < queryEmbedding.length; i++) {
					dot += (double) queryEmbedding[i] * e.vector[i];
				}
				double cosine = dot / (queryNorm * e.norm);
				results.add(new ScoredChunk(e.chunk, cosine));
			}
		} finally {
			lock.readLock().unlock();
		}

		Collections.sort(results, new Comparator<ScoredChunk>() {
			@Override
			public int compare(ScoredChunk a, ScoredChunk b) {
				return Double.compare(b.getScore(), a.getScore());
			}
		});

		int limit = topK > 0 ? Math.min(topK, results.size()) : results.size();
		return new SearchResult(results.subList(0, limit), leftOut);
	}

	@Override
	public int size() {
		lock.readLock().lock();
		try {
			return entries.size();
		} finally {
			lock.readLock().unlock();
		}
	}

	@Override
	public void clear() {
		lock.writeLock().lock();
		try {
			entries.clear();
		} finally {
			lock.writeLock().unlock();
		}
	}

	/** Refuse a batch with a missing vector: the document would be stored only in part. */
	private static void requireVectors(List<Chunk> chunks, List<float[]> embeddings) {
		if (chunks.size() != embeddings.size()) {
			throw new IllegalArgumentException(embeddings.size() + " vectors for " + chunks.size() + " chunks");
		}
		for (int i = 0; i < embeddings.size(); i++) {
			if (embeddings.get(i) == null || embeddings.get(i).length == 0) {
				throw new IllegalArgumentException("no vector for " + chunks.get(i).getLocation());
			}
		}
	}

	private static double l2norm(float[] v) {
		double sum = 0.0;
		for (float x : v) {
			sum += (double) x * x;
		}
		return Math.sqrt(sum);
	}
}
