package com.github.andreyasadchy.xtra.ui.settings

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.chat.EmoteAssetCache
import com.github.andreyasadchy.xtra.util.chat.EmoteCacheSize
import com.github.andreyasadchy.xtra.util.chat.emoteAssets
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.roundToInt

internal fun PreferenceFragmentCompat.bindEmoteCache() {
    val assets = requireContext().emoteAssets
    val owner = viewLifecycleOwner
    val size = requireNotNull(findPreference<ListPreference>(C.EMOTE_CACHE_SIZE))
    val usage = requireNotNull(findPreference<Preference>("emote_cache_usage"))
    val clear = requireNotNull(findPreference<Preference>("emote_cache_clear"))

    var displayed: EmoteAssetCache.Usage? = null

    suspend fun update() {
        val stats = assets.usage()
        if (stats == displayed) return
        displayed = stats
        usage.title = getString(R.string.emote_cache_usage, stats.bytes / 1048576.0, stats.capacity.mib)
        val total = stats.hits + stats.network
        usage.summary = if (total == 0L) getString(R.string.emote_cache_empty)
        else getString(R.string.emote_cache_stats, (stats.hits * 100.0 / total).roundToInt(), stats.hits, stats.network)
    }

    fun change(preset: EmoteCacheSize?) {
        owner.lifecycleScope.launch {
            size.isEnabled = false
            clear.isEnabled = false
            try {
                if (preset == null) assets.clear() else assets.resize(preset)
                update()
            } catch (_: IOException) {
                displayed = null
                usage.setSummary(R.string.emote_cache_error)
            } finally {
                size.isEnabled = true
                clear.isEnabled = true
            }
        }
    }

    size.setOnPreferenceChangeListener { _, value ->
        change(EmoteCacheSize.read(value as String))
        true
    }
    clear.setOnPreferenceClickListener {
        change(null)
        true
    }
    owner.lifecycleScope.launch {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                assets.resize(EmoteCacheSize.read(size.value))
            } catch (_: IOException) {
                displayed = null
                usage.setSummary(R.string.emote_cache_error)
            }
            while (true) {
                try {
                    update()
                } catch (_: IOException) {
                    displayed = null
                    usage.setSummary(R.string.emote_cache_error)
                }
                delay(1000)
            }
        }
    }
}
