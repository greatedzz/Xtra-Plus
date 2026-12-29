package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.github.andreyasadchy.xtra.model.chat.ChatMessage
import com.github.andreyasadchy.xtra.util.tokenPrefs

internal object ChatActions {
    fun repeatable(text: String?): String? {
        val content = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (content.first() in "/.!" || content.any { it.isISOControl() }) return null
        return content
    }

    private val mention = Regex("""(?<![\p{L}\p{N}_@/])@([a-zA-Z0-9_]{1,25})(?![\p{L}\p{N}_])""")
    fun addressedTo(message: ChatMessage, login: String, id: String?): Boolean {
        if (message.type != ChatMessage.USER_MESSAGE || login.isBlank() ||
            message.userLogin.equals(login, true) || id != null && message.userId == id) return false
        if (message.reply?.userLogin.equals(login, true) || message.replyParent?.userLogin.equals(login, true) ||
            id != null && message.replyParent?.userId == id) return true
        return mention.findAll(message.message.orEmpty()).any { it.groupValues[1].equals(login, true) }
    }
}

/** Local notification only. A document grant is not exported in settings backups. */
internal class MentionSound(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var last = -COOLDOWN
    private val release = Runnable { stop() }

    fun play() {
        val value = context.tokenPrefs().getString(KEY, null) ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - last < COOLDOWN) return
        last = now
        stop()
        try {
            val sound = MediaPlayer()
            player = sound
            sound.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            sound.setOnPreparedListener {
                if (player === it) {
                    it.start()
                    handler.postDelayed(release, 3000L)
                }
            }
            sound.setOnCompletionListener { if (player === it) stop() }
            sound.setOnErrorListener { failed, _, _ ->
                if (failed === player) stop()
                true
            }
            sound.setDataSource(context, Uri.parse(value))
            sound.prepareAsync()
            handler.postDelayed(release, 8000L)
        } catch (_: Exception) {
            stop()
        }
    }

    fun stop() {
        handler.removeCallbacks(release)
        player?.release()
        player = null
    }

    companion object {
        const val KEY = "chat_mention_sound"
        const val COOLDOWN = 5000L
    }
}
