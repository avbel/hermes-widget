package com.hermes.widget

import com.hermes.widget.render.MarkdownParser
import com.hermes.widget.render.MarkdownStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    @Test
    fun parsesDailyBriefFixtureMarkdown() {
        val raw = "• Deploy `hermes-widget` v1\n• Review *Tailscale* ACLs\n• Reply to **Alex** on PR #42"
        val parsed = MarkdownParser.parse(raw)
        assertEquals("• Deploy hermes-widget v1\n• Review Tailscale ACLs\n• Reply to Alex on PR #42", parsed.plainText)
        assertTrue(parsed.spans.any { it.style == MarkdownStyle.CODE && parsed.plainText.substring(it.start, it.end) == "hermes-widget" })
        assertTrue(parsed.spans.any { it.style == MarkdownStyle.ITALIC && parsed.plainText.substring(it.start, it.end) == "Tailscale" })
        assertTrue(parsed.spans.any { it.style == MarkdownStyle.BOLD && parsed.plainText.substring(it.start, it.end) == "Alex" })
    }

    @Test
    fun parsesBoldItalicStrikeAndEscapes() {
        val parsed = MarkdownParser.parse("***Both*** ~~old~~ \\*literal\\* hermes_widget")
        assertEquals("Both old *literal* hermes_widget", parsed.plainText)
        assertTrue(parsed.spans.any { it.style == MarkdownStyle.BOLD && parsed.plainText.substring(it.start, it.end) == "Both" })
        assertTrue(parsed.spans.any { it.style == MarkdownStyle.ITALIC && parsed.plainText.substring(it.start, it.end) == "Both" })
        assertTrue(parsed.spans.any { it.style == MarkdownStyle.STRIKE && parsed.plainText.substring(it.start, it.end) == "old" })
    }

    @Test
    fun leavesUnclosedMarkersLiteral() {
        val parsed = MarkdownParser.parse("Keep **this and `that")
        assertEquals("Keep **this and `that", parsed.plainText)
        assertTrue(parsed.spans.isEmpty())
    }
}
