package com.hermes.widget.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Renders Apple SF Symbol names cleanly onto Android Canvas / Bitmaps using crisp vector geometry
 * for common status/weather/system icons, with a clean typographic fallback for unmapped names.
 */
object SymbolMapper {
    fun renderBitmap(name: String, sizePx: Int, color: Int): Bitmap {
        val safeSize = sizePx.coerceIn(12, 256)
        val bitmap = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        draw(canvas, name, safeSize / 2f, safeSize / 2f, safeSize * 0.88f, color)
        return bitmap
    }

    fun draw(canvas: Canvas, rawName: String, cx: Float, cy: Float, size: Float, color: Int) {
        val name = rawName.trim().lowercase()
        val r = size * 0.5f
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = (size * 0.10f).coerceAtLeast(1.4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when {
            name == "sparkles" || name.startsWith("sparkle") -> drawSparkles(canvas, cx, cy, r, fillPaint)
            name == "bolt.fill" || name == "bolt" -> drawBolt(canvas, cx, cy, r, fillPaint)
            name == "sun.max.fill" || name == "sun.max" || name == "sun.min.fill" ->
                drawSun(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "cloud.sun.fill" || name == "cloud.sun" ->
                drawCloudSun(canvas, cx, cy, r, color, fillPaint, strokePaint)
            name == "cloud.rain.fill" || name == "cloud.heavyrain.fill" || name == "cloud.drizzle.fill" || name == "cloud.rain" ->
                drawCloudRain(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "cloud.bolt.fill" || name == "cloud.bolt.rain.fill" ->
                drawCloudBolt(canvas, cx, cy, r, fillPaint)
            name == "cloud.snow.fill" || name == "snowflake" ->
                drawSnowflake(canvas, cx, cy, r, strokePaint)
            name == "cloud.fog.fill" || name == "cloud.fog" ->
                drawCloudFog(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "cloud.fill" || name == "cloud" ->
                drawCloud(canvas, cx, cy, r, fillPaint)
            name == "moon.fill" || name == "moon.stars.fill" || name == "moon" ->
                drawMoon(canvas, cx, cy, r, fillPaint)
            name == "wind" -> drawWind(canvas, cx, cy, r, strokePaint)
            name == "drop.fill" || name == "drop" || name == "humidity" || name == "humidity.fill" ->
                drawDrop(canvas, cx, cy, r, fillPaint)
            name.startsWith("thermometer") -> drawThermometer(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "timer" || name.startsWith("clock") -> drawClock(canvas, cx, cy, r, strokePaint, fillPaint, name.contains("exclamation"))
            name == "tray.fill" || name == "tray" -> drawTray(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "envelope.fill" || name == "envelope" -> drawEnvelope(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "cpu" || name == "memorychip" -> drawChip(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "checkmark.circle.fill" || name == "checkmark.circle" || name == "checkmark" ->
                drawCheckCircle(canvas, cx, cy, r, fillPaint, strokePaint, name.contains("circle"))
            name.startsWith("exclamationmark") -> drawWarning(canvas, cx, cy, r, fillPaint, strokePaint)
            name == "arrow.clockwise" || name == "arrow.triangle.2.circlepath" -> drawRefresh(canvas, cx, cy, r, strokePaint)
            name == "bell.fill" || name == "bell" -> drawBell(canvas, cx, cy, r, fillPaint)
            name == "star.fill" || name == "star" -> drawStar(canvas, cx, cy, r, fillPaint)
            name == "heart.fill" || name == "heart" -> drawHeart(canvas, cx, cy, r, fillPaint)
            name == "flame.fill" || name == "flame" -> drawFlame(canvas, cx, cy, r, fillPaint)
            name == "pin.fill" || name == "pin" -> drawPin(canvas, cx, cy, r, fillPaint)
            name == "calendar" -> drawCalendar(canvas, cx, cy, r, strokePaint, fillPaint)
            name == "arrow.up.right" -> drawArrowUpRight(canvas, cx, cy, r, strokePaint)
            name == "arrow.down.right" -> drawArrowDownRight(canvas, cx, cy, r, strokePaint)
            name == "wifi" -> drawWifi(canvas, cx, cy, r, strokePaint, fillPaint)
            name == "battery.100" || name.startsWith("battery") -> drawBattery(canvas, cx, cy, r, strokePaint, fillPaint)
            name == "chart.bar.fill" || name == "chart.bar" -> drawBarChart(canvas, cx, cy, r, fillPaint)
            name == "chart.line.uptrend.xyaxis" -> drawTrendLine(canvas, cx, cy, r, strokePaint)
            name == "server.rack" || name == "externaldrive.fill" -> drawServer(canvas, cx, cy, r, strokePaint, fillPaint)
            name == "location.fill" || name == "mappin.and.ellipse" -> drawLocation(canvas, cx, cy, r, fillPaint)
            name == "gearshape.fill" || name == "gear" -> drawGear(canvas, cx, cy, r, strokePaint)
            name == "info.circle.fill" || name == "info.circle" -> drawInfo(canvas, cx, cy, r, strokePaint, fillPaint)
            else -> drawFallbackGlyph(canvas, name, cx, cy, r, color, fillPaint)
        }
    }

    private fun drawSparkles(c: Canvas, cx: Float, cy: Float, r: Float, p: Paint) {
        drawFourPointStar(c, cx - r * 0.1f, cy + r * 0.08f, r * 0.68f, p)
        drawFourPointStar(c, cx + r * 0.50f, cy - r * 0.45f, r * 0.34f, p)
        drawFourPointStar(c, cx + r * 0.58f, cy + r * 0.25f, r * 0.20f, p)
    }

    private fun drawFourPointStar(c: Canvas, cx: Float, cy: Float, r: Float, p: Paint) {
        val inner = r * 0.26f
        val path = Path().apply {
            moveTo(cx, cy - r)
            quadTo(cx + inner * 0.4f, cy - inner * 0.4f, cx + r, cy)
            quadTo(cx + inner * 0.4f, cy + inner * 0.4f, cx, cy + r)
            quadTo(cx - inner * 0.4f, cy + inner * 0.4f, cx - r, cy)
            quadTo(cx - inner * 0.4f, cy - inner * 0.4f, cx, cy - r)
            close()
        }
        c.drawPath(path, p)
    }

    private fun drawBolt(c: Canvas, cx: Float, cy: Float, r: Float, p: Paint) {
        val path = Path().apply {
            moveTo(cx + r * 0.12f, cy - r * 0.92f)
            lineTo(cx - r * 0.58f, cy + r * 0.08f)
            lineTo(cx - r * 0.02f, cy + r * 0.08f)
            lineTo(cx - r * 0.14f, cy + r * 0.92f)
            lineTo(cx + r * 0.58f, cy - r * 0.10f)
            lineTo(cx + r * 0.02f, cy - r * 0.10f)
            close()
        }
        c.drawPath(path, p)
    }

    private fun drawSun(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        c.drawCircle(cx, cy, r * 0.40f, fill)
        for (i in 0 until 8) {
            val angle = i * PI / 4.0
            val sx = cx + (cos(angle) * r * 0.58f).toFloat()
            val sy = cy + (sin(angle) * r * 0.58f).toFloat()
            val ex = cx + (cos(angle) * r * 0.86f).toFloat()
            val ey = cy + (sin(angle) * r * 0.86f).toFloat()
            c.drawLine(sx, sy, ex, ey, stroke)
        }
    }

    private fun drawCloudPath(cx: Float, cy: Float, r: Float): Path {
        return Path().apply {
            val baseBottom = cy + r * 0.46f
            addRoundRect(
                RectF(cx - r * 0.80f, cy - r * 0.08f, cx + r * 0.80f, baseBottom),
                r * 0.30f, r * 0.30f, Path.Direction.CW,
            )
            addCircle(cx - r * 0.30f, cy - r * 0.06f, r * 0.36f, Path.Direction.CW)
            addCircle(cx + r * 0.16f, cy - r * 0.24f, r * 0.44f, Path.Direction.CW)
            addCircle(cx + r * 0.48f, cy + r * 0.05f, r * 0.30f, Path.Direction.CW)
        }
    }

    private fun drawCloud(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        c.drawPath(drawCloudPath(cx, cy + r * 0.06f, r * 0.96f), fill)
    }

    private fun drawCloudSun(c: Canvas, cx: Float, cy: Float, r: Float, color: Int, fill: Paint, stroke: Paint) {
        val sunColor = WidgetPalette.withAlpha(color, 0.82f)
        val sunFill = Paint(fill).apply { this.color = sunColor }
        val sunStroke = Paint(stroke).apply {
            this.color = sunColor
            strokeWidth = (r * 0.14f).coerceAtLeast(1.2f)
        }
        val sunCx = cx + r * 0.26f
        val sunCy = cy - r * 0.28f
        val sunR = r * 0.56f
        c.drawCircle(sunCx, sunCy, sunR * 0.42f, sunFill)
        for (i in listOf(-1, 0, 1, 2, 6, 7)) {
            val angle = i * PI / 4.0
            c.drawLine(
                sunCx + (cos(angle) * sunR * 0.62f).toFloat(),
                sunCy + (sin(angle) * sunR * 0.62f).toFloat(),
                sunCx + (cos(angle) * sunR * 0.92f).toFloat(),
                sunCy + (sin(angle) * sunR * 0.92f).toFloat(),
                sunStroke,
            )
        }
        c.drawPath(drawCloudPath(cx - r * 0.12f, cy + r * 0.20f, r * 0.84f), fill)
    }

    private fun drawCloudRain(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        c.drawPath(drawCloudPath(cx, cy - r * 0.16f, r * 0.86f), fill)
        val dropStroke = Paint(stroke).apply { strokeWidth = (r * 0.15f).coerceAtLeast(1.3f) }
        for (dx in listOf(-0.38f, 0f, 0.38f)) {
            val x = cx + r * dx
            c.drawLine(x + r * 0.04f, cy + r * 0.42f, x - r * 0.08f, cy + r * 0.78f, dropStroke)
        }
    }

    private fun drawCloudBolt(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        c.drawPath(drawCloudPath(cx, cy - r * 0.20f, r * 0.84f), fill)
        drawBolt(c, cx, cy + r * 0.56f, r * 0.38f, fill)
    }

    private fun drawSnowflake(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        for (i in 0 until 3) {
            val angle = i * PI / 3.0
            val dx = (cos(angle) * r * 0.78f).toFloat()
            val dy = (sin(angle) * r * 0.78f).toFloat()
            c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, stroke)
        }
    }

    private fun drawCloudFog(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        c.drawPath(drawCloudPath(cx, cy - r * 0.16f, r * 0.84f), fill)
        c.drawLine(cx - r * 0.62f, cy + r * 0.46f, cx + r * 0.62f, cy + r * 0.46f, stroke)
        c.drawLine(cx - r * 0.46f, cy + r * 0.74f, cx + r * 0.46f, cy + r * 0.74f, stroke)
    }

    private fun drawMoon(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val outer = Path().apply { addCircle(cx, cy, r * 0.74f, Path.Direction.CW) }
        val inner = Path().apply { addCircle(cx + r * 0.32f, cy - r * 0.26f, r * 0.64f, Path.Direction.CW) }
        outer.op(inner, Path.Op.DIFFERENCE)
        c.drawPath(outer, fill)
    }

    private fun drawWind(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        c.drawLine(cx - r * 0.8f, cy - r * 0.28f, cx + r * 0.5f, cy - r * 0.28f, stroke)
        c.drawArc(RectF(cx + r * 0.2f, cy - r * 0.68f, cx + r * 0.76f, cy - r * 0.28f), 90f, -240f, false, stroke)
        c.drawLine(cx - r * 0.8f, cy + r * 0.14f, cx + r * 0.72f, cy + r * 0.14f, stroke)
        c.drawLine(cx - r * 0.55f, cy + r * 0.52f, cx + r * 0.30f, cy + r * 0.52f, stroke)
    }

    private fun drawDrop(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val path = Path().apply {
            moveTo(cx, cy - r * 0.84f)
            cubicTo(cx + r * 0.76f, cy + r * 0.04f, cx + r * 0.72f, cy + r * 0.82f, cx, cy + r * 0.82f)
            cubicTo(cx - r * 0.72f, cy + r * 0.82f, cx - r * 0.76f, cy + r * 0.04f, cx, cy - r * 0.84f)
            close()
        }
        c.drawPath(path, fill)
    }

    private fun drawThermometer(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        c.drawRoundRect(RectF(cx - r * 0.22f, cy - r * 0.84f, cx + r * 0.22f, cy + r * 0.32f), r * 0.22f, r * 0.22f, stroke)
        c.drawCircle(cx, cy + r * 0.48f, r * 0.34f, fill)
        c.drawLine(cx, cy - r * 0.20f, cx, cy + r * 0.36f, stroke)
    }

    private fun drawClock(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint, fill: Paint, alert: Boolean) {
        c.drawCircle(cx, cy, r * 0.76f, stroke)
        c.drawLine(cx, cy, cx, cy - r * 0.44f, stroke)
        c.drawLine(cx, cy, cx + r * 0.32f, cy + r * 0.14f, stroke)
        if (alert) {
            c.drawCircle(cx + r * 0.56f, cy + r * 0.52f, r * 0.28f, fill)
        }
    }

    private fun drawTray(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        val rect = RectF(cx - r * 0.76f, cy - r * 0.58f, cx + r * 0.76f, cy + r * 0.58f)
        c.drawRoundRect(rect, r * 0.20f, r * 0.20f, stroke)
        val path = Path().apply {
            moveTo(cx - r * 0.72f, cy + r * 0.08f)
            lineTo(cx - r * 0.30f, cy + r * 0.08f)
            lineTo(cx - r * 0.18f, cy + r * 0.30f)
            lineTo(cx + r * 0.18f, cy + r * 0.30f)
            lineTo(cx + r * 0.30f, cy + r * 0.08f)
            lineTo(cx + r * 0.72f, cy + r * 0.08f)
            lineTo(cx + r * 0.72f, cy + r * 0.52f)
            lineTo(cx - r * 0.72f, cy + r * 0.52f)
            close()
        }
        c.drawPath(path, fill)
    }

    private fun drawEnvelope(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        val rect = RectF(cx - r * 0.82f, cy - r * 0.54f, cx + r * 0.82f, cy + r * 0.54f)
        c.drawRoundRect(rect, r * 0.16f, r * 0.16f, stroke)
        val flap = Path().apply {
            moveTo(cx - r * 0.78f, cy - r * 0.44f)
            lineTo(cx, cy + r * 0.12f)
            lineTo(cx + r * 0.78f, cy - r * 0.44f)
        }
        c.drawPath(flap, stroke)
        c.drawCircle(cx, cy + r * 0.12f, r * 0.06f, fill)
    }

    private fun drawChip(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        val body = RectF(cx - r * 0.48f, cy - r * 0.48f, cx + r * 0.48f, cy + r * 0.48f)
        c.drawRoundRect(body, r * 0.14f, r * 0.14f, stroke)
        c.drawRoundRect(RectF(cx - r * 0.24f, cy - r * 0.24f, cx + r * 0.24f, cy + r * 0.24f), r * 0.06f, r * 0.06f, fill)
        for (d in listOf(-0.24f, 0.24f)) {
            c.drawLine(cx + r * d, cy - r * 0.48f, cx + r * d, cy - r * 0.78f, stroke)
            c.drawLine(cx + r * d, cy + r * 0.48f, cx + r * d, cy + r * 0.78f, stroke)
            c.drawLine(cx - r * 0.48f, cy + r * d, cx - r * 0.78f, cy + r * d, stroke)
            c.drawLine(cx + r * 0.48f, cy + r * d, cx + r * 0.78f, cy + r * d, stroke)
        }
    }

    private fun drawCheckCircle(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint, circle: Boolean) {
        if (circle) c.drawCircle(cx, cy, r * 0.76f, stroke)
        val path = Path().apply {
            moveTo(cx - r * 0.36f, cy + r * 0.02f)
            lineTo(cx - r * 0.10f, cy + r * 0.30f)
            lineTo(cx + r * 0.40f, cy - r * 0.26f)
        }
        c.drawPath(path, stroke)
    }

    private fun drawWarning(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint, stroke: Paint) {
        val tri = Path().apply {
            moveTo(cx, cy - r * 0.78f)
            lineTo(cx + r * 0.80f, cy + r * 0.66f)
            lineTo(cx - r * 0.80f, cy + r * 0.66f)
            close()
        }
        c.drawPath(tri, stroke)
        c.drawLine(cx, cy - r * 0.24f, cx, cy + r * 0.22f, stroke)
        c.drawCircle(cx, cy + r * 0.44f, r * 0.08f, fill)
    }

    private fun drawRefresh(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        c.drawArc(RectF(cx - r * 0.68f, cy - r * 0.68f, cx + r * 0.68f, cy + r * 0.68f), -45f, 290f, false, stroke)
        c.drawLine(cx + r * 0.48f, cy - r * 0.48f, cx + r * 0.48f, cy - r * 0.10f, stroke)
        c.drawLine(cx + r * 0.48f, cy - r * 0.48f, cx + r * 0.10f, cy - r * 0.48f, stroke)
    }

    private fun drawBell(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val path = Path().apply {
            moveTo(cx, cy - r * 0.76f)
            cubicTo(cx + r * 0.56f, cy - r * 0.76f, cx + r * 0.58f, cy + r * 0.18f, cx + r * 0.72f, cy + r * 0.44f)
            lineTo(cx - r * 0.72f, cy + r * 0.44f)
            cubicTo(cx - r * 0.58f, cy + r * 0.18f, cx - r * 0.56f, cy - r * 0.76f, cx, cy - r * 0.76f)
            close()
        }
        c.drawPath(path, fill)
        c.drawCircle(cx, cy + r * 0.62f, r * 0.18f, fill)
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val path = Path()
        for (i in 0 until 10) {
            val angle = -PI / 2.0 + i * PI / 5.0
            val rad = if (i % 2 == 0) r * 0.84f else r * 0.36f
            val x = cx + (cos(angle) * rad).toFloat()
            val y = cy + (sin(angle) * rad).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, fill)
    }

    private fun drawHeart(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val path = Path().apply {
            moveTo(cx, cy + r * 0.68f)
            cubicTo(cx - r * 0.92f, cy + r * 0.10f, cx - r * 0.92f, cy - r * 0.70f, cx, cy - r * 0.24f)
            cubicTo(cx + r * 0.92f, cy - r * 0.70f, cx + r * 0.92f, cy + r * 0.10f, cx, cy + r * 0.68f)
            close()
        }
        c.drawPath(path, fill)
    }

    private fun drawFlame(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val path = Path().apply {
            moveTo(cx, cy - r * 0.84f)
            cubicTo(cx + r * 0.80f, cy - r * 0.10f, cx + r * 0.72f, cy + r * 0.82f, cx, cy + r * 0.82f)
            cubicTo(cx - r * 0.72f, cy + r * 0.82f, cx - r * 0.78f, cy + r * 0.02f, cx - r * 0.18f, cy - r * 0.32f)
            quadTo(cx - r * 0.06f, cy - r * 0.56f, cx, cy - r * 0.84f)
            close()
        }
        c.drawPath(path, fill)
    }

    private fun drawPin(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        c.drawCircle(cx, cy - r * 0.22f, r * 0.42f, fill)
        val stem = Path().apply {
            moveTo(cx - r * 0.18f, cy + r * 0.12f)
            lineTo(cx + r * 0.18f, cy + r * 0.12f)
            lineTo(cx, cy + r * 0.82f)
            close()
        }
        c.drawPath(stem, fill)
    }

    private fun drawCalendar(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint, fill: Paint) {
        c.drawRoundRect(RectF(cx - r * 0.72f, cy - r * 0.58f, cx + r * 0.72f, cy + r * 0.72f), r * 0.16f, r * 0.16f, stroke)
        c.drawRect(RectF(cx - r * 0.72f, cy - r * 0.58f, cx + r * 0.72f, cy - r * 0.20f), fill)
    }

    private fun drawArrowUpRight(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        c.drawLine(cx - r * 0.5f, cy + r * 0.5f, cx + r * 0.5f, cy - r * 0.5f, stroke)
        c.drawLine(cx - r * 0.1f, cy - r * 0.5f, cx + r * 0.5f, cy - r * 0.5f, stroke)
        c.drawLine(cx + r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.1f, stroke)
    }

    private fun drawArrowDownRight(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        c.drawLine(cx - r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.5f, stroke)
        c.drawLine(cx - r * 0.1f, cy + r * 0.5f, cx + r * 0.5f, cy + r * 0.5f, stroke)
        c.drawLine(cx + r * 0.5f, cy + r * 0.5f, cx + r * 0.5f, cy - r * 0.1f, stroke)
    }

    private fun drawWifi(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint, fill: Paint) {
        c.drawArc(RectF(cx - r * 0.85f, cy - r * 0.55f, cx + r * 0.85f, cy + r * 1.15f), -135f, 90f, false, stroke)
        c.drawArc(RectF(cx - r * 0.52f, cy - r * 0.18f, cx + r * 0.52f, cy + r * 0.86f), -135f, 90f, false, stroke)
        c.drawCircle(cx, cy + r * 0.52f, r * 0.12f, fill)
    }

    private fun drawBattery(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint, fill: Paint) {
        c.drawRoundRect(RectF(cx - r * 0.82f, cy - r * 0.42f, cx + r * 0.62f, cy + r * 0.42f), r * 0.12f, r * 0.12f, stroke)
        c.drawRect(RectF(cx - r * 0.64f, cy - r * 0.24f, cx + r * 0.42f, cy + r * 0.24f), fill)
        c.drawRect(RectF(cx + r * 0.66f, cy - r * 0.18f, cx + r * 0.84f, cy + r * 0.18f), fill)
    }

    private fun drawBarChart(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        c.drawRoundRect(RectF(cx - r * 0.66f, cy + r * 0.06f, cx - r * 0.28f, cy + r * 0.70f), r * 0.08f, r * 0.08f, fill)
        c.drawRoundRect(RectF(cx - r * 0.19f, cy - r * 0.34f, cx + r * 0.19f, cy + r * 0.70f), r * 0.08f, r * 0.08f, fill)
        c.drawRoundRect(RectF(cx + r * 0.28f, cy - r * 0.70f, cx + r * 0.66f, cy + r * 0.70f), r * 0.08f, r * 0.08f, fill)
    }

    private fun drawTrendLine(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        val path = Path().apply {
            moveTo(cx - r * 0.74f, cy + r * 0.48f)
            lineTo(cx - r * 0.24f, cy + r * 0.02f)
            lineTo(cx + r * 0.14f, cy + r * 0.24f)
            lineTo(cx + r * 0.72f, cy - r * 0.46f)
        }
        c.drawPath(path, stroke)
    }

    private fun drawServer(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint, fill: Paint) {
        c.drawRoundRect(RectF(cx - r * 0.74f, cy - r * 0.62f, cx + r * 0.74f, cy - r * 0.08f), r * 0.10f, r * 0.10f, stroke)
        c.drawRoundRect(RectF(cx - r * 0.74f, cy + r * 0.08f, cx + r * 0.74f, cy + r * 0.62f), r * 0.10f, r * 0.10f, stroke)
        c.drawCircle(cx + r * 0.42f, cy - r * 0.35f, r * 0.10f, fill)
        c.drawCircle(cx + r * 0.42f, cy + r * 0.35f, r * 0.10f, fill)
    }

    private fun drawLocation(c: Canvas, cx: Float, cy: Float, r: Float, fill: Paint) {
        val path = Path().apply {
            moveTo(cx + r * 0.70f, cy - r * 0.70f)
            lineTo(cx - r * 0.76f, cy - r * 0.04f)
            lineTo(cx - r * 0.06f, cy + r * 0.06f)
            lineTo(cx + r * 0.04f, cy + r * 0.76f)
            close()
        }
        c.drawPath(path, fill)
    }

    private fun drawGear(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint) {
        c.drawCircle(cx, cy, r * 0.42f, stroke)
        for (i in 0 until 8) {
            val angle = i * PI / 4.0
            c.drawLine(
                cx + (cos(angle) * r * 0.48f).toFloat(),
                cy + (sin(angle) * r * 0.48f).toFloat(),
                cx + (cos(angle) * r * 0.76f).toFloat(),
                cy + (sin(angle) * r * 0.76f).toFloat(),
                stroke,
            )
        }
    }

    private fun drawInfo(c: Canvas, cx: Float, cy: Float, r: Float, stroke: Paint, fill: Paint) {
        c.drawCircle(cx, cy, r * 0.74f, stroke)
        c.drawCircle(cx, cy - r * 0.32f, r * 0.09f, fill)
        c.drawLine(cx, cy - r * 0.08f, cx, cy + r * 0.42f, stroke)
    }

    private fun drawFallbackGlyph(c: Canvas, name: String, cx: Float, cy: Float, r: Float, color: Int, fill: Paint) {
        val bg = Paint(fill).apply { this.color = WidgetPalette.withAlpha(color, 0.2f) }
        c.drawCircle(cx, cy, r * 0.78f, bg)
        val label = name.firstOrNull()?.uppercase() ?: "•"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = min(r * 1.1f, 48f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val fm = textPaint.fontMetrics
        c.drawText(label, cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint)
    }
}
