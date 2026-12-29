package com.hermes.widget.render

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

enum class MarkdownStyle {
    BOLD,
    ITALIC,
    CODE,
    STRIKE,
}

data class MarkdownSpan(
    val start: Int,
    val end: Int,
    val style: MarkdownStyle,
)

data class ParsedMarkdown(
    val plainText: String,
    val spans: List<MarkdownSpan>,
) {
    /** Converts to ParcelableSpan-based SpannableStringBuilder safe for Android RemoteViews. */
    fun toSpannable(
        codeBackgroundColor: Int = 0x26888888,
        codeTextColor: Int? = null,
    ): SpannableStringBuilder {
        val builder = SpannableStringBuilder(plainText)
        for (span in spans) {
            if (span.start >= span.end || span.end > builder.length) continue
            val parcelableSpans: List<Any> = when (span.style) {
                MarkdownStyle.BOLD -> listOf(StyleSpan(Typeface.BOLD))
                MarkdownStyle.ITALIC -> listOf(StyleSpan(Typeface.ITALIC))
                MarkdownStyle.STRIKE -> listOf(StrikethroughSpan())
                MarkdownStyle.CODE -> buildList {
                    add(TypefaceSpan("monospace"))
                    add(BackgroundColorSpan(codeBackgroundColor))
                    if (codeTextColor != null) {
                        add(ForegroundColorSpan(codeTextColor))
                    }
                }
            }
            for (s in parcelableSpans) {
                builder.setSpan(s, span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return builder
    }

    /** Converts to Compose AnnotatedString for in-app preview rendering. */
    fun toAnnotatedString(
        codeBackgroundColor: Color = Color(0x26888888),
        codeTextColor: Color = Color.Unspecified,
    ): AnnotatedString = buildAnnotatedString {
        append(plainText)
        for (span in spans) {
            if (span.start >= span.end || span.end > plainText.length) continue
            val style = when (span.style) {
                MarkdownStyle.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                MarkdownStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                MarkdownStyle.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                MarkdownStyle.CODE -> SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = codeBackgroundColor,
                    color = codeTextColor,
                )
            }
            addStyle(style, span.start, span.end)
        }
    }
}

/**
 * Lightweight inline Markdown parser preserving whitespace and newlines, matching
 * SwiftUI's `AttributedString(markdown:, options: .inlineOnlyPreservingWhitespace)`.
 * Supports `***bold italic***`, `**bold**`, `__bold__`, `*italic*`, `_italic_`,
 * `` `code` ``, `~~strikethrough~~`, and backslash escapes.
 */
object MarkdownParser {
    fun parse(input: String): ParsedMarkdown {
        val out = StringBuilder(input.length)
        val spans = mutableListOf<MarkdownSpan>()
        parseSegment(input, 0, input.length, out, spans)
        return ParsedMarkdown(out.toString(), spans)
    }

    private fun parseSegment(
        src: String,
        start: Int,
        end: Int,
        out: StringBuilder,
        spans: MutableList<MarkdownSpan>,
    ) {
        var i = start
        while (i < end) {
            val ch = src[i]
            when {
                // Backslash escape for punctuation
                ch == '\\' && i + 1 < end && src[i + 1] in "\\`*_~[]()#" -> {
                    out.append(src[i + 1])
                    i += 2
                }
                // Inline code (verbatim, no nested parsing)
                ch == '`' -> {
                    var tickCount = 1
                    while (i + tickCount < end && src[i + tickCount] == '`') tickCount++
                    val delim = "`".repeat(tickCount)
                    val close = src.indexOf(delim, i + tickCount)
                    if (close in (i + tickCount) until end) {
                        val content = src.substring(i + tickCount, close)
                        val spanStart = out.length
                        out.append(content)
                        spans += MarkdownSpan(spanStart, out.length, MarkdownStyle.CODE)
                        i = close + tickCount
                    } else {
                        out.append(delim)
                        i += tickCount
                    }
                }
                // Strikethrough ~~text~~
                ch == '~' && i + 1 < end && src[i + 1] == '~' -> {
                    val close = findClosing(src, "~~", i + 2, end)
                    if (close != -1) {
                        val spanStart = out.length
                        parseSegment(src, i + 2, close, out, spans)
                        if (out.length > spanStart) {
                            spans += MarkdownSpan(spanStart, out.length, MarkdownStyle.STRIKE)
                        }
                        i = close + 2
                    } else {
                        out.append("~~")
                        i += 2
                    }
                }
                // ***bold italic***
                (ch == '*' || ch == '_') &&
                    i + 2 < end && src[i + 1] == ch && src[i + 2] == ch -> {
                    val marker = "$ch$ch$ch"
                    val close = findClosing(src, marker, i + 3, end)
                    if (close != -1 && close > i + 3) {
                        val spanStart = out.length
                        parseSegment(src, i + 3, close, out, spans)
                        if (out.length > spanStart) {
                            spans += MarkdownSpan(spanStart, out.length, MarkdownStyle.BOLD)
                            spans += MarkdownSpan(spanStart, out.length, MarkdownStyle.ITALIC)
                        }
                        i = close + 3
                    } else {
                        out.append(marker)
                        i += 3
                    }
                }
                // **bold** or __bold__
                (ch == '*' || ch == '_') && i + 1 < end && src[i + 1] == ch -> {
                    val marker = "$ch$ch"
                    val close = findClosing(src, marker, i + 2, end)
                    if (close != -1 && close > i + 2) {
                        val spanStart = out.length
                        parseSegment(src, i + 2, close, out, spans)
                        if (out.length > spanStart) {
                            spans += MarkdownSpan(spanStart, out.length, MarkdownStyle.BOLD)
                        }
                        i = close + 2
                    } else {
                        out.append(marker)
                        i += 2
                    }
                }
                // *italic* or _italic_ (avoid intraword underscores like hermes_widget)
                ch == '*' || (ch == '_' && isWordBoundaryBefore(src, i)) -> {
                    val close = findSingleClosing(src, ch, i + 1, end)
                    if (close != -1 && close > i + 1) {
                        val spanStart = out.length
                        parseSegment(src, i + 1, close, out, spans)
                        if (out.length > spanStart) {
                            spans += MarkdownSpan(spanStart, out.length, MarkdownStyle.ITALIC)
                        }
                        i = close + 1
                    } else {
                        out.append(ch)
                        i += 1
                    }
                }
                else -> {
                    out.append(ch)
                    i += 1
                }
            }
        }
    }

    private fun isWordBoundaryBefore(src: String, index: Int): Boolean {
        if (index == 0) return true
        val prev = src[index - 1]
        return !prev.isLetterOrDigit()
    }

    private fun isWordBoundaryAfter(src: String, index: Int, end: Int): Boolean {
        if (index + 1 >= end) return true
        val next = src[index + 1]
        return !next.isLetterOrDigit()
    }

    private fun findClosing(src: String, marker: String, from: Int, end: Int): Int {
        var idx = from
        while (idx <= end - marker.length) {
            if (src[idx] == '\\') {
                idx += 2
                continue
            }
            if (src[idx] == '`') {
                val tickClose = src.indexOf('`', idx + 1)
                if (tickClose in (idx + 1) until end) {
                    idx = tickClose + 1
                    continue
                }
            }
            if (src.startsWith(marker, idx)) {
                return idx
            }
            idx++
        }
        return -1
    }

    private fun findSingleClosing(src: String, ch: Char, from: Int, end: Int): Int {
        var idx = from
        while (idx < end) {
            if (src[idx] == '\\') {
                idx += 2
                continue
            }
            if (src[idx] == '`') {
                val tickClose = src.indexOf('`', idx + 1)
                if (tickClose in (idx + 1) until end) {
                    idx = tickClose + 1
                    continue
                }
            }
            if (src[idx] == ch) {
                val prevIsSame = idx > from && src[idx - 1] == ch
                val nextIsSame = idx + 1 < end && src[idx + 1] == ch
                val validBoundary = ch != '_' || isWordBoundaryAfter(src, idx, end)
                if (!prevIsSame && !nextIsSame && validBoundary && !src[idx - 1].isWhitespace()) {
                    return idx
                }
            }
            idx++
        }
        return -1
    }
}
