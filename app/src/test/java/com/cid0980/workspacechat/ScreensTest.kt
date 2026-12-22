package com.cid0980.workspacechat

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

/** Draws the screens to build/screens so they can be looked at without a phone. Not part of the app. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xxhdpi")
class ScreensTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        TestState.reset(app)
        ChatService.url = "https://calm-rose-petal-example.trycloudflare.com"
        ChatService.state = "Tunnel connected"
        ChatService.addressCheck = "Answering · checked just now"
        app.getSharedPreferences("settings", 0).edit().putString("token", "t").commit()
        shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }

    private fun idle(ms: Long = 1500) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun save(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        out(bitmap, name)
    }

    /** Into the log, half size, because this look at the screens has no upload step. Invented chats only. */
    private fun out(bitmap: Bitmap, name: String) {
        val small = Bitmap.createScaledBitmap(bitmap, bitmap.width / 2, bitmap.height / 2, true)
        val bytes = java.io.ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP).chunked(4000).forEachIndexed { i, part -> println("SHOT|$name|$i|$part|") }
    }

    private fun all(view: View, match: (View) -> Boolean, out: MutableList<View> = mutableListOf()): List<View> {
        if (match(view)) out += view
        if (view is ViewGroup) for (i in 0 until view.childCount) all(view.getChildAt(i), match, out)
        return out
    }

    private fun chat(night: Boolean) {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, if (night) Look.NIGHT else Look.DAY).commit()
        val name = if (night) "night" else "day"
        val now = System.currentTimeMillis()
        val inbox = Inbox(app)
        inbox.add("user", "Can you check why the header looks crowded?")
        inbox.add("agent", "I looked at it. The small portraits and the two boxes were fighting with the art, so I moved the status into one slim line.\n\n**What changed**\n- Search and the menu sit at the right edge\n- The task list is joined to the message box", agent = 1)
        inbox.add("user", "Good. Make that one a bit tighter.", replyTo = 2)
        inbox.add("agent", "Done. The quote above your message is softer now, and the spacing matches.")
        inbox.add("user", "Send me a picture when it is ready.")
        inbox.add("agent", "Will do. I am rendering the screens now.")
        ChatService.sides[0].inbox = inbox
        ChatService.inbox = inbox
        ChatService.sides[0].lastAgentSeenMs = now
        ChatService.lastAgentSeenMs = now
        Session.report(app, 0, JSONObject().put("tool_calls", 86), now)
        ChatService.agentState = "working"
        ChatService.agentMessage = "Rendering the new screens"
        ChatService.agentTasks = AgentTask.parse(JSONArray("""[{"text":"Read your notes","state":"done"},{"text":"Change the top bar","state":"done"},
            {"text":"Join the task card to the message box","state":"active"},{"text":"Polish Settings","state":"pending"},
            {"text":"Run the tests","state":"pending"},{"text":"Send you pictures","state":"pending"}]"""))
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        val decor = activity.window.decorView
        save(decor, "$name-chat")
        fun click(description: (String) -> Boolean): Boolean {
            val found = all(decor, { it.visibility == View.VISIBLE && description(it.contentDescription?.toString().orEmpty()) })
            if (found.isEmpty()) { println("nothing among " + all(decor, { it.contentDescription != null }).map { it.contentDescription }); return false }
            found.first().performClick()
            idle()
            return true
        }
        click { it == "Menu" }
        shadowOf(app).latestPopupWindow?.let { popup ->
            save(popup.contentView, "$name-menu")
            val anchor = all(decor, { it.contentDescription?.toString() == "Menu" }).first()
            val at = IntArray(2); anchor.getLocationInWindow(at)
            println("MENU anchor at ${at[0]},${at[1]} size ${anchor.width}x${anchor.height} popup ${popup.contentView.width}x${popup.contentView.height} decor ${decor.width}x${decor.height}")
            popup.dismiss()
        }
        idle()
        click { it.startsWith("Agent working:") }
        save(decor, "$name-tasks")
        // Scroll up so that the Jump pill shows over the open card.
        val scroll = all(decor, { it is ScrollView }).maxByOrNull { it.height } as ScrollView
        scroll.scrollTo(0, 0)
        idle()
        save(decor, "$name-jump")
        click { it.startsWith("Agent working:") }
        save(decor, "$name-jump-closed")
    }

    private fun settings(night: Boolean) {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, if (night) Look.NIGHT else Look.DAY).commit()
        val name = if (night) "night" else "day"
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", "OPPO")
        for (page in listOf(SettingsActivity.FILES, SettingsActivity.ATTACHMENTS, SettingsActivity.ACTIVITY, SettingsActivity.HISTORY, SettingsActivity.VIBRATION, SettingsActivity.RULES, SettingsActivity.RUNNING)) {
            val intent = Intent(app, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PAGE, page)
            val activity = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().visible().get()
            idle()
            val decor = activity.window.decorView
            save(decor, "$name-$page")
            val scroll = all(decor, { it is ScrollView }).firstOrNull() as ScrollView?
            val content = scroll?.getChildAt(0)
            if (scroll != null && content != null && content.height > scroll.height) {
                // The whole page, at its full length.
                val width = content.width; val height = content.height
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                (scroll.background ?: decor.background)?.let { it.setBounds(0, 0, width, height); it.draw(canvas) }
                content.draw(canvas)
                out(bitmap, "$name-$page-full")
            }
        }
    }

    @Test fun chatDay() = chat(false)
    @Test fun chatNight() = chat(true)
    @Test fun settingsDay() = settings(false)
    @Test fun settingsNight() = settings(true)

    @Test fun shades() {
        val inbox = Inbox(app)
        inbox.add("user", "Can you check why the header looks crowded?")
        inbox.add("agent", "I looked at it. **What changed**\n- Search sits at the right edge\n- `MainActivity.kt` is lighter\n\n```\nadb install app.apk\n```", agent = 1)
        inbox.add("user", "Good.", replyTo = 2)
        inbox.add("agent", "Shall I publish it?", choices = listOf("Yes, publish", "Not yet"), agent = 1)
        ChatService.sides[0].inbox = inbox; ChatService.inbox = inbox
        ChatService.sides[0].lastAgentSeenMs = System.currentTimeMillis()
        Session.report(app, 0, JSONObject().put("tool_calls", 86), System.currentTimeMillis())
        for (shade in Shade.entries) for (theme in listOf(Look.DAY, Look.NIGHT)) {
            app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, theme).putString(Shade.KEY, shade.key).commit()
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
            idle(); save(activity.window.decorView, "shade-${shade.key}-$theme")
        }
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, Look.DAY).putString(Shade.KEY, "sakura").commit()
        ChatNames.save(app, 1, "Garden app")
        val share = Robolectric.buildActivity(ShareActivity::class.java, Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://example.com/an-article-worth-reading and a few words about it")).setup().visible().get()
        idle(); save(share.window.decorView, "share-day")
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        fun dialog(name: String) { idle(); org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView?.let { save(it, name) } }
        all(activity.window.decorView, { it.contentDescription?.toString()?.startsWith("Chat 1 is open.") == true }).first().performClick()
        dialog("sheet-day")
        all(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView, { it.tag == "chat-row" })[1].performLongClick()
        dialog("rename-day")
        activity.onBackPressed(); dialog("leave-day")
    }
    @Test fun welcome() {
        for (theme in listOf(Look.DAY, Look.NIGHT)) {
            app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, theme).commit()
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
            idle(); save(activity.window.decorView, "welcome-$theme")
        }
    }

    @Test fun tapped() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().visible().get()
        for (chat in 0..ChatUi.TOGETHER) {
            val one = LivingPortrait.of(activity, chat).apply { setPadding(24, 10, 24, 0) }
            activity.setContentView(one, ViewGroup.LayoutParams(420, 400))
            idle(100)
            one.moving = true
            idle(3000)
            println("touched " + one.touch())
            val strip = Bitmap.createBitmap(420 * 6, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(strip); canvas.drawColor(0xFFFFE6EE.toInt())
            for (i in 0 until 12) {
                idle(180)
                canvas.save(); canvas.translate(420f * (i % 6), 400f * (i / 6)); one.draw(canvas); canvas.restore()
            }
            out(strip, "gust-$chat")
        }
    }

    @Test fun found() {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, Look.DAY).commit()
        val now = System.currentTimeMillis()
        Inbox(app, 0).add("user", "The header looks fine")
        Inbox(app, 1).add("agent", "I moved the search into the header, and the menu beside it. Both have a round ground now, so they can be read over the art.")
        Inbox(app, 3).add("user", "Please look at the header again, it is crowded on my phone")
        Stars(app).toggle(Stars.Star(1, 1, true, "The release password hint is in the notes, under Keys.", now - 90_000_000))
        Stars(app).toggle(Stars.Star(3, 1, false, "Please look at the header again, it is crowded on my phone", now))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val activity = controller.get(); idle()
        val decor = activity.window.decorView
        fun panel(name: String) { idle(); org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView?.let { save(it, name) } }
        all(decor, { it.contentDescription?.toString() == "Search this chat" }).first().performClick()
        (all(decor, { it is android.widget.EditText && it.hint == "Search the chat" }).first() as TextView).text = "header"
        idle(); save(decor, "search")
        all(decor, { it is TextView && it.text.toString().endsWith("in other chats") }).first().performClick()
        panel("search-panel")
        all(decor, { it.contentDescription?.toString() == "Close search" }).first().performClick()
        all(decor, { it.contentDescription?.toString() == "Menu" }).first().performClick(); idle()
        shadowOf(app).latestPopupWindow?.let { save(it.contentView, "menu2") ; all(it.contentView, { v -> v is TextView && v.text.toString() == "Starred messages" }).first().let { v -> (v.parent as View).performClick() } }
        panel("stars")
        activity.switchChat(1); idle(); save(decor, "switched")
        all(decor, { it is TextView && it.text.toString().startsWith("I moved the search") }).first().performLongClick(); idle()
        shadowOf(app).latestPopupWindow?.let { save(it.contentView, "hold") }
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().get(); idle(3000)
        save(settings.window.decorView, "settings-living")
    }

    @Test fun plan() {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, Look.DAY).commit()
        Inbox(app, 3).add("user", "Talk about it first, then share the work")
        TeamPlan.replace(app, org.json.JSONObject("""{"title":"Easier search","steps":[{"text":"Agree on what is missing","agent":2,"state":"done"},{"text":"Look through all four chats","agent":1,"state":"active"},{"text":"Tests for the new routes","agent":2,"state":"active"},{"text":"Look at every screen, by day and at night","agent":1},{"text":"Publish the new version"}]}"""))
        ChatService.sides[0].lastAgentSeenMs = System.currentTimeMillis(); ChatService.sides[1].lastAgentSeenMs = System.currentTimeMillis()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get(); idle()
        activity.switchChat(3); idle(); val decor = activity.window.decorView; save(decor, "plan-closed")
        (all(decor, { it is TextView && it.text.toString() == "Easier search" }).first().parent.parent as View).performClick(); idle(); save(decor, "plan-open")
    }
}
