import CoreImage
import Foundation
import Testing

@testable import HermesWidgetCore

private final class MockURLProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let handler = Self.handler else {
            client?.urlProtocol(self, didFailWithError: URLError(.badURL))
            return
        }
        do {
            let (resp, data) = try handler(request)
            client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

private func fixturesRoot() -> URL {
    URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // HermesWidgetCoreTests
        .deletingLastPathComponent()  // Tests
        .deletingLastPathComponent()  // HermesWidgetCore
        .deletingLastPathComponent()  // Packages
        .deletingLastPathComponent()  // apple
        .deletingLastPathComponent()  // repo root
        .appending(path: "schema/fixtures")
}

@Test func validGoldenFixturesDecodeAndValidate() throws {
    let dir = fixturesRoot().appending(path: "valid")
    let files = try FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)
        .filter { $0.pathExtension == "json" }
        .sorted { $0.lastPathComponent < $1.lastPathComponent }

    #expect(files.count == 3)
    for file in files {
        let data = try Data(contentsOf: file)
        let payload = try PayloadValidator.validate(data: data)
        #expect(payload.schemaVersion == 1)
    }
}

@Test func invalidGoldenFixturesAreRejected() throws {
    let dir = fixturesRoot().appending(path: "invalid")
    let files = try FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)
        .filter { $0.pathExtension == "json" }
        .sorted { $0.lastPathComponent < $1.lastPathComponent }

    #expect(files.count == 5)
    for file in files {
        let data = try Data(contentsOf: file)
        #expect(throws: (any Error).self, "Expected failure for \(file.lastPathComponent)") {
            _ = try PayloadValidator.validate(data: data)
        }
    }
}

@Test func payloadStoreRespectsMonotonicRevisionsAndStaleness() throws {
    let tmp = FileManager.default.temporaryDirectory.appending(path: "hw_store_\(UUID().uuidString)")
    defer { try? FileManager.default.removeItem(at: tmp) }
    let store = WidgetPayloadStore(baseDirectory: tmp)

    let env1 = WidgetEnvelope(
        widgetId: "daily-brief", revision: 2, etag: "\"2-aaa\"", updatedAt: 100, payload: .placeholder)
    let saved1 = try store.save(env1, cachedAt: Date(timeIntervalSinceNow: -3600))
    #expect(saved1.envelope.revision == 2)
    #expect(saved1.isStale() == true)

    // Older revision must not overwrite newer cache
    let staleEnv = WidgetEnvelope(
        widgetId: "daily-brief", revision: 1, etag: "\"1-bbb\"", updatedAt: 90, payload: .placeholder)
    let kept = try store.save(staleEnv)
    #expect(kept.envelope.revision == 2)

    let loaded = store.load(widgetId: "daily-brief")
    #expect(loaded?.envelope.etag == "\"2-aaa\"")
}

@Suite(.serialized) struct HermesAPIClientTests {
    @Test func apiClientHandlesETag304AndSSE() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockURLProtocol.self]
        let session = URLSession(configuration: config)
        let client = HermesAPIClient(session: session)
        let creds = HermesCredentials(
            baseURL: URL(string: "https://hermes.local")!,
            deviceId: "dev_1",
            bearerToken: "tok_secret"
        )

        let env = WidgetEnvelope(
            widgetId: "daily-brief", revision: 5, etag: "\"5-xyz\"", updatedAt: 123, payload: .placeholder)
        let envData = try JSONEncoder().encode(env)

        MockURLProtocol.handler = { req in
            #expect(req.value(forHTTPHeaderField: "Authorization") == "Bearer tok_secret")
            if req.value(forHTTPHeaderField: "If-None-Match") == "\"5-xyz\"" {
                let resp = HTTPURLResponse(
                    url: req.url!, statusCode: 304, httpVersion: nil, headerFields: ["ETag": "\"5-xyz\""])!
                return (resp, Data())
            }
            let resp = HTTPURLResponse(
                url: req.url!, statusCode: 200, httpVersion: nil, headerFields: ["ETag": "\"5-xyz\""])!
            return (resp, envData)
        }

        let first = try await client.fetchWidget(credentials: creds, widgetId: "daily-brief")
        if case .updated(let fetched) = first {
            #expect(fetched.revision == 5)
        } else {
            Issue.record("Expected .updated")
        }

        let second = try await client.fetchWidget(credentials: creds, widgetId: "daily-brief", etag: "\"5-xyz\"")
        if case .notModified(let etag) = second {
            #expect(etag == "\"5-xyz\"")
        } else {
            Issue.record("Expected .notModified")
        }

        MockURLProtocol.handler = { req in
            let resp = HTTPURLResponse(url: req.url!, statusCode: 404, httpVersion: nil, headerFields: nil)!
            return (resp, Data())
        }
        let missing = try await client.fetchWidget(credentials: creds, widgetId: "cleared-slot")
        if case .notFound = missing {
            // Expected
        } else {
            Issue.record("Expected .notFound")
        }

        let parsed = SSEParser.decodeEvent(
            eventName: "widget_updated", data: #"{"event":"widget_updated","widget_id":"daily-brief","revision":6}"#)
        #expect(parsed?.event == "widget_updated")
        #expect(parsed?.widgetId == "daily-brief")
        #expect(parsed?.revision == 6)
    }

    @Test func apiErrorExtractsFastAPIDetail() {
        let err = HermesAPIError.httpStatus(400, #"{"detail":"Pairing token has already been used."}"#)
        #expect(err.errorDescription == "Pairing token has already been used.")
        let plain = HermesAPIError.httpStatus(500, "boom")
        #expect(plain.errorDescription == "HTTP 500: boom")
    }

    @Test func sseEventStreamDeliversMultipleEventsAcrossBlankLineDelimiters() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockURLProtocol.self]
        let session = URLSession(configuration: config)
        let client = HermesAPIClient(session: session)
        let creds = HermesCredentials(
            baseURL: URL(string: "https://hermes.local")!,
            deviceId: "dev_1",
            bearerToken: "tok_secret"
        )

        let sseBody =
            "event: connected\n"
            + "data: {\"event\":\"connected\",\"device_id\":\"dev_1\"}\n\n"
            + ": keepalive\n\n"
            + "event: widget_updated\n"
            + "data: {\"event\":\"widget_updated\",\"widget_id\":\"test2\",\"revision\":1}\n\n"

        MockURLProtocol.handler = { req in
            #expect(req.value(forHTTPHeaderField: "Accept") == "text/event-stream")
            let resp = HTTPURLResponse(
                url: req.url!,
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "text/event-stream"]
            )!
            return (resp, Data(sseBody.utf8))
        }

        var received: [WidgetUpdateEvent] = []
        for try await event in client.eventStream(credentials: creds) {
            received.append(event)
        }

        #expect(received.count == 2)
        #expect(received[0].event == "connected")
        #expect(received[1].event == "widget_updated")
        #expect(received[1].widgetId == "test2")
        #expect(received[1].revision == 1)
    }

    @Test func checkPluginHealthCoversCompatibleOutdatedNotInstalledAndUnreachable() async {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockURLProtocol.self]
        let client = HermesAPIClient(session: URLSession(configuration: config))
        let baseURL = URL(string: "https://hermes.example.ts.net")!
        let minVersion = SemanticVersion(major: 0, minor: 2, patch: 0)

        // Compatible
        MockURLProtocol.handler = { req in
            #expect(req.value(forHTTPHeaderField: "Authorization") == nil)
            let body =
                #"{"status":"ok","plugin":"hermes-widget","plugin_version":"0.2.0","api_version":1,"apns_configured":true}"#
            let resp = HTTPURLResponse(url: req.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
            return (resp, Data(body.utf8))
        }
        let ok = await client.checkPluginHealth(baseURL: baseURL, minimumVersion: minVersion)
        #expect(ok == .compatible(version: "0.2.0", apnsConfigured: true))
        #expect(ok.isCompatible == true)
        #expect(ok.needsSetupGuide == false)

        // Outdated explicit version
        MockURLProtocol.handler = { req in
            let body =
                #"{"status":"ok","plugin":"hermes-widget","plugin_version":"0.1.0","api_version":1,"apns_configured":false}"#
            let resp = HTTPURLResponse(url: req.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
            return (resp, Data(body.utf8))
        }
        let old = await client.checkPluginHealth(baseURL: baseURL, minimumVersion: minVersion)
        #expect(old == .outdated(installed: "0.1.0", required: "0.2.0"))
        #expect(old.needsSetupGuide == true)

        // Outdated legacy server without plugin / plugin_version
        MockURLProtocol.handler = { req in
            let body = #"{"status":"ok","apns_configured":true,"timestamp":123}"#
            let resp = HTTPURLResponse(url: req.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
            return (resp, Data(body.utf8))
        }
        let legacy = await client.checkPluginHealth(baseURL: baseURL, minimumVersion: minVersion)
        #expect(legacy == .outdated(installed: "0.1.0", required: "0.2.0"))
        #expect(legacy.needsSetupGuide == true)

        // Not installed (404)
        MockURLProtocol.handler = { req in
            let resp = HTTPURLResponse(url: req.url!, statusCode: 404, httpVersion: nil, headerFields: nil)!
            return (resp, Data())
        }
        let missing404 = await client.checkPluginHealth(baseURL: baseURL, minimumVersion: minVersion)
        if case .notInstalled = missing404 {
            #expect(missing404.needsSetupGuide == true)
        } else {
            Issue.record("Expected .notInstalled for 404, got \(missing404)")
        }

        // Not installed (unrelated /health JSON)
        MockURLProtocol.handler = { req in
            let body = #"{"status":"ok","service":"other"}"#
            let resp = HTTPURLResponse(url: req.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
            return (resp, Data(body.utf8))
        }
        let unrelated = await client.checkPluginHealth(baseURL: baseURL, minimumVersion: minVersion)
        if case .notInstalled = unrelated {
            #expect(unrelated.needsSetupGuide == true)
        } else {
            Issue.record("Expected .notInstalled for unrelated health JSON, got \(unrelated)")
        }

        // Unreachable
        MockURLProtocol.handler = { _ in
            throw URLError(.notConnectedToInternet)
        }
        let down = await client.checkPluginHealth(baseURL: baseURL, minimumVersion: minVersion)
        if case .unreachable = down {
            #expect(down.needsSetupGuide == false)
        } else {
            Issue.record("Expected .unreachable, got \(down)")
        }
    }
}

@Test func overflowModeDecodingAndPolicyResolution() throws {
    let defaultJSON = #"{"schema_version":1,"body":{"type":"text","text":"hi"}}"#
    let defaultPayload = try PayloadValidator.validate(data: Data(defaultJSON.utf8))
    #expect(defaultPayload.overflow == nil)
    #expect(defaultPayload.effectiveOverflow == .auto)

    for raw in ["auto", "fit", "truncate"] {
        let json = #"{"schema_version":1,"overflow":"\#(raw)","body":{"type":"text","text":"hi"}}"#
        let decoded = try PayloadValidator.validate(data: Data(json.utf8))
        #expect(decoded.overflow?.rawValue == raw)
        let reencoded = try JSONDecoder().decode(WidgetPayload.self, from: JSONEncoder().encode(decoded))
        #expect(reencoded.overflow?.rawValue == raw)
    }

    // auto: 1.0 -> 0.90 -> 0.80 -> clip at 0.80
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 140, availableHeight: 150, mode: .auto) == (1.0, false))
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 160, availableHeight: 150, mode: .auto) == (0.90, false))
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 185, availableHeight: 150, mode: .auto) == (0.80, false))
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 220, availableHeight: 150, mode: .auto) == (0.80, true))

    // fit: scales down to 0.50, clips below 0.50
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 290, availableHeight: 150, mode: .fit) == (0.50, false))
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 340, availableHeight: 150, mode: .fit) == (0.50, true))

    // truncate: never scales below 1.0
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 140, availableHeight: 150, mode: .truncate) == (1.0, false))
    #expect(WidgetOverflowPolicy.resolve(naturalHeight: 160, availableHeight: 150, mode: .truncate) == (1.0, true))
}

@Test func qrCodeDecoderRoundTripsHermesPairingURI() throws {
    let uri = "hermes-widget://pair?url=https%3A%2F%2Fhermes.example.ts.net%3A10000&token=hw_pair_test12345"
    let filter = try #require(CIFilter(name: "CIQRCodeGenerator"))
    filter.setValue(Data(uri.utf8), forKey: "inputMessage")
    filter.setValue("M", forKey: "inputCorrectionLevel")
    let rawImage = try #require(filter.outputImage)
    let scaled = rawImage.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
    let padded = scaled.composited(
        over: CIImage(color: .white).cropped(to: scaled.extent.insetBy(dx: -40, dy: -40))
    )
    let context = CIContext()
    let colorSpace = CGColorSpaceCreateDeviceRGB()
    let pngData = try #require(context.pngRepresentation(of: padded, format: .RGBA8, colorSpace: colorSpace))

    let decoded = try #require(QRCodeDecoder.decodePayload(from: pngData))
    #expect(decoded == uri)

    let parsed = try #require(PairingURIParser.parse(decoded))
    #expect(parsed.url == "https://hermes.example.ts.net:10000")
    #expect(parsed.token == "hw_pair_test12345")
}

@Test func semanticVersionComparisonAndParsing() throws {
    let v010 = try #require(SemanticVersion(parsing: "0.1.0"))
    let v020 = try #require(SemanticVersion(parsing: "0.2.0"))
    let v020Prefix = try #require(SemanticVersion(parsing: "v0.2.0"))
    let v020Meta = try #require(SemanticVersion(parsing: "0.2.0-rc1+build.4"))
    let v0100 = try #require(SemanticVersion(parsing: "0.10.0"))
    let v099 = try #require(SemanticVersion(parsing: "0.9.9"))
    let v100 = try #require(SemanticVersion(parsing: "1.0.0"))

    #expect(v010 < v020)
    #expect(v0100 > v020)
    #expect(v020Prefix == v020)
    #expect(v020Meta == v020)
    #expect(v100 > v099)
    #expect(SemanticVersion(parsing: "0.2") == nil)
    #expect(SemanticVersion(parsing: "abc") == nil)
    #expect(SemanticVersion(parsing: "-1.0.0") == nil)
}

@Test func widgetSizesArePendingUntilReportedToTheCurrentDevice() throws {
    let dir = FileManager.default.temporaryDirectory.appending(path: "widget-sizes-\(UUID().uuidString)")
    let sizes = WidgetPayloadStore(baseDirectory: dir).sizes
    defer { try? FileManager.default.removeItem(at: dir) }

    #expect(sizes.pendingSizes(deviceId: "dev_a") == nil)

    sizes.record(CGSize(width: 308, height: 132), for: .medium)
    sizes.record(.zero, for: .small)
    let pending = try #require(sizes.pendingSizes(deviceId: "dev_a"))
    #expect(pending == ["medium": WidgetContentSize(width: 308, height: 132)])

    sizes.markReported(pending, deviceId: "dev_a")
    #expect(sizes.pendingSizes(deviceId: "dev_a") == nil)
    #expect(sizes.pendingSizes(deviceId: "dev_b") == pending)

    sizes.record(CGSize(width: 132, height: 132), for: .small)
    #expect(sizes.pendingSizes(deviceId: "dev_a")?.count == 2)
}
