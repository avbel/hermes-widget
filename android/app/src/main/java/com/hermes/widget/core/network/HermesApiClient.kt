package com.hermes.widget.core.network

import com.hermes.widget.core.model.DevicePublicInfo
import com.hermes.widget.core.model.HermesCredentials
import com.hermes.widget.core.model.PairRequest
import com.hermes.widget.core.model.PairResponse
import com.hermes.widget.core.model.PluginCompatibilityStatus
import com.hermes.widget.core.model.PushTokenRequest
import com.hermes.widget.core.model.SemanticVersion
import com.hermes.widget.core.model.ServerHealthResponse
import com.hermes.widget.core.model.WidgetEnvelope
import com.hermes.widget.core.model.WidgetSizeDto
import com.hermes.widget.core.model.WidgetSizesRequest
import com.hermes.widget.core.model.WidgetSlotSummary
import com.hermes.widget.core.model.WidgetUpdateEvent
import com.hermes.widget.core.storage.WidgetSizeStore
import com.hermes.widget.core.validation.PayloadValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

sealed class HermesApiException(message: String) : Exception(message) {
    class HttpStatus(val code: Int, val detail: String) : HermesApiException(detail.ifEmpty { "HTTP $code" })
    class Unauthorized : HermesApiException("Unauthorized (check device pairing).")
    class InvalidResponse : HermesApiException("Invalid response from Hermes server.")
}

sealed interface FetchWidgetResult {
    data class Updated(val envelope: WidgetEnvelope) : FetchWidgetResult
    data class NotModified(val etag: String) : FetchWidgetResult
    data object NotFound : FetchWidgetResult
}

@Serializable
private data class ErrorDetailResponse(val detail: String = "")

@Serializable
private data class WidgetsListWrapper(val widgets: List<WidgetSlotSummary> = emptyList())

@Serializable
private data class DeviceWrapper(val device: DevicePublicInfo)

object SseParser {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun decodeEvent(eventName: String?, data: String): WidgetUpdateEvent? {
        val decoded = runCatching {
            json.decodeFromString(WidgetUpdateEvent.serializer(), data)
        }.getOrNull()
        if (decoded != null) {
            return if (decoded.event.isEmpty() && !eventName.isNullOrEmpty()) {
                decoded.copy(event = eventName)
            } else {
                decoded
            }
        }
        return eventName?.let { WidgetUpdateEvent(event = it) }
    }
}

class HermesApiClient(
    private val client: OkHttpClient = defaultClient(),
    private val sseClient: OkHttpClient = defaultSseClient(),
) {
    private val json = PayloadValidator.tolerantJson
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun checkPluginHealth(
        baseUrl: String,
        minimumVersion: SemanticVersion = SemanticVersion.MINIMUM_PLUGIN,
    ): PluginCompatibilityStatus = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(endpoint(baseUrl, "health"))
            .get()
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404 || resp.code == 405) {
                    return@withContext PluginCompatibilityStatus.NotInstalled(
                        "Server did not expose /health (HTTP ${resp.code})."
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext PluginCompatibilityStatus.NotInstalled(
                        "Unexpected /health status (HTTP ${resp.code})."
                    )
                }
                val body = resp.body?.string().orEmpty()
                val health = runCatching {
                    json.decodeFromString(ServerHealthResponse.serializer(), body)
                }.getOrNull() ?: return@withContext PluginCompatibilityStatus.NotInstalled(
                    "Server responded on /health with an unrecognized payload."
                )
                PluginCompatibilityStatus.evaluate(health, minimumVersion)
            }
        } catch (e: Exception) {
            PluginCompatibilityStatus.Unreachable(e.message ?: "Connection failed.")
        }
    }

    suspend fun pair(baseUrl: String, request: PairRequest): PairResponse = withContext(Dispatchers.IO) {
        val body = json.encodeToString(PairRequest.serializer(), request).toRequestBody(jsonMediaType)
        val req = Request.Builder()
            .url(endpoint(baseUrl, "v1/devices/pair"))
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            ensureOk(resp.code, raw)
            json.decodeFromString(PairResponse.serializer(), raw)
        }
    }

    suspend fun registerPushToken(
        credentials: HermesCredentials,
        registration: PushTokenRequest,
    ): DevicePublicInfo = withContext(Dispatchers.IO) {
        val body = json.encodeToString(PushTokenRequest.serializer(), registration).toRequestBody(jsonMediaType)
        val req = authorizedBuilder(credentials, "v1/devices/${credentials.deviceId}/push-token")
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            ensureOk(resp.code, raw)
            json.decodeFromString(DeviceWrapper.serializer(), raw).device
        }
    }

    suspend fun reportWidgetSizesIfNeeded(
        credentials: HermesCredentials,
        sizeStore: WidgetSizeStore,
    ) = withContext(Dispatchers.IO) {
        val sizes: Map<String, WidgetSizeDto> = sizeStore.pendingSizes(credentials.deviceId) ?: return@withContext
        val payload = WidgetSizesRequest(widgetSizes = sizes)
        val body = json.encodeToString(WidgetSizesRequest.serializer(), payload).toRequestBody(jsonMediaType)
        val req = authorizedBuilder(credentials, "v1/devices/${credentials.deviceId}/widget-sizes")
            .post(body)
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    sizeStore.markReported(sizes, credentials.deviceId)
                }
            }
        }
    }

    suspend fun listSlots(credentials: HermesCredentials): List<WidgetSlotSummary> = withContext(Dispatchers.IO) {
        val req = authorizedBuilder(credentials, "v1/widgets")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            ensureOk(resp.code, raw)
            json.decodeFromString(WidgetsListWrapper.serializer(), raw).widgets
        }
    }

    suspend fun fetchWidget(
        credentials: HermesCredentials,
        widgetId: String,
        etag: String? = null,
    ): FetchWidgetResult = withContext(Dispatchers.IO) {
        val safeId = URLEncoder.encode(widgetId, StandardCharsets.UTF_8).replace("+", "%20")
        val builder = authorizedBuilder(credentials, "v1/widgets/$safeId").get()
        if (!etag.isNullOrEmpty()) {
            builder.header("If-None-Match", etag)
        }
        client.newCall(builder.build()).execute().use { resp ->
            when (resp.code) {
                304 -> return@withContext FetchWidgetResult.NotModified(resp.header("ETag") ?: etag.orEmpty())
                404 -> return@withContext FetchWidgetResult.NotFound
            }
            val raw = resp.body?.string().orEmpty()
            ensureOk(resp.code, raw)
            val envelope = json.decodeFromString(WidgetEnvelope.serializer(), raw)
            val errors = PayloadValidator.validate(envelope.payload)
            if (errors.isNotEmpty()) {
                throw IllegalArgumentException(errors.first())
            }
            FetchWidgetResult.Updated(envelope)
        }
    }

    fun eventStream(credentials: HermesCredentials): Flow<WidgetUpdateEvent> = flow {
        val req = authorizedBuilder(credentials, "v1/events")
            .header("Accept", "text/event-stream")
            .get()
            .build()
        sseClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw HermesApiException.Unauthorized()
            if (!resp.isSuccessful) {
                throw HermesApiException.HttpStatus(resp.code, "SSE stream failed")
            }
            val stream = resp.body?.byteStream() ?: throw HermesApiException.InvalidResponse()
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                var currentEvent: String? = null
                val dataLines = mutableListOf<String>()

                suspend fun flush() {
                    if (dataLines.isNotEmpty()) {
                        val raw = dataLines.joinToString("\n")
                        SseParser.decodeEvent(currentEvent, raw)?.let { emit(it) }
                    }
                    currentEvent = null
                    dataLines.clear()
                }

                // Preserve empty lines explicitly — they are required SSE event delimiters (`\n\n`).
                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> flush()
                        line.startsWith(":") -> continue
                        line.startsWith("event:") -> currentEvent = line.substring(6).trim()
                        line.startsWith("data:") -> dataLines += line.substring(5).trim()
                    }
                }
                flush()
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun authorizedBuilder(credentials: HermesCredentials, path: String): Request.Builder =
        Request.Builder()
            .url(endpoint(credentials.baseUrl, path))
            .header("Authorization", "Bearer ${credentials.bearerToken}")

    private fun endpoint(baseUrl: String, path: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanPath = path.trimStart('/')
        return "$cleanBase/$cleanPath"
    }

    private fun ensureOk(code: Int, body: String) {
        if (code == 401) throw HermesApiException.Unauthorized()
        if (code !in 200..299) {
            val detail = runCatching {
                json.decodeFromString(ErrorDetailResponse.serializer(), body).detail
            }.getOrNull().orEmpty().ifEmpty { body }
            throw HermesApiException.HttpStatus(code, detail)
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        fun defaultSseClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}
