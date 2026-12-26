import Foundation
import Vision

public struct PairingPayload: Sendable, Equatable {
    public let url: String
    public let token: String

    public init(url: String, token: String) {
        self.url = url
        self.token = token
    }
}

public enum PairingURIParser {
    public static func parse(_ raw: String) -> PairingPayload? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let components = URLComponents(string: trimmed),
            components.scheme == "hermes-widget"
        else {
            return nil
        }
        let items = components.queryItems ?? []
        guard let urlValue = items.first(where: { $0.name == "url" })?.value?.trimmingCharacters(in: .whitespaces),
            !urlValue.isEmpty,
            let tokenValue = items.first(where: { $0.name == "token" })?.value?.trimmingCharacters(in: .whitespaces),
            !tokenValue.isEmpty
        else {
            return nil
        }
        return PairingPayload(url: urlValue, token: tokenValue)
    }
}

public enum QRCodeDecoder {
    public static func decodePayload(from imageData: Data) -> String? {
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.qr]
        let handler = VNImageRequestHandler(data: imageData, options: [:])
        do {
            try handler.perform([request])
        } catch {
            return nil
        }
        let payloads = (request.results ?? [])
            .compactMap { $0.payloadStringValue?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if let pairing = payloads.first(where: { $0.hasPrefix("hermes-widget://") }) {
            return pairing
        }
        return payloads.first
    }
}
