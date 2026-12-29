package com.hermes.widget

import com.hermes.widget.core.model.HermesCredentials
import com.hermes.widget.core.model.PairRequest
import com.hermes.widget.core.model.PluginCompatibilityStatus
import com.hermes.widget.core.model.SemanticVersion
import com.hermes.widget.core.model.ServerHealthResponse
import com.hermes.widget.core.network.FetchWidgetResult
import com.hermes.widget.core.network.HermesApiClient
import com.hermes.widget.core.network.PairingUriParser
import com.hermes.widget.core.validation.PayloadValidator
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiAndPairingTest {
    @Test
    fun parsesValidPairingUri() {
        val parsed = PairingUriParser.parse(
            "hermes-widget://pair?url=https%3A%2F%2Fhermes.example.ts.net%3A10000&token=hw_pair_abc123",
        )
        assertEquals("https://hermes.example.ts.net:10000", parsed?.url)
        assertEquals("hw_pair_abc123", parsed?.token)
        assertNull(PairingUriParser.parse("https://example.com/nope"))
    }

    @Test
    fun evaluatesPluginCompatibility() {
        val ok = PluginCompatibilityStatus.evaluate(
            ServerHealthResponse(status = "ok", plugin = "hermes-widget", pluginVersion = "0.2.0", apiVersion = 1, apnsConfigured = true),
            SemanticVersion(0, 2, 0),
        )
        assertTrue(ok is PluginCompatibilityStatus.Compatible)

        val old = PluginCompatibilityStatus.evaluate(
            ServerHealthResponse(status = "ok", plugin = "hermes-widget", pluginVersion = "0.1.5"),
            SemanticVersion(0, 2, 0),
        )
        assertTrue(old is PluginCompatibilityStatus.Outdated)
    }

    @Test
    fun fetchWidgetHandlesEtag304AndNotFound() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val api = HermesApiClient()
            val creds = HermesCredentials(server.url("/").toString(), "dev_1", "tok_1")

            server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"3-abc\""))
            val r304 = api.fetchWidget(creds, "weather", "\"3-abc\"")
            assertTrue(r304 is FetchWidgetResult.NotModified)
            assertEquals("\"3-abc\"", server.takeRequest().getHeader("If-None-Match"))

            server.enqueue(MockResponse().setResponseCode(404))
            val r404 = api.fetchWidget(creds, "missing")
            assertTrue(r404 is FetchWidgetResult.NotFound)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sseParserPreservesBlankLineDelimiters() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val body = ": keepalive\n\n" +
                "event: connected\ndata: {\"device_id\":\"dev_1\"}\n\n" +
                "event: widget_updated\ndata: {\"event\":\"widget_updated\",\"widget_id\":\"weather\",\"revision\":42}\n\n"
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .setBody(body),
            )
            val api = HermesApiClient()
            val creds = HermesCredentials(server.url("/").toString(), "dev_1", "tok_1")
            val events = api.eventStream(creds).take(2).toList()
            assertEquals("connected", events[0].event)
            assertEquals("widget_updated", events[1].event)
            assertEquals("weather", events[1].widgetId)
            assertEquals(42, events[1].revision)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun pairRequestEncodesDefaultedFields() {
        val req = PairRequest(
            pairingToken = "hw_pair_testtoken",
            deviceName = "Pixel 8",
            osVersion = "16",
        )
        val encoded = PayloadValidator.tolerantJson.encodeToString(PairRequest.serializer(), req)
        assertTrue("Expected platform=android in $encoded", encoded.contains("\"platform\":\"android\""))
        assertTrue("Expected push_mode=none in $encoded", encoded.contains("\"push_mode\":\"none\""))
        assertTrue("Expected apns_environment=production in $encoded", encoded.contains("\"apns_environment\":\"production\""))
        assertTrue("Expected active_slots=[] in $encoded", encoded.contains("\"active_slots\":[]"))
    }
}
