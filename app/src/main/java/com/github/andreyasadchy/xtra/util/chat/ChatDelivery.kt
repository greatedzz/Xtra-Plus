package com.github.andreyasadchy.xtra.util.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** A successful HTTP exchange does not imply that Twitch published the message. */
internal enum class ChatDelivery {
    ACCEPTED, WRITTEN, UNCONFIRMED, REJECTED, DUPLICATE, BANNED, TIMED_OUT, LINKS, MODERATION,
    RATE_LIMIT, CHAT_RULES, AUTH, INTEGRITY, TOO_LONG, OFFLINE;

    val submitted get() = this == ACCEPTED || this == WRITTEN

    companion object {
        private fun parse(body: String): JsonObject? = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }

        // Raw server errors can contain private text. Map them to a fixed local vocabulary.
        fun rejection(reason: String?): ChatDelivery {
            val text = reason.orEmpty().lowercase()
            return when {
                "integrity" in text -> INTEGRITY
                "unauthorized" in text || "oauth" in text || "authentication" in text ||
                        "missing scope" in text || "login" in text -> AUTH
                "duplicate" in text || "identical" in text -> DUPLICATE
                "msg_banned" in text -> BANNED
                "msg_timedout" in text -> TIMED_OUT
                "link" in text || "url" in text -> LINKS
                "automod" in text || "held_for" in text || "msg_rejected" in text -> MODERATION
                "ratelimit" in text || "rate_limit" in text || "rate limit" in text ||
                        "slowmode" in text || "slow_mode" in text || "too fast" in text -> RATE_LIMIT
                "followers" in text || "subscriber" in text || "emoteonly" in text ||
                        "emote_only" in text || "banned" in text || "verified" in text ||
                        "timedout" in text || "subsonly" in text -> CHAT_RULES
                "too_long" in text || "too long" in text -> TOO_LONG
                else -> REJECTED
            }
        }

        private fun httpFailure(code: Int): ChatDelivery? = when (code) {
            in 200..299 -> null
            401 -> AUTH
            429 -> RATE_LIMIT
            in 500..599 -> UNCONFIRMED
            else -> REJECTED
        }

        fun graphQL(body: String, status: Int = 200): ChatDelivery {
            val root = parse(body) ?: return httpFailure(status) ?: UNCONFIRMED
            val errors = root["errors"] as? JsonArray
            if (!errors.isNullOrEmpty()) {
                val reasons = errors.map { rejection(it.toString()) }
                if (INTEGRITY in reasons) return INTEGRITY
                return reasons.firstOrNull { it != REJECTED } ?: httpFailure(status) ?: REJECTED
            }
            httpFailure(status)?.let { return it }
            val data = root["data"] as? JsonObject ?: return UNCONFIRMED
            val result = data["sendChatMessage"] as? JsonObject ?: return UNCONFIRMED
            val drop = result["dropReason"]
            if (drop != null && drop != JsonNull) return rejection(drop.toString())
            val error = result["error"]
            if (error != null && error != JsonNull) return rejection(error.toString())
            val sent = (result["isSent"] as? JsonPrimitive)?.booleanOrNull
            if (sent == false) return REJECTED
            val id = (result["message"] as? JsonObject)?.get("id") ?: result["messageID"]
            if (sent == true || !(id as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) return ACCEPTED
            return if (drop == JsonNull && result["message"] != JsonNull) ACCEPTED else UNCONFIRMED
        }

        fun helix(body: String, status: Int): ChatDelivery {
            httpFailure(status)?.let { return it }
            val data = parse(body)?.get("data") as? JsonArray ?: return UNCONFIRMED
            val row = data.firstOrNull() as? JsonObject ?: return UNCONFIRMED
            val reason = row["drop_reason"]
            if (reason != null && reason != JsonNull) return rejection(reason.toString())
            return when ((row["is_sent"] as? JsonPrimitive)?.booleanOrNull) {
                true -> ACCEPTED
                false -> REJECTED
                null -> UNCONFIRMED
            }
        }
    }
}
