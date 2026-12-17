package com.kk.pde.ds.rag.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.rag.api.OcrEngine;

/**
 * Tutorial: test a parser with files that the test makes itself. PDFBox writes the PDFs,
 * and {@link ZipOutputStream} writes the Office files. A fake OCR engine replaces Tesseract.
 */
class MultiFormatDocumentParserTest {

	@TempDir
	Path tmp;

	@AfterEach
	void clearProperties() {
		System.clearProperty("rag.ocr.dpi");
	}

	private static final OcrEngine NO_OCR = new OcrEngine() {
		@Override
		public boolean isAvailable() {
			return false;
		}

		@Override
		public String ocr(byte[] encodedImage) {
			throw new AssertionError("OCR is not available");
		}
	};

	private static MultiFormatDocumentParser parser(OcrEngine ocr) {
		MultiFormatDocumentParser p = new MultiFormatDocumentParser();
		p.setOcr(ocr);
		p.activate();
		return p;
	}

	private Path write(String name, String text) throws IOException {
		return Files.write(tmp.resolve(name), text.getBytes(StandardCharsets.UTF_8));
	}

	private Path zip(String name, String[][] entries) throws IOException {
		Path file = tmp.resolve(name);
		OutputStream out = Files.newOutputStream(file);
		ZipOutputStream zip = new ZipOutputStream(out);
		for (String[] e : entries) {
			zip.putNextEntry(new ZipEntry(e[0]));
			zip.write(e[1].getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		zip.close();
		return file;
	}

	private static String para(String text) {
		return "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>";
	}

	private static String slide(String text) {
		return "<p:sld><a:p><a:r><a:t>" + text + "</a:t></a:r></a:p></p:sld>";
	}

	@Test
	void htmlTagsGoAndEntitiesAreDecoded() throws IOException {
		Path f = write("page.html", "<html><body><p>Fish &amp; chips &lt;3</p></body></html>");

		assertEquals("Fish & chips <3", parser(NO_OCR).extractText(f).trim());
	}

	/** U+1F600 needs two Java chars. Before the change, the parser cut it to one bad char. */
	@Test
	void numericEntityAboveFFFFIsDecoded() throws IOException {
		Path f = write("smile.html", "<p>Smile &#x1F600; and &#128512;</p>");

		assertEquals("Smile \uD83D\uDE00 and \uD83D\uDE00", parser(NO_OCR).extractText(f).trim());
	}

	@Test
	void docxParagraphsBecomeLines() throws IOException {
		Path f = zip("a.docx", new String[][] { { "word/document.xml", "<w:document><w:body>"
			+ para("First line") + para("Second &amp; last") + "</w:body></w:document>" } });

		String text = parser(NO_OCR).extractText(f);

		assertTrue(text.contains("First line"), text);
		assertTrue(text.contains("Second & last"), text);
		assertTrue(text.indexOf("First") < text.indexOf("Second"), text);
	}

	@Test
	void pptxSlidesComeInNumberOrder() throws IOException {
		Path f = zip("deck.pptx", new String[][] {
			{ "ppt/slides/slide10.xml", slide("Ten") },
			{ "ppt/slides/slide2.xml", slide("Two") },
			{ "ppt/slides/slide1.xml", slide("One") } });

		String text = parser(NO_OCR).extractText(f);

		assertTrue(text.indexOf("One") < text.indexOf("Two") && text.indexOf("Two") < text.indexOf("Ten"), text);
	}

	/** Many small entries can still add up to a zip bomb. */
	@Test
	void officeFileAboveTheTotalLimitIsRefused() throws IOException {
		Path f = zip("big.pptx", new String[][] {
			{ "ppt/slides/slide1.xml", slide(repeat('x', 600)) },
			{ "ppt/slides/slide2.xml", slide(repeat('y', 600)) } });
		MultiFormatDocumentParser p = parser(NO_OCR);
		p.maxOoxmlBytes = 1000;

		IOException e = assertThrows(IOException.class, () -> p.extractText(f));

		assertTrue(e.getMessage().contains("limit"), e.getMessage());
	}

	@Test
	void fileAboveTheSizeLimitIsRefused() throws IOException {
		Path f = write("big.txt", repeat('z', 100));
		MultiFormatDocumentParser p = parser(NO_OCR);
		p.maxFileBytes = 10;

		IOException e = assertThrows(IOException.class, () -> p.extractText(f));

		assertTrue(e.getMessage().contains("limit"), e.getMessage());
	}

	private static String repeat(char c, int n) {
		StringBuilder sb = new StringBuilder(n);
		for (int i = 0; i < n; i++) {
			sb.append(c);
		}
		return sb.toString();
	}

	/**
	 * Make a one-page PDF. The bundle imports only some PDFBox packages, and Tycho applies
	 * the same access rules to the tests. Thus the page, the font and the text are plain
	 * COS objects here, not {@code PDRectangle} or {@code PDType1Font}.
	 */
	private Path pdf(String name, int width, int height, String text, boolean selfReferringForm) throws IOException {
		PDDocument doc = new PDDocument();
		try {
			PDPage page = new PDPage();
			COSArray box = new COSArray();
			box.add(COSInteger.get(0));
			box.add(COSInteger.get(0));
			box.add(COSInteger.get(width));
			box.add(COSInteger.get(height));
			page.getCOSObject().setItem(COSName.MEDIA_BOX, box);
			PDResources res = new PDResources();
			page.setResources(res);
			doc.addPage(page);
			if (text != null) {
				COSDictionary font = new COSDictionary();
				font.setItem(COSName.TYPE, COSName.FONT);
				font.setItem(COSName.SUBTYPE, COSName.TYPE1);
				font.setItem(COSName.BASE_FONT, COSName.getPDFName("Helvetica"));
				COSDictionary fonts = new COSDictionary();
				fonts.setItem(COSName.getPDFName("F1"), font);
				res.getCOSObject().setItem(COSName.FONT, fonts);
				COSStream content = doc.getDocument().createCOSStream();
				OutputStream out = content.createOutputStream();
				out.write(("BT /F1 12 Tf 20 " + (height - 30) + " Td (" + text + ") Tj ET")
					.getBytes(StandardCharsets.US_ASCII));
				out.close();
				page.getCOSObject().setItem(COSName.CONTENTS, content);
			}
			if (selfReferringForm) {
				PDFormXObject form = new PDFormXObject(doc);
				PDResources formRes = new PDResources();
				form.setResources(formRes);
				formRes.add(form); // the form lists itself as a resource
				res.add(form);
			}
			Path file = tmp.resolve(name);
			doc.save(file.toFile());
			return file;
		} finally {
			doc.close();
		}
	}

	@Test
	void pdfTextLayerIsReadWithoutOcr() throws IOException {
		Path f = pdf("t.pdf", 595, 842, "Hello from the text layer", false);

		assertEquals("Hello from the text layer", parser(NO_OCR).extractText(f).trim());
	}

	/**
	 * A page with less than 16 characters goes to OCR. Before the change, the parser lost
	 * the short text when OCR found nothing.
	 */
	@Test
	void shortPageTextStaysWhenOcrFindsNothing() throws IOException {
		Path f = pdf("short.pdf", 298, 420, "Total: 42", false);
		System.setProperty("rag.ocr.dpi", "20");

		String text = parser(new Fakes.FixedOcr("")).extractText(f);

		assertEquals("Total: 42", text.trim());
	}

	/** At 72 DPI, a 2000 × 2000 pt page is 4 million pixels. The limit makes the image smaller. */
	@Test
	void largePageIsRenderedBelowThePixelLimit() throws IOException {
		Path f = pdf("huge.pdf", 2000, 2000, null, false);
		System.setProperty("rag.ocr.dpi", "72");
		Fakes.FixedOcr ocr = new Fakes.FixedOcr("scanned");
		MultiFormatDocumentParser p = parser(ocr);
		p.maxRenderPixels = 1000000;

		assertEquals("scanned", p.extractText(f).trim());

		BufferedImage img = ImageIO.read(new ByteArrayInputStream(ocr.images.get(0)));
		long pixels = (long) img.getWidth() * img.getHeight();
		assertTrue(pixels <= 1000000, "rendered " + img.getWidth() + " x " + img.getHeight());
	}

	/** Before the change, a form that lists itself gave a StackOverflowError. */
	@Test
	void selfReferringFormDoesNotRecurseForever() throws IOException {
		Path f = pdf("loop.pdf", 595, 842, "This page has enough text to skip OCR.", true);

		String text = parser(new Fakes.FixedOcr("never")).extractText(f);

		assertEquals("This page has enough text to skip OCR.", text.trim());
	}
}
