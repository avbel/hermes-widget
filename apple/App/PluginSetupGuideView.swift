import HermesWidgetCore
import SwiftUI

#if canImport(UIKit)
    import UIKit
#elseif canImport(AppKit)
    import AppKit
#endif

struct PluginSetupGuideView: View {
    let status: PluginCompatibilityStatus
    var errorMessage: String?
    var onRecheck: (() async -> PluginCompatibilityStatus)?
    var onDismiss: (() -> Void)?

    @State private var currentStatus: PluginCompatibilityStatus?
    @State private var isRechecking = false
    @State private var copiedSection: CopiedSection?

    private enum CopiedSection: Equatable {
        case prompt
        case cli
    }

    private var effectiveStatus: PluginCompatibilityStatus {
        currentStatus ?? status
    }

    private var isUpdateFlow: Bool {
        if case .outdated = effectiveStatus { return true }
        return false
    }

    private var requiredVersionString: String {
        AppConfig.minimumPluginVersion.description
    }

    private var pluginInstallSubdir: String {
        "\(AppConfig.pluginRepoSlug)/hermes-plugin/hermes_widget"
    }

    private var hermesPromptText: String {
        if isUpdateFlow {
            return """
                Please update the hermes-widget plugin to v\(requiredVersionString) or newer:
                1. Run: hermes plugins install \(pluginInstallSubdir) --force --enable
                2. Ensure the `h2` package is installed in your active Hermes Python venv (check with `hermes --run-module site`).
                3. Restart the Hermes gateway and `hermes widget serve --host 127.0.0.1 --port 8787` (keep it bound to localhost behind Tailscale Serve/Funnel or a TLS reverse proxy).
                4. Run `hermes widget status` and confirm `plugin_version` is >= \(requiredVersionString).
                """
        }
        return """
            Please install and set up the hermes-widget plugin (v\(requiredVersionString) or newer):
            1. Run: hermes plugins install \(pluginInstallSubdir) --enable
            2. Ensure the `h2` package is installed in your active Hermes Python venv (check with `hermes --run-module site`).
            3. Restart the Hermes gateway and start `hermes widget serve --host 127.0.0.1 --port 8787`. Expose via Tailscale Serve/Funnel (or fallback: Caddy/nginx/Cloudflare Tunnel in front of 127.0.0.1:8787; home LAN only: --host 0.0.0.0 behind a LAN firewall, pairing http://<lan-ip>:8787). Never expose port 8787 publicly.
            4. Run `hermes widget pair --url "https://<hermes-host[:port]>" --label "iphone"` and show me the pairing URI or QR code.
            """
    }

    private var cliInstructionsText: String {
        if isUpdateFlow {
            return """
                hermes plugins install \(pluginInstallSubdir) --force --enable
                hermes gateway restart
                hermes widget status
                """
        }
        return """
            hermes plugins install \(pluginInstallSubdir) --enable
            # Ensure HTTP/2 support for APNs pushes:
            hermes --run-module site
            uv pip install --python <HERMES_VENV_PYTHON> h2
            hermes gateway restart
            hermes widget serve --host 127.0.0.1 --port 8787
            # Recommended: expose via Tailscale Serve/Funnel (never expose port 8787 publicly)
            # No Tailscale? Proxy HTTPS (Caddy/nginx/Cloudflare Tunnel) -> 127.0.0.1:8787,
            # or home LAN only: --host 0.0.0.0 + LAN firewall, pair http://<lan-ip>:8787.
            hermes widget pair --url "https://<hermes-host[:port]>" --label "iphone"
            """
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    statusBanner

                    copyableCard(
                        title: "Option 1 · Ask Hermes (Chat Prompt)",
                        subtitle:
                            "Paste this into your Hermes Agent chat so it installs or updates the plugin for you.",
                        text: hermesPromptText,
                        section: .prompt,
                        icon: "bubble.left.and.sparkles"
                    )

                    copyableCard(
                        title: "Option 2 · Run via CLI",
                        subtitle: "Run these commands on the machine hosting your Hermes Agent.",
                        text: cliInstructionsText,
                        section: .cli,
                        icon: "terminal"
                    )

                    if let onRecheck {
                        Button {
                            Task {
                                isRechecking = true
                                let updated = await onRecheck()
                                currentStatus = updated
                                isRechecking = false
                                if updated.isCompatible {
                                    try? await Task.sleep(nanoseconds: 600_000_000)
                                    onDismiss?()
                                }
                            }
                        } label: {
                            HStack {
                                Spacer()
                                if isRechecking {
                                    ProgressView()
                                        .controlSize(.small)
                                    Text("Checking…")
                                } else {
                                    Image(systemName: "arrow.clockwise")
                                    Text("Re-check Plugin")
                                        .fontWeight(.semibold)
                                }
                                Spacer()
                            }
                            .padding(.vertical, 6)
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(isRechecking)
                    }
                }
                .padding()
            }
            .navigationTitle(isUpdateFlow ? "Update Hermes Plugin" : "Install Hermes Plugin")
            #if os(iOS)
                .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                if let onDismiss {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done") {
                            onDismiss()
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var statusBanner: some View {
        let info = bannerInfo
        let isErrorState: Bool = {
            if let errorMessage, !errorMessage.isEmpty { return true }
            switch effectiveStatus {
            case .notInstalled, .outdated, .unreachable:
                return true
            case .checking, .compatible:
                return false
            }
        }()
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: info.icon)
                .font(.title3)
                .foregroundStyle(info.color)
            VStack(alignment: .leading, spacing: 4) {
                Text(info.title)
                    .font(.headline)
                    .foregroundStyle(isErrorState ? info.color : .primary)
                Text(info.message)
                    .font(.footnote)
                    .foregroundStyle(isErrorState ? .primary : .secondary)
                    .textSelection(.enabled)
                if let errorMessage, !errorMessage.isEmpty, !info.message.contains(errorMessage) {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                        .textSelection(.enabled)
                }
            }
            Spacer(minLength: 0)
        }
        .padding()
        .background(
            isErrorState ? info.color.opacity(0.12) : Color.clear,
            in: RoundedRectangle(cornerRadius: 16)
        )
        .overlay {
            if isErrorState {
                RoundedRectangle(cornerRadius: 16)
                    .strokeBorder(info.color.opacity(0.45), lineWidth: 1)
            }
        }
        .adaptiveGlassCard(cornerRadius: 16)
    }

    private var bannerInfo: (icon: String, color: Color, title: String, message: String) {
        switch effectiveStatus {
        case .compatible(let version, let apnsConfigured):
            let apnsNote = apnsConfigured ? "APNs is configured." : "APNs is not configured yet (SSE still works)."
            return (
                "checkmark.circle.fill",
                .green,
                "Plugin v\(version) Ready",
                "Your Hermes server meets the required v\(requiredVersionString)+ version. \(apnsNote)"
            )
        case .outdated(let installed, let required):
            let currentLabel = installed.map { "v\($0)" } ?? "unknown version"
            return (
                "exclamationmark.triangle.fill",
                .orange,
                "Plugin Update Required",
                "Detected \(currentLabel), but this app requires hermes-widget v\(required)+."
            )
        case .notInstalled(let detail):
            return (
                "xmark.octagon.fill",
                .red,
                "Plugin Not Detected",
                "\(detail) Install hermes-widget v\(requiredVersionString)+ to pair and sync widgets."
            )
        case .unreachable(let detail):
            return (
                "wifi.exclamationmark",
                .red,
                "Could Not Reach Server",
                "\(detail) Make sure the server is running and reachable from this device."
            )
        case .checking:
            return (
                "puzzlepiece.extension.fill",
                .accentColor,
                "Setup Hermes Plugin (v\(requiredVersionString)+)",
                "Install the hermes-widget plugin on your Hermes host before pairing this device."
            )
        }
    }

    private func copyableCard(
        title: String,
        subtitle: String,
        text: String,
        section: CopiedSection,
        icon: String
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    Label(title, systemImage: icon)
                        .font(.subheadline.weight(.semibold))
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                Button {
                    copyToClipboard(text, section: section)
                } label: {
                    Label(
                        copiedSection == section ? "Copied" : "Copy",
                        systemImage: copiedSection == section ? "checkmark" : "doc.on.doc"
                    )
                    .font(.caption.weight(.medium))
                }
                .buttonStyle(.bordered)
                .tint(copiedSection == section ? .green : nil)
            }

            Text(text)
                .font(.system(.caption, design: .monospaced))
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(10)
                .background(.quaternary.opacity(0.45), in: RoundedRectangle(cornerRadius: 10))
        }
        .padding()
        .adaptiveGlassCard(cornerRadius: 16)
    }

    private func copyToClipboard(_ text: String, section: CopiedSection) {
        #if canImport(UIKit)
            UIPasteboard.general.string = text
        #elseif canImport(AppKit)
            let pasteboard = NSPasteboard.general
            pasteboard.clearContents()
            pasteboard.setString(text, forType: .string)
        #endif
        copiedSection = section
        Task {
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            if copiedSection == section {
                copiedSection = nil
            }
        }
    }
}
