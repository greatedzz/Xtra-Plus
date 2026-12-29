package com.github.andreyasadchy.xtra.util.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.MultiAutoCompleteTextView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.FragmentEmotesBinding
import com.github.andreyasadchy.xtra.model.chat.ChatMessage
import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.ui.chat.EffectOptions
import com.github.andreyasadchy.xtra.ui.chat.EffectMenu
import com.github.andreyasadchy.xtra.ui.chat.EmotesAdapter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmoteEffectsTest {
    private val context by lazy { ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.DarkTheme) }
    private val items = listOf(Emote("First", source = Emote.CHANNEL_STV),
        Emote("Top", source = Emote.CHANNEL_STV, isOverlayEmote = true),
        Emote("Second", source = Emote.CHANNEL_BTTV))
    private fun incoming(text: String): ChatAdapterUtils.MessageResult {
        val message = ChatMessage(type = ChatMessage.USER_MESSAGE, userName = "Viewer", userLogin = "viewer", message = text)
        return ChatAdapterUtils.prepareChatMessage(message, context, TextView(context), false, null,
            2, "", "", "", "", "", null, false, Random(1), false, false, "0", false, false,
            emptyList(), false, emptyList(), true, false, emptyMap(), emptyList(), true, false,
            null, null, null, hashMapOf(), hashMapOf(), false, { _, _ -> }, { _, _ -> }, true,
            emptyList(), items, emptyList(), emptyList(), emptyList(), mutableMapOf(), mutableMapOf(),
            mutableMapOf(), mutableMapOf())
    }

    @Test fun all34CodesAreAcceptedDrawnAndRemovedIndividually() {
        val expected = ("w! h! v! z! c! l! r! p! s! ffzW ffzX ffzY ffzCursed ffzSpin ffzRainbow ffzHyper " +
            "ffzJam ffzBounce ffzSlide ffzArrive ffzLeave +spin +rainbow +hyper +jam +bounce +slide " +
            "+arrive +leave +wide +flip +flipv +cursed +shake").split(' ')
        assertEquals(expected.toSet(), Effect.codes.keys)
        val view = TextView(context)
        val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(80f, 80f)
        val paint = Paint().apply { color = Color.WHITE }
        for (code in expected) {
            val text = "First $code"
            val chain = Effect.target(text, text.length) { it == "First" }!!
            assertEquals("", chain.toggle(code))
            val image = incoming(text).images.single()
            assertEquals(listOf(code), image.effects)
            bitmap.eraseColor(Color.TRANSPARENT)
            EffectPainter(image.effects, true).draw(canvas, view, 32f, 32f) {
                canvas.drawRect(0f, 0f, 32f, 32f, paint)
            }
            val pixels = IntArray(192 * 192)
            bitmap.getPixels(pixels, 0, 192, 0, 0, 192, 192)
            assertTrue(code, pixels.any { it != Color.TRANSPARENT })
            assertEquals(1, canvas.saveCount)
        }
    }

    @Test fun overlayAndUnknownTokensKeepCorrectRangesAndOrder() {
        val result = incoming("w! First Top s! ffzW +spin hello +flip Second ffzX +unknown")
        assertEquals(2, result.images.size)
        assertNotNull(result.images.first().overlayEmote)
        assertEquals(listOf("s!", "ffzW", "+spin"), result.images.first().effects)
        assertEquals(listOf("ffzX"), result.images.last().effects)
        assertTrue(result.builder.toString().endsWith("w! . hello +flip . +unknown"))
        for (image in result.images) assertEquals(".", result.builder.substring(image.start, image.end))
    }

    private fun choose(ui: FragmentEmotesBinding, code: String) {
        val options = ui.effectChoices.adapter as EffectOptions
        val row = options.onCreateViewHolder(ui.effectChoices, 0)
        options.onBindViewHolder(row, options.codes.indexOf(code))
        assertTrue(row.ui.code.text.endsWith(code))
        row.ui.choice.performClick()
    }

    @Test fun prefixCodesMoveOnlyForKnownEmotesAndPreserveSuffixes() {
        val catalog = EmoteCatalog(items, emptyList())
        fun sent(text: String) = Effect.outgoing(text, catalog)
        assertEquals("First w! +spin  ok Second h!", sent("w! +spin First  ok h! Second"))
        assertEquals("First w! Second +spin", sent("First w! Second +spin"))
        val prefix = "w! First h!"
        val edit = Effect.target(prefix, prefix.length) { catalog[it] != null }!!
        assertEquals(listOf("w!", "h!"), edit.active)
        assertEquals("First h!", edit.toggle("w!"))
        assertEquals("First", edit.toggle(null))
        val pair = "First w! Second"
        assertTrue(Effect.target(pair, pair.length) { catalog[it] != null }!!.active.isEmpty())
        for (text in listOf("w! unknown", "hey! First", "/me w! First", "https://example.org/w! First", "+spin")) {
            assertEquals(text, sent(text))
        }
    }

    @Test fun randomExamplesUseOnlyChannel7TVAndKeepTheDraft() {
        val ui = FragmentEmotesBinding.inflate(LayoutInflater.from(context))
        val adapter = EmotesAdapter(Fragment(), "Channel", "4", "0") {}
        val input = MultiAutoCompleteTextView(context)
        val catalog = EmoteCatalog(items + Emote("Global", source = Emote.GLOBAL_STV), listOf(Emote("Native")))
        val panel = EffectMenu(ui, adapter, input, { catalog }) {}
        ui.menuEffects.performClick()
        choose(ui, "w!")
        choose(ui, "+spin")
        assertEquals("w! +spin", input.text.toString())
        var previous: CharSequence? = null
        repeat(30) {
            assertTrue(ui.effectOther.performClick())
            val name = ui.effectPreview.contentDescription
            assertTrue(name == "First" || name == "Top")
            assertNotEquals(previous, name)
            previous = name
            assertEquals("w! +spin", input.text.toString())
        }
        ui.effectReset.performClick()
        assertEquals("", input.text.toString())
        panel.release()
        assertNull(ui.effectChoices.adapter)
        val empty = EmoteCatalog(items.takeLast(1), emptyList())
        assertNull(empty.randomChannel7tv(null))
        val single = EmoteCatalog(items.take(1), emptyList())
        assertEquals("First", single.randomChannel7tv(null)?.name)
        assertFalse(single.hasAlternative7tv(items[0]))
    }

    @Test fun everyRowDrawsAnOfflineSampleAndExactlyThreeHeadings() {
        val ui = FragmentEmotesBinding.inflate(LayoutInflater.from(context))
        val options = EffectOptions(ui.effectPreview, false) {}
        val row = options.onCreateViewHolder(ui.effectChoices, 0)
        var groups = 0
        repeat(options.itemCount) {
            options.onBindViewHolder(row, it)
            if (row.ui.groupTitle.visibility == android.view.View.VISIBLE) groups++
            val sample = row.ui.sample
            sample.layout(0, 0, 168, 96)
            val image = Bitmap.createBitmap(168, 96, Bitmap.Config.ARGB_8888)
            sample.draw(Canvas(image))
            val pixels = IntArray(168 * 96)
            image.getPixels(pixels, 0, 168, 0, 0, 168, 96)
            assertTrue(options.codes[it], pixels.any { color -> color != Color.TRANSPARENT })
        }
        assertEquals(3, groups)
    }

    @Test fun editResetAndToggleInMiddleOfDraft() {
        val ui = FragmentEmotesBinding.inflate(LayoutInflater.from(context))
        val adapter = EmotesAdapter(Fragment(), "Channel", "4", "0") {}
        val input = MultiAutoCompleteTextView(context)
        val catalog = EmoteCatalog(items, emptyList())
        val panel = EffectMenu(ui, adapter, input, { catalog }) {}
        ui.menuEffects.performClick()
        assertEquals(34, ui.effectChoices.adapter!!.itemCount)
        assertEquals("", input.text.toString())
        input.setText("First w! s!  Second +spin")
        input.setSelection(0)
        panel.refresh()
        assertEquals(android.view.View.GONE, ui.effectReset.visibility)
        input.setSelection(5)
        panel.refresh()
        fun press(code: String) {
            choose(ui, code)
        }
        press("w!")
        assertEquals("First s!  Second +spin", input.text.toString())
        press("+flip")
        assertEquals("First s! +flip  Second +spin", input.text.toString())
        ui.effectReset.performClick()
        assertEquals("First  Second +spin", input.text.toString())
        assertTrue(ui.menuEffects.isSelected)
        panel.hide()
        assertFalse(ui.menuEffects.isSelected)
        assertEquals("First  Second +spin", input.text.toString())
        panel.release()
    }
}
