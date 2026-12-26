import Foundation

public enum PayloadValidationError: Error, Sendable, Equatable, CustomStringConvertible {
    case message(String)

    public var description: String {
        switch self {
        case .message(let msg): return msg
        }
    }
}

public enum PayloadValidator {
    public static let maxPayloadBytes = 65_536
    public static let maxTreeDepth = 6
    public static let maxNodes = 80
    public static let maxCanvasOps = 120
    public static let maxPolylinePoints = 200
    public static let maxChartPoints = 60

    private static let allowedColorNames: Set<String> = [
        "primary", "secondary", "tertiary", "accent", "surface",
        "positive", "warning", "danger",
        "blue", "purple", "pink", "red", "orange", "yellow",
        "green", "teal", "cyan", "indigo", "mint",
    ]

    public static func isValidSymbolName(_ name: String) -> Bool {
        guard !name.isEmpty, name.count <= 80 else { return false }
        return name.unicodeScalars.allSatisfy { s in
            (s.value >= 0x30 && s.value <= 0x39)  // 0-9
                || (s.value >= 0x41 && s.value <= 0x5A)  // A-Z
                || (s.value >= 0x61 && s.value <= 0x7A)  // a-z
                || s == "." || s == "_" || s == "-"
        }
    }

    public static func isValidColorToken(_ token: String) -> Bool {
        if allowedColorNames.contains(token) { return true }
        guard token.hasPrefix("#"), token.count == 7 || token.count == 9 else { return false }
        return token.dropFirst().unicodeScalars.allSatisfy { s in
            (s.value >= 0x30 && s.value <= 0x39) || (s.value >= 0x41 && s.value <= 0x46)
                || (s.value >= 0x61 && s.value <= 0x66)
        }
    }

    public static func validate(data: Data) throws -> WidgetPayload {
        if data.count > maxPayloadBytes {
            throw PayloadValidationError.message("Payload size \(data.count) exceeds max \(maxPayloadBytes) bytes.")
        }
        let payload = try JSONDecoder().decode(WidgetPayload.self, from: data)
        let errors = validate(payload)
        if let first = errors.first {
            throw PayloadValidationError.message(first)
        }
        return payload
    }

    public static func validate(_ payload: WidgetPayload) -> [String] {
        var errors: [String] = []
        if payload.schemaVersion != 1 {
            errors.append("Unsupported schema_version: \(payload.schemaVersion).")
        }
        if let accent = payload.accentColor, !isValidColorToken(accent) {
            errors.append("Invalid accent_color: \(accent)")
        }
        if let interval = payload.refreshIntervalSeconds, !(300...86_400).contains(interval) {
            errors.append("refresh_interval_seconds must be within 300...86400.")
        }

        var bodyCount = 0
        walkNode(payload.body, path: "$.body", depth: 0, count: &bodyCount, errors: &errors)

        if let families = payload.families {
            let allowed = Set(WidgetFamilyKey.allCases.map(\.rawValue))
            for (key, node) in families {
                if !allowed.contains(key) {
                    errors.append("Unknown family key: \(key)")
                }
                var famCount = 0
                walkNode(node, path: "$.families.\(key)", depth: 0, count: &famCount, errors: &errors)
            }
        }
        return errors
    }

    private static func checkFinite(_ values: [Double], path: String, errors: inout [String]) {
        if values.contains(where: { !$0.isFinite }) {
            errors.append("\(path): numeric values must be finite.")
        }
    }

    private static func walkNode(_ node: WidgetNode, path: String, depth: Int, count: inout Int, errors: inout [String])
    {
        count += 1
        if depth > maxTreeDepth {
            errors.append("\(path): nesting depth \(depth) exceeds max \(maxTreeDepth).")
            return
        }
        if count > maxNodes {
            if count == maxNodes + 1 {
                errors.append("\(path): total node count exceeds max \(maxNodes).")
            }
            return
        }

        switch node {
        case .vstack(_, let spacing, let padding, let children):
            checkFinite([spacing ?? 0, padding ?? 0], path: path, errors: &errors)
            for (i, child) in children.enumerated() {
                walkNode(child, path: "\(path).children[\(i)]", depth: depth + 1, count: &count, errors: &errors)
            }
        case .hstack(_, let spacing, let padding, let children):
            checkFinite([spacing ?? 0, padding ?? 0], path: path, errors: &errors)
            for (i, child) in children.enumerated() {
                walkNode(child, path: "\(path).children[\(i)]", depth: depth + 1, count: &count, errors: &errors)
            }
        case .grid(let columns, let spacing, let children):
            if !(1...6).contains(columns) {
                errors.append("\(path).columns must be in 1...6.")
            }
            checkFinite([spacing ?? 0], path: path, errors: &errors)
            for (i, child) in children.enumerated() {
                walkNode(child, path: "\(path).children[\(i)]", depth: depth + 1, count: &count, errors: &errors)
            }
        case .text(let text, _, _, _, let color, _, _, _):
            if text.count > 1000 { errors.append("\(path).text exceeds 1000 chars.") }
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .symbol(let name, let size, let color, _):
            if !isValidSymbolName(name) { errors.append("\(path).name invalid SF Symbol: \(name)") }
            checkFinite([size ?? 0], path: path, errors: &errors)
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .metric(_, _, _, let deltaColor, let symbol, let color, _):
            if let symbol, !isValidSymbolName(symbol) { errors.append("\(path).symbol invalid SF Symbol: \(symbol)") }
            if let deltaColor, !isValidColorToken(deltaColor) {
                errors.append("\(path).delta_color invalid: \(deltaColor)")
            }
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .progress(_, let value, let total, let color, _, _):
            checkFinite([value, total ?? 1], path: path, errors: &errors)
            if value < 0 { errors.append("\(path).value must be >= 0.") }
            if let total, total <= 0 { errors.append("\(path).total must be > 0.") }
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .chart(_, let points, let height, let color, _, _):
            if points.isEmpty || points.count > maxChartPoints {
                errors.append("\(path).points count \(points.count) must be in 1...\(maxChartPoints).")
            }
            checkFinite(points.map(\.value) + [height ?? 0], path: path, errors: &errors)
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .badge(_, let symbol, let color, _):
            if let symbol, !isValidSymbolName(symbol) { errors.append("\(path).symbol invalid SF Symbol: \(symbol)") }
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .divider:
            break
        case .spacer(let minLength):
            checkFinite([minLength ?? 0], path: path, errors: &errors)
        case .canvas(let viewBox, let height, let ops):
            if viewBox.count != 2 || !viewBox[0].isFinite || !viewBox[1].isFinite || viewBox[0] <= 0 || viewBox[1] <= 0
            {
                errors.append("\(path).view_box must contain two positive finite numbers.")
            }
            checkFinite([height ?? 0], path: path, errors: &errors)
            if ops.count > maxCanvasOps {
                errors.append("\(path).ops count \(ops.count) exceeds max \(maxCanvasOps).")
            }
            for (i, op) in ops.enumerated() {
                validateCanvasOp(op, path: "\(path).ops[\(i)]", errors: &errors)
            }
        }
    }

    private static func validateCanvasOp(_ op: CanvasOp, path: String, errors: inout [String]) {
        switch op {
        case .rect(let x, let y, let w, let h, let fill, let stroke, let lw, let opacity, _):
            checkFinite([x, y, w, h, lw ?? 0, opacity ?? 1], path: path, errors: &errors)
            if w <= 0 || h <= 0 { errors.append("\(path): rect width/height must be > 0.") }
            if let fill, !isValidColorToken(fill) { errors.append("\(path).fill invalid: \(fill)") }
            if let stroke, !isValidColorToken(stroke) { errors.append("\(path).stroke invalid: \(stroke)") }
        case .roundedRect(let x, let y, let w, let h, let cr, let fill, let stroke, let lw, let opacity, _):
            checkFinite([x, y, w, h, cr ?? 0, lw ?? 0, opacity ?? 1], path: path, errors: &errors)
            if w <= 0 || h <= 0 { errors.append("\(path): roundedRect width/height must be > 0.") }
            if let fill, !isValidColorToken(fill) { errors.append("\(path).fill invalid: \(fill)") }
            if let stroke, !isValidColorToken(stroke) { errors.append("\(path).stroke invalid: \(stroke)") }
        case .circle(let cx, let cy, let r, let fill, let stroke, let lw, let opacity, _):
            checkFinite([cx, cy, r, lw ?? 0, opacity ?? 1], path: path, errors: &errors)
            if r <= 0 { errors.append("\(path): circle radius must be > 0.") }
            if let fill, !isValidColorToken(fill) { errors.append("\(path).fill invalid: \(fill)") }
            if let stroke, !isValidColorToken(stroke) { errors.append("\(path).stroke invalid: \(stroke)") }
        case .arc(let cx, let cy, let r, let s, let e, _, let stroke, let lw, _, let opacity, _):
            checkFinite([cx, cy, r, s, e, lw ?? 0, opacity ?? 1], path: path, errors: &errors)
            if r <= 0 { errors.append("\(path): arc radius must be > 0.") }
            if let stroke, !isValidColorToken(stroke) { errors.append("\(path).stroke invalid: \(stroke)") }
        case .line(let x1, let y1, let x2, let y2, let stroke, let lw, _, let opacity, _):
            checkFinite([x1, y1, x2, y2, lw ?? 0, opacity ?? 1], path: path, errors: &errors)
            if let stroke, !isValidColorToken(stroke) { errors.append("\(path).stroke invalid: \(stroke)") }
        case .polyline(let pts, _, let fill, let stroke, let lw, let opacity, _):
            if pts.count < 2 || pts.count > maxPolylinePoints {
                errors.append("\(path).points count \(pts.count) must be in 2...\(maxPolylinePoints).")
            }
            checkFinite(pts.flatMap { [$0.x, $0.y] } + [lw ?? 0, opacity ?? 1], path: path, errors: &errors)
            if let fill, !isValidColorToken(fill) { errors.append("\(path).fill invalid: \(fill)") }
            if let stroke, !isValidColorToken(stroke) { errors.append("\(path).stroke invalid: \(stroke)") }
        case .text(_, let x, let y, let fs, _, let color, _, let opacity, _):
            checkFinite([x, y, fs ?? 12, opacity ?? 1], path: path, errors: &errors)
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .symbol(let name, let x, let y, let size, let color, let opacity, _):
            if !isValidSymbolName(name) { errors.append("\(path).name invalid SF Symbol: \(name)") }
            checkFinite([x, y, size ?? 14, opacity ?? 1], path: path, errors: &errors)
            if let color, !isValidColorToken(color) { errors.append("\(path).color invalid: \(color)") }
        case .linearGradient(let x, let y, let w, let h, let cr, let start, let end, let stops, let opacity, _):
            checkFinite(
                [x, y, w, h, cr ?? 0, start.x, start.y, end.x, end.y, opacity ?? 1], path: path, errors: &errors)
            if w <= 0 || h <= 0 { errors.append("\(path): linearGradient width/height must be > 0.") }
            if stops.count < 2 || stops.count > 6 {
                errors.append("\(path).stops count must be in 2...6.")
            }
            for stop in stops {
                checkFinite([stop.offset, stop.opacity ?? 1], path: path, errors: &errors)
                if !isValidColorToken(stop.color) { errors.append("\(path).stops color invalid: \(stop.color)") }
            }
        }
    }
}
