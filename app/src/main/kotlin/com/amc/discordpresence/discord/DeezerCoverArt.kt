package com.amc.discordpresence.discord

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Best-effort cover art lookup against Deezer's public search API (no auth, no account linking -
 * anonymous GET by title+artist text). Returns null on any failure or no match, so callers just
 * fall back to Discord's default activity image.
 */
object DeezerCoverArt {
    private val cache = mutableMapOf<String, String?>()

    suspend fun lookup(title: String, artist: String): String? {
        val key = "$title|$artist"
        if (cache.containsKey(key)) return cache[key]
        val result = withContext(Dispatchers.IO) {
            runCatching { fetchCoverUrl(title, artist) }.getOrNull()
        }
        cache[key] = result
        return result
    }

    private fun fetchCoverUrl(title: String, artist: String): String? {
        val query = "track:\"$title\" artist:\"$artist\""
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://api.deezer.com/search?q=$encoded&limit=1")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 4_000
        connection.readTimeout = 4_000
        return try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val data = JSONObject(body).optJSONArray("data") ?: return null
            if (data.length() == 0) return null
            data.getJSONObject(0).optJSONObject("album")?.optString("cover_medium")?.ifBlank { null }
        } finally {
            connection.disconnect()
        }
    }
}
