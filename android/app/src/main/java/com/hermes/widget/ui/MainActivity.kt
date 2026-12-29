package com.hermes.widget.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    private val viewModel: LiveSyncViewModel by viewModels()
    private var incomingPairingUri by mutableStateOf<String?>(null)
    private var showPairing by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)

        setContent {
            val colors = if (isSystemInDarkTheme()) {
                dynamicDarkColorScheme(this)
            } else {
                dynamicLightColorScheme(this)
            }
            MaterialTheme(colorScheme = colors) {
                if (viewModel.credentials == null || showPairing) {
                    PairingScreen(
                        viewModel = viewModel,
                        initialPairingUri = incomingPairingUri,
                        onPaired = {
                            showPairing = false
                            incomingPairingUri = null
                        },
                        onDismiss = if (viewModel.credentials != null) {
                            {
                                showPairing = false
                                incomingPairingUri = null
                            }
                        } else {
                            null
                        },
                    )
                } else {
                    DashboardScreen(
                        viewModel = viewModel,
                        onOpenPairing = { showPairing = true },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("hermes-widget", ignoreCase = true) &&
            data.host.equals("pair", ignoreCase = true)
        ) {
            incomingPairingUri = data.toString()
            showPairing = true
        }
    }
}
