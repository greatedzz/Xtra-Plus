package com.github.andreyasadchy.xtra.util.chat

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.ui.settings.SettingsActivity
import com.github.andreyasadchy.xtra.util.C
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE, qualifiers = "ru")
@ConscryptMode(ConscryptMode.Mode.OFF)
class EmoteCacheSettingsTest {
    @Test fun plusResourcesFormatInEverySupportedLocale() {
        val app = RuntimeEnvironment.getApplication()
        val english = "File unavailable"
        for (tag in listOf("en", "ru", "ar", "de", "es", "fr", "gl", "id", "it", "ja", "pt-BR", "sc", "tr", "zh-CN", "zh-TW")) {
            val configuration = android.content.res.Configuration(app.resources.configuration)
            configuration.setLocale(java.util.Locale.forLanguageTag(tag))
            val local = app.createConfigurationContext(configuration)
            val unavailable = local.getString(R.string.plus_file_unavailable)
            if (tag == "en") assertEquals(english, unavailable) else assertNotEquals(tag, english, unavailable)
            assertEquals(tag, 4, local.resources.getStringArray(R.array.emote_cache_entries).size)
            assertEquals(tag, 18, local.resources.getStringArray(R.array.effect_names).size)
            assertTrue(tag, local.getString(R.string.emote_cache_usage, 12.5, 250).isNotBlank())
            val stats = local.getString(R.string.emote_cache_stats, 90, 9L, 1L)
            assertTrue(tag, stats.contains('\n') && stats.contains('%'))
            val name = local.getString(R.string.emote_menu_name, "Smile", "Example")
            assertTrue(tag, "Smile" in name && "Example" in name)
        }
    }

    @Test fun mobileIsAllowedByDefaultWifiToggleRestrictsOnlyWarmup() {
        val caps = ShadowNetworkCapabilities.newInstance()
        val shadow = shadowOf(caps)
        shadow.addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        assertTrue(EmotePrefetch.eligible(caps, false))
        assertFalse(EmotePrefetch.eligible(caps, true))
        shadow.removeTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadow.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        assertTrue(EmotePrefetch.eligible(caps, true))
        shadow.removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        assertFalse(EmotePrefetch.eligible(caps, false))
    }

    @Test fun changingWifiPolicyStopsAndResumesWarmupOnTheSameCellularConnection() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
        val network = requireNotNull(manager.activeNetwork)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).apply {
            addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowOf(manager).setNetworkCapabilities(network, caps)
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val events = Channel<Boolean>(Channel.UNLIMITED)
        val catalog = flow<EmoteCatalog> {
            events.send(true)
            try {
                awaitCancellation()
            } finally {
                events.trySend(false)
            }
        }
        val count = shadowOf(manager).networkCallbacks.size
        val started = System.nanoTime()
        val observation = launch { EmotePrefetch(app).observe(catalog, flowOf(emptyList())) }
        try {
            withTimeout(10_000) {
                assertTrue(events.receive())
                assertTrue((System.nanoTime() - started) / 1_000_000 >= 2000)
                prefs.edit().putBoolean(C.EMOTE_WIFI_ONLY, true).apply()
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(events.receive())
                prefs.edit().putBoolean(C.EMOTE_WIFI_ONLY, false).apply()
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(events.receive())
                prefs.edit().putBoolean(C.CHAT_PREFETCH_EMOTES, false).apply()
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(events.receive())
            }
        } finally {
            observation.cancelAndJoin()
            prefs.edit().remove(C.EMOTE_WIFI_ONLY).remove(C.CHAT_PREFETCH_EMOTES).apply()
        }
        assertEquals(count, shadowOf(manager).networkCallbacks.size)
    }

    private fun await(condition: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Cache settings did not update")
    }

    @Test fun disclaimerThenIconlessPlusSectionWithNativeAlignmentAndNoDuplicates() {
        val context = android.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme)
        fun screen(xml: Int) = PreferenceManager(context).inflateFromResource(context, xml, null)
        val root = screen(R.xml.root_preferences)
        val chat = screen(R.xml.chat_preferences)
        val plus = screen(R.xml.plus_preferences)
        val notice = root.getPreference(0)
        assertEquals("plus_device", notice.key)
        assertEquals(0, notice.order)
        assertFalse(notice.isSelectable)
        assertEquals("Тестовая сборка Xtra+", notice.title)
        assertEquals("Проверено на Vivo X200 Pro (Android 16). Стабильная работа на других моделях не гарантируется", notice.summary)
        val icon = requireNotNull(notice.icon)
        assertEquals((20 * context.resources.displayMetrics.density).toInt(), icon.intrinsicWidth)
        assertEquals(icon.intrinsicWidth, icon.intrinsicHeight)
        val entry = root.getPreference(1)
        assertEquals("plus_settings", entry.key)
        assertEquals(1, entry.order)
        assertEquals("Xtra+", entry.title)
        assertEquals("Кеш и прокси смайлов, превью, звук упоминания и журнал", entry.summary)
        assertNull(entry.icon)
        assertFalse(entry.isIconSpaceReserved)
        assertEquals("ui_language", root.getPreference(2).key)
        assertEquals("Кэш смайлов (7TV / BTTV)", plus.getPreference(0).title)
        assertNotNull(root.findPreference<Preference>("chat_settings"))
        assertNotNull(chat.findPreference<Preference>("chat_timestamps"))
        for (key in listOf("chat_mention_sound", "chat_image_size", "chat_unlimited_previews", "plus_emote_proxy",
            "plus_diagnostics", "plus_copy_log", "emote_cache_size", "chat_prefetch_emotes", "emote_wifi_only",
            "emote_cache_usage", "emote_cache_clear")) {
            assertNull(key, root.findPreference<Preference>(key))
            assertNull(key, chat.findPreference<Preference>(key))
            assertNotNull(key, plus.findPreference<Preference>(key))
        }
    }

    @Test fun defaultSizeResizeAndClearInPlusSettings() {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java)
        val host = controller.get()
        host.setTheme(R.style.DarkTheme)
        controller.setup()
        try {
            val screen = SettingsActivity.PlusSettingsFragment()
            host.supportFragmentManager.beginTransaction().add(android.R.id.content, screen).commitNow()
            val size = screen.findPreference<ListPreference>(C.EMOTE_CACHE_SIZE)!!
            val wifi = screen.findPreference<SwitchPreferenceCompat>(C.EMOTE_WIFI_ONLY)!!
            val usage = screen.findPreference<Preference>("emote_cache_usage")!!
            val clear = screen.findPreference<Preference>("emote_cache_clear")!!
            assertFalse(wifi.isChecked)
            assertEquals("Предзагружать смайлы только по Wi-Fi", wifi.title)
            assertEquals("Очистить кэш смайлов", clear.title)
            assertFalse(usage.isSelectable)
            assertEquals("250", size.value)
            assertEquals(4, size.entries.size)
            await { "250" in usage.title.toString() }
            assertTrue(usage.title.toString().startsWith("Занято: "))
            assertEquals("Эффективность за сессию: 96% из кэша\nИз кэша — 480, по сети — 20",
                host.getString(R.string.emote_cache_stats, 96, 480L, 20L))
            for (tier in size.entryValues) {
                val value = tier.toString()
                assertTrue(size.callChangeListener(value))
                size.value = value
                await { clear.isEnabled && value in usage.title.toString() }
            }
            clear.performClick()
            await { clear.isEnabled && usage.summary == host.getString(R.string.emote_cache_empty) }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
