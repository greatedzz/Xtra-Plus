package com.github.andreyasadchy.xtra.util

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** Keep proxy credentials out of the exported preferences and chat database. */
internal class EmoteProfiles(context: Context) {
    private val prefs = context.tokenPrefs()
    val profiles = mutableListOf<EmoteProxy.Profile>()
    var index = -1
        private set
    val selected get() = profiles.getOrNull(index)

    init {
        val array = runCatching { JSONArray(prefs.getString("emote_proxy_list", "[]")) }.getOrNull()
        val active = prefs.getInt("emote_proxy_active", -1)
        if (array != null) {
            for (i in 0 until array.length()) {
                val row = array.optJSONObject(i) ?: continue
                val profile = EmoteProxy.parse(row.optString("host"), row.optString("port"),
                    row.optString("user"), row.optString("password")) ?: continue
                if (active == i) index = profiles.size
                profiles.add(profile)
            }
        }
    }

    fun save(position: Int, profile: EmoteProxy.Profile) {
        if (position == profiles.size) profiles.add(profile) else profiles[position] = profile
        select(position)
    }

    fun delete(position: Int) {
        profiles.removeAt(position)
        select(when {
            position == index -> -1
            position < index -> index - 1
            else -> index
        })
    }

    fun select(position: Int) {
        index = position.takeIf { it in profiles.indices } ?: -1
        val array = JSONArray()
        profiles.forEach {
            array.put(JSONObject().put("host", it.host).put("port", it.port)
                .put("user", it.user).put("password", it.password))
        }
        prefs.edit {
            putString("emote_proxy_list", array.toString())
            putInt("emote_proxy_active", index)
        }
        EmoteProxy.select(selected)
    }
}
