#if os(iOS)
    import SwiftUI
    import VisionKit

    struct CameraQRScannerSheet: View {
        let onScanned: (String) -> Void
        @Environment(\.dismiss) private var dismiss
        @State private var scannerError: String?

        var body: some View {
            NavigationStack {
                Group {
                    if let scannerError {
                        ContentUnavailableView(
                            "Scanner Error",
                            systemImage: "exclamationmark.triangle.fill",
                            description: Text(scannerError)
                        )
                    } else if DataScannerViewController.isSupported && DataScannerViewController.isAvailable {
                        DataScannerRepresentable(
                            onScanned: { payload in
                                onScanned(payload)
                                dismiss()
                            },
                            onError: { message in
                                scannerError = message
                            }
                        )
                        .ignoresSafeArea(edges: .bottom)
                    } else {
                        ContentUnavailableView(
                            "Camera Unavailable",
                            systemImage: "camera.fill",
                            description: Text(
                                "Live QR scanning requires a supported device with camera access enabled. Paste the pairing URI or enter the server URL and token manually."
                            )
                        )
                    }
                }
                .navigationTitle("Scan Pairing QR")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") {
                            dismiss()
                        }
                    }
                }
            }
        }
    }

    private struct DataScannerRepresentable: UIViewControllerRepresentable {
        let onScanned: (String) -> Void
        let onError: (String) -> Void

        func makeCoordinator() -> Coordinator {
            Coordinator(onScanned: onScanned)
        }

        func makeUIViewController(context: Context) -> DataScannerViewController {
            let scanner = DataScannerViewController(
                recognizedDataTypes: [.barcode(symbologies: [.qr])],
                qualityLevel: .balanced,
                recognizesMultipleItems: false,
                isHighFrameRateTrackingEnabled: false,
                isHighlightingEnabled: true
            )
            scanner.delegate = context.coordinator
            do {
                try scanner.startScanning()
            } catch {
                let message = "Failed to start QR scanner: \(error.localizedDescription)"
                Task { @MainActor in
                    onError(message)
                }
            }
            return scanner
        }

        func updateUIViewController(_ uiViewController: DataScannerViewController, context: Context) {}

        static func dismantleUIViewController(_ uiViewController: DataScannerViewController, coordinator: Coordinator) {
            uiViewController.stopScanning()
        }

        @MainActor
        final class Coordinator: NSObject, DataScannerViewControllerDelegate {
            private let onScanned: (String) -> Void
            private var didEmit = false

            init(onScanned: @escaping (String) -> Void) {
                self.onScanned = onScanned
            }

            func dataScanner(
                _ dataScanner: DataScannerViewController,
                didAdd addedItems: [RecognizedItem],
                allItems: [RecognizedItem]
            ) {
                handle(items: addedItems, scanner: dataScanner)
            }

            func dataScanner(_ dataScanner: DataScannerViewController, didTapOn item: RecognizedItem) {
                handle(items: [item], scanner: dataScanner)
            }

            private func handle(items: [RecognizedItem], scanner: DataScannerViewController) {
                guard !didEmit else { return }
                for item in items {
                    if case .barcode(let barcode) = item,
                        let raw = barcode.payloadStringValue?.trimmingCharacters(in: .whitespacesAndNewlines),
                        !raw.isEmpty
                    {
                        didEmit = true
                        scanner.stopScanning()
                        onScanned(raw)
                        return
                    }
                }
            }
        }
    }
#endif
