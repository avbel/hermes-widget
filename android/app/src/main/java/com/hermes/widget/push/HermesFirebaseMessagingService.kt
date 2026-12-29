package com.hermes.widget.push

import android.os.Build
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.hermes.widget.core.model.PushTokenRequest
import com.hermes.widget.core.network.FetchWidgetResult
import com.hermes.widget.core.network.HermesApiClient
import com.hermes.widget.core.storage.HermesStore
import com.hermes.widget.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HermesFirebaseMessagingService : FirebaseMessagingService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val store = HermesStore(applicationContext)
        store.saveFcmToken(token)
        val creds = store.loadCredentials() ?: return
        val activeSlots = store.getAllAssignedSlots().ifEmpty {
            listOfNotNull(store.getDefaultSlot())
        }
        serviceScope.launch {
            runCatching {
                HermesApiClient().registerPushToken(
                    creds,
                    PushTokenRequest(
                        apnsToken = token,
                        apnsEnvironment = "production",
                        pushMode = "fcm",
                        osVersion = Build.VERSION.RELEASE,
                        activeSlots = activeSlots,
                    ),
                )
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val widgetId = data["widget_id"]?.takeIf { it.isNotBlank() }
        val event = data["event"] ?: "widget_updated"
        val store = HermesStore(applicationContext)
        val creds = store.loadCredentials() ?: return

        serviceScope.launch {
            if (widgetId != null) {
                if (event == "widget_cleared") {
                    store.removeEnvelope(widgetId)
                } else {
                    val existing = store.loadEnvelope(widgetId)
                    runCatching {
                        when (val res = HermesApiClient().fetchWidget(creds, widgetId, existing?.etag)) {
                            is FetchWidgetResult.Updated -> store.saveEnvelope(res.envelope)
                            is FetchWidgetResult.NotModified -> store.setStale(widgetId, false)
                            FetchWidgetResult.NotFound -> store.removeEnvelope(widgetId)
                        }
                    }.onFailure {
                        if (existing != null) store.setStale(widgetId, true)
                    }
                }
                WidgetUpdater.refreshAllWidgets(applicationContext)
            } else {
                WidgetUpdater.syncAndRefreshAll(applicationContext)
            }
        }
    }
}
