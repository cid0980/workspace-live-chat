package com.cid0980.workspacechat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject

/**
 * Talking with an agent like a call.
 *
 * One tap starts it: the microphone stays open, every pause in the user's speech sends what was said,
 * and a new reply is spoken. When the phone speaks the microphone keeps listening, so the user can cut
 * in — the voice stops and the words are heard. It runs in the foreground, so a call carries on with
 * the app put away, and its notification is how it is ended.
 *
 * It is the app that hears and speaks, never a model: an agent receives ordinary messages and knows
 * nothing of any of this.
 */
class VoiceCallService : Service() {
    companion object {
        const val ACTION_START = "com.cid0980.workspacechat.action.TALK_START"
        const val ACTION_END = "com.cid0980.workspacechat.action.TALK_END"
        const val ACTION_HUSH = "com.cid0980.workspacechat.action.TALK_HUSH"
        const val EXTRA_CHAT = "chat"
        private const val CHANNEL = "talking"
        private const val NOTIFICATION = 41
        /** How long to wait before the microphone is opened again after it stopped. */
        private const val AGAIN_MS = 350L
        /** How long after the voice stops its own tail is still arriving through the microphone. */
        private const val STILL_ECHO_MS = 2_500L
        /** How often a new reply is looked for while a call runs. */
        private const val WATCH_MS = 700L

        /** The chat this call is in, or -1 when no call runs. Read by the chat screen's Talk button. */
        @Volatile var callChat = -1
            private set
        val running get() = callChat >= 0

        fun start(context: Context, chat: Int) {
            val intent = Intent(context, VoiceCallService::class.java).setAction(ACTION_START).putExtra(EXTRA_CHAT, chat)
            // Started from the chat screen, so Android's rule for a microphone in the background is met.
            context.startForegroundService(intent)
        }

        fun end(context: Context) {
            runCatching { context.startService(Intent(context, VoiceCallService::class.java).setAction(ACTION_END)) }
        }

        /** True when this phone can hear at all; the chat screen says so instead of starting a silent call. */
        fun possible(context: Context): Boolean = android.speech.SpeechRecognizer.isRecognitionAvailable(context)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var chat = -1
    private var voice: VoiceInput? = null
    /** Hearing on the phone itself: the microphone is opened once and the app decides where sentences end. */
    private var onDevice: OnDeviceVoice? = null
    private var lastReply = 0L
    private var started = false
    private val aloud by lazy { ReadAloud(this) { note("The phone has no voice to answer with") } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Talking", NotificationManager.IMPORTANCE_LOW).apply {
                description = "A call with your agent: the microphone is open and replies are spoken"
                setShowBadge(false)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END -> { hangUp(); return START_NOT_STICKY }
            // The voice stops where it is; the call goes on and waits for the user.
            ACTION_HUSH -> aloud.stop()
            ACTION_START -> if (!started) {
                started = true
                chat = intent.getIntExtra(EXTRA_CHAT, 0).coerceIn(0, ChatUi.TOGETHER)
                callChat = chat
                startForeground(NOTIFICATION, notification())
                begin()
            }
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        val inbox = ChatService.sharedInbox(this, chat)
        // Whatever was said before the call started is not read back to the user.
        lastReply = newestReply(inbox)
        handler.post(watchReplies)
        if (OnDeviceVoice.available(this)) {
            // The words live inside the app; they are copied to the phone's storage once, before the first call.
            OnDeviceVoice.prepare(
                this,
                progress = { note(it) },
                done = { ready -> if (chat < 0) Unit else if (ready) startOnDevice() else startSystem() },
            )
        } else startSystem()
    }

    /** The call as it should be: the microphone opened once, nothing chimes, nothing restarts it. */
    private fun startOnDevice() {
        val engine = OnDeviceVoice(
            context = this,
            heard = { words, done -> onHeard(words, done) },
            changed = { listening, problem ->
                if (!listening && problem != null) note(problem)
            },
        )
        onDevice = engine
        engine.start()
        note(null)
    }

    /** The phone has no words of its own built into the app: fall back to its speech service. */
    private fun startSystem() {
        if (onDevice != null) return
        voice = VoiceInput(
            context = this,
            heard = { words, done -> onHeard(words, done) },
            changed = { listening, problem -> stateChanged(listening, problem) },
        )
        listenAgain()
    }

    private fun preferences() = getSharedPreferences("settings", MODE_PRIVATE)

    /** When the voice was last heard speaking, and what it was saying, so its own tail is recognised. */
    private var voiceAt = 0L
    private var voiceSaid = ""

    private fun listenAgain(delayMs: Long = 0L) {
        handler.removeCallbacks(listen)
        handler.postDelayed(listen, delayMs)
    }

    private val listen = Runnable {
        if (chat < 0) return@Runnable
        voice?.start(offlineOnly = preferences().getBoolean(ChatUi.KEY_VOICE_OFFLINE, false))
    }

    /** The phone stopped listening: open the microphone again unless the call has ended. */
    private fun stateChanged(listening: Boolean, problem: String?) {
        if (chat < 0) return
        if (listening) return
        if (problem != null) note(problem)
        // A pause that was understood as words also lands here; the microphone goes back on either way.
        listenAgain(if (aloud.speaking) 0L else AGAIN_MS)
    }

    /**
     * Words on the way in. A half sentence already cuts the voice short, so the user is heard the
     * moment they speak; a finished sentence becomes a message, with nothing to press.
     */
    private fun onHeard(words: String, done: Boolean) {
        val said = words.trim()
        if (chat < 0 || said.isEmpty()) return
        val now = System.currentTimeMillis()
        // Its own voice reaching the microphone is not the user speaking.
        if (aloud.speaking) {
            voiceAt = now
            voiceSaid = aloud.spoken
            if (!ReadAloud.echoes(said, aloud.spoken)) aloud.stop()
            return
        }
        // The microphone goes on hearing for a moment after the voice stops: the tail of the reply it
        // was reading arrives as words of its own, and those are not the user talking. This is what
        // turned a read reply into a message from the user's side, so it is dropped rather than sent.
        if (now - voiceAt < STILL_ECHO_MS && ReadAloud.echoes(said, voiceSaid.ifEmpty { aloud.spoken })) return
        if (!done) return
        val inbox = ChatService.sharedInbox(this, chat)
        runCatching { ChatUi.parts(said).forEach { part -> inbox.add("user", part, false) } }
            .onFailure { note(it.message ?: "That could not be sent") }
        ChatService.refreshSurfaces(this)
        listenAgain()
    }

    /** Speaks each reply once, as it arrives. */
    private val watchReplies = object : Runnable {
        override fun run() {
            if (chat < 0) return
            val inbox = ChatService.sharedInbox(this@VoiceCallService, chat)
            val newest = newest(inbox)
            if (newest != null) {
                val id = newest.optLong("id")
                if (id > lastReply) {
                    lastReply = id
                    val words = newest.optString("text")
                    if (words.isNotEmpty()) {
                        aloud.read(words)
                        handler.postDelayed({
                            // Its own words must not keep the microphone quiet if the voice never finishes.
                            if (chat >= 0 && !aloud.speaking) listenAgain()
                        }, 4000L)
                    }
                }
            }
            handler.postDelayed(this, WATCH_MS)
        }
    }

    private fun newest(inbox: Inbox): JSONObject? {
        val all = runCatching { inbox.messages() }.getOrNull() ?: return null
        for (i in all.length() - 1 downTo 0) {
            val row = all.getJSONObject(i)
            if (row.getString("from") == "agent") return row
        }
        return null
    }

    private fun newestReply(inbox: Inbox): Long = newest(inbox)?.optLong("id") ?: 0L

    private fun hangUp() {
        chat = -1
        callChat = -1
        handler.removeCallbacksAndMessages(null)
        voice?.close()
        voice = null
        onDevice?.close()
        onDevice = null
        aloud.stop()
        runCatching { aloud.close() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** A failed microphone is never a silent call: the notification says what went wrong. */
    private fun note(problem: String?) {
        if (chat < 0) return
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
                NOTIFICATION, notification(problem),
            )
        }
    }

    private fun notification(note: String? = null): Notification {
        val open = Intent(this, MainActivity::class.java).putExtra(ChatService.EXTRA_CHAT, chat)
        val openIt = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val end = PendingIntent.getService(
            this, 1, Intent(this, VoiceCallService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hush = PendingIntent.getService(
            this, 2, Intent(this, VoiceCallService::class.java).setAction(ACTION_HUSH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Talking with your agent")
            .setContentText(note ?: "Say what you want; a pause sends it. Replies are spoken.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIt)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                    "Stop the voice", hush,
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_btn_speak_now),
                    "End talking", end,
                ).build(),
            )
            .build()
    }

    override fun onDestroy() {
        if (chat >= 0) hangUp()
        super.onDestroy()
    }
}
