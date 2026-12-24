package com.cid0980.workspacechat

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException

/**
 * Hearing on the phone itself, for a call.
 *
 * The microphone is opened once and stays open until the call ends, and the app decides where a
 * sentence begins and ends. That is what makes a call feel like a call: nothing chimes, nothing
 * switches the microphone on and off between phrases, and nothing is sent anywhere.
 *
 * The words come from a small speech model carried inside the app (Vosk, Apache-2.0), unpacked once
 * into the app's own storage. The app hears and speaks; an agent only ever receives ordinary text.
 */
internal class OnDeviceVoice(
    private val context: Context,
    /** Words as they are being said, and whether the phone has finished a sentence. */
    private val heard: (String, Boolean) -> Unit,
    /** Listening truly began, or it stopped with a reason worth saying in words. */
    private val changed: (Boolean, String?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var recorder: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    /** Set when the user has said something and the words of one sentence are wanted in full. */
    @Volatile private var lastPartialMs = 0L

    val isListening get() = running

    /** Starts listening with the microphone opened once; it stays open until [stop] or [close]. */
    fun start() {
        if (running) return
        val prepared = model ?: runCatching { openModel() }.getOrElse {
            changed(false, it.message ?: "The phone's own speech could not be started.")
            return
        }
        model = prepared
        val engine = runCatching {
            Recognizer(prepared, SAMPLE_RATE.toFloat()).apply {
                // Wait longer before calling a sentence finished, so a breath or a slow word does not
                // cut the user off in the middle of it. The model's default ends after half a second.
                // 2 is the long endpointer mode. The library keeps that constant inside an inner class,
                // which the Kotlin compiler is fussy about, so the number is written out.
                runCatching { setEndpointerMode(2) }
                runCatching { setEndpointerDelays(5.0f, quiet(context), 60.0f) }
            }
        }.getOrElse {
            changed(false, "The phone's own speech could not be started.")
            return
        }
        val record = runCatching { recorder() }.getOrElse {
            engine.close()
            changed(false, "The microphone could not be opened. Another app may be using it.")
            return
        }
        recognizer = engine
        recorder = record
        running = true
        record.startRecording()
        changed(true, null)
        val worker = Thread({ hear(engine, record) }, "on-device-voice").apply { isDaemon = true }
        thread = worker
        worker.start()
    }

    /** Stops the microphone; a sentence that was being said is finished and sent. */
    fun stop() {
        if (!running) return
        running = false
        thread?.let { runCatching { it.join(600) } }
        thread = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        // What was said last is still worth having.
        recognizer?.let { engine ->
            runCatching {
                val words = text(engine.finalResult, "text")
                if (words.isNotEmpty()) main.post { heard(words, true) }
            }
        }
        runCatching { recognizer?.close() }
        recognizer = null
        changed(false, null)
    }

    fun close() {
        stop()
        runCatching { model?.close() }
        model = null
    }

    private fun hear(engine: Recognizer, record: AudioRecord) {
        val buffer = ByteArray(SAMPLE_RATE / 10 * 2) // a tenth of a second of 16-bit sound
        try {
            while (running) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) break
                    continue
                }
                val ended = engine.acceptWaveForm(buffer, read)
                if (ended) {
                    val words = text(engine.result, "text")
                    if (words.isNotEmpty()) main.post { heard(words, true) }
                    lastPartialMs = 0L
                } else {
                    val now = System.currentTimeMillis()
                    // Twice a second is enough to notice the user's voice over the phone's own.
                    if (now - lastPartialMs > 400L) {
                        lastPartialMs = now
                        val words = text(engine.partialResult, "partial")
                        if (words.isNotEmpty()) main.post { heard(words, false) }
                    }
                }
            }
        } catch (e: Exception) {
            if (running) main.post { changed(false, "Hearing stopped: ${e.message ?: "the microphone gave up"}") }
        }
    }

    /** Vosk answers in JSON: {"text":"..."} or {"partial":"..."}. */
    private fun text(json: String, field: String): String =
        runCatching { JSONObject(json).optString(field, "").trim() }.getOrDefault("")

    private fun recorder(): AudioRecord {
        val least = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val size = maxOf(least, SAMPLE_RATE / 5 * 2)
        // Voice communication is the source that carries the phone's echo cancellation and noise
        // suppression, so the words are clearer and the app's own voice comes back quieter. Some
        // phones refuse it; then the plain recognition source is used, which is what worked before.
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION)) {
            val record = AudioRecord(
                source, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size,
            )
            if (record.state == AudioRecord.STATE_INITIALIZED) return record
            record.release()
        }
        throw IOException("The microphone could not be opened.")
        return record
    }

    /** How long a quiet has to last before a sentence is finished. Long enough to breathe, if asked. */
    private fun quiet(context: Context): Float {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        return if (prefs.getBoolean(ChatUi.KEY_VOICE_BREATH, false)) 3.0f else 1.6f
    }

    private fun openModel(): Model {
        val folder = modelFolder(context)
        return Model(folder.absolutePath)
    }

    companion object {
        /** The rate the bundled model was trained at. */
        private const val SAMPLE_RATE = 16000
        private const val ASSET = "model-en-in"
        private const val FOLDER = "speech-model"
        /** Written beside the unpacked model, so it is copied out of the app only once. */
        private const val MARK = ".unpacked"

        fun available(context: Context): Boolean =
            runCatching { context.assets.list(ASSET)?.isNotEmpty() == true }.getOrDefault(false)

        fun modelFolder(context: Context): File = File(context.filesDir, FOLDER)

        /** The model is inside the app; it is copied to the phone's own storage once, before the first call. */
        fun prepare(context: Context, progress: (String) -> Unit = {}, done: (Boolean) -> Unit) {
            val folder = modelFolder(context)
            if (File(folder, MARK).exists()) { done(true); return }
            Thread {
                val ok = runCatching {
                    progress("Preparing the words on your phone, once")
                    folder.deleteRecursively()
                    folder.mkdirs()
                    copy(context, ASSET, folder)
                    File(folder, MARK).writeText(ASSET)
                }.isSuccess
                mainThread(context) { done(ok) }
            }.start()
        }

        private fun copy(context: Context, root: String, into: File) {
            // The model is a tree of folders and files; an entry with no children is a file.
            fun walk(assetPath: String, target: File) {
                val listing = context.assets.list(assetPath).orEmpty()
                if (listing.isEmpty()) {
                    target.parentFile?.mkdirs()
                    context.assets.open(assetPath).use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                    return
                }
                target.mkdirs()
                for (name in listing) walk("$assetPath/$name", File(target, name))
            }
            walk(root, into)
        }

        private fun mainThread(context: Context, run: () -> Unit) {
            Handler(Looper.getMainLooper()).post(run)
        }
    }
}
