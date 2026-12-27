import HermesWidgetCore
import SwiftUI

struct DashboardView: View {
    @Bindable var controller: LiveSyncController

    @State private var selectedSlotId: String?
    @State private var selectedFamily: WidgetFamilyKey = .medium
    @State private var previewPayload: WidgetPayload = .placeholder
    @State private var isShowingPairing = false
    @State private var isShowingSetupGuide = false
    @State private var didAutoPresentSetupGuide = false

    private var previewSize: CGSize {
        switch selectedFamily {
        case .small: return CGSize(width: 170, height: 170)
        case .medium: return CGSize(width: 344, height: 170)
        case .large: return CGSize(width: 344, height: 360)
        case .extraLarge: return CGSize(width: 520, height: 360)
        }
    }

    var body: some View {
        NavigationSplitView {
            List(selection: $selectedSlotId) {
                Section("Connection") {
                    if let creds = controller.credentials {
                        LabeledContent("Server", value: creds.baseURL.host() ?? creds.baseURL.absoluteString)
                        LabeledContent("Device ID", value: creds.deviceId)
                        Button {
                            isShowingSetupGuide = true
                        } label: {
                            LabeledContent("Plugin") {
                                pluginStatusLabel
                            }
                        }
                        .buttonStyle(.plain)
                        LabeledContent("Live SSE", value: controller.isConnectedSSE ? "Connected" : "Idle")
                        LabeledContent("Push Mode", value: AppConfig.preferredPushMode)
                    }
                    if controller.pluginStatus.needsSetupGuide || isUnreachableStatus {
                        Button {
                            isShowingSetupGuide = true
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Label(
                                    connectionWarningTitle,
                                    systemImage: connectionWarningIcon
                                )
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(connectionWarningColor)
                                Text(connectionWarningDetail)
                                    .font(.caption)
                                    .foregroundStyle(.primary)
                                    .textSelection(.enabled)
                                Text("Tap for copyable CLI and Hermes chat instructions.")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.vertical, 2)
                        }
                        .buttonStyle(.plain)
                    }
                    if let err = controller.lastError, !err.isEmpty {
                        Label {
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.red)
                                .textSelection(.enabled)
                        } icon: {
                            Image(systemName: "exclamationmark.circle.fill")
                                .foregroundStyle(.red)
                        }
                    }
                }

                Section("Widget Slots") {
                    if controller.slots.isEmpty {
                        Text("No widgets yet. Ask Hermes to call `widget_update`.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    ForEach(controller.slots) { slot in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(slot.title)
                                .font(.headline)
                            HStack(spacing: 4) {
                                Text(slot.widgetId == slot.title ? "rev\(slot.revision)" : "\(slot.widgetId) · rev\(slot.revision)")
                                if slot.scope == "override" {
                                    Image(systemName: "pin.fill")
                                        .imageScale(.small)
                                        .help("Device override")
                                        .accessibilityLabel("Device override")
                                }
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }
                        .tag(slot.widgetId)
                    }
                }
            }
            .navigationTitle("Hermes Widget")
            .refreshable {
                await controller.checkPluginHealth()
                if let pushError = await PushTokenSync.syncWidgetPushInfoIfAvailable() {
                    controller.lastError = pushError
                }
                await controller.refreshSlots()
            }
            .toolbar {
                ToolbarItem {
                    Button {
                        Task {
                            await controller.checkPluginHealth()
                            await controller.refreshSlots()
                        }
                    } label: {
                        Label("Refresh", systemImage: "arrow.clockwise")
                    }
                }
                ToolbarItem {
                    Button {
                        isShowingPairing = true
                    } label: {
                        Label("Connection", systemImage: "link.badge.plus")
                    }
                }
            }
            .sheet(isPresented: $isShowingPairing) {
                PairingView(controller: controller) {
                    isShowingPairing = false
                }
            }
            .sheet(isPresented: $isShowingSetupGuide) {
                PluginSetupGuideView(
                    status: controller.pluginStatus,
                    errorMessage: controller.lastError,
                    onRecheck: { await controller.checkPluginHealth() },
                    onDismiss: { isShowingSetupGuide = false }
                )
            }
            .onChange(of: controller.pluginStatus, initial: true) { _, newStatus in
                if newStatus.needsSetupGuide {
                    if !didAutoPresentSetupGuide {
                        didAutoPresentSetupGuide = true
                        isShowingSetupGuide = true
                    }
                } else if newStatus.isCompatible {
                    didAutoPresentSetupGuide = false
                }
            }
        } detail: {
            ScrollView {
                VStack(spacing: 16) {
                    Picker("Family", selection: $selectedFamily) {
                        ForEach(WidgetFamilyKey.allCases, id: \.self) { fam in
                            Text(fam.rawValue.capitalized).tag(fam)
                        }
                    }
                    .pickerStyle(.segmented)
                    .frame(maxWidth: 420)

                    LiquidGlassWidgetView(payload: previewPayload, family: selectedFamily)
                        .padding()
                        .frame(width: previewSize.width, height: previewSize.height)
                        .adaptiveGlassCard(cornerRadius: 24)

                    if let err = controller.lastError, !err.isEmpty {
                        Text(err)
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .textSelection(.enabled)
                    }
                }
                .padding()
            }
            .onChange(of: selectedSlotId) { _, newValue in
                guard let id = newValue else { return }
                previewPayload = controller.cachedPayload(for: id) ?? .placeholder
                Task {
                    if let updated = await controller.refreshSlot(widgetId: id) {
                        previewPayload = updated
                    }
                }
            }
        }
    }

    private var isUnreachableStatus: Bool {
        if case .unreachable = controller.pluginStatus { return true }
        return false
    }

    private var connectionWarningTitle: String {
        switch controller.pluginStatus {
        case .notInstalled:
            return "Hermes Widget Plugin Not Installed"
        case .outdated:
            return "Hermes Widget Plugin Outdated"
        case .unreachable:
            return "Hermes Connection Not Established"
        case .checking, .compatible:
            return "Plugin Action Required"
        }
    }

    private var connectionWarningIcon: String {
        switch controller.pluginStatus {
        case .notInstalled:
            return "xmark.octagon.fill"
        case .unreachable:
            return "wifi.exclamationmark"
        case .outdated, .checking, .compatible:
            return "exclamationmark.triangle.fill"
        }
    }

    private var connectionWarningColor: Color {
        switch controller.pluginStatus {
        case .outdated:
            return .orange
        case .notInstalled, .unreachable, .checking, .compatible:
            return .red
        }
    }

    private var connectionWarningDetail: String {
        switch controller.pluginStatus {
        case .notInstalled(let detail):
            return detail
        case .outdated(let installed, let required):
            let currentLabel = installed.map { "v\($0)" } ?? "unknown version"
            return "Detected \(currentLabel), requires hermes-widget v\(required)+."
        case .unreachable(let detail):
            return detail
        case .checking, .compatible:
            return ""
        }
    }

    @ViewBuilder
    private var pluginStatusLabel: some View {
        switch controller.pluginStatus {
        case .checking:
            Text("Checking…")
                .foregroundStyle(.secondary)
        case .compatible(let version, _):
            Text("v\(version)")
                .foregroundStyle(.green)
        case .outdated(let installed, let required):
            Text("Update (\(installed.map { "v\($0)" } ?? "old") → v\(required)+)")
                .foregroundStyle(.orange)
        case .notInstalled:
            Text("Not installed")
                .foregroundStyle(.red)
        case .unreachable:
            Text("Unreachable")
                .foregroundStyle(.red)
        }
    }
}
