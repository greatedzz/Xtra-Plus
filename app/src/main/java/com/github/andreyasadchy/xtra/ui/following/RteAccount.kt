package com.github.andreyasadchy.xtra.ui.following

import android.content.Context
import androidx.core.content.edit
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.chat.RteBadges
import com.github.andreyasadchy.xtra.util.chat.RteFriends
import com.github.andreyasadchy.xtra.util.tokenPrefs

/** Local consent for the signed-in Twitch account, never an RTE session or a browser credential. */
internal class RteAccount(private val context: Context, private val api: RteBadges) {
    private val prefs = context.tokenPrefs()
    val id: String?
        get() {
            val id = prefs.getString(C.USER_ID, null)?.takeIf { RteBadges.validId(it) } ?: return null
            return id.takeIf {
                !TwitchApiHelper.getGQLHeaders(context, true)[C.HEADER_TOKEN].isNullOrBlank() ||
                    !TwitchApiHelper.getHelixHeaders(context)[C.HEADER_TOKEN].isNullOrBlank()
            }
        }

    fun linked(expected: String) = expected == id && prefs.getString(C.RTE_FRIENDS_ID, null) == expected

    suspend fun sync(expected: String, confirm: Boolean = false): RteFriends? {
        if (expected != id || (!confirm && !linked(expected))) return null
        val friends = api.friends(expected) ?: return null
        if (expected != id || (!confirm && !linked(expected))) return null
        if (confirm) prefs.edit { putString(C.RTE_FRIENDS_ID, expected) }
        return friends
    }

    fun unlink() = prefs.edit { remove(C.RTE_FRIENDS_ID) }
}
