package com.hermes.widget.render

import com.hermes.widget.core.model.WidgetNode
import com.hermes.widget.core.model.WidgetOverflowMode
import kotlin.math.ceil

data class OverflowResolution(
    val scale: Float,
    val clipped: Boolean,
)

/**
 * Mirrors `WidgetOverflowPolicy` from Swift (`LiquidGlassWidgetView.swift`):
 * `auto` scales down to 0.80x, `fit` down to 0.50x, `truncate` stays at 1.0x.
 */
object OverflowScaler {
    fun scaleSteps(mode: WidgetOverflowMode): List<Float> = when (mode) {
        WidgetOverflowMode.AUTO -> listOf(1.0f, 0.90f, 0.80f)
        WidgetOverflowMode.FIT -> listOf(1.0f, 0.90f, 0.80f, 0.70f, 0.60f, 0.50f)
        WidgetOverflowMode.TRUNCATE -> listOf(1.0f)
    }

    fun resolve(
        naturalHeightDp: Float,
        availableHeightDp: Float,
        mode: WidgetOverflowMode,
    ): OverflowResolution {
        val steps = scaleSteps(mode)
        for (step in steps) {
            if (naturalHeightDp * step <= availableHeightDp) {
                return OverflowResolution(scale = step, clipped = false)
            }
        }
        return OverflowResolution(scale = steps.last(), clipped = true)
    }

    fun chooseScale(
        node: WidgetNode,
        availableWidthDp: Float,
        availableHeightDp: Float,
        mode: WidgetOverflowMode,
    ): OverflowResolution {
        val estimated = estimateHeightDp(node, availableWidthDp)
        return resolve(estimated, availableHeightDp, mode)
    }

    fun estimateHeightDp(node: WidgetNode, widthDp: Float): Float {
        val safeW = widthDp.coerceAtLeast(48f)
        return when (node) {
            is WidgetNode.VStack -> {
                val pad = (node.padding ?: 0.0).toFloat() * 2f
                val spacing = (node.spacing ?: 6.0).toFloat()
                val innerW = (safeW - pad).coerceAtLeast(24f)
                val childrenH = node.children.sumOf { estimateHeightDp(it, innerW).toDouble() }.toFloat()
                val gaps = if (node.children.size > 1) spacing * (node.children.size - 1) else 0f
                pad + childrenH + gaps
            }
            is WidgetNode.HStack -> {
                val pad = (node.padding ?: 0.0).toFloat() * 2f
                val nonSpacerCount = node.children.count { it !is WidgetNode.Spacer }.coerceAtLeast(1)
                val approxChildW = (safeW - pad) / nonSpacerCount
                val maxH = node.children.maxOfOrNull { estimateHeightDp(it, approxChildW) } ?: 0f
                pad + maxH
            }
            is WidgetNode.Grid -> {
                val cols = node.columns.coerceIn(1, 6)
                val spacing = (node.spacing ?: 8.0).toFloat()
                val colW = (safeW - spacing * (cols - 1)) / cols
                val rows = node.children.chunked(cols)
                val rowsH = rows.sumOf { row -> (row.maxOfOrNull { estimateHeightDp(it, colW) } ?: 0f).toDouble() }.toFloat()
                val gaps = if (rows.size > 1) spacing * (rows.size - 1) else 0f
                rowsH + gaps
            }
            is WidgetNode.Text -> {
                val sp = SemanticTypography.spFor(node.style)
                val lineHeight = sp * 1.32f
                val explicitLines = node.text.split('\n')
                val charsPerLine = ((safeW / (sp * 0.56f)).toInt()).coerceAtLeast(8)
                var totalLines = 0
                for (ln in explicitLines) {
                    totalLines += if (ln.isEmpty()) 1 else ceil(ln.length.toFloat() / charsPerLine).toInt()
                }
                val capped = node.lineLimit?.let { minOf(totalLines, it) } ?: totalLines
                capped.coerceAtLeast(1) * lineHeight
            }
            is WidgetNode.Symbol -> (node.size ?: 16.0).toFloat()
            is WidgetNode.Metric -> 40f + (if (node.symbol != null) 2f else 0f)
            is WidgetNode.Progress -> if (node.label != null || node.showValue == true) 24f else 10f
            is WidgetNode.Chart -> (node.height ?: 64.0).toFloat()
            is WidgetNode.Badge -> 22f
            is WidgetNode.Divider -> 7f
            is WidgetNode.Spacer -> (node.minLength ?: 0.0).toFloat()
            is WidgetNode.Canvas -> (node.height ?: 80.0).toFloat()
        }
    }
}
