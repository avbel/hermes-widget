import CoreGraphics
import Foundation

public struct WidgetContentSize: Codable, Sendable, Hashable {
    public var width: Double
    public var height: Double

    public init(width: Double, height: Double) {
        self.width = width
        self.height = height
    }
}

/// Usable content area per family, measured while the widget renders and uploaded on a later sync.
/// WidgetKit exposes the real margins only inside the view, where networking is not possible.
public struct WidgetSizeStore: Sendable {
    private struct Record: Codable {
        var sizes: [String: WidgetContentSize] = [:]
        var reportedSizes: [String: WidgetContentSize]?
        var reportedDeviceId: String?
    }

    private let fileURL: URL

    public init(baseDirectory: URL) {
        fileURL = baseDirectory.appending(path: "widget_sizes.json")
    }

    public func record(_ size: CGSize, for family: WidgetFamilyKey) {
        guard size.width.isFinite, size.height.isFinite, size.width >= 1, size.height >= 1 else {
            return
        }
        let measured = WidgetContentSize(
            width: (size.width * 10).rounded(.down) / 10,
            height: (size.height * 10).rounded(.down) / 10
        )
        let current = load()
        guard current.sizes[family.rawValue] != measured else {
            return
        }
        var updated = current
        updated.sizes[family.rawValue] = measured
        save(updated)
    }

    public func pendingSizes(deviceId: String) -> [String: WidgetContentSize]? {
        let current = load()
        let isReported = current.reportedDeviceId == deviceId && current.reportedSizes == current.sizes
        return current.sizes.isEmpty || isReported ? nil : current.sizes
    }

    public func markReported(_ sizes: [String: WidgetContentSize], deviceId: String) {
        var updated = load()
        updated.reportedSizes = sizes
        updated.reportedDeviceId = deviceId
        save(updated)
    }

    private func load() -> Record {
        guard let data = try? Data(contentsOf: fileURL),
            let record = try? JSONDecoder().decode(Record.self, from: data)
        else {
            return Record()
        }
        return record
    }

    // A failed write only delays the report: the next render measures again.
    private func save(_ record: Record) {
        guard let data = try? JSONEncoder().encode(record) else {
            return
        }
        try? data.write(to: fileURL, options: .atomic)
    }
}
