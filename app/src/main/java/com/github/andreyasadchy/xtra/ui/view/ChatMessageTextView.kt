package com.github.andreyasadchy.xtra.ui.view

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.textview.MaterialTextView
import com.github.andreyasadchy.xtra.ui.chat.InlineMediaLayout

/** A match-parent chat row knows its new width before TextView measures its spans. */
class ChatMessageTextView(context: Context, attrs: AttributeSet?) : MaterialTextView(context, attrs) {
    internal var messageWidth = 0
        private set

    internal var inlineMedia: InlineMediaLayout? = null
    private var formattedWidth = 0
    private var formattedTextSize = 0f

    override fun setText(text: CharSequence?, type: BufferType?) {
        val media = inlineMedia
        if (media != null && text === media.source) {
            formattedWidth = messageWidth
            formattedTextSize = textSize
            super.setText(media.format(), type)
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
