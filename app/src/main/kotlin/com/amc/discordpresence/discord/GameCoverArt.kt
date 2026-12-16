package com.amc.discordpresence.discord

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Best-effort icon lookup against a game's own public Play Store listing page (no auth, no API
 * key) - keyed by the exact package name, so unlike the Deezer title/artist search there's no
 * fuzzy matching involved. Returns null on any failure or no match, so callers just fall back to
 * Discord's default activity image.
 */
object GameCoverArt {
    private val cache = mutableMapOf<String, String?>()

    suspend fun lookup(packageName: String): String? {
        if (cache.containsKey(packageName)) return cache[packageName]
        val result = withContext(Dispatchers.IO) {
            runCatching { fetchIconUrl(packageName) }.getOrNull()
        }
        cache[packageName] = result
        return result
    }

    private fun fetchIconUrl(packageName: String): String? {
        val url = URL("https://play.google.com/store/apps/details?id=$packageName&hl=en")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 4_000
        connection.readTimeout = 4_000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        val rawUrl = try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            Regex("""<meta property="og:image" content="([^"]+)"""").find(body)?.groupValues?.get(1)
        } finally {
            connection.disconnect()
        }
        if (rawUrl.isNullOrBlank()) return null
        // The listing page's og:image is sized/cropped for its own layout (e.g. "=s0-br30"); swap
        // that suffix for a plain square size so it reads cleanly as Discord's large image.
        return rawUrl.substringBeforeLast('=') + "=s512"
    }
}
