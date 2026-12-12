package com.amc.discordpresence.media

import android.service.notification.NotificationListenerService

/**
 * Exists only to satisfy MediaSessionManager.getActiveSessions(), which requires the caller to
 * name an enabled NotificationListenerService as proof of the Notification access permission.
 * It deliberately does not override onNotificationPosted/onNotificationRemoved: this app never
 * reads, stores, or logs notification content.
 */
class PresenceNotificationListenerService : NotificationListenerService()
