package com.amc.discordpresence.discord

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val CALLBACK_PUMP_INTERVAL_MS = 250L

/** discordpp::ActivityTypes values this app actually uses; see discordpp.h for the full set. */
enum class PresenceActivityType(val sdkValue: Int) {
    PLAYING(0),
    LISTENING(2),
}

/** discordpp::StatusDisplayTypes - which field Discord shows in a short one-line status. */
enum class StatusDisplayType(val sdkValue: Int) {
    NAME(0),
    STATE(1),
    DETAILS(2),
}

/** What we last told the native layer to send - surfaced in DiscordScreen so staleness is visible on-device. */
data class LastPresenceSend(val atMillis: Long, val summary: String)

/**
 * Owns the Discord SDK's callback pump and exposes presence updates. A singleton because the
 * native Client it wraps is itself process-wide (see discord_bridge.cpp's static gClient).
 */
object DiscordPresenceManager {
    private var callbackJob: Job? = null
    private var applicationIdConfigured = false

    private val _lastSend = MutableStateFlow<LastPresenceSend?>(null)

    /** Null until the first send this process. Records request time, not confirmed delivery -
     *  actual success/failure is only visible in logcat's DiscordBridge tag. */
    val lastSend: StateFlow<LastPresenceSend?> = _lastSend.asStateFlow()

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
        statusDisplayType: StatusDisplayType = StatusDisplayType.NAME,
    ) {
        _lastSend.value = LastPresenceSend(
            atMillis = System.currentTimeMillis(),
            summary = "$type ${listOfNotNull(details, state).joinToString(" — ")}" +
                if (startTimestampSec > 0) " [timer]" else " [no timer]",
        )
        DiscordBridge.nativeUpdatePresence(
            type.sdkValue,
            name,
            state,
            details,
            largeImageUrl,
            largeImageText,
            startTimestampSec,
            endTimestampSec,
            statusDisplayType.sdkValue,
        )
    }

    fun clearPresence() {
        _lastSend.value = LastPresenceSend(System.currentTimeMillis(), "Cleared")
        DiscordBridge.nativeClearPresence()
    }
}
