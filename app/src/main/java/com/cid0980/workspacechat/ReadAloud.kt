package com.cid0980.workspacechat

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * Reads a reply with the phone's own voice. Nothing leaves the phone for it, and no key or account is needed.
 *
 * What it says is meant for the ear, not for the page: a list becomes one sentence, the marks of writing
 * are left behind, and an address is said by its name only, so it sounds like someone talking rather
 * than someone reading a page out loud.
 */
internal class ReadAloud(private val context: Context, private val failed: () -> Unit) {
    /** The voice carried inside the app, used whenever the build has one. */
    private val own by lazy { OnDeviceSpeech(context) }
    private var voice: TextToSpeech? = null
    private var ready = false
    private var waiting: String? = null
    /** The words being spoken now, so a call can tell its own voice from the user's. */
    var spoken = ""
        private set
    /** The phone finished speaking: a call listens again. */
    var done: (() -> Unit)? = null

    init { runCatching { own.warm() } }

    /** Loads the voice before it is needed, so a reply is spoken at once instead of a few seconds later. */
    fun warm() { runCatching { own.warm() } }

    val speaking get() = own.speaking || waiting != null || voice?.isSpeaking == true

    fun read(text: String) {
        val words = words(text)
        if (words.isEmpty()) return
        // The app's own voice speaks first: no engine of the phone's is asked for anything.
        if (own.available()) { spoken = words; own.speak(words); return }
        if (ready) { speak(words); return }
        waiting = words
        if (voice == null) voice = TextToSpeech(context.applicationContext) { result ->
            ready = result == TextToSpeech.SUCCESS
            val engine = voice
            val next = waiting
            waiting = null
            if (!ready || engine == null) { engine?.shutdown(); voice = null; failed() }
            else { settle(engine); if (next != null) speak(next) }
        }.also { engine ->
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { spoken = ""; context.mainExecutor.execute { done?.invoke() } }
                @Deprecated("Kept for older Android") override fun onError(utteranceId: String?) { spoken = "" }
                override fun onError(utteranceId: String?, errorCode: Int) { spoken = "" }
            })
        }
    }

    /** The voice chosen in Settings, Voice: the phone's own, by name, or the best one it offers. */
    private fun settle(engine: TextToSpeech) {
        runCatching {
            val language = Locale.getDefault()
            engine.setLanguage(language)
            val wanted = VoiceChoice.chosen(context)
            val offered = engine.voices.orEmpty()
            val pick = offered.firstOrNull { it.name == wanted } ?: VoiceChoice.best(offered, language)
            if (pick != null) engine.voice = pick
            engine.setSpeechRate(1.0f)
            engine.setPitch(1.0f)
        }
    }

    private fun speak(words: String) {
        spoken = words
        val engine = voice
        if (engine == null || engine.speak(words, TextToSpeech.QUEUE_FLUSH, null, "reply") != TextToSpeech.SUCCESS) {
            spoken = ""
            failed()
        }
    }

    /** Picks up a voice chosen in Settings while this engine is already running. */
    fun refreshVoice() { val engine = voice; if (ready && engine != null) settle(engine) }

    fun stop() { own.stop(); waiting = null; spoken = ""; voice?.stop() }

    fun close() { own.close(); waiting = null; spoken = ""; voice?.shutdown(); voice = null; ready = false }

    companion object {
        /** What is worth hearing: the words without their marks, no code, and an address by its name only. */
        fun words(text: String): String {
            val said = StringBuilder()
            val listed = ArrayList<String>()
            fun flush() {
                if (listed.isEmpty()) return
                // A list is one sentence: "First, second and third."
                val together = when (listed.size) {
                    1 -> listed[0]
                    2 -> "${listed[0]} and ${listed[1]}"
                    else -> listed.dropLast(1).joinToString(", ") + ", and " + listed.last()
                }
                if (said.isNotEmpty()) said.append(' ')
                said.append(together.trimEnd('.', ','))
                said.append('.')
                listed.clear()
            }
            for (block in RichText.parse(text)) {
                val line = when (block) {
                    is RichText.Paragraph -> block.spans.joinToString("") { it.text }
                    is RichText.Item -> block.spans.joinToString("") { it.text }
                    else -> null // code is shown, not read out
                } ?: continue
                val clean = spoken(line)
                if (clean.isEmpty()) continue
                // Each item loses its full stop, since the list becomes one sentence.
                if (block is RichText.Item) { listed.add(clean.trimEnd('.', ',')); continue }
                flush()
                if (said.isNotEmpty()) said.append(' ')
                said.append(clean)
            }
            flush()
            return said.toString().trim()
        }

        /** One line as someone would say it. */
        fun spoken(line: String): String {
            var said = line.trim()
            said = said.replace(Regex("https?://(?:www\\.)?([^/\\s]+)\\S*"), "$1")
            said = said.replace(Regex("[`*_#>]+"), "")
            said = said.replace("·", ",")
            said = said.replace(Regex("[—–]"), ",")
            said = said.replace(Regex("\\s*(->|=>|→)\\s*"), " to ")
            said = said.replace("&", " and ")
            said = said.replace("%", " percent")
            said = said.replace(Regex("(^|\\s)-\\s+"), "$1")
            said = said.replace(Regex("\\s+"), " ")
            said = said.replace(Regex(",(\\s*,)+"), ",")
            said = said.replace(Regex("\\s+([.,!?;:])"), "$1")
            said = said.replace(Regex("^[\\s.,;:]+"), "")
            said = said.trim()
            if (said.isEmpty()) return ""
            if (said.last() !in ".!?") said += "."
            return said
        }

        /**
         * True when [heard] is only this app's own voice reaching the microphone, so a call does not
         * answer itself. It errs towards "the user said it": a wrong guess only cuts the reading short.
         */
        fun echoes(heardWords: String, speakingWords: String): Boolean {
            fun words(text: String) = text.lowercase(Locale.getDefault()).split(Regex("[^\\p{L}\\p{N}']+")).filter { it.length > 2 }
            val spoke = words(speakingWords).toSet()
            val heard = words(heardWords)
            if (spoke.isEmpty() || heard.isEmpty()) return false
            // A small speech model mishears an echo badly, so a fifth of the words being the ones that
            // were just spoken is enough to call it the app's own voice rather than the user's.
            val known = heard.count { it in spoke }
            return known.toFloat() / heard.size >= .5f
        }
    }
}

/**
 * The voices the phone offers, and the one the user picked. A voice is chosen by name and kept on the phone.
 */
internal object VoiceChoice {
    const val KEY = "voice_tts"

    fun chosen(context: Context): String? =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(KEY, null)

    fun save(context: Context, name: String?) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().apply {
            if (name == null) remove(KEY) else putString(KEY, name)
        }.apply()
    }

    /** The best of what the phone has for this language: the finest one that needs no data. */
    fun best(offered: Collection<Voice>, language: Locale = Locale.getDefault()): Voice? =
        offered.filter { it.locale.language == language.language && !it.isNetworkConnectionRequired }
            .maxByOrNull { it.quality }
            ?: offered.filter { it.locale.language == language.language }.maxByOrNull { it.quality }
            ?: offered.maxByOrNull { it.quality }

    /** A short, honest name for a row in Settings: what it sounds like, not its technical name. */
    fun label(voice: Voice, index: Int): String {
        val quality = when (voice.quality) {
            Voice.QUALITY_VERY_HIGH -> "finest"
            Voice.QUALITY_HIGH -> "clear"
            Voice.QUALITY_NORMAL -> "plain"
            else -> "simple"
        }
        val name = voice.name.lowercase(Locale.US)
        val who = when {
            name.contains("female") || name.contains("woman") -> "a woman's voice"
            name.contains("male") || name.contains("man") -> "a man's voice"
            else -> "a voice"
        }
        val offline = if (voice.isNetworkConnectionRequired) ", needs data" else ""
        return "${index + 1}. $who, $quality$offline"
    }

    /** Every voice this phone can speak with, for the page in Settings. */
    fun list(context: Context, ready: (List<Voice>) -> Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context.applicationContext) { status ->
            val found = if (status == TextToSpeech.SUCCESS) {
                val language = Locale.getDefault()
                engine?.voices.orEmpty()
                    .filter { it.locale.language == language.language }
                    .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }, { it.name }))
            } else emptyList()
            ready(found)
            engine?.shutdown()
        }
    }
}
