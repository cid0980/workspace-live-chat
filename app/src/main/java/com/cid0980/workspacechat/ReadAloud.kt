package com.cid0980.workspacechat

import android.content.Context
import android.speech.tts.TextToSpeech

/** Reads a reply with the phone's own voice. Nothing leaves the phone for it. */
internal class ReadAloud(private val context: Context, private val failed: () -> Unit) {
    private var voice: TextToSpeech? = null
    private var ready = false
    private var waiting: String? = null

    val speaking get() = waiting != null || voice?.isSpeaking == true

    fun read(text: String) {
        val words = words(text)
        if (words.isEmpty()) return
        if (ready) { speak(words); return }
        waiting = words
        if (voice == null) voice = TextToSpeech(context.applicationContext) { result ->
            ready = result == TextToSpeech.SUCCESS
            val next = waiting
            waiting = null
            if (!ready) { voice?.shutdown(); voice = null; failed() } else if (next != null) speak(next)
        }
    }

    private fun speak(words: String) {
        if (voice?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "reply") != TextToSpeech.SUCCESS) failed()
    }

    fun stop() { waiting = null; voice?.stop() }

    fun close() { waiting = null; voice?.shutdown(); voice = null; ready = false }

    companion object {
        /** What is worth hearing: the words without their marks, no code, and an address by its name only. */
        fun words(text: String): String = RichText.parse(text).filter { it !is RichText.Code }.joinToString("\n") { block ->
            when (block) {
                is RichText.Paragraph -> block.spans.joinToString("") { it.text }
                is RichText.Item -> block.spans.joinToString("") { it.text }
                else -> ""
            }
        }.replace(Regex("https?://(?:www\\.)?([^/\\s]+)\\S*"), "$1").trim()
    }
}
