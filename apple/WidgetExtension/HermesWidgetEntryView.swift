import AppIntents
import HermesWidgetCore
import SwiftUI
import WidgetKit

struct HermesWidgetEntryView: View {
    let entry: HermesTimelineEntry

    @Environment(\.widgetFamily) private var widgetFamily
    @Environment(\.showsWidgetContainerBackground) private var showsContainerBackground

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
            .background {
                // StandBy and similar contexts drop the background and use other margins, so they are not measured.
                if showsContainerBackground {
                    GeometryReader { proxy in
                        measuredArea(proxy.size)
                    }
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .containerBackground(.fill.tertiary, for: .widget)
    }

    // Widgets never run onAppear or onGeometryChange, so the size is recorded while the body is evaluated.
    private func measuredArea(_ size: CGSize) -> Color {
        AppConfig.makeStore().sizes.record(size, for: familyKey)
        return .clear
    }
}
