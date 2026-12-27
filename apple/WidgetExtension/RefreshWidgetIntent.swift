import AppIntents
import Foundation
import HermesWidgetCore
import WidgetKit

struct RefreshWidgetIntent: AppIntent {
    static let title: LocalizedStringResource = "Refresh Hermes Widget"
    static let description = IntentDescription("Fetch the latest widget content from Hermes.")

    @Parameter(title: "Widget ID")
    var widgetId: String

    init() {
        self.widgetId = AppConfig.defaultSlotID
    }

    init(widgetId: String) {
        self.widgetId = widgetId
    }

    func perform() async throws -> some IntentResult {
        let store = AppConfig.makeStore()
        guard let credentials = AppConfig.loadCredentials(from: store) else {
            return .result()
        }
        let client = HermesAPIClient()
        let result = try await client.fetchWidget(
            credentials: credentials,
            widgetId: widgetId,
            etag: nil
        )
        switch result {
        case .updated(let envelope):
            store.remove(widgetId: widgetId)
            _ = try? store.save(envelope)
        case .notModified:
            if let existing = store.load(widgetId: widgetId) {
                _ = try? store.save(existing.envelope, cachedAt: Date())
            }
        case .notFound:
            store.remove(widgetId: widgetId)
        }
        WidgetCenter.shared.reloadTimelines(ofKind: AppConfig.widgetKind)
        return .result()
    }
}
