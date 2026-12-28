import AppIntents
import Foundation
import HermesWidgetCore
import WidgetKit

struct HermesTimelineEntry: TimelineEntry {
    let date: Date
    let widgetId: String
    let payload: WidgetPayload
    let isStale: Bool
}

struct HermesTimelineProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> HermesTimelineEntry {
        HermesTimelineEntry(
            date: Date(),
            widgetId: AppConfig.defaultSlotID,
            payload: .placeholder,
            isStale: false
        )
    }

    func snapshot(for configuration: SelectWidgetSlotIntent, in context: Context) async -> HermesTimelineEntry {
        let slotId = configuration.slot?.id ?? AppConfig.defaultSlotID
        let cached = AppConfig.makeStore().load(widgetId: slotId)
        return HermesTimelineEntry(
            date: Date(),
            widgetId: slotId,
            payload: cached?.envelope.payload ?? .placeholder,
            isStale: cached?.isStale() ?? false
        )
    }

    func timeline(for configuration: SelectWidgetSlotIntent, in context: Context) async -> Timeline<HermesTimelineEntry>
    {
        let slotId = configuration.slot?.id ?? AppConfig.defaultSlotID
        let store = AppConfig.makeStore()
        var cached = store.load(widgetId: slotId)
        var isStale = false

        if let credentials = AppConfig.loadCredentials(from: store) {
            do {
                let result = try await HermesAPIClient().fetchWidget(
                    credentials: credentials,
                    widgetId: slotId,
                    etag: cached?.envelope.etag
                )
                switch result {
                case .updated(let envelope):
                    cached = try? store.save(envelope)
                case .notModified:
                    if let existing = cached {
                        cached = try? store.save(existing.envelope, cachedAt: Date())
                    }
                case .notFound:
                    store.remove(widgetId: slotId)
                    cached = nil
                    isStale = false
                }
                await HermesAPIClient().reportWidgetSizesIfNeeded(credentials: credentials, store: store.sizes)
            } catch {
                isStale = cached != nil
            }
        } else {
            isStale = cached != nil
        }

        let payload = cached?.envelope.payload ?? .placeholder
        let interval = TimeInterval(max(payload.refreshIntervalSeconds ?? 900, 300))
        let entry = HermesTimelineEntry(
            date: Date(),
            widgetId: slotId,
            payload: payload,
            isStale: isStale || (cached?.isStale() ?? false)
        )
        return Timeline(entries: [entry], policy: .after(Date().addingTimeInterval(interval)))
    }
}
