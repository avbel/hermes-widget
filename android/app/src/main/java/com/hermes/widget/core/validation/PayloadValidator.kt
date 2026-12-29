package com.hermes.widget.core.validation

import com.hermes.widget.core.model.CanvasOp
import com.hermes.widget.core.model.WidgetFamilyKey
import com.hermes.widget.core.model.WidgetNode
import com.hermes.widget.core.model.WidgetPayload
import kotlinx.serialization.json.Json

class PayloadValidationException(message: String) : IllegalArgumentException(message)

object PayloadValidator {
    const val MAX_PAYLOAD_BYTES = 65_536
    const val MAX_TREE_DEPTH = 6
    const val MAX_NODES = 80
    const val MAX_CANVAS_OPS = 120
    const val MAX_POLYLINE_POINTS = 200
    const val MAX_CHART_POINTS = 60

    val json = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        encodeDefaults = true
        isLenient = false
        allowSpecialFloatingPointValues = false
    }

    val tolerantJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val allowedColorNames = setOf(
        "primary", "secondary", "tertiary", "accent", "surface",
        "positive", "warning", "danger",
        "blue", "purple", "pink", "red", "orange", "yellow",
        "green", "teal", "cyan", "indigo", "mint",
    )

    private val allowedFamilies = WidgetFamilyKey.entries.map { it.wireName }.toSet()

    fun isValidSymbolName(name: String): Boolean {
        if (name.isEmpty() || name.length > 80) return false
        return name.all { c ->
            c in '0'..'9' || c in 'A'..'Z' || c in 'a'..'z' || c == '.' || c == '_' || c == '-'
        }
    }

    fun isValidColorToken(token: String): Boolean {
        if (token in allowedColorNames) return true
        if (!token.startsWith("#") || (token.length != 7 && token.length != 9)) return false
        return token.drop(1).all { c ->
            c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'
        }
    }

    fun decodeAndValidate(rawJson: String): WidgetPayload {
        val bytes = rawJson.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_PAYLOAD_BYTES) {
            throw PayloadValidationException("Payload size ${bytes.size} exceeds max $MAX_PAYLOAD_BYTES bytes.")
        }
        val payload = json.decodeFromString(WidgetPayload.serializer(), rawJson)
        val errors = validate(payload)
        if (errors.isNotEmpty()) {
            throw PayloadValidationException(errors.first())
        }
        return payload
    }

    fun validate(payload: WidgetPayload): List<String> {
        val errors = mutableListOf<String>()
        if (payload.schemaVersion != 1) {
            errors += "Unsupported schema_version: ${payload.schemaVersion}."
        }
        payload.accentColor?.let {
            if (!isValidColorToken(it)) errors += "Invalid accent_color: $it"
        }
        payload.refreshIntervalSeconds?.let {
            if (it !in 300..86_400) errors += "refresh_interval_seconds must be within 300..86400."
        }
        payload.title?.let {
            if (it.length > 120) errors += "title exceeds 120 chars."
        }
        payload.subtitle?.let {
            if (it.length > 160) errors += "subtitle exceeds 160 chars."
        }

        val bodyCount = intArrayOf(0)
        walkNode(payload.body, "$.body", 0, bodyCount, errors)

        payload.families?.forEach { (key, node) ->
            if (key !in allowedFamilies) {
                errors += "Unknown family key: $key"
            }
            val famCount = intArrayOf(0)
            walkNode(node, "$.families.$key", 0, famCount, errors)
        }
        return errors
    }

    private fun checkFinite(values: DoubleArray, path: String, errors: MutableList<String>) {
        if (values.any { !it.isFinite() }) {
            errors += "$path: numeric values must be finite."
        }
    }

    private fun walkNode(
        node: WidgetNode,
        path: String,
        depth: Int,
        count: IntArray,
        errors: MutableList<String>,
    ) {
        count[0] += 1
        if (depth > MAX_TREE_DEPTH) {
            errors += "$path: nesting depth $depth exceeds max $MAX_TREE_DEPTH."
            return
        }
        if (count[0] > MAX_NODES) {
            if (count[0] == MAX_NODES + 1) {
                errors += "$path: total node count exceeds max $MAX_NODES."
            }
            return
        }

        when (node) {
            is WidgetNode.VStack -> {
                checkFinite(doubleArrayOf(node.spacing ?: 0.0, node.padding ?: 0.0), path, errors)
                node.spacing?.let { if (it < 0 || it > 48) errors += "$path.spacing out of range." }
                node.padding?.let { if (it < 0 || it > 32) errors += "$path.padding out of range." }
                node.children.forEachIndexed { i, child ->
                    walkNode(child, "$path.children[$i]", depth + 1, count, errors)
                }
            }
            is WidgetNode.HStack -> {
                checkFinite(doubleArrayOf(node.spacing ?: 0.0, node.padding ?: 0.0), path, errors)
                node.spacing?.let { if (it < 0 || it > 48) errors += "$path.spacing out of range." }
                node.padding?.let { if (it < 0 || it > 32) errors += "$path.padding out of range." }
                node.children.forEachIndexed { i, child ->
                    walkNode(child, "$path.children[$i]", depth + 1, count, errors)
                }
            }
            is WidgetNode.Grid -> {
                if (node.columns !in 1..6) errors += "$path.columns must be in 1..6."
                checkFinite(doubleArrayOf(node.spacing ?: 0.0), path, errors)
                node.children.forEachIndexed { i, child ->
                    walkNode(child, "$path.children[$i]", depth + 1, count, errors)
                }
            }
            is WidgetNode.Text -> {
                if (node.text.length > 1000) errors += "$path.text exceeds 1000 chars."
                node.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
                node.lineLimit?.let { if (it !in 1..12) errors += "$path.line_limit must be in 1..12." }
            }
            is WidgetNode.Symbol -> {
                if (!isValidSymbolName(node.name)) errors += "$path.name invalid SF Symbol: ${node.name}"
                checkFinite(doubleArrayOf(node.size ?: 16.0), path, errors)
                node.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is WidgetNode.Metric -> {
                node.symbol?.let { if (!isValidSymbolName(it)) errors += "$path.symbol invalid SF Symbol: $it" }
                node.deltaColor?.let { if (!isValidColorToken(it)) errors += "$path.delta_color invalid: $it" }
                node.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is WidgetNode.Progress -> {
                checkFinite(doubleArrayOf(node.value, node.total ?: 1.0), path, errors)
                if (node.value < 0) errors += "$path.value must be >= 0."
                node.total?.let { if (it <= 0) errors += "$path.total must be > 0." }
                node.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is WidgetNode.Chart -> {
                if (node.points.isEmpty() || node.points.size > MAX_CHART_POINTS) {
                    errors += "$path.points count ${node.points.size} must be in 1..$MAX_CHART_POINTS."
                }
                val nums = DoubleArray(node.points.size + 1)
                node.points.forEachIndexed { idx, pt -> nums[idx] = pt.value }
                nums[node.points.size] = node.height ?: 64.0
                checkFinite(nums, path, errors)
                node.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is WidgetNode.Badge -> {
                node.symbol?.let { if (!isValidSymbolName(it)) errors += "$path.symbol invalid SF Symbol: $it" }
                node.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is WidgetNode.Divider -> Unit
            is WidgetNode.Spacer -> {
                checkFinite(doubleArrayOf(node.minLength ?: 0.0), path, errors)
            }
            is WidgetNode.Canvas -> {
                if (node.viewBox.size != 2 ||
                    !node.viewBox[0].isFinite() || !node.viewBox[1].isFinite() ||
                    node.viewBox[0] <= 0 || node.viewBox[1] <= 0
                ) {
                    errors += "$path.view_box must contain two positive finite numbers."
                }
                checkFinite(doubleArrayOf(node.height ?: 0.0), path, errors)
                if (node.ops.size > MAX_CANVAS_OPS) {
                    errors += "$path.ops count ${node.ops.size} exceeds max $MAX_CANVAS_OPS."
                }
                node.ops.forEachIndexed { i, op ->
                    validateCanvasOp(op, "$path.ops[$i]", errors)
                }
            }
        }
    }

    private fun validateCanvasOp(op: CanvasOp, path: String, errors: MutableList<String>) {
        when (op) {
            is CanvasOp.Rect -> {
                checkFinite(doubleArrayOf(op.x, op.y, op.width, op.height, op.lineWidth ?: 0.0, op.opacity ?: 1.0), path, errors)
                if (op.width <= 0 || op.height <= 0) errors += "$path: rect width/height must be > 0."
                op.fill?.let { if (!isValidColorToken(it)) errors += "$path.fill invalid: $it" }
                op.stroke?.let { if (!isValidColorToken(it)) errors += "$path.stroke invalid: $it" }
            }
            is CanvasOp.RoundedRect -> {
                checkFinite(
                    doubleArrayOf(op.x, op.y, op.width, op.height, op.cornerRadius ?: 0.0, op.lineWidth ?: 0.0, op.opacity ?: 1.0),
                    path,
                    errors,
                )
                if (op.width <= 0 || op.height <= 0) errors += "$path: roundedRect width/height must be > 0."
                op.fill?.let { if (!isValidColorToken(it)) errors += "$path.fill invalid: $it" }
                op.stroke?.let { if (!isValidColorToken(it)) errors += "$path.stroke invalid: $it" }
            }
            is CanvasOp.Circle -> {
                checkFinite(doubleArrayOf(op.cx, op.cy, op.radius, op.lineWidth ?: 0.0, op.opacity ?: 1.0), path, errors)
                if (op.radius <= 0) errors += "$path: circle radius must be > 0."
                op.fill?.let { if (!isValidColorToken(it)) errors += "$path.fill invalid: $it" }
                op.stroke?.let { if (!isValidColorToken(it)) errors += "$path.stroke invalid: $it" }
            }
            is CanvasOp.Arc -> {
                checkFinite(doubleArrayOf(op.cx, op.cy, op.radius, op.startAngle, op.endAngle, op.lineWidth ?: 0.0, op.opacity ?: 1.0), path, errors)
                if (op.radius <= 0) errors += "$path: arc radius must be > 0."
                op.stroke?.let { if (!isValidColorToken(it)) errors += "$path.stroke invalid: $it" }
            }
            is CanvasOp.Line -> {
                checkFinite(doubleArrayOf(op.x1, op.y1, op.x2, op.y2, op.lineWidth ?: 0.0, op.opacity ?: 1.0), path, errors)
                op.stroke?.let { if (!isValidColorToken(it)) errors += "$path.stroke invalid: $it" }
            }
            is CanvasOp.Polyline -> {
                if (op.points.size < 2 || op.points.size > MAX_POLYLINE_POINTS) {
                    errors += "$path.points count ${op.points.size} must be in 2..$MAX_POLYLINE_POINTS."
                }
                val coords = DoubleArray(op.points.size * 2 + 2)
                op.points.forEachIndexed { idx, pt ->
                    coords[idx * 2] = pt.x
                    coords[idx * 2 + 1] = pt.y
                }
                coords[op.points.size * 2] = op.lineWidth ?: 0.0
                coords[op.points.size * 2 + 1] = op.opacity ?: 1.0
                checkFinite(coords, path, errors)
                op.fill?.let { if (!isValidColorToken(it)) errors += "$path.fill invalid: $it" }
                op.stroke?.let { if (!isValidColorToken(it)) errors += "$path.stroke invalid: $it" }
            }
            is CanvasOp.Text -> {
                checkFinite(doubleArrayOf(op.x, op.y, op.fontSize ?: 12.0, op.opacity ?: 1.0), path, errors)
                op.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is CanvasOp.Symbol -> {
                if (!isValidSymbolName(op.name)) errors += "$path.name invalid SF Symbol: ${op.name}"
                checkFinite(doubleArrayOf(op.x, op.y, op.size ?: 14.0, op.opacity ?: 1.0), path, errors)
                op.color?.let { if (!isValidColorToken(it)) errors += "$path.color invalid: $it" }
            }
            is CanvasOp.LinearGradient -> {
                checkFinite(
                    doubleArrayOf(
                        op.x, op.y, op.width, op.height, op.cornerRadius ?: 0.0,
                        op.start.x, op.start.y, op.end.x, op.end.y, op.opacity ?: 1.0,
                    ),
                    path,
                    errors,
                )
                if (op.width <= 0 || op.height <= 0) errors += "$path: linearGradient width/height must be > 0."
                if (op.stops.size !in 2..6) errors += "$path.stops count must be in 2..6."
                op.stops.forEach { stop ->
                    checkFinite(doubleArrayOf(stop.offset, stop.opacity ?: 1.0), path, errors)
                    if (!isValidColorToken(stop.color)) errors += "$path.stops color invalid: ${stop.color}"
                }
            }
        }
    }
}
