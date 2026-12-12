package com.amc.discordpresence.discord

/** Thin JNI surface over discord_bridge.cpp. All app logic lives in [DiscordPresenceManager]. */
internal object DiscordBridge {
    init {
        System.loadLibrary("discordbridge")
    }

    external fun nativeHello(): String

    external fun nativeSetApplicationId(applicationId: Long)

    external fun nativeUpdatePresence(
        activityType: Int,
        name: String?,
        state: String?,
        details: String?,
        largeImageUrl: String?,
        largeImageText: String?,
        startTimestampSec: Long,
        endTimestampSec: Long,
    )

    external fun nativeClearPresence()

    external fun nativeRunCallbacks()
}
