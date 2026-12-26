import Foundation
import HermesWidgetCore
import WidgetKit

#if os(iOS)
    import UIKit

    final class AppDelegate: NSObject, UIApplicationDelegate {
        func application(
            _ application: UIApplication,
            didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
        ) -> Bool {
            if #unavailable(iOS 26.0) {
                application.registerForRemoteNotifications()
            }
            return true
        }

        func application(
            _ application: UIApplication,
            didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
        ) {
            if #available(iOS 26.0, *) {
                // OS 26+ uses WidgetPushHandler tokens for widget reloads.
                return
            }
            let tokenHex = deviceToken.map { String(format: "%02x", $0) }.joined()
            Task {
                await PushTokenSync.upload(tokenHex: tokenHex, pushMode: "background")
            }
        }

        func application(
            _ application: UIApplication,
            didReceiveRemoteNotification userInfo: [AnyHashable: Any],
            fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void
        ) {
            guard let widgetId = userInfo["widget_id"] as? String else {
                WidgetCenter.shared.reloadTimelines(ofKind: AppConfig.widgetKind)
                completionHandler(.newData)
                return
            }
            Task {
                let updated = await PushTokenSync.refreshSlot(widgetId: widgetId)
                WidgetCenter.shared.reloadTimelines(ofKind: AppConfig.widgetKind)
                completionHandler(updated ? .newData : .noData)
            }
        }
    }
#endif

enum PushTokenSync {
    @discardableResult
    static func syncWidgetPushInfoIfAvailable() async -> String? {
        if #available(iOS 26.0, macOS 26.0, *) {
            guard let info = await WidgetCenter.shared.currentPushInfo else { return nil }
            let hex = info.token.map { String(format: "%02x", $0) }.joined()
            return await upload(tokenHex: hex, pushMode: "widget")
        }
        return nil
    }

    @discardableResult
    static func upload(tokenHex: String, pushMode: String) async -> String? {
        let store = AppConfig.makeStore()
        guard let credentials = AppConfig.loadCredentials(from: store) else {
            return nil
        }
        let registration = DevicePushRegistration(
            apnsToken: tokenHex,
            apnsEnvironment: AppConfig.apnsEnvironment,
            pushMode: pushMode,
            osVersion: AppConfig.osVersionString
        )
        do {
            _ = try await HermesAPIClient().registerPushToken(credentials: credentials, registration: registration)
            return nil
        } catch {
            return "Push token registration failed: \(error.localizedDescription)"
        }
    }

    static func refreshSlot(widgetId: String) async -> Bool {
        let store = AppConfig.makeStore()
        guard let credentials = AppConfig.loadCredentials(from: store) else {
            return false
        }
        do {
            let result = try await HermesAPIClient().fetchWidget(
                credentials: credentials,
                widgetId: widgetId,
                etag: store.load(widgetId: widgetId)?.envelope.etag
            )
            switch result {
            case .updated(let envelope):
                _ = try? store.save(envelope)
                return true
            case .notModified:
                return false
            case .notFound:
                store.remove(widgetId: widgetId)
                return true
            }
        } catch {
            return false
        }
    }
}
