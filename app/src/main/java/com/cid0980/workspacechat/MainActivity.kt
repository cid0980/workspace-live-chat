package com.cid0980.workspacechat

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.graphics.drawable.InsetDrawable
import android.media.MediaPlayer
import android.text.style.ForegroundColorSpan
import android.widget.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Each chat has a picture of its own, and Together another. */
internal fun bannerForChat(chat: Int): Int = when (chat) {
    0 -> R.drawable.character_header_chat1
    1 -> R.drawable.character_header_chat2
    2 -> R.drawable.character_header_chat3
    else -> R.drawable.character_banner
}

/** The same character's closed eyes, laid over the header picture when she blinks. */
internal fun blinkForChat(chat: Int): Int = when (chat) {
    0 -> R.drawable.character_header_chat1_blink
    1 -> R.drawable.character_header_chat2_blink
    2 -> R.drawable.character_header_chat3_blink
    else -> R.drawable.character_banner_blink
}

/** The picture in the list of chats follows the same chat identity. */
internal fun headerPortraitForChat(chat: Int): Int = when (chat) {
    0 -> R.drawable.character_avatar_chat1
    1 -> R.drawable.character_avatar_chat2
    2 -> R.drawable.character_avatar_chat3
    else -> R.drawable.workspace_portrait
}

/**
 * Chat-first screen in the Blossom look: a picture banner on top, replies in white bubbles, your
 * messages in rose, the agent's task bar just above the typing box. Messages can be answered one by
 * one (swipe or hold), searched, and can carry pictures and answer buttons.
 */
class MainActivity : Activity() {
    private enum class Style { AGENT, USER, CARD }

    private companion object {
        /** Android's own dialog for the microphone, asked the first time it is tapped. */
        const val MIC_PERMISSION = 2
        /** A chat opens with this many messages; the older ones follow in groups, after the page has slid in. */
        const val FIRST_ROWS = 30
        const val EARLIER_ROWS = 12
        const val EARLIER_START_MS = 260L
        const val EARLIER_STEP_MS = 16L
        const val SCROLL_REST_MS = 150L
        /** Files taken from one visit to the picker; the rest can be chosen again. */
        const val MAX_ATTACH_AT_ONCE = 10
        /** Direction for the incoming chat during a screen recreation. */
        var chatSlideDirection = 0
        /** The tunnel needs a few seconds after launch; the offline card waits that long before it appears. */
    }

    private class Quote(val id: Long, val agent: Boolean, val text: String)
    /**
     * A reply that is writing itself out. [steps] are its blocks in reading order, each with the text view
     * inside it; [texts] is what each of them says in the end.
     */
    private class Typing(
        val bubble: View, val steps: List<Pair<View, TextView>>, val texts: List<CharSequence>, val step: Int, val fold: TypedFold?,
    ) {
        var block = 0
        var shown = 0
    }
    /** A long reply that is folded: [full] says that the folded part is filled, [end] puts "Show more" back. */
    private class TypedFold(val full: () -> Boolean, val end: () -> Unit)
    /** A sent message being corrected. [draft] is what was in the typing box before, put back afterwards. */
    private class Edit(val id: Long, val text: String, val draft: String)

    /** One line of a pop-up list. */
    private class Choice(val icon: IconDrawable.Kind, val text: String, val on: Boolean? = null, val run: () -> Unit)

    private class Row(
        val id: Long, val agent: Boolean, val timeMs: Long, val urgent: Boolean, var acknowledged: Boolean, val editedMs: Long,
        val dayKey: String, val dayText: String, val style: Style,
        val container: LinearLayout, val dayLabel: TextView, val bubble: View, val footer: TextView,
        /** A reply written straight on the page: no bubble behind it and no portrait beside it. */
        val plain: Boolean,
        /** Answer buttons under an agent message, the text views search looks through, and how to unfold a long reply. */
        val choices: View?, val searchable: List<TextView>, val open: (() -> Unit)?,
        /** In Together: the number of the agent that wrote this, and the label that says so. */
        val who: Int = 0, val name: TextView? = null, val readBeforeEdit: Boolean = false,
    ) {
        var tail: Boolean? = null
        /** In Together: the agents that have read this message. */
        var readBy: List<Int> = emptyList()
    }

    private val dark by lazy { Look.dark(this) }
    private val shade by lazy { Shade.chosen(this) }
    private val c by lazy { Palette(dark, strongBubbles = highContrast, shade = shade) }
    private val livingHeader by lazy { getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_LIVING_HEADER, true) }
    private val headerPetals by lazy { getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_HEADER_PETALS, true) }
    /** Replies are plain serif text on the page unless Settings asks for bubbles. */
    private val plainReplies by lazy { !getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_REPLY_BUBBLES, false) }
    /** Small, Normal or Large, as chosen in Settings. Only the messages follow it. */
    private val textChoice by lazy { getSharedPreferences("settings", MODE_PRIVATE).getString(ChatUi.KEY_TEXT_SIZE, null) }
    private val textScale by lazy { ChatUi.textScale(textChoice) }
    private val senderLabels by lazy { getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_SENDER_LABELS, false) }
    private val roomyText by lazy { getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_ROOMY_TEXT, false) }
    private val boldText by lazy { getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_BOLD_TEXT, false) }
    private val highContrast by lazy { getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_HIGH_CONTRAST, false) }
    /** The chat this screen shows. It stays the same until the screen is built again for another one. */
    private var chat = 0
    /** Together is on screen: the chat every agent shares. */
    private val shared get() = chat == ChatUi.TOGETHER
    /** The phone's storage, for delete requests. Tests put a folder of their own here. */
    internal var storage: PhoneStorage? = null
        get() = field ?: PhoneStorage(applicationContext).also { field = it }
    private lateinit var header: LinearLayout
    private lateinit var headerUnder: LinearLayout
    private lateinit var headerArt: LivingPortrait
    private var resumed = false
    private lateinit var headerPill: LinearLayout
    private lateinit var compactStatus: TextView
    private lateinit var compactChip: TextView
    private lateinit var meterBox: LinearLayout
    private lateinit var meterCount: TextView
    private lateinit var meterBar: Meter
    private lateinit var meterUntil: TextView
    private var lastMeterKey = ""
    private lateinit var status: TextView
    private lateinit var statusDot: View
    private lateinit var chatSwitch: LinearLayout
    private lateinit var switchDot: View
    private var lastUnseen: List<Int>? = null
    private var typing: Typing? = null
    /** While a row is built for a reply that will write itself out, its blocks are noted here. */
    private var typed: MutableList<Pair<View, TextView>>? = null
    private var typedFold: TypedFold? = null
    private var renderedOnce = false
    /** The chats in a circle, while the drop-down is held. */
    internal var wheel: ChatWheel? = null
    private val wheelOrigin = IntArray(2)
    private var touchX = 0f
    private var touchY = 0f
    private var touched = false
    private lateinit var messages: LinearLayout
    private lateinit var content: LinearLayout
    private var switchingChat = false
    private lateinit var typingRow: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var taskCard: LinearLayout
    private lateinit var notice: LinearLayout
    private lateinit var jump: TextView
    private lateinit var unreadNav: LinearLayout
    private var firstNewReply = 0L
    private var newestReply = 0L
    private lateinit var input: EditText
    private lateinit var urgentBar: LinearLayout
    private lateinit var quoteBar: LinearLayout
    private lateinit var quoteWho: TextView
    private lateinit var quoteWords: TextView
    private lateinit var quoteClose: ImageView
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchCount: TextView
    private lateinit var sendButton: ImageView
    private val rows = ArrayList<Row>()
    /** Older messages of this chat are not on the page yet; [addEarlier] puts them there a few at a time. */
    private var earlierLeft = false
    /** Older messages were added and the list still has to be moved by their height, before the next frame is drawn. */
    private var earlierPlacing = false
    /** When the list last moved, so older messages are not put above it in the middle of a fling. */
    private var lastScrollMs = 0L
    private val openedReplies = HashSet<Long>()
    private var welcome: View? = null
    private var lastTaskKey = ""
    private var lastDotColor = 0
    private var lastRevision = -1L
    private var stickToBottom = true
    private var restoreReadingPosition = false
    private var readingRestoreScheduled = false
    private var unseenReplies = 0
    private var urgentOn = false
    private var tasksExpanded = false
    private var lastProgress = 0f
    private var compact = false
    private var tallest = 0
    private var lastUserAckMs = 0L
    private var agentRepliedSince = false
    private var quoting: Quote? = null
    private var editing: Edit? = null
    private var openList: PopupWindow? = null
    private var chatSheet: Dialog? = null
    private var stoppedArt: View? = null
    private var sendLook = -1
    private var jumpShown = false
    /** True while the chat glides to the newest message after "Jump to latest". */
    private var gliding = false
    private val endGlide = Runnable { gliding = false }
    private var listWasShown: Boolean? = null
    private var turnChevron = false
    private var lastNotice = ChatUi.Notice.NONE
    private var lastNoticeDetail = ""
    /** Android may pause the bridge with the screen off, and the card that says so was not closed. Looked up when the screen comes back. */
    private var batteryAsk = false
    private var offlineSince = 0L
    private val searchHits = ArrayList<Row>()
    private lateinit var elsewhere: TextView
    private val stars by lazy { Stars(this) }
    private var starred = emptySet<Long>()
    private val aloud by lazy { ReadAloud(this) { Toast.makeText(this, "The phone has no voice to read with. Look for text-to-speech in its settings.", Toast.LENGTH_LONG).show() } }
    /** The user's voice becoming the words of a message; made when the microphone is first tapped. */
    private var voice: VoiceInput? = null
    private lateinit var micButton: ImageView
    /** Whether the microphone beside Send is drawn as listening, so it is only redrawn when that changes. */
    private var micLook = -1
    /** What the microphone has put in the box, so the next words replace them instead of piling up. */
    private var spokenSoFar = ""
    /** The newest reply that was read aloud, so the same words are not spoken twice. */
    private var readAloudId = 0L
    private lateinit var talkButton: ImageView
    /** Shown while a reply is being read, so the reading can be stopped from the page. */
    private lateinit var readingBar: LinearLayout
    /** 1 while a call is running in this chat, so the button is only redrawn when that changes. */
    private var talkLook = -1
    /** Android is asking for the microphone because a call was asked for, not the box. */
    private var pendingTalk = false
    private var searchIndex = -1
    private val dayKeyFormat = SimpleDateFormat("yyyyMMdd", Locale.US)
    private val dayTextFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    private val thumbnails = Executors.newSingleThreadExecutor()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun dp(n: Int) = (resources.displayMetrics.density * n + .5f).toInt()
    private fun bg(color: Int, radius: Int, border: Boolean = false) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (border) setStroke(dp(1), c.line)
    }
    private fun oval(color: Int, strokeColor: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(color)
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }
    private fun tint(color: Int, alpha: Int) = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    private fun label(text: String, size: Float, color: Int = c.ink, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun icon(kind: IconDrawable.Kind, color: Int, description: String) = ImageView(this).apply {
        setImageDrawable(IconDrawable(kind, color, dp(2).toFloat())); contentDescription = description
    }
    private fun show(view: View, visible: Boolean) {
        val wanted = if (visible) View.VISIBLE else View.GONE
        if (view.visibility != wanted) view.visibility = wanted
    }
    private fun setText(view: TextView, text: String) { if (view.text.toString() != text) view.text = text }
    /** A click with a short tick under the finger. */
    private fun View.press(run: (View) -> Unit) = setOnClickListener { Buzz.tap(it); run(it) }
    /** What scrolls away fades out instead of being cut through the middle of a line. */
    private fun softEdges(view: View) { view.isVerticalFadingEdgeEnabled = true; view.setFadingEdgeLength(dp(22)) }
    /** A cutout picture standing on whatever is behind it. */
    private fun picture(resource: Int, description: String) = ImageView(this).apply {
        setImageResource(resource)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = description
    }
    /** Round portrait with a thin ring, used in the banner and beside replies. */
    private fun portrait(ring: Int, ringDp: Int, description: String?, art: Bitmap) = View(this).apply {
        background = PortraitDrawable(art, ring, dp(ringDp).toFloat())
        if (description == null) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO else contentDescription = description
    }
    /** Decoded once while the screen lives: changing the chat needs the same few again. */
    private val pictures = HashMap<Pair<Int, Int>, Bitmap>()
    /** Pictures ship at full size; decode them near the size they are shown at. */
    private fun decode(resource: Int, wantedPx: Int): Bitmap = pictures.getOrPut(resource to wantedPx) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resource, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= wantedPx) sample *= 2
        BitmapFactory.decodeResource(resources, resource, BitmapFactory.Options().apply { inSampleSize = sample })
    }
    /** A bitmap as it is in the app, not enlarged for the screen's density. */
    private fun sameSize() = BitmapFactory.Options().apply { inScaled = false }
    /** The width a picture has in the app, whatever size it was decoded at. */
    private fun artWidth(resource: Int): Int =
        sameSize().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeResource(resources, resource, it) }.outWidth
    /** Bubbles are fully rounded; the last one of a group gets a small corner pointing at its sender. */
    private fun bubbleShape(style: Style, tail: Boolean) = GradientDrawable().apply {
        val round = dp(19).toFloat()
        val point = dp(5).toFloat()
        val left = if (style == Style.AGENT && tail) point else round
        val right = if (style != Style.AGENT && tail) point else round
        if (style == Style.USER) {
            orientation = GradientDrawable.Orientation.TL_BR; colors = intArrayOf(c.bubble, c.bubbleEnd)
        } else {
            setColor(c.surface); setStroke(dp(1), c.line)
        }
        cornerRadii = floatArrayOf(round, round, round, round, right, right, left, left)
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            // The second route counts: while it is open the agent can reach the bridge through it.
            val standIn = ChatService.secondUrl != null && (ChatService.url == null || ChatService.addressPending)
            val online = ChatService.url != null || standIn
            val inbox = ChatService.sharedInbox(this@MainActivity, chat)
            val unread = inbox.pending()
            // Together has no agent of its own: whoever of the three is around counts.
            val sides = if (shared) ChatService.sides.take(ChatUi.CHATS) else listOf(ChatService.sides[chat])
            val presences = sides.map { ChatUi.presence(now, it.lastAgentSeenMs, it.agentState) }
            val lastSeen = sides.maxOf { it.lastAgentSeenMs }
            val presence = presences.maxByOrNull { it.ordinal }!!
            val present = presence == ChatUi.Presence.WORKING || presence == ChatUi.Presence.LISTENING
            val here = presences.indices.filter { presences[it] == ChatUi.Presence.WORKING || presences[it] == ChatUi.Presence.LISTENING }.map { it + 1 }
            // A new address that does not answer yet says so instead of talking about an agent that cannot be there.
            val pending = ChatService.url != null && ChatService.addressPending && !standIn
            // An agent's listening time starts again with a message in its own chat or in Together.
            val together = if (shared) 0L else ChatService.sharedInbox(this@MainActivity, ChatUi.TOGETHER).lastUserMs()
            val until = ChatUi.listenUntil(maxOf(inbox.lastUserMs(), together))
            val side = ChatService.sides[chat]
            val stopped = !shared && online && !pending && ChatUi.stoppedEarly(now, side.lastAgentSeenMs, side.agentState, until)
            val words = when {
                pending -> ChatService.state
                shared -> ChatUi.togetherStatus(online, ChatService.state, here, unread)
                stopped -> "Agent stopped at ${ChatUi.time(side.lastAgentSeenMs)}" + if (unread > 0) " · $unread unread" else ""
                else -> ChatUi.headerStatus(online, ChatService.state, presence, now, lastSeen, unread)
            }
            setText(status, words)
            val dotColor = when {
                !online -> c.muted
                pending || !present -> c.away
                presence == ChatUi.Presence.WORKING -> c.petal
                else -> c.online
            }
            if (dotColor != lastDotColor) { lastDotColor = dotColor; statusDot.background = oval(dotColor) }
            val tools = if (shared) null else Session.tools(this@MainActivity, chat)
            renderMeter(tools, until, now, stopped)
            if (compact) {
                val word = when {
                    !online -> "Offline"
                    presence == ChatUi.Presence.WORKING -> "Working"
                    present -> "Listening"
                    stopped -> "Stopped"
                    else -> "No agent"
                }
                setText(compactStatus, if (until > now && !stopped && present) "$word · till ${ChatUi.time(until)}" else word)
            }
            if (online) offlineSince = 0L else if (offlineSince == 0L) offlineSince = now
            val settings = getSharedPreferences("settings", MODE_PRIVATE)
            // An agent that is here through the second route already has a connection that works.
            // A new address is a matter between you and one agent; Together leaves it to the chats.
            val changed = !shared && !(standIn && present) && ChatUi.addressChanged(
                ChatService.url, ChatService.agentUrl(this@MainActivity, chat), settings.getString(ChatUi.chatKey("dismissed_url", chat), null),
            )
            val level = tools?.let { ChatUi.toolLevel(it.used, it.limit) } ?: 0
            val limit = level == 2 && now - tools!!.atMs < ChatUi.LIMIT_CARD_MS
            val kind = ChatUi.notice(changed, online, now - offlineSince, present || pending, unread, batteryAsk, stopped, limit)
            renderNotice(kind, when (kind) {
                ChatUi.Notice.LIMIT -> "${tools!!.used} of ${tools.limit} tool calls are used. In Arena, type continue and send, so the work goes on."
                ChatUi.Notice.STOPPED -> "It should have listened until ${ChatUi.time(until)}. In Arena, type continue and send."
                else -> ""
            })
            showUnseen(unseenChats())
            if (inbox.revision != lastRevision) {
                lastRevision = inbox.revision; render(inbox)
            }
            show(typingRow, online && ChatUi.replyComing(now, presence, lastUserAckMs, agentRepliedSince))
            // What is being read can always be stopped, and the bar goes when the reading does.
            if (::readingBar.isInitialized) show(readingBar, aloud.speaking)
            // Each agent's steps stay in its own chat.
            renderTasks(!shared && online && presence == ChatUi.Presence.WORKING)
            handler.postDelayed(this, 850)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The voice is opened now, in the background, so the first reply is spoken at once rather than
        // after the few seconds it takes to load a voice of this size.
        aloud.warm()
        ChatService.loadChat(this)
        ChatService.initializeReplyCursors(this)
        // A reply notification opens the chat it belongs to. The request is used once, so a later switch is not undone.
        chatAsked(intent)?.let { if (it != ChatService.current) ChatService.showChat(this, it) }
        chat = ChatService.current
        // Match the window behind the slide animation to the current palette; Theme.Material.Light otherwise flashes white in dark mode.
        window.setBackgroundDrawable(ColorDrawable(c.canvas))
        window.navigationBarColor = Color.BLACK
        buildScreen()
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        if (ChatService.state == "Stopped") startForegroundService(Intent(this, ChatService::class.java))
    }

    /** Puts the whole page of [chat] on screen. Changing the chat calls it again; the activity and its window stay. */
    private fun buildScreen() {
        restoreReadingPosition = getSharedPreferences("settings", MODE_PRIVATE)
            .getLong(ChatUi.chatKey("reading_anchor", chat), 0L) > 0L
        if (restoreReadingPosition) stickToBottom = false
        tasksExpanded = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("steps_open", false)
        val root = col().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(c.canvas, c.canvasEnd))
        }
        val enterDirection = chatSlideDirection
        chatSlideDirection = 0
        if (enterDirection != 0) {
            root.translationX = dp(36).toFloat() * enterDirection
            root.alpha = 0.92f
        }
        root.addView(buildHeader(), LinearLayout.LayoutParams(-1, -2))
        root.addView(buildSearchBar(), LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(8), dp(12), 0) })

        elsewhere = label("", 13f, c.accent, true).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(40); setPadding(dp(14), 0, dp(14), 0); visibility = View.GONE
            press { showElsewhere(searchQuery()) }
        }
        root.addView(elsewhere, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(2), dp(12), 0) })
        starred = stars.ids(chat)

        val chatArea = ChatSwipe(this, dp(28).toFloat(),
            { if (chat > 0) switchChat(chat - 1) },
            { if (chat < ChatUi.TOGETHER) switchChat(chat + 1) })
        scroll = ScrollView(this).apply { clipToPadding = false; isFillViewport = true; softEdges(this) }
        content = col().apply { setPadding(dp(12), dp(14), dp(12), dp(8)) }
        messages = col()
        content.addView(messages, LinearLayout.LayoutParams(-1, -2))
        typingRow = buildTypingRow()
        content.addView(typingRow, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(content)
        chatArea.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        jump = label("\u2193  Jump to latest", 13f, c.accent, true).apply {
            background = bg(c.surface, 18).apply { setStroke(dp(1), tint(c.muted, 110)) }; elevation = dp(6).toFloat()
            contentDescription = "Jump to latest"
            setPadding(dp(16), dp(8), dp(16), dp(8)); visibility = View.GONE
            press { unseenReplies = 0; glideToEnd() }
        }
        chatArea.addView(jump, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(8) })
        unreadNav = row().apply {
            gravity = Gravity.CENTER; background = bg(c.surface, 16, true); elevation = dp(3).toFloat()
            visibility = View.GONE
            addView(label("First new reply", 12.5f, c.accent, true).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10)); minHeight = dp(48); gravity = Gravity.CENTER
                setOnClickListener { if (firstNewReply != 0L) jumpTo(firstNewReply) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("Mark caught up", 12.5f, c.muted, true).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10)); minHeight = dp(48); gravity = Gravity.CENTER
                setOnClickListener {
                    getSharedPreferences("settings", MODE_PRIVATE).edit()
                        .putLong(ChatUi.chatKey("caught_up_reply", chat), newestReply).apply()
                    firstNewReply = 0L; show(unreadNav, false)
                    Toast.makeText(this@MainActivity, "Marked caught up", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(unreadNav, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), 0, dp(12), 0) })
        root.addView(chatArea, LinearLayout.LayoutParams(-1, 0, 1f))
        // Follow the newest message when content grows or the keyboard resizes the list,
        // unless the reader has scrolled away to read older messages.
        scroll.setOnScrollChangeListener { _, _, _, _, _ ->
            lastScrollMs = android.os.SystemClock.uptimeMillis()
            val atEnd = content.height - scroll.height - scroll.scrollY <= dp(24)
            if (atEnd) gliding = false
            stickToBottom = atEnd || gliding
            if (stickToBottom) unseenReplies = 0
            updateJump()
        }
        // A finger on the list ends the glide, so the reader is never pulled away from what they stopped at.
        scroll.setOnTouchListener { _, _ -> gliding = false; false }
        val follow = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) scroll.post { if (stickToBottom) scrollToEnd() else updateJump() }
        }
        content.addOnLayoutChangeListener(follow)
        scroll.addOnLayoutChangeListener(follow)

        notice = col().apply { background = bg(c.surface, 16, true); visibility = View.GONE }
        root.addView(notice, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(2)) })

        // The steps and the typing box are one block at the bottom, the steps docked on top.
        val dock = col().apply { background = bg(c.surface, 26, true); elevation = dp(2).toFloat(); clipToOutline = true }
        taskCard = col().apply { visibility = View.GONE }
        dock.addView(taskCard, LinearLayout.LayoutParams(-1, -2))
        dock.addView(buildComposer(), LinearLayout.LayoutParams(-1, -2))
        root.addView(dock, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(4)) })
        root.addView(View(this), LinearLayout.LayoutParams(-1, dp(8)))
        // When the keyboard takes half the screen, the banner and the step list give their room to the chat.
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val height = bottom - top
            if (height > tallest) tallest = height
            val keyboardOpen = tallest - height > dp(140)
            if (keyboardOpen != compact) root.post { setCompact(keyboardOpen) }
        }
        setContentView(root)
        if (enterDirection != 0) root.post {
            root.animate().translationX(0f).alpha(1f).setDuration(190L).start()
        }

        input.setText(getSharedPreferences("settings", MODE_PRIVATE).getString(ChatUi.chatKey("draft", chat), ""))
        input.setSelection(input.text.length)
        updateComposer()
    }

    /** Everything the page remembers about the chat it showed, back to how a fresh page starts. */
    private fun forgetChat() {
        rows.clear(); openedReplies.clear(); searchHits.clear(); searchIndex = -1
        earlierLeft = false; earlierPlacing = false; lastScrollMs = 0L
        welcome = null; typed = null; typedFold = null; renderedOnce = false
        firstNewReply = 0L; newestReply = 0L; unseenReplies = 0
        lastTaskKey = ""; lastMeterKey = ""; lastUnseen = null; lastDotColor = 0; lastRevision = -1L
        stickToBottom = true; readingRestoreScheduled = false
        urgentOn = false; quoting = null; editing = null; sendLook = -1
        lastProgress = 0f; listWasShown = null; turnChevron = false
        compact = false; jumpShown = false; gliding = false
        lastUserAckMs = 0L; agentRepliedSince = false
        stoppedArt = null; lastNotice = ChatUi.Notice.NONE; lastNoticeDetail = ""
        // The microphone and the voice belong to the page that was on screen, not to the next one.
        voice?.cancel(); spokenSoFar = ""; readAloudId = 0L; micLook = -1
    }

    /** The chat a notification asked for, read once and then removed from the intent. */
    private fun chatAsked(from: Intent?): Int? {
        if (from == null || !from.hasExtra(ChatService.EXTRA_CHAT)) return null
        val asked = from.getIntExtra(ChatService.EXTRA_CHAT, 0).coerceIn(0, ChatUi.TOGETHER)
        from.removeExtra(ChatService.EXTRA_CHAT)
        return asked
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        chatAsked(intent)?.let { switchChat(it) }
    }

    /** Puts another chat on screen. Keep the old chat visible while the next screen is built. */
    internal fun switchChat(to: Int) {
        if (to == chat || isDestroyed || switchingChat) return
        switchingChat = true
        saveDraft()
        saveReadingPosition()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        openList?.dismiss(); closeWheel(); finishTyping()
        handler.removeCallbacks(lookElsewhere); handler.removeCallbacks(tick); handler.removeCallbacks(addEarlier); handler.removeCallbacks(endGlide)
        chatSlideDirection = if (to > chat) 1 else -1
        ChatService.showChat(this, to)
        chat = to
        forgetChat()
        // Only the page is made again, not the activity: that costs the phone far less, and nothing flashes in between.
        // The incoming page slides in after it is ready; moving the old one away first left a blank pause.
        buildScreen()
        if (resumed) showsChat()
        switchingChat = false
    }

    /** The chat on this page can be seen now: its replies count as seen, and the page starts to follow it. */
    private fun showsChat() {
        ChatService.chatVisible = true
        ChatService.chatOpened(this, chat)
        offlineSince = 0L
        batteryAsk = !getSharedPreferences("settings", MODE_PRIVATE).getBoolean(Battery.KEY_CARD_HIDDEN, false) && Battery.restricted(this)
        // The messages are on the page before its first picture is drawn.
        handler.removeCallbacks(tick); tick.run()
        syncHeaderAnimation()
        scheduleEarlier()
    }

    /**
     * The drop-down at the top of the banner. A tap lists the chats; holding it puts them in a circle around
     * the finger, and sliding onto one opens it.
     */
    @Suppress("ClickableViewAccessibility")
    private fun buildChatSwitch(): View {
        chatSwitch = row().apply {
            background = RippleDrawable(ColorStateList.valueOf(tint(c.accent, 44)), null, bg(Color.WHITE, 14))
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40); setPadding(dp(6), 0, 0, 0)
            contentDescription = ChatUi.chatSwitchWords(chat, emptyList())
            press { showChatSheet() }
            setOnLongClickListener { openWheel(it) }
            setOnTouchListener { view, event ->
                touchX = event.rawX; touchY = event.rawY; touched = true
                val shown = wheel
                if (shown != null) when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE ->
                        if (shown.moveTo(event.rawX - wheelOrigin[0], event.rawY - wheelOrigin[1])) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    // A finger lifted on a chat opens it. Lifted anywhere else, the circle stays for a tap.
                    MotionEvent.ACTION_UP -> shown.picked.let { if (it >= 0) { closeWheel(); switchChat(it) } }
                    MotionEvent.ACTION_CANCEL -> closeWheel()
                }
                false
            }
        }
        chatSwitch.addView(label(ChatUi.chatName(chat), 20f, c.ink, true).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); includeFontPadding = false; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(190)
        })
        // A dot says that a chat that is not on screen has replies that were not seen yet.
        switchDot = View(this).apply { background = oval(c.petal); visibility = View.GONE }
        chatSwitch.addView(switchDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(6) })
        chatSwitch.addView(ImageView(this).apply {
            setImageDrawable(IconDrawable(IconDrawable.Kind.DOWN, c.muted, dp(2).toFloat()))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        return chatSwitch
    }

    /** The other chats that have replies you have not seen. */
    private fun unseenChats() = (0..ChatUi.TOGETHER).filter { it != chat && ChatService.sides[it].unseenCount > 0 }

    private fun showUnseen(unseen: List<Int>) {
        if (unseen == lastUnseen) return
        lastUnseen = unseen
        show(switchDot, unseen.isNotEmpty())
        chatSwitch.contentDescription = ChatUi.chatSwitchWords(chat, unseen)
    }

    /**
     * The sheet a tap on the drop-down opens: every chat with its picture, how its agent is, what was said
     * last and how many tool calls that agent has used.
     */
    private fun showChatSheet() {
        if (chatSheet?.isShowing == true) return
        openList?.dismiss()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        val sheet = Dialog(this)
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = col().apply {
            val round = dp(26).toFloat()
            background = GradientDrawable().apply {
                setColor(c.surface); cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        card.addView(View(this).apply { background = bg(c.line, 2) },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        card.addView(label("Your chats", 19f, c.ink, true).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); setPadding(dp(2), dp(12), 0, dp(4))
        })
        val unseen = unseenChats()
        val now = System.currentTimeMillis()
        for (index in 0..ChatUi.TOGETHER) {
            card.addView(chatRow(index, index in unseen, now) { sheet.dismiss(); switchChat(index) }.apply {
                setOnLongClickListener { sheet.dismiss(); renameChat(index); true }
            })
            if (index < ChatUi.TOGETHER) card.addView(View(this).apply { setBackgroundColor(c.line) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        card.addView(label("Hold a chat to rename it. The small number is that agent's tool calls.", 12f, c.muted).apply { gravity = Gravity.CENTER_HORIZONTAL },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val list = ScrollView(this).apply { addView(card) }
        sheet.setContentView(PullDown(this, list) { sheet.dismiss() }.apply { addView(list, FrameLayout.LayoutParams(-1, -2)) })
        sheet.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setWindowAnimations(android.R.style.Animation_InputMethod)
            navigationBarColor = Color.BLACK
        }
        sheet.setOnDismissListener { if (chatSheet === sheet) chatSheet = null }
        chatSheet = sheet
        sheet.show()
    }

    /** A name of the user's own for a chat. It shows on the phone only; the agents keep the number. */
    private fun renameChat(index: Int) {
        val (dialog, card) = promptPanel("Name this chat")
        val number = ChatUi.chatNumber(index)
        card.addView(label("Only you see the name. For your agents it stays $number.", 14f, c.muted).apply {
            setLineSpacing(0f, 1.15f); setPadding(0, dp(8), 0, dp(12))
        })
        val name = EditText(this).apply {
            hint = number; textSize = 16f; setTextColor(c.ink); setHintTextColor(c.muted)
            background = bg(c.chip, 14, true); setPadding(dp(12), dp(10), dp(12), dp(10)); minHeight = dp(48)
            setSingleLine(); filters = arrayOf(InputFilter.LengthFilter(ChatNames.MAX_CHARS))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(ChatNames.own(index) ?: ""); setSelection(text.length)
        }
        card.addView(name)
        fun keep(words: String) {
            dialog.dismiss()
            ChatNames.save(this, index, words)
            // The name stands in the top bar, the list and the circle, so the screen is built again.
            if (index == chat) { saveDraft(); saveReadingPosition(); recreate() } else showChatSheet()
        }
        val buttons = row().apply { setPadding(0, dp(16), 0, 0) }
        buttons.addView(promptButton(if (ChatNames.own(index) == null) "Cancel" else "Use $number") {
            if (ChatNames.own(index) == null) dialog.dismiss() else keep("")
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(promptButton("Save", true) { keep(name.text.toString()) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        card.addView(buttons)
        showPromptPanel(dialog, card)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        name.requestFocus()
    }

    private fun chatRow(index: Int, unseen: Boolean, now: Long, pick: () -> Unit): View {
        val together = index == ChatUi.TOGETHER
        val sides = if (together) ChatService.sides.take(ChatUi.CHATS) else listOf(ChatService.sides[index])
        val presence = sides.map { ChatUi.presence(now, it.lastAgentSeenMs, it.agentState) }.maxByOrNull { it.ordinal }!!
        val messages = ChatService.sharedInbox(this, index).messages()
        val last = if (messages.length() > 0) messages.getJSONObject(messages.length() - 1) else null
        val preview = ChatUi.chatPreview(
            last?.optString("from"), last?.optInt("agent") ?: 0, last?.optString("text"), last?.has("image") == true,
            together, sides.any { it.lastAgentSeenMs > 0L },
        )
        val count = if (index == chat) 0 else ChatService.sides[index].unseenCount
        val tools = if (together) null else Session.tools(this, index)

        val line = row().apply {
            tag = "chat-row"; minimumHeight = dp(68); setPadding(dp(2), dp(9), dp(2), dp(9))
            background = RippleDrawable(ColorStateList.valueOf(tint(c.accent, 40)), null, bg(Color.WHITE, 14))
            isClickable = true; isFocusable = true
            press { pick() }
        }
        val face = FrameLayout(this)
        face.addView(portrait(c.line, 1, null, decode(headerPortraitForChat(index), dp(48))), FrameLayout.LayoutParams(dp(48), dp(48)))
        val state = when (presence) {
            ChatUi.Presence.WORKING -> c.petal
            ChatUi.Presence.LISTENING -> c.online
            ChatUi.Presence.AWAY -> c.away
            ChatUi.Presence.NEVER -> c.line
        }
        face.addView(View(this).apply { background = oval(state, c.surface) }, FrameLayout.LayoutParams(dp(13), dp(13), Gravity.END or Gravity.BOTTOM))
        line.addView(face, LinearLayout.LayoutParams(dp(50), dp(50)))
        val words = col()
        words.addView(label(ChatUi.chatName(index), 15.5f, c.ink, true))
        words.addView(label(preview, 13f, c.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        line.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(13); marginEnd = dp(10) })
        val end = col().apply { gravity = Gravity.END }
        if (last != null) end.addView(label(ChatUi.clock(last.optLong("time_ms"), now), 11.5f, c.muted), LinearLayout.LayoutParams(-2, -2))
        if (count > 0) end.addView(label(if (count > 99) "99+" else "$count", 11f, c.onAccent, true).apply {
            background = bg(c.accent, 10); gravity = Gravity.CENTER; minWidth = dp(20); setPadding(dp(6), dp(1), dp(6), dp(1))
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        if (tools != null) {
            val level = ChatUi.toolLevel(tools.used, tools.limit)
            end.addView(label("${tools.used}", 11.5f, if (level == 2) c.alarm else c.ink, true).apply {
                background = bg(c.surface, 10).apply { setStroke(dp(1), when (level) { 2 -> c.alarm; 1 -> c.warn; else -> c.line }) }
                gravity = Gravity.CENTER; minWidth = dp(34); setPadding(dp(8), dp(1), dp(8), dp(2))
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        }
        line.addView(end)
        line.contentDescription = ChatUi.chatListLine(index, index == chat, unseen) + ". " + preview +
            (if (tools != null) ". ${tools.used} tool calls" else "")
        return line
    }

    /** Holding the drop-down puts the chats in a circle around the finger. */
    private fun openWheel(anchor: View): Boolean {
        if (wheel != null) return true
        openList?.dismiss()
        chatSheet?.dismiss()
        val area = findViewById<View>(android.R.id.content)
        area.getLocationOnScreen(wheelOrigin)
        if (!touched) {
            // No finger to go by (a screen reader's long press): the circle opens around the drop-down itself.
            val at = IntArray(2).also(anchor::getLocationOnScreen)
            touchX = at[0] + anchor.width / 2f; touchY = at[1] + anchor.height / 2f
        }
        val made = ChatWheel(this, (0..ChatUi.TOGETHER).map(ChatUi::chatName), chat, unseenChats().toSet(), c.accent, c.surface, c.ink)
        made.open(touchX - wheelOrigin[0], touchY - wheelOrigin[1], area.width.toFloat(), area.height.toFloat())
        made.onPick = { closeWheel(); switchChat(it) }
        made.onClose = { closeWheel() }
        addContentView(made, ViewGroup.LayoutParams(-1, -1))
        wheel = made
        anchor.parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    private fun closeWheel() {
        val shown = wheel ?: return
        wheel = null
        (shown.parent as? ViewGroup)?.removeView(shown)
    }

    /**
     * The top of the screen: which chat, what its agent is doing, how much of its Arena session is used and
     * until when it will listen. The picture stands on the sky beside them and covers none of it.
     */
    private fun buildHeader(): View {
        header = col().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(c.sky, c.skyMid, c.canvas))
        }
        window.statusBarColor = c.sky
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        // The top bar: the chat's name at the left, what can be done at the right edge.
        val top = row().apply { setPadding(0, 0, dp(6), 0) }
        val names = col()
        names.addView(buildChatSwitch(), LinearLayout.LayoutParams(-2, -2))
        compactStatus = label("", 11.5f, c.muted).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(6), 0, 0, 0); visibility = View.GONE
        }
        names.addView(compactStatus)
        // The name's column takes the room the buttons leave, so the one-line status under it is not cut to the name's width.
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        compactChip = label("", 12.5f, c.ink, true).apply { setPadding(dp(10), dp(4), dp(10), dp(4)); visibility = View.GONE }
        top.addView(compactChip, LinearLayout.LayoutParams(-2, -2))
        fun round(kind: IconDrawable.Kind, description: String) = icon(kind, c.ink, description).apply {
            background = InsetDrawable(oval(c.surface), dp(6))
        }
        // Talking like a call: one tap starts it, the same button ends it.
        talkButton = round(IconDrawable.Kind.VOICE, "Talk with your agent").apply { press { toggleTalking() } }
        top.addView(talkButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = -dp(4) })
        talkLook = -1
        top.addView(round(IconDrawable.Kind.SEARCH, "Search this chat").apply { press { openSearch() } },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = -dp(4) })
        top.addView(round(IconDrawable.Kind.MENU, "Menu").apply { press { showMenu(it) } },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(top, LinearLayout.LayoutParams(-1, -2))

        // Under it: how the agent is doing at the left, her picture at the right.
        headerUnder = row().apply { gravity = Gravity.TOP }
        val state = col()
        headerPill = row().apply { background = bg(c.surface, 12, true); setPadding(dp(9), dp(3), dp(10), dp(3)) }
        statusDot = View(this).apply { background = oval(c.muted) }
        headerPill.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) })
        status = label("Starting…", 12f, c.ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        headerPill.addView(status)
        state.addView(headerPill, LinearLayout.LayoutParams(-2, -2))

        // Tool calls of the agent's Arena session and until when it listens: two quiet lines and a thin meter.
        meterBox = col().apply { setPadding(dp(3), dp(8), 0, 0) }
        meterCount = label("", 11.5f, c.muted).apply { includeFontPadding = false }
        meterBar = Meter(this, c.line)
        meterUntil = label("", 11.5f, c.muted).apply { includeFontPadding = false; visibility = View.GONE }
        meterBox.addView(meterCount)
        meterBox.addView(meterBar, LinearLayout.LayoutParams(dp(150), dp(3)).apply { topMargin = dp(6) })
        meterBox.addView(meterUntil, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        state.addView(meterBox, LinearLayout.LayoutParams(-2, -2))
        headerUnder.addView(state, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(2); marginEnd = dp(6) })

        val art = decode(bannerForChat(chat), dp(128))
        headerArt = LivingPortrait(this, art, pictures.getOrPut(blinkForChat(chat) to 0) { BitmapFactory.decodeResource(resources, blinkForChat(chat), sameSize()) },
            Living.forChat(chat), artWidth(bannerForChat(chat))).apply {
            // Room for the motion, so nothing is cut at the edges.
            setPadding(dp(4), dp(2), dp(4), 0)
            tag = "header-art"
            withPetals = headerPetals
            setOnClickListener { if (touch()) Buzz.tap(it) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { syncHeaderAnimation() }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
        headerUnder.addView(headerArt, LinearLayout.LayoutParams(dp(132), dp(128)))
        header.addView(headerUnder, LinearLayout.LayoutParams(-1, -2))
        lastMeterKey = ""
        renderMeter(if (shared) null else Session.tools(this, chat), 0L, System.currentTimeMillis(), false)
        shapeHeader()
        return header
    }

    /** She moves while she can be seen, and rests while the screen, the header or the phone's animations are off. */
    private fun syncHeaderAnimation() {
        if (!::headerArt.isInitialized) return
        headerArt.moving = resumed && !compact && headerUnder.visibility == View.VISIBLE && headerArt.visibility == View.VISIBLE &&
            headerArt.isAttachedToWindow && LivingPortrait.allowed(this)
    }

    /** While the keyboard is open the top is one row; the count stays in it. */
    private fun shapeHeader() {
        header.setPadding(dp(12), dp(4), 0, if (compact) dp(6) else 0)
        show(headerUnder, !compact)
        show(headerArt, !compact)
        syncHeaderAnimation()
        show(headerPill, !compact)
        show(meterBox, !compact && !shared)
        show(compactStatus, compact)
        show(compactChip, compact && !shared && compactChip.text.isNotEmpty())
        stoppedArt?.let { show(it, !compact) }
    }

    private fun meterShape(level: Int, radius: Int) = bg(c.surface, radius, true).apply {
        if (level > 0) setStroke(dp(2), if (level == 2) c.alarm else c.warn)
    }

    private fun renderMeter(tools: Session.Tools?, listenUntil: Long, now: Long, stopped: Boolean) {
        val until = if (listenUntil <= now) "" else (if (stopped) "Was to listen until " else "Listens until ") + ChatUi.time(listenUntil)
        val key = "${tools?.used}/${tools?.limit}|$until"
        if (key == lastMeterKey) return
        lastMeterKey = key
        val level = tools?.let { ChatUi.toolLevel(it.used, it.limit) } ?: 0
        val alert = when (level) { 2 -> c.alarm; 1 -> c.warn; else -> c.ink }
        meterCount.text = if (tools == null) "Tool calls: not reported yet" else SpannableStringBuilder("${tools.used}").apply {
            setSpan(RelativeSizeSpan(1.25f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(alert), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" / ${tools.limit} tool calls")
        }
        meterBar.set(tools?.let { it.used.toFloat() / it.limit } ?: 0f, when (level) { 2 -> c.alarm; 1 -> c.warn; else -> c.petal })
        meterUntil.text = until
        show(meterUntil, until.isNotEmpty())
        meterBox.contentDescription =
            listOfNotNull(tools?.let { "${it.used} of ${it.limit} tool calls used" } ?: "Tool calls not reported yet", until.ifEmpty { null }).joinToString(". ")
        compactChip.text = tools?.let { "${it.used}/${it.limit}" } ?: ""
        compactChip.background = meterShape(level, 14)
        compactChip.contentDescription = meterBox.contentDescription
        show(compactChip, compact && !shared && tools != null)
    }

    private fun buildTypingRow(): LinearLayout {
        val line = row().apply { gravity = Gravity.BOTTOM; visibility = View.GONE; setPadding(0, 0, 0, dp(12)) }
        // She is at her desk while the answer is written.
        line.addView(picture(R.drawable.character_working_small, "Assistant working").apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
        val bubble = row().apply { background = bubbleShape(Style.AGENT, true); setPadding(dp(14), dp(10), dp(14), dp(10)) }
        bubble.addView(TypingDots(this, c.accent), LinearLayout.LayoutParams(dp(30), dp(14)))
        bubble.addView(label("Read · working on a reply", 12.5f, c.muted).apply { setPadding(dp(10), 0, 0, 0) })
        line.addView(bubble)
        line.contentDescription = "Your agent read your message and is working on a reply"
        return line
    }

    private fun buildComposer(): View {
        val compose = col().apply { setPadding(dp(6), dp(5), dp(6), dp(5)) }
        // Urgent is a switch for the next message; turning it on or off never sends or moves focus.
        urgentBar = row().apply {
            background = bg(c.accentSoft, 16); setPadding(dp(12), 0, dp(2), 0); visibility = View.GONE
        }
        urgentBar.addView(View(this).apply { background = oval(c.accent) }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
        urgentBar.addView(label("Urgent: the next message is marked urgent", 12.5f, c.accent, true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        urgentBar.addView(icon(IconDrawable.Kind.CLOSE, c.accent, "Remove the urgent mark").apply {
            setOnClickListener { urgentOn = false; updateComposer() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        compose.addView(urgentBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        // While a reply is being read there is always a way to stop it.
        readingBar = row().apply {
            background = bg(c.accentSoft, 16); setPadding(dp(12), 0, dp(2), 0); visibility = View.GONE
        }
        readingBar.addView(label("Reading aloud", 12.5f, c.accent, true).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        readingBar.addView(icon(IconDrawable.Kind.STOP, c.accent, "Stop reading").apply {
            press { aloud.stop(); updateComposer(); show(readingBar, false) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        compose.addView(readingBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        // The message being answered, shown until the answer is sent or the reply is cancelled.
        quoteBar = row().apply { background = bg(c.chip, 16); setPadding(dp(12), dp(6), dp(2), dp(6)); visibility = View.GONE }
        quoteBar.addView(View(this).apply { background = bg(c.accent, 2) }, LinearLayout.LayoutParams(dp(3), dp(30)).apply { marginEnd = dp(9) })
        val quoted = col()
        quoteWho = label("", 12f, c.accent, true)
        quoteWords = label("", 12.5f, c.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        quoted.addView(quoteWho); quoted.addView(quoteWords)
        quoteBar.addView(quoted, LinearLayout.LayoutParams(0, -2, 1f))
        quoteClose = icon(IconDrawable.Kind.CLOSE, c.muted, "Cancel the reply").apply {
            setOnClickListener { if (editing != null) endEdit() else { quoting = null; updateComposer() } }
        }
        quoteBar.addView(quoteClose, LinearLayout.LayoutParams(dp(48), dp(48)))
        compose.addView(quoteBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        val line = row().apply { gravity = Gravity.BOTTOM }
        line.addView(icon(IconDrawable.Kind.PLUS, c.accent, "Attach a file or mark urgent").apply {
            background = InsetDrawable(oval(c.accentSoft), dp(6))
            press { showAddMenu(it) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { bottomMargin = dp(1) })
        input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            hint = if (shared) "Write to all your agents" else "Reply to your agent"; textSize = 16f
            setTextColor(c.ink); setHintTextColor(c.muted); background = null
            highlightColor = c.accentSoft
            textCursorDrawable?.setTint(c.accent)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(10), dp(9), dp(8), dp(9))
            minHeight = dp(48); maxLines = 6
            filters = arrayOf(InputFilter.LengthFilter(ChatUi.MAX_TYPED))
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            // A blinking cursor belongs to typing: it shows from a touch or the keyboard until the keyboard leaves.
            isCursorVisible = false
            setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) isCursorVisible = true; false }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { updateComposer() }
            })
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // Paste in the box, or a picture from the keyboard: pictures become attachments, text is pasted as usual.
            input.setOnReceiveContentListener(arrayOf("image/*")) { _, payload ->
                val clip = payload.clip
                val rest = ArrayList<android.content.ClipData.Item>()
                val pictures = ArrayList<android.net.Uri>()
                for (i in 0 until clip.itemCount) {
                    val item = clip.getItemAt(i)
                    if (item.uri != null) pictures += item.uri else rest += item
                }
                if (pictures.isNotEmpty()) attach(pictures, pictureOnly = true, keep = payload)
                when {
                    rest.size == clip.itemCount -> payload
                    rest.isEmpty() -> null
                    else -> android.view.ContentInfo.Builder(payload)
                        .setClip(android.content.ClipData(clip.description, rest[0]).apply { rest.drop(1).forEach { addItem(it) } })
                        .build()
                }
            }
        }
        line.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        // Talking sits beside Send: tap it and talk, tap it again when the words are enough.
        micButton = icon(IconDrawable.Kind.MIC, c.accent, "Speak your message").apply {
            background = InsetDrawable(oval(c.accentSoft), dp(6))
            press { if (voice?.isListening == true) voice?.stop() else speakMessage() }
        }
        line.addView(micButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { bottomMargin = dp(1) })
        show(micButton, voiceOnComposer())
        sendButton = icon(IconDrawable.Kind.SEND, c.onAccent, "Send message").apply {
            press { send() }
        }
        line.addView(sendButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { bottomMargin = dp(1) })
        compose.addView(line, LinearLayout.LayoutParams(-1, -2))
        return compose
    }

    /** Rounded, theme-aware panels, consistent with the approved saved-prompts preview. */
    private fun promptPanel(title: String): Pair<Dialog, LinearLayout> {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = col().apply { background = bg(c.surface, 24, true); setPadding(dp(18), dp(18), dp(18), dp(16)) }
        card.addView(label(title, 20f, c.ink, true))
        return dialog to card
    }

    private fun showPromptPanel(dialog: Dialog, card: LinearLayout) {
        dialog.setContentView(card)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(32), dp(480)), -2)
    }

    private fun promptButton(words: String, primary: Boolean = false, action: () -> Unit): TextView =
        label(words, 14f, if (primary) c.onAccent else c.accent, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), 0, dp(14), 0)
            background = bg(if (primary) c.send else c.accentSoft, 14)
            press { action() }
        }

    /** Prompts are local and shared across chats. Choosing one never sends it. */
    private fun showSavedPrompts() {
        val prompts = SavedPrompts(this).all()
        val (dialog, card) = promptPanel("Saved prompts")
        card.addView(label("Available in all chats. Choosing one adds it to your message; it is not sent automatically.", 13f, c.muted).apply {
            setPadding(0, dp(6), 0, dp(12))
        })
        val content = col()
        if (prompts.isEmpty()) content.addView(label("No saved prompts yet. Add one to use it in any chat.", 15f, c.muted).apply {
            background = bg(c.chip, 16); setPadding(dp(14), dp(16), dp(14), dp(16))
        })
        prompts.forEachIndexed { index, prompt ->
            val item = col().apply { background = bg(c.chip, 16); setPadding(dp(12), dp(12), dp(12), dp(12)) }
            item.addView(label(prompt.name, 16f, c.ink, true))
            item.addView(label(prompt.text, 14f, c.muted).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(5), 0, dp(9)) })
            val buttons = row()
            buttons.addView(promptButton("Use", true) { dialog.dismiss(); insertSavedPrompt(prompt.text) })
            buttons.addView(promptButton("Edit") { dialog.dismiss(); editSavedPrompt(index) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            buttons.addView(promptButton("Delete") { dialog.dismiss(); confirmDeletePrompt(index, prompt) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            item.addView(buttons)
            content.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val scroll = ScrollView(this).apply { isFillViewport = false; addView(content) }
        val maxHeight = (resources.displayMetrics.heightPixels * .48f).toInt()
        card.addView(scroll, LinearLayout.LayoutParams(-1, minOf(maxHeight, dp(if (prompts.isEmpty()) 80 else 160 * prompts.size))))
        val footer = row().apply { gravity = Gravity.END; setPadding(0, dp(10), 0, 0) }
        footer.addView(promptButton("Close") { dialog.dismiss() })
        footer.addView(promptButton("+ New prompt", true) { dialog.dismiss(); editSavedPrompt(null) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        card.addView(footer)
        showPromptPanel(dialog, card)
    }

    private fun confirmDeletePrompt(index: Int, prompt: SavedPrompts.Prompt) {
        val (dialog, card) = promptPanel("Delete saved prompt?")
        card.addView(label("Delete “${prompt.name}”? This cannot be undone.", 15f, c.muted).apply { setPadding(0, dp(10), 0, dp(16)) })
        val buttons = row().apply { gravity = Gravity.END }
        buttons.addView(promptButton("Cancel") { dialog.dismiss(); showSavedPrompts() })
        buttons.addView(promptButton("Delete", true) {
            val store = SavedPrompts(this); val current = store.all().toMutableList()
            if (current.getOrNull(index) == prompt) {
                current.removeAt(index)
                if (!store.save(current)) Toast.makeText(this, "Could not delete prompt", Toast.LENGTH_LONG).show()
            }
            dialog.dismiss(); showSavedPrompts()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        card.addView(buttons); showPromptPanel(dialog, card)
    }

    private fun insertSavedPrompt(text: String) {
        val start = minOf(input.selectionStart, input.selectionEnd).coerceAtLeast(0)
        val end = maxOf(input.selectionStart, input.selectionEnd).coerceAtLeast(start)
        if (input.length() - (end - start) + text.length > 2000) {
            Toast.makeText(this, "Not enough room in the message. Shorten it first.", Toast.LENGTH_LONG).show()
            return
        }
        input.text.replace(start, end, text)
        input.requestFocus()
    }

    private fun editSavedPrompt(index: Int?) {
        val store = SavedPrompts(this)
        val old = index?.let { store.all().getOrNull(it) }
        if (index != null && old == null) return
        val (dialog, card) = promptPanel(if (old == null) "New prompt" else "Edit prompt")
        card.addView(label("Name", 14f, c.ink, true).apply { setPadding(0, dp(12), 0, dp(5)) })
        fun field(hintText: String) = EditText(this).apply {
            hint = hintText; textSize = 16f; setTextColor(c.ink); setHintTextColor(c.muted)
            background = bg(c.chip, 14, true); setPadding(dp(12), dp(10), dp(12), dp(10)); minHeight = dp(48)
        }
        val name = field("Give your prompt a name").apply {
            setSingleLine(); filters = arrayOf(InputFilter.LengthFilter(80)); setText(old?.name ?: "")
        }
        card.addView(name)
        card.addView(label("Prompt", 14f, c.ink, true).apply { setPadding(0, dp(12), 0, dp(5)) })
        val body = field("Write your reusable instruction…").apply {
            minLines = 3; maxLines = 6; gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(2000)); setText(old?.text ?: "")
        }
        card.addView(body)
        val buttons = row().apply { gravity = Gravity.END; setPadding(0, dp(14), 0, 0) }
        buttons.addView(promptButton("Cancel") { dialog.dismiss(); showSavedPrompts() })
        buttons.addView(promptButton("Save prompt", true) {
            val title = name.text.toString().trim(); val text = body.text.toString().trim()
            when {
                title.isBlank() -> name.error = "Enter a name"
                text.isBlank() -> body.error = "Enter a prompt"
                else -> {
                    val current = store.all().toMutableList()
                    if (index == null) current.add(SavedPrompts.Prompt(title, text))
                    else if (current.getOrNull(index) == old) current[index] = SavedPrompts.Prompt(title, text)
                    else { dialog.dismiss(); showSavedPrompts(); return@promptButton }
                    if (store.save(current)) { dialog.dismiss(); showSavedPrompts() }
                    else Toast.makeText(this, "Could not save prompt", Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        card.addView(buttons); showPromptPanel(dialog, card)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    }

    /** The keyboard is open, so the banner and the step list give their room to the chat. Tests call it too. */
    internal fun setCompact(on: Boolean) {
        if (on == compact || isDestroyed) return
        compact = on
        input.isCursorVisible = on
        shapeHeader()
        // The one-line status is filled now, not at the next round.
        if (ChatService.chatVisible) { handler.removeCallbacks(tick); handler.post(tick) }
        // Force the task bar to redraw without its step list (or with it again).
        val key = lastTaskKey
        lastTaskKey = ""
        renderTasks(key.startsWith("true"))
    }

    private fun updateComposer() {
        val edit = editing
        val look = if (edit != null) 1 else 0
        if (look != sendLook) {
            // The main action of the screen: always a filled circle.
            sendLook = look
            sendButton.background = InsetDrawable(oval(c.send), dp(6))
            sendButton.setImageDrawable(IconDrawable(
                if (edit != null) IconDrawable.Kind.CHECK else IconDrawable.Kind.SEND, c.onAccent, dp(2).toFloat(),
            ))
            sendButton.contentDescription = if (edit != null) "Save the edit" else "Send message"
        }
        // The urgent mark belongs to the next new message, so it waits while an old one is corrected.
        show(urgentBar, urgentOn && edit == null)
        val quote = quoting
        show(quoteBar, edit != null || quote != null)
        if (edit != null) {
            setText(quoteWho, "Editing your message")
            setText(quoteWords, edit.text)
            quoteClose.contentDescription = "Cancel the edit"
        } else if (quote != null) {
            setText(quoteWho, if (quote.agent) "Replying to your agent" else "Replying to your own message")
            setText(quoteWords, quote.text)
            quoteClose.contentDescription = "Cancel the reply"
        }
        if (::talkButton.isInitialized) {
            val talking = VoiceCallService.running && VoiceCallService.callChat == chat
            val look = if (talking) 1 else 0
            if (look != talkLook) {
                talkLook = look
                talkButton.setImageDrawable(IconDrawable(
                    if (talking) IconDrawable.Kind.MIC else IconDrawable.Kind.VOICE, c.ink, dp(2).toFloat(),
                ))
                talkButton.background = InsetDrawable(oval(if (talking) c.accent else c.surface), dp(6))
                if (talking) talkButton.setColorFilter(c.onAccent) else talkButton.clearColorFilter()
                talkButton.contentDescription = if (talking) "End talking" else "Talk with your agent"
            }
        }
        if (::micButton.isInitialized) {
            val listening = voice?.isListening == true
            show(micButton, voiceOnComposer())
            val look = if (listening) 1 else 0
            if (look != micLook) {
                micLook = look
                micButton.background = InsetDrawable(oval(if (listening) c.accent else c.accentSoft), dp(6))
                micButton.setImageDrawable(IconDrawable(
                    IconDrawable.Kind.MIC, if (listening) c.onAccent else c.accent, dp(2).toFloat(),
                ))
                micButton.contentDescription = if (listening) "Stop listening" else "Speak your message"
            }
            // The box says what the microphone is doing, so a silent phone is never a mystery.
            val hint = when {
                listening -> "Listening"
                shared -> "Write to all your agents"
                else -> "Reply to your agent"
            }
            if (input.hint?.toString() != hint) input.hint = hint
        }
    }

    /** Starts a call, or ends the one running: the microphone stays open and replies are spoken. */
    private fun toggleTalking() {
        if (VoiceCallService.running) {
            VoiceCallService.end(this)
            updateComposer()
            Toast.makeText(this, "Talking ended", Toast.LENGTH_SHORT).show()
            return
        }
        if (!VoiceCallService.possible(this)) {
            Toast.makeText(this, VoiceInput.NO_SPEECH_SERVICE, Toast.LENGTH_LONG).show()
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingTalk = true
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), MIC_PERMISSION)
            return
        }
        saveDraft()
        VoiceCallService.start(this, chat)
        Toast.makeText(this, "Talking. A pause sends what you said; replies are spoken.", Toast.LENGTH_LONG).show()
        updateComposer()
    }

    /** The microphone is on the typing box unless Settings, Voice switches it off. */
    private fun voiceOnComposer(): Boolean =
        getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_VOICE_INPUT, true)

    /** Starts the microphone, asking Android for it the first time it is needed. */
    private fun speakMessage() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), MIC_PERMISSION)
            return
        }
        val made = voice ?: VoiceInput(
            context = this,
            heard = { words, done -> spokenWords(words, done) },
            changed = { listening, problem -> micChanged(listening, problem) },
        ).also { voice = it }
        spokenSoFar = ""
        made.start(offlineOnly = getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_VOICE_OFFLINE, false))
        updateComposer()
    }

    /** Listening began, or it stopped with a reason worth saying in words. */
    private fun micChanged(listening: Boolean, problem: String?) {
        updateComposer()
        if (listening || problem == null || isFinishing || isDestroyed) return
        Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
    }

    /**
     * The words the microphone heard take the place of what it said before, so a correction made
     * in the box survives the next words and nothing is said twice.
     */
    private fun spokenWords(words: String, done: Boolean) {
        if (words.isEmpty() || isFinishing || isDestroyed) return
        val box = input.text.toString()
        val found = if (spokenSoFar.isEmpty()) -1 else box.indexOf(spokenSoFar)
        val start = if (found < 0) box.length else found
        val merged = box.substring(0, start) + words + box.substring(start + if (found < 0) 0 else spokenSoFar.length)
        spokenSoFar = if (done) "" else words
        input.setText(merged.trimEnd())
        input.setSelection(input.length())
        input.isCursorVisible = true
        updateComposer()
        if (!done) return
        if (getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_VOICE_SEND, false)) send() else showKeyboard(input)
    }

    /** Reads a reply aloud as it arrives, when Settings, Voice says to. Never for one already spoken. */
    private fun speakReplySoon(message: JSONObject?) {
        if (message == null) return
        if (!getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_VOICE_SPEAK, false)) return
        val id = message.optLong("id")
        if (id <= 0L || id == readAloudId) return
        readAloudId = id
        val words = message.optString("text")
        if (words.isEmpty()) return
        // The reply writes itself out on the page first; the voice follows it, not the other way round.
        handler.postDelayed({ if (!isFinishing && !isDestroyed) aloud.read(words) }, 900L)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != MIC_PERMISSION) return
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // The microphone was wanted for a call if a call was asked for; otherwise for the box.
            if (pendingTalk) { pendingTalk = false; toggleTalking() } else speakMessage()
        }
        else {
            pendingTalk = false
            Toast.makeText(
                this, "The microphone is not allowed, so words cannot be heard. Android's Settings for this app can allow it.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    /** Remember the first visible message, not the agent's read/ack state. */
    private fun saveReadingPosition() {
        if (!::scroll.isInitialized || restoreReadingPosition || rows.isEmpty() || scroll.height == 0) return
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val anchorKey = ChatUi.chatKey("reading_anchor", chat)
        val offsetKey = ChatUi.chatKey("reading_offset", chat)
        val edit = prefs.edit()
        if (stickToBottom) {
            edit.remove(anchorKey).remove(offsetKey)
        } else {
            val top = scroll.scrollY - messages.top
            val row = rows.firstOrNull { it.container.bottom > top } ?: rows.last()
            edit.putLong(anchorKey, row.id).putInt(offsetKey, top - row.container.top)
        }
        edit.apply()
    }

    /** Run after the first layout so row coordinates are valid, and preserve the position on later updates. */
    private fun restoreReadingPosition() {
        if (!restoreReadingPosition || readingRestoreScheduled || rows.isEmpty()) return
        readingRestoreScheduled = true
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val anchor = prefs.getLong(ChatUi.chatKey("reading_anchor", chat), 0L)
        val savedOffset = prefs.getInt(ChatUi.chatKey("reading_offset", chat), 0)
        val page = scroll
        val observer = scroll.viewTreeObserver
        observer.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (scroll.viewTreeObserver.isAlive) scroll.viewTreeObserver.removeOnPreDrawListener(this)
                if (page !== scroll) return true
                readingRestoreScheduled = false
                if (rows.isEmpty() || isFinishing || isDestroyed) return true
                val index = ReadingPosition.targetIndex(rows.map { it.id }, anchor)
                val offset = if (rows[index].id == anchor) ReadingPosition.clampOffset(savedOffset, rows[index].container.height) else 0
                restoreReadingPosition = false
                stickToBottom = false
                scroll.scrollTo(0, maxOf(0, messages.top + rows[index].container.top + offset))
                updateJump()
                return true
            }
        })
    }

    private fun scrollToEnd() = scroll.scrollTo(0, content.bottom)
    /** "Jump to latest": the chat glides down instead of snapping. */
    private fun glideToEnd() {
        stickToBottom = true; gliding = true
        scroll.smoothScrollTo(0, content.bottom)
        handler.removeCallbacks(endGlide); handler.postDelayed(endGlide, 900)
        updateJump()
    }
    /** The pill fades and slides in when you scroll away from the newest message, and out again when you are back. */
    private fun updateJump() {
        val said = when (unseenReplies) { 0 -> "Jump to latest"; 1 -> "1 new reply"; else -> "$unseenReplies new replies" }
        setText(jump, "\u2193  $said"); jump.contentDescription = said
        // Nothing to jump to when the page already shows its end.
        val wanted = !stickToBottom && rows.isNotEmpty() && scroll.canScrollVertically(1)
        if (wanted == jumpShown) return
        jumpShown = wanted
        val drop = dp(10).toFloat()
        jump.animate().cancel()
        if (wanted) {
            jump.alpha = 0f; jump.translationY = drop; jump.visibility = View.VISIBLE
            jump.animate().alpha(1f).translationY(0f).setDuration(160).withEndAction(null).start()
        } else {
            jump.animate().alpha(0f).translationY(drop).setDuration(140).withEndAction { if (!jumpShown) jump.visibility = View.GONE }.start()
        }
    }
    private fun copy(text: String, done: String) {
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Chat message", text))
        Toast.makeText(this, done, Toast.LENGTH_SHORT).show()
    }
    private fun showKeyboard(field: EditText) {
        field.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field, 0)
    }

    /** Starts an answer to one message: it is quoted above the typing box and travels with what you send next. */
    private fun startQuote(id: Long, agent: Boolean, text: String) {
        if (editing != null) endEdit()
        quoting = Quote(id, agent, text)
        updateComposer()
        showKeyboard(input)
    }

    /** Puts a message you sent back into the typing box. Sending saves the correction; the cross leaves it as it was. */
    private fun startEdit(id: Long, text: String) {
        val draft = editing?.draft ?: input.text.toString()
        editing = Edit(id, text, draft)
        quoting = null
        input.setText(text)
        input.setSelection(input.text.length)
        updateComposer()
        showKeyboard(input)
    }

    /** Leaves editing and gives the typing box back what was in it before. */
    private fun endEdit() {
        val edit = editing ?: return
        editing = null
        input.setText(edit.draft)
        input.setSelection(input.text.length)
        updateComposer()
    }

    private fun saveEdit(edit: Edit, text: String) {
        try {
            val inbox = ChatService.sharedInbox(this, chat)
            val changed = inbox.edit(edit.id, text).getString("text") != edit.text
            endEdit()
            input.requestFocus()
            lastRevision = inbox.revision
            render(inbox)
            if (changed) Toast.makeText(this, "Message edited", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "Could not edit", Toast.LENGTH_SHORT).show()
        }
    }

    /** [editText] is the message's own words when it is one you wrote and can still correct. */
    private fun showMessageMenu(anchor: View, id: Long, agent: Boolean, quote: String, copyText: String, editText: String? = null) {
        showList(anchor, !agent, listOf(
            Choice(IconDrawable.Kind.REPLY, "Reply") { startQuote(id, agent, quote) },
            Choice(IconDrawable.Kind.COPY, "Copy") { copy(copyText, "Message copied") },
            Choice(IconDrawable.Kind.SELECT, "Select text") { showSelectable(copyText) },
            if (editText != null) Choice(IconDrawable.Kind.EDIT, "Edit") { startEdit(id, editText) } else null,
            Choice(IconDrawable.Kind.STAR, if (id in starred) "Remove the star" else "Star") { star(id, agent, copyText) },
            if (!agent || ReadAloud.words(copyText).isEmpty()) null
            else if (aloud.speaking) Choice(IconDrawable.Kind.VOICE, "Stop reading") { aloud.stop() }
            else Choice(IconDrawable.Kind.VOICE, "Read aloud") { aloud.read(copyText) },
        ))
    }

    private fun star(id: Long, agent: Boolean, text: String) {
        val time = rows.firstOrNull { it.id == id }?.timeMs ?: System.currentTimeMillis()
        val on = stars.toggle(Stars.Star(chat, id, agent, text, time))
        starred = stars.ids(chat)
        refreshRows()
        Toast.makeText(this, if (on) "Starred. You find it in the menu at the top" else "Star removed", Toast.LENGTH_SHORT).show()
    }

    /** One line of a list of messages from any chat: where it was said, by whom, and how it begins. */
    private class Found(val chat: Int, val id: Long, val agent: Boolean, val text: String, val timeMs: Long)

    /** Messages of several chats in one list. A tap goes to the message, also when it is in another chat. */
    private fun showFound(title: String, found: List<Found>, empty: String, query: String = "") {
        val (dialog, card) = promptPanel(title)
        val list = col()
        if (found.isEmpty()) list.addView(label(empty, 14.5f, c.muted).apply { setLineSpacing(0f, 1.15f); setPadding(0, dp(10), 0, dp(6)) })
        val now = System.currentTimeMillis()
        found.forEachIndexed { index, item ->
            if (index > 0) list.addView(View(this).apply { setBackgroundColor(c.line) }, LinearLayout.LayoutParams(-1, dp(1)))
            val line = col().apply {
                tag = "found-row"; setPadding(dp(4), dp(11), dp(4), dp(11)); minimumHeight = dp(48)
                background = RippleDrawable(ColorStateList.valueOf(tint(c.accent, 40)), null, bg(Color.WHITE, 12))
                press { dialog.dismiss(); goTo(item) }
            }
            val head = row()
            head.addView(label(ChatUi.chatName(item.chat) + if (item.agent) "" else " · You", 12.5f, c.accent, true), LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(label(ChatUi.clock(item.timeMs, now), 11.5f, c.muted))
            line.addView(head)
            line.addView(label(ChatUi.around(item.text, query), 14.5f, c.ink).apply {
                maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, 0)
                if (query.isNotEmpty()) mark(this, query, false)
            })
            list.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        val most = (resources.displayMetrics.heightPixels * .6f).toInt()
        card.addView(CappedScroll(this, most).apply { softEdges(this); addView(list) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        card.addView(promptButton("Close") { dialog.dismiss() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        showPromptPanel(dialog, card)
    }

    private fun goTo(item: Found) {
        if (searchBar.visibility == View.VISIBLE) closeSearch()
        if (item.chat != chat) switchChat(item.chat)
        // A star can be older than what its chat still holds. Its words are kept, so they are shown on their own.
        val inbox = ChatService.sharedInbox(this, item.chat).messages()
        if ((0 until inbox.length()).none { inbox.getJSONObject(it).getLong("id") == item.id }) { showSelectable(item.text); return }
        restoreReadingPosition = false
        scroll.post { jumpTo(item.id) }
    }

    private fun showStars() = showFound(
        "Starred messages", stars.all().map { Found(it.chat, it.id, it.agent, it.text, it.timeMs) },
        "Nothing here yet. Hold a message and tap Star to keep it where you find it again.",
    )

    /** What the other chats have for the search text, newest first. */
    private fun findElsewhere(query: String): List<Found> = if (query.length < 2) emptyList() else
        (0..ChatUi.TOGETHER).filter { it != chat }.flatMap { other ->
            val all = ChatService.sharedInbox(this, other).messages()
            (0 until all.length()).map { all.getJSONObject(it) }.mapNotNull { m ->
                val agent = m.getString("from") == "agent"
                val text = if (agent) RichText.plain(m.getString("text")) else m.getString("text")
                if (text.contains(query, ignoreCase = true)) Found(other, m.getLong("id"), agent, text, m.getLong("time_ms")) else null
            }
        }.sortedByDescending { it.timeMs }

    private val lookElsewhere = Runnable {
        val count = findElsewhere(searchQuery()).size
        setText(elsewhere, if (count == 1) "1 match in another chat" else "$count matches in other chats")
        show(elsewhere, count > 0 && searchBar.visibility == View.VISIBLE)
    }

    private fun showElsewhere(query: String) = showFound("“$query” in other chats", findElsewhere(query).take(60), "No other chat has it.", query)

    /**
     * Opens one message as plain text you can mark: hold a word, drag the handles, then copy just that part.
     * Bubbles themselves stay unselectable, because holding one opens the menu and dragging one answers it.
     */
    private fun showSelectable(text: String) {
        val hairline = if (dark) Color.argb(15, 255, 255, 255) else Color.argb(16, 58, 43, 48)
        val edge = dp(22)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = col().apply {
            setPadding(0, dp(20), 0, dp(12)); clipToOutline = true
            background = bg(c.surface, 22).apply { if (dark) setStroke(dp(1), hairline) }
        }
        card.addView(label("Select text", 18f, c.ink, true).apply { setPadding(edge, 0, edge, dp(4)) })
        card.addView(label("Hold a word, then drag the handles.", 12.5f, c.muted).apply { setPadding(edge, 0, edge, dp(10)) })
        val body = label(text, 15.5f * textScale).apply {
            setLineSpacing(0f, 1.2f); setPadding(edge, dp(4), edge, dp(8))
            setTextIsSelectable(true); highlightColor = tint(c.accent, 90)
            contentDescription = "Message text"
        }
        // A long message scrolls between the title and the buttons, which stay where they are.
        card.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        fun button(text: String, color: Int, fillColor: Int?, tap: () -> Unit) = label(text, 14f, color, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(40); minWidth = dp(76); setPadding(dp(18), 0, dp(18), 0)
            background = RippleDrawable(ColorStateList.valueOf(tint(c.accent, 56)), fillColor?.let { bg(it, 20) }, bg(Color.WHITE, 20))
            press { tap() }
        }
        val buttons = row().apply { gravity = Gravity.END; setPadding(dp(14), dp(10), dp(14), 0) }
        buttons.addView(button("Close", c.muted, null) { dialog.dismiss() })
        // With words marked the button copies those; with nothing marked it copies the whole message.
        buttons.addView(button("Copy", c.onAccent, c.send) {
            val from = minOf(body.selectionStart, body.selectionEnd)
            val to = maxOf(body.selectionStart, body.selectionEnd)
            if (from in 0 until to) copy(body.text.substring(from, to), "Selected text copied") else copy(text, "Message copied")
            dialog.dismiss()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        card.addView(buttons)
        dialog.setContentView(card, ViewGroup.LayoutParams(-1, -2))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(440)), -2)
            setDimAmount(.6f)
        }
        dialog.show()
    }

    /** Scrolls to a message that is still in the chat and blinks it once. */
    private fun jumpTo(id: Long) {
        val row = rows.firstOrNull { it.id == id }
        if (row == null && earlierLeft) {
            buildEarlier(Int.MAX_VALUE)
            // Where the message stands is known once the older ones are laid out.
            if (!earlierLeft) { scroll.post { jumpTo(id) }; return }
        }
        if (row == null) { Toast.makeText(this, "That message is no longer in the chat", Toast.LENGTH_SHORT).show(); return }
        stickToBottom = false
        scroll.smoothScrollTo(0, maxOf(0, messages.top + row.container.top - dp(12)))
        row.bubble.animate().alpha(.35f).setDuration(140).withEndAction { row.bubble.animate().alpha(1f).setDuration(260).start() }.start()
        updateJump()
    }

    /** The message being answered, shown at the top of the answer. Tapping it goes to the original. */
    private fun quoteBlock(quote: JSONObject, onRose: Boolean): View {
        // Inside your own bubble the quote stays in the background, so your words are what is read.
        val soft = onRose && !highContrast
        val box = row().apply {
            background = bg(if (soft) tint(c.onBubble, 16) else if (onRose) tint(c.accent, 34) else c.quote, if (soft) 8 else 10)
            setPadding(dp(if (soft) 6 else 8), dp(if (soft) 3 else 5), dp(if (soft) 8 else 10), dp(if (soft) 4 else 6))
        }
        // Inside your own darkest bubbles the accent would be hard to read, so it is white there.
        val mark = if (soft) tint(c.onBubble, 90) else if (onRose) Color.WHITE else c.accent
        box.addView(View(this).apply { background = bg(mark, 2) },
            LinearLayout.LayoutParams(dp(if (soft) 2 else 4), -1).apply { marginEnd = dp(if (soft) 6 else 8) })
        val words = col()
        val fromAgent = quote.optString("from") == "agent"
        val number = quote.optInt("agent")
        words.addView(label(if (!fromAgent) "You" else if (number > 0) ChatUi.agentLabel(number) else "Your agent",
            if (soft) 11f else 12f, if (soft) tint(c.onBubble, 200) else mark, true))
        words.addView(label(quote.optString("text"), if (soft) 12f else 13f, if (soft) tint(c.onBubble, 180) else if (onRose) tint(c.onBubble, 205) else c.muted).apply {
            maxLines = if (soft) 1 else 2; ellipsize = TextUtils.TruncateAt.END
        })
        box.addView(words)
        box.contentDescription = "In reply to ${if (fromAgent) "your agent" else "you"}: ${quote.optString("text")}"
        box.setOnClickListener { jumpTo(quote.optLong("id")) }
        return box
    }

    /**
     * A saved picture shown in the chat at its own shape. Returns null when the file is not a picture this
     * phone can show (or was deleted in Settings); the caller then falls back to the file card.
     */
    private fun pictureView(attachmentId: Long, name: String, hold: View.OnLongClickListener): View? {
        val store = AttachmentStore(applicationContext)
        val (w, h) = store.imageSize(attachmentId) ?: return null
        val maxW = (resources.displayMetrics.widthPixels * .8f).toInt() - dp(8)
        // Small pictures are not blown up past the point where they turn blurry.
        val scale = minOf(maxW / w.toFloat(), dp(300) / h.toFloat(), resources.displayMetrics.density * 1.5f)
        val width = (w * scale).toInt().coerceIn(dp(96), maxW)
        val height = (h * scale).toInt().coerceIn(dp(72), dp(300))
        val view = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = bg(c.chip, 15); clipToOutline = true
            contentDescription = "Picture $name. Tap to view it full screen"
            setOnClickListener { showPicture(attachmentId, name) }
            setOnLongClickListener(hold)
        }
        view.layoutParams = LinearLayout.LayoutParams(width, height)
        thumbnails.execute {
            val bitmap = store.thumbnail(attachmentId, maxOf(width, height)) ?: return@execute
            runOnUiThread { if (!isDestroyed) view.setImageBitmap(bitmap) }
        }
        return view
    }

    /** Full-screen viewer: pinch or double-tap to zoom, drag to move around, close with the cross or Back. */
    private fun showPicture(attachmentId: Long, name: String) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val image = ZoomImage(this).apply { contentDescription = "Picture $name" }
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        val top = row().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(170, 0, 0, 0), Color.TRANSPARENT))
            setPadding(dp(16), dp(8), dp(4), dp(18))
            setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(dp(16), dp(8) + insets.systemWindowInsetTop, dp(4), dp(18)); insets
            }
        }
        top.addView(label(name, 14f, Color.WHITE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE },
            LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon(IconDrawable.Kind.CLOSE, Color.WHITE, "Close the picture").apply { setOnClickListener { dialog.dismiss() } },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        frame.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        image.onTap = { show(top, top.visibility != View.VISIBLE) }
        dialog.setContentView(frame)
        dialog.show()
        val store = AttachmentStore(applicationContext)
        val metrics = resources.displayMetrics
        val limit = maxOf(metrics.widthPixels, metrics.heightPixels) * 13 / 10
        thumbnails.execute {
            val bitmap = store.picture(attachmentId, limit)
            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                if (bitmap != null) image.setImageBitmap(bitmap) else {
                    dialog.dismiss()
                    Toast.makeText(this, "This picture is no longer saved on the phone", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun buildWelcome(): View {
        val page = col()
        page.addView(ImageView(this).apply {
            setImageResource(R.drawable.character_welcome)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Your assistant greeting you among cherry blossoms"
        }, LinearLayout.LayoutParams(-1, dp(if (shared) 200 else 270)).apply {
            topMargin = dp(18)
        })
        val copy = col().apply { setPadding(dp(14), dp(8), dp(14), dp(14)) }
        copy.addView(label(ChatUi.welcomeTitle(chat), 20f).apply { typeface = Typeface.SERIF; gravity = Gravity.CENTER })
        val words = when {
            shared -> ChatUi.TOGETHER_WELCOME
            chat == 0 -> "Send a message while your agent works. Your chat stays here; when Arena finishes a turn, say ‘resume’ there to continue."
            else -> ChatUi.chatWelcome(chat)
        }
        copy.addView(label(words, 14f, c.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(7), 0, 0); setLineSpacing(0f, 1.15f) })
        fun button(text: String, of: Int) = label(text, 14f, c.onAccent, true).apply {
            background = bg(c.accent, 22); gravity = Gravity.CENTER; minHeight = dp(44)
            setOnClickListener { copyPrompt(of) }
        }
        if (shared) {
            // One prompt for each Arena chat, each with its own token, so each agent knows which one it is.
            for (index in 0 until ChatUi.CHATS) {
                copy.addView(button("Copy prompt ${index + 1}", index), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
                copy.addView(label("Paste it in your ${ChatUi.ordinal(index)} Arena chat", 12.5f, c.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
            }
        } else if (chat != 0) {
            copy.addView(button("Copy ${ChatUi.chatName(chat)} prompt", chat), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        page.addView(copy)
        return page
    }

    private fun attachmentCard(attachment: ChatUi.Attachment): View {
        val card = row().apply { setPadding(dp(8), dp(8), dp(16), dp(8)) }
        val kind = ChatUi.fileKind(attachment.name)
        val tile = FrameLayout(this).apply { background = bg(c.chip, 13); clipToOutline = true }
        tile.addView(label(ChatUi.fileBadge(attachment.name), 11f, c.accent, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
        val preview = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        tile.addView(preview, FrameLayout.LayoutParams(-1, -1))
        card.addView(tile, LinearLayout.LayoutParams(dp(56), dp(56)))
        val details = col().apply { setPadding(dp(12), 0, 0, 0) }
        details.addView(label(attachment.name, 15f).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; maxWidth = dp(190)
        })
        details.addView(label("$kind · ${ChatUi.fileSize(attachment.size)}", 12f, c.muted).apply { setPadding(0, dp(2), 0, 0) })
        card.addView(details)
        card.contentDescription = "Attachment ${attachment.name}, ${ChatUi.fileSize(attachment.size)}"
        val store = AttachmentStore(applicationContext)
        val size = dp(112)
        thumbnails.execute {
            val bitmap = store.thumbnail(attachment.id, size) ?: return@execute
            runOnUiThread { if (!isDestroyed) preview.setImageBitmap(bitmap) }
        }
        return card
    }

    /** What a bubble needs from the message it belongs to: the hold menu and the list of text search looks through. */
    private class Parts(val hold: View.OnLongClickListener, val searchable: ArrayList<TextView> = ArrayList())

    /** One paragraph or list line of a reply, with bold and inline code applied and links tappable. */
    private fun richLine(spans: List<RichText.Span>, parts: Parts) = label("", 15.5f * textScale).apply {
        val styled = SpannableStringBuilder()
        spans.forEach { span ->
            val start = styled.length
            styled.append(span.text)
            if (span.bold) styled.setSpan(StyleSpan(Typeface.BOLD), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (span.code) {
                styled.setSpan(TypefaceSpan("monospace"), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(BackgroundColorSpan(c.chip), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(RelativeSizeSpan(.9f), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        setLineSpacing(0f, 1.2f); setLinkTextColor(c.link)
        if (plainReplies) { textSize = 16f * textScale; setLineSpacing(0f, 1.25f) }
        if (roomyText) setLineSpacing(0f, 1.5f)
        if (boldText) setTypeface(typeface, Typeface.BOLD)
        if (highContrast) setTextColor(if (dark) Color.WHITE else Color.BLACK)
        ChatUi.setLinkedText(this, styled)
        setOnLongClickListener(parts.hold)
        parts.searchable += this
    }

    private fun codeBox(block: RichText.Code, parts: Parts): View {
        val box = col().apply { background = bg(c.code, 12); clipToOutline = true }
        val head = row().apply {
            val round = dp(12).toFloat()
            background = GradientDrawable().apply { setColor(c.codeHead); cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f) }
            setPadding(dp(12), 0, dp(2), 0)
        }
        head.addView(label(block.language.ifEmpty { "code" }, 11.5f, c.codeMuted), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(label("Copy", 12.5f, c.codeInk, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0); minHeight = dp(34)
            contentDescription = "Copy this code"
            press { copy(block.code, "Code copied") }
        })
        box.addView(head, LinearLayout.LayoutParams(-1, -2))
        val code = label(block.code, 12.5f * textScale, c.codeInk).apply {
            typeface = Typeface.MONOSPACE; setLineSpacing(0f, 1.15f)
            setPadding(dp(12), dp(9), dp(14), dp(11)); setTextIsSelectable(false)
        }
        parts.searchable += code
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(code) },
            LinearLayout.LayoutParams(-1, -2))
        return box
    }

    /** A reply drawn from its formatting blocks: paragraphs, list lines and code boxes. */
    private fun richBody(text: String, parts: Parts): LinearLayout {
        val body = col()
        var previous: RichText.Block? = null
        RichText.parse(text).forEach { block ->
            val view: View = when (block) {
                is RichText.Paragraph -> richLine(block.spans, parts)
                is RichText.Item -> row().apply {
                    gravity = Gravity.TOP
                    addView(label(block.marker, (if (plainReplies) 16f else 15.5f) * textScale, c.accent, true).apply {
                        minWidth = dp(22); setLineSpacing(0f, if (plainReplies) 1.25f else 1.2f)
                    })
                    addView(richLine(block.spans, parts))
                }
                is RichText.Code -> codeBox(block, parts)
            }
            // List lines sit closer together than paragraphs.
            val gap = if (previous == null) 0 else if (block is RichText.Item && previous is RichText.Item) 3 else 8
            body.addView(view, LinearLayout.LayoutParams(if (block is RichText.Code) -1 else -2, -2).apply { topMargin = dp(gap) })
            typed?.add(view to parts.searchable.last())
            previous = block
        }
        return body
    }

    /** Adds the reply text to its bubble. Long replies fold; the returned function unfolds one (search uses it). */
    private fun agentBubble(id: Long, text: String, bubble: LinearLayout, parts: Parts, plain: Boolean = false): (() -> Unit)? {
        val body = richBody(text, parts)
        if (!ChatUi.shouldFold(text)) { bubble.addView(body); return null }
        val fold = FoldLayout(this, dp(210))
        fold.addView(body, FrameLayout.LayoutParams(-1, -2))
        // The cut-off end fades into what is behind it: the bubble, or the page for a plain reply.
        val behind = if (plain) c.page else c.surface
        val fade = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(tint(behind, 0), behind))
        }
        fold.addView(fade, FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM))
        val toggle = label("", 13f, c.accent, true).apply { setPadding(0, dp(8), dp(12), dp(2)) }
        fun setOpen(open: Boolean) {
            fold.folded = !open
            show(fade, !open)
            toggle.text = if (open) "Show less" else "Show more"
        }
        setOpen(id in openedReplies)
        if (typed != null) {
            // While the reply writes itself out there is nothing to unfold yet, and nothing to fade.
            show(fade, false); show(toggle, false)
            typedFold = TypedFold({ fold.folded && body.height > fold.height && fold.height > 0 }) { show(toggle, true); setOpen(id in openedReplies) }
        }
        toggle.setOnClickListener {
            val open = id !in openedReplies
            if (open) openedReplies += id else openedReplies -= id
            // Opening a long reply must not fling the reader to its end.
            stickToBottom = false
            setOpen(open)
            updateJump()
        }
        bubble.addView(fold, LinearLayout.LayoutParams(-1, -2))
        bubble.addView(toggle)
        return { openedReplies += id; setOpen(true) }
    }

    /** Quick answers the agent offered. One tap sends that answer as a reply to the question. */
    private fun choiceButtons(id: Long, offered: org.json.JSONArray): View = FlowLayout(this, dp(8)).apply {
        for (i in 0 until offered.length()) {
            val choice = offered.optString(i)
            if (choice.isBlank()) continue
            addView(label(choice, 14f, c.accent, true).apply {
                background = bg(c.surface, 20).apply { setStroke(dp(1), tint(c.accent, 150)) }
                gravity = Gravity.CENTER; minHeight = dp(40); setPadding(dp(16), dp(8), dp(16), dp(8))
                contentDescription = "Answer: $choice"
                press { post(choice, id) }
            })
        }
    }

    /** Under a delete request: the button that opens the list while it waits, afterwards what you answered. */
    private fun deleteBar(requestId: Long): View {
        val bar = FrameLayout(this)
        fun fill() {
            bar.removeAllViews()
            val request = runCatching { storage!!.deleteRequest(requestId) }.getOrNull()
            val state = request?.optString("state")
            if (state == "waiting") bar.addView(label("Review and delete", 14f, c.onAccent, true).apply {
                background = bg(c.send, 20); gravity = Gravity.CENTER; minHeight = dp(40); setPadding(dp(18), dp(8), dp(18), dp(8))
                contentDescription = "Review the delete request"
                setOnClickListener { reviewDelete(requestId) { fill() } }
            }, FrameLayout.LayoutParams(-2, -2)) else bar.addView(
                label(ChatUi.deleteState(state, request?.optInt("deleted") ?: 0, request?.optJSONArray("items")?.length() ?: 0, request?.optLong("freed_bytes") ?: 0L), 12.5f, c.muted),
                FrameLayout.LayoutParams(-2, -2),
            )
        }
        fill()
        return bar
    }

    /** Shows every file of a delete request by name. Only the Delete button here deletes anything. */
    private fun reviewDelete(requestId: Long, done: () -> Unit) {
        val request = runCatching { storage!!.deleteRequest(requestId) }.getOrNull()
        if (request?.optString("state") != "waiting") { done(); return }
        val items = request.getJSONArray("items")
        val files = request.getInt("files")
        val hairline = if (dark) Color.argb(15, 255, 255, 255) else Color.argb(16, 58, 43, 48)
        val edge = dp(22)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = col().apply {
            setPadding(0, dp(20), 0, dp(12)); clipToOutline = true
            background = bg(c.surface, 22).apply { if (dark) setStroke(dp(1), hairline) }
        }
        card.addView(label("Delete ${ChatUi.deleteCount(files, request.getInt("folders"))}?", 18f, c.ink, true).apply { setPadding(edge, 0, edge, dp(10)) })
        val inner = col()
        val freed = if (files > 0) "${ChatUi.fileSize(request.getLong("bytes"))} will be freed. " else ""
        inner.addView(label(freed + "This cannot be undone.", 14f, c.muted).apply { setLineSpacing(0f, 1.15f); setPadding(edge, 0, edge, dp(8)) })
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val folder = item.getString("type") == "folder"
            val place = item.getString("path").substringBeforeLast('/', "")
            inner.addView(View(this).apply { setBackgroundColor(hairline) }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = edge })
            val line = col().apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(54); setPadding(edge, dp(8), edge, dp(8)) }
            // A long file name is cut in the middle, so its start and its ending stay readable.
            line.addView(label(item.getString("name"), 15f, c.ink, true).apply { setSingleLine(true); ellipsize = TextUtils.TruncateAt.MIDDLE })
            line.addView(label(
                listOf(if (folder) "Folder" else ChatUi.fileSize(item.getLong("size")), place).filter { it.isNotEmpty() }.joinToString(" · "), 12.5f, c.muted,
            ).apply { setPadding(0, dp(2), 0, 0); setSingleLine(true); ellipsize = TextUtils.TruncateAt.START })
            inner.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        // The list scrolls between the title and the buttons, which stay where they are.
        card.addView(ScrollView(this).apply { addView(inner) }, LinearLayout.LayoutParams(-1, 0, 1f))
        fun button(text: String, color: Int, fillColor: Int?, delete: Boolean) = label(text, 14f, color, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(40); minWidth = dp(76); setPadding(dp(18), 0, dp(18), 0)
            background = RippleDrawable(ColorStateList.valueOf(tint(c.accent, 56)), fillColor?.let { bg(it, 20) }, bg(Color.WHITE, 20))
            press { dialog.dismiss(); answerDelete(requestId, delete, done) }
        }
        val buttons = row().apply { gravity = Gravity.END; setPadding(dp(14), dp(10), dp(14), 0) }
        buttons.addView(button("Keep all", c.muted, null, false))
        buttons.addView(button("Delete", c.danger, tint(c.danger, 40), true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        card.addView(buttons)
        dialog.setContentView(card, ViewGroup.LayoutParams(-1, -2))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(440)), -2)
            setDimAmount(.6f)
        }
        dialog.show()
    }

    /** Carries out your answer to a delete request and writes the outcome into the chat, where the agent reads it. */
    private fun answerDelete(requestId: Long, delete: Boolean, done: () -> Unit) {
        val phone = storage!!
        val context = applicationContext
        Thread {
            val problem = try {
                val result = phone.answerDelete(requestId, delete)
                val items = result.getJSONArray("items")
                val all = (0 until items.length()).map { items.getJSONObject(it) }
                val gone = all.filter { it.optString("result") == "deleted" }
                val left = if (delete) all.filter { it.optString("result") != "deleted" }.map { "${it.getString("name")} (${it.optString("result")})" } else emptyList()
                val text = ChatUi.deleteAnswer(
                    requestId, delete, gone.count { it.getString("type") == "file" }, gone.count { it.getString("type") == "folder" },
                    result.optLong("freed_bytes"), left,
                )
                ChatService.sharedInbox(context, chat).add("user", text.take(1900), fixed = true)
                null
            } catch (e: Exception) {
                e.message ?: "Could not delete"
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (problem != null) Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                done()
                stickToBottom = true
                val inbox = ChatService.sharedInbox(this, chat)
                lastRevision = inbox.revision
                render(inbox)
            }
        }.start()
    }

    /** Plays an agent video in a black, full-screen viewer and resumes the inline player at the same position on close. */
    private fun showFullscreenVideo(file: java.io.File, name: String, inline: VideoView) {
        val position = inline.currentPosition.coerceAtLeast(0)
        val wasPlaying = inline.isPlaying
        inline.pause()
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val full = VideoView(this).apply {
            contentDescription = "Video $name, full screen"
            setOnErrorListener { _, _, _ ->
                Toast.makeText(this@MainActivity, "This video format can’t be played", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                true
            }
        }
        frame.addView(full, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val close = label("×", 30f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = bg(Color.argb(170, 30, 30, 30), 24)
            contentDescription = "Close full-screen video"
            setOnClickListener { dialog.dismiss() }
        }
        frame.addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(16); marginEnd = dp(12)
        })
        val controls = MediaController(this).apply { setAnchorView(full) }
        full.setMediaController(controls)
        dialog.setContentView(frame)
        dialog.setOnDismissListener {
            val at = full.currentPosition.coerceAtLeast(0)
            val playing = full.isPlaying
            full.stopPlayback()
            inline.seekTo(at)
            if (wasPlaying && playing) inline.start() else inline.pause()
        }
        dialog.show()
        full.setOnPreparedListener { player ->
            player.seekTo(position)
            player.start()
        }
        full.setVideoPath(file.absolutePath)
    }

    /** Small in-chat controls for media an agent attached. The private store is never exposed to other apps. */
    private fun agentMediaView(media: JSONObject): View? {
        val id = media.optLong("id").takeIf { it > 0 } ?: return null
        val name = media.optString("name", "Media file").take(120)
        val kind = media.optString("kind").ifBlank { if (media.optString("mime").startsWith("video/")) "video" else "audio" }
        val file = java.io.File(java.io.File(filesDir, "attachments"), "$id.bin").takeIf { it.isFile } ?: return null
        if (kind == "video") {
            val video = VideoView(this).apply {
                contentDescription = "Video: $name"
                setVideoPath(file.absolutePath)
                setOnErrorListener { _, _, _ ->
                    Toast.makeText(this@MainActivity, "This video format can’t be played", Toast.LENGTH_SHORT).show()
                    true
                }
            }
            val controls = MediaController(this).apply { setAnchorView(video) }
            video.setMediaController(controls)
            val preview = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
            preview.addView(video, FrameLayout.LayoutParams(-1, -1))
            preview.addView(label("⛶", 22f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = bg(Color.argb(190, 30, 30, 30), 24)
                contentDescription = "Open video full screen"
                setOnClickListener { showFullscreenVideo(file, name, video) }
            }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6); marginEnd = dp(6)
            })
            return col().apply {
                addView(label("Video · $name", 13f, c.ink, true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
                addView(preview, LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * .72f).toInt(), dp(164)))
            }
        }

        val card = col().apply {
            background = bg(c.surface, 14, true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        card.addView(label("Audio · $name", 13f, c.ink, true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        val controls = row().apply { gravity = Gravity.CENTER_VERTICAL }
        val play = label("▶", 19f, c.accent, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Play audio"
            setPadding(dp(12), dp(5), dp(12), dp(5))
            isClickable = true
            isFocusable = true
        }
        val progress = SeekBar(this).apply { max = 1000; isEnabled = false }
        val clock = label("0:00 / 0:00", 11f, c.muted)
        controls.addView(play, LinearLayout.LayoutParams(dp(48), dp(44)))
        controls.addView(progress, LinearLayout.LayoutParams(0, dp(40), 1f))
        controls.addView(clock, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        card.addView(controls)

        var player: MediaPlayer? = null
        var prepared = false
        val tick = object : Runnable {
            override fun run() {
                val current = player ?: return
                if (!prepared) return
                val duration = current.duration.coerceAtLeast(1)
                val position = current.currentPosition.coerceAtLeast(0)
                if (!progress.isPressed) progress.progress = (position * 1000L / duration).toInt()
                clock.text = "${mediaClock(position)} / ${mediaClock(duration)}"
                if (current.isPlaying) progress.postDelayed(this, 250L)
            }
        }
        fun release() {
            progress.removeCallbacks(tick)
            runCatching { player?.release() }
            player = null
            prepared = false
        }
        progress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val current = player
                if (prepared && current != null) current.seekTo((seekBar.progress * current.duration / 1000))
                tick.run()
            }
            override fun onProgressChanged(seekBar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser && prepared) clock.text = "${mediaClock(value * (player?.duration ?: 0) / 1000)} / ${mediaClock(player?.duration ?: 0)}"
            }
        })
        play.setOnClickListener {
            val current = player
            if (prepared && current != null) {
                if (current.isPlaying) {
                    current.pause()
                    play.text = "▶"
                    play.contentDescription = "Play audio"
                } else {
                    current.start()
                    play.text = "Ⅱ"
                    play.contentDescription = "Pause audio"
                    tick.run()
                }
            } else if (current == null) {
                val made = MediaPlayer()
                player = made
                play.isEnabled = false
                play.contentDescription = "Loading audio"
                made.setOnPreparedListener { ready ->
                    prepared = true
                    progress.isEnabled = true
                    progress.max = 1000
                    play.isEnabled = true
                    ready.start()
                    play.text = "Ⅱ"
                    play.contentDescription = "Pause audio"
                    tick.run()
                }
                made.setOnCompletionListener { completed ->
                    progress.removeCallbacks(tick)
                    play.text = "▶"
                    play.contentDescription = "Play audio"
                    progress.progress = 0
                    clock.text = "0:00 / ${mediaClock(completed.duration)}"
                }
                made.setOnErrorListener { _, _, _ ->
                    release()
                    play.isEnabled = true
                    play.text = "▶"
                    Toast.makeText(this, "This audio format can’t be played", Toast.LENGTH_SHORT).show()
                    true
                }
                runCatching { made.setDataSource(file.absolutePath); made.prepareAsync() }.onFailure {
                    release()
                    play.isEnabled = true
                    Toast.makeText(this, "Could not open this audio", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = release()
        })
        return card
    }

    private fun mediaClock(milliseconds: Int): String {
        val seconds = (milliseconds.coerceAtLeast(0) / 1000)
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    }

    private fun buildRow(m: JSONObject): Row {
        val id = m.getLong("id")
        val agent = m.getString("from") == "agent"
        val text = m.getString("text")
        val time = Date(m.getLong("time_ms"))
        val container = col()
        val dayLabel = label("", 11.5f, c.muted, true).apply {
            background = bg(c.chip, 12); setPadding(dp(12), dp(4), dp(12), dp(4)); visibility = View.GONE
        }
        container.addView(dayLabel, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(2); bottomMargin = dp(14)
        })
        val attachment = if (agent) null else ChatUi.parseAttachment(text)
        val image = if (agent) m.optJSONObject("image") else null
        val media = if (agent) m.optJSONObject("media") else null
        val style = if (attachment != null) Style.CARD else if (agent) Style.AGENT else Style.USER
        val plain = plainReplies && style == Style.AGENT && image == null && media == null
        val bubble = BoundedColumn(this, if (plain) Int.MAX_VALUE else (resources.displayMetrics.widthPixels * .8f).toInt())
        val quoteText = ChatUi.quoteExcerpt(text, image != null || media != null)
        val copyText = if (attachment != null) attachment.name else if (agent) RichText.plain(text) else text
        // Words you typed can be corrected; files, pictures and what the app wrote for you cannot.
        val editText = if (style == Style.USER && !m.optBoolean("fixed")) text else null
        val parts = Parts({ showMessageMenu(bubble, id, agent, quoteText, copyText, editText); true })
        bubble.setOnLongClickListener(parts.hold)
        val quote = m.optJSONObject("reply_to")
        var open: (() -> Unit)? = null
        when (style) {
            Style.CARD -> {
                val picture = pictureView(attachment!!.id, attachment.name, parts.hold)
                if (picture != null) { bubble.setPadding(dp(4), dp(4), dp(4), dp(4)); bubble.addView(picture) }
                else bubble.addView(attachmentCard(attachment))
            }
            Style.AGENT -> if (image != null) {
                // A picture from the agent: the picture first, then its caption if it has one.
                val name = image.optString("name", "picture")
                val picture = pictureView(image.optLong("id"), name, parts.hold)
                if (picture != null) { bubble.setPadding(dp(4), dp(4), dp(4), dp(4)); bubble.addView(picture) }
                else bubble.addView(attachmentCard(ChatUi.Attachment(name, image.optLong("size"), image.optLong("id"))))
                if (!text.startsWith(ChatUi.PICTURE_PREFIX)) {
                    val caption = col().apply { setPadding(dp(10), dp(7), dp(10), dp(6)) }
                    open = agentBubble(id, text, caption, parts)
                    bubble.addView(caption)
                }
            } else if (media != null) {
                bubble.setPadding(dp(8), dp(8), dp(8), dp(8))
                val player = agentMediaView(media)
                if (player != null) bubble.addView(player)
                else bubble.addView(attachmentCard(ChatUi.Attachment(media.optString("name", "Media file"), media.optLong("size"), media.optLong("id"))))
                val caption = media.optString("caption", "")
                if (caption.isNotBlank()) {
                    val captionView = col().apply { setPadding(dp(8), dp(7), dp(8), dp(6)) }
                    open = agentBubble(id, caption, captionView, parts)
                    bubble.addView(captionView)
                }
            } else {
                if (plain) bubble.setPadding(dp(4), dp(2), dp(4), dp(2)) else bubble.setPadding(dp(14), dp(10), dp(14), dp(11))
                if (quote != null) bubble.addView(quoteBlock(quote, false), LinearLayout.LayoutParams(if (plain) -2 else -1, -2).apply { bottomMargin = dp(7) })
                open = agentBubble(id, text, bubble, parts, plain)
            }
            Style.USER -> {
                bubble.setPadding(dp(14), dp(9), dp(14), dp(10))
                if (quote != null) bubble.addView(quoteBlock(quote, true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (highContrast) 7 else 4) })
                bubble.addView(label("", 15.5f * textScale, c.onBubble).apply {
                    setLineSpacing(0f, if (roomyText) 1.5f else 1.15f); setLinkTextColor(c.onBubble)
                    if (boldText) setTypeface(typeface, Typeface.BOLD)
                    ChatUi.setLinkedText(this, text); setOnLongClickListener(parts.hold)
                    parts.searchable += this
                })
            }
        }
        // Dragging the line to the right answers this message.
        val line = SwipeRow(this, c.muted, dp(2).toFloat()).apply {
            gravity = Gravity.BOTTOM or if (agent) Gravity.START else Gravity.END
            onSwipe = { startQuote(id, agent, quoteText) }
        }
        line.addView(bubble, LinearLayout.LayoutParams(if (plain) -1 else -2, -2))
        // In Together every reply says which agent wrote it.
        val who = if (agent) m.optInt("agent") else 0
        // Your own messages need no name: they sit at the right in your colour.
        val senderName = if (shared && who > 0) ChatUi.agentLabel(who) else if (shared) "Agent" else ChatUi.agentLabel(chat + 1)
        val senderNumber = if (shared) who else chat + 1
        val senderDisplay = if (senderLabels) "${ChatUi.senderMarker(true, senderNumber)} $senderName" else senderName
        val senderColor = if (senderLabels) ChatUi.senderColor(dark, true, senderNumber) else c.accent
        val name = if (agent && (senderLabels || shared)) label(senderDisplay, 12f, senderColor, true).apply {
            setPadding(dp(4), 0, dp(4), dp(3))
        } else null
        if (name != null) container.addView(name, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.START })
        container.addView(line, LinearLayout.LayoutParams(-1, -2))
        val offered = if (agent) m.optJSONArray("choices") else null
        val choices = if (offered != null && offered.length() > 0) choiceButtons(id, offered) else null
        // What hangs under a reply starts where the reply starts.
        val inset = dp(4)
        if (choices != null) container.addView(choices, LinearLayout.LayoutParams(-1, -2).apply { marginStart = inset; topMargin = dp(8) })
        val asked = if (agent) m.optLong("delete_request") else 0L
        if (asked != 0L) container.addView(deleteBar(asked), LinearLayout.LayoutParams(-1, -2).apply { marginStart = inset; topMargin = dp(8) })
        val footer = label("", 11f, c.muted).apply {
            gravity = if (agent) Gravity.START else Gravity.END
            setPadding(inset, dp(4), dp(4), 0)
        }
        container.addView(footer, LinearLayout.LayoutParams(-1, -2))
        return Row(
            id, agent, time.time, m.optBoolean("urgent"), m.optBoolean("acknowledged"), m.optLong("edited_ms"),
            dayKeyFormat.format(time), dayTextFormat.format(time), style, container, dayLabel, bubble, footer,
            plain, choices, parts.searchable, open, who, name, m.optBoolean("read_before_edit"),
        )
    }

    /** Recomputes day headers, grouping and the shared time/status line without rebuilding message views. */
    private fun refreshRows() {
        val today = dayKeyFormat.format(Date())
        val yesterday = dayKeyFormat.format(Date(System.currentTimeMillis() - 86_400_000L))
        var lastDay = ""
        var joined = false
        for (i in rows.indices) {
            val r = rows[i]
            val next = rows.getOrNull(i + 1)
            // The name stands once above what one agent wrote in a row.
            r.name?.let { show(it, senderLabels || !joined) }
            show(r.dayLabel, r.dayKey != lastDay)
            if (r.dayKey != lastDay) setText(r.dayLabel, when (r.dayKey) { today -> "Today"; yesterday -> "Yesterday"; else -> r.dayText })
            lastDay = r.dayKey
            // A corrected message keeps its own line underneath, where it says so.
            val grouped = next != null && next.dayKey == r.dayKey && r.editedMs == 0L && (r.agent || r.readBy == next.readBy) && ChatUi.groupedWithNext(
                r.agent, r.timeMs, r.urgent, r.acknowledged, next.agent, next.timeMs, next.urgent, next.acknowledged, r.who, next.who,
            )
            joined = grouped
            // A star is always seen, also in the middle of a group.
            show(r.footer, !grouped || r.id in starred)
            if (!grouped || r.id in starred) {
                val time = ChatUi.time(r.timeMs)
                val kept = if (r.id in starred) " · Starred" else ""
                setText(r.footer, when {
                    r.agent -> time
                    shared -> ChatUi.sentFooterTogether(time, r.urgent, r.editedMs != 0L, r.readBy, r.readBeforeEdit)
                    else -> ChatUi.sentFooter(time, r.urgent, r.editedMs != 0L, r.acknowledged, r.readBeforeEdit)
                } + kept)
                r.footer.setTextColor(if (r.urgent && !r.agent) c.accent else c.muted)
            }
            // Only the last bubble of a group points at its sender and carries the portrait.
            if (r.tail != !grouped) {
                r.tail = !grouped
                if (!r.plain) r.bubble.background = bubbleShape(r.style, !grouped)
            }
            // Plain replies are paragraphs on a page, so they keep more air between them than bubbles do.
            val gap = dp(if (r.plain) (if (grouped) 10 else 16) else if (grouped) 3 else 14)
            val params = r.container.layoutParams as LinearLayout.LayoutParams
            if (params.bottomMargin != gap) { params.bottomMargin = gap; r.container.layoutParams = params }
        }
        // Answer buttons belong to the newest question and go away once you have written anything after it.
        var open = true
        for (r in rows.asReversed()) {
            if (!r.agent) open = false
            r.choices?.let { show(it, open); open = false }
        }
    }

    private fun render(inbox: Inbox) {
        val all = inbox.messages()
        val ids = (0 until all.length()).map { all.getJSONObject(it).getLong("id") }
        // This is a phone-viewed cursor, not the agent's acknowledgement of your messages.
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val cursorKey = ChatUi.chatKey("caught_up_reply", chat)
        val replyIds = (0 until all.length()).map { all.getJSONObject(it) }
            .filter { it.optString("from") == "agent" }.map { it.optLong("id") }
        newestReply = replyIds.maxOrNull() ?: 0L
        // On upgrade, older history is not classified as unread.
        if (!prefs.contains(cursorKey)) prefs.edit().putLong(cursorKey, newestReply).apply()
        val stored = runCatching { prefs.getLong(cursorKey, 0L) }.getOrDefault(0L)
        // A restored or corrupt marker beyond the available history must not hide future replies.
        val cursor = if (stored < 0L || (newestReply > 0L && stored > newestReply)) 0L else stored
        firstNewReply = replyIds.firstOrNull { it > cursor } ?: 0L
        show(unreadNav, shared && firstNewReply != 0L)
        // A full chat lets go of its oldest message for each new one. Its row goes; the others stay as they are.
        val shown = rows.isNotEmpty()
        val kept = ids.toHashSet()
        while (rows.isNotEmpty() && rows[0].id !in kept) messages.removeView(rows.removeAt(0).container)
        val replaced = shown && rows.isEmpty()
        // A chat opens with its newest messages; the older ones follow in small groups, so opening it does not wait for them.
        val base = if (rows.isNotEmpty()) ids.indexOf(rows[0].id) else ReadingPosition.firstShown(
            ids, FIRST_ROWS, if (restoreReadingPosition) prefs.getLong(ChatUi.chatKey("reading_anchor", chat), 0L) else 0L,
        )
        earlierLeft = base > 0
        val data = org.json.JSONArray().apply { for (i in base until all.length()) put(all.getJSONObject(i)) }
        val count = data.length()
        // Normal updates only append or change read state. Anything else (a message edited or taken out) rebuilds.
        val appendOnly = !replaced && rows.size <= count && rows.indices.all {
            val m = data.getJSONObject(it)
            rows[it].id == m.getLong("id") && rows[it].editedMs == m.optLong("edited_ms")
        }
        if (!appendOnly) { messages.removeAllViews(); rows.clear(); welcome = null; typing = null }
        // Replies that were there when the chat was opened stand as they are. One that arrives writes itself out.
        val arriving = renderedOnce && appendOnly && searchBar.visibility != View.VISIBLE && typesOut()
        renderedOnce = true
        lastUserAckMs = 0L
        agentRepliedSince = false
        if (count == 0) {
            if (restoreReadingPosition) {
                restoreReadingPosition = false
                stickToBottom = true
                prefs.edit().remove(ChatUi.chatKey("reading_anchor", chat))
                    .remove(ChatUi.chatKey("reading_offset", chat)).apply()
            }
            if (welcome == null) welcome = buildWelcome().also { messages.addView(it) }
            shapeHeader()
            updateJump()
            return
        }
        if (welcome != null) {
            welcome?.let { messages.removeView(it) }
            welcome = null
            shapeHeader()
        }
        var newReplies = 0
        val newest = if (arriving) (count - 1 downTo rows.size).firstOrNull { data.getJSONObject(it).getString("from") == "agent" } else null
        if (newest != null) speakReplySoon(data.getJSONObject(newest))
        for (i in rows.size until count) {
            val steps = if (i == newest) ArrayList<Pair<View, TextView>>() else null
            typed = steps; typedFold = null
            val row = try { buildRow(data.getJSONObject(i)) } finally { typed = null }
            if (steps != null) typeOut(row.bubble, steps, typedFold)
            rows.add(row)
            messages.addView(row.container, LinearLayout.LayoutParams(-1, -2))
            if (row.agent) newReplies++
        }
        for (i in 0 until count) {
            val m = data.getJSONObject(i)
            rows[i].acknowledged = m.optBoolean("acknowledged")
            rows[i].readBy = m.optJSONArray("read_by")?.let { list -> (0 until list.length()).map { list.getInt(it) }.sorted() } ?: emptyList()
        }
        // "Reply on the way" looks at your newest message: when it was read and whether an answer followed.
        for (i in all.length() - 1 downTo 0) {
            val m = all.getJSONObject(i)
            if (m.getString("from") == "agent") { agentRepliedSince = true; continue }
            if (m.optBoolean("acknowledged")) lastUserAckMs = m.optLong("ack_ms")
            break
        }
        refreshRows()
        restoreReadingPosition()
        if (!stickToBottom) unseenReplies += newReplies
        updateJump()
        if (searchBar.visibility == View.VISIBLE) runSearch(keepPlace = true)
        scheduleEarlier()
    }

    private fun scheduleEarlier(delayMs: Long = EARLIER_START_MS) {
        handler.removeCallbacks(addEarlier)
        if (earlierLeft) handler.postDelayed(addEarlier, delayMs)
    }

    private val addEarlier: Runnable = Runnable {
        val still = android.os.SystemClock.uptimeMillis() - lastScrollMs >= SCROLL_REST_MS
        if (still && !restoreReadingPosition) { buildEarlier(EARLIER_ROWS); scheduleEarlier(EARLIER_STEP_MS) }
        else scheduleEarlier(SCROLL_REST_MS)
    }

    /** Puts up to [most] older messages above the ones on the page. What is being read stays where it is. */
    private fun buildEarlier(most: Int) {
        if (!earlierLeft || rows.isEmpty()) return
        val all = ChatService.sharedInbox(this, chat).messages()
        val base = (0 until all.length()).firstOrNull { all.getJSONObject(it).getLong("id") == rows[0].id } ?: return
        val from = if (most >= base) 0 else base - most
        val anchor = rows[0].container
        val before = anchor.bottom
        for (i in from until base) {
            val m = all.getJSONObject(i)
            val row = buildRow(m)
            row.readBy = m.optJSONArray("read_by")?.let { list -> (0 until list.length()).map { list.getInt(it) }.sorted() } ?: emptyList()
            rows.add(i - from, row)
            messages.addView(row.container, i - from, LinearLayout.LayoutParams(-1, -2))
        }
        earlierLeft = from > 0
        refreshRows()
        // The list moves by what was added before it is drawn, so nothing jumps on the screen.
        // A group added before that frame is measured by the same step.
        if (earlierPlacing) return
        earlierPlacing = true
        val page = scroll
        scroll.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (scroll.viewTreeObserver.isAlive) scroll.viewTreeObserver.removeOnPreDrawListener(this)
                if (page !== scroll) return true
                earlierPlacing = false
                val rested = lastScrollMs
                if (stickToBottom) scrollToEnd() else scroll.scrollBy(0, anchor.bottom - before)
                lastScrollMs = rested
                return true
            }
        })
    }

    /** The card above the typing box: the bridge got a new address, the bridge is offline, or nobody is listening. */
    private fun continueButton() = label("Copy “continue”", 14f, c.onAccent, true).apply {
        background = bg(c.accent, 22); gravity = Gravity.CENTER; minHeight = dp(44)
        press { copy("continue", "Copied. In Arena, paste it and send.") }
    }

    private fun renderNotice(kind: ChatUi.Notice, session: String = "") {
        val standIn = ChatService.secondUrl != null && (ChatService.url == null || ChatService.addressPending)
        val detail = when (kind) {
            ChatUi.Notice.OFFLINE -> ChatUi.offlineHelp(ChatService.state)
            ChatUi.Notice.LIMIT, ChatUi.Notice.STOPPED -> session
            else -> ChatUi.addressCardDetail(ChatService.addressPending, standIn)
        }
        if (kind == lastNotice && detail == lastNoticeDetail) return
        lastNotice = kind; lastNoticeDetail = detail
        notice.removeAllViews()
        stoppedArt = null
        notice.background = if (kind == ChatUi.Notice.STOPPED) null else bg(c.surface, 16, true)
        show(notice, kind != ChatUi.Notice.NONE)
        val head = row().apply { setPadding(dp(8), dp(8), dp(4), dp(8)) }
        fun words(title: String, detail: String) = col().apply {
            setPadding(dp(11), 0, dp(6), 0)
            addView(label(title, 13.5f, c.ink, true))
            addView(label(detail, 12.5f, c.muted).apply { setLineSpacing(0f, 1.1f) })
        }
        when (kind) {
            ChatUi.Notice.ADDRESS -> {
                head.addView(picture(R.drawable.character_waiting, "Assistant waiting"), LinearLayout.LayoutParams(dp(44), dp(44)))
                head.addView(words("The bridge has a new address", detail),
                    LinearLayout.LayoutParams(0, -2, 1f))
                head.addView(icon(IconDrawable.Kind.CLOSE, c.muted, "Hide this card").apply {
                    setOnClickListener {
                        getSharedPreferences("settings", MODE_PRIVATE).edit().putString(ChatUi.chatKey("dismissed_url", chat), ChatService.url).apply()
                        renderNotice(ChatUi.Notice.NONE)
                    }
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                notice.addView(head)
                notice.addView(label("Copy new connection", 14f, c.onAccent, true).apply {
                    background = bg(c.accent, 18); gravity = Gravity.CENTER; minHeight = dp(40)
                    press { copyConnection() }
                }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), 0, dp(10), dp(10)) })
            }
            ChatUi.Notice.OFFLINE -> {
                head.addView(picture(R.drawable.character_connection_help, "Assistant offering connection help"), LinearLayout.LayoutParams(dp(44), dp(44)))
                head.addView(words("The bridge is offline", detail),
                    LinearLayout.LayoutParams(0, -2, 1f))
                notice.addView(head)
            }
            ChatUi.Notice.LIMIT -> {
                head.addView(picture(R.drawable.character_waiting, "Assistant waiting"), LinearLayout.LayoutParams(dp(60), dp(60)))
                head.addView(words("Your agent is near its tool limit", detail), LinearLayout.LayoutParams(0, -2, 1f))
                notice.addView(head)
                notice.addView(continueButton(), LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), 0, dp(10), dp(10)) })
            }
            ChatUi.Notice.STOPPED -> {
                // She fell asleep, in the open on the page; the picture gives way while the keyboard is up.
                val art = picture(R.drawable.character_asleep, "Assistant asleep")
                stoppedArt = art
                show(art, !compact)
                notice.addView(art, LinearLayout.LayoutParams(-1, dp(196)))
                notice.addView(label("Your agent stopped early", 16f, c.ink, true).apply {
                    gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(4), 0, 0)
                }, LinearLayout.LayoutParams(-1, -2))
                notice.addView(label(detail, 13f, c.muted).apply {
                    gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(3), dp(20), 0); setLineSpacing(0f, 1.1f)
                }, LinearLayout.LayoutParams(-1, -2))
                notice.addView(continueButton().apply { setPadding(dp(34), 0, dp(34), 0) }, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(10); bottomMargin = dp(8)
                })
            }
            ChatUi.Notice.AWAY -> {
                head.addView(picture(R.drawable.character_waiting, "Assistant is away"), LinearLayout.LayoutParams(dp(44), dp(44)))
                head.addView(words("No recent agent contact", "Your messages are saved; check Arena if a reply is delayed."),
                    LinearLayout.LayoutParams(0, -2, 1f))
                notice.addView(head)
            }
            ChatUi.Notice.BATTERY -> {
                head.addView(picture(R.drawable.character_offline, "Assistant asleep"), LinearLayout.LayoutParams(dp(44), dp(44)))
                head.addView(words(Battery.CARD_TITLE, Battery.CARD_DETAIL), LinearLayout.LayoutParams(0, -2, 1f))
                // Closed once, it stays closed. Settings, Keep running still has the row.
                head.addView(icon(IconDrawable.Kind.CLOSE, c.muted, "Hide this card").apply {
                    press {
                        getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean(Battery.KEY_CARD_HIDDEN, true).apply()
                        batteryAsk = false
                        renderNotice(ChatUi.Notice.NONE)
                    }
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                notice.addView(head)
                notice.addView(label(Battery.CARD_BUTTON, 14f, c.onAccent, true).apply {
                    background = bg(c.accent, 18); gravity = Gravity.CENTER; minHeight = dp(40)
                    // Android asks on its own screen. Where it has none, Settings says what to do.
                    press {
                        if (!Battery.ask(this@MainActivity)) startActivity(Intent(this@MainActivity, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, SettingsActivity.RUNNING))
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), 0, dp(10), dp(10)) })
            }
            ChatUi.Notice.NONE -> {}
        }
    }

    /**
     * Off in Settings, with animations removed in the phone's settings, or while a screen reader explores the
     * screen by touch, a reply appears all at once.
     */
    private fun typesOut(): Boolean = getSharedPreferences("settings", MODE_PRIVATE).getBoolean(ChatUi.KEY_TYPE_OUT, true) &&
        android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f &&
        !getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled

    /** Starts a reply writing itself out: its blocks are hidden and come back one after the other, word after word. */
    private fun typeOut(bubble: View, steps: List<Pair<View, TextView>>, fold: TypedFold?) {
        finishTyping()
        val texts = steps.map { it.second.text }
        val length = texts.sumOf { it.length }
        if (length < 2) { fold?.end?.invoke(); return }
        steps.forEach { it.first.visibility = View.GONE; it.second.text = "" }
        typing = Typing(bubble, steps, texts, ChatUi.typeStep(length), fold)
        handler.removeCallbacks(typeTick)
        handler.postDelayed(typeTick, ChatUi.TYPE_TICK_MS)
    }

    private val typeTick = object : Runnable {
        override fun run() {
            val now = typing ?: return
            // What is written below the fold would be written unseen.
            if (now.fold?.full?.invoke() == true) { finishTyping(); return }
            var left = now.step
            var begun = false
            while (now.block < now.steps.size && (left > 0 || !begun)) {
                val (view, words) = now.steps[now.block]
                val full = now.texts[now.block]
                view.visibility = View.VISIBLE
                val next = ChatUi.typeNext(full, now.shown, maxOf(left, 1))
                left -= next - now.shown
                begun = true
                if (next >= full.length) { words.text = full; now.block++; now.shown = 0 } else { words.text = full.subSequence(0, next); now.shown = next }
            }
            if (now.block >= now.steps.size) finishTyping() else handler.postDelayed(this, ChatUi.TYPE_TICK_MS)
        }
    }

    /** Shows the rest of a reply that is still writing itself out. */
    private fun finishTyping() {
        val now = typing ?: return
        typing = null
        handler.removeCallbacks(typeTick)
        for (index in now.block until now.steps.size) {
            now.steps[index].first.visibility = View.VISIBLE
            now.steps[index].second.text = now.texts[index]
        }
        now.fold?.end?.invoke()
    }

    /** A tap on a reply that is still writing itself out shows the rest at once. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val now = typing
        if (now != null && event.actionMasked == MotionEvent.ACTION_DOWN) {
            val box = Rect()
            if (now.bubble.getGlobalVisibleRect(box) && box.contains(event.rawX.toInt(), event.rawY.toInt())) finishTyping()
        }
        return super.dispatchTouchEvent(event)
    }

    /** Copies the prompt for a new Arena chat: where the handoff is, what to do, and the address and token of that chat. */
    private fun copyPrompt(of: Int) {
        val words = try { Connection.prompt(this, of) } catch (_: Exception) { null }
        if (words != null) {
            Connection.put(this, "Blossom Bridge new Arena prompt", words)
            if (of > 0) ChatService.useSeveralChats(this)
        }
        Toast.makeText(this, if (words != null) ChatUi.promptCopied(of) else "Bridge not connected yet", if (words != null) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    /** Copies the address and the token of this chat for pasting into Arena. Neither is shown on screen. */
    private fun copyConnection() {
        val copied = Connection.copy(this, changed = true)
        Toast.makeText(this, if (copied) Connection.copiedWords(this) else "Bridge not connected yet", if (copied) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private fun buildSearchBar(): View {
        searchBar = row().apply { background = bg(c.surface, 22, true); setPadding(dp(4), 0, dp(2), 0); visibility = View.GONE }
        searchBar.addView(icon(IconDrawable.Kind.SEARCH, c.muted, "Search").apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(36), dp(40)))
        searchInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            hint = "Search the chat"; textSize = 15f; maxLines = 1
            setTextColor(c.ink); setHintTextColor(c.muted); background = null
            highlightColor = c.accentSoft
            textCursorDrawable?.setTint(c.accent)
            setPadding(dp(2), dp(8), dp(6), dp(8))
            filters = arrayOf(InputFilter.LengthFilter(80))
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    runSearch(keepPlace = false)
                    // The other chats are looked through once the fingers rest.
                    handler.removeCallbacks(lookElsewhere)
                    if (searchQuery().length < 2) show(elsewhere, false) else handler.postDelayed(lookElsewhere, 250)
                }
            })
        }
        searchBar.addView(searchInput, LinearLayout.LayoutParams(0, -2, 1f))
        searchCount = label("", 12f, c.muted).apply { maxLines = 1; setPadding(0, 0, dp(2), 0) }
        searchBar.addView(searchCount)
        searchBar.addView(icon(IconDrawable.Kind.UP, c.accent, "Older match").apply { setOnClickListener { stepSearch(-1) } },
            LinearLayout.LayoutParams(dp(38), dp(40)))
        searchBar.addView(icon(IconDrawable.Kind.DOWN, c.accent, "Newer match").apply { setOnClickListener { stepSearch(1) } },
            LinearLayout.LayoutParams(dp(38), dp(40)))
        searchBar.addView(icon(IconDrawable.Kind.CLOSE, c.muted, "Close search").apply { setOnClickListener { closeSearch() } },
            LinearLayout.LayoutParams(dp(38), dp(40)))
        return searchBar
    }

    private fun openSearch() {
        // Search looks through the whole chat, so the older messages have to be there.
        buildEarlier(Int.MAX_VALUE)
        show(searchBar, true)
        showKeyboard(searchInput)
    }

    private fun closeSearch() {
        show(searchBar, false); show(elsewhere, false)
        // Clearing the field removes every mark through the text watcher.
        searchInput.text.clear()
        input.requestFocus()
    }

    private fun searchQuery() = searchInput.text.toString().trim()

    /** Marks every place the search text occurs. Returns true when this view has one. */
    private fun mark(view: TextView, query: String, current: Boolean): Boolean {
        val text = view.text
        val ranges = ChatUi.matches(text.toString(), query)
        val marked = text is Spanned && text.getSpans(0, text.length, SearchSpan::class.java).isNotEmpty()
        if (ranges.isEmpty() && !marked) return false
        val styled = SpannableString(text)
        styled.getSpans(0, styled.length, SearchSpan::class.java).forEach(styled::removeSpan)
        ranges.forEach {
            styled.setSpan(SearchSpan(if (current) c.searchCurrent else c.searchHit, c.searchInk), it.first, it.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.text = styled
        return ranges.isNotEmpty()
    }

    /**
     * Finds the messages that contain the search text and marks them. A new search starts at the newest
     * match; when the chat merely changed ([keepPlace]) the reader stays on the match they were on.
     */
    private fun runSearch(keepPlace: Boolean) {
        val query = searchQuery()
        val previous = searchHits.getOrNull(searchIndex)
        searchHits.clear()
        rows.filterTo(searchHits) { row -> row.searchable.any { ChatUi.matches(it.text.toString(), query).isNotEmpty() } }
        searchIndex = if (keepPlace && previous != null && previous in searchHits) searchHits.indexOf(previous) else searchHits.lastIndex
        showSearch(scrollToMatch = !keepPlace)
    }

    private fun stepSearch(step: Int) {
        if (searchHits.isEmpty()) return
        searchIndex = (searchIndex + step + searchHits.size) % searchHits.size
        showSearch(scrollToMatch = true)
    }

    private fun showSearch(scrollToMatch: Boolean) {
        val query = searchQuery()
        val current = searchHits.getOrNull(searchIndex)
        rows.forEach { row -> row.searchable.forEach { mark(it, query, row === current) } }
        setText(searchCount, if (query.isEmpty()) "" else ChatUi.searchCount(searchIndex, searchHits.size))
        if (current == null || !scrollToMatch) return
        // A match inside a folded reply is of no use while it is hidden.
        current.open?.invoke()
        stickToBottom = false
        val target = current.searchable.first { ChatUi.matches(it.text.toString(), query).isNotEmpty() }
        val offset = ChatUi.matches(target.text.toString(), query).first().first
        scroll.post {
            val layout = target.layout
            val line = layout?.getLineForOffset(offset) ?: 0
            val area = Rect(0, layout?.getLineTop(line) ?: 0, target.width, layout?.getLineBottom(line) ?: target.height)
            content.offsetDescendantRectToMyCoords(target, area)
            scroll.smoothScrollTo(0, maxOf(0, area.top - scroll.height / 3))
            updateJump()
        }
    }

    /**
     * The app's own pop-up list: a rounded card in the chat colours, one line per choice with a drawn icon.
     * It opens under [anchor], or above it when there is no room below (the + button, a message low on screen).
     */
    /** [inset] is how far inside its touch area the button that opens the list draws its circle. */
    private fun showList(anchor: View, alignEnd: Boolean, offered: List<Choice?>, inset: Int = 0) {
        val choices = offered.filterNotNull()
        openList?.dismiss()
        val card = col().apply {
            background = bg(c.surface, 16).apply { setStroke(dp(1), tint(c.muted, 90)) }; setPadding(dp(4), dp(4), dp(4), dp(4))
            minimumWidth = dp(168); elevation = dp(10).toFloat()
            outlineAmbientShadowColor = if (dark) Color.BLACK else c.accent
            outlineSpotShadowColor = if (dark) Color.BLACK else c.accent
        }
        // Room around the card, so its shadow is not cut off at the edge of the pop-up.
        val room = dp(12)
        val frame = FrameLayout(this).apply {
            setPadding(room, room, room, room); clipToPadding = false
            addView(card, FrameLayout.LayoutParams(-2, -2))
        }
        val list = PopupWindow(frame, -2, -2, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); isOutsideTouchable = true
            // Back and a tap outside still close it, and the keyboard stays where it is.
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        list.setOnDismissListener { if (openList === list) openList = null }
        for (choice in choices) {
            val line = row().apply {
                minimumHeight = dp(48); setPadding(dp(6), dp(4), dp(12), dp(4))
                background = RippleDrawable(ColorStateList.valueOf(tint(c.accent, 46)), null, bg(Color.WHITE, 12))
                isClickable = true; isFocusable = true
            }
            line.addView(ImageView(this).apply {
                setImageDrawable(IconDrawable(choice.icon, c.accent, dp(2).toFloat())); background = oval(c.accentSoft)
            }, LinearLayout.LayoutParams(dp(32), dp(32)))
            val switch = choice.on?.let { PillSwitch(this, it, c.send, c.line) }
            // In a line with a switch the words take up the slack. A bare spacer view would stretch the menu across the screen.
            line.addView(label(choice.text, 15f), LinearLayout.LayoutParams(if (switch == null) -2 else 0, -2, if (switch == null) 0f else 1f).apply { marginStart = dp(10) })
            if (switch != null) {
                line.addView(switch, LinearLayout.LayoutParams(dp(40), dp(24)).apply { marginStart = dp(14) })
                line.contentDescription = "${choice.text}, " + if (switch.on) "on" else "off"
            }
            line.press {
                if (switch == null) { list.dismiss(); choice.run() }
                else {
                    // The knob is seen to move before the screen takes its new colours.
                    line.isClickable = false
                    switch.flip(!switch.on)
                    handler.postDelayed({ list.dismiss(); choice.run() }, 180)
                }
            }
            card.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        // The part of the window that is not under the keyboard or the system bars.
        val free = Rect().also(anchor::getWindowVisibleDisplayFrame)
        frame.measure(
            View.MeasureSpec.makeMeasureSpec(free.width(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(free.height(), View.MeasureSpec.AT_MOST),
        )
        val width = frame.measuredWidth; val height = frame.measuredHeight
        val at = IntArray(2).also(anchor::getLocationInWindow)
        val gap = dp(4) - room - inset
        val x = (if (alignEnd) at[0] + anchor.width - inset - width + room else at[0] + inset - room)
            .coerceIn(free.left, maxOf(free.left, free.right - width))
        val below = at[1] + anchor.height + gap
        val above = at[1] - height - gap
        val y = when {
            below + height <= free.bottom -> below
            above >= free.top -> above
            else -> free.top + (free.height() - height) / 2
        }
        openList = list
        list.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
    }

    private fun showMenu(anchor: View) {
        showList(anchor, true, listOf(
            Choice(IconDrawable.Kind.SETTINGS, "Settings") { startActivity(Intent(this, SettingsActivity::class.java)) },
            Choice(IconDrawable.Kind.STAR, "Starred messages") { showStars() },
            Choice(IconDrawable.Kind.MOON, "Dark mode", dark) {
                saveDraft()
                getSharedPreferences("settings", MODE_PRIVATE).edit().putString(Look.KEY, if (dark) Look.DAY else Look.NIGHT).apply()
                recreate()
            },
        ), dp(6))
    }

    private fun showAddMenu(anchor: View) {
        showList(anchor, false, listOf(
            Choice(IconDrawable.Kind.FILE, "Attach files") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, 27)
            },
            if (clipboardHasPicture()) Choice(IconDrawable.Kind.PICTURE, "Paste a picture") { pastePicture() } else null,
            Choice(IconDrawable.Kind.SAVED, "Saved prompts") { showSavedPrompts() },
            Choice(IconDrawable.Kind.URGENT, if (urgentOn) "Remove the urgent mark" else "Mark the next message urgent") {
                urgentOn = !urgentOn; updateComposer()
            },
        ), dp(6))
    }

    /**
     * Task card above the typing box. Closed, it is one bar: the progress ring, the current step and what
     * comes next. Open, the bar turns into a plain header and the steps unfold under it, each named once.
     */
    /** A phone-only overview. Other agents still cannot read another chat's task details. */
    private fun renderTogetherTasks() {
        val now = System.currentTimeMillis()
        val sides = ChatService.sides.take(ChatUi.CHATS)
        val presences = sides.map { ChatUi.presence(now, it.lastAgentSeenMs, it.agentState) }
        val plan = TeamPlan.current(this)
        val visible = plan != null || sides.any { it.lastAgentSeenMs > 0L }
        val key = "shared:$plan:$visible:$tasksExpanded:$compact:" + sides.mapIndexed { i, side ->
            "${presences[i]}:${side.agentMessage}:${side.agentTasks}:${side.agentStepMs}:${side.lastAgentSeenMs / 60_000L}:${now / 60_000L}"
        }.joinToString("|")
        if (key == lastTaskKey) return
        lastTaskKey = key
        taskCard.removeAllViews()
        show(taskCard, visible)
        if (!visible) { lastProgress = 0f; return }
        val active = presences.count { it == ChatUi.Presence.WORKING || it == ChatUi.Presence.LISTENING }
        val expanded = tasksExpanded && !compact
        val panel = col()
        val head = row().apply { setPadding(dp(14), dp(12), dp(10), dp(12)); minimumHeight = dp(48) }
        if (plan == null) {
            lastProgress = 0f
            head.addView(label("Agents · $active active", 14f, c.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            val tasks = plan.tasks()
            val done = tasks.count { it.state == "done" }
            val share = done / tasks.size.toFloat()
            head.addView(ProgressRing(this, c.chip, c.accent, c.ink).apply {
                contentDescription = "$done of ${tasks.size} steps done"
                show(lastProgress, share, tasks.count { it.state == "active" } / tasks.size.toFloat(), ChatUi.taskProgress(tasks))
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            lastProgress = share
            val words = col().apply { setPadding(dp(11), 0, dp(4), 0) }
            words.addView(label(plan.title, 14.5f, c.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            words.addView(label(ChatUi.planLine(plan), 12.5f, c.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            head.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        }
        head.addView(icon(IconDrawable.Kind.DOWN, c.muted, if (expanded) "Hide agent progress" else "Show agent progress").apply {
            rotation = if (expanded) 180f else 0f
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        head.contentDescription = (if (plan == null) "Agents: $active active. " else "Plan: ${plan.title}. ${ChatUi.planLine(plan)}. ") + if (expanded) "Hide progress" else "Show progress"
        head.press {
            if (compact) {
                tasksExpanded = true
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
            } else tasksExpanded = !tasksExpanded
            getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("steps_open", tasksExpanded).apply()
            lastTaskKey = ""
            renderTogetherTasks()
        }
        panel.addView(head)
        if (expanded && plan != null) panel.addView(planSteps(plan))
        val lastShown = if (plan == null) sides.lastIndex else sides.indexOfLast { it.lastAgentSeenMs > 0L }
        if (expanded) sides.forEachIndexed { index, side ->
            if (plan != null && side.lastAgentSeenMs == 0L) return@forEachIndexed
            val presence = presences[index]
            val text = when (presence) {
                ChatUi.Presence.WORKING -> {
                    val step = ChatUi.currentStep(side.agentState, side.agentTasks, side.agentMessage)
                    val progress = if (step.isBlank()) "Working" else "Working · $step"
                    val duration = if (side.agentStepMs > 0L) " · ${ChatUi.waited(now - side.agentStepMs)}" else ""
                    "$progress$duration · last seen ${ChatUi.ago(now, side.lastAgentSeenMs)}"
                }
                ChatUi.Presence.LISTENING -> "Listening · last seen ${ChatUi.ago(now, side.lastAgentSeenMs)}"
                ChatUi.Presence.AWAY -> "No recent contact · last seen ${ChatUi.ago(now, side.lastAgentSeenMs)}"
                ChatUi.Presence.NEVER -> "Not connected yet"
            }
            panel.addView(label("Agent ${index + 1} · $text", 12.5f, c.ink).apply {
                setPadding(dp(14), dp(4), dp(14), dp(if (index == lastShown) 12 else 6))
            })
        }
        panel.addView(View(this).apply { setBackgroundColor(c.line) }, LinearLayout.LayoutParams(-1, dp(1)))
        taskCard.addView(panel, LinearLayout.LayoutParams(-1, -2))
    }

    /** The steps of the shared plan, each with who does it, and at the end the way to put a plan away. */
    private fun planSteps(plan: TeamPlan): View {
        val list = col().apply { setPadding(dp(6), dp(2), dp(14), dp(4)) }
        var current: View? = null
        plan.steps.forEach { step ->
            val item = row().apply { setPadding(0, dp(5), 0, dp(5)) }
            item.addView(View(this).apply { if (step.state == "active") background = bg(c.accent, 2) },
                LinearLayout.LayoutParams(dp(3), dp(16)).apply { marginEnd = dp(5) })
            item.addView(label(step.text, 13f, if (step.state == "done") c.muted else c.ink, step.state == "active").apply {
                if (step.state == "done") paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val who = if (step.agent == 0) "Free" else ChatUi.agentLabel(step.agent)
            item.addView(label(who, 11.5f, if (step.state == "active") c.accent else c.muted, step.state == "active").apply { setPadding(dp(8), 0, 0, 0) })
            item.contentDescription = when (step.state) { "done" -> "Done: "; "active" -> "In progress: "; else -> "To do: " } + step.text + ", " + who
            if (step.state == "active" && current == null) current = item
            list.addView(item)
        }
        val away = label("Put this plan away", 12.5f, c.accent, true).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(44); setPadding(dp(14), 0, dp(14), 0)
            press { TeamPlan.clear(this@MainActivity); lastTaskKey = ""; renderTogetherTasks() }
        }
        val steps = CappedScroll(this, dp(150)).apply { isVerticalScrollBarEnabled = false; softEdges(this); addView(list) }
        current?.let { item -> steps.post { steps.scrollTo(0, maxOf(0, item.top - dp(56))) } }
        return col().apply {
            val edge = { LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(14), 0, dp(14), dp(6)) } }
            addView(View(this@MainActivity).apply { setBackgroundColor(c.line) }, edge())
            addView(steps, LinearLayout.LayoutParams(-1, -2))
            // Below the steps, not among them: it stays in sight when the plan is long.
            addView(away, LinearLayout.LayoutParams(-2, -2))
            addView(View(this@MainActivity).apply { setBackgroundColor(c.line) }, edge())
        }
    }

    private fun renderTasks(working: Boolean) {
        if (shared) { renderTogetherTasks(); return }
        val tasks = if (working) ChatService.agentTasks else emptyList()
        // The card counts the minutes of the current step, so it is drawn again when the minute changes.
        val running = if (working && ChatService.agentStepMs > 0L) System.currentTimeMillis() - ChatService.agentStepMs else 0L
        val key = "$working:${ChatService.agentMessage}:$tasksExpanded:$compact:$tasks:${running / 60_000L}"
        if (key == lastTaskKey) return
        lastTaskKey = key
        taskCard.removeAllViews()
        show(taskCard, working)
        if (!working) { lastProgress = 0f; listWasShown = null; return }
        val headline = ChatUi.taskHeadline(tasks, ChatService.agentMessage, running)
        val listShown = tasks.isNotEmpty() && tasksExpanded && !compact
        val toggled = turnChevron && listWasShown != null && listWasShown != listShown
        turnChevron = false
        listWasShown = listShown
        val done = tasks.count { it.state == "done" }
        val panel = col()
        val head = row().apply { setPadding(dp(14), dp(12), dp(8), dp(12)); minimumHeight = dp(48) }
        // Only the ring: it carries the count, and her picture is already at the top of the screen.
        val ring = if (tasks.isEmpty()) null else ProgressRing(this, c.chip, c.accent, c.ink)
        if (ring != null) {
            val finished = headline.label == "DONE"
            val share = if (finished) 1f else done / tasks.size.toFloat()
            val active = if (!finished && tasks.any { it.state == "active" }) 1f / tasks.size else 0f
            ring.contentDescription = if (finished) "All steps finished" else "$done of ${tasks.size} steps done"
            ring.show(lastProgress, share, active, ChatUi.taskProgress(tasks))
            head.addView(ring, LinearLayout.LayoutParams(dp(40), dp(40)))
            lastProgress = share
        } else lastProgress = 0f
        val words = col().apply { setPadding(if (ring == null) 0 else dp(11), 0, dp(4), 0) }
        if (listShown) {
            // The steps are listed right below, so the header only counts them.
            words.addView(label("Tasks", 14.5f, c.ink, true))
        } else {
            words.addView(label(headline.label, 10.5f, c.accent, true).apply { letterSpacing = .08f })
            words.addView(label(headline.title, 14.5f, c.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (headline.detail.isNotEmpty()) {
                words.addView(label(headline.detail, 12.5f, c.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }
        }
        head.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        head.contentDescription = "Agent working: ${headline.title}"
        if (tasks.isNotEmpty()) {
            // The arrow points down while the list is closed and turns to point up once it is open.
            val turned = if (listShown) 180f else 0f
            head.addView(icon(IconDrawable.Kind.DOWN, c.muted, if (listShown) "Hide steps" else "Show steps").apply {
                rotation = if (toggled) 180f - turned else turned
                if (toggled) animate().rotation(turned).setDuration(200).start()
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
            head.press {
                if (compact) {
                    // With the keyboard up there is no room for the steps: the tap puts it away and opens them.
                    tasksExpanded = true
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
                } else {
                    tasksExpanded = !tasksExpanded
                }
                getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("steps_open", tasksExpanded).apply()
                turnChevron = true
                renderTasks(true)
            }
        }
        panel.addView(head)
        if (listShown) {
            // The text of every step starts where the ring starts; the bar of the current one sits before it.
            val list = col().apply { setPadding(dp(6), dp(2), dp(14), 0) }
            var current: View? = null
            tasks.forEach { task ->
                val item = row().apply { setPadding(0, dp(5), 0, dp(5)) }
                // A rose bar marks the step being worked on. Nothing here looks like a button.
                item.addView(View(this).apply { if (task.state == "active") background = bg(c.accent, 2) },
                    LinearLayout.LayoutParams(dp(3), dp(16)).apply { marginEnd = dp(5) })
                item.addView(label(task.text, 13f, if (task.state == "done") c.muted else c.ink, task.state == "active").apply {
                    // Finished steps are crossed out, so the list reads like a checklist.
                    if (task.state == "done") paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                }, LinearLayout.LayoutParams(0, -2, 1f))
                item.contentDescription = when (task.state) { "done" -> "Done: "; "active" -> "In progress: "; else -> "To do: " } + task.text
                if (task.state == "active" && current == null) current = item
                list.addView(item)
            }
            list.addView(label(ChatUi.workingHint(running), 11.5f, c.muted).apply { setPadding(dp(8), dp(6), 0, 0) })
            // Four steps show at once; the rest scroll inside the card.
            val steps = CappedScroll(this, dp(112)).apply { isVerticalScrollBarEnabled = false; softEdges(this); addView(list) }
            panel.addView(View(this).apply { setBackgroundColor(c.line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(14), 0, dp(14), dp(2)) })
            panel.addView(steps, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            current?.let { item -> steps.post { steps.scrollTo(0, maxOf(0, item.top - dp(56))) } }
            if (toggled) { steps.alpha = 0f; steps.animate().alpha(1f).setDuration(200).start() }
        }
        panel.addView(View(this).apply { setBackgroundColor(c.line) }, LinearLayout.LayoutParams(-1, dp(1)))
        taskCard.addView(panel, LinearLayout.LayoutParams(-1, -2))
    }

    /** Saves one message from you, optionally as an answer to an earlier message, and shows it at once. */
    private fun post(text: String, replyTo: Long): Boolean = try {
        val inbox = ChatService.sharedInbox(this, chat)
        // A quoted message can have been trimmed from a full inbox in the meantime; the answer is still sent.
        val parts = ChatUi.parts(text)
        parts.forEachIndexed { index, part ->
            inbox.add("user", part, urgentOn, replyTo = if (index == 0 && rows.any { it.id == replyTo }) replyTo else 0L)
        }
        if (parts.size > 1) Toast.makeText(this, "Sent in ${parts.size} parts", Toast.LENGTH_SHORT).show()
        urgentOn = false
        quoting = null
        updateComposer()
        stickToBottom = true
        lastRevision = inbox.revision
        render(inbox)
        true
    } catch (e: Exception) {
        Toast.makeText(this, e.message ?: "Could not send", Toast.LENGTH_SHORT).show()
        false
    }

    private fun send() {
        val text = input.text.toString().trim()
        val edit = editing
        if (edit != null) { if (text.isNotEmpty()) saveEdit(edit, text); return }
        if (text.isEmpty() || !post(text, quoting?.id ?: 0L)) return
        input.text.clear()
        input.requestFocus()
        updateComposer()
        saveDraft()
    }
    private fun saveDraft() {
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString(ChatUi.chatKey("draft", chat), editing?.draft ?: input.text.toString()).apply()
    }

    private fun clipboard() = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager

    /** Looks only at what kind of thing was copied, never at the content itself. */
    private fun clipboardHasPicture(): Boolean =
        runCatching { clipboard().primaryClipDescription?.hasMimeType("image/*") == true }.getOrDefault(false)

    private fun pastePicture() {
        val clip = runCatching { clipboard().primaryClip }.getOrNull()
        val uri = (0 until (clip?.itemCount ?: 0)).firstNotNullOfOrNull { clip?.getItemAt(it)?.uri }
        if (uri == null) { Toast.makeText(this, "There is no picture on the clipboard", Toast.LENGTH_SHORT).show(); return }
        attach(listOf(uri), pictureOnly = true)
    }

    /**
     * Copies the files the user chose (picked, pasted, or put in by the keyboard) into the app's attachment
     * store and announces each in the chat, in the order they were chosen. [keep] is held until the copies
     * are done, because access to pasted content ends when the object that delivered it is released.
     */
    private fun attach(chosen: List<android.net.Uri>, pictureOnly: Boolean, keep: Any? = null) {
        val uris = chosen.take(MAX_ATTACH_AT_ONCE)
        Thread {
            var attached = 0
            var problem: String? = null
            try {
                val inbox = ChatService.sharedInbox(this, chat)
                val store = AttachmentStore(this)
                val chat = chat
                for (uri in uris) {
                    try {
                        require(!pictureOnly || contentResolver.getType(uri)?.startsWith("image/") == true) { "that is not a picture" }
                        // Allocate and save before announcing it in the inbox.
                        val attachmentId = store.allocateId()
                        val meta = store.save(uri, attachmentId, if (pictureOnly) "pasted-picture" else "attachment", chat)
                        try {
                            val text = "Attachment: ${meta.getString("name")} (${meta.getInt("size")} bytes). Download with GET /attachments/read?id=$attachmentId"
                            inbox.add("user", text)
                        } catch (e: Exception) {
                            store.delete(attachmentId)
                            throw e
                        }
                        attached++
                    } catch (e: Exception) {
                        problem = e.message ?: "could not read it"
                    }
                }
                val said = ChatUi.attachNotice(attached, uris.size, chosen.size, pictureOnly, problem)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    if (attached > 0) { stickToBottom = true; lastRevision = inbox.revision; render(inbox) }
                    Toast.makeText(this, said, if (attached == chosen.size) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Attachment failed: ${e.message}", Toast.LENGTH_LONG).show() }
            } finally {
                java.lang.ref.Reference.reachabilityFence(keep)
            }
        }.start()
    }

    @Deprecated("Uses Android document picker for the files the user selects")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 27 || resultCode != RESULT_OK || data == null) return
        // Several files arrive as a clip, a single one as plain data.
        val clip = data.clipData
        val picked = if (clip != null) (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        if (picked.isNotEmpty()) attach(picked, pictureOnly = false)
    }
    override fun onResume() {
        super.onResume()
        if (ChatService.historyCleared) { ChatService.historyCleared = false; recreate(); return }
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        val stale = Look.dark(this) != dark || Shade.chosen(this) != shade ||
            settings.getBoolean(ChatUi.KEY_LIVING_HEADER, true) != livingHeader ||
            settings.getBoolean(ChatUi.KEY_HEADER_PETALS, true) != headerPetals || settings.getBoolean(ChatUi.KEY_REPLY_BUBBLES, false) == plainReplies ||
            settings.getString(ChatUi.KEY_TEXT_SIZE, null) != textChoice ||
            settings.getBoolean(ChatUi.KEY_SENDER_LABELS, false) != senderLabels ||
            settings.getBoolean(ChatUi.KEY_ROOMY_TEXT, false) != roomyText ||
            settings.getBoolean(ChatUi.KEY_BOLD_TEXT, false) != boldText ||
            settings.getBoolean(ChatUi.KEY_HIGH_CONTRAST, false) != highContrast || chat != ChatService.current
        if (stale) { recreate(); return }
        resumed = true
        showsChat()
    }
    /** Back on the chat itself asks first, in the app's own look. Only Exit closes the screen; the bridge keeps running. */
    private fun askToLeave() {
        val (dialog, card) = promptPanel("Leave the app?")
        val words = if (ChatService.state == "Stopped") "The bridge is stopped." else "The bridge keeps running, so your agents can still write to you."
        card.addView(label(words, 14f, c.muted).apply { setLineSpacing(0f, 1.15f); setPadding(0, dp(8), 0, dp(16)) })
        val buttons = row()
        buttons.addView(promptButton("Stay") { dialog.dismiss() }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(promptButton("Exit", primary = true) { dialog.dismiss(); finish() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        card.addView(buttons)
        showPromptPanel(dialog, card)
    }
    @Deprecated("Back closes transient UI before asking to leave the chat")
    override fun onBackPressed() {
        if (wheel != null) {
            closeWheel()
        } else if (searchBar.visibility == View.VISIBLE) {
            closeSearch()
        } else {
            askToLeave()
        }
    }
    override fun onPause() { voice?.cancel(); ChatService.chatVisible = false; handler.removeCallbacks(tick); closeWheel(); finishTyping(); resumed = false; syncHeaderAnimation(); handler.removeCallbacks(addEarlier); saveDraft(); saveReadingPosition(); super.onPause() }
    override fun onDestroy() { openList?.dismiss(); chatSheet?.dismiss(); voice?.close(); aloud.close(); thumbnails.shutdownNow(); super.onDestroy() }
}
