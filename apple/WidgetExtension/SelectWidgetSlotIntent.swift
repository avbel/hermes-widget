import AppIntents
import Foundation
import HermesWidgetCore

struct WidgetSlotEntity: AppEntity, Sendable {
    static let typeDisplayRepresentation = TypeDisplayRepresentation(name: "Widget Slot")
    static let defaultQuery = WidgetSlotEntityQuery()

    var id: String
    var title: String

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(
            title: "\(title)",
            subtitle: id == title ? nil : "\(id)"
        )
    }

    init(id: String, title: String) {
        self.id = id
        self.title = title
    }
}

struct WidgetSlotEntityQuery: EntityQuery {
    func entities(for identifiers: [String]) async throws -> [WidgetSlotEntity] {
        let cached = AppConfig.makeStore().loadSlots()
        let byId = Dictionary(uniqueKeysWithValues: cached.map { ($0.widgetId, $0.title) })
        return identifiers.map { id in
            WidgetSlotEntity(id: id, title: byId[id] ?? id)
        }
    }

    func suggestedEntities() async throws -> [WidgetSlotEntity] {
        let all = await fetchAvailableSlots()
        if all.isEmpty {
            return [WidgetSlotEntity(id: AppConfig.defaultSlotID, title: "Daily Brief")]
        }
        return all
    }

    func defaultResult() async -> WidgetSlotEntity? {
        let all = await fetchAvailableSlots()
        return all.first ?? WidgetSlotEntity(id: AppConfig.defaultSlotID, title: "Daily Brief")
    }

    private func fetchAvailableSlots() async -> [WidgetSlotEntity] {
        let store = AppConfig.makeStore()
        if let creds = AppConfig.loadCredentials(from: store) {
            do {
                let slots = try await HermesAPIClient().listSlots(credentials: creds)
                try? store.saveSlots(slots)
                return slots.map { WidgetSlotEntity(id: $0.widgetId, title: $0.title) }
            } catch {
                // Fall back to cached slot index when offline/off-VPN.
            }
        }
        return store.loadSlots().map { WidgetSlotEntity(id: $0.widgetId, title: $0.title) }
    }
}

struct SelectWidgetSlotIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "Hermes Widget Slot"
    static let description = IntentDescription("Choose which Hermes widget slot ID to display.")

    @Parameter(title: "Slot")
    var slot: WidgetSlotEntity?

    init() {}

    init(slot: WidgetSlotEntity?) {
        self.slot = slot
    }
}
