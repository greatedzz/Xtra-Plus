package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View.MeasureSpec
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import androidx.preference.ListPreference
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.ui.chat.InlineMediaLayout
import com.github.andreyasadchy.xtra.ui.view.ChatMessageTextView
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatImageSizeTest {
    private val context: Context by lazy { ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme) }
    private fun dp(value: Float) = (value * context.resources.displayMetrics.density).roundToInt()

    @After fun reset() {
        context.prefs().edit { remove(C.CHAT_IMAGE_SIZE) }
    }

    class TestSettings : PreferenceFragmentCompat() {
        override fun onCreatePreferences(state: android.os.Bundle?, key: String?) {
            setPreferencesFromResource(R.xml.plus_preferences, key)
        }
    }

    @Test @Config(qualifiers = "ru")
    fun listDefaultsToCompactAndPersistsAcrossScreens() {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.DarkTheme)
        controller.setup()
        fun selector(): ListPreference {
            val screen = TestSettings()
            activity.supportFragmentManager.beginTransaction().replace(android.R.id.content, screen).commitNow()
            return screen.findPreference<ListPreference>(C.CHAT_IMAGE_SIZE)!!
        }
        try {
            assertEquals(ChatImageSize.COMPACT, ChatImageSize.read(context))
            val initial = selector()
            assertEquals("compact", initial.value)
            assertEquals("Размер изображений в чате", initial.title)
            assertEquals("Компактный (по умолчанию)", initial.summary)
            initial.value = "medium"
            assertEquals(ChatImageSize.MEDIUM, ChatImageSize.read(context))
            assertEquals("Средний", selector().summary)
            context.prefs().edit { putString(C.CHAT_IMAGE_SIZE, "unknown") }
            assertEquals(ChatImageSize.COMPACT, ChatImageSize.read(context))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun boundsScaleWithDensityAndRetainLegacyCompactSize() {
        for (density in listOf(1f, 1.5f, 2.75f, 3f, 4f)) {
            val old = (79.5f * density).toInt()
            val wide = (440 * density).toInt()
            val narrow = (260 * density).toInt()
            assertEquals(old, ChatImageSize.COMPACT.heightPx(density, old))
            assertEquals(2 * old, ChatImageSize.COMPACT.widthPx(wide, old))
            assertEquals((120 * density).roundToInt(), ChatImageSize.COMPACT.heightPx(density, old * 2))
            assertEquals((narrow * 0.42f).toInt(), ChatImageSize.COMPACT.widthPx(narrow, old))
            assertEquals((170 * density).roundToInt(), ChatImageSize.MEDIUM.heightPx(density, old))
            assertEquals((wide * 0.62f).toInt(), ChatImageSize.MEDIUM.widthPx(wide, old))
        }
    }

    private fun newRow(): ChatMessageTextView {
        val parent = RecyclerView(context).apply { layoutManager = LinearLayoutManager(context) }
        return LayoutInflater.from(context).inflate(R.layout.chat_list_item, parent, false) as ChatMessageTextView
    }

    private fun message(name: String, url: String): ChatMessageTextView {
        val view = newRow()
        val text = SpannableStringBuilder("$name: ").apply {
            append(url, URLSpan(url), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        PreviewRow(view).bind(text, true, "0", dp(30f), dp(79.5f), true)
        view.movementMethod = LinkMovementMethod.getInstance()
        view.text = text
        return view
    }

    private fun ChatMessageTextView.checkLayout(widthDp: Float, expectedHeight: Int, expectedWidth: Int?, line: Int) {
        val outerWidth = dp(widthDp) + compoundPaddingLeft + compoundPaddingRight
        measure(MeasureSpec.makeMeasureSpec(outerWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
        val message = text as Spanned
        val span = message.getSpans(0, text.length, ReplacementSpan::class.java).single()
        val link = message.getSpans(0, text.length, URLSpan::class.java).single()
        val start = message.getSpanStart(span)
        assertEquals(link.url, text.substring(start, message.getSpanEnd(span)))
        val fm = Paint.FontMetricsInt()
        val actual = span.getSize(paint, text, start, message.getSpanEnd(span), fm)
        if (expectedWidth != null) assertEquals(expectedWidth, actual)
        else assertTrue(actual in 1 until ChatImageSize.MEDIUM.maxWidthPx(dp(widthDp)))
        assertEquals(expectedHeight, fm.descent - fm.ascent)
        assertEquals(line, layout.getLineForOffset(start))
        assertEquals(line, layout.getLineForOffset(text.length - 1))
        assertTrue(layout.getLineWidth(line) <= layout.width + 0.5f)
    }

    @Test @Config(qualifiers = "w400dp-h889dp-xxhdpi")
    fun mediumStaysBesideShortAndLongNamesAcrossResizes() {
        context.prefs().edit { putString(C.CHAT_IMAGE_SIZE, "medium") }
        val link = "https://tubbo.lol/example.gif"
        val short = message("Alex", link)
        short.checkLayout(360f, dp(170f), (dp(360f) * .62f).toInt(), 0)
        val long = message("LongViewerName123456", link)
        long.checkLayout(300f, dp(170f), null, 0)
        long.checkLayout(680f, dp(170f), (dp(680f) * .62f).toInt(), 0)
        long.checkLayout(250f, dp(170f), null, 0)
    }

    @Test @Config(qualifiers = "w400dp-h889dp-xxhdpi")
    fun mediumKeepsSeveralUrlsByTheNameEvenWithACaptionAndBadges() {
        context.prefs().edit { putString(C.CHAT_IMAGE_SIZE, "medium") }
        val view = newRow()
        val links = listOf("https://tubbo.lol/a.gif", "https://i.imgur.com/b.jpg")
        val prefix = "First time chatter\n12:40 ★ "
        val original = SpannableStringBuilder(prefix)
        original.append("AnExtremelyLongUsernameRepeatedManyTimes: ", InlineMediaLayout.Author, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        original.append("hello from chat ")
        for (link in links) original.append(link, URLSpan(link), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append(" ")
        original.append("more text")
        val raw = original.toString()
        val row = PreviewRow(view)
        row.bind(original, true, "0", dp(30f), dp(79.5f), true)
        view.movementMethod = LinkMovementMethod.getInstance()
        view.text = original
        view.measure(MeasureSpec.makeMeasureSpec(dp(260f), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val message = view.text as Spanned
        assertEquals(raw, original.toString())
        assertTrue(message.contains("…"))
        assertTrue(message.contains("hello from chat"))
        assertTrue(message.contains("more text"))
        val urls = message.getSpans(0, message.length, URLSpan::class.java).sortedBy(message::getSpanStart)
        assertEquals(links, urls.map { it.url })
        for (link in urls) {
            assertEquals(1, view.layout.getLineForOffset(message.getSpanStart(link)))
            assertEquals(1, view.layout.getLineForOffset(message.getSpanEnd(link) - 1))
        }
        assertTrue(view.layout.getLineWidth(1) <= view.layout.width + 0.5f)
        for (size in 140..500 step 12) {
            view.measure(MeasureSpec.makeMeasureSpec(dp(size.toFloat()), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            val resized = view.text as Spanned
            val active = resized.getSpans(0, resized.length, URLSpan::class.java)
            assertEquals(2, active.size)
            for (url in active) {
                val end = resized.getSpanEnd(url)
                val separator = resized.indexOf(": https://")
                assertTrue(separator > 0)
                val authorLine = view.layout.getLineForOffset(separator - 1)
                assertEquals("media wrapped at ${size}dp", authorLine, view.layout.getLineForOffset(end - 1))
            }
        }
        row.clear()
        assertNull(view.inlineMedia)
    }

    @Test @Config(qualifiers = "w400dp-h889dp-xxxhdpi")
    fun compactByDefaultAndEmotesStayIndependent() {
        message("Alex", "https://i.imgur.com/test.png").checkLayout(400f, dp(79.5f), dp(159f), 0)
        context.prefs().edit { putString(C.CHAT_IMAGE_SIZE, "medium") }
        message("Alex", "https://cdn.7tv.app/emote/abc/3x.webp").checkLayout(300f, dp(90f), dp(90f), 0)
        message("Alex", "https://7tv.app/emotes/01FHPDFPMG000DWASEV07BSCYM").checkLayout(300f, dp(90f), dp(90f), 0)
        message("Alex", "https://cdn.betterttv.net/emote/abc/3x.webp").checkLayout(300f, dp(30f), dp(30f), 0)
        message("Alex", "https://i.imgur.com/test.png").checkLayout(300f, dp(170f), (dp(300f) * .62f).toInt(), 0)
    }
}
