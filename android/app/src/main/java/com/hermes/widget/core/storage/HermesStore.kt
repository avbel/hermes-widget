package com.hermes.widget.core.storage

import android.content.Context
import com.hermes.widget.core.model.HermesCredentials
import com.hermes.widget.core.model.WidgetEnvelope
import com.hermes.widget.core.model.WidgetFamilyKey
import com.hermes.widget.core.model.WidgetSizeDto
import com.hermes.widget.core.model.WidgetSlotSummary
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.round

class WidgetSizeStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun record(widthDp: Float, heightDp: Float, family: WidgetFamilyKey) {
        if (widthDp <= 0f || heightDp <= 0f || !widthDp.isFinite() || !heightDp.isFinite()) return
        // Skip extreme landscape orientation snapshots emitted by SizeMode.Exact so portrait sizes stay primary.
        if (widthDp > heightDp * 4f) return
        val roundedW = round(widthDp.toDouble() * 10.0) / 10.0
        val roundedH = round(heightDp.toDouble() * 10.0) / 10.0
        val current = loadMap(KEY_MEASURED).toMutableMap()
        val existing = current[family.wireName]
        if (existing != null && abs(existing.width - roundedW) < 0.5 && abs(existing.height - roundedH) < 0.5) {
            return
        }
        current[family.wireName] = WidgetSizeDto(width = roundedW, height = roundedH)
        prefs.edit().putString(KEY_MEASURED, json.encodeToString(current)).apply()
    }

    @Synchronized
    fun pendingSizes(deviceId: String): Map<String, WidgetSizeDto>? {
        val measured = loadMap(KEY_MEASURED)
        if (measured.isEmpty()) return null
        val reportedKey = "$KEY_REPORTED_PREFIX$deviceId"
        val reported = loadMap(reportedKey)
        if (measured == reported) return null
        return measured
    }

    @Synchronized
    fun markReported(sizes: Map<String, WidgetSizeDto>, deviceId: String) {
        prefs.edit().putString("$KEY_REPORTED_PREFIX$deviceId", json.encodeToString(sizes)).apply()
    }

    private fun loadMap(key: String): Map<String, WidgetSizeDto> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, WidgetSizeDto>>(raw) }.getOrDefault(emptyMap())
    }

    companion object {
        private const val PREFS_NAME = "hermes_widget_sizes"
        private const val KEY_MEASURED = "measured"
        private const val KEY_REPORTED_PREFIX = "reported_"
    }
}

class HermesStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    val sizes = WidgetSizeStore(appContext)

    fun loadCredentials(): HermesCredentials? {
        val raw = prefs.getString(KEY_CREDENTIALS, null) ?: return null
        return runCatching { json.decodeFromString(HermesCredentials.serializer(), raw) }.getOrNull()
    }

    fun saveCredentials(credentials: HermesCredentials?) {
        val editor = prefs.edit()
        if (credentials == null) {
            editor.remove(KEY_CREDENTIALS)
        } else {
            editor.putString(KEY_CREDENTIALS, json.encodeToString(HermesCredentials.serializer(), credentials))
        }
        editor.apply()
    }

    fun loadFcmToken(): String? = prefs.getString(KEY_FCM_TOKEN, null)

    fun saveFcmToken(token: String?) {
        val editor = prefs.edit()
        if (token.isNullOrBlank()) editor.remove(KEY_FCM_TOKEN) else editor.putString(KEY_FCM_TOKEN, token)
        editor.apply()
    }

    fun loadSlots(): List<WidgetSlotSummary> {
        val raw = prefs.getString(KEY_SLOTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<WidgetSlotSummary>>(raw) }.getOrDefault(emptyList())
    }

    fun saveSlots(slots: List<WidgetSlotSummary>) {
        prefs.edit().putString(KEY_SLOTS, json.encodeToString(slots)).apply()
    }

    fun loadEnvelope(widgetId: String): WidgetEnvelope? {
        val raw = prefs.getString(envelopeKey(widgetId), null) ?: return null
        return runCatching { json.decodeFromString(WidgetEnvelope.serializer(), raw) }.getOrNull()
    }

    fun saveEnvelope(envelope: WidgetEnvelope) {
        prefs.edit()
            .putString(envelopeKey(envelope.widgetId), json.encodeToString(WidgetEnvelope.serializer(), envelope))
            .putBoolean(staleKey(envelope.widgetId), false)
            .apply()
    }

    fun removeEnvelope(widgetId: String) {
        prefs.edit()
            .remove(envelopeKey(widgetId))
            .remove(staleKey(widgetId))
            .apply()
    }

    fun isStale(widgetId: String): Boolean = prefs.getBoolean(staleKey(widgetId), false)

    fun setStale(widgetId: String, stale: Boolean) {
        prefs.edit().putBoolean(staleKey(widgetId), stale).apply()
    }

    fun getSlotForAppWidget(appWidgetId: Int): String? =
        prefs.getString("$KEY_WIDGET_SLOT_PREFIX$appWidgetId", null)

    fun setSlotForAppWidget(appWidgetId: Int, widgetId: String) {
        prefs.edit().putString("$KEY_WIDGET_SLOT_PREFIX$appWidgetId", widgetId).apply()
    }

    fun removeSlotForAppWidget(appWidgetId: Int) {
        prefs.edit().remove("$KEY_WIDGET_SLOT_PREFIX$appWidgetId").apply()
    }

    fun getDefaultSlot(): String? = prefs.getString(KEY_DEFAULT_SLOT, null)
        ?: loadSlots().firstOrNull()?.widgetId

    fun setDefaultSlot(widgetId: String) {
        prefs.edit().putString(KEY_DEFAULT_SLOT, widgetId).apply()
    }

    fun getAllAssignedSlots(): List<String> = prefs.all
        .filterKeys { it.startsWith(KEY_WIDGET_SLOT_PREFIX) }
        .values
        .filterIsInstance<String>()
        .distinct()

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun envelopeKey(widgetId: String) = "envelope_$widgetId"
    private fun staleKey(widgetId: String) = "stale_$widgetId"

    companion object {
        private const val PREFS_NAME = "hermes_widget_store"
        private const val KEY_CREDENTIALS = "credentials"
        private const val KEY_FCM_TOKEN = "fcm_token"
        private const val KEY_SLOTS = "slots"
        private const val KEY_DEFAULT_SLOT = "default_slot"
        private const val KEY_WIDGET_SLOT_PREFIX = "app_widget_slot_"
    }
}
