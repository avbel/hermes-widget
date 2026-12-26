import HermesWidgetCore
import SwiftUI

@main
struct HermesWidgetApp: App {
    #if os(iOS)
        @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    #endif

    @Environment(\.scenePhase) private var scenePhase
    @State private var controller = LiveSyncController()

    var body: some Scene {
        WindowGroup {
            Group {
                if controller.credentials == nil {
                    PairingView(controller: controller)
                } else {
                    DashboardView(controller: controller)
                }
            }
            .task {
                if let creds = controller.credentials {
                    try? AppConfig.saveCredentials(creds)
                    await PushTokenSync.syncWidgetPushInfoIfAvailable()
                    await controller.refreshSlots()
                    controller.startSSE()
                }
            }
            .onChange(of: scenePhase) { _, newPhase in
                guard newPhase == .active, controller.credentials != nil else { return }
                Task {
                    await PushTokenSync.syncWidgetPushInfoIfAvailable()
                    await controller.refreshSlots()
                    controller.startSSE()
                }
            }
            .onOpenURL { url in
                guard url.scheme == "hermes-widget",
                    let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
                    let rawURL = items.first(where: { $0.name == "url" })?.value,
                    let serverURL = URL(string: rawURL),
                    let token = items.first(where: { $0.name == "token" })?.value
                else {
                    return
                }
                Task {
                    try? await controller.applyPairing(url: serverURL, token: token, deviceName: "Apple Device")
                }
            }
        }
    }
}
