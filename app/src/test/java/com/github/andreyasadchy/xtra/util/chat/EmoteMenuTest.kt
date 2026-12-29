package com.github.andreyasadchy.xtra.util.chat

import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View.MeasureSpec
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.room.Room
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.FragmentEmotesBinding
import com.github.andreyasadchy.xtra.db.AppDatabase
import com.github.andreyasadchy.xtra.model.chat.Chatter
import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import com.github.andreyasadchy.xtra.model.ui.CustomProxy
import com.github.andreyasadchy.xtra.model.ui.StreamProxy
import com.github.andreyasadchy.xtra.ui.chat.EmoteMenu
import com.github.andreyasadchy.xtra.ui.chat.EmotesAdapter
import com.github.andreyasadchy.xtra.ui.view.AutoCompleteAdapter
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.EmoteProfiles
import com.github.andreyasadchy.xtra.util.prefs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE, qualifiers = "ru")
@ConscryptMode(ConscryptMode.Mode.OFF)
class EmoteMenuTest {
    private fun activity(block: (FragmentActivity) -> Unit) {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java)
        controller.get().setTheme(R.style.DarkTheme)
        controller.setup()
        try {
            block(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun await(condition: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("UI did not update")
    }

    @Test fun gridSearchJumpResizeAndInsert() = activity { host ->
        val ui = FragmentEmotesBinding.inflate(LayoutInflater.from(host))
        var typed = ""
        val adapter = EmotesAdapter(Fragment(), "TestChannel", "4", "0") { typed += it.name }
        val panel = EmoteMenu(ui, adapter) { typed = "" }
        val channel = List(280) { Emote("Channel$it", source = if (it < 210) Emote.CHANNEL_STV else Emote.CHANNEL_BTTV) }
        val twitch = List(70) { Emote("Twitch$it") }
        val catalog = EmoteCatalog(channel, twitch)
        panel.update(catalog, emptyList())
        val grid = ui.menuGrid.layoutManager as GridLayoutManager
        fun layout(width: Int, height: Int) {
            fun size(dp: Int) = (dp * host.resources.displayMetrics.density).roundToInt()
            repeat(3) {
                ui.root.requestLayout()
                ui.root.measure(MeasureSpec.makeMeasureSpec(size(width), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(size(height), MeasureSpec.EXACTLY))
                ui.root.layout(0, 0, size(width), size(height))
            }
        }
        fun section(section: EmoteCatalog.Section) {
            await { adapter.itemCount == 355 }
            layout(400, 360)
            assertEquals(EmoteCatalog.Row.Header(section), adapter.currentList[grid.findFirstVisibleItemPosition()])
        }
        section(EmoteCatalog.Section.RECENT)
        assertEquals(7, grid.spanCount)
        layout(245, 180)
        assertEquals(4, grid.spanCount)
        assertTrue(ui.menuGrid.height > 0)
        ui.menuSearch.setText(":nnel279")
        await { adapter.itemCount == 2 }
        layout(400, 360)
        assertEquals(7, grid.spanCount)
        grid.findViewByPosition(1)!!.performClick()
        assertEquals("Channel279", typed)
        ui.menuDelete.performClick()
        assertEquals("", typed)
        ui.menuTwitch.performClick()
        section(EmoteCatalog.Section.TWITCH)
        assertEquals("", ui.menuSearch.text.toString())
        ui.menuChannel.performClick()
        section(EmoteCatalog.Section.SEVEN_TV)
        ui.menuRecent.performClick()
        section(EmoteCatalog.Section.RECENT)
    }

    @Test fun distinguishEmptyChannelSetsFromServiceErrors() = kotlinx.coroutines.runBlocking {
        val app = RuntimeEnvironment.getApplication() as XtraApp
        val repository = app.xtraModule.playerRepository
        val channel = """{"emote_set":{"id":"channel-set","emotes":[]}}"""
        assertEquals("channel-set", repository.loadSTVUser(channel, true).first)
        val empty = """{"channelEmotes":[],"sharedEmotes":[]}"""
        assertTrue(repository.loadBTTVEmotes(empty, true).isEmpty())
        val error = """{"error":"unavailable"}"""
        assertTrue(runCatching { repository.loadBTTVEmotes(error, true) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun persistedHistorySurvivesReopeningAndUsesRoomLimit() {
        val app = RuntimeEnvironment.getApplication()
        val name = "emote-menu-test.db"
        fun open() = Room.databaseBuilder(app, AppDatabase::class.java, name).allowMainThreadQueries().build()
        fun withDatabase(block: (AppDatabase) -> Unit) {
            val database = open()
            try {
                block(database)
            } finally {
                database.close()
            }
        }
        try {
            withDatabase { db ->
                db.recentEmotes().ensureMaxSizeAndInsert(List(56) { RecentEmote("Em$it", it.toLong()) })
                db.recentEmotes().ensureMaxSizeAndInsert(listOf(RecentEmote("Em17", 100)))
            }
            withDatabase { db ->
                val recent = db.recentEmotes().getAll()
                assertEquals(RecentEmote.MAX_SIZE, recent.size)
                assertEquals("Em17", recent.first().name)
                assertEquals(1, recent.count { it.name == "Em17" })
            }
        } finally {
            app.deleteDatabase(name)
        }
    }

    @Test fun autocompleteStillSupportsColonBareNameAndMention() = activity { host ->
        val adapter = AutoCompleteAdapter<Any>(host, R.layout.auto_complete_emotes_list_item,
            R.id.name, mutableListOf(Emote("Kappa"), Chatter("Someone")))
        for ((query, expected) in listOf(":kpp" to ":Kappa", "ka" to ":Kappa", "@som" to "@Someone")) {
            var done = false
            adapter.filter.filter(query) { done = true }
            await { done }
            assertEquals(expected, adapter.getItem(0).toString())
        }
    }

    class Settings : PreferenceFragmentCompat() {
        override fun onCreatePreferences(state: Bundle?, key: String?) {
            setPreferencesFromResource(R.xml.root_preferences, key)
        }
    }

    @Test fun allProxyRoutesStartDisabledAndRespectExplicitChoice() = activity { host ->
        val keys = listOf(C.PLAYER_USE_CUSTOM_PROXY, C.PLAYER_USE_STREAM_PROXY)
        host.prefs().edit { keys.forEach { remove(it) } }
        fun screen() = Settings().also {
            host.supportFragmentManager.beginTransaction().replace(android.R.id.content, it).commitNow()
        }
        val settings = screen()
        for (key in keys) assertFalse(settings.findPreference<SwitchPreferenceCompat>(key)!!.isChecked)
        assertFalse(CustomProxy(position = 0).enabled)
        assertFalse(StreamProxy(position = 0).enabled)
        assertNull(EmoteProfiles(host).selected)
        settings.findPreference<SwitchPreferenceCompat>(keys.first())!!.isChecked = true
        assertTrue(screen().findPreference<SwitchPreferenceCompat>(keys.first())!!.isChecked)
        host.prefs().edit { keys.forEach { remove(it) } }
    }
}
