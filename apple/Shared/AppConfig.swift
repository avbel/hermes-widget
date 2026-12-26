import Foundation
import HermesWidgetCore

enum AppConfig {
    static let teamIdentifier = "CDKE67FT62"
    static let bundleIdentifier = "com.belchikov.aiwidget"
    static let appGroupIdentifier = "group.com.belchikov.aiwidget"
    static let keychainService = "com.belchikov.aiwidget.credentials"
    static let keychainAccessGroup = "\(teamIdentifier).\(bundleIdentifier)"
    static let widgetKind = "com.belchikov.aiwidget.slot"
    static let defaultSlotID = "daily-brief"
    static let minimumPluginVersion = SemanticVersion(major: 0, minor: 2, patch: 0)
    static let pluginRepoSlug = "<owner>/hermes-widget"

    static var apnsEnvironment: String {
        #if DEBUG
            return "sandbox"
        #else
            return "production"
        #endif
    }

    static var platformName: String {
        #if os(macOS)
            return "macos"
        #elseif os(iOS)
            return "ios"
        #else
            return "apple"
        #endif
    }

    static var osVersionString: String {
        let v = ProcessInfo.processInfo.operatingSystemVersion
        return "\(v.majorVersion).\(v.minorVersion).\(v.patchVersion)"
    }

    static var preferredPushMode: String {
        if #available(iOS 26.0, macOS 26.0, *) {
            return "widget"
        }
        #if os(iOS)
            return "background"
        #else
            return "none"
        #endif
    }

    static func makeStore() -> WidgetPayloadStore {
        WidgetPayloadStore.appGroup(identifier: appGroupIdentifier)
    }

    static func loadCredentials(from store: WidgetPayloadStore = makeStore()) -> HermesCredentials? {
        store.loadCredentials(keychainService: keychainService, accessGroup: keychainAccessGroup)
    }

    static func saveCredentials(_ credentials: HermesCredentials, to store: WidgetPayloadStore = makeStore()) throws {
        try store.saveCredentials(credentials, keychainService: keychainService, accessGroup: keychainAccessGroup)
    }

    static func clearCredentials(from store: WidgetPayloadStore = makeStore()) {
        store.clearCredentials(keychainService: keychainService, accessGroup: keychainAccessGroup)
    }
}
