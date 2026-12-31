package com.github.andreyasadchy.xtra.util.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.text.style.URLSpan
import android.view.View
import android.widget.ImageView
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
import com.github.andreyasadchy.xtra.model.chat.TwitchEmote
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
    private fun incoming(
        text: String,
        catalog: List<Emote> = items,
        twitch: List<TwitchEmote> = emptyList(),
        overlays: Boolean = true,
    ): ChatAdapterUtils.MessageResult {
        val message = ChatMessage(type = ChatMessage.USER_MESSAGE, userName = "Viewer", userLogin = "viewer", message = text, emotes = twitch)
        return ChatAdapterUtils.prepareChatMessage(message, context, TextView(context), false, null,
            2, "", "", "", "", "", null, false, Random(1), false, false, "0", false, false,
            emptyList(), false, emptyList(), true, false, emptyMap(), emptyList(), overlays, false,
            null, null, null, hashMapOf(), hashMapOf(), false, { _, _ -> }, { _, _ -> }, true,
            emptyList(), catalog, emptyList(), emptyList(), emptyList(), mutableMapOf(), mutableMapOf(),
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

    @Test fun incomingPartyAndWidthAffectEachAnimatedEmoteInsteadOfAnimatingTheArrow() {
        // BetterTTV also publishes the effect codes as ordinary global emote images.
        val catalog = items + listOf("w!", "p!").map { Emote(it, source = Emote.GLOBAL_BTTV) }
        val text = List(4) { "w! p! First текст" }.joinToString(" ")
        val result = incoming(text, catalog)
        assertEquals(4, result.images.size)
        assertTrue(result.builder.toString().endsWith(List(4) { ". текст" }.joinToString(" ")))
        for (image in result.images) {
            assertEquals(listOf("w!", "p!"), image.effects)
            assertTrue(image.isAnimated)
            assertEquals(".", result.builder.substring(image.start, image.end))
        }
    }

    @Test fun incomingPrefixesMatchSuffixesForEveryCodeEvenWithCatalogCollisions() {
        val catalog = items + Effect.codes.keys.map { Emote(it, source = Emote.GLOBAL_BTTV) }
        for (code in Effect.codes.keys) {
            val prefix = incoming("слово $code First", catalog)
            val suffix = incoming("слово First $code", catalog)
            assertEquals(code, suffix.builder.toString(), prefix.builder.toString())
            assertEquals(code, listOf(code), prefix.images.single().effects)
        }
        val between = incoming("First w! Second", catalog)
        assertEquals(listOf(listOf("w!"), emptyList<String>()), between.images.map { it.effects })
        assertEquals(1, incoming("w! текст", catalog).images.size)
        assertTrue(incoming("+flip unknown w!").builder.toString().endsWith("+flip unknown w!"))
    }

    @Test fun everyOrderedPairWorksBeforeAfterAcrossAndBetweenEmotesAndLayers() {
        val catalog = items + Effect.codes.keys.map { Emote(it, source = Emote.GLOBAL_BTTV) }
        for (a in Effect.codes.keys) for (b in Effect.codes.keys) {
            val text = "$a $b First | First   $a  $b | $a First $b | $a First $b Top | " +
                "First Top $a $b | $a First $b Second | First $a Second $b | First $a $b Second"
            val result = incoming(text, catalog)
            val both = listOf(a, b)
            val expected = List(5) { both } + listOf(listOf(a), listOf(b), listOf(a), listOf(b), both, emptyList())
            assertEquals("$a $b", expected, result.images.map { it.effects })
            assertTrue("$a $b", result.builder.toString().endsWith(". | . | . | . | . | . . | . . | . ."))
            assertNotNull(result.images[3].overlayEmote)
            assertNotNull(result.images[4].overlayEmote)
            for (image in result.images) assertEquals(".", result.builder.substring(image.start, image.end))
        }
    }

    @Test fun allOrderedTriplesKeepTheirOrderAndChainsAreBounded() {
        val codes = Effect.codes.keys.toList()
        for (a in codes) for (b in codes) for (c in codes) {
            val words = listOf(a, b, c, "First")
            val chain = Effect.incomingPrefix(words, 0)!!
            assertEquals(words.take(3), chain.effects)
            assertEquals(3, chain.target)
            assertEquals(a.length + b.length + c.length + 3, chain.length)
        }
        val all = codes.joinToString(" ")
        assertEquals(codes, incoming("$all First").images.single().effects)
        val capped = incoming("First $all w! текст")
        assertEquals(codes, capped.images.single().effects)
        assertTrue(capped.builder.toString().endsWith(". w! текст"))
        assertNull(Effect.incomingPrefix(codes + listOf("p!", "First"), 0))
    }

    @Test fun unknownWordsAndStandaloneCodesCannotStealEffects() {
        for (barrier in listOf("слово", "@viewer", "+unknown", "w!,", "https://example.org/h!")) {
            val row = incoming("First $barrier w! Second | p! $barrier First")
            assertEquals(listOf(emptyList(), listOf("w!"), emptyList<String>()), row.images.map { it.effects })
            assertTrue(row.builder.toString().endsWith(". $barrier . | p! $barrier ."))
        }
        val row = incoming("w! First   p!   Second h!   текст")
        assertEquals(listOf(listOf("w!"), listOf("p!", "h!")), row.images.map { it.effects })
        assertTrue(row.builder.toString().endsWith(".   .   текст"))
    }

    @Test fun extraSpacesBetweenLayersPreserveTheNextTagWithOverlaysOnOrOff() {
        val text = "  p!   First   Top  w!   Top  h! слово   Kappa"
        val start = text.indexOf("Kappa")
        val tag = TwitchEmote(id = "25", begin = start, end = start + 4)
        val stack = incoming(text, twitch = listOf(tag))
        assertEquals(2, stack.images.size)
        assertNotNull(stack.images.first().overlayEmote?.overlayEmote)
        assertEquals(listOf("p!", "w!", "h!"), stack.images.first().effects)
        assertTrue(stack.builder.toString().endsWith("  . слово   ."))
        val separate = incoming(text, twitch = listOf(tag), overlays = false)
        assertEquals(4, separate.images.size)
        assertTrue(separate.images.all { it.overlayEmote == null })
        assertTrue(separate.images.last().url1x!!.contains("/25/"))
    }

    @Test fun incomingChainsPreserveLinksTwitchOffsetsAndOriginalMessage() {
        val url = "https://example.org/a?w=1"
        val text = "😀 w!  p!   First Top h! слово +spin Kappa $url Kappa"
        fun tagged(offset: Int): TwitchEmote {
            val start = text.codePointCount(0, offset)
            return TwitchEmote(id = "25", begin = start, end = start + 4)
        }
        val tags = listOf(tagged(text.indexOf("Kappa")), tagged(text.lastIndexOf("Kappa")))
        val result = incoming(text, twitch = tags)
        assertTrue(result.builder.toString().endsWith("😀 . слово . $url ."))
        assertEquals(listOf(listOf("w!", "p!", "h!"), listOf("+spin"), emptyList<String>()),
            result.images.map { it.effects })
        assertNotNull(result.images.first().overlayEmote)
        assertTrue(result.images.last().url1x!!.contains("/25/"))
        assertEquals(tagged(text.indexOf("Kappa")).begin, tags.first().begin)
        for (image in result.images) assertEquals(".", result.builder.substring(image.start, image.end))
        with(result.builder) {
            val link = getSpans(0, length, URLSpan::class.java).single()
            assertEquals(url, link.url)
            assertEquals(url, substring(getSpanStart(link), getSpanEnd(link)))
        }
    }

    @Test fun overlayAndUnknownTokensKeepCorrectRangesAndOrder() {
        val result = incoming("w! First Top s! ffzW +spin hello +flip Second ffzX +unknown")
        assertEquals(2, result.images.size)
        assertNotNull(result.images.first().overlayEmote)
        assertEquals(listOf("w!", "s!", "ffzW", "+spin"), result.images.first().effects)
        assertEquals(listOf("+flip", "ffzX"), result.images.last().effects)
        assertTrue(result.builder.toString().endsWith(". hello . +unknown"))
        for (image in result.images) assertEquals(".", result.builder.substring(image.start, image.end))
    }

    @Test fun overlayEffectEditsKeepOtherEmotesAndAllLayers() {
        val catalog = EmoteCatalog(items, emptyList())
        val text = "Second s!   First w! Top h!   Second ffzX"
        for (cursor in listOf(text.indexOf("First") + 2, text.indexOf("Top") + 1, text.indexOf("h!") + 2)) {
            val chain = Effect.target(text, cursor, { catalog[it]?.isOverlayEmote == true }) { catalog[it] != null }!!
            assertEquals(listOf("First", "Top"), chain.names)
            assertEquals(listOf("w!", "h!"), chain.active)
            assertEquals("Second s!   First Top h!   Second ffzX", text.replaceRange(chain.start, chain.end, chain.toggle("w!")))
            assertEquals("Second s!   First Top   Second ffzX", text.replaceRange(chain.start, chain.end, chain.toggle(null)))
        }
        val single = Effect.target(text, text.indexOf("Top") + 2) { catalog[it] != null }!!
        assertEquals(listOf("Top"), single.names)
        assertEquals(listOf("h!"), single.active)
    }

    @Test fun layersKeepTheirWidthsAndForwardAnimationFrames() {
        var redraws = 0
        val row = object : View(context) {
            override fun invalidate() { redraws++ }
        }
        val bottom = ColorDrawable(Color.BLUE).apply { setBounds(0, 0, 60, 30) }
        val top = ColorDrawable(Color.RED).apply { setBounds(0, 0, 20, 30) }
        val layers = EmoteLayers(arrayOf(bottom, top), row)
        assertEquals(Rect(0, 0, 60, 30), layers.bounds)
        assertEquals(Rect(20, 0, 40, 30), top.bounds)
        val before = redraws
        top.color = Color.GREEN
        assertTrue(redraws > before)
        val bitmap = Bitmap.createBitmap(60, 30, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        EffectPainter(listOf("h!"), false).draw(canvas, row, 60f, 30f) { layers.draw(canvas) }
        assertEquals(Color.BLUE, bitmap.getPixel(5, 15))
        assertEquals(Color.GREEN, bitmap.getPixel(30, 15))
        assertEquals(Color.BLUE, bitmap.getPixel(55, 15))
    }

    @Test fun actualMenuSharesTheStackWithEveryOptionAndReleasesItOnClose() {
        val ui = FragmentEmotesBinding.inflate(LayoutInflater.from(context))
        val adapter = EmotesAdapter(Fragment(), "Channel", "4", "0") {}
        val input = MultiAutoCompleteTextView(context)
        val catalog = EmoteCatalog(items, emptyList())
        input.setText("First Top")
        input.setSelection(input.length())
        val panel = EffectMenu(ui, adapter, input, { catalog }) {}
        ui.menuEffects.performClick()
        val preview = ui.effectPreview
        assertEquals(2, preview.childCount)
        val base = preview.getChildAt(0) as ImageView
        val upper = preview.getChildAt(1) as ImageView
        fun source(color: Int, w: Int) = Bitmap.createBitmap(w, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        base.setImageBitmap(source(Color.BLUE, 60))
        upper.setImageBitmap(source(Color.GREEN, 20))
        val spec = View.MeasureSpec.EXACTLY
        preview.measure(View.MeasureSpec.makeMeasureSpec(140, spec), View.MeasureSpec.makeMeasureSpec(80, spec))
        preview.layout(0, 0, 140, 80)
        choose(ui, "h!")
        assertSame(base, preview.getChildAt(0))
        assertEquals("First Top h!", input.text.toString())
        val bitmap = Bitmap.createBitmap(140, 80, Bitmap.Config.ARGB_8888)
        preview.draw(Canvas(bitmap))
        assertEquals(Color.GREEN, bitmap.getPixel(70, 40))
        assertEquals(Color.BLUE, bitmap.getPixel(30, 40))
        val options = ui.effectChoices.adapter as EffectOptions
        val row = options.onCreateViewHolder(ui.effectChoices, 0)
        options.onBindViewHolder(row, options.codes.indexOf("h!"))
        val sample = row.ui.sample
        sample.layout(0, 0, 140, 80)
        val other = Bitmap.createBitmap(140, 80, Bitmap.Config.ARGB_8888)
        sample.draw(Canvas(other))
        assertTrue(bitmap.sameAs(other))
        ui.effectReset.performClick()
        assertEquals("First Top", input.text.toString())
        panel.hide()
        assertEquals(0, preview.childCount)
        assertNull(base.drawable)
        assertNull(upper.drawable)
        panel.release()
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
        val input = MultiAutoCompleteTextView(context).also {
            android.widget.FrameLayout(context).addView(it)
        }
        val catalog = EmoteCatalog(items, emptyList())
        val panel = EffectMenu(ui, adapter, input, { catalog }) {}
        ui.menuEffects.performClick()
        assertEquals(34, ui.effectChoices.adapter!!.itemCount)
        assertEquals("", input.text.toString())
        input.setText("First w! s!  Second +spin")
        input.setSelection(0)
        input.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(android.view.View.GONE, ui.effectReset.visibility)
        input.setSelection(5)
        input.viewTreeObserver.dispatchOnPreDraw()
        assertEquals("First", ui.effectPreview.contentDescription)
        input.setSelection(input.length())
        input.viewTreeObserver.dispatchOnPreDraw()
        assertEquals("Second", ui.effectPreview.contentDescription)
        input.setSelection(5)
        input.viewTreeObserver.dispatchOnPreDraw()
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
