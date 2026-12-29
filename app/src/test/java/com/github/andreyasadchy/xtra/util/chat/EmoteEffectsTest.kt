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

    @Test fun editResetAndToggleInMiddleOfDraft() {
        val ui = FragmentEmotesBinding.inflate(LayoutInflater.from(context))
        val adapter = EmotesAdapter(Fragment(), "Channel", "4", "0") {}
        val input = MultiAutoCompleteTextView(context)
        val catalog = EmoteCatalog(items, emptyList())
        val panel = EffectMenu(ui, adapter, input, { catalog }) {}
        ui.menuEffects.performClick()
        assertFalse(ui.effectChoices.getChildAt(0).isEnabled)
        assertEquals("", input.text.toString())
        input.setText("First w! s!  Second +spin")
        input.setSelection(0)
        panel.refresh()
        assertFalse(ui.effectChoices.getChildAt(0).isEnabled)
        input.setSelection(5)
        panel.refresh()
        fun press(code: String) {
            (0 until ui.effectChoices.childCount).map { ui.effectChoices.getChildAt(it) as TextView }
                .single { it.text.endsWith("   $code") }.performClick()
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
