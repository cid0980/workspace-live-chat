package com.cid0980.workspacechat

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** The panel for what another app shares into Blossom Bridge: it says what is shared and asks for the chat. */
class ShareActivity : Activity() {
    private var busy = false
    private lateinit var note: TextView

    private fun dp(n: Int) = (resources.displayMetrics.density * n + .5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatNames.load(this)
        val dark = Look.dark(this)
        val c = Palette(dark, shade = Shade.chosen(this))
        fun words(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        val round = dp(26).toFloat()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(c.surface); cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f) }
            setPadding(dp(18), dp(18), dp(18), dp(14))
            isClickable = true
        }
        card.addView(words("Share to a chat", 19f, c.ink, true).apply { typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD) })
        note = words(what(), 13f, c.muted).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4), 0, dp(8)) }
        card.addView(note)
        for (chat in 0..ChatUi.TOGETHER) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60); setPadding(dp(2), dp(6), dp(2), dp(6))
                background = RippleDrawable(
                    ColorStateList.valueOf(Color.argb(44, Color.red(c.accent), Color.green(c.accent), Color.blue(c.accent))), null,
                    GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14).toFloat() },
                )
                setOnClickListener {
                    if (busy) return@setOnClickListener
                    busy = true
                    Buzz.tap(it)
                    note.text = "Sending to ${ChatUi.chatName(chat)}…"
                    Thread { deliver(chat) }.start()
                }
            }
            val face = BitmapFactory.decodeResource(resources, headerPortraitForChat(chat), BitmapFactory.Options().apply { inSampleSize = 2 })
            row.addView(View(this).apply {
                background = PortraitDrawable(face, c.line, dp(1).toFloat())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(words(ChatUi.chatName(chat), 15.5f, c.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            // A chat with a name of its own still says which one it is.
            val under = if (chat == ChatUi.TOGETHER) "All your agents read it" else if (ChatNames.own(chat) != null) ChatUi.chatNumber(chat) else ""
            if (under.isNotEmpty()) names.addView(words(under, 12.5f, c.muted))
            row.addView(names, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(13) })
            if (chat > 0) card.addView(View(this).apply { setBackgroundColor(c.line) }, LinearLayout.LayoutParams(-1, dp(1)))
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        card.addView(words("Cancel", 14f, c.accent, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(48)
            background = GradientDrawable().apply { setColor(c.accentSoft); cornerRadius = dp(14).toFloat() }
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        // The app that shared stays in sight above the panel; a tap there takes the share back.
        val page = FrameLayout(this).apply { setOnClickListener { if (!busy) finish() } }
        page.addView(ScrollView(this).apply { addView(card) }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(page)
        window.navigationBarColor = c.surface
        window.statusBarColor = Color.TRANSPARENT
        if (!dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    private fun sharedText(): String = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        ?: intent.getStringExtra(Intent.EXTRA_HTML_TEXT)).orEmpty().trim()

    /** Only what another app opened for this one. A file: address could name one of the app's own files, its token among them. */
    private fun sharedFiles(): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtraCompat(Intent.EXTRA_STREAM))
        Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtraCompat(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }

    private fun what(): String {
        val files = sharedFiles().size
        val text = sharedText().replace(Regex("\\s+"), " ")
        return listOf(if (files == 0) "" else if (files == 1) "1 file" else "$files files", text).filter { it.isNotEmpty() }
            .joinToString(" · ").ifEmpty { "There is nothing in this share that the app can take" }
    }

    private fun deliver(chat: Int) {
        val inbox = ChatService.sharedInbox(applicationContext, chat)
        var delivered = 0
        var failure: String? = null
        try {
            ChatUi.parts(sharedText().take(ChatUi.MAX_TYPED)).forEach { inbox.add("user", it); delivered++ }
            val store = AttachmentStore(applicationContext)
            sharedFiles().forEach { uri ->
                val meta = store.save(uri, store.allocateId(), "shared attachment", chat)
                val name = meta.optString("name", "attachment").replace(Regex("[\\r\\n\\t]"), " ").take(120)
                inbox.add("user", "Attachment: $name (${meta.getLong("size")} bytes). Download with GET /attachments/read?id=${meta.getLong("id")}")
                delivered++
            }
            if (delivered == 0) failure = "Nothing shareable was received"
        } catch (error: Exception) {
            failure = error.message ?: "Could not share this item"
        }
        if (delivered > 0) {
            runCatching { startForegroundService(Intent(this, ChatService::class.java)) }
        }
        runOnUiThread {
            Toast.makeText(this, failure ?: "Shared to ${ChatUi.chatName(chat)}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableExtraCompat(key: String): Uri? = getParcelableExtra(key)

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableArrayListExtraCompat(key: String): ArrayList<Uri>? = getParcelableArrayListExtra(key)
}
