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
        ZStack(alignment: .topTrailing) {
            LiquidGlassWidgetView(
                payload: entry.payload,
                family: familyKey,
                isStale: entry.isStale
            )

            Button(intent: RefreshWidgetIntent(widgetId: entry.widgetId)) {
                Image(systemName: "arrow.clockwise")
                    .widgetAccentedRenderingMode(.accentedDesaturated)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(4)
            }
            .buttonStyle(.plain)
        }
        .containerBackground(.fill.tertiary, for: .widget)
    }
}
