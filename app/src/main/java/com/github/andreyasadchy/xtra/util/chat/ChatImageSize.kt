package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import kotlin.math.roundToInt

/** Bounds for linked media. Twitch GIF messages and inline emotes keep their own settings. */
internal enum class ChatImageSize(
    val key: String,
    val maxHeightDp: Int,
    val maxWidthFraction: Float
) {
    COMPACT("compact", 120, 0.42f),
    MEDIUM("medium", 170, 0.62f);

    fun heightPx(density: Float, legacyHeightPx: Int): Int {
        val limit = (maxHeightDp * density).roundToInt()
        return (if (this == COMPACT) minOf(legacyHeightPx, limit) else limit).coerceAtLeast(1)
    }

    fun maxWidthPx(contentWidthPx: Int) = (contentWidthPx * maxWidthFraction).toInt().coerceAtLeast(1)

    fun widthPx(contentWidthPx: Int, heightPx: Int): Int {
        val limit = maxWidthPx(contentWidthPx)
        // The original compact span reserved two heights beside the author.
        return (if (this == COMPACT) minOf(heightPx * 2, limit) else limit).coerceAtLeast(1)
    }

    companion object {
        fun read(context: Context): ChatImageSize {
            val value = context.prefs().getString(C.CHAT_IMAGE_SIZE, COMPACT.key)
            return entries.firstOrNull { it.key == value } ?: COMPACT
        }
    }
}
