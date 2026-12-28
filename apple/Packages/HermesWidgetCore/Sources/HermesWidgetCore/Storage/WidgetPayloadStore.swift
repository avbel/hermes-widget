import Foundation
import Security

public struct CachedWidgetEntry: Codable, Sendable, Equatable {
    public var envelope: WidgetEnvelope
    public var cachedAt: Date

    public init(envelope: WidgetEnvelope, cachedAt: Date = Date()) {
        self.envelope = envelope
        self.cachedAt = cachedAt
    }

    public func isStale(now: Date = Date(), maxAgeSeconds: TimeInterval? = nil) -> Bool {
        let threshold =
            maxAgeSeconds
            ?? TimeInterval(max(envelope.payload.refreshIntervalSeconds ?? 900, 300) * 2)
        return now.timeIntervalSince(cachedAt) > threshold
    }
}

public final class WidgetPayloadStore: @unchecked Sendable {
    public let baseDirectory: URL
    private let fm = FileManager.default
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    private let lock = NSLock()

    public init(baseDirectory: URL) {
        self.baseDirectory = baseDirectory
        try? fm.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
    }

    public static func appGroup(identifier: String) -> WidgetPayloadStore {
        if let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: identifier) {
            return WidgetPayloadStore(
                baseDirectory: container.appending(path: "HermesWidgetCache", directoryHint: .isDirectory))
        }
        let fallback = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
            .appending(path: "HermesWidgetCache", directoryHint: .isDirectory)
        return WidgetPayloadStore(baseDirectory: fallback)
    }

    public var sizes: WidgetSizeStore {
        WidgetSizeStore(baseDirectory: baseDirectory)
    }

    private func fileURL(for widgetId: String) -> URL {
        let safe = widgetId.replacingOccurrences(of: "/", with: "_")
        return baseDirectory.appending(path: "slot_\(safe).json")
    }

    private var slotsIndexURL: URL {
        baseDirectory.appending(path: "slots_index.json")
    }

    private var credentialsFallbackURL: URL {
        baseDirectory.appending(path: "credentials.json")
    }

    @discardableResult
    public func save(_ envelope: WidgetEnvelope, cachedAt: Date = Date()) throws -> CachedWidgetEntry {
        lock.lock()
        defer { lock.unlock() }

        let url = fileURL(for: envelope.widgetId)
        if let existingData = try? Data(contentsOf: url),
            let existing = try? decoder.decode(CachedWidgetEntry.self, from: existingData),
            envelope.revision < existing.envelope.revision
        {
            return existing
        }

        let entry = CachedWidgetEntry(envelope: envelope, cachedAt: cachedAt)
        try fm.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
        let data = try encoder.encode(entry)
        try data.write(to: url, options: .atomic)
        return entry
    }

    public func load(widgetId: String) -> CachedWidgetEntry? {
        lock.lock()
        defer { lock.unlock() }

        let url = fileURL(for: widgetId)
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? decoder.decode(CachedWidgetEntry.self, from: data)
    }

    public func remove(widgetId: String) {
        lock.lock()
        defer { lock.unlock() }
        try? fm.removeItem(at: fileURL(for: widgetId))
    }

    public func saveSlots(_ slots: [WidgetSlotSummary]) throws {
        lock.lock()
        defer { lock.unlock() }
        try fm.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
        let data = try encoder.encode(slots)
        try data.write(to: slotsIndexURL, options: .atomic)
    }

    public func loadSlots() -> [WidgetSlotSummary] {
        lock.lock()
        defer { lock.unlock() }
        guard let data = try? Data(contentsOf: slotsIndexURL),
            let slots = try? decoder.decode([WidgetSlotSummary].self, from: data)
        else {
            return []
        }
        return slots
    }

    private func baseKeychainQuery(service: String, accessGroup: String?) -> [String: Any] {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: "hermes-device-credentials",
        ]
        #if os(macOS)
            query[kSecUseDataProtectionKeychain as String] = true
        #endif
        if let accessGroup {
            query[kSecAttrAccessGroup as String] = accessGroup
        }
        return query
    }

    public func saveCredentials(_ credentials: HermesCredentials, keychainService: String, accessGroup: String? = nil)
        throws
    {
        let data = try encoder.encode(credentials)
        let query = baseKeychainQuery(service: keychainService, accessGroup: accessGroup)
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock,
        ]
        var status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var addQuery = query
            addQuery.merge(attributes) { _, new in new }
            status = SecItemAdd(addQuery as CFDictionary, nil)
        }
        if status != errSecSuccess {
            lock.lock()
            defer { lock.unlock() }
            try fm.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
            try data.write(to: credentialsFallbackURL, options: .atomic)
            try? fm.setAttributes([.posixPermissions: 0o600], ofItemAtPath: credentialsFallbackURL.path)
        }
    }

    public func loadCredentials(keychainService: String, accessGroup: String? = nil) -> HermesCredentials? {
        var query = baseKeychainQuery(service: keychainService, accessGroup: accessGroup)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
            let data = result as? Data,
            let creds = try? decoder.decode(HermesCredentials.self, from: data)
        {
            return creds
        }
        lock.lock()
        defer { lock.unlock() }
        guard let data = try? Data(contentsOf: credentialsFallbackURL) else { return nil }
        return try? decoder.decode(HermesCredentials.self, from: data)
    }

    public func clearCredentials(keychainService: String, accessGroup: String? = nil) {
        let query = baseKeychainQuery(service: keychainService, accessGroup: accessGroup)
        SecItemDelete(query as CFDictionary)
        lock.lock()
        defer { lock.unlock() }
        try? fm.removeItem(at: credentialsFallbackURL)
    }
}
