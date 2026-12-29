package com.hermes.widget.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hermes.widget.core.model.PluginCompatibilityStatus
import com.hermes.widget.core.model.WidgetFamilyKey
import com.hermes.widget.core.model.WidgetPayload
import com.hermes.widget.render.WidgetPalette
import com.hermes.widget.widget.HermesWidgetReceiver
import kotlinx.coroutines.launch
import java.net.URI

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: LiveSyncViewModel,
    onOpenPairing: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedFamily by remember { mutableStateOf(WidgetFamilyKey.MEDIUM) }
    val palette = WidgetPalette.fromColorScheme(
        MaterialTheme.colorScheme,
        isDark = MaterialTheme.colorScheme.background.luminanceIsDark(),
    )

    val selectedId = viewModel.selectedSlotId
    val previewPayload = remember(selectedId, viewModel.revisionTick) {
        selectedId?.let { viewModel.cachedPayload(it) } ?: WidgetPayload.placeholder
    }
    val isStale = remember(selectedId, viewModel.revisionTick) {
        selectedId?.let { viewModel.isStale(it) } ?: false
    }

    val (previewW, previewH) = when (selectedFamily) {
        WidgetFamilyKey.SMALL -> 160.dp to 160.dp
        WidgetFamilyKey.MEDIUM -> 340.dp to 160.dp
        WidgetFamilyKey.LARGE -> 340.dp to 340.dp
        WidgetFamilyKey.EXTRA_LARGE -> 420.dp to 280.dp
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Hermes Widget") },
                actions = {
                    IconButton(onClick = {
                        scope.launch {
                            viewModel.checkPluginHealth()
                            viewModel.refreshSlots()
                        }
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = onOpenPairing) {
                        Icon(Icons.Rounded.Link, contentDescription = "Connection")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Connection summary card
            viewModel.credentials?.let { creds ->
                val host = runCatching { URI(creds.baseUrl).host }.getOrNull() ?: creds.baseUrl
                val pluginText = when (val s = viewModel.pluginStatus) {
                    PluginCompatibilityStatus.Checking -> "Checking…"
                    is PluginCompatibilityStatus.Compatible -> "v${s.version}"
                    is PluginCompatibilityStatus.Outdated -> "Outdated (v${s.installed ?: "?"})"
                    is PluginCompatibilityStatus.NotInstalled -> "Not installed"
                    is PluginCompatibilityStatus.Unreachable -> "Unreachable"
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusRow("Server", host)
                        StatusRow("Device ID", creds.deviceId)
                        StatusRow("Plugin", pluginText)
                        StatusRow("Live SSE", if (viewModel.isConnectedSse) "Connected" else "Idle")
                        StatusRow("Push Mode", viewModel.fcmStatusLabel)
                        StatusRow("Platform", "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                    }
                }
            }

            viewModel.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Pin to home screen action
            Button(
                onClick = {
                    val manager = AppWidgetManager.getInstance(context)
                    if (manager.isRequestPinAppWidgetSupported) {
                        val provider = ComponentName(context, HermesWidgetReceiver::class.java)
                        manager.requestPinAppWidget(provider, null, null)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.AddToHomeScreen, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Pin Widget to Home Screen")
            }

            // Family chips
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WidgetFamilyKey.entries.forEach { family ->
                    FilterChip(
                        selected = selectedFamily == family,
                        onClick = { selectedFamily = family },
                        label = { Text(family.displayName) },
                    )
                }
            }

            // Live preview card
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    modifier = Modifier.width(previewW).height(previewH),
                ) {
                    ComposeWidgetView(
                        payload = previewPayload,
                        family = selectedFamily,
                        palette = palette,
                        isStale = isStale,
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                    )
                }
            }

            // Slots list
            Text("Widget Slots", style = MaterialTheme.typography.titleMedium)
            if (viewModel.slots.isEmpty()) {
                Text(
                    "No widgets yet. Ask Hermes to call `widget_update`.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    viewModel.slots.forEach { slot ->
                        val isSelected = slot.widgetId == selectedId
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.selectSlot(slot.widgetId) },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(slot.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${slot.widgetId} · rev${slot.revision}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (slot.scope == "override") {
                                    Text(
                                        "Override",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun androidx.compose.ui.graphics.Color.luminanceIsDark(): Boolean =
    (red * 0.299f + green * 0.587f + blue * 0.114f) < 0.5f
