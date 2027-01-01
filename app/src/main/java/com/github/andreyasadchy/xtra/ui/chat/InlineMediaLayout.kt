package com.github.andreyasadchy.xtra.ui.chat

import android.text.SpannableStringBuilder
import android.text.style.ReplacementSpan

/** Format only the display copy. Async badge and emote updates still use the original offsets. */
internal class InlineMediaLayout(
    val source: SpannableStringBuilder,
    private val media: List<ReplacementSpan>,
) {
    fun format(): CharSequence {
        val result = SpannableStringBuilder(source)
        for (span in media) {
            val start = result.getSpanStart(span)
            if (start < 0) continue
            val end = result.getSpanEnd(span)
            // Keep each URLSpan intact and in its original position relative to captions.
            // Two adjacent previews share one line break, even with multiple spaces.
            var after = end
            while (after < result.length && result[after].isWhitespace()) after++
            if (after < result.length) result.replace(end, after, "\n")
            else if (after > end) result.delete(end, after)
            var before = start
            while (before > 0 && result[before - 1].isWhitespace()) before--
            if (before > 0) result.replace(before, start, "\n")
            else if (start > 0) result.delete(0, start)
        }
        return result
    }
}
