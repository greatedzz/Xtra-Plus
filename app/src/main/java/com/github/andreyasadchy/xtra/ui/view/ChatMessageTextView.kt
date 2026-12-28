package com.github.andreyasadchy.xtra.ui.view

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.textview.MaterialTextView

/** A match-parent chat row knows its new width before TextView measures its spans. */
class ChatMessageTextView(context: Context, attrs: AttributeSet?) : MaterialTextView(context, attrs) {
    internal var messageWidth = 0
        private set

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        messageWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) 0 else {
            (MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(1)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
