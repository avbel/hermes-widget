package com.hermes.widget.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.widget.core.model.FontWeightToken
import com.hermes.widget.core.model.TextAlignmentToken
import com.hermes.widget.core.model.VerticalAlignmentToken
import com.hermes.widget.core.model.WidgetFamilyKey
import com.hermes.widget.core.model.WidgetNode
import com.hermes.widget.core.model.WidgetPayload
import com.hermes.widget.render.ChartRenderer
import com.hermes.widget.render.MarkdownParser
import com.hermes.widget.render.OverflowScaler
import com.hermes.widget.render.SemanticTypography
import com.hermes.widget.render.SymbolMapper
import com.hermes.widget.render.VirtualCanvasRenderer
import com.hermes.widget.render.WidgetPalette
import kotlin.math.roundToInt

@Composable
fun ComposeWidgetView(
    payload: WidgetPayload,
    family: WidgetFamilyKey,
    palette: WidgetPalette,
    isStale: Boolean = false,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val availW = maxWidth.value.coerceAtLeast(60f)
        val availH = maxHeight.value.coerceAtLeast(60f)
        val node = payload.nodeFor(family)
        val resolution = OverflowScaler.chooseScale(node, availW, availH, payload.effectiveOverflow)

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RenderComposeNode(
                node = node,
                palette = palette,
                accentColor = payload.accentColor,
                scale = resolution.scale,
                availableWidthDp = availW,
                availableHeightDp = if (isStale) (availH - 16f).coerceAtLeast(32f) else availH,
                inHStack = false,
            )
            if (isStale) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val density = LocalDensity.current.density
                    val bmp = remember(palette.secondary, density) {
                        SymbolMapper.renderBitmap("clock.badge.exclamationmark", (10f * density).roundToInt(), palette.secondary).asImageBitmap()
                    }
                    Image(bitmap = bmp, contentDescription = "Cached", modifier = Modifier.size(10.dp))
                    Text("Cached", color = Color(palette.secondary), fontSize = 9.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RenderComposeNode(
    node: WidgetNode,
    palette: WidgetPalette,
    accentColor: String?,
    scale: Float,
    availableWidthDp: Float,
    availableHeightDp: Float = 200f,
    inHStack: Boolean,
) {
    val density = LocalDensity.current.density

    when (node) {
        is WidgetNode.VStack -> {
            val spacing = ((node.spacing ?: 6.0).toFloat() * scale)
            val pad = ((node.padding ?: 0.0).toFloat() * scale)
            val innerW = (availableWidthDp - pad * 2f).coerceAtLeast(32f)
            val hAlign = when (node.alignment ?: TextAlignmentToken.LEADING) {
                TextAlignmentToken.LEADING -> Alignment.Start
                TextAlignmentToken.CENTER -> Alignment.CenterHorizontally
                TextAlignmentToken.TRAILING -> Alignment.End
            }
            Column(
                modifier = (if (inHStack) Modifier else Modifier.fillMaxWidth()).padding(pad.dp),
                horizontalAlignment = hAlign,
                verticalArrangement = Arrangement.spacedBy(spacing.dp),
            ) {
                node.children.forEach { child ->
                    RenderComposeNode(child, palette, accentColor, scale, innerW, inHStack = false)
                }
            }
        }

        is WidgetNode.HStack -> {
            val spacing = ((node.spacing ?: 6.0).toFloat() * scale)
            val pad = ((node.padding ?: 0.0).toFloat() * scale)
            val innerW = (availableWidthDp - pad * 2f).coerceAtLeast(32f)
            val vAlign = when (node.alignment ?: VerticalAlignmentToken.CENTER) {
                VerticalAlignmentToken.TOP -> Alignment.Top
                VerticalAlignmentToken.CENTER -> Alignment.CenterVertically
                VerticalAlignmentToken.BOTTOM -> Alignment.Bottom
            }
            val nonSpacers = node.children.count { it !is WidgetNode.Spacer }.coerceAtLeast(1)
            val childBudgetW = (innerW - spacing * (nonSpacers - 1).coerceAtLeast(0)) / nonSpacers

            Row(
                modifier = Modifier.fillMaxWidth().padding(pad.dp),
                verticalAlignment = vAlign,
            ) {
                node.children.forEachIndexed { idx, child ->
                    val prev = node.children.getOrNull(idx - 1)
                    if (idx > 0 && spacing > 0f && child !is WidgetNode.Spacer && prev !is WidgetNode.Spacer) {
                        Spacer(modifier = Modifier.width(spacing.dp))
                    }
                    if (child is WidgetNode.Spacer) {
                        val minW = ((child.minLength ?: 0.0).toFloat() * scale)
                        if (minW > 0f) Spacer(modifier = Modifier.width(minW.dp))
                        Spacer(modifier = Modifier.weight(1f))
                    } else {
                        RenderComposeNode(child, palette, accentColor, scale, childBudgetW, inHStack = true)
                    }
                }
            }
        }

        is WidgetNode.Grid -> {
            val cols = node.columns.coerceIn(1, 6)
            val spacing = ((node.spacing ?: 8.0).toFloat() * scale)
            val colW = ((availableWidthDp - spacing * (cols - 1)) / cols).coerceAtLeast(28f)
            val rows = node.children.chunked(cols)

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.dp),
            ) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        for (cIdx in 0 until cols) {
                            val child = row.getOrNull(cIdx)
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.TopStart) {
                                if (child != null) {
                                    RenderComposeNode(child, palette, accentColor, scale, colW, inHStack = false)
                                }
                            }
                        }
                    }
                }
            }
        }

        is WidgetNode.Text -> {
            val sp = (SemanticTypography.spFor(node.style) * scale).coerceAtLeast(8f)
            val color = palette.resolveColor(node.color, accentColor)
            val alignToken = node.alignment ?: TextAlignmentToken.LEADING
            val textAlign = when (alignToken) {
                TextAlignmentToken.LEADING -> TextAlign.Start
                TextAlignmentToken.CENTER -> TextAlign.Center
                TextAlignmentToken.TRAILING -> TextAlign.End
            }
            val weight = when (node.weight) {
                FontWeightToken.HEAVY -> FontWeight.ExtraBold
                FontWeightToken.BOLD -> FontWeight.Bold
                FontWeightToken.SEMIBOLD -> FontWeight.SemiBold
                FontWeightToken.MEDIUM -> FontWeight.Medium
                FontWeightToken.REGULAR -> FontWeight.Normal
                null -> if (SemanticTypography.isBoldByDefault(node.style)) FontWeight.SemiBold else FontWeight.Normal
            }
            val mod = if (inHStack || alignToken == TextAlignmentToken.LEADING) Modifier else Modifier.fillMaxWidth()
            if (node.markdown == true) {
                val codeBg = Color(WidgetPalette.withAlpha(palette.primary, 0.14f))
                val annotated = remember(node.text, codeBg) {
                    MarkdownParser.parse(node.text).toAnnotatedString(codeBackgroundColor = codeBg)
                }
                Text(
                    text = annotated,
                    modifier = mod,
                    color = color,
                    fontSize = sp.sp,
                    fontWeight = weight,
                    textAlign = textAlign,
                    maxLines = node.lineLimit ?: 12,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = node.text,
                    modifier = mod,
                    color = color,
                    fontSize = sp.sp,
                    fontWeight = weight,
                    textAlign = textAlign,
                    maxLines = node.lineLimit ?: 12,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        is WidgetNode.Symbol -> {
            val sizeDp = ((node.size ?: 16.0).toFloat() * scale).coerceAtLeast(10f)
            val colorInt = palette.resolveColorInt(node.color, accentColor)
            val sizePx = (sizeDp * density).roundToInt().coerceAtLeast(12)
            val bmp = remember(node.name, sizePx, colorInt) {
                SymbolMapper.renderBitmap(node.name, sizePx, colorInt).asImageBitmap()
            }
            Image(bitmap = bmp, contentDescription = node.name, modifier = Modifier.size(sizeDp.dp))
        }

        is WidgetNode.Metric -> {
            val valueColor = palette.resolveColor(node.color, accentColor)
            val deltaColor = palette.resolveColor(node.deltaColor ?: "secondary", accentColor)
            Column(horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (node.symbol != null) {
                        val iconDp = (11f * scale).coerceAtLeast(8f)
                        val iconPx = (iconDp * density).roundToInt()
                        val bmp = remember(node.symbol, iconPx, palette.secondary) {
                            SymbolMapper.renderBitmap(node.symbol, iconPx, palette.secondary).asImageBitmap()
                        }
                        Image(bitmap = bmp, contentDescription = node.symbol, modifier = Modifier.size(iconDp.dp))
                    }
                    Text(
                        text = node.label,
                        color = Color(palette.secondary),
                        fontSize = (11f * scale).coerceAtLeast(8f).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = node.value,
                        color = valueColor,
                        fontSize = (19f * scale).coerceAtLeast(12f).sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!node.delta.isNullOrEmpty()) {
                        Text(
                            text = node.delta,
                            color = deltaColor,
                            fontSize = (10f * scale).coerceAtLeast(7.5f).sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        is WidgetNode.Progress -> {
            val denom = (node.total ?: 1.0).coerceAtLeast(0.0001)
            val frac = (node.value / denom).coerceIn(0.0, 1.0).toFloat()
            val tint = palette.resolveColor(node.color ?: "accent", accentColor)
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (node.label != null || node.showValue == true) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (node.label != null) {
                            Text(
                                text = node.label,
                                color = Color(palette.secondary),
                                fontSize = (11f * scale).coerceAtLeast(8f).sp,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (node.showValue == true) {
                            Text(
                                text = "${(frac * 100).roundToInt()}%",
                                color = Color(palette.secondary),
                                fontSize = (10f * scale).coerceAtLeast(7.5f).sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height((6f * scale).coerceAtLeast(4f).dp).clip(CircleShape),
                    color = tint,
                    trackColor = tint.copy(alpha = 0.22f),
                )
            }
        }

        is WidgetNode.Chart -> {
            val heightDp = ((node.height ?: 64.0).toFloat() * scale).coerceAtLeast(24f)
            val tint = palette.resolveColorInt(node.color ?: "accent", accentColor)
            val wPx = (availableWidthDp * density).roundToInt()
            val hPx = (heightDp * density).roundToInt()
            val bmp = remember(node, wPx, hPx, tint, palette.secondary, density) {
                ChartRenderer.render(node.kind, node.points, wPx, hPx, tint, palette.secondary, node.showAxes == true, density).asImageBitmap()
            }
            Image(
                bitmap = bmp,
                contentDescription = "Chart",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(heightDp.dp),
            )
        }

        is WidgetNode.Badge -> {
            val tintInt = palette.resolveColorInt(node.color ?: "accent", accentColor)
            val tint = Color(tintInt)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.16f))
                    .padding(horizontal = (7f * scale).dp, vertical = (3f * scale).dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (node.symbol != null) {
                    val iconDp = (10f * scale).coerceAtLeast(7.5f)
                    val iconPx = (iconDp * density).roundToInt()
                    val bmp = remember(node.symbol, iconPx, tintInt) {
                        SymbolMapper.renderBitmap(node.symbol, iconPx, tintInt).asImageBitmap()
                    }
                    Image(bitmap = bmp, contentDescription = node.symbol, modifier = Modifier.size(iconDp.dp))
                }
                Text(
                    text = node.text,
                    color = tint,
                    fontSize = (10f * scale).coerceAtLeast(7.5f).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        is WidgetNode.Divider -> {
            HorizontalDivider(color = Color(WidgetPalette.withAlpha(palette.primary, 0.16f)), thickness = 0.75.dp)
        }

        is WidgetNode.Spacer -> {
            val minLen = ((node.minLength ?: 0.0).toFloat() * scale)
            if (minLen > 0f) Spacer(modifier = Modifier.height(minLen.dp))
        }

        is WidgetNode.Canvas -> {
            val heightDp = ((node.height ?: availableHeightDp.toDouble()).toFloat() * scale)
                .coerceIn(24f, availableHeightDp)
            val wPx = (availableWidthDp * density).roundToInt()
            val hPx = (heightDp * density).roundToInt()
            val bmp = remember(node, wPx, hPx, palette, accentColor) {
                VirtualCanvasRenderer.render(node.viewBox, node.ops, wPx, hPx, palette, accentColor).asImageBitmap()
            }
            Image(
                bitmap = bmp,
                contentDescription = "Canvas graphic",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(heightDp.dp),
            )
        }
    }
}
