package com.cid0980.workspacechat

import android.content.Context

/** Names the user gave to chats. They are kept on the phone: agents only ever hear the chat's number. */
internal object ChatNames {
    const val MAX_CHARS = 18
    private val names = arrayOfNulls<String>(ChatUi.TOGETHER + 1)

    fun own(chat: Int): String? = names.getOrNull(chat)

    private fun key(chat: Int) = "chat_name_$chat"

    /** Reads the names, and the phone's way of writing the time. */
    fun load(context: Context) {
        ChatUi.hours24 = android.text.format.DateFormat.is24HourFormat(context)
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        for (chat in names.indices) names[chat] = prefs.getString(key(chat), null)?.ifBlank { null }
    }

    /** An empty name gives the chat its number back. */
    fun save(context: Context, chat: Int, name: String) {
        val clean = name.replace(Regex("\\s+"), " ").trim().take(MAX_CHARS).trim()
        val edit = context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
        if (clean.isEmpty() || clean == ChatUi.chatNumber(chat)) edit.remove(key(chat)) else edit.putString(key(chat), clean)
        edit.apply()
        load(context)
    }
}
