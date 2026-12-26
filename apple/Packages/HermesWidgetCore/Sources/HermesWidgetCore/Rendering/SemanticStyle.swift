import SwiftUI

public enum SemanticStyle {
    public static func color(for token: String?, accentFallback: String? = nil) -> Color {
        guard let token else {
            return accentFallback.map { color(for: $0) } ?? .primary
        }
        switch token {
        case "primary": return .primary
        case "secondary": return .secondary
        case "tertiary": return .secondary.opacity(0.6)
        case "accent": return accentFallback.map { color(for: $0) } ?? .accentColor
        case "surface": return .primary.opacity(0.12)
        case "positive", "green": return .green
        case "warning", "orange": return .orange
        case "danger", "red": return .red
        case "blue": return .blue
        case "purple": return .purple
        case "pink": return .pink
        case "yellow": return .yellow
        case "teal": return .teal
        case "cyan": return .cyan
        case "indigo": return .indigo
        case "mint": return .mint
        default:
            return parseHexColor(token) ?? .primary
        }
    }

    public static func parseHexColor(_ hex: String) -> Color? {
        guard hex.hasPrefix("#") else { return nil }
        let raw = String(hex.dropFirst())
        guard raw.count == 6 || raw.count == 8, let value = UInt64(raw, radix: 16) else {
            return nil
        }
        if raw.count == 6 {
            let r = Double((value >> 16) & 0xFF) / 255.0
            let g = Double((value >> 8) & 0xFF) / 255.0
            let b = Double(value & 0xFF) / 255.0
            return Color(.sRGB, red: r, green: g, blue: b, opacity: 1.0)
        } else {
            let r = Double((value >> 24) & 0xFF) / 255.0
            let g = Double((value >> 16) & 0xFF) / 255.0
            let b = Double((value >> 8) & 0xFF) / 255.0
            let a = Double(value & 0xFF) / 255.0
            return Color(.sRGB, red: r, green: g, blue: b, opacity: a)
        }
    }

    public static func font(for style: TextStyleToken?, weight: FontWeightToken? = nil) -> Font {
        let base: Font
        switch style ?? .body {
        case .largeTitle: base = .largeTitle
        case .title: base = .title
        case .title2: base = .title2
        case .headline: base = .headline
        case .subheadline: base = .subheadline
        case .body: base = .body
        case .callout: base = .callout
        case .footnote: base = .footnote
        case .caption: base = .caption
        case .caption2: base = .caption2
        }
        guard let weight else { return base }
        return base.weight(fontWeight(weight))
    }

    public static func fontWeight(_ token: FontWeightToken?) -> Font.Weight {
        switch token ?? .regular {
        case .regular: return .regular
        case .medium: return .medium
        case .semibold: return .semibold
        case .bold: return .bold
        case .heavy: return .heavy
        }
    }

    public static func horizontalAlignment(_ token: TextAlignmentToken?) -> HorizontalAlignment {
        switch token ?? .leading {
        case .leading: return .leading
        case .center: return .center
        case .trailing: return .trailing
        }
    }

    public static func verticalAlignment(_ token: VerticalAlignmentToken?) -> VerticalAlignment {
        switch token ?? .center {
        case .top: return .top
        case .center: return .center
        case .bottom: return .bottom
        }
    }

    public static func textAlignment(_ token: TextAlignmentToken?) -> TextAlignment {
        switch token ?? .leading {
        case .leading: return .leading
        case .center: return .center
        case .trailing: return .trailing
        }
    }

    public static func lineCap(_ token: LineCapToken?) -> CGLineCap {
        switch token ?? .round {
        case .butt: return .butt
        case .round: return .round
        case .square: return .square
        }
    }
}

public struct AdaptiveGlassModifier: ViewModifier {
    public let cornerRadius: CGFloat

    public init(cornerRadius: CGFloat = 18) {
        self.cornerRadius = cornerRadius
    }

    public func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.glassEffect(.regular, in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        } else {
            content
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .strokeBorder(.white.opacity(0.18), lineWidth: 0.75)
                )
        }
    }
}

extension View {
    public func adaptiveGlassCard(cornerRadius: CGFloat = 18) -> some View {
        modifier(AdaptiveGlassModifier(cornerRadius: cornerRadius))
    }

    @ViewBuilder
    public func maybeWidgetAccentable(_ enabled: Bool) -> some View {
        if enabled {
            self.widgetAccentable()
        } else {
            self
        }
    }
}
