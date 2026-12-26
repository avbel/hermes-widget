import Foundation

public enum WidgetFamilyKey: String, Codable, Sendable, CaseIterable, Hashable {
    case small
    case medium
    case large
    case extraLarge
}

public enum WidgetOverflowMode: String, Codable, Sendable, Hashable, CaseIterable {
    case auto
    case fit
    case truncate
}

public enum TextAlignmentToken: String, Codable, Sendable, Hashable {
    case leading
    case center
    case trailing
}

public enum VerticalAlignmentToken: String, Codable, Sendable, Hashable {
    case top
    case center
    case bottom
}

public enum TextStyleToken: String, Codable, Sendable, Hashable {
    case largeTitle
    case title
    case title2
    case headline
    case subheadline
    case body
    case callout
    case footnote
    case caption
    case caption2
}

public enum FontWeightToken: String, Codable, Sendable, Hashable {
    case regular
    case medium
    case semibold
    case bold
    case heavy
}

public enum ChartKind: String, Codable, Sendable, Hashable {
    case line
    case area
    case bar
}

public enum LineCapToken: String, Codable, Sendable, Hashable {
    case butt
    case round
    case square
}

public struct ChartPoint: Codable, Sendable, Hashable {
    public var label: String
    public var value: Double
    public var series: String?

    public init(label: String, value: Double, series: String? = nil) {
        self.label = label
        self.value = value
        self.series = series
    }
}

public struct GradientStop: Codable, Sendable, Hashable {
    public var offset: Double
    public var color: String
    public var opacity: Double?

    public init(offset: Double, color: String, opacity: Double? = nil) {
        self.offset = offset
        self.color = color
        self.opacity = opacity
    }
}

public struct CanvasPoint: Codable, Sendable, Hashable {
    public var x: Double
    public var y: Double

    public init(x: Double, y: Double) {
        self.x = x
        self.y = y
    }

    public init(from decoder: Decoder) throws {
        var container = try decoder.unkeyedContainer()
        let x = try container.decode(Double.self)
        let y = try container.decode(Double.self)
        guard container.isAtEnd else {
            throw DecodingError.dataCorruptedError(
                in: container, debugDescription: "Point must contain exactly 2 numbers.")
        }
        self.x = x
        self.y = y
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.unkeyedContainer()
        try container.encode(x)
        try container.encode(y)
    }
}

public enum CanvasOp: Codable, Sendable, Hashable {
    case rect(
        x: Double, y: Double, width: Double, height: Double, fill: String?, stroke: String?, lineWidth: Double?,
        opacity: Double?, accented: Bool?)
    case roundedRect(
        x: Double, y: Double, width: Double, height: Double, cornerRadius: Double?, fill: String?, stroke: String?,
        lineWidth: Double?, opacity: Double?, accented: Bool?)
    case circle(
        cx: Double, cy: Double, radius: Double, fill: String?, stroke: String?, lineWidth: Double?, opacity: Double?,
        accented: Bool?)
    case arc(
        cx: Double, cy: Double, radius: Double, startAngle: Double, endAngle: Double, clockwise: Bool?, stroke: String?,
        lineWidth: Double?, lineCap: LineCapToken?, opacity: Double?, accented: Bool?)
    case line(
        x1: Double, y1: Double, x2: Double, y2: Double, stroke: String?, lineWidth: Double?, lineCap: LineCapToken?,
        opacity: Double?, accented: Bool?)
    case polyline(
        points: [CanvasPoint], closed: Bool?, fill: String?, stroke: String?, lineWidth: Double?, opacity: Double?,
        accented: Bool?)
    case text(
        text: String, x: Double, y: Double, fontSize: Double?, weight: FontWeightToken?, color: String?,
        anchor: TextAlignmentToken?, opacity: Double?, accented: Bool?)
    case symbol(name: String, x: Double, y: Double, size: Double?, color: String?, opacity: Double?, accented: Bool?)
    case linearGradient(
        x: Double, y: Double, width: Double, height: Double, cornerRadius: Double?, start: CanvasPoint,
        end: CanvasPoint, stops: [GradientStop], opacity: Double?, accented: Bool?)

    public var isAccented: Bool {
        switch self {
        case .rect(_, _, _, _, _, _, _, _, let a),
            .roundedRect(_, _, _, _, _, _, _, _, _, let a),
            .circle(_, _, _, _, _, _, _, let a),
            .arc(_, _, _, _, _, _, _, _, _, _, let a),
            .line(_, _, _, _, _, _, _, _, let a),
            .polyline(_, _, _, _, _, _, let a),
            .text(_, _, _, _, _, _, _, _, let a),
            .symbol(_, _, _, _, _, _, let a),
            .linearGradient(_, _, _, _, _, _, _, _, _, let a):
            return a ?? false
        }
    }

    private enum CodingKeys: String, CodingKey {
        case op, x, y, width, height, fill, stroke
        case lineWidth = "line_width"
        case cornerRadius = "corner_radius"
        case opacity, accented
        case cx, cy, radius
        case startAngle = "start_angle"
        case endAngle = "end_angle"
        case clockwise
        case lineCap = "line_cap"
        case x1, y1, x2, y2
        case points, closed
        case text
        case fontSize = "font_size"
        case weight, color, anchor
        case name, size
        case start, end, stops
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let op = try c.decode(String.self, forKey: .op)
        switch op {
        case "rect":
            self = .rect(
                x: try c.decode(Double.self, forKey: .x),
                y: try c.decode(Double.self, forKey: .y),
                width: try c.decode(Double.self, forKey: .width),
                height: try c.decode(Double.self, forKey: .height),
                fill: try c.decodeIfPresent(String.self, forKey: .fill),
                stroke: try c.decodeIfPresent(String.self, forKey: .stroke),
                lineWidth: try c.decodeIfPresent(Double.self, forKey: .lineWidth),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "roundedRect":
            self = .roundedRect(
                x: try c.decode(Double.self, forKey: .x),
                y: try c.decode(Double.self, forKey: .y),
                width: try c.decode(Double.self, forKey: .width),
                height: try c.decode(Double.self, forKey: .height),
                cornerRadius: try c.decodeIfPresent(Double.self, forKey: .cornerRadius),
                fill: try c.decodeIfPresent(String.self, forKey: .fill),
                stroke: try c.decodeIfPresent(String.self, forKey: .stroke),
                lineWidth: try c.decodeIfPresent(Double.self, forKey: .lineWidth),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "circle":
            self = .circle(
                cx: try c.decode(Double.self, forKey: .cx),
                cy: try c.decode(Double.self, forKey: .cy),
                radius: try c.decode(Double.self, forKey: .radius),
                fill: try c.decodeIfPresent(String.self, forKey: .fill),
                stroke: try c.decodeIfPresent(String.self, forKey: .stroke),
                lineWidth: try c.decodeIfPresent(Double.self, forKey: .lineWidth),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "arc":
            self = .arc(
                cx: try c.decode(Double.self, forKey: .cx),
                cy: try c.decode(Double.self, forKey: .cy),
                radius: try c.decode(Double.self, forKey: .radius),
                startAngle: try c.decode(Double.self, forKey: .startAngle),
                endAngle: try c.decode(Double.self, forKey: .endAngle),
                clockwise: try c.decodeIfPresent(Bool.self, forKey: .clockwise),
                stroke: try c.decodeIfPresent(String.self, forKey: .stroke),
                lineWidth: try c.decodeIfPresent(Double.self, forKey: .lineWidth),
                lineCap: try c.decodeIfPresent(LineCapToken.self, forKey: .lineCap),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "line":
            self = .line(
                x1: try c.decode(Double.self, forKey: .x1),
                y1: try c.decode(Double.self, forKey: .y1),
                x2: try c.decode(Double.self, forKey: .x2),
                y2: try c.decode(Double.self, forKey: .y2),
                stroke: try c.decodeIfPresent(String.self, forKey: .stroke),
                lineWidth: try c.decodeIfPresent(Double.self, forKey: .lineWidth),
                lineCap: try c.decodeIfPresent(LineCapToken.self, forKey: .lineCap),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "polyline":
            self = .polyline(
                points: try c.decode([CanvasPoint].self, forKey: .points),
                closed: try c.decodeIfPresent(Bool.self, forKey: .closed),
                fill: try c.decodeIfPresent(String.self, forKey: .fill),
                stroke: try c.decodeIfPresent(String.self, forKey: .stroke),
                lineWidth: try c.decodeIfPresent(Double.self, forKey: .lineWidth),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "text":
            self = .text(
                text: try c.decode(String.self, forKey: .text),
                x: try c.decode(Double.self, forKey: .x),
                y: try c.decode(Double.self, forKey: .y),
                fontSize: try c.decodeIfPresent(Double.self, forKey: .fontSize),
                weight: try c.decodeIfPresent(FontWeightToken.self, forKey: .weight),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                anchor: try c.decodeIfPresent(TextAlignmentToken.self, forKey: .anchor),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "symbol":
            self = .symbol(
                name: try c.decode(String.self, forKey: .name),
                x: try c.decode(Double.self, forKey: .x),
                y: try c.decode(Double.self, forKey: .y),
                size: try c.decodeIfPresent(Double.self, forKey: .size),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "linearGradient":
            self = .linearGradient(
                x: try c.decode(Double.self, forKey: .x),
                y: try c.decode(Double.self, forKey: .y),
                width: try c.decode(Double.self, forKey: .width),
                height: try c.decode(Double.self, forKey: .height),
                cornerRadius: try c.decodeIfPresent(Double.self, forKey: .cornerRadius),
                start: try c.decode(CanvasPoint.self, forKey: .start),
                end: try c.decode(CanvasPoint.self, forKey: .end),
                stops: try c.decode([GradientStop].self, forKey: .stops),
                opacity: try c.decodeIfPresent(Double.self, forKey: .opacity),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        default:
            throw DecodingError.dataCorruptedError(forKey: .op, in: c, debugDescription: "Unknown canvas op: \(op)")
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .rect(let x, let y, let width, let height, let fill, let stroke, let lineWidth, let opacity, let accented):
            try c.encode("rect", forKey: .op)
            try c.encode(x, forKey: .x)
            try c.encode(y, forKey: .y)
            try c.encode(width, forKey: .width)
            try c.encode(height, forKey: .height)
            try c.encodeIfPresent(fill, forKey: .fill)
            try c.encodeIfPresent(stroke, forKey: .stroke)
            try c.encodeIfPresent(lineWidth, forKey: .lineWidth)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .roundedRect(
            let x, let y, let width, let height, let cornerRadius, let fill, let stroke, let lineWidth, let opacity,
            let accented):
            try c.encode("roundedRect", forKey: .op)
            try c.encode(x, forKey: .x)
            try c.encode(y, forKey: .y)
            try c.encode(width, forKey: .width)
            try c.encode(height, forKey: .height)
            try c.encodeIfPresent(cornerRadius, forKey: .cornerRadius)
            try c.encodeIfPresent(fill, forKey: .fill)
            try c.encodeIfPresent(stroke, forKey: .stroke)
            try c.encodeIfPresent(lineWidth, forKey: .lineWidth)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .circle(let cx, let cy, let radius, let fill, let stroke, let lineWidth, let opacity, let accented):
            try c.encode("circle", forKey: .op)
            try c.encode(cx, forKey: .cx)
            try c.encode(cy, forKey: .cy)
            try c.encode(radius, forKey: .radius)
            try c.encodeIfPresent(fill, forKey: .fill)
            try c.encodeIfPresent(stroke, forKey: .stroke)
            try c.encodeIfPresent(lineWidth, forKey: .lineWidth)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .arc(
            let cx, let cy, let radius, let startAngle, let endAngle, let clockwise, let stroke, let lineWidth,
            let lineCap, let opacity, let accented):
            try c.encode("arc", forKey: .op)
            try c.encode(cx, forKey: .cx)
            try c.encode(cy, forKey: .cy)
            try c.encode(radius, forKey: .radius)
            try c.encode(startAngle, forKey: .startAngle)
            try c.encode(endAngle, forKey: .endAngle)
            try c.encodeIfPresent(clockwise, forKey: .clockwise)
            try c.encodeIfPresent(stroke, forKey: .stroke)
            try c.encodeIfPresent(lineWidth, forKey: .lineWidth)
            try c.encodeIfPresent(lineCap, forKey: .lineCap)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .line(let x1, let y1, let x2, let y2, let stroke, let lineWidth, let lineCap, let opacity, let accented):
            try c.encode("line", forKey: .op)
            try c.encode(x1, forKey: .x1)
            try c.encode(y1, forKey: .y1)
            try c.encode(x2, forKey: .x2)
            try c.encode(y2, forKey: .y2)
            try c.encodeIfPresent(stroke, forKey: .stroke)
            try c.encodeIfPresent(lineWidth, forKey: .lineWidth)
            try c.encodeIfPresent(lineCap, forKey: .lineCap)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .polyline(let points, let closed, let fill, let stroke, let lineWidth, let opacity, let accented):
            try c.encode("polyline", forKey: .op)
            try c.encode(points, forKey: .points)
            try c.encodeIfPresent(closed, forKey: .closed)
            try c.encodeIfPresent(fill, forKey: .fill)
            try c.encodeIfPresent(stroke, forKey: .stroke)
            try c.encodeIfPresent(lineWidth, forKey: .lineWidth)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .text(let text, let x, let y, let fontSize, let weight, let color, let anchor, let opacity, let accented):
            try c.encode("text", forKey: .op)
            try c.encode(text, forKey: .text)
            try c.encode(x, forKey: .x)
            try c.encode(y, forKey: .y)
            try c.encodeIfPresent(fontSize, forKey: .fontSize)
            try c.encodeIfPresent(weight, forKey: .weight)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(anchor, forKey: .anchor)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .symbol(let name, let x, let y, let size, let color, let opacity, let accented):
            try c.encode("symbol", forKey: .op)
            try c.encode(name, forKey: .name)
            try c.encode(x, forKey: .x)
            try c.encode(y, forKey: .y)
            try c.encodeIfPresent(size, forKey: .size)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .linearGradient(
            let x, let y, let width, let height, let cornerRadius, let start, let end, let stops, let opacity,
            let accented):
            try c.encode("linearGradient", forKey: .op)
            try c.encode(x, forKey: .x)
            try c.encode(y, forKey: .y)
            try c.encode(width, forKey: .width)
            try c.encode(height, forKey: .height)
            try c.encodeIfPresent(cornerRadius, forKey: .cornerRadius)
            try c.encode(start, forKey: .start)
            try c.encode(end, forKey: .end)
            try c.encode(stops, forKey: .stops)
            try c.encodeIfPresent(opacity, forKey: .opacity)
            try c.encodeIfPresent(accented, forKey: .accented)
        }
    }
}

public indirect enum WidgetNode: Codable, Sendable, Hashable {
    case vstack(alignment: TextAlignmentToken?, spacing: Double?, padding: Double?, children: [WidgetNode])
    case hstack(alignment: VerticalAlignmentToken?, spacing: Double?, padding: Double?, children: [WidgetNode])
    case grid(columns: Int, spacing: Double?, children: [WidgetNode])
    case text(
        text: String, markdown: Bool?, style: TextStyleToken?, weight: FontWeightToken?, color: String?,
        lineLimit: Int?, alignment: TextAlignmentToken?, accented: Bool?)
    case symbol(name: String, size: Double?, color: String?, accented: Bool?)
    case metric(
        label: String, value: String, delta: String?, deltaColor: String?, symbol: String?, color: String?,
        accented: Bool?)
    case progress(label: String?, value: Double, total: Double?, color: String?, showValue: Bool?, accented: Bool?)
    case chart(kind: ChartKind, points: [ChartPoint], height: Double?, color: String?, showAxes: Bool?, accented: Bool?)
    case badge(text: String, symbol: String?, color: String?, accented: Bool?)
    case divider
    case spacer(minLength: Double?)
    case canvas(viewBox: [Double], height: Double?, ops: [CanvasOp])

    private enum CodingKeys: String, CodingKey {
        case type, alignment, spacing, padding, children, columns
        case text, markdown, style, weight, color
        case lineLimit = "line_limit"
        case accented, name, size
        case label, value, delta
        case deltaColor = "delta_color"
        case symbol, total
        case showValue = "show_value"
        case kind, points, height
        case showAxes = "show_axes"
        case minLength = "min_length"
        case viewBox = "view_box"
        case ops
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let type = try c.decode(String.self, forKey: .type)
        switch type {
        case "vstack":
            self = .vstack(
                alignment: try c.decodeIfPresent(TextAlignmentToken.self, forKey: .alignment),
                spacing: try c.decodeIfPresent(Double.self, forKey: .spacing),
                padding: try c.decodeIfPresent(Double.self, forKey: .padding),
                children: try c.decode([WidgetNode].self, forKey: .children)
            )
        case "hstack":
            self = .hstack(
                alignment: try c.decodeIfPresent(VerticalAlignmentToken.self, forKey: .alignment),
                spacing: try c.decodeIfPresent(Double.self, forKey: .spacing),
                padding: try c.decodeIfPresent(Double.self, forKey: .padding),
                children: try c.decode([WidgetNode].self, forKey: .children)
            )
        case "grid":
            self = .grid(
                columns: try c.decode(Int.self, forKey: .columns),
                spacing: try c.decodeIfPresent(Double.self, forKey: .spacing),
                children: try c.decode([WidgetNode].self, forKey: .children)
            )
        case "text":
            self = .text(
                text: try c.decode(String.self, forKey: .text),
                markdown: try c.decodeIfPresent(Bool.self, forKey: .markdown),
                style: try c.decodeIfPresent(TextStyleToken.self, forKey: .style),
                weight: try c.decodeIfPresent(FontWeightToken.self, forKey: .weight),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                lineLimit: try c.decodeIfPresent(Int.self, forKey: .lineLimit),
                alignment: try c.decodeIfPresent(TextAlignmentToken.self, forKey: .alignment),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "symbol":
            self = .symbol(
                name: try c.decode(String.self, forKey: .name),
                size: try c.decodeIfPresent(Double.self, forKey: .size),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "metric":
            self = .metric(
                label: try c.decode(String.self, forKey: .label),
                value: try c.decode(String.self, forKey: .value),
                delta: try c.decodeIfPresent(String.self, forKey: .delta),
                deltaColor: try c.decodeIfPresent(String.self, forKey: .deltaColor),
                symbol: try c.decodeIfPresent(String.self, forKey: .symbol),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "progress":
            self = .progress(
                label: try c.decodeIfPresent(String.self, forKey: .label),
                value: try c.decode(Double.self, forKey: .value),
                total: try c.decodeIfPresent(Double.self, forKey: .total),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                showValue: try c.decodeIfPresent(Bool.self, forKey: .showValue),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "chart":
            self = .chart(
                kind: try c.decode(ChartKind.self, forKey: .kind),
                points: try c.decode([ChartPoint].self, forKey: .points),
                height: try c.decodeIfPresent(Double.self, forKey: .height),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                showAxes: try c.decodeIfPresent(Bool.self, forKey: .showAxes),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "badge":
            self = .badge(
                text: try c.decode(String.self, forKey: .text),
                symbol: try c.decodeIfPresent(String.self, forKey: .symbol),
                color: try c.decodeIfPresent(String.self, forKey: .color),
                accented: try c.decodeIfPresent(Bool.self, forKey: .accented)
            )
        case "divider":
            self = .divider
        case "spacer":
            self = .spacer(minLength: try c.decodeIfPresent(Double.self, forKey: .minLength))
        case "canvas":
            self = .canvas(
                viewBox: try c.decode([Double].self, forKey: .viewBox),
                height: try c.decodeIfPresent(Double.self, forKey: .height),
                ops: try c.decode([CanvasOp].self, forKey: .ops)
            )
        default:
            throw DecodingError.dataCorruptedError(
                forKey: .type, in: c, debugDescription: "Unknown widget node type: \(type)")
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .vstack(let alignment, let spacing, let padding, let children):
            try c.encode("vstack", forKey: .type)
            try c.encodeIfPresent(alignment, forKey: .alignment)
            try c.encodeIfPresent(spacing, forKey: .spacing)
            try c.encodeIfPresent(padding, forKey: .padding)
            try c.encode(children, forKey: .children)
        case .hstack(let alignment, let spacing, let padding, let children):
            try c.encode("hstack", forKey: .type)
            try c.encodeIfPresent(alignment, forKey: .alignment)
            try c.encodeIfPresent(spacing, forKey: .spacing)
            try c.encodeIfPresent(padding, forKey: .padding)
            try c.encode(children, forKey: .children)
        case .grid(let columns, let spacing, let children):
            try c.encode("grid", forKey: .type)
            try c.encode(columns, forKey: .columns)
            try c.encodeIfPresent(spacing, forKey: .spacing)
            try c.encode(children, forKey: .children)
        case .text(let text, let markdown, let style, let weight, let color, let lineLimit, let alignment, let accented):
            try c.encode("text", forKey: .type)
            try c.encode(text, forKey: .text)
            try c.encodeIfPresent(markdown, forKey: .markdown)
            try c.encodeIfPresent(style, forKey: .style)
            try c.encodeIfPresent(weight, forKey: .weight)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(lineLimit, forKey: .lineLimit)
            try c.encodeIfPresent(alignment, forKey: .alignment)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .symbol(let name, let size, let color, let accented):
            try c.encode("symbol", forKey: .type)
            try c.encode(name, forKey: .name)
            try c.encodeIfPresent(size, forKey: .size)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .metric(let label, let value, let delta, let deltaColor, let symbol, let color, let accented):
            try c.encode("metric", forKey: .type)
            try c.encode(label, forKey: .label)
            try c.encode(value, forKey: .value)
            try c.encodeIfPresent(delta, forKey: .delta)
            try c.encodeIfPresent(deltaColor, forKey: .deltaColor)
            try c.encodeIfPresent(symbol, forKey: .symbol)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .progress(let label, let value, let total, let color, let showValue, let accented):
            try c.encode("progress", forKey: .type)
            try c.encodeIfPresent(label, forKey: .label)
            try c.encode(value, forKey: .value)
            try c.encodeIfPresent(total, forKey: .total)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(showValue, forKey: .showValue)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .chart(let kind, let points, let height, let color, let showAxes, let accented):
            try c.encode("chart", forKey: .type)
            try c.encode(kind, forKey: .kind)
            try c.encode(points, forKey: .points)
            try c.encodeIfPresent(height, forKey: .height)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(showAxes, forKey: .showAxes)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .badge(let text, let symbol, let color, let accented):
            try c.encode("badge", forKey: .type)
            try c.encode(text, forKey: .text)
            try c.encodeIfPresent(symbol, forKey: .symbol)
            try c.encodeIfPresent(color, forKey: .color)
            try c.encodeIfPresent(accented, forKey: .accented)
        case .divider:
            try c.encode("divider", forKey: .type)
        case .spacer(let minLength):
            try c.encode("spacer", forKey: .type)
            try c.encodeIfPresent(minLength, forKey: .minLength)
        case .canvas(let viewBox, let height, let ops):
            try c.encode("canvas", forKey: .type)
            try c.encode(viewBox, forKey: .viewBox)
            try c.encodeIfPresent(height, forKey: .height)
            try c.encode(ops, forKey: .ops)
        }
    }
}

public struct WidgetPayload: Codable, Sendable, Hashable {
    public var schemaVersion: Int
    public var title: String?
    public var subtitle: String?
    public var updatedAt: String?
    public var refreshIntervalSeconds: Int?
    public var accentColor: String?
    public var overflow: WidgetOverflowMode?
    public var body: WidgetNode
    public var families: [String: WidgetNode]?

    private enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case title, subtitle
        case updatedAt = "updated_at"
        case refreshIntervalSeconds = "refresh_interval_seconds"
        case accentColor = "accent_color"
        case overflow
        case body, families
    }

    public init(
        schemaVersion: Int = 1,
        title: String? = nil,
        subtitle: String? = nil,
        updatedAt: String? = nil,
        refreshIntervalSeconds: Int? = nil,
        accentColor: String? = nil,
        overflow: WidgetOverflowMode? = nil,
        body: WidgetNode,
        families: [String: WidgetNode]? = nil
    ) {
        self.schemaVersion = schemaVersion
        self.title = title
        self.subtitle = subtitle
        self.updatedAt = updatedAt
        self.refreshIntervalSeconds = refreshIntervalSeconds
        self.accentColor = accentColor
        self.overflow = overflow
        self.body = body
        self.families = families
    }

    public var effectiveOverflow: WidgetOverflowMode {
        overflow ?? .auto
    }

    public func node(for family: WidgetFamilyKey) -> WidgetNode {
        families?[family.rawValue] ?? body
    }

    public static let placeholder = WidgetPayload(
        title: "Hermes Widget",
        accentColor: "cyan",
        body: .vstack(
            alignment: .leading,
            spacing: 6,
            padding: nil,
            children: [
                .hstack(
                    alignment: .center,
                    spacing: 6,
                    padding: nil,
                    children: [
                        .symbol(name: "sparkles", size: 15, color: "accent", accented: true),
                        .text(
                            text: "**Hermes**", markdown: true, style: .headline, weight: .semibold, color: nil,
                            lineLimit: 1, alignment: nil, accented: true),
                    ]
                ),
                .text(
                    text: "Connect your Hermes server to receive live updates.", markdown: false, style: .caption,
                    weight: nil, color: "secondary", lineLimit: 2, alignment: nil, accented: nil),
            ]
        )
    )
}

public struct WidgetEnvelope: Codable, Sendable, Hashable {
    public var widgetId: String
    public var deviceId: String?
    public var scope: String
    public var revision: Int
    public var etag: String
    public var updatedAt: Double
    public var payload: WidgetPayload

    private enum CodingKeys: String, CodingKey {
        case widgetId = "widget_id"
        case deviceId = "device_id"
        case scope, revision, etag
        case updatedAt = "updated_at"
        case payload
    }

    public init(
        widgetId: String, deviceId: String? = nil, scope: String = "shared", revision: Int, etag: String,
        updatedAt: Double, payload: WidgetPayload
    ) {
        self.widgetId = widgetId
        self.deviceId = deviceId
        self.scope = scope
        self.revision = revision
        self.etag = etag
        self.updatedAt = updatedAt
        self.payload = payload
    }
}

public struct WidgetSlotSummary: Codable, Sendable, Hashable, Identifiable {
    public var id: String { widgetId }
    public var widgetId: String
    public var title: String
    public var scope: String
    public var revision: Int
    public var etag: String
    public var updatedAt: Double

    private enum CodingKeys: String, CodingKey {
        case widgetId = "widget_id"
        case title, scope, revision, etag
        case updatedAt = "updated_at"
    }
}

public struct DevicePublicInfo: Codable, Sendable, Hashable {
    public var deviceId: String
    public var deviceName: String
    public var platform: String
    public var osVersion: String
    public var hasPushToken: Bool
    public var apnsEnvironment: String
    public var pushMode: String
    public var activeSlots: [String]

    private enum CodingKeys: String, CodingKey {
        case deviceId = "device_id"
        case deviceName = "device_name"
        case platform
        case osVersion = "os_version"
        case hasPushToken = "has_push_token"
        case apnsEnvironment = "apns_environment"
        case pushMode = "push_mode"
        case activeSlots = "active_slots"
    }
}

public struct PairRequest: Codable, Sendable {
    public var pairingToken: String
    public var deviceName: String
    public var platform: String
    public var osVersion: String
    public var apnsEnvironment: String
    public var pushMode: String
    public var apnsToken: String?
    public var activeSlots: [String]

    private enum CodingKeys: String, CodingKey {
        case pairingToken = "pairing_token"
        case deviceName = "device_name"
        case platform
        case osVersion = "os_version"
        case apnsEnvironment = "apns_environment"
        case pushMode = "push_mode"
        case apnsToken = "apns_token"
        case activeSlots = "active_slots"
    }

    public init(
        pairingToken: String, deviceName: String, platform: String, osVersion: String, apnsEnvironment: String,
        pushMode: String, apnsToken: String? = nil, activeSlots: [String] = []
    ) {
        self.pairingToken = pairingToken
        self.deviceName = deviceName
        self.platform = platform
        self.osVersion = osVersion
        self.apnsEnvironment = apnsEnvironment
        self.pushMode = pushMode
        self.apnsToken = apnsToken
        self.activeSlots = activeSlots
    }
}

public struct PairResponse: Codable, Sendable {
    public var device: DevicePublicInfo
    public var bearerToken: String

    private enum CodingKeys: String, CodingKey {
        case device
        case bearerToken = "bearer_token"
    }
}

public struct DevicePushRegistration: Codable, Sendable {
    public var apnsToken: String?
    public var apnsEnvironment: String
    public var pushMode: String
    public var osVersion: String?
    public var activeSlots: [String]?

    private enum CodingKeys: String, CodingKey {
        case apnsToken = "apns_token"
        case apnsEnvironment = "apns_environment"
        case pushMode = "push_mode"
        case osVersion = "os_version"
        case activeSlots = "active_slots"
    }

    public init(
        apnsToken: String?, apnsEnvironment: String, pushMode: String, osVersion: String? = nil,
        activeSlots: [String]? = nil
    ) {
        self.apnsToken = apnsToken
        self.apnsEnvironment = apnsEnvironment
        self.pushMode = pushMode
        self.osVersion = osVersion
        self.activeSlots = activeSlots
    }
}

public struct WidgetUpdateEvent: Codable, Sendable, Hashable {
    public var event: String
    public var widgetId: String?
    public var deviceId: String?
    public var scope: String?
    public var revision: Int?
    public var etag: String?
    public var updatedAt: Double?
    public var deleted: Int?

    private enum CodingKeys: String, CodingKey {
        case event
        case widgetId = "widget_id"
        case deviceId = "device_id"
        case scope, revision, etag
        case updatedAt = "updated_at"
        case deleted
    }
}
