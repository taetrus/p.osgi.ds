package com.kk.pde.ds.rag.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.kk.pde.ds.rag.api.DocumentParser;
import com.kk.pde.ds.rag.api.EmbeddingClient;
import com.kk.pde.ds.rag.api.OcrEngine;

/**
 * Small fakes for the RAG tests. They need no network, no embedding model and no Tesseract.
 */
public final class Fakes {

	private Fakes() {
	}

	/**
	 * A bag-of-words "embedding": each word adds 1 to one of 64 buckets. Two texts that share
	 * words get a high cosine score. That is enough to test ranking without a model.
	 */
	public static final class WordEmbeddings implements EmbeddingClient {
		int passageCalls;

		@Override
		public float[] embedQuery(String query) {
			return vector(query);
		}

		@Override
		public List<float[]> embedPassages(List<String> passages) {
			passageCalls++;
			List<float[]> out = new ArrayList<float[]>();
			for (String p : passages) {
				out.add(vector(p));
			}
			return out;
		}

		static float[] vector(String text) {
			float[] v = new float[64];
			for (String w : text.toLowerCase(Locale.ROOT).split("\\W+")) {
				if (!w.isEmpty()) {
					v[Math.floorMod(w.hashCode(), 64)] += 1f;
				}
			}
			return v;
		}
	}

	/** Reads each file as UTF-8 text. Accepts .txt and .md. */
	public static class TextParser implements DocumentParser {
		@Override
		public boolean supports(Path file) {
			String n = file.getFileName().toString();
			return n.endsWith(".txt") || n.endsWith(".md");
		}

		@Override
		public String extractText(Path file) throws IOException {
			return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
		}
	}

	/** An OCR engine that is available, returns a fixed text and records each image. */
	static final class FixedOcr implements OcrEngine {
		final String text;
		final List<byte[]> images = new ArrayList<byte[]>();

		FixedOcr(String text) {
			this.text = text;
		}

		@Override
		public boolean isAvailable() {
			return true;
		}

		@Override
		public String ocr(byte[] encodedImage) {
			images.add(encodedImage);
			return text;
		}
	}
}
