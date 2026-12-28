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
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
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
            setPreferencesFromResource(R.xml.chat_preferences, key)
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

    private fun message(name: String, url: String): ChatMessageTextView {
        val view = LayoutInflater.from(context).inflate(R.layout.chat_list_item, null) as ChatMessageTextView
        val text = SpannableStringBuilder("$name: ").apply {
            append(url, URLSpan(url), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        PreviewRow(view).bind(text, true, "0", dp(30f), dp(79.5f), true)
        view.movementMethod = LinkMovementMethod.getInstance()
        view.text = text
        return view
    }

    private fun ChatMessageTextView.checkLayout(widthDp: Float, expectedHeight: Int, expectedWidth: Int, line: Int) {
        val outerWidth = dp(widthDp) + compoundPaddingLeft + compoundPaddingRight
        measure(MeasureSpec.makeMeasureSpec(outerWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
        val message = text as Spanned
        val span = message.getSpans(0, text.length, ReplacementSpan::class.java).single()
        val link = message.getSpans(0, text.length, URLSpan::class.java).single()
        val start = message.getSpanStart(span)
        assertEquals(link.url, text.substring(start, message.getSpanEnd(span)))
        val fm = Paint.FontMetricsInt()
        assertEquals(expectedWidth, span.getSize(paint, text, start, message.getSpanEnd(span), fm))
        assertEquals(expectedHeight, fm.descent - fm.ascent)
        assertEquals(line, layout.getLineForOffset(start))
        assertEquals(line, layout.getLineForOffset(text.length - 1))
        assertTrue(layout.getLineWidth(line) <= layout.width + 0.5f)
    }

    @Test @Config(qualifiers = "w400dp-h889dp-xxhdpi")
    fun mediumUsesRowWidthAndWrapsTheEntireLinkAfterLongNames() {
        context.prefs().edit { putString(C.CHAT_IMAGE_SIZE, "medium") }
        val link = "https://tubbo.lol/example.gif"
        val short = message("Alex", link)
        short.checkLayout(360f, dp(170f), (dp(360f) * .62f).toInt(), 0)
        val long = message("LongViewerName123456", link)
        long.checkLayout(300f, dp(170f), (dp(300f) * .62f).toInt(), 1)
        long.checkLayout(680f, dp(170f), (dp(680f) * .62f).toInt(), 0)
        long.checkLayout(250f, dp(170f), (dp(250f) * .62f).toInt(), 1)
    }

    @Test @Config(qualifiers = "w400dp-h889dp-xxxhdpi")
    fun compactByDefaultAndEmotesStayIndependent() {
        message("Alex", "https://i.imgur.com/test.png").checkLayout(400f, dp(79.5f), dp(159f), 0)
        context.prefs().edit { putString(C.CHAT_IMAGE_SIZE, "medium") }
        message("Alex", "https://cdn.7tv.app/emote/abc/3x.webp").checkLayout(300f, dp(30f), dp(30f), 0)
        message("Alex", "https://i.imgur.com/test.png").checkLayout(300f, dp(170f), (dp(300f) * .62f).toInt(), 0)
    }
}
