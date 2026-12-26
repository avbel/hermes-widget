import Foundation
import HermesWidgetCore
import Observation
import WidgetKit

@MainActor
@Observable
final class LiveSyncController {
    var credentials: HermesCredentials?
    var slots: [WidgetSlotSummary] = []
    var isConnectedSSE = false
    var lastError: String?
    var lastEventAt: Date?

    private let store = AppConfig.makeStore()
    private let api = HermesAPIClient()
    private var sseTask: Task<Void, Never>?

    init() {
        self.credentials = AppConfig.loadCredentials(from: store)
        self.slots = store.loadSlots()
    }

    func applyPairing(url: URL, token: String, deviceName: String) async throws {
        let req = PairRequest(
            pairingToken: token,
            deviceName: deviceName,
            platform: AppConfig.platformName,
            osVersion: AppConfig.osVersionString,
            apnsEnvironment: AppConfig.apnsEnvironment,
            pushMode: AppConfig.preferredPushMode
        )
        let response = try await api.pair(baseURL: url, request: req)
        let creds = HermesCredentials(
            baseURL: url,
            deviceId: response.device.deviceId,
            bearerToken: response.bearerToken
        )
        try AppConfig.saveCredentials(creds, to: store)
        credentials = creds
        lastError = nil

        await PushTokenSync.syncWidgetPushInfoIfAvailable()
        await refreshSlots()
        startSSE()
    }

    func disconnect() {
        stopSSE()
        AppConfig.clearCredentials(from: store)
        credentials = nil
        slots = []
        lastError = nil
    }

    func refreshSlots() async {
        guard let credentials else { return }
        do {
            let fetched = try await api.listSlots(credentials: credentials)
            slots = fetched
            try? store.saveSlots(fetched)
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
    }

    func refreshSlot(widgetId: String) async -> WidgetPayload? {
        guard let credentials else { return store.load(widgetId: widgetId)?.envelope.payload }
        do {
            let result = try await api.fetchWidget(
                credentials: credentials,
                widgetId: widgetId,
                etag: store.load(widgetId: widgetId)?.envelope.etag
            )
            switch result {
            case .updated(let envelope):
                _ = try? store.save(envelope)
                WidgetCenter.shared.reloadTimelines(ofKind: AppConfig.widgetKind)
                lastError = nil
                return envelope.payload
            case .notModified:
                return store.load(widgetId: widgetId)?.envelope.payload
            case .notFound:
                store.remove(widgetId: widgetId)
                WidgetCenter.shared.reloadTimelines(ofKind: AppConfig.widgetKind)
                lastError = nil
                return nil
            }
        } catch {
            lastError = error.localizedDescription
            return store.load(widgetId: widgetId)?.envelope.payload
        }
    }

    func cachedPayload(for widgetId: String) -> WidgetPayload? {
        store.load(widgetId: widgetId)?.envelope.payload
    }

    func startSSE() {
        stopSSE()
        guard let credentials else { return }
        sseTask = Task { [weak self] in
            var backoffSeconds: UInt64 = 1
            while !Task.isCancelled {
                guard let self else { return }
                do {
                    self.isConnectedSSE = true
                    for try await event in self.api.eventStream(credentials: credentials) {
                        self.lastEventAt = Date()
                        backoffSeconds = 1
                        if event.event == "widget_updated", let widgetId = event.widgetId {
                            await self.refreshSlots()
                            _ = await self.refreshSlot(widgetId: widgetId)
                        } else if event.event == "widget_cleared", let widgetId = event.widgetId {
                            self.store.remove(widgetId: widgetId)
                            WidgetCenter.shared.reloadTimelines(ofKind: AppConfig.widgetKind)
                            await self.refreshSlots()
                        }
                    }
                } catch {
                    self.isConnectedSSE = false
                    self.lastError = error.localizedDescription
                }
                self.isConnectedSSE = false
                if Task.isCancelled { break }
                try? await Task.sleep(nanoseconds: backoffSeconds * 1_000_000_000)
                backoffSeconds = min(backoffSeconds * 2, 30)
            }
        }
    }

    func stopSSE() {
        sseTask?.cancel()
        sseTask = nil
        isConnectedSSE = false
    }
}
