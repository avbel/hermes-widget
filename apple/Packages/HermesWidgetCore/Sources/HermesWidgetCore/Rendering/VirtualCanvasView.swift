import SwiftUI
import WidgetKit

/// Renders bounded virtual canvas ops in two passes:
/// base ops first, then an overlaid `.widgetAccentable()` pass for `accented: true` ops
/// so custom drawings adapt naturally to Clear/Tinted Liquid Glass modes.
public struct VirtualCanvasView: View {
    public let viewBox: [Double]
    public let height: Double?
    public let ops: [CanvasOp]
    public let accentColor: String?

    public init(viewBox: [Double], height: Double? = nil, ops: [CanvasOp], accentColor: String? = nil) {
        self.viewBox = viewBox
        self.height = height
        self.ops = ops
        self.accentColor = accentColor
    }

    private var baseOps: [CanvasOp] { ops.filter { !$0.isAccented } }
    private var accentedOps: [CanvasOp] { ops.filter { $0.isAccented } }

    public var body: some View {
        ZStack {
            if !baseOps.isEmpty {
                canvasLayer(ops: baseOps)
            }
            if !accentedOps.isEmpty {
                canvasLayer(ops: accentedOps)
                    .widgetAccentable()
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: height.map { CGFloat($0) })
    }

    private func canvasLayer(ops layerOps: [CanvasOp]) -> some View {
        Canvas { context, size in
            let vbW = viewBox.count == 2 && viewBox[0] > 0 ? viewBox[0] : Double(max(size.width, 1))
            let vbH = viewBox.count == 2 && viewBox[1] > 0 ? viewBox[1] : Double(max(size.height, 1))
            let scale = min(Double(size.width) / vbW, Double(size.height) / vbH)
            let offsetX = (Double(size.width) - vbW * scale) * 0.5
            let offsetY = (Double(size.height) - vbH * scale) * 0.5

            context.translateBy(x: offsetX, y: offsetY)
            context.scaleBy(x: scale, y: scale)

            for op in layerOps {
                draw(op: op, in: &context)
            }
        }
    }

    private func draw(op: CanvasOp, in context: inout GraphicsContext) {
        switch op {
        case .rect(let x, let y, let width, let height, let fill, let stroke, let lineWidth, let opacity, _):
            let rect = CGRect(x: x, y: y, width: width, height: height)
            let path = Path(rect)
            paint(
                path: path, fill: fill, stroke: stroke, lineWidth: lineWidth ?? 1, lineCap: .butt,
                opacity: opacity ?? 1, in: &context)

        case .roundedRect(
            let x, let y, let width, let height, let cornerRadius, let fill, let stroke, let lineWidth, let opacity, _):
            let rect = CGRect(x: x, y: y, width: width, height: height)
            let path = Path(roundedRect: rect, cornerRadius: cornerRadius ?? 0, style: .continuous)
            paint(
                path: path, fill: fill, stroke: stroke, lineWidth: lineWidth ?? 1, lineCap: .round,
                opacity: opacity ?? 1, in: &context)

        case .circle(let cx, let cy, let radius, let fill, let stroke, let lineWidth, let opacity, _):
            let rect = CGRect(x: cx - radius, y: cy - radius, width: radius * 2, height: radius * 2)
            let path = Path(ellipseIn: rect)
            paint(
                path: path, fill: fill, stroke: stroke, lineWidth: lineWidth ?? 1, lineCap: .round,
                opacity: opacity ?? 1, in: &context)

        case .arc(
            let cx, let cy, let radius, let startAngle, let endAngle, let clockwise, let stroke, let lineWidth,
            let lineCap, let opacity, _):
            var path = Path()
            path.addArc(
                center: CGPoint(x: cx, y: cy),
                radius: radius,
                startAngle: .degrees(startAngle),
                endAngle: .degrees(endAngle),
                clockwise: clockwise ?? false
            )
            paint(
                path: path, fill: nil, stroke: stroke ?? "accent", lineWidth: lineWidth ?? 4,
                lineCap: SemanticStyle.lineCap(lineCap), opacity: opacity ?? 1, in: &context)

        case .line(let x1, let y1, let x2, let y2, let stroke, let lineWidth, let lineCap, let opacity, _):
            var path = Path()
            path.move(to: CGPoint(x: x1, y: y1))
            path.addLine(to: CGPoint(x: x2, y: y2))
            paint(
                path: path, fill: nil, stroke: stroke ?? "primary", lineWidth: lineWidth ?? 1,
                lineCap: SemanticStyle.lineCap(lineCap), opacity: opacity ?? 1, in: &context)

        case .polyline(let points, let closed, let fill, let stroke, let lineWidth, let opacity, _):
            guard let first = points.first else { return }
            var path = Path()
            path.move(to: CGPoint(x: first.x, y: first.y))
            for pt in points.dropFirst() {
                path.addLine(to: CGPoint(x: pt.x, y: pt.y))
            }
            if closed == true { path.closeSubpath() }
            paint(
                path: path, fill: fill, stroke: stroke, lineWidth: lineWidth ?? 2, lineCap: .round,
                opacity: opacity ?? 1, in: &context)

        case .text(let text, let x, let y, let fontSize, let weight, let color, let anchor, let opacity, _):
            let resolvedColor = SemanticStyle.color(for: color, accentFallback: accentColor).opacity(opacity ?? 1)
            let swiftText = Text(text)
                .font(.system(size: CGFloat(fontSize ?? 12), weight: SemanticStyle.fontWeight(weight)))
                .foregroundStyle(resolvedColor)
            let unitAnchor: UnitPoint
            switch anchor ?? .leading {
            case .leading: unitAnchor = .leading
            case .center: unitAnchor = .center
            case .trailing: unitAnchor = .trailing
            }
            context.draw(swiftText, at: CGPoint(x: x, y: y), anchor: unitAnchor)

        case .symbol(let name, let x, let y, let size, let color, let opacity, _):
            guard PayloadValidator.isValidSymbolName(name) else { return }
            let resolvedColor = SemanticStyle.color(for: color, accentFallback: accentColor).opacity(opacity ?? 1)
            let image = Text(Image(systemName: name))
                .font(.system(size: CGFloat(size ?? 14), weight: .semibold))
                .foregroundStyle(resolvedColor)
            context.draw(image, at: CGPoint(x: x, y: y), anchor: .center)

        case .linearGradient(
            let x, let y, let width, let height, let cornerRadius, let start, let end, let stops, let opacity, _):
            let rect = CGRect(x: x, y: y, width: width, height: height)
            let path = Path(roundedRect: rect, cornerRadius: cornerRadius ?? 0, style: .continuous)
            let gradientStops = stops.map { stop in
                Gradient.Stop(
                    color: SemanticStyle.color(for: stop.color, accentFallback: accentColor)
                        .opacity((stop.opacity ?? 1) * (opacity ?? 1)),
                    location: stop.offset
                )
            }
            context.fill(
                path,
                with: .linearGradient(
                    Gradient(stops: gradientStops),
                    startPoint: CGPoint(x: start.x, y: start.y),
                    endPoint: CGPoint(x: end.x, y: end.y)
                )
            )
        }
    }

    private func paint(
        path: Path,
        fill: String?,
        stroke: String?,
        lineWidth: Double,
        lineCap: CGLineCap,
        opacity: Double,
        in context: inout GraphicsContext
    ) {
        if let fill {
            context.fill(
                path, with: .color(SemanticStyle.color(for: fill, accentFallback: accentColor).opacity(opacity)))
        }
        if let stroke, lineWidth > 0 {
            context.stroke(
                path,
                with: .color(SemanticStyle.color(for: stroke, accentFallback: accentColor).opacity(opacity)),
                style: StrokeStyle(lineWidth: CGFloat(lineWidth), lineCap: lineCap, lineJoin: .round)
            )
        }
    }
}
