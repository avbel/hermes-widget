import Foundation

public enum HermesAPIError: Error, LocalizedError, Sendable, Equatable {
    case invalidURL(String)
    case httpStatus(Int, String)
    case invalidResponse
    case unauthorized

    public var errorDescription: String? {
        switch self {
        case .invalidURL(let raw):
            return "Invalid server URL: \(raw)"
        case .httpStatus(let code, let body):
            if let data = body.data(using: .utf8),
                let parsed = try? JSONDecoder().decode(ErrorDetailResponse.self, from: data),
                !parsed.detail.isEmpty
            {
                return parsed.detail
            }
            return body.isEmpty ? "HTTP \(code)" : "HTTP \(code): \(body)"
        case .invalidResponse:
            return "Invalid response from Hermes server."
        case .unauthorized:
            return "Unauthorized (check device pairing)."
        }
    }
}

private struct ErrorDetailResponse: Decodable {
    let detail: String
}

public enum FetchWidgetResult: Sendable {
    case updated(WidgetEnvelope)
    case notModified(etag: String)
    case notFound
}

public struct HermesCredentials: Codable, Sendable, Equatable {
    public var baseURL: URL
    public var deviceId: String
    public var bearerToken: String

    public init(baseURL: URL, deviceId: String, bearerToken: String) {
        self.baseURL = baseURL
        self.deviceId = deviceId
        self.bearerToken = bearerToken
    }
}

public struct HermesAPIClient: Sendable {
    public let session: URLSession
    public let decoder: JSONDecoder
    public let encoder: JSONEncoder

    public init(session: URLSession = .shared) {
        self.session = session
        self.decoder = JSONDecoder()
        self.encoder = JSONEncoder()
    }

    public func checkPluginHealth(
        baseURL: URL,
        minimumVersion: SemanticVersion
    ) async -> PluginCompatibilityStatus {
        let url = endpoint(baseURL: baseURL, path: "health")
        var req = URLRequest(url: url)
        req.timeoutInterval = 10
        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else {
                return .notInstalled(detail: "Invalid response from server /health endpoint.")
            }
            if http.statusCode == 404 || http.statusCode == 405 {
                return .notInstalled(
                    detail: "Server did not expose /health (HTTP \(http.statusCode))."
                )
            }
            guard (200..<300).contains(http.statusCode) else {
                return .notInstalled(
                    detail: "Unexpected /health status (HTTP \(http.statusCode))."
                )
            }
            guard let health = try? decoder.decode(ServerHealthResponse.self, from: data) else {
                return .notInstalled(detail: "Server responded on /health with an unrecognized payload.")
            }
            return PluginCompatibilityStatus.evaluatePluginCompatibility(
                health: health,
                minimumVersion: minimumVersion
            )
        } catch {
            return .unreachable(detail: error.localizedDescription)
        }
    }

    public func pair(baseURL: URL, request body: PairRequest) async throws -> PairResponse {
        let url = endpoint(baseURL: baseURL, path: "v1/devices/pair")
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try encoder.encode(body)

        let (data, resp) = try await session.data(for: req)
        try ensureOK(resp, data: data)
        return try decoder.decode(PairResponse.self, from: data)
    }

    public func registerPushToken(
        credentials: HermesCredentials,
        registration: DevicePushRegistration
    ) async throws -> DevicePublicInfo {
        let url = endpoint(baseURL: credentials.baseURL, path: "v1/devices/\(credentials.deviceId)/push-token")
        var req = authorizedRequest(url: url, token: credentials.bearerToken)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try encoder.encode(registration)

        let (data, resp) = try await session.data(for: req)
        try ensureOK(resp, data: data)
        struct Wrapper: Codable { let device: DevicePublicInfo }
        return try decoder.decode(Wrapper.self, from: data).device
    }

    /// Best effort: plugins without this endpoint return 404, and unsent sizes are retried on the next sync.
    public func reportWidgetSizesIfNeeded(credentials: HermesCredentials, store: WidgetSizeStore) async {
        guard let sizes = store.pendingSizes(deviceId: credentials.deviceId),
            let body = try? encoder.encode(["widget_sizes": sizes])
        else {
            return
        }
        let url = endpoint(baseURL: credentials.baseURL, path: "v1/devices/\(credentials.deviceId)/widget-sizes")
        var req = authorizedRequest(url: url, token: credentials.bearerToken)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = body
        guard let (data, resp) = try? await session.data(for: req),
            (try? ensureOK(resp, data: data)) != nil
        else {
            return
        }
        store.markReported(sizes, deviceId: credentials.deviceId)
    }

    public func listSlots(credentials: HermesCredentials) async throws -> [WidgetSlotSummary] {
        let url = endpoint(baseURL: credentials.baseURL, path: "v1/widgets")
        let req = authorizedRequest(url: url, token: credentials.bearerToken)
        let (data, resp) = try await session.data(for: req)
        try ensureOK(resp, data: data)
        struct Wrapper: Codable { let widgets: [WidgetSlotSummary] }
        return try decoder.decode(Wrapper.self, from: data).widgets
    }

    public func fetchWidget(
        credentials: HermesCredentials,
        widgetId: String,
        etag: String? = nil
    ) async throws -> FetchWidgetResult {
        let safeId = widgetId.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? widgetId
        let url = endpoint(baseURL: credentials.baseURL, path: "v1/widgets/\(safeId)")
        var req = authorizedRequest(url: url, token: credentials.bearerToken)
        if let etag, !etag.isEmpty {
            req.setValue(etag, forHTTPHeaderField: "If-None-Match")
        }

        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse else {
            throw HermesAPIError.invalidResponse
        }
        if http.statusCode == 304 {
            let tag = http.value(forHTTPHeaderField: "ETag") ?? etag ?? ""
            return .notModified(etag: tag)
        }
        if http.statusCode == 404 {
            return .notFound
        }
        try ensureOK(resp, data: data)
        let envelope = try decoder.decode(WidgetEnvelope.self, from: data)
        let validationErrors = PayloadValidator.validate(envelope.payload)
        if let first = validationErrors.first {
            throw PayloadValidationError.message(first)
        }
        return .updated(envelope)
    }

    public func eventStream(credentials: HermesCredentials) -> AsyncThrowingStream<WidgetUpdateEvent, Error> {
        let url = endpoint(baseURL: credentials.baseURL, path: "v1/events")
        var req = authorizedRequest(url: url, token: credentials.bearerToken)
        req.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        req.timeoutInterval = 300
        let request = req

        let session = self.session
        return AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    let (bytes, resp) = try await session.bytes(for: request)
                    guard let http = resp as? HTTPURLResponse else {
                        throw HermesAPIError.invalidResponse
                    }
                    if http.statusCode == 401 {
                        throw HermesAPIError.unauthorized
                    }
                    guard (200..<300).contains(http.statusCode) else {
                        throw HermesAPIError.httpStatus(http.statusCode, "SSE stream failed")
                    }

                    var currentEvent: String?
                    var dataLines: [String] = []
                    var lineBuffer: [UInt8] = []

                    func flushEvent() {
                        if !dataLines.isEmpty {
                            let raw = dataLines.joined(separator: "\n")
                            if let event = SSEParser.decodeEvent(eventName: currentEvent, data: raw) {
                                continuation.yield(event)
                            }
                        }
                        currentEvent = nil
                        dataLines.removeAll(keepingCapacity: true)
                    }

                    // Read raw bytes instead of `bytes.lines` because Foundation's AsyncLineSequence
                    // skips empty lines, which are required SSE event delimiters (`\n\n`).
                    for try await byte in bytes {
                        if Task.isCancelled { break }
                        if byte == 0x0A {
                            if lineBuffer.last == 0x0D {
                                lineBuffer.removeLast()
                            }
                            let line = String(decoding: lineBuffer, as: UTF8.self)
                            lineBuffer.removeAll(keepingCapacity: true)

                            if line.isEmpty {
                                flushEvent()
                            } else if line.hasPrefix(":") {
                                continue
                            } else if line.hasPrefix("event:") {
                                currentEvent = String(line.dropFirst(6)).trimmingCharacters(in: .whitespaces)
                            } else if line.hasPrefix("data:") {
                                dataLines.append(String(line.dropFirst(5)).trimmingCharacters(in: .whitespaces))
                            }
                        } else {
                            lineBuffer.append(byte)
                        }
                    }
                    if !lineBuffer.isEmpty {
                        if lineBuffer.last == 0x0D {
                            lineBuffer.removeLast()
                        }
                        let line = String(decoding: lineBuffer, as: UTF8.self)
                        if line.hasPrefix("event:") {
                            currentEvent = String(line.dropFirst(6)).trimmingCharacters(in: .whitespaces)
                        } else if line.hasPrefix("data:") {
                            dataLines.append(String(line.dropFirst(5)).trimmingCharacters(in: .whitespaces))
                        }
                    }
                    flushEvent()
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in
                task.cancel()
            }
        }
    }

    private func endpoint(baseURL: URL, path: String) -> URL {
        baseURL.appending(path: path)
    }

    private func authorizedRequest(url: URL, token: String) -> URLRequest {
        var req = URLRequest(url: url)
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        return req
    }

    private func ensureOK(_ response: URLResponse, data: Data) throws {
        guard let http = response as? HTTPURLResponse else {
            throw HermesAPIError.invalidResponse
        }
        if http.statusCode == 401 {
            throw HermesAPIError.unauthorized
        }
        guard (200..<300).contains(http.statusCode) else {
            let msg = String(data: data, encoding: .utf8) ?? ""
            throw HermesAPIError.httpStatus(http.statusCode, msg)
        }
    }
}

public enum SSEParser {
    public static func decodeEvent(eventName: String?, data: String) -> WidgetUpdateEvent? {
        guard let jsonData = data.data(using: .utf8) else { return nil }
        if var decoded = try? JSONDecoder().decode(WidgetUpdateEvent.self, from: jsonData) {
            if let eventName, decoded.event.isEmpty {
                decoded.event = eventName
            }
            return decoded
        }
        guard let eventName else { return nil }
        return WidgetUpdateEvent(event: eventName)
    }
}
