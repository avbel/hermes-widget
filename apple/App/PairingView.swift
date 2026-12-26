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
                        TextField("https://hermes.tailnet.ts.net", text: $serverURL)
                            .textFieldStyle(.roundedBorder)
                            .autocorrectionDisabled()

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

                    if let errorMessage {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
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
            .onAppear {
                if serverURL.isEmpty,
                    let existing = controller.credentials?.baseURL.absoluteString
                {
                    serverURL = existing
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
    }

    #if os(macOS)
        private func importQR(from item: PhotosPickerItem) async {
            isDecodingQR = true
            errorMessage = nil
            defer {
                isDecodingQR = false
                selectedPhotoItem = nil
            }
            guard let data = try? await item.loadTransferable(type: Data.self) else {
                errorMessage = "Could not load the selected photo."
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
