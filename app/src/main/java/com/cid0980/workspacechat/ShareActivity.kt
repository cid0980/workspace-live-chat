package com.cid0980.workspacechat

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/** Explicit destinations for content shared into Blossom Bridge. */
class ShareActivity : Activity() {
    private val targets = listOf("Chat 1", "Chat 2", "Chat 3", "Together")
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rows = ListView(this).apply {
            adapter = ArrayAdapter(this@ShareActivity, android.R.layout.simple_list_item_1, targets)
            setPadding(16, 0, 16, 12)
            setOnItemClickListener { _, _, position, _ ->
                if (!busy) {
                    busy = true
                    Thread { deliver(position) }.start()
                }
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@ShareActivity).apply {
                text = "Share to…"
                textSize = 20f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(24, 20, 24, 12)
            })
            addView(rows, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(content)
    }

    private fun deliver(chat: Int) {
        val inbox = ChatService.sharedInbox(applicationContext, chat)
        var delivered = 0
        var failure: String? = null
        try {
            val intent = intent
            val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: intent.getStringExtra(Intent.EXTRA_HTML_TEXT)).orEmpty().trim()
            if (text.isNotEmpty()) {
                inbox.add("user", text.take(2000))
                delivered++
            }
            val streams = when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtraCompat(Intent.EXTRA_STREAM))
                Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtraCompat(Intent.EXTRA_STREAM).orEmpty()
                else -> emptyList()
            }.filter { it.scheme == "content" || it.scheme == "file" }
            streams.forEach { uri ->
                val id = AttachmentStore(applicationContext).allocateId()
                val meta = AttachmentStore(applicationContext).save(uri, id, "shared attachment", chat)
                val name = meta.optString("name", "attachment").replace(Regex("[\\r\\n\\t]"), " ").take(120)
                inbox.add("user", "Attachment: $name (${meta.getLong("size")} bytes). Download with GET /attachments/read?id=$id")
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
            Toast.makeText(this, failure ?: "Shared to ${targets[chat]}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableExtraCompat(key: String): Uri? = getParcelableExtra(key)

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableArrayListExtraCompat(key: String): ArrayList<Uri>? = getParcelableArrayListExtra(key)
}
