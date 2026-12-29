package com.hermes.widget.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hermes.widget.core.model.PushTokenRequest
import com.hermes.widget.core.network.FetchWidgetResult
import com.hermes.widget.core.network.HermesApiClient
import com.hermes.widget.core.storage.HermesStore
import com.hermes.widget.push.FcmTokenHelper
import java.util.concurrent.TimeUnit

class WidgetSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        WidgetUpdater.syncAndRefreshAll(applicationContext)
        return Result.success()
    }
}

object WidgetUpdater {
    private const val PERIODIC_WORK_NAME = "hermes_widget_periodic_sync"
    private const val IMMEDIATE_WORK_NAME = "hermes_widget_immediate_sync"

    fun schedulePeriodicSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<WidgetSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueImmediateSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<WidgetSyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    suspend fun refreshAllWidgets(context: Context) {
        runCatching {
            HermesGlanceWidget().updateAll(context)
        }
    }

    suspend fun syncAndRefreshAll(context: Context) {
        val store = HermesStore(context)
        val creds = store.loadCredentials()
        if (creds != null) {
            val api = HermesApiClient()
            val slots = runCatching { api.listSlots(creds) }.getOrNull()
            if (slots != null) {
                store.saveSlots(slots)
                val targetIds = (store.getAllAssignedSlots() + listOfNotNull(store.getDefaultSlot()) + slots.map { it.widgetId }).distinct()
                for (id in targetIds) {
                    val existing = store.loadEnvelope(id)
                    runCatching {
                        when (val res = api.fetchWidget(creds, id, existing?.etag)) {
                            is FetchWidgetResult.Updated -> store.saveEnvelope(res.envelope)
                            is FetchWidgetResult.NotModified -> store.setStale(id, false)
                            FetchWidgetResult.NotFound -> store.removeEnvelope(id)
                        }
                    }.onFailure {
                        if (existing != null) store.setStale(id, true)
                    }
                }
                val activeSlots = store.getAllAssignedSlots().ifEmpty {
                    listOfNotNull(store.getDefaultSlot())
                }
                val fcmToken = FcmTokenHelper.fetchToken(context) ?: store.loadFcmToken()
                if (!fcmToken.isNullOrBlank()) {
                    store.saveFcmToken(fcmToken)
                }
                val pushMode = if (!fcmToken.isNullOrBlank()) "fcm" else "none"
                runCatching {
                    api.registerPushToken(
                        creds,
                        PushTokenRequest(
                            apnsToken = fcmToken,
                            apnsEnvironment = "production",
                            pushMode = pushMode,
                            osVersion = android.os.Build.VERSION.RELEASE,
                            activeSlots = activeSlots,
                        ),
                    )
                }
                api.reportWidgetSizesIfNeeded(creds, store.sizes)
            }
        }
        refreshAllWidgets(context)
    }

    suspend fun assignedCount(context: Context): Int = runCatching {
        GlanceAppWidgetManager(context).getGlanceIds(HermesGlanceWidget::class.java).size
    }.getOrDefault(0)
}
