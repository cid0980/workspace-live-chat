package com.cid0980.workspacechat

import android.content.Context
import org.json.JSONObject

/**
 * What a chat's agent has said about its Arena session: how many tool calls it has made. The app cannot see
 * that by itself, so it keeps the last number the agent sent and when. Every answer to an agent carries it
 * back with the time the agent should still be listening, so a long session cannot forget either.
 */
internal object Session {
    const val DEFAULT_LIMIT = 250
    /** A count older than this is asked for again. */
    const val STALE_MS = 10 * 60_000L
    private const val MAX_CALLS = 10_000

    data class Tools(val used: Int, val limit: Int, val atMs: Long)

    private fun prefs(context: Context) = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    fun tools(context: Context, chat: Int): Tools? {
        val prefs = prefs(context)
        val used = prefs.getInt(ChatUi.chatKey("used", chat), -1)
        if (used < 0) return null
        return Tools(used, prefs.getInt(ChatUi.chatKey("limit", chat), DEFAULT_LIMIT), prefs.getLong(ChatUi.chatKey("at", chat), 0L))
    }

    /** Reads "tool_calls" (and "tool_limit") from a request and keeps it. Returns the new count, or null if none came. */
    fun report(context: Context, chat: Int, body: JSONObject, now: Long): Tools? {
        if (!body.has("tool_calls")) return null
        val used = whole(body, "tool_calls", 0)
        val limit = if (body.has("tool_limit")) whole(body, "tool_limit", 1) else tools(context, chat)?.limit ?: DEFAULT_LIMIT
        prefs(context).edit().putInt(ChatUi.chatKey("used", chat), used).putInt(ChatUi.chatKey("limit", chat), limit)
            .putLong(ChatUi.chatKey("at", chat), now).apply()
        return Tools(used, limit, now)
    }

    private fun whole(body: JSONObject, name: String, least: Int): Int {
        val value = body.opt(name)
        require(value is Int && value in least..MAX_CALLS) { "$name is a whole number from $least to $MAX_CALLS" }
        return value
    }

    fun clear(context: Context, chat: Int) {
        prefs(context).edit().remove(ChatUi.chatKey("used", chat)).remove(ChatUi.chatKey("limit", chat)).remove(ChatUi.chatKey("at", chat)).apply()
    }

    /** The "session" object of an answer. [listenUntil] is 0 while the user has not written yet. */
    fun words(tools: Tools?, listenUntil: Long, now: Long, clock: (Long) -> String): JSONObject {
        val out = JSONObject()
        val left = if (listenUntil > now) (listenUntil - now + 59_999L) / 60_000L else 0L
        if (listenUntil > 0L) out.put("listen_until_ms", listenUntil).put("listen_minutes_left", left)
        if (tools != null) out.put("tool_calls", tools.used).put("tool_limit", tools.limit)
        val notes = ArrayList<String>()
        if (left > 0L) notes += "Keep waiting on /chat/listen until ${clock(listenUntil)} (phone time); each new message of the user moves it."
        if (tools == null || now - tools.atMs > STALE_MS) notes += "Send your tool call count as tool_calls with your next status, reply or listen."
        if (tools != null && ChatUi.toolLevel(tools.used, tools.limit) == 2) {
            notes += "At ${tools.used} of ${tools.limit} tool calls: tell the user now to open Arena, type continue and send."
        }
        if (notes.isNotEmpty()) out.put("note", notes.joinToString(" "))
        return out
    }
}
