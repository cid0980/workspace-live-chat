package com.cid0980.workspacechat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.Executors

/**
 * The app's own voice: a neural voice carried inside the app, spoken here and never by the phone's engine.
 *
 * No key, no account and no bill, and nothing leaves the phone. The words are made on the phone by
 * sherpa-onnx (Apache-2.0) with the VITS voice it was built with; the sound is played straight from
 * memory, and a word from the user stops it where it is.
 */
internal class OnDeviceSpeech(private val context: Context) {
    private var engine: OfflineTts? = null
    private var track: AudioTrack? = null
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var stopped = true
    @Volatile private var speakingNow = false

    val speaking get() = speakingNow

    /** True when this build carries a voice of its own. */
    fun available(): Boolean = available(context)

    /**
     * Loads the voice now, on its own thread, so the first words of a reply are not held up by it.
     * Opening a voice this size takes a few seconds; doing it while the user is still reading is free.
     */
    fun warm() {
        if (!available()) return
        worker.execute { if (engine == null) runCatching { open() }.onSuccess { engine = it } }
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        stop()
        stopped = false
        worker.execute {
            val voice = engine ?: runCatching { open() }.getOrElse { return@execute }.also { engine = it }
            val player = runCatching { player(voice) }.getOrElse { return@execute }
            track = player
            speakingNow = true
            runCatching {
                player.play()
                voice.generateWithCallback(text, 0, 1.0f) { samples ->
                    if (stopped) 0 else {
                        player.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                        1
                    }
                }
            }
            runCatching { player.stop(); player.release() }
            track = null
            speakingNow = false
        }
    }

    fun stop() {
        stopped = true
        speakingNow = false
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    fun close() {
        stop()
        worker.shutdownNow()
        runCatching { engine?.release() }
        engine = null
    }

    private fun open(): OfflineTts {
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = "$FOLDER/model.onnx",
                    tokens = "$FOLDER/tokens.txt",
                    // The words are read through this list: it is what makes ordinary English sound right.
                    lexicon = "$FOLDER/lexicon-en-us.txt",
                ),
                numThreads = 2,
                debug = false,
            ),
        )
        return OfflineTts(assetManager = context.assets, config = config)
    }

    private fun player(voice: OfflineTts): AudioTrack {
        val rate = voice.sampleRate()
        val bytes = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val attributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setSampleRate(rate)
            .build()
        return AudioTrack(attributes, format, maxOf(bytes, rate / 2 * 4), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
    }

    companion object {
        /** Where the voice sits inside the app. */
        private const val FOLDER = "tts"

        /** The build carries the voice in its assets; a build without it falls back to the phone's own. */
        fun available(context: Context): Boolean = runCatching {
            context.assets.list(FOLDER).orEmpty().any { it.endsWith(".onnx") }
        }.getOrDefault(false)

        /** What the voice is called, for Settings. */
        fun name(context: Context): String = "Amy, the voice in the app"
    }
}
