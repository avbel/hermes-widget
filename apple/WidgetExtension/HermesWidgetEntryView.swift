import AppIntents
import HermesWidgetCore
import SwiftUI
import WidgetKit

struct HermesWidgetEntryView: View {
    let entry: HermesTimelineEntry

    @Environment(\.widgetFamily) private var widgetFamily

    private var familyKey: WidgetFamilyKey {
        switch widgetFamily {
        case .systemSmall: return .small
        case .systemMedium: return .medium
        case .systemLarge: return .large
        case .systemExtraLarge: return .extraLarge
        default: return .medium
        }
    }

    var body: some View {
        Button(intent: RefreshWidgetIntent(widgetId: entry.widgetId)) {
            LiquidGlassWidgetView(
                payload: entry.payload,
                family: familyKey,
                isStale: entry.isStale
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .containerBackground(.fill.tertiary, for: .widget)
    }
}
