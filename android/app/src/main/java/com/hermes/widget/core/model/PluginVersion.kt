package com.hermes.widget.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        val MINIMUM_PLUGIN = SemanticVersion(0, 2, 0)

        fun parse(raw: String): SemanticVersion? {
            var trimmed = raw.trim()
            if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
                trimmed = trimmed.drop(1)
            }
            val suffixIdx = trimmed.indexOfFirst { it == '-' || it == '+' }
            if (suffixIdx >= 0) {
                trimmed = trimmed.substring(0, suffixIdx)
            }
            val parts = trimmed.split('.')
            if (parts.size != 3) return null
            val major = parts[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val minor = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val patch = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return SemanticVersion(major, minor, patch)
        }
    }
}

@Serializable
data class ServerHealthResponse(
    val status: String? = null,
    val plugin: String? = null,
    @SerialName("plugin_version") val pluginVersion: String? = null,
    @SerialName("api_version") val apiVersion: Int? = null,
    @SerialName("apns_configured") val apnsConfigured: Boolean? = null,
    val timestamp: Double? = null,
)

sealed interface PluginCompatibilityStatus {
    data object Checking : PluginCompatibilityStatus
    data class Compatible(val version: String, val apnsConfigured: Boolean) : PluginCompatibilityStatus
    data class Outdated(val installed: String?, val required: String) : PluginCompatibilityStatus
    data class NotInstalled(val detail: String) : PluginCompatibilityStatus
    data class Unreachable(val detail: String) : PluginCompatibilityStatus

    val isCompatible: Boolean
        get() = this is Compatible

    companion object {
        fun evaluate(
            health: ServerHealthResponse,
            minimumVersion: SemanticVersion = SemanticVersion.MINIMUM_PLUGIN,
        ): PluginCompatibilityStatus {
            if (health.plugin == "hermes-widget") {
                val versionString = health.pluginVersion
                val parsed = versionString?.let { SemanticVersion.parse(it) }
                if (parsed != null && parsed >= minimumVersion) {
                    return Compatible(
                        version = parsed.toString(),
                        apnsConfigured = health.apnsConfigured ?: false,
                    )
                }
                return Outdated(installed = versionString, required = minimumVersion.toString())
            }
            if (health.status == "ok" && health.apnsConfigured != null && health.plugin == null) {
                return Outdated(installed = "0.1.0", required = minimumVersion.toString())
            }
            return NotInstalled("Server responded on /health, but the hermes-widget plugin was not detected.")
        }
    }
}
