package com.github.andreyasadchy.xtra.ui.chat

import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.TextUtils
import com.github.andreyasadchy.xtra.ui.view.NamePaintImageSpan
import com.github.andreyasadchy.xtra.ui.view.NamePaintSpan
import com.github.andreyasadchy.xtra.util.chat.ChatImageSize
import kotlin.math.ceil

/** Display-only layout. Keep the builder used for emote offsets and asynchronous badge updates intact. */
internal class InlineMediaLayout(
    val source: SpannableStringBuilder,
    private val media: List<InlinePreview>,
    private val preset: ChatImageSize
) {
    interface InlinePreview {
        var inlineWidth: Int?
    }

    /** Marker for the name and separator, independent of timestamps, badges, and action messages. */
    object Author

    fun format(width: Int, paint: TextPaint): CharSequence {
        if (width <= 0) return source
        val first = source.getSpanStart(media.first())
        if (first < 0) return source
        val authorEnd = source.getSpanEnd(Author).takeIf { it in 0..first }
            ?: source.indexOf(": ").takeIf { it in 0 until first }?.plus(2) ?: first
        val lineStart = source.lastIndexOf('\n', authorEnd - 1) + 1
        val authorStart = source.getSpanStart(Author).takeIf { it in lineStart..authorEnd } ?: lineStart
        val separator = if (authorEnd >= 2 && source.substring(authorEnd - 2, authorEnd) == ": ") ": " else " "
        val nameEnd = (authorEnd - separator.length).coerceAtLeast(authorStart)
        val name = SpannableStringBuilder(source, authorStart, nameEnd)
        val metadata = source.subSequence(lineStart, authorStart)
        // Leave at least a third of a tight row for media. Preserve the separator when shortening names.
        val maxHeader = width * 2f / 3f
        val separatorWidth = paint.measureText(separator)
        val metadataWidth = Layout.getDesiredWidth(metadata, paint)
        val showMetadata = metadataWidth + separatorWidth + paint.measureText("M…") <= maxHeader
        val nameLimit = (maxHeader - separatorWidth - (if (showMetadata) metadataWidth else 0f)).coerceAtLeast(0f)
        if (Layout.getDesiredWidth(name, paint) > nameLimit) {
            // Painted names are atomic spans. Fall back to the ordinary coloured name for ellipsis.
            name.getSpans(0, name.length, NamePaintSpan::class.java).forEach(name::removeSpan)
            name.getSpans(0, name.length, NamePaintImageSpan::class.java).forEach(name::removeSpan)
        }
        val header = SpannableStringBuilder()
        if (showMetadata) header.append(metadata)
        header.append(TextUtils.ellipsize(name, paint, nameLimit, TextUtils.TruncateAt.END))
        header.append(separator)

        // Reserve the trailing word space and room for fractional glyph rounding.
        // Otherwise Android may break before the first image even if the sum just fits.
        val inset = paint.measureText(" ") + paint.density
        val available = width - ceil(Layout.getDesiredWidth(header, paint) + inset).toInt()
        val share = (available / media.size).coerceAtLeast(1)
        val mediaWidth = minOf(share, preset.maxWidthPx(width))
        val result = SpannableStringBuilder(source, 0, lineStart)
        if (!showMetadata && metadata.isNotEmpty()) result.append(metadata.trimEnd()).append('\n')
        result.append(header)
        val caption = SpannableStringBuilder(source, authorEnd, source.length)
        for (span in media) {
            span.inlineWidth = mediaWidth
            result.append(source, source.getSpanStart(span), source.getSpanEnd(span))
        }
        // Every image keeps its own URLSpan. Only the surrounding text may flow onto later lines.
        for (span in media.asReversed()) {
            val start = source.getSpanStart(span) - authorEnd
            val end = source.getSpanEnd(span) - authorEnd
            val trim = start > 0 && caption[start - 1] == ' ' && caption.getOrNull(end) == ' '
            caption.delete(start, if (trim) end + 1 else end)
        }
        if (caption.isNotBlank()) result.append(' ').append(caption.trim())
        return result
    }
}
