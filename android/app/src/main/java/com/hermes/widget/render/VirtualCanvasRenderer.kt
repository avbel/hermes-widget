package com.hermes.widget.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.hermes.widget.core.model.CanvasOp
import com.hermes.widget.core.model.LineCapToken
import com.hermes.widget.core.model.TextAlignmentToken
import com.hermes.widget.core.validation.PayloadValidator
import kotlin.math.min

/**
 * Offscreen Bitmap renderer for the bounded `widget-payload.v1` virtual `canvas` block.
 * Supports all 9 draw ops with aspect-fit viewBox scaling and IPC-safe max bitmap dimensions.
 */
object VirtualCanvasRenderer {
    private const val MAX_BITMAP_WIDTH = 1024
    private const val MAX_BITMAP_HEIGHT = 768

    fun render(
        viewBox: List<Double>,
        ops: List<CanvasOp>,
        widthPx: Int,
        heightPx: Int,
        palette: WidgetPalette,
        accentColor: String?,
    ): Bitmap {
        val rawW = widthPx.coerceAtLeast(32)
        val rawH = heightPx.coerceAtLeast(32)
        val clampScale = min(1f, min(MAX_BITMAP_WIDTH.toFloat() / rawW, MAX_BITMAP_HEIGHT.toFloat() / rawH))
        val bmpW = (rawW * clampScale).toInt().coerceAtLeast(16)
        val bmpH = (rawH * clampScale).toInt().coerceAtLeast(16)

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val vbW = if (viewBox.size == 2 && viewBox[0] > 0) viewBox[0].toFloat() else bmpW.toFloat()
        val vbH = if (viewBox.size == 2 && viewBox[1] > 0) viewBox[1].toFloat() else bmpH.toFloat()
        val scale = min(bmpW / vbW, bmpH / vbH)
        val offsetX = (bmpW - vbW * scale) * 0.5f
        val offsetY = (bmpH - vbH * scale) * 0.5f

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)

        // Two passes: base ops first, then accented ops on top (matching VirtualCanvasView.swift)
        ops.filter { it.accented != true }.forEach { drawOp(canvas, it, palette, accentColor) }
        ops.filter { it.accented == true }.forEach { drawOp(canvas, it, palette, accentColor) }

        canvas.restore()
        return bitmap
    }

    private fun drawOp(canvas: Canvas, op: CanvasOp, palette: WidgetPalette, accentColor: String?) {
        when (op) {
            is CanvasOp.Rect -> {
                val path = Path().apply {
                    addRect(
                        op.x.toFloat(),
                        op.y.toFloat(),
                        (op.x + op.width).toFloat(),
                        (op.y + op.height).toFloat(),
                        Path.Direction.CW,
                    )
                }
                paintPath(
                    canvas, path, op.fill, op.stroke, op.lineWidth ?: 1.0,
                    LineCapToken.BUTT, op.opacity ?: 1.0, palette, accentColor,
                )
            }
            is CanvasOp.RoundedRect -> {
                val cr = (op.cornerRadius ?: 0.0).toFloat()
                val path = Path().apply {
                    addRoundRect(
                        RectF(
                            op.x.toFloat(),
                            op.y.toFloat(),
                            (op.x + op.width).toFloat(),
                            (op.y + op.height).toFloat(),
                        ),
                        cr, cr, Path.Direction.CW,
                    )
                }
                paintPath(
                    canvas, path, op.fill, op.stroke, op.lineWidth ?: 1.0,
                    LineCapToken.ROUND, op.opacity ?: 1.0, palette, accentColor,
                )
            }
            is CanvasOp.Circle -> {
                val cx = op.cx.toFloat()
                val cy = op.cy.toFloat()
                val r = op.radius.toFloat()
                val path = Path().apply {
                    addOval(RectF(cx - r, cy - r, cx + r, cy + r), Path.Direction.CW)
                }
                paintPath(
                    canvas, path, op.fill, op.stroke, op.lineWidth ?: 1.0,
                    LineCapToken.ROUND, op.opacity ?: 1.0, palette, accentColor,
                )
            }
            is CanvasOp.Arc -> {
                val cx = op.cx.toFloat()
                val cy = op.cy.toFloat()
                val r = op.radius.toFloat()
                val start = op.startAngle.toFloat()
                val end = op.endAngle.toFloat()
                // In SwiftUI Path.addArc (flipped Y screen coords), clockwise=false sweeps toward increasing angle.
                val sweep = if (op.clockwise == true) {
                    var delta = start - end
                    while (delta < 0f) delta += 360f
                    -delta
                } else {
                    var delta = end - start
                    while (delta < 0f) delta += 360f
                    delta
                }
                val path = Path().apply {
                    addArc(RectF(cx - r, cy - r, cx + r, cy + r), start, sweep)
                }
                paintPath(
                    canvas, path, null, op.stroke ?: "accent", op.lineWidth ?: 4.0,
                    op.lineCap ?: LineCapToken.ROUND, op.opacity ?: 1.0, palette, accentColor,
                )
            }
            is CanvasOp.Line -> {
                val path = Path().apply {
                    moveTo(op.x1.toFloat(), op.y1.toFloat())
                    lineTo(op.x2.toFloat(), op.y2.toFloat())
                }
                paintPath(
                    canvas, path, null, op.stroke ?: "primary", op.lineWidth ?: 1.0,
                    op.lineCap ?: LineCapToken.ROUND, op.opacity ?: 1.0, palette, accentColor,
                )
            }
            is CanvasOp.Polyline -> {
                if (op.points.isEmpty()) return
                val path = Path().apply {
                    val first = op.points.first()
                    moveTo(first.x.toFloat(), first.y.toFloat())
                    for (i in 1 until op.points.size) {
                        lineTo(op.points[i].x.toFloat(), op.points[i].y.toFloat())
                    }
                    if (op.closed == true) close()
                }
                paintPath(
                    canvas, path, op.fill, op.stroke, op.lineWidth ?: 2.0,
                    LineCapToken.ROUND, op.opacity ?: 1.0, palette, accentColor,
                )
            }
            is CanvasOp.Text -> {
                val baseColor = palette.resolveColorInt(op.color, accentColor)
                val color = WidgetPalette.withAlpha(baseColor, (op.opacity ?: 1.0).toFloat())
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    textSize = (op.fontSize ?: 12.0).toFloat()
                    textAlign = when (op.anchor ?: TextAlignmentToken.LEADING) {
                        TextAlignmentToken.LEADING -> Paint.Align.LEFT
                        TextAlignmentToken.CENTER -> Paint.Align.CENTER
                        TextAlignmentToken.TRAILING -> Paint.Align.RIGHT
                    }
                    typeface = Typeface.create(
                        Typeface.DEFAULT,
                        SemanticTypography.typefaceWeight(op.weight),
                        false,
                    )
                }
                val fm = paint.fontMetrics
                val baseline = op.y.toFloat() - (fm.ascent + fm.descent) * 0.5f
                canvas.drawText(op.text, op.x.toFloat(), baseline, paint)
            }
            is CanvasOp.Symbol -> {
                if (!PayloadValidator.isValidSymbolName(op.name)) return
                val baseColor = palette.resolveColorInt(op.color, accentColor)
                val color = WidgetPalette.withAlpha(baseColor, (op.opacity ?: 1.0).toFloat())
                SymbolMapper.draw(canvas, op.name, op.x.toFloat(), op.y.toFloat(), (op.size ?: 14.0).toFloat(), color)
            }
            is CanvasOp.LinearGradient -> {
                if (op.stops.size < 2) return
                val cr = (op.cornerRadius ?: 0.0).toFloat()
                val rect = RectF(
                    op.x.toFloat(),
                    op.y.toFloat(),
                    (op.x + op.width).toFloat(),
                    (op.y + op.height).toFloat(),
                )
                val path = Path().apply { addRoundRect(rect, cr, cr, Path.Direction.CW) }
                val sorted = op.stops.sortedBy { it.offset }
                val colors = IntArray(sorted.size) { idx ->
                    val s = sorted[idx]
                    val c = palette.resolveColorInt(s.color, accentColor)
                    WidgetPalette.withAlpha(c, ((s.opacity ?: 1.0) * (op.opacity ?: 1.0)).toFloat())
                }
                val positions = FloatArray(sorted.size) { idx -> sorted[idx].offset.toFloat().coerceIn(0f, 1f) }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        op.start.x.toFloat(), op.start.y.toFloat(),
                        op.end.x.toFloat(), op.end.y.toFloat(),
                        colors, positions, Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawPath(path, paint)
            }
        }
    }

    private fun paintPath(
        canvas: Canvas,
        path: Path,
        fill: String?,
        stroke: String?,
        lineWidth: Double,
        lineCap: LineCapToken,
        opacity: Double,
        palette: WidgetPalette,
        accentColor: String?,
    ) {
        val alpha = opacity.toFloat().coerceIn(0f, 1f)
        if (fill != null) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = WidgetPalette.withAlpha(palette.resolveColorInt(fill, accentColor), alpha)
            }
            canvas.drawPath(path, fillPaint)
        }
        if (stroke != null && lineWidth > 0) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = WidgetPalette.withAlpha(palette.resolveColorInt(stroke, accentColor), alpha)
                strokeWidth = lineWidth.toFloat()
                strokeCap = when (lineCap) {
                    LineCapToken.BUTT -> Paint.Cap.BUTT
                    LineCapToken.ROUND -> Paint.Cap.ROUND
                    LineCapToken.SQUARE -> Paint.Cap.SQUARE
                }
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(path, strokePaint)
        }
    }
}
