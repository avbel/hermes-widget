import HermesWidgetCore
import SwiftUI

struct DashboardView: View {
    @Bindable var controller: LiveSyncController

    @State private var selectedSlotId: String?
    @State private var selectedFamily: WidgetFamilyKey = .medium
    @State private var previewPayload: WidgetPayload = .placeholder
    @State private var isShowingPairing = false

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
                        LabeledContent("Live SSE", value: controller.isConnectedSSE ? "Connected" : "Idle")
                        LabeledContent("Push Mode", value: AppConfig.preferredPushMode)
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
                            HStack {
                                Text(slot.widgetId)
                                Text("· r\(slot.revision)")
                                Text("· \(slot.scope)")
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
                await PushTokenSync.syncWidgetPushInfoIfAvailable()
                await controller.refreshSlots()
            }
            .toolbar {
                ToolbarItem {
                    Button {
                        Task { await controller.refreshSlots() }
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

                    if let err = controller.lastError {
                        Text(err)
                            .font(.footnote)
                            .foregroundStyle(.orange)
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
}
