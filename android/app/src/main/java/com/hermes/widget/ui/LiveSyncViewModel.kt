package com.hermes.widget.ui

import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.widget.core.model.HermesCredentials
import com.hermes.widget.core.model.PairRequest
import com.hermes.widget.core.model.PluginCompatibilityStatus
import com.hermes.widget.core.model.PushTokenRequest
import com.hermes.widget.core.model.WidgetPayload
import com.hermes.widget.core.model.WidgetSlotSummary
import com.hermes.widget.core.network.FetchWidgetResult
import com.hermes.widget.core.network.HermesApiClient
import com.hermes.widget.core.storage.HermesStore
import com.hermes.widget.push.FcmTokenHelper
import com.hermes.widget.widget.WidgetUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LiveSyncViewModel(application: Application) : AndroidViewModel(application) {
    private val store = HermesStore(application)
    private val api = HermesApiClient()
    private var sseJob: Job? = null

    var credentials by mutableStateOf(store.loadCredentials())
        private set
    var slots by mutableStateOf(store.loadSlots())
        private set
    var selectedSlotId by mutableStateOf(store.getDefaultSlot() ?: store.loadSlots().firstOrNull()?.widgetId)
    var isConnectedSse by mutableStateOf(false)
        private set
    var pluginStatus by mutableStateOf<PluginCompatibilityStatus>(PluginCompatibilityStatus.Checking)
        private set
    var lastError by mutableStateOf<String?>(null)
    var isRefreshing by mutableStateOf(false)
        private set
    var revisionTick by mutableStateOf(0)
        private set
    var fcmStatusLabel by mutableStateOf(computeFcmLabel())
        private set

    private fun computeFcmLabel(): String = when {
        !store.loadFcmToken().isNullOrBlank() -> "FCM active"
        FcmTokenHelper.isAvailable(getApplication()) -> "FCM pending"
        else -> "Not configured (SSE + poll)"
    }

    init {
        if (credentials != null) {
            startSync()
        }
    }

    fun cachedPayload(widgetId: String): WidgetPayload? = store.loadEnvelope(widgetId)?.payload
    fun isStale(widgetId: String): Boolean = store.isStale(widgetId)

    fun startSync() {
        val creds = credentials ?: return
        viewModelScope.launch {
            checkPluginHealth()
            syncDeviceRegistration()
            refreshSlots()
            WidgetUpdater.schedulePeriodicSync(getApplication())
        }
        startSseLoop(creds)
    }

    suspend fun checkServer(baseUrl: String): PluginCompatibilityStatus =
        api.checkPluginHealth(baseUrl)

    suspend fun checkPluginHealth() {
        val creds = credentials ?: return
        pluginStatus = PluginCompatibilityStatus.Checking
        pluginStatus = api.checkPluginHealth(creds.baseUrl)
    }

    suspend fun applyPairing(url: String, token: String, deviceName: String) {
        val fcmToken = FcmTokenHelper.fetchToken(getApplication()) ?: store.loadFcmToken()
        if (!fcmToken.isNullOrBlank()) {
            store.saveFcmToken(fcmToken)
        }
        val req = PairRequest(
            pairingToken = token,
            deviceName = deviceName.ifBlank { Build.MODEL },
            platform = "android",
            osVersion = Build.VERSION.RELEASE,
            apnsEnvironment = "production",
            pushMode = if (!fcmToken.isNullOrBlank()) "fcm" else "none",
            apnsToken = fcmToken,
            activeSlots = store.getAllAssignedSlots(),
        )
        val response = api.pair(url, req)
        val creds = HermesCredentials(
            baseUrl = url.trimEnd('/'),
            deviceId = response.device.deviceId,
            bearerToken = response.bearerToken,
        )
        store.saveCredentials(creds)
        credentials = creds
        fcmStatusLabel = computeFcmLabel()
        lastError = null
        startSync()
    }

    fun disconnect() {
        sseJob?.cancel()
        sseJob = null
        isConnectedSse = false
        store.clearAll()
        credentials = null
        slots = emptyList()
        selectedSlotId = null
        lastError = null
        fcmStatusLabel = computeFcmLabel()
        pluginStatus = PluginCompatibilityStatus.Checking
        viewModelScope.launch { WidgetUpdater.refreshAllWidgets(getApplication()) }
    }

    fun selectSlot(widgetId: String) {
        selectedSlotId = widgetId
        store.setDefaultSlot(widgetId)
        viewModelScope.launch {
            refreshSlot(widgetId)
            WidgetUpdater.refreshAllWidgets(getApplication())
        }
    }

    suspend fun refreshSlots() {
        val creds = credentials ?: return
        isRefreshing = true
        try {
            val fetched = api.listSlots(creds)
            slots = fetched
            store.saveSlots(fetched)
            if (selectedSlotId == null || fetched.none { it.widgetId == selectedSlotId }) {
                selectedSlotId = fetched.firstOrNull()?.widgetId
                selectedSlotId?.let { store.setDefaultSlot(it) }
            }
            for (slot in fetched) {
                refreshSlotInternal(creds, slot.widgetId)
            }
            api.reportWidgetSizesIfNeeded(creds, store.sizes)
            WidgetUpdater.refreshAllWidgets(getApplication())
            lastError = null
        } catch (e: Exception) {
            lastError = e.message ?: "Failed to refresh slots."
        } finally {
            isRefreshing = false
        }
    }

    suspend fun refreshSlot(widgetId: String): WidgetPayload? {
        val creds = credentials ?: return null
        val payload = refreshSlotInternal(creds, widgetId)
        WidgetUpdater.refreshAllWidgets(getApplication())
        return payload
    }

    private suspend fun refreshSlotInternal(creds: HermesCredentials, widgetId: String): WidgetPayload? {
        val existing = store.loadEnvelope(widgetId)
        return try {
            when (val res = api.fetchWidget(creds, widgetId, existing?.etag)) {
                is FetchWidgetResult.Updated -> {
                    store.saveEnvelope(res.envelope)
                    revisionTick++
                    res.envelope.payload
                }
                is FetchWidgetResult.NotModified -> {
                    store.setStale(widgetId, false)
                    existing?.payload
                }
                FetchWidgetResult.NotFound -> {
                    store.removeEnvelope(widgetId)
                    revisionTick++
                    null
                }
            }
        } catch (e: Exception) {
            if (existing != null) store.setStale(widgetId, true)
            lastError = e.message ?: "Failed to load widget $widgetId."
            existing?.payload
        }
    }

    private suspend fun syncDeviceRegistration() {
        val creds = credentials ?: return
        val fcmToken = FcmTokenHelper.fetchToken(getApplication()) ?: store.loadFcmToken()
        if (!fcmToken.isNullOrBlank()) {
            store.saveFcmToken(fcmToken)
        }
        fcmStatusLabel = computeFcmLabel()
        val activeSlots = store.getAllAssignedSlots().ifEmpty {
            listOfNotNull(selectedSlotId)
        }
        runCatching {
            api.registerPushToken(
                creds,
                PushTokenRequest(
                    apnsToken = fcmToken,
                    apnsEnvironment = "production",
                    pushMode = if (!fcmToken.isNullOrBlank()) "fcm" else "none",
                    osVersion = Build.VERSION.RELEASE,
                    activeSlots = activeSlots,
                ),
            )
        }
    }

    private fun startSseLoop(creds: HermesCredentials) {
        sseJob?.cancel()
        sseJob = viewModelScope.launch {
            while (isActive) {
                try {
                    api.eventStream(creds).collect { evt ->
                        isConnectedSse = true
                        when (evt.event) {
                            "widget_updated" -> {
                                evt.widgetId?.let { id ->
                                    refreshSlotInternal(creds, id)
                                    refreshSlots()
                                }
                            }
                            "widget_cleared" -> {
                                evt.widgetId?.let { store.removeEnvelope(it) }
                                refreshSlots()
                            }
                        }
                    }
                } catch (_: Exception) {
                    isConnectedSse = false
                }
                delay(3_000)
            }
        }
    }

    override fun onCleared() {
        sseJob?.cancel()
        super.onCleared()
    }
}
