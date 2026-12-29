package com.hermes.widget.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double

@Serializable
enum class WidgetFamilyKey {
    @SerialName("small") SMALL,
    @SerialName("medium") MEDIUM,
    @SerialName("large") LARGE,
    @SerialName("extraLarge") EXTRA_LARGE;

    val wireName: String
        get() = when (this) {
            SMALL -> "small"
            MEDIUM -> "medium"
            LARGE -> "large"
            EXTRA_LARGE -> "extraLarge"
        }

    val displayName: String
        get() = when (this) {
            SMALL -> "Small"
            MEDIUM -> "Medium"
            LARGE -> "Large"
            EXTRA_LARGE -> "Extra Large"
        }
}

@Serializable
enum class WidgetOverflowMode {
    @SerialName("auto") AUTO,
    @SerialName("fit") FIT,
    @SerialName("truncate") TRUNCATE,
}

@Serializable
enum class TextAlignmentToken {
    @SerialName("leading") LEADING,
    @SerialName("center") CENTER,
    @SerialName("trailing") TRAILING,
}

@Serializable
enum class VerticalAlignmentToken {
    @SerialName("top") TOP,
    @SerialName("center") CENTER,
    @SerialName("bottom") BOTTOM,
}

@Serializable
enum class TextStyleToken {
    @SerialName("largeTitle") LARGE_TITLE,
    @SerialName("title") TITLE,
    @SerialName("title2") TITLE2,
    @SerialName("headline") HEADLINE,
    @SerialName("subheadline") SUBHEADLINE,
    @SerialName("body") BODY,
    @SerialName("callout") CALLOUT,
    @SerialName("footnote") FOOTNOTE,
    @SerialName("caption") CAPTION,
    @SerialName("caption2") CAPTION2,
}

@Serializable
enum class FontWeightToken {
    @SerialName("regular") REGULAR,
    @SerialName("medium") MEDIUM,
    @SerialName("semibold") SEMIBOLD,
    @SerialName("bold") BOLD,
    @SerialName("heavy") HEAVY,
}

@Serializable
enum class ChartKind {
    @SerialName("line") LINE,
    @SerialName("area") AREA,
    @SerialName("bar") BAR,
}

@Serializable
enum class LineCapToken {
    @SerialName("butt") BUTT,
    @SerialName("round") ROUND,
    @SerialName("square") SQUARE,
}

@Serializable
data class ChartPoint(
    val label: String,
    val value: Double,
    val series: String? = null,
)

@Serializable
data class GradientStop(
    val offset: Double,
    val color: String,
    val opacity: Double? = null,
)

@Serializable(with = CanvasPointSerializer::class)
data class CanvasPoint(
    val x: Double,
    val y: Double,
)

object CanvasPointSerializer : KSerializer<CanvasPoint> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CanvasPoint")

    override fun deserialize(decoder: Decoder): CanvasPoint {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("CanvasPoint requires JSON decoder")
        val array = jsonDecoder.decodeJsonElement() as? JsonArray
            ?: throw SerializationException("CanvasPoint must be a 2-element JSON array")
        if (array.size != 2) {
            throw SerializationException("CanvasPoint must contain exactly 2 numbers, got ${array.size}")
        }
        val x = (array[0] as? JsonPrimitive)?.double
            ?: throw SerializationException("CanvasPoint x must be a number")
        val y = (array[1] as? JsonPrimitive)?.double
            ?: throw SerializationException("CanvasPoint y must be a number")
        return CanvasPoint(x, y)
    }

    override fun serialize(encoder: Encoder, value: CanvasPoint) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("CanvasPoint requires JSON encoder")
        jsonEncoder.encodeJsonElement(
            JsonArray(listOf(JsonPrimitive(value.x), JsonPrimitive(value.y)))
        )
    }
}

@Serializable
@kotlinx.serialization.ExperimentalSerializationApi
@kotlinx.serialization.json.JsonClassDiscriminator("op")
sealed interface CanvasOp {
    val accented: Boolean?

    @Serializable
    @SerialName("rect")
    data class Rect(
        val x: Double,
        val y: Double,
        val width: Double,
        val height: Double,
        val fill: String? = null,
        val stroke: String? = null,
        @SerialName("line_width") val lineWidth: Double? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("roundedRect")
    data class RoundedRect(
        val x: Double,
        val y: Double,
        val width: Double,
        val height: Double,
        @SerialName("corner_radius") val cornerRadius: Double? = null,
        val fill: String? = null,
        val stroke: String? = null,
        @SerialName("line_width") val lineWidth: Double? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("circle")
    data class Circle(
        val cx: Double,
        val cy: Double,
        val radius: Double,
        val fill: String? = null,
        val stroke: String? = null,
        @SerialName("line_width") val lineWidth: Double? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("arc")
    data class Arc(
        val cx: Double,
        val cy: Double,
        val radius: Double,
        @SerialName("start_angle") val startAngle: Double,
        @SerialName("end_angle") val endAngle: Double,
        val clockwise: Boolean? = null,
        val stroke: String? = null,
        @SerialName("line_width") val lineWidth: Double? = null,
        @SerialName("line_cap") val lineCap: LineCapToken? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("line")
    data class Line(
        val x1: Double,
        val y1: Double,
        val x2: Double,
        val y2: Double,
        val stroke: String? = null,
        @SerialName("line_width") val lineWidth: Double? = null,
        @SerialName("line_cap") val lineCap: LineCapToken? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("polyline")
    data class Polyline(
        val points: List<CanvasPoint>,
        val closed: Boolean? = null,
        val fill: String? = null,
        val stroke: String? = null,
        @SerialName("line_width") val lineWidth: Double? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("text")
    data class Text(
        val text: String,
        val x: Double,
        val y: Double,
        @SerialName("font_size") val fontSize: Double? = null,
        val weight: FontWeightToken? = null,
        val color: String? = null,
        val anchor: TextAlignmentToken? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("symbol")
    data class Symbol(
        val name: String,
        val x: Double,
        val y: Double,
        val size: Double? = null,
        val color: String? = null,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp

    @Serializable
    @SerialName("linearGradient")
    data class LinearGradient(
        val x: Double,
        val y: Double,
        val width: Double,
        val height: Double,
        @SerialName("corner_radius") val cornerRadius: Double? = null,
        val start: CanvasPoint,
        val end: CanvasPoint,
        val stops: List<GradientStop>,
        val opacity: Double? = null,
        override val accented: Boolean? = null,
    ) : CanvasOp
}

@Serializable
@kotlinx.serialization.ExperimentalSerializationApi
@kotlinx.serialization.json.JsonClassDiscriminator("type")
sealed interface WidgetNode {
    @Serializable
    @SerialName("vstack")
    data class VStack(
        val alignment: TextAlignmentToken? = null,
        val spacing: Double? = null,
        val padding: Double? = null,
        val children: List<WidgetNode>,
    ) : WidgetNode

    @Serializable
    @SerialName("hstack")
    data class HStack(
        val alignment: VerticalAlignmentToken? = null,
        val spacing: Double? = null,
        val padding: Double? = null,
        val children: List<WidgetNode>,
    ) : WidgetNode

    @Serializable
    @SerialName("grid")
    data class Grid(
        val columns: Int,
        val spacing: Double? = null,
        val children: List<WidgetNode>,
    ) : WidgetNode

    @Serializable
    @SerialName("text")
    data class Text(
        val text: String,
        val markdown: Boolean? = null,
        val style: TextStyleToken? = null,
        val weight: FontWeightToken? = null,
        val color: String? = null,
        @SerialName("line_limit") val lineLimit: Int? = null,
        val alignment: TextAlignmentToken? = null,
        val accented: Boolean? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("symbol")
    data class Symbol(
        val name: String,
        val size: Double? = null,
        val color: String? = null,
        val accented: Boolean? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("metric")
    data class Metric(
        val label: String,
        val value: String,
        val delta: String? = null,
        @SerialName("delta_color") val deltaColor: String? = null,
        val symbol: String? = null,
        val color: String? = null,
        val accented: Boolean? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("progress")
    data class Progress(
        val label: String? = null,
        val value: Double,
        val total: Double? = null,
        val color: String? = null,
        @SerialName("show_value") val showValue: Boolean? = null,
        val accented: Boolean? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("chart")
    data class Chart(
        val kind: ChartKind,
        val points: List<ChartPoint>,
        val height: Double? = null,
        val color: String? = null,
        @SerialName("show_axes") val showAxes: Boolean? = null,
        val accented: Boolean? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("badge")
    data class Badge(
        val text: String,
        val symbol: String? = null,
        val color: String? = null,
        val accented: Boolean? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("divider")
    data object Divider : WidgetNode

    @Serializable
    @SerialName("spacer")
    data class Spacer(
        @SerialName("min_length") val minLength: Double? = null,
    ) : WidgetNode

    @Serializable
    @SerialName("canvas")
    data class Canvas(
        @SerialName("view_box") val viewBox: List<Double>,
        val height: Double? = null,
        val ops: List<CanvasOp>,
    ) : WidgetNode
}

@Serializable
data class WidgetPayload(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    val title: String? = null,
    val subtitle: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("refresh_interval_seconds") val refreshIntervalSeconds: Int? = null,
    @SerialName("accent_color") val accentColor: String? = null,
    val overflow: WidgetOverflowMode? = null,
    val body: WidgetNode,
    val families: Map<String, WidgetNode>? = null,
) {
    val effectiveOverflow: WidgetOverflowMode
        get() = overflow ?: WidgetOverflowMode.AUTO

    fun nodeFor(family: WidgetFamilyKey): WidgetNode =
        families?.get(family.wireName) ?: body

    companion object {
        val placeholder = WidgetPayload(
            title = "Hermes Widget",
            accentColor = "cyan",
            body = WidgetNode.VStack(
                alignment = TextAlignmentToken.LEADING,
                spacing = 6.0,
                children = listOf(
                    WidgetNode.HStack(
                        alignment = VerticalAlignmentToken.CENTER,
                        spacing = 6.0,
                        children = listOf(
                            WidgetNode.Symbol(name = "sparkles", size = 16.0, color = "accent", accented = true),
                            WidgetNode.Text(
                                text = "**Hermes**",
                                markdown = true,
                                style = TextStyleToken.HEADLINE,
                                weight = FontWeightToken.SEMIBOLD,
                                lineLimit = 1,
                                accented = true,
                            ),
                        ),
                    ),
                    WidgetNode.Text(
                        text = "Connect your Hermes server to receive live updates.",
                        markdown = false,
                        style = TextStyleToken.CAPTION,
                        color = "secondary",
                        lineLimit = 2,
                    ),
                ),
            ),
        )
    }
}

@Serializable
data class WidgetEnvelope(
    @SerialName("widget_id") val widgetId: String,
    @SerialName("device_id") val deviceId: String? = null,
    val scope: String = "shared",
    val revision: Int,
    val etag: String,
    @SerialName("updated_at") val updatedAt: Double,
    val payload: WidgetPayload,
)

@Serializable
data class WidgetSlotSummary(
    @SerialName("widget_id") val widgetId: String,
    val title: String,
    val scope: String = "shared",
    val revision: Int,
    val etag: String,
    @SerialName("updated_at") val updatedAt: Double,
)

@Serializable
data class DevicePublicInfo(
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_name") val deviceName: String,
    val platform: String,
    @SerialName("os_version") val osVersion: String,
    @SerialName("has_push_token") val hasPushToken: Boolean = false,
    @SerialName("apns_environment") val apnsEnvironment: String = "sandbox",
    @SerialName("push_mode") val pushMode: String = "none",
    @SerialName("active_slots") val activeSlots: List<String> = emptyList(),
)

@Serializable
data class PairRequest(
    @SerialName("pairing_token") val pairingToken: String,
    @SerialName("device_name") val deviceName: String,
    val platform: String = "android",
    @SerialName("os_version") val osVersion: String,
    @SerialName("apns_environment") val apnsEnvironment: String = "production",
    @SerialName("push_mode") val pushMode: String = "none",
    @SerialName("apns_token") val apnsToken: String? = null,
    @SerialName("active_slots") val activeSlots: List<String> = emptyList(),
)

@Serializable
data class PairResponse(
    val device: DevicePublicInfo,
    @SerialName("bearer_token") val bearerToken: String,
)

@Serializable
data class WidgetSizeDto(
    val width: Double,
    val height: Double,
)

@Serializable
data class WidgetSizesRequest(
    @SerialName("widget_sizes") val widgetSizes: Map<String, WidgetSizeDto>,
)

@Serializable
data class PushTokenRequest(
    @SerialName("apns_token") val apnsToken: String? = null,
    @SerialName("apns_environment") val apnsEnvironment: String = "production",
    @SerialName("push_mode") val pushMode: String = "none",
    @SerialName("os_version") val osVersion: String? = null,
    @SerialName("active_slots") val activeSlots: List<String>? = null,
)

@Serializable
data class WidgetUpdateEvent(
    val event: String = "",
    @SerialName("widget_id") val widgetId: String? = null,
    @SerialName("device_id") val deviceId: String? = null,
    val scope: String? = null,
    val revision: Int? = null,
    val etag: String? = null,
    @SerialName("updated_at") val updatedAt: Double? = null,
    val deleted: Int? = null,
)

@Serializable
data class HermesCredentials(
    val baseUrl: String,
    val deviceId: String,
    val bearerToken: String,
)
