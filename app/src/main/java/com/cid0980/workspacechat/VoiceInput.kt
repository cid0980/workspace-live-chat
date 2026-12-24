package com.cid0980.workspacechat

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * The user's own voice, turned into the words of a message by the speech service the phone already has.
 *
 * Nothing here needs a key or an account, and nothing is billed: the words come from Android.
 * The app listens and the app speaks, never a model, so every model that connects to Blossom Bridge
 * gets talking the same way, and an agent only ever receives ordinary text.
 *
 * The audio is not kept: it goes to the phone's speech service while the microphone is on and no further.
 */
internal class VoiceInput(
    private val context: Context,
    /** Words heard so far, and whether the phone has finished with them. */
    private val heard: (String, Boolean) -> Unit,
    /** Listening with no problem, or stopped with the reason to tell the user. */
    private val changed: (Boolean, String?) -> Unit,
) {
    private var speech: SpeechRecognizer? = null
    private var listeningNow = false
    private var closed = false
    private var offlineOnly = false

    val isListening get() = listeningNow

    /**
     * Starts listening. With [offlineOnly] the words stay on the phone; without it the phone's speech
     * service may help with them, which is noticeably better at names and unusual words.
     */
    fun start(offlineOnly: Boolean) {
        if (closed || listeningNow) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            changed(false, NO_SPEECH_SERVICE)
            return
        }
        this.offlineOnly = offlineOnly
        val engine = speech ?: runCatching { SpeechRecognizer.createSpeechRecognizer(context) }
            .getOrElse { changed(false, NO_SPEECH_SERVICE); return }
            .also { it.setRecognitionListener(listener); speech = it }
        listeningNow = true
        runCatching { engine.startListening(intent()) }.onFailure {
            listeningNow = false
            changed(false, "The phone's speech service did not start. Try again.")
        }
    }

    /** Stops the microphone and keeps what was said: the words so far are still worth having. */
    fun stop() {
        if (!listeningNow) return
        runCatching { speech?.stopListening() }
    }

    /** Stops at once and throws away what was said; for leaving the chat or the app. */
    fun cancel() {
        if (speech == null) { listeningNow = false; return }
        listeningNow = false
        runCatching { speech?.cancel() }
    }

    fun close() {
        closed = true
        listeningNow = false
        runCatching { speech?.destroy() }
        speech = null
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offlineOnly)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        // A spoken message is often a few short sentences: a pause finishes one and listening goes on.
        // A pause in the middle of a thought must not end the words; the switch in Settings decides how patient.
        val quiet = if (context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean(ChatUi.KEY_VOICE_BREATH, false)) 3000L else 1800L
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, quiet)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, quiet)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
    }

    private fun words(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { changed(true, null) }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onPartialResults(partialResults: Bundle?) {
            // Shown while the user speaks, so a wrong word is seen at once rather than after the whole message.
            val said = words(partialResults)
            if (said.isNotEmpty()) heard(said, false)
        }

        override fun onResults(results: Bundle?) {
            listeningNow = false
            val said = words(results)
            if (said.isEmpty()) changed(false, NOTHING_HEARD) else { heard(said, true); changed(false, null) }
        }

        override fun onError(error: Int) {
            listeningNow = false
            changed(false, why(error))
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    companion object {
        const val NO_SPEECH_SERVICE =
            "This phone has no speech service, so the microphone cannot write words. Look for speech recognition in its settings."
        const val NOTHING_HEARD = "I heard no words. Tap the microphone and try again."
        const val NO_MATCH = "I could not make out the words. Try again, a little closer to the phone."

        /** A plain reason the user can act on, never a code. */
        fun why(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "The phone could not hear through the microphone."
            SpeechRecognizer.ERROR_CLIENT -> "Listening stopped."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The microphone is not allowed for this app. Android's Settings can allow it."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "The speech service could not be reached. Switch on Words from the phone alone in Settings, Voice, and try again."
            SpeechRecognizer.ERROR_NO_MATCH -> NO_MATCH
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech service was busy. Try once more."
            SpeechRecognizer.ERROR_SERVER ->
                "The speech service refused the words. Switch on Words from the phone alone in Settings, Voice, and try again."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NOTHING_HEARD
            else -> NOTHING_HEARD
        }
    }
}
