import Charts
import SwiftUI
import WidgetKit

public enum WidgetOverflowPolicy {
    public static func scaleSteps(for mode: WidgetOverflowMode) -> [CGFloat] {
        switch mode {
        case .auto:
            return [1.0, 0.90, 0.80]
        case .fit:
            return [1.0, 0.90, 0.80, 0.70, 0.60, 0.50]
        case .truncate:
            return [1.0]
        }
    }

    public static func resolve(
        naturalHeight: CGFloat,
        availableHeight: CGFloat,
        mode: WidgetOverflowMode
    ) -> (scale: CGFloat, clipped: Bool) {
        let steps = scaleSteps(for: mode)
        for step in steps {
            if naturalHeight * step <= availableHeight {
                return (step, false)
            }
        }
        return (steps.last ?? 1.0, true)
    }
}

private struct ScaledLayout: Layout {
    let scale: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let child = subviews.first, scale > 0 else { return .zero }
        let unscaledWidth = proposal.width.map { $0 / scale }
        let childSize = child.sizeThatFits(ProposedViewSize(width: unscaledWidth, height: nil))
        return CGSize(
            width: proposal.width ?? childSize.width * scale,
            height: childSize.height * scale
        )
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let child = subviews.first, scale > 0, bounds.width > 0 else { return }
        let unscaledWidth = bounds.width / scale
        let naturalHeight = child.sizeThatFits(ProposedViewSize(width: unscaledWidth, height: nil)).height
        child.place(
            at: CGPoint(x: bounds.minX, y: bounds.minY),
            anchor: .topLeading,
            proposal: ProposedViewSize(
                width: unscaledWidth,
                height: max(naturalHeight, bounds.height / scale)
            )
        )
    }
}

private struct AdaptiveOverflowContainer<Content: View>: View {
    let mode: WidgetOverflowMode
    @ViewBuilder let content: () -> Content

    var body: some View {
        ViewThatFits(in: .vertical) {
            switch mode {
            case .auto:
                scaledCandidate(1.0)
                scaledCandidate(0.90)
                scaledCandidate(0.80)
                clippedFallback(0.80)
            case .fit:
                scaledCandidate(1.0)
                scaledCandidate(0.90)
                scaledCandidate(0.80)
                scaledCandidate(0.70)
                scaledCandidate(0.60)
                scaledCandidate(0.50)
                clippedFallback(0.50)
            case .truncate:
                scaledCandidate(1.0)
                clippedFallback(1.0)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func scaledCandidate(_ scale: CGFloat) -> some View {
        ScaledLayout(scale: scale) {
            content()
                .scaleEffect(scale, anchor: .topLeading)
        }
    }

    private func clippedFallback(_ scale: CGFloat) -> some View {
        ScaledLayout(scale: scale) {
            content()
                .scaleEffect(scale, anchor: .topLeading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .clipped()
        .mask(
            LinearGradient(
                stops: [
                    .init(color: .black, location: 0.0),
                    .init(color: .black, location: 0.86),
                    .init(color: .clear, location: 1.0),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        )
    }
}

public struct LiquidGlassWidgetView: View {
    public let payload: WidgetPayload
    public let family: WidgetFamilyKey
    public let isStale: Bool

    @Environment(\.widgetRenderingMode) private var renderingMode

    public init(payload: WidgetPayload, family: WidgetFamilyKey, isStale: Bool = false) {
        self.payload = payload
        self.family = family
        self.isStale = isStale
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            AdaptiveOverflowContainer(mode: payload.effectiveOverflow) {
                WidgetNodeView(
                    node: payload.node(for: family), accentColor: payload.accentColor, renderingMode: renderingMode
                )
            }

            if isStale {
                HStack(spacing: 4) {
                    Image(systemName: "clock.badge.exclamationmark")
                        .widgetAccentedRenderingMode(.accentedDesaturated)
                        .font(.caption2)
                    Text("Cached")
                        .font(.caption2)
                }
                .foregroundStyle(.secondary)
            }
        }
    }
}

public struct WidgetNodeView: View {
    public let node: WidgetNode
    public let accentColor: String?
    public let renderingMode: WidgetRenderingMode

    public init(node: WidgetNode, accentColor: String? = nil, renderingMode: WidgetRenderingMode = .fullColor) {
        self.node = node
        self.accentColor = accentColor
        self.renderingMode = renderingMode
    }

    public var body: some View {
        switch node {
        case .vstack(let alignment, let spacing, let padding, let children):
            VStack(alignment: SemanticStyle.horizontalAlignment(alignment), spacing: CGFloat(spacing ?? 6)) {
                ForEach(Array(children.enumerated()), id: \.offset) { _, child in
                    WidgetNodeView(node: child, accentColor: accentColor, renderingMode: renderingMode)
                }
            }
            .padding(CGFloat(padding ?? 0))

        case .hstack(let alignment, let spacing, let padding, let children):
            HStack(alignment: SemanticStyle.verticalAlignment(alignment), spacing: CGFloat(spacing ?? 6)) {
                ForEach(Array(children.enumerated()), id: \.offset) { _, child in
                    WidgetNodeView(node: child, accentColor: accentColor, renderingMode: renderingMode)
                }
            }
            .padding(CGFloat(padding ?? 0))

        case .grid(let columns, let spacing, let children):
            let gridItems = Array(
                repeating: GridItem(.flexible(), spacing: CGFloat(spacing ?? 8), alignment: .topLeading),
                count: max(1, min(6, columns)))
            LazyVGrid(columns: gridItems, alignment: .leading, spacing: CGFloat(spacing ?? 8)) {
                ForEach(Array(children.enumerated()), id: \.offset) { _, child in
                    WidgetNodeView(node: child, accentColor: accentColor, renderingMode: renderingMode)
                }
            }

        case .text(let text, let markdown, let style, let weight, let color, let lineLimit, let alignment, let accented):
            renderedText(text, markdown: markdown ?? false)
                .font(SemanticStyle.font(for: style, weight: weight))
                .foregroundStyle(SemanticStyle.color(for: color, accentFallback: accentColor))
                .multilineTextAlignment(SemanticStyle.textAlignment(alignment))
                .lineLimit(lineLimit)
                .minimumScaleFactor(lineLimit != nil ? 0.75 : 1.0)
                .maybeWidgetAccentable(accented ?? false)

        case .symbol(let name, let size, let color, let accented):
            if PayloadValidator.isValidSymbolName(name) {
                Image(systemName: name)
                    .widgetAccentedRenderingMode(renderingMode == .fullColor ? .fullColor : .accentedDesaturated)
                    .font(.system(size: CGFloat(size ?? 16), weight: .semibold))
                    .foregroundStyle(SemanticStyle.color(for: color, accentFallback: accentColor))
                    .maybeWidgetAccentable(accented ?? false)
            }

        case .metric(let label, let value, let delta, let deltaColor, let symbol, let color, let accented):
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    if let symbol, PayloadValidator.isValidSymbolName(symbol) {
                        Image(systemName: symbol)
                            .widgetAccentedRenderingMode(.accentedDesaturated)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Text(label)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(value)
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(SemanticStyle.color(for: color, accentFallback: accentColor))
                        .minimumScaleFactor(0.7)
                        .lineLimit(1)
                        .maybeWidgetAccentable(accented ?? false)
                    if let delta {
                        Text(delta)
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(
                                SemanticStyle.color(for: deltaColor ?? "secondary", accentFallback: accentColor)
                            )
                            .lineLimit(1)
                    }
                }
            }

        case .progress(let label, let value, let total, let color, let showValue, let accented):
            let denom = max(total ?? 1.0, 0.0001)
            let clamped = min(max(value, 0), denom)
            VStack(alignment: .leading, spacing: 3) {
                if label != nil || (showValue ?? false) {
                    HStack {
                        if let label {
                            Text(label)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 4)
                        if showValue ?? false {
                            Text("\(Int((clamped / denom) * 100))%")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                ProgressView(value: clamped, total: denom)
                    .tint(SemanticStyle.color(for: color ?? "accent", accentFallback: accentColor))
                    .maybeWidgetAccentable(accented ?? false)
            }

        case .chart(let kind, let points, let height, let color, let showAxes, let accented):
            let tint = SemanticStyle.color(for: color ?? "accent", accentFallback: accentColor)
            Chart(Array(points.enumerated()), id: \.offset) { _, point in
                switch kind {
                case .line:
                    LineMark(
                        x: .value("Label", point.label),
                        y: .value("Value", point.value)
                    )
                    .foregroundStyle(tint)
                    .interpolationMethod(.catmullRom)
                case .area:
                    AreaMark(
                        x: .value("Label", point.label),
                        y: .value("Value", point.value)
                    )
                    .foregroundStyle(tint.opacity(0.28))
                    .interpolationMethod(.catmullRom)
                    LineMark(
                        x: .value("Label", point.label),
                        y: .value("Value", point.value)
                    )
                    .foregroundStyle(tint)
                    .interpolationMethod(.catmullRom)
                case .bar:
                    BarMark(
                        x: .value("Label", point.label),
                        y: .value("Value", point.value)
                    )
                    .foregroundStyle(tint)
                    .cornerRadius(3)
                }
            }
            .chartXAxis((showAxes ?? false) ? .automatic : .hidden)
            .chartYAxis((showAxes ?? false) ? .automatic : .hidden)
            .frame(height: CGFloat(height ?? 64))
            .maybeWidgetAccentable(accented ?? false)

        case .badge(let text, let symbol, let color, let accented):
            let tint = SemanticStyle.color(for: color ?? "accent", accentFallback: accentColor)
            HStack(spacing: 3) {
                if let symbol, PayloadValidator.isValidSymbolName(symbol) {
                    Image(systemName: symbol)
                        .font(.caption2.weight(.semibold))
                }
                Text(text)
                    .font(.caption2.weight(.semibold))
                    .lineLimit(1)
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(tint.opacity(renderingMode == .fullColor ? 0.16 : 0.12), in: Capsule())
            .maybeWidgetAccentable(accented ?? false)

        case .divider:
            Divider()

        case .spacer(let minLength):
            Spacer(minLength: minLength.map { CGFloat($0) })

        case .canvas(let viewBox, let height, let ops):
            VirtualCanvasView(viewBox: viewBox, height: height, ops: ops, accentColor: accentColor)
        }
    }

    @ViewBuilder
    private func renderedText(_ raw: String, markdown: Bool) -> some View {
        if markdown,
            let attributed = try? AttributedString(
                markdown: raw,
                options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)
            )
        {
            Text(attributed)
        } else {
            Text(raw)
        }
    }
}
