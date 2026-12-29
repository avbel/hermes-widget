package com.hermes.widget.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hermes.widget.core.model.PluginCompatibilityStatus
import com.hermes.widget.core.network.PairingUriParser
import kotlinx.coroutines.launch

@Composable
fun PairingScreen(
    viewModel: LiveSyncViewModel,
    initialPairingUri: String? = null,
    onPaired: () -> Unit = {},
    onDismiss: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var pairingUri by remember { mutableStateOf(initialPairingUri.orEmpty()) }
    var serverUrl by remember { mutableStateOf(viewModel.credentials?.baseUrl.orEmpty()) }
    var pairingToken by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf(Build.MODEL) }
    var isChecking by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<PluginCompatibilityStatus?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun applyUri(raw: String) {
        val parsed = PairingUriParser.parse(raw)
        if (parsed == null) {
            errorMessage = "Expected a hermes-widget://pair?url=...&token=... URI."
            return
        }
        serverUrl = parsed.url
        pairingToken = parsed.token
        errorMessage = null
        scope.launch {
            isChecking = true
            status = PluginCompatibilityStatus.Checking
            status = viewModel.checkServer(parsed.url)
            isChecking = false
        }
    }

    LaunchedEffect(initialPairingUri) {
        if (!initialPairingUri.isNullOrBlank()) {
            pairingUri = initialPairingUri
            applyUri(initialPairingUri)
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Connect Hermes Agent", style = MaterialTheme.typography.headlineSmall)
                if (onDismiss != null) {
                    TextButton(onClick = onDismiss) { Text("Back") }
                }
            }

            Text(
                "Pair over LAN, Tailscale HTTPS, or an external HTTPS endpoint using a one-time token from `hermes widget pair`.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = pairingUri,
                            onValueChange = { pairingUri = it },
                            label = { Text("Pairing URI") },
                            placeholder = { Text("hermes-widget://pair?url=...&token=...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { applyUri(pairingUri) }) {
                            Text("Parse")
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("Server URL") },
                            placeholder = { Text("https://hermes.example.ts.net") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isChecking = true
                                    errorMessage = null
                                    status = PluginCompatibilityStatus.Checking
                                    status = viewModel.checkServer(serverUrl.trim())
                                    isChecking = false
                                }
                            },
                            enabled = !isChecking && serverUrl.isNotBlank(),
                        ) {
                            if (isChecking) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Check")
                            }
                        }
                    }

                    status?.let { s ->
                        val (text, color) = when (s) {
                            PluginCompatibilityStatus.Checking -> "Checking server…" to MaterialTheme.colorScheme.onSurfaceVariant
                            is PluginCompatibilityStatus.Compatible -> "Plugin v${s.version} ready" to MaterialTheme.colorScheme.primary
                            is PluginCompatibilityStatus.Outdated -> "Update needed (${s.installed ?: "old"} → v${s.required}+)" to MaterialTheme.colorScheme.error
                            is PluginCompatibilityStatus.NotInstalled -> s.detail to MaterialTheme.colorScheme.error
                            is PluginCompatibilityStatus.Unreachable -> s.detail to MaterialTheme.colorScheme.error
                        }
                        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
                    }

                    OutlinedTextField(
                        value = pairingToken,
                        onValueChange = { pairingToken = it },
                        label = { Text("One-Time Pairing Token") },
                        placeholder = { Text("hw_pair_...") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text("Device Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            errorMessage?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Button(
                onClick = {
                    scope.launch {
                        val trimmedUrl = serverUrl.trim()
                        val trimmedToken = pairingToken.trim()
                        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
                            errorMessage = "Enter a valid http:// or https:// server URL."
                            return@launch
                        }
                        isSubmitting = true
                        errorMessage = null
                        val health = viewModel.checkServer(trimmedUrl)
                        status = health
                        if (!health.isCompatible) {
                            errorMessage = when (health) {
                                is PluginCompatibilityStatus.Unreachable -> "Could not connect: ${health.detail}"
                                is PluginCompatibilityStatus.NotInstalled -> health.detail
                                is PluginCompatibilityStatus.Outdated -> "Plugin outdated (${health.installed ?: "unknown"} → v${health.required}+)."
                                PluginCompatibilityStatus.Checking, is PluginCompatibilityStatus.Compatible -> null
                            }
                            isSubmitting = false
                            return@launch
                        }
                        runCatching {
                            viewModel.applyPairing(trimmedUrl, trimmedToken, deviceName.trim())
                        }.onSuccess {
                            onPaired()
                        }.onFailure {
                            errorMessage = it.message ?: "Pairing failed."
                        }
                        isSubmitting = false
                    }
                },
                enabled = !isSubmitting && serverUrl.isNotBlank() && pairingToken.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text("Pair Device")
                }
            }

            if (viewModel.credentials != null) {
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    onClick = {
                        viewModel.disconnect()
                        onDismiss?.invoke()
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Disconnect Current Server", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
