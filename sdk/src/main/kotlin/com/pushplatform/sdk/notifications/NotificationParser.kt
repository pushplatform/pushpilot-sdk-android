package com.pushplatform.sdk.notifications

import com.google.firebase.messaging.RemoteMessage

data class ParsedNotification(
    val title: String?,
    val body: String?,
    val imageUrl: String?,
    val channelId: String?,
    val tag: String?,
    val eventId: String?,
    val callId: String?,
    val customData: Map<String, String>,
    /** Server notification id. GET /notifications/{id} reports this notification. */
    val notificationId: String? = null,
    val badge: Int? = null,
    val badgeRevision: Int? = null
)

class NotificationParser {

    fun parse(message: RemoteMessage): ParsedNotification {
        val notification = message.notification
        val data = message.data

        val title = notification?.title ?: data["title"]
        val body = notification?.body ?: data["body"]
        val imageUrl = notification?.imageUrl?.toString() ?: data["image"]

        val channelId = data["channel_id"]
        val tag = data["tag"]
        val eventId = data["event_id"]
        val callId = data["call_id"]

        val customData = extractCustomData(data)

        return ParsedNotification(
            title = title,
            body = body,
            imageUrl = imageUrl,
            channelId = channelId,
            tag = tag,
            eventId = eventId,
            callId = callId,
            customData = customData,
            notificationId = data[NOTIFICATION_ID],
            badge = data["badge"]?.toIntOrNull(),
            badgeRevision = data[BADGE_REVISION]?.toIntOrNull()
        )
    }

    internal fun parseChannel(data: Map<String, String>): ParsedNotification? {
        val custom = runCatching { org.json.JSONObject(data["pp_data"] ?: "{}") }.getOrNull() ?: return null
        val values = custom.keys().asSequence().associateWith { custom.optString(it) }
        return ParsedNotification(
            title = data["title"]?.takeIf { it.isNotEmpty() },
            body = data["body"]?.takeIf { it.isNotEmpty() },
            imageUrl = values["image"], channelId = data["channel_id"], tag = data["tag"],
            eventId = values["event_id"], callId = values["call_id"],
            customData = extractCustomData(values), notificationId = data[NOTIFICATION_ID] ?: return null,
            badge = data["badge"]?.toIntOrNull(), badgeRevision = data[BADGE_REVISION]?.toIntOrNull()
        )
    }

    private fun extractCustomData(data: Map<String, String>): Map<String, String> {
        val reservedKeys = setOf(
            "title", "body", "image", "sound", "color", "click_action", "badge",
            "channel_id", "tag", "event_id", "call_id", NOTIFICATION_ID, BADGE_REVISION
        )

        return data.filterKeys { key ->
            !reservedKeys.contains(key) && !key.startsWith("gcm.") && !key.startsWith("google.")
        }
    }

    companion object {
        const val NOTIFICATION_ID = "notification_id"
        const val BADGE_REVISION = "badge_revision"
    }
}
