import Foundation
import HermesWidgetCore
import WidgetKit

@available(iOS 26.0, macOS 26.0, *)
struct HermesWidgetPushHandler: WidgetPushHandler {
    func pushTokenDidChange(_ pushInfo: WidgetPushInfo, widgets: [WidgetInfo]) {
        let tokenHex = pushInfo.token.map { String(format: "%02x", $0) }.joined()
        let activeSlots = widgets.compactMap { widgetInfo -> String? in
            widgetInfo.widgetConfigurationIntent(of: SelectWidgetSlotIntent.self)?.slot?.id
        }

        let store = AppConfig.makeStore()
        guard let credentials = AppConfig.loadCredentials(from: store) else {
            return
        }

        let registration = DevicePushRegistration(
            apnsToken: tokenHex,
            apnsEnvironment: AppConfig.apnsEnvironment,
            pushMode: "widget",
            osVersion: AppConfig.osVersionString,
            activeSlots: activeSlots
        )

        Task {
            let client = HermesAPIClient()
            _ = try? await client.registerPushToken(credentials: credentials, registration: registration)
        }
    }
}
