package com.hermes.widget.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import com.hermes.widget.core.model.ChartKind
import com.hermes.widget.core.model.ChartPoint
import kotlin.math.max
import kotlin.math.min

/**
 * Offscreen Bitmap renderer for `widget-payload.v1` `chart` nodes (`line`, `area`, `bar`).
 */
object ChartRenderer {
    private const val MAX_BITMAP_WIDTH = 1024
    private const val MAX_BITMAP_HEIGHT = 640

    fun render(
        kind: ChartKind,
        points: List<ChartPoint>,
        widthPx: Int,
        heightPx: Int,
        tintColor: Int,
        labelColor: Int,
        showAxes: Boolean,
        density: Float,
    ): Bitmap {
        val rawW = widthPx.coerceAtLeast(48)
        val rawH = heightPx.coerceAtLeast(32)
        val clampScale = min(1f, min(MAX_BITMAP_WIDTH.toFloat() / rawW, MAX_BITMAP_HEIGHT.toFloat() / rawH))
        val bmpW = (rawW * clampScale).toInt().coerceAtLeast(24)
        val bmpH = (rawH * clampScale).toInt().coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        if (points.isEmpty()) return bitmap

        val canvas = Canvas(bitmap)
        val s = density * clampScale
        val padLeft = if (showAxes) 30f * s else 4f * s
        val padRight = 6f * s
        val padTop = 6f * s
        val padBottom = if (showAxes) 18f * s else 4f * s

        val plotW = (bmpW - padLeft - padRight).coerceAtLeast(10f)
        val plotH = (bmpH - padTop - padBottom).coerceAtLeast(10f)
        val values = points.map { it.value.toFloat() }
        val minVal = if (kind == ChartKind.BAR) min(0f, values.min()) else values.min()
        val maxVal = max(minVal + 1f, values.max())
        val range = (maxVal - minVal).coerceAtLeast(0.0001f)

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WidgetPalette.withAlpha(labelColor, 0.28f)
            strokeWidth = max(1f, 0.75f * s)
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WidgetPalette.withAlpha(labelColor, 0.78f)
            textSize = 9.5f * s
        }

        if (showAxes) {
            canvas.drawLine(padLeft, padTop + plotH, padLeft + plotW, padTop + plotH, axisPaint)
            canvas.drawLine(padLeft, padTop, padLeft, padTop + plotH, axisPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(formatNumber(maxVal), padLeft - 4f * s, padTop + 8f * s, textPaint)
            canvas.drawText(formatNumber(minVal), padLeft - 4f * s, padTop + plotH, textPaint)

            textPaint.textAlign = Paint.Align.CENTER
            val step = max(1, (points.size + 3) / 4)
            points.forEachIndexed { idx, pt ->
                if (idx % step == 0 || idx == points.lastIndex) {
                    val x = if (points.size == 1) padLeft + plotW * 0.5f
                    else padLeft + (idx.toFloat() / (points.size - 1)) * plotW
                    canvas.drawText(pt.label, x, bmpH - 4f * s, textPaint)
                }
            }
        }

        when (kind) {
            ChartKind.BAR -> {
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = tintColor
                    style = Paint.Style.FILL
                }
                val slotW = plotW / points.size
                val barW = (slotW * 0.66f).coerceAtLeast(2f)
                val baseLine = padTop + plotH
                points.forEachIndexed { idx, pt ->
                    val frac = ((pt.value.toFloat() - minVal) / range).coerceIn(0f, 1f)
                    val barH = frac * plotH
                    val left = padLeft + idx * slotW + (slotW - barW) * 0.5f
                    val radius = min(barW * 0.25f, 3f * s)
                    canvas.drawRoundRect(RectF(left, baseLine - barH, left + barW, baseLine), radius, radius, barPaint)
                }
            }
            ChartKind.LINE, ChartKind.AREA -> {
                val coords = points.mapIndexed { idx, pt ->
                    val x = if (points.size == 1) padLeft + plotW * 0.5f
                    else padLeft + (idx.toFloat() / (points.size - 1)) * plotW
                    val frac = ((pt.value.toFloat() - minVal) / range).coerceIn(0f, 1f)
                    val y = padTop + plotH - frac * plotH
                    PointF(x, y)
                }
                val linePath = buildSmoothPath(coords)
                if (kind == ChartKind.AREA && coords.size >= 2) {
                    val areaPath = Path(linePath).apply {
                        lineTo(coords.last().x, padTop + plotH)
                        lineTo(coords.first().x, padTop + plotH)
                        close()
                    }
                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = WidgetPalette.withAlpha(tintColor, 0.26f)
                        style = Paint.Style.FILL
                    }
                    canvas.drawPath(areaPath, fillPaint)
                }
                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = tintColor
                    style = Paint.Style.STROKE
                    strokeWidth = max(2f, 2.2f * s)
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(linePath, strokePaint)
            }
        }
        return bitmap
    }

    private fun buildSmoothPath(coords: List<PointF>): Path {
        val path = Path()
        if (coords.isEmpty()) return path
        path.moveTo(coords.first().x, coords.first().y)
        if (coords.size == 1) return path
        for (i in 0 until coords.size - 1) {
            val p0 = coords[i]
            val p1 = coords[i + 1]
            val midX = (p0.x + p1.x) * 0.5f
            path.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
        }
        return path
    }

    private fun formatNumber(v: Float): String =
        if (v == v.toInt().toFloat()) v.toInt().toString() else "%.1f".format(v)
}
