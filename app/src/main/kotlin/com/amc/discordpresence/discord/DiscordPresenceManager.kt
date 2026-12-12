package com.amc.discordpresence.discord

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val CALLBACK_PUMP_INTERVAL_MS = 250L

/** discordpp::ActivityTypes values this app actually uses; see discordpp.h for the full set. */
enum class PresenceActivityType(val sdkValue: Int) {
    PLAYING(0),
    LISTENING(2),
}

/**
 * Owns the Discord SDK's callback pump and exposes presence updates. A singleton because the
 * native Client it wraps is itself process-wide (see discord_bridge.cpp's static gClient).
 */
object DiscordPresenceManager {
    private var callbackJob: Job? = null
    private var applicationIdConfigured = false

    fun start(scope: CoroutineScope, applicationId: Long) {
        if (!applicationIdConfigured && applicationId != 0L) {
            DiscordBridge.nativeSetApplicationId(applicationId)
            applicationIdConfigured = true
        }
        if (callbackJob?.isActive == true) return
        callbackJob = scope.launch {
            while (isActive) {
                DiscordBridge.nativeRunCallbacks()
                delay(CALLBACK_PUMP_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        callbackJob?.cancel()
        callbackJob = null
    }

    fun isApplicationIdConfigured(): Boolean = applicationIdConfigured

    fun updatePresence(
        type: PresenceActivityType,
        name: String?,
        state: String? = null,
        details: String? = null,
        largeImageUrl: String? = null,
        largeImageText: String? = null,
        startTimestampSec: Long = 0,
        endTimestampSec: Long = 0,
    ) {
        DiscordBridge.nativeUpdatePresence(
            type.sdkValue,
            name,
            state,
            details,
            largeImageUrl,
            largeImageText,
            startTimestampSec,
            endTimestampSec,
        )
    }

    fun clearPresence() {
        DiscordBridge.nativeClearPresence()
    }
}
