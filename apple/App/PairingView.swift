import HermesWidgetCore
import SwiftUI

#if os(macOS)
    import PhotosUI
#endif

#if canImport(UIKit)
    import UIKit
#endif

struct PairingView: View {
    @Bindable var controller: LiveSyncController
    var onDismiss: (() -> Void)?

    @State private var serverURL = ""
    @State private var pairingToken = ""
    @State private var deviceName = Self.defaultDeviceName
    @State private var pairingURI = ""
    #if os(macOS)
        @State private var selectedPhotoItem: PhotosPickerItem?
        @State private var isDecodingQR = false
    #endif
    #if os(iOS)
        @State private var isShowingCameraScanner = false
    #endif
    @State private var isSubmitting = false
    @State private var isCheckingServer = false
    @State private var activeCheckID = UUID()
    @State private var serverCheckStatus: PluginCompatibilityStatus?
    @State private var isShowingSetupGuide = false
    @State private var isConfirmingDisconnect = false
    @State private var errorMessage: String?

    private static var defaultDeviceName: String {
        #if os(macOS)
            return Host.current().localizedName ?? "Mac"
        #else
            return UIDevice.current.name
        #endif
    }

    private var canSubmit: Bool {
        #if os(macOS)
            let busy = isSubmitting || isDecodingQR
        #else
            let busy = isSubmitting
        #endif
        return !busy
            && !serverURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !pairingToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    VStack(alignment: .leading, spacing: 6) {
                        Label("Connect Hermes Agent", systemImage: "sparkles")
                            .font(.title2.weight(.semibold))
                        Text(
                            "Pair over LAN, Tailscale HTTPS, or an external HTTPS endpoint using a one-time token from `hermes widget pair`."
                        )
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    }

                    VStack(alignment: .leading, spacing: 12) {
                        Text("Import QR Code or Pairing URI")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)

                        #if os(iOS)
                            Button {
                                isShowingCameraScanner = true
                            } label: {
                                HStack {
                                    Image(systemName: "camera.viewfinder")
                                    Text("Scan QR with Camera")
                                        .fontWeight(.medium)
                                    Spacer()
                                }
                                .padding(.vertical, 6)
                            }
                            .buttonStyle(.borderedProminent)
                            .disabled(isSubmitting)
                        #endif

                        #if os(macOS)
                            let decodingQR = isDecodingQR
                            PhotosPicker(selection: $selectedPhotoItem, matching: .images) {
                                HStack {
                                    if decodingQR {
                                        ProgressView()
                                            .controlSize(.small)
                                    } else {
                                        Image(systemName: "qrcode.viewfinder")
                                    }
                                    Text(decodingQR ? "Reading QR Code…" : "Import QR from Photo")
                                        .fontWeight(.medium)
                                    Spacer()
                                }
                                .padding(.vertical, 6)
                            }
                            .buttonStyle(.bordered)
                            .disabled(decodingQR)
                        #endif

                        HStack {
                            TextField("hermes-widget://pair?url=...&token=...", text: $pairingURI)
                                .textFieldStyle(.roundedBorder)
                                .autocorrectionDisabled()
                            Button("Parse") {
                                parseURI(pairingURI)
                            }
                            .buttonStyle(.bordered)
                        }

                        Divider()

                        Text("Server URL")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        HStack {
                            TextField("https://hermes.tailnet.ts.net", text: $serverURL)
                                .textFieldStyle(.roundedBorder)
                                .autocorrectionDisabled()
                            Button {
                                Task { await checkServer() }
                            } label: {
                                if isCheckingServer {
                                    ProgressView()
                                        .controlSize(.small)
                                } else {
                                    Text("Check Server")
                                }
                            }
                            .buttonStyle(.bordered)
                            .disabled(
                                isCheckingServer || serverURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }

                        if let serverCheckStatus {
                            serverStatusRow(serverCheckStatus)
                        }

                        Text("One-Time Pairing Token")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        SecureField("hw_pair_...", text: $pairingToken)
                            .textFieldStyle(.roundedBorder)

                        Text("Device Name")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        TextField("Device Name", text: $deviceName)
                            .textFieldStyle(.roundedBorder)
                    }
                    .padding()
                    .adaptiveGlassCard(cornerRadius: 20)

                    Button {
                        isShowingSetupGuide = true
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "puzzlepiece.extension")
                            Text("First time? How to install the Hermes plugin")
                                .font(.footnote.weight(.medium))
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal)
                    .padding(.vertical, 10)
                    .adaptiveGlassCard(cornerRadius: 16)

                    if let banner = activeErrorBanner {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(alignment: .top, spacing: 10) {
                                Image(systemName: banner.icon)
                                    .foregroundStyle(banner.color)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(banner.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(banner.color)
                                    Text(banner.message)
                                        .font(.footnote)
                                        .foregroundStyle(.primary)
                                        .textSelection(.enabled)
                                }
                                Spacer(minLength: 0)
                            }
                            if banner.showSetupGuide {
                                Button("View Install / Update Instructions") {
                                    isShowingSetupGuide = true
                                }
                                .font(.footnote.weight(.medium))
                                .buttonStyle(.bordered)
                                .tint(banner.color)
                            }
                        }
                        .padding()
                        .background(
                            banner.color.opacity(0.12),
                            in: RoundedRectangle(cornerRadius: 16)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 16)
                                .strokeBorder(banner.color.opacity(0.45), lineWidth: 1)
                        )
                    }

                    Button {
                        Task { await submitPairing() }
                    } label: {
                        HStack {
                            Spacer()
                            if isSubmitting {
                                ProgressView()
                            } else {
                                Text("Pair Device")
                                    .fontWeight(.semibold)
                            }
                            Spacer()
                        }
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!canSubmit)

                    if controller.credentials != nil {
                        Button(role: .destructive) {
                            isConfirmingDisconnect = true
                        } label: {
                            HStack {
                                Spacer()
                                Text("Disconnect Current Server")
                                Spacer()
                            }
                        }
                        .buttonStyle(.borderless)
                        .confirmationDialog(
                            "Disconnect from your current Hermes server?",
                            isPresented: $isConfirmingDisconnect,
                            titleVisibility: .visible
                        ) {
                            Button("Disconnect", role: .destructive) {
                                controller.disconnect()
                                onDismiss?()
                            }
                            Button("Cancel", role: .cancel) {}
                        }
                    }
                }
                .padding()
            }
            .toolbar {
                if let onDismiss {
                    ToolbarItem(placement: .cancellationAction) {
                        Button {
                            onDismiss()
                        } label: {
                            Label("Back", systemImage: "chevron.backward")
                        }
                    }
                }
            }
            .task {
                if serverURL.isEmpty,
                    let existing = controller.credentials?.baseURL.absoluteString
                {
                    serverURL = existing
                }
                if !serverURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    await checkServer()
                }
            }
            #if os(macOS)
                .onChange(of: selectedPhotoItem) { _, newItem in
                    guard let newItem else { return }
                    Task { await importQR(from: newItem) }
                }
            #endif
            #if os(iOS)
                .sheet(isPresented: $isShowingCameraScanner) {
                    CameraQRScannerSheet { payload in
                        applyDecodedQR(payload)
                    }
                }
            #endif
            .sheet(isPresented: $isShowingSetupGuide) {
                PluginSetupGuideView(
                    status: serverCheckStatus ?? .checking,
                    errorMessage: errorMessage ?? controller.lastError,
                    onRecheck: serverURL.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        ? nil
                        : { await checkServer() },
                    onDismiss: { isShowingSetupGuide = false }
                )
            }
        }
    }

    private func applyDecodedQR(_ decoded: String) {
        guard let parsed = PairingURIParser.parse(decoded) else {
            errorMessage = "QR code does not contain a Hermes pairing URI."
            return
        }
        pairingURI = decoded
        serverURL = parsed.url
        pairingToken = parsed.token
        errorMessage = nil
        Task { await checkServer() }
    }

    #if os(macOS)
        private func importQR(from item: PhotosPickerItem) async {
            isDecodingQR = true
            errorMessage = nil
            defer {
                isDecodingQR = false
                selectedPhotoItem = nil
            }
            let data: Data
            do {
                guard let loaded = try await item.loadTransferable(type: Data.self) else {
                    errorMessage = "Could not load the selected photo."
                    return
                }
                data = loaded
            } catch {
                errorMessage = "Could not load the selected photo: \(error.localizedDescription)"
                return
            }
            let decoded = await Task.detached {
                QRCodeDecoder.decodePayload(from: data)
            }.value
            guard let decoded else {
                errorMessage = "No QR code found in the selected photo."
                return
            }
            applyDecodedQR(decoded)
        }
    #endif

    private func parseURI(_ raw: String) {
        guard let parsed = PairingURIParser.parse(raw) else {
            errorMessage = "Expected a hermes-widget://pair?url=...&token=... URI."
            return
        }
        serverURL = parsed.url
        pairingToken = parsed.token
        errorMessage = nil
        Task { await checkServer() }
    }

    private var activeErrorBanner: (icon: String, color: Color, title: String, message: String, showSetupGuide: Bool)? {
        var lines: [String] = []
        var title = "Connection Error"
        var icon = "exclamationmark.triangle.fill"
        var color: Color = .red
        var showSetupGuide = false

        if let serverCheckStatus {
            switch serverCheckStatus {
            case .notInstalled(let detail):
                title = "Hermes Widget Plugin Not Installed"
                icon = "xmark.octagon.fill"
                color = .red
                showSetupGuide = true
                lines.append(detail)
            case .outdated(let installed, let required):
                title = "Hermes Widget Plugin Outdated"
                icon = "exclamationmark.triangle.fill"
                color = .orange
                showSetupGuide = true
                let currentLabel = installed.map { "v\($0)" } ?? "unknown version"
                lines.append("Detected \(currentLabel), but this app requires hermes-widget v\(required)+.")
            case .unreachable(let detail):
                title = "Hermes Connection Not Established"
                icon = "wifi.exclamationmark"
                color = .red
                showSetupGuide = true
                lines.append(detail)
            case .checking, .compatible:
                break
            }
        }

        if let errorMessage, !errorMessage.isEmpty, !lines.contains(errorMessage) {
            lines.append(errorMessage)
        }
        if let lastError = controller.lastError, !lastError.isEmpty, !lines.contains(lastError) {
            lines.append(lastError)
        }

        guard !lines.isEmpty else { return nil }
        return (icon, color, title, lines.joined(separator: "\n"), showSetupGuide)
    }

    @ViewBuilder
    private func serverStatusRow(_ status: PluginCompatibilityStatus) -> some View {
        HStack(alignment: .top, spacing: 8) {
            switch status {
            case .checking:
                ProgressView()
                    .controlSize(.small)
                Text("Checking server…")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            case .compatible(let version, let apnsConfigured):
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(.green)
                Text(apnsConfigured ? "Plugin v\(version) ready · APNs OK" : "Plugin v\(version) ready · APNs unset")
                    .font(.caption)
                    .foregroundStyle(.green)
                    .textSelection(.enabled)
            case .outdated(let installed, let required):
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundStyle(.orange)
                Text("Update needed (\(installed.map { "v\($0)" } ?? "old") → v\(required)+)")
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .textSelection(.enabled)
                Spacer()
                Button("How to Update") {
                    isShowingSetupGuide = true
                }
                .font(.caption.weight(.medium))
            case .notInstalled(let detail):
                Image(systemName: "xmark.octagon.fill")
                    .foregroundStyle(.red)
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .textSelection(.enabled)
                Spacer()
                Button("Install Guide") {
                    isShowingSetupGuide = true
                }
                .font(.caption.weight(.medium))
            case .unreachable(let detail):
                Image(systemName: "wifi.exclamationmark")
                    .foregroundStyle(.red)
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .textSelection(.enabled)
            }
        }
    }

    @discardableResult
    private func checkServer() async -> PluginCompatibilityStatus {
        let checkID = UUID()
        activeCheckID = checkID
        errorMessage = nil
        guard let url = URL(string: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)),
            let scheme = url.scheme?.lowercased(),
            scheme == "http" || scheme == "https"
        else {
            let invalid = PluginCompatibilityStatus.unreachable(detail: "Enter a valid http:// or https:// server URL.")
            serverCheckStatus = invalid
            isCheckingServer = false
            return invalid
        }
        isCheckingServer = true
        serverCheckStatus = .checking
        let result = await HermesAPIClient().checkPluginHealth(
            baseURL: url,
            minimumVersion: AppConfig.minimumPluginVersion
        )
        guard activeCheckID == checkID else { return result }
        serverCheckStatus = result
        isCheckingServer = false
        if url == controller.credentials?.baseURL {
            controller.pluginStatus = result
            if result.isCompatible {
                controller.lastError = nil
            }
        }
        return result
    }

    private func submitPairing() async {
        guard let url = URL(string: serverURL.trimmingCharacters(in: .whitespacesAndNewlines)),
            let scheme = url.scheme?.lowercased(),
            scheme == "http" || scheme == "https"
        else {
            errorMessage = "Enter a valid http:// or https:// server URL."
            return
        }
        isSubmitting = true
        errorMessage = nil

        let status = await checkServer()
        switch status {
        case .unreachable(let detail):
            errorMessage = "Could not connect to Hermes server: \(detail)"
            isSubmitting = false
            return
        case .notInstalled(let detail):
            errorMessage = "Hermes Widget plugin is not installed: \(detail)"
            isSubmitting = false
            return
        case .outdated(let installed, let required):
            let currentLabel = installed.map { "v\($0)" } ?? "unknown"
            errorMessage =
                "Hermes Widget plugin is outdated (\(currentLabel) → requires v\(required)+). Update the plugin and retry."
            isSubmitting = false
            return
        case .checking, .compatible:
            break
        }

        do {
            try await controller.applyPairing(
                url: url,
                token: pairingToken.trimmingCharacters(in: .whitespacesAndNewlines),
                deviceName: deviceName.trimmingCharacters(in: .whitespacesAndNewlines)
            )
            onDismiss?()
        } catch {
            errorMessage = error.localizedDescription
        }
        isSubmitting = false
    }
}
