package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.text.SimpleAttributeSet;

import org.junit.jupiter.api.Test;

/**
 * Tier-1 tests of {@link MarkdownStyler#parseMarkdown}. The method needs no screen and no
 * event thread: it only turns Markdown into a list of text segments with attributes. The
 * tests join the segment texts and check what the chat window would show.
 */
class MarkdownStylerTest {

    private static String render(String markdown) {
        StringBuilder sb = new StringBuilder();
        for (MarkdownStyler.StyledSegment seg : MarkdownStyler.parseMarkdown(markdown, new SimpleAttributeSet())) {
            sb.append(seg.text);
        }
        return sb.toString();
    }

    @Test
    void keepsPlainText() {
        assertEquals("Hello", render("Hello").trim());
    }

    /** An image has no title in most Markdown. Show its alt text, not "[null]". */
    @Test
    void showsTheAltTextOfAnImage() {
        String text = render("![the logo](logo.png)");

        assertTrue(text.contains("[the logo]"), text);
        assertFalse(text.contains("null"), text);
    }

    @Test
    void showsTheAddressOfAnImageWithNoAltText() {
        String text = render("![](logo.png)");

        assertTrue(text.contains("[logo.png]"), text);
    }
}
