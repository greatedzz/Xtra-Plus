package com.github.andreyasadchy.xtra.util.chat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal enum class Effect(vararg val tokens: String) {
    WIDE("w!", "+wide"), DOUBLE("ffzW"), MIRROR("h!", "ffzX", "+flip"), INVERT("v!", "ffzY", "+flipv"),
    TIGHT("z!"), CURSED("c!", "ffzCursed", "+cursed"), LEFT("l!"), RIGHT("r!"), PARTY("p!"),
    SHAKE("s!", "+shake"), SPIN("ffzSpin", "+spin"), RAINBOW("ffzRainbow", "+rainbow"),
    HYPER("ffzHyper", "+hyper"), JAM("ffzJam", "+jam"), BOUNCE("ffzBounce", "+bounce"),
    SLIDE("ffzSlide", "+slide"), ARRIVE("ffzArrive", "+arrive"), LEAVE("ffzLeave", "+leave");

    companion object {
        val codes = entries.flatMap { effect -> effect.tokens.map { it to effect } }.toMap()
        private val token = Regex("\\S+")

        /** Only edit the chain at the caret. Preserve whitespace and all other message ranges. */
        fun target(
            message: String,
            cursor: Int,
            overlay: (String) -> Boolean = { false },
            available: (String) -> Boolean,
        ): Chain? {
            val words = token.findAll(message).toList()
            var index = words.indexOfLast { it.range.first < cursor }
            while (index >= 0 && words[index].value in codes) index--
            if (index < 0 || !available(words[index].value)) return null

            // Zero-width emotes and effect codes share the preceding base. A
            // different regular emote or an ordinary word starts a new group.
            while (index > 0 && overlay(words[index].value)) {
                var previous = index - 1
                while (previous >= 0 && words[previous].value in codes) previous--
                if (previous < 0 || !available(words[previous].value)) break
                index = previous
            }
            var first = index
            while (first > 0 && words[first - 1].value in codes) first--
            if (first > 0 && available(words[first - 1].value)) first = index
            var end = index + 1
            while (end < words.size && (words[end].value in codes || overlay(words[end].value))) end++
            val group = words.subList(first, end).map { it.value }
            val (active, names) = group.partition { it in codes }
            if (names.isEmpty()) return null
            val rewrite = first < index || names.size > 1
            val start = if (rewrite) words[first].range.first else words[index].range.last + 1
            return Chain(names.first(), start, words[end - 1].range.last + 1, active, rewrite, names)
        }

        /** Scan ahead without editing the message. The caller must confirm a real target
         * before consuming anything, since BTTV and FFZ also publish these names as images. */
        fun incomingPrefix(words: List<String>, start: Int): Prefix? {
            var next = start
            var length = 0
            val active = mutableListOf<String>()
            while (next < words.size) {
                val word = words[next]
                if (word.isNotEmpty()) {
                    if (word !in codes) return if (active.isEmpty()) null else Prefix(next, length, active)
                    if (active.size == codes.size) break
                    active.add(word)
                }
                length += word.length + 1
                next++
            }
            return null
        }

        // Only move standalone prefix codes next to a known emote. Suffixes belong
        // to the preceding emote, even when another emote immediately follows.
        fun outgoing(text: String, catalog: EmoteCatalog): String {
            if (text.startsWith("/") || text.startsWith(".") ||
                ('!' !in text && '+' !in text && "ffz" !in text)) return text
            val words = token.findAll(text).toList()
            var index = 0
            val result = StringBuilder(text)
            while (index < words.size) {
                if (words[index].value !in codes) {
                    index++
                    continue
                }
                val start = index
                while (index < words.size && words[index].value in codes) index++
                if (index == words.size || (start > 0 && catalog[words[start - 1].value] != null)) continue
                val emote = words[index]
                if (catalog[emote.value] == null) continue
                val from = words[start].range.first
                val split = words[index - 1].range.last + 1
                val separator = text.substring(split, emote.range.first)
                result.replace(from, emote.range.last + 1, emote.value + separator + text.substring(from, split))
            }
            return result.toString()
        }

        fun pending(message: String, cursor: Int): Chain {
            val words = token.findAll(message).takeWhile { it.range.first < cursor }.toList()
            val active = words.takeLastWhile { it.value in codes }
            if (active.isEmpty()) {
                val at = maxOf(cursor, words.lastOrNull()?.range?.last?.plus(1) ?: 0)
                return Chain("", at, at, emptyList())
            }
            return Chain("", active.first().range.first, active.last().range.last + 1, active.map { it.value })
        }
    }

    class Prefix(val target: Int, val length: Int, val effects: List<String>)

    class Chain(
        val name: String,
        val start: Int,
        val end: Int,
        val active: List<String>,
        private val includesName: Boolean = false,
        val names: List<String> = emptyList(),
    ) {
        fun toggle(code: String?): String {
            require(code == null || code in codes)
            val next = active.toMutableList()
            if (code == null) next.clear() else if (!next.remove(code)) next.add(code)
            val suffix = if (next.isEmpty()) "" else next.joinToString(" ", if (name.isEmpty()) "" else " ")
            return if (includesName) names.joinToString(" ") + suffix else suffix
        }
    }
}

/** Draw the original drawable (including its 7TV layers) once with ordered transforms.
 * Frame requests originate in draw only, so hidden/recycled rows have no ticking job. */
internal class EffectPainter(codes: List<String>, private val animate: Boolean) {
    private val effects = codes.mapNotNull(Effect.codes::get)
    private val moving = animate && effects.any { it.ordinal >= Effect.PARTY.ordinal }
    private val matrix = Matrix()
    private val paint = Paint()
    private val stretch = effects.fold(1f) { size, effect ->
        when (effect) {
            Effect.WIDE -> size * 1.45f
            Effect.DOUBLE -> size * 2f
            else -> size
        }.coerceAtMost(2.5f)
    }
    val space = stretch * if (Effect.TIGHT in effects) 0.75f else 1f

    fun draw(canvas: Canvas, view: View, w: Float, h: Float, render: () -> Unit) {
        val time = if (moving) SystemClock.uptimeMillis() else 0L
        fun phase(period: Int) = (time % period).toFloat() / period
        fun wave(period: Int) = sin(phase(period) * 2f * PI.toFloat())
        var tint = -1
        var width = 1f
        matrix.reset()
        for (effect in effects) {
            when (effect) {
                Effect.WIDE, Effect.DOUBLE -> {
                    val next = (width * if (effect == Effect.DOUBLE) 2f else 1.45f).coerceAtMost(2.5f)
                    matrix.postScale(next / width, 1f)
                    width = next
                }
                Effect.MIRROR -> matrix.postScale(-1f, 1f)
                Effect.INVERT -> matrix.postScale(1f, -1f)
                Effect.TIGHT -> Unit
                Effect.CURSED -> {
                    matrix.postSkew(0.38f, 0f)
                    matrix.postScale(1f, 0.65f)
                }
                Effect.LEFT -> matrix.postRotate(-90f)
                Effect.RIGHT -> matrix.postRotate(90f)
                Effect.PARTY -> {
                    matrix.postRotate(15f * wave(480))
                    tint = (phase(800) * palette.size).toInt()
                }
                Effect.SHAKE -> matrix.postTranslate(w * .08f * wave(130), h * .09f * wave(97))
                Effect.SPIN -> matrix.postRotate(360f * phase(1400))
                Effect.RAINBOW -> tint = (phase(1800) * palette.size).toInt()
                Effect.HYPER -> (1f + .18f * wave(180)).let { matrix.postScale(it, it) }
                Effect.JAM -> matrix.postRotate(17f * wave(720), 0f, h * .5f)
                Effect.BOUNCE -> matrix.postTranslate(0f, -h * .23f * abs(wave(760)))
                Effect.SLIDE -> matrix.postTranslate(w * .28f * wave(1100), 0f)
                Effect.ARRIVE -> if (moving) matrix.postTranslate(-w * (1f - 2f * phase(1800)).coerceAtLeast(0f), 0f)
                Effect.LEAVE -> if (moving) matrix.postTranslate(w * (2f * phase(1800) - 1f).coerceAtLeast(0f), 0f)
            }
        }
        val save = canvas.save()
        canvas.translate(w / 2f, h / 2f)
        canvas.concat(matrix)
        canvas.translate(-w / 2f, -h / 2f)
        if (tint >= 0) {
            paint.colorFilter = palette[tint]
            canvas.saveLayer(0f, 0f, w, h, paint)
        }
        render()
        canvas.restoreToCount(save)
        if (moving && view.isShown && view.windowVisibility == View.VISIBLE) view.postInvalidateDelayed(33L)
    }

    private companion object {
        val palette by lazy {
            Array(48) { i ->
                PorterDuffColorFilter(Color.HSVToColor(150, floatArrayOf(i * 7.5f, .9f, 1f)), PorterDuff.Mode.SRC_ATOP)
            }
        }
    }
}
