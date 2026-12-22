package com.cid0980.workspacechat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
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
import org.robolectric.shadows.ShadowDialog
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
        ChatService.url = "https://example.trycloudflare.com"
        ChatService.state = "Tunnel connected"
        shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500))

    private fun save(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screens").mkdirs()
        FileOutputStream("build/screens/$name.png").use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun all(view: View, match: (View) -> Boolean, out: MutableList<View> = mutableListOf()): List<View> {
        if (match(view)) out += view
        if (view is ViewGroup) for (i in 0 until view.childCount) all(view.getChildAt(i), match, out)
        return out
    }

    private fun looks(night: Boolean) {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, if (night) Look.NIGHT else Look.DAY).commit()
        val now = System.currentTimeMillis()
        val inbox = Inbox(app)
        inbox.add("user", "Is the connection fixed now?")
        inbox.add("agent", "**Yes.** It reconnects by itself and a card tells you when the address moves.")
        ChatService.sides[0].inbox = inbox
        ChatService.sides[0].lastAgentSeenMs = now
        Session.report(app, 0, JSONObject().put("tool_calls", 86), now)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        val decor = activity.window.decorView
        val name = if (night) "night" else "day"
        save(decor, "$name-chat1")
        fun click(description: (String) -> Boolean) {
            val found = all(decor, { it.visibility == View.VISIBLE && description(it.contentDescription?.toString().orEmpty()) })
            check(found.isNotEmpty()) { "nothing among " + all(decor, { it.contentDescription != null }).map { it.contentDescription } }
            found.first().performClick()
            idle()
        }
        click { it == "Attach a file or mark urgent" }
        shadowOf(app).latestPopupWindow!!.let { save(it.contentView, "$name-plus"); it.dismiss() }
        for (index in 1..ChatUi.TOGETHER) {
            click { it.contains(" is open.") }
            val sheet = ShadowDialog.getLatestDialog().window!!.decorView
            if (index == 1) save(sheet, "$name-sheet")
            all(sheet, { it.tag == "chat-row" })[index].performClick()
            idle()
            save(decor, "$name-chat${index + 1}")
        }
    }

    @Test
    fun day() = looks(false)

    @Test
    fun night() = looks(true)
}
