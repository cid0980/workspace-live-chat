package com.cid0980.workspacechat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Messages the user starred, in all chats. A copy of the words is kept, so a star outlives the message itself when a
 * full chat lets go of its oldest ones. Kept on the phone; no agent sees the list.
 */
internal class Stars(context: Context) {
    data class Star(val chat: Int, val id: Long, val agent: Boolean, val text: String, val timeMs: Long)

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Newest message first. */
    fun all(): List<Star> {
        val saved = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        return (0 until saved.length()).mapNotNull { saved.optJSONObject(it) }
            .map { Star(it.optInt("chat"), it.optLong("id"), it.optBoolean("agent"), it.optString("text"), it.optLong("time_ms")) }
            .sortedByDescending { it.timeMs }
    }

    fun ids(chat: Int): Set<Long> = all().filter { it.chat == chat }.map { it.id }.toSet()

    /** Stars the message, or takes its star away. True when it has one now. */
    fun toggle(star: Star): Boolean {
        val before = all()
        val rest = before.filterNot { it.chat == star.chat && it.id == star.id }
        val added = rest.size == before.size
        save(if (added) (rest + star).sortedByDescending { it.timeMs }.take(MAX) else rest)
        return added
    }

    /** A chat the user cleared keeps nothing, its stars included. */
    fun clear(chat: Int) = save(all().filterNot { it.chat == chat })

    private fun save(stars: List<Star>) {
        val out = JSONArray()
        stars.forEach { out.put(JSONObject().put("chat", it.chat).put("id", it.id).put("agent", it.agent).put("text", it.text).put("time_ms", it.timeMs)) }
        prefs.edit().putString(KEY, out.toString()).apply()
    }

    private companion object {
        const val KEY = "starred"
        const val MAX = 200
    }
}
