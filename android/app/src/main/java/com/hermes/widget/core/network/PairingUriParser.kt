package com.hermes.widget.core.network

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedPairingUri(
    val url: String,
    val token: String,
)

object PairingUriParser {
    fun parse(raw: String): ParsedPairingUri? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("hermes-widget", ignoreCase = true)) return null
        if (!uri.host.equals("pair", ignoreCase = true)) return null

        val query = uri.rawQuery ?: return null
        val params = parseQuery(query)
        val url = params["url"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val token = params["token"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val target = runCatching { URI(url) }.getOrNull() ?: return null
        val targetScheme = target.scheme?.lowercase() ?: return null
        if (targetScheme != "http" && targetScheme != "https") return null
        return ParsedPairingUri(url = url, token = token)
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            result[decode(key)] = decode(value)
        }
        return result
    }

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8)
}
