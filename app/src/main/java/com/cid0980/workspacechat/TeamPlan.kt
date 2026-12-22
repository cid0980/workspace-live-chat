package com.cid0980.workspacechat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The one plan the agents share in Together: what is to do, who does it, and how far it is. */
data class TeamPlan(val title: String, val steps: List<Step>, val changedMs: Long) {
    /** [agent] is the number of the agent that does the step, 0 while nobody has taken it. */
    data class Step(val text: String, val agent: Int, val state: String)

    fun tasks() = steps.map { AgentTask(it.text, it.state) }

    fun toJson(): JSONObject = JSONObject().put("title", title).put("changed_ms", changedMs).put("steps", JSONArray().also { out ->
        steps.forEachIndexed { i, it -> out.put(JSONObject().put("step", i + 1).put("text", it.text).put("agent", it.agent).put("state", it.state)) }
    })

    companion object {
        const val MAX_STEPS = 12
        private const val KEY = "together_plan"
        private val STATES = setOf("pending", "active", "done")
        private val lock = Any()

        private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        private fun step(from: JSONObject, old: Step? = null): Step {
            val text = from.optString("text", old?.text ?: "").trim()
            val agent = from.optInt("agent", old?.agent ?: 0)
            val state = from.optString("state", old?.state ?: "pending")
            require(text.length in 1..120) { "Each step needs a text of 1 to 120 characters" }
            require(agent in 0..ChatUi.CHATS) { "agent is the number of the agent that does the step, or 0" }
            require(state in STATES) { "state is pending, active or done" }
            return Step(text, agent, state)
        }

        private fun read(from: JSONObject, changedMs: Long): TeamPlan {
            val steps = from.getJSONArray("steps")
            require(steps.length() in 1..MAX_STEPS) { "A plan has 1 to $MAX_STEPS steps" }
            val title = from.optString("title", "").trim()
            require(title.length in 1..60) { "A plan needs a title of 1 to 60 characters" }
            return TeamPlan(title, (0 until steps.length()).map { step(steps.getJSONObject(it)) }, changedMs)
        }

        fun current(context: Context): TeamPlan? = synchronized(lock) {
            val saved = prefs(context).getString(KEY, null) ?: return null
            runCatching { JSONObject(saved).let { read(it, it.optLong("changed_ms")) } }.getOrNull()
        }

        /** Puts a whole plan in place of the one before. */
        fun replace(context: Context, body: JSONObject): TeamPlan = synchronized(lock) {
            read(body, System.currentTimeMillis()).also { save(context, it) }
        }

        /** Changes one step only, so two agents that work at the same time never overwrite each other. */
        fun change(context: Context, body: JSONObject): TeamPlan = synchronized(lock) {
            val plan = current(context) ?: throw IllegalArgumentException("There is no plan yet")
            val number = body.getInt("step")
            require(number in 1..plan.steps.size) { "The plan has steps 1 to ${plan.steps.size}" }
            val steps = plan.steps.toMutableList()
            steps[number - 1] = step(body, steps[number - 1])
            plan.copy(steps = steps, changedMs = System.currentTimeMillis()).also { save(context, it) }
        }

        fun clear(context: Context) = synchronized(lock) { prefs(context).edit().remove(KEY).apply() }

        private fun save(context: Context, plan: TeamPlan) = prefs(context).edit().putString(KEY, plan.toJson().toString()).apply()
    }
}
