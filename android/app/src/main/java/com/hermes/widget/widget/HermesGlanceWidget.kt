package com.hermes.widget.widget

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hermes.widget.R
import com.hermes.widget.core.model.FontWeightToken
import com.hermes.widget.core.model.TextAlignmentToken
import com.hermes.widget.core.model.VerticalAlignmentToken
import com.hermes.widget.core.model.WidgetFamilyKey
import com.hermes.widget.core.model.WidgetNode
import com.hermes.widget.core.model.WidgetPayload
import com.hermes.widget.core.network.FetchWidgetResult
import com.hermes.widget.core.network.HermesApiClient
import com.hermes.widget.core.storage.HermesStore
import com.hermes.widget.render.ChartRenderer
import com.hermes.widget.render.MarkdownParser
import com.hermes.widget.render.OverflowScaler
import com.hermes.widget.render.SemanticTypography
import com.hermes.widget.render.SymbolMapper
import com.hermes.widget.render.VirtualCanvasRenderer
import com.hermes.widget.render.WidgetPalette
import kotlin.math.roundToInt

private val WidgetIdParamKey = ActionParameters.Key<String>("widget_id")

fun bucketFamily(size: DpSize): WidgetFamilyKey {
    val w = size.width.value
    val h = size.height.value
    return when {
        w >= 390f && h >= 270f -> WidgetFamilyKey.EXTRA_LARGE
        w >= 230f && h >= 270f -> WidgetFamilyKey.LARGE
        w >= 210f -> WidgetFamilyKey.MEDIUM
        else -> WidgetFamilyKey.SMALL
    }
}

class HermesGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = HermesStore(context)
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(-1)
        val slotId = if (appWidgetId >= 0) {
            store.getSlotForAppWidget(appWidgetId) ?: store.getDefaultSlot()
        } else {
            store.getDefaultSlot()
        }
        val envelope = slotId?.let { store.loadEnvelope(it) }
        val payload = envelope?.payload ?: WidgetPayload.placeholder
        val isStale = slotId?.let { store.isStale(it) } ?: false

        provideContent {
            val size = LocalSize.current
            val ctx = LocalContext.current
            val family = bucketFamily(size)
            val contentPad = 14f
            val usableW = (size.width.value - contentPad * 2f).coerceAtLeast(60f)
            val usableH = (size.height.value - contentPad * 2f).coerceAtLeast(60f)
            store.sizes.record(usableW, usableH, family)

            val palette = WidgetPalette.fromContext(ctx)
            val node = payload.nodeFor(family)
            val resolution = OverflowScaler.chooseScale(node, usableW, usableH, payload.effectiveOverflow)

            GlanceTheme {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(ColorProvider(Color(palette.containerSurface)))
                        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
                        .padding(contentPad.dp)
                        .clickable(
                            actionRunCallback<RefreshWidgetAction>(
                                parameters = actionParametersOf(WidgetIdParamKey to (slotId ?: "")),
                            ),
                        ),
                    contentAlignment = Alignment.TopStart,
                ) {
                    Column(
                        modifier = GlanceModifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RenderGlanceNode(
                            node = node,
                            palette = palette,
                            accentColor = payload.accentColor,
                            scale = resolution.scale,
                            availableWidthDp = usableW,
                            availableHeightDp = if (isStale) (usableH - 16f).coerceAtLeast(32f) else usableH,
                            inHStack = false,
                        )
                        if (isStale) {
                            Spacer(modifier = GlanceModifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val iconSizePx = (10f * ctx.resources.displayMetrics.density).roundToInt()
                                val iconBmp = SymbolMapper.renderBitmap(
                                    "clock.badge.exclamationmark",
                                    iconSizePx,
                                    palette.secondary,
                                )
                                Image(
                                    provider = ImageProvider(iconBmp),
                                    contentDescription = "Cached",
                                    modifier = GlanceModifier.size(10.dp),
                                )
                                Spacer(modifier = GlanceModifier.width(3.dp))
                                Text(
                                    text = "Cached",
                                    style = TextStyle(
                                        color = ColorProvider(Color(palette.secondary)),
                                        fontSize = 9.sp,
                                    ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderGlanceNode(
    node: WidgetNode,
    palette: WidgetPalette,
    accentColor: String?,
    scale: Float,
    availableWidthDp: Float,
    availableHeightDp: Float,
    inHStack: Boolean,
) {
    val ctx = LocalContext.current
    val density = ctx.resources.displayMetrics.density

    when (node) {
        is WidgetNode.VStack -> {
            val spacing = ((node.spacing ?: 6.0).toFloat() * scale)
            val pad = ((node.padding ?: 0.0).toFloat() * scale)
            val innerW = (availableWidthDp - pad * 2f).coerceAtLeast(32f)
            val hAlign = when (node.alignment ?: TextAlignmentToken.LEADING) {
                TextAlignmentToken.LEADING -> Alignment.Horizontal.Start
                TextAlignmentToken.CENTER -> Alignment.Horizontal.CenterHorizontally
                TextAlignmentToken.TRAILING -> Alignment.Horizontal.End
            }
            val modifier = (if (inHStack) GlanceModifier else GlanceModifier.fillMaxWidth())
                .let { if (pad > 0f) it.padding(pad.dp) else it }

            Column(
                modifier = modifier,
                horizontalAlignment = hAlign,
            ) {
                node.children.forEachIndexed { idx, child ->
                    if (idx > 0 && spacing > 0f && child !is WidgetNode.Spacer && node.children[idx - 1] !is WidgetNode.Spacer) {
                        Spacer(modifier = GlanceModifier.height(spacing.dp))
                    }
                    RenderGlanceNode(
                        node = child,
                        palette = palette,
                        accentColor = accentColor,
                        scale = scale,
                        availableWidthDp = innerW,
                        availableHeightDp = (availableHeightDp - pad * 2f).coerceAtLeast(32f),
                        inHStack = false,
                    )
                }
            }
        }

        is WidgetNode.HStack -> {
            val spacing = ((node.spacing ?: 6.0).toFloat() * scale)
            val pad = ((node.padding ?: 0.0).toFloat() * scale)
            val innerW = (availableWidthDp - pad * 2f).coerceAtLeast(32f)
            val vAlign = when (node.alignment ?: VerticalAlignmentToken.CENTER) {
                VerticalAlignmentToken.TOP -> Alignment.Vertical.Top
                VerticalAlignmentToken.CENTER -> Alignment.Vertical.CenterVertically
                VerticalAlignmentToken.BOTTOM -> Alignment.Vertical.Bottom
            }
            val nonSpacers = node.children.count { it !is WidgetNode.Spacer }.coerceAtLeast(1)
            val childBudgetW = (innerW - spacing * (nonSpacers - 1).coerceAtLeast(0)) / nonSpacers
            val modifier = GlanceModifier.fillMaxWidth()
                .let { if (pad > 0f) it.padding(pad.dp) else it }

            Row(
                modifier = modifier,
                verticalAlignment = vAlign,
            ) {
                node.children.forEachIndexed { idx, child ->
                    val prev = node.children.getOrNull(idx - 1)
                    if (idx > 0 && spacing > 0f && child !is WidgetNode.Spacer && prev !is WidgetNode.Spacer) {
                        Spacer(modifier = GlanceModifier.width(spacing.dp))
                    }
                    if (child is WidgetNode.Spacer) {
                        val minW = ((child.minLength ?: 0.0).toFloat() * scale)
                        if (minW > 0f) {
                            Spacer(modifier = GlanceModifier.width(minW.dp))
                        }
                        Spacer(modifier = GlanceModifier.defaultWeight())
                    } else {
                        RenderGlanceNode(
                            node = child,
                            palette = palette,
                            accentColor = accentColor,
                            scale = scale,
                            availableWidthDp = childBudgetW,
                            availableHeightDp = (availableHeightDp - pad * 2f).coerceAtLeast(32f),
                            inHStack = true,
                        )
                    }
                }
            }
        }

        is WidgetNode.Grid -> {
            val cols = node.columns.coerceIn(1, 6)
            val spacing = ((node.spacing ?: 8.0).toFloat() * scale)
            val colW = ((availableWidthDp - spacing * (cols - 1)) / cols).coerceAtLeast(28f)
            val rows = node.children.chunked(cols)

            Column(modifier = GlanceModifier.fillMaxWidth()) {
                rows.forEachIndexed { rIdx, row ->
                    if (rIdx > 0 && spacing > 0f) {
                        Spacer(modifier = GlanceModifier.height(spacing.dp))
                    }
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        for (cIdx in 0 until cols) {
                            if (cIdx > 0 && spacing > 0f) {
                                Spacer(modifier = GlanceModifier.width(spacing.dp))
                            }
                            val child = row.getOrNull(cIdx)
                            Box(
                                modifier = GlanceModifier.defaultWeight(),
                                contentAlignment = Alignment.TopStart,
                            ) {
                                if (child != null) {
                                    RenderGlanceNode(
                                        node = child,
                                        palette = palette,
                                        accentColor = accentColor,
                                        scale = scale,
                                        availableWidthDp = colW,
                                        availableHeightDp = availableHeightDp,
                                        inHStack = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        is WidgetNode.Text -> {
            val sp = (SemanticTypography.spFor(node.style) * scale).coerceAtLeast(8f)
            val colorInt = palette.resolveColorInt(node.color, accentColor)
            val maxLines = node.lineLimit ?: 12
            val alignToken = node.alignment ?: TextAlignmentToken.LEADING
            val useMarkdown = node.markdown == true && hasMarkdownSyntax(node.text)

            if (useMarkdown) {
                val parsed = MarkdownParser.parse(node.text)
                val codeBg = WidgetPalette.withAlpha(palette.primary, 0.14f)
                val spannable = parsed.toSpannable(codeBackgroundColor = codeBg)
                val layoutRes = if (inHStack) R.layout.widget_markdown_text_wrap else R.layout.widget_markdown_text
                val rv = RemoteViews(ctx.packageName, layoutRes)
                rv.setTextViewText(R.id.markdown_text, spannable)
                rv.setTextViewTextSize(R.id.markdown_text, TypedValue.COMPLEX_UNIT_SP, sp)
                rv.setTextColor(R.id.markdown_text, colorInt)
                rv.setInt(R.id.markdown_text, "setMaxLines", maxLines)
                val gravity = when (alignToken) {
                    TextAlignmentToken.LEADING -> Gravity.START or Gravity.CENTER_VERTICAL
                    TextAlignmentToken.CENTER -> Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                    TextAlignmentToken.TRAILING -> Gravity.END or Gravity.CENTER_VERTICAL
                }
                rv.setInt(R.id.markdown_text, "setGravity", gravity)
                val mod = if (inHStack) GlanceModifier else GlanceModifier.fillMaxWidth()
                AndroidRemoteViews(remoteViews = rv, modifier = mod)
            } else {
                val textAlign = when (alignToken) {
                    TextAlignmentToken.LEADING -> TextAlign.Start
                    TextAlignmentToken.CENTER -> TextAlign.Center
                    TextAlignmentToken.TRAILING -> TextAlign.End
                }
                val weight = when {
                    node.weight == FontWeightToken.BOLD ||
                        node.weight == FontWeightToken.HEAVY ||
                        node.weight == FontWeightToken.SEMIBOLD -> FontWeight.Bold
                    node.weight == FontWeightToken.MEDIUM -> FontWeight.Medium
                    node.weight == null && SemanticTypography.isBoldByDefault(node.style) -> FontWeight.Bold
                    else -> FontWeight.Normal
                }
                val mod = if (inHStack || alignToken == TextAlignmentToken.LEADING) {
                    GlanceModifier
                } else {
                    GlanceModifier.fillMaxWidth()
                }
                Text(
                    text = if (node.markdown == true) MarkdownParser.parse(node.text).plainText else node.text,
                    modifier = mod,
                    style = TextStyle(
                        color = ColorProvider(Color(colorInt)),
                        fontSize = sp.sp,
                        fontWeight = weight,
                        textAlign = textAlign,
                    ),
                    maxLines = maxLines,
                )
            }
        }

        is WidgetNode.Symbol -> {
            val sizeDp = ((node.size ?: 16.0).toFloat() * scale).coerceAtLeast(10f)
            val sizePx = (sizeDp * density).roundToInt().coerceAtLeast(12)
            val colorInt = palette.resolveColorInt(node.color, accentColor)
            val bmp = SymbolMapper.renderBitmap(node.name, sizePx, colorInt)
            Image(
                provider = ImageProvider(bmp),
                contentDescription = node.name,
                modifier = GlanceModifier.size(sizeDp.dp),
            )
        }

        is WidgetNode.Metric -> {
            val labelSp = (11f * scale).coerceAtLeast(8f)
            val valueSp = (19f * scale).coerceAtLeast(12f)
            val deltaSp = (10f * scale).coerceAtLeast(7.5f)
            val valueColor = palette.resolveColorInt(node.color, accentColor)
            val deltaColor = palette.resolveColorInt(node.deltaColor ?: "secondary", accentColor)

            Column(horizontalAlignment = Alignment.Start) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (node.symbol != null) {
                        val iconDp = (11f * scale).coerceAtLeast(8f)
                        val iconBmp = SymbolMapper.renderBitmap(
                            node.symbol,
                            (iconDp * density).roundToInt(),
                            palette.secondary,
                        )
                        Image(
                            provider = ImageProvider(iconBmp),
                            contentDescription = node.symbol,
                            modifier = GlanceModifier.size(iconDp.dp),
                        )
                        Spacer(modifier = GlanceModifier.width((3f * scale).dp))
                    }
                    Text(
                        text = node.label,
                        style = TextStyle(
                            color = ColorProvider(Color(palette.secondary)),
                            fontSize = labelSp.sp,
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(modifier = GlanceModifier.height((1.5f * scale).dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = node.value,
                        style = TextStyle(
                            color = ColorProvider(Color(valueColor)),
                            fontSize = valueSp.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    if (!node.delta.isNullOrEmpty()) {
                        Spacer(modifier = GlanceModifier.width((4f * scale).dp))
                        Text(
                            text = node.delta,
                            style = TextStyle(
                                color = ColorProvider(Color(deltaColor)),
                                fontSize = deltaSp.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        is WidgetNode.Progress -> {
            val denom = (node.total ?: 1.0).coerceAtLeast(0.0001)
            val frac = (node.value / denom).coerceIn(0.0, 1.0).toFloat()
            val tint = palette.resolveColorInt(node.color ?: "accent", accentColor)
            val labelSp = (11f * scale).coerceAtLeast(8f)

            Column(modifier = GlanceModifier.fillMaxWidth()) {
                if (node.label != null || node.showValue == true) {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (node.label != null) {
                            Text(
                                text = node.label,
                                style = TextStyle(
                                    color = ColorProvider(Color(palette.secondary)),
                                    fontSize = labelSp.sp,
                                ),
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = GlanceModifier.defaultWeight())
                        if (node.showValue == true) {
                            Text(
                                text = "${(frac * 100).roundToInt()}%",
                                style = TextStyle(
                                    color = ColorProvider(Color(palette.secondary)),
                                    fontSize = (10f * scale).coerceAtLeast(7.5f).sp,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(modifier = GlanceModifier.height((3f * scale).dp))
                }
                LinearProgressIndicator(
                    progress = frac,
                    modifier = GlanceModifier.fillMaxWidth().height((6f * scale).coerceAtLeast(4f).dp),
                    color = ColorProvider(Color(tint)),
                    backgroundColor = ColorProvider(Color(WidgetPalette.withAlpha(tint, 0.22f))),
                )
            }
        }

        is WidgetNode.Chart -> {
            val heightDp = ((node.height ?: 64.0).toFloat() * scale).coerceAtLeast(24f)
            val tint = palette.resolveColorInt(node.color ?: "accent", accentColor)
            val bmp = ChartRenderer.render(
                kind = node.kind,
                points = node.points,
                widthPx = (availableWidthDp * density).roundToInt(),
                heightPx = (heightDp * density).roundToInt(),
                tintColor = tint,
                labelColor = palette.secondary,
                showAxes = node.showAxes == true,
                density = density,
            )
            Image(
                provider = ImageProvider(bmp),
                contentDescription = "Chart",
                contentScale = ContentScale.Fit,
                modifier = GlanceModifier.fillMaxWidth().height(heightDp.dp),
            )
        }

        is WidgetNode.Badge -> {
            val tint = palette.resolveColorInt(node.color ?: "accent", accentColor)
            val bg = WidgetPalette.withAlpha(tint, 0.18f)
            val textSp = (10f * scale).coerceAtLeast(7.5f)
            Row(
                modifier = GlanceModifier
                    .background(ColorProvider(Color(bg)))
                    .cornerRadius(999.dp)
                    .padding(horizontal = (7f * scale).dp, vertical = (3f * scale).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (node.symbol != null) {
                    val iconDp = (10f * scale).coerceAtLeast(7.5f)
                    val iconBmp = SymbolMapper.renderBitmap(
                        node.symbol,
                        (iconDp * density).roundToInt(),
                        tint,
                    )
                    Image(
                        provider = ImageProvider(iconBmp),
                        contentDescription = node.symbol,
                        modifier = GlanceModifier.size(iconDp.dp),
                    )
                    Spacer(modifier = GlanceModifier.width((3f * scale).dp))
                }
                Text(
                    text = node.text,
                    style = TextStyle(
                        color = ColorProvider(Color(tint)),
                        fontSize = textSp.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
        }

        is WidgetNode.Divider -> {
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(ColorProvider(Color(WidgetPalette.withAlpha(palette.primary, 0.16f)))),
            ) {}
        }

        is WidgetNode.Spacer -> {
            val minLen = ((node.minLength ?: 0.0).toFloat() * scale)
            if (minLen > 0f) {
                Spacer(modifier = GlanceModifier.height(minLen.dp))
            }
        }

        is WidgetNode.Canvas -> {
            val renderHeightDp = availableHeightDp.coerceAtLeast(24f)
            val useFullHeight = node.height == null || (node.height * scale) >= availableHeightDp
            val heightDp = if (useFullHeight) renderHeightDp else (node.height.toFloat() * scale).coerceAtLeast(24f)
            val bmp = VirtualCanvasRenderer.render(
                viewBox = node.viewBox,
                ops = node.ops,
                widthPx = (availableWidthDp * density).roundToInt(),
                heightPx = (heightDp * density).roundToInt(),
                palette = palette,
                accentColor = accentColor,
            )
            Image(
                provider = ImageProvider(bmp),
                contentDescription = "Canvas graphic",
                contentScale = ContentScale.Fit,
                modifier = GlanceModifier.fillMaxWidth().height(heightDp.dp),
            )
        }
    }
}

private fun hasMarkdownSyntax(raw: String): Boolean =
    raw.contains('*') || raw.contains('`') || raw.contains("~~") || raw.contains("__") || raw.contains('\\')

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val store = HermesStore(context)
        val creds = store.loadCredentials() ?: return
        val api = HermesApiClient()
        val explicitSlot = parameters[WidgetIdParamKey]?.takeIf { it.isNotEmpty() }
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        }.getOrDefault(-1)
        val slotId = explicitSlot
            ?: (if (appWidgetId >= 0) store.getSlotForAppWidget(appWidgetId) else null)
            ?: store.getDefaultSlot()
            ?: return

        val existing = store.loadEnvelope(slotId)
        runCatching {
            when (val result = api.fetchWidget(creds, slotId, existing?.etag)) {
                is FetchWidgetResult.Updated -> store.saveEnvelope(result.envelope)
                is FetchWidgetResult.NotModified -> store.setStale(slotId, false)
                FetchWidgetResult.NotFound -> store.removeEnvelope(slotId)
            }
            api.reportWidgetSizesIfNeeded(creds, store.sizes)
        }.onFailure {
            if (existing != null) store.setStale(slotId, true)
        }
        HermesGlanceWidget().update(context, glanceId)
    }
}
