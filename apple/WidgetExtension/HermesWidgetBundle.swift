import SwiftUI
import WidgetKit

@main
struct HermesWidgetBundle: WidgetBundle {
    var body: some Widget {
        HermesSlotWidget()
    }
}

struct HermesSlotWidget: Widget {
    let kind = AppConfig.widgetKind

    var body: some WidgetConfiguration {
        let base = AppIntentConfiguration(
            kind: kind,
            intent: SelectWidgetSlotIntent.self,
            provider: HermesTimelineProvider()
        ) { entry in
            HermesWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("Hermes AI Widget")
        .description("Displays live Liquid Glass content pushed from your Hermes Agent.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .systemExtraLarge])

        if #available(iOS 26.0, macOS 26.0, *) {
            return base.pushHandler(HermesWidgetPushHandler.self)
        } else {
            return base
        }
    }
}
