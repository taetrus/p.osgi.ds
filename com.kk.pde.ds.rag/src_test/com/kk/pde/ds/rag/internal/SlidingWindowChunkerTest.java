package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kk.pde.ds.rag.api.Chunk;

/**
 * Tutorial: test a component that reads system properties in {@code activate()}.
 *
 * <p>No system property is set here, so {@code activate()} uses the defaults:
 * 400 tokens × 4 characters = a window of 1600 characters, and 50 × 4 = an overlap of 200.</p>
 */
class SlidingWindowChunkerTest {

	private SlidingWindowChunker chunker;

	@BeforeEach
	void setUp() {
		chunker = new SlidingWindowChunker();
		chunker.activate();
	}

	private static String repeat(char c, int n) {
		StringBuilder sb = new StringBuilder(n);
		for (int i = 0; i < n; i++) {
			sb.append(c);
		}
		return sb.toString();
	}

	@Test
	void shortTextIsOneChunkWithSourceAndLocation() {
		List<Chunk> chunks = chunker.chunk("First paragraph.\n\nSecond paragraph.", "notes.md");

		assertEquals(1, chunks.size());
		Chunk c = chunks.get(0);
		assertEquals("First paragraph. Second paragraph.", c.getText());
		assertEquals("notes.md", c.getSource());
		assertEquals("notes.md (chunk 1)", c.getCitation());
	}

	@Test
	void emptyOrNullTextGivesNoChunks() {
		assertTrue(chunker.chunk(null, "x").isEmpty());
		assertTrue(chunker.chunk(" \n\n \n", "x").isEmpty());
	}

	@Test
	void eachChunkStaysInsideTheWindow() {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < 100; i++) {
			text.append("Paragraph number ").append(i).append(" has a few words in it.\n\n");
		}

		List<Chunk> chunks = chunker.chunk(text.toString(), "long.txt");

		assertTrue(chunks.size() > 1, "expected more than one chunk");
		for (Chunk c : chunks) {
			assertTrue(c.getText().length() <= 1600, "chunk too long: " + c.getText().length());
		}
	}

	/**
	 * The overlap is 200 characters. A segment of 1400 characters is too long to repeat as
	 * overlap. Before the change, the chunker repeated it in full as a chunk of its own.
	 */
	@Test
	void aLongSegmentIsNotRepeatedAsOverlap() {
		String a = repeat('a', 100);
		String b = repeat('b', 1400);
		String c = repeat('c', 1400);

		List<Chunk> chunks = chunker.chunk(a + "\n\n" + b + "\n\n" + c, "doc.txt");

		int withB = 0;
		for (Chunk ch : chunks) {
			if (ch.getText().contains(b)) {
				withB++;
			}
		}
		assertEquals(1, withB, "segment b is in " + withB + " chunks");
		assertEquals(2, chunks.size());
	}

	@Test
	void shortSegmentsAreRepeatedAsOverlap() {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < 40; i++) {
			text.append("Sentence ").append(i).append(repeat('x', 80)).append("\n\n");
		}

		List<Chunk> chunks = chunker.chunk(text.toString(), "doc.txt");

		assertTrue(chunks.size() > 1);
		String first = chunks.get(0).getText();
		String lastSegmentOfFirst = first.substring(first.lastIndexOf("Sentence "));
		assertTrue(chunks.get(1).getText().contains(lastSegmentOfFirst), "no overlap");
	}
}
