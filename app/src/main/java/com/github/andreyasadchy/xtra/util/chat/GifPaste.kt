package com.github.andreyasadchy.xtra.util.chat

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.MultiAutoCompleteTextView
import androidx.core.view.ViewCompat

// Some keyboards send a GIF attachment with a public link instead of plain text.
// Twitch chat accepts text. Never upload local content or send on the user's behalf.
internal fun MultiAutoCompleteTextView.installGifPaste() {
    ViewCompat.setOnReceiveContentListener(this, arrayOf("image/gif", "text/plain", "text/uri-list")) { _, content ->
        val clip = content.clip
        if (clip.itemCount != 1) return@setOnReceiveContentListener content
        val item = clip.getItemAt(0)
        val plain = item.text?.toString()?.trim().orEmpty()
        val candidates = if (plain.isNotEmpty()) sequenceOf(plain) else {
            sequenceOf(item.uri?.toString(), content.linkUri?.toString()).filterNotNull()
        }
        val link = candidates.firstNotNullOfOrNull(PreviewLink::giphyPaste)
            ?: return@setOnReceiveContentListener content
        val start = minOf(selectionStart, selectionEnd).takeIf { it >= 0 } ?: length()
        val end = maxOf(selectionStart, selectionEnd).takeIf { it >= 0 } ?: length()
        val prefix = if (start > 0 && !text[start - 1].isWhitespace()) " " else ""
        val suffix = if (end < length() && !text[end].isWhitespace()) " " else ""
        text.replace(start, end, prefix + link + suffix)
        setSelection((start + prefix.length + link.length + suffix.length).coerceAtMost(length()))
        null
    }
}

// Route soft-keyboard actions and hardware Enter through the current button (including replies).
internal fun MultiAutoCompleteTextView.installChatSend(button: View) {
    fun submit(): Boolean {
        if (button.isEnabled && text.isNotBlank()) button.performClick()
        return true
    }
    setOnEditorActionListener { _, action, _ ->
        action == EditorInfo.IME_ACTION_SEND && submit()
    }
    setOnKeyListener { _, key, event ->
        key == KeyEvent.KEYCODE_ENTER && (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 || submit())
    }
}
