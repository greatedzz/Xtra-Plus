package com.github.andreyasadchy.xtra.ui.view

import android.content.Context
import android.graphics.text.LineBreaker
import android.util.AttributeSet
import com.google.android.material.textview.MaterialTextView
import com.github.andreyasadchy.xtra.ui.chat.InlineMediaLayout

/** A match-parent chat row knows its new width before TextView measures its spans. */
class ChatMessageTextView(context: Context, attrs: AttributeSet?) : MaterialTextView(context, attrs) {
    internal var messageWidth = 0
        private set

    private val defaultBreakStrategy = breakStrategy
    internal var inlineMedia: InlineMediaLayout? = null
        set(value) {
            if (field === value) return
            field = value
            // Do not balance the caption by moving a fitting preview to a later line.
            breakStrategy = when {
                value != null -> LineBreaker.BREAK_STRATEGY_SIMPLE
                defaultBreakStrategy == LineBreaker.BREAK_STRATEGY_BALANCED -> LineBreaker.BREAK_STRATEGY_BALANCED
                defaultBreakStrategy == LineBreaker.BREAK_STRATEGY_HIGH_QUALITY -> LineBreaker.BREAK_STRATEGY_HIGH_QUALITY
                else -> LineBreaker.BREAK_STRATEGY_SIMPLE
            }
        }
    private var formattedWidth = 0
    private var formattedTextSize = 0f

    override fun setText(text: CharSequence?, type: BufferType?) {
        val media = inlineMedia
        if (media != null && text === media.source) {
            formattedWidth = messageWidth
            formattedTextSize = textSize
            super.setText(media.format(messageWidth, paint), type)
        } else {
            super.setText(text, type)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        messageWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) 0 else {
            (MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(1)
        }
        val media = inlineMedia
        if (media != null && (formattedWidth != messageWidth || formattedTextSize != textSize)) {
            setText(media.source, BufferType.SPANNABLE)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
