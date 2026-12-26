import Foundation

public struct SemanticVersion: Comparable, Codable, Sendable, Equatable, CustomStringConvertible {
    public let major: Int
    public let minor: Int
    public let patch: Int

    public init(major: Int, minor: Int, patch: Int) {
        self.major = major
        self.minor = minor
        self.patch = patch
    }

    public init?(parsing raw: String) {
        var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("v") || trimmed.hasPrefix("V") {
            trimmed.removeFirst()
        }
        if let suffixIndex = trimmed.firstIndex(where: { $0 == "-" || $0 == "+" }) {
            trimmed = String(trimmed[..<suffixIndex])
        }
        let parts = trimmed.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 3,
            let major = Int(parts[0]), major >= 0,
            let minor = Int(parts[1]), minor >= 0,
            let patch = Int(parts[2]), patch >= 0
        else {
            return nil
        }
        self.major = major
        self.minor = minor
        self.patch = patch
    }

    public var description: String {
        "\(major).\(minor).\(patch)"
    }

    public static func < (lhs: SemanticVersion, rhs: SemanticVersion) -> Bool {
        if lhs.major != rhs.major { return lhs.major < rhs.major }
        if lhs.minor != rhs.minor { return lhs.minor < rhs.minor }
        return lhs.patch < rhs.patch
    }
}

public struct ServerHealthResponse: Codable, Sendable, Equatable {
    public let status: String?
    public let plugin: String?
    public let pluginVersion: String?
    public let apiVersion: Int?
    public let apnsConfigured: Bool?
    public let timestamp: Double?

    public enum CodingKeys: String, CodingKey {
        case status
        case plugin
        case pluginVersion = "plugin_version"
        case apiVersion = "api_version"
        case apnsConfigured = "apns_configured"
        case timestamp
    }

    public init(
        status: String? = nil,
        plugin: String? = nil,
        pluginVersion: String? = nil,
        apiVersion: Int? = nil,
        apnsConfigured: Bool? = nil,
        timestamp: Double? = nil
    ) {
        self.status = status
        self.plugin = plugin
        self.pluginVersion = pluginVersion
        self.apiVersion = apiVersion
        self.apnsConfigured = apnsConfigured
        self.timestamp = timestamp
    }
}

public enum PluginCompatibilityStatus: Sendable, Equatable {
    case checking
    case compatible(version: String, apnsConfigured: Bool)
    case outdated(installed: String?, required: String)
    case notInstalled(detail: String)
    case unreachable(detail: String)

    public var isCompatible: Bool {
        if case .compatible = self { return true }
        return false
    }

    public var needsSetupGuide: Bool {
        switch self {
        case .outdated, .notInstalled:
            return true
        case .checking, .compatible, .unreachable:
            return false
        }
    }

    public static func evaluatePluginCompatibility(
        health: ServerHealthResponse,
        minimumVersion: SemanticVersion
    ) -> PluginCompatibilityStatus {
        if health.plugin == "hermes-widget" {
            if let versionString = health.pluginVersion,
                let parsed = SemanticVersion(parsing: versionString),
                parsed >= minimumVersion
            {
                return .compatible(version: parsed.description, apnsConfigured: health.apnsConfigured ?? false)
            }
            return .outdated(installed: health.pluginVersion, required: minimumVersion.description)
        }
        if health.status == "ok", health.apnsConfigured != nil, health.plugin == nil {
            return .outdated(installed: "0.1.0", required: minimumVersion.description)
        }
        return .notInstalled(detail: "Server responded on /health, but the hermes-widget plugin was not detected.")
    }
}
