package com.cid0980.workspacechat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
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

/** Draws the screens to build/screens so the design can be looked at without a phone. Not part of the app. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp-440dpi")
class ScreensTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        TestState.reset(app)
        ChatService.url = "https://example.trycloudflare.com"
        ChatService.state = "Tunnel connected"
        shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }

    private fun idle(ms: Long = 1500) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun save(bitmap: Bitmap, name: String) {
        File("build/screens").mkdirs()
        FileOutputStream("build/screens/$name.png").use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun draw(view: View): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun talk(calls: Int, seenAgoMs: Long = 0, dark: Boolean = false) {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, if (dark) Look.NIGHT else Look.DAY).commit()
        val now = System.currentTimeMillis()
        val inbox = Inbox(app)
        inbox.add("user", "Is the connection fixed now?")
        inbox.add("agent", "**Yes.** Three things changed:\n- It reconnects by itself\n- The address is checked first\n- A card tells you when it moves")
        inbox.add("user", "Great. Also make the buttons bigger")
        ChatService.sides[0].inbox = inbox
        ChatService.sides[0].lastAgentSeenMs = now - seenAgoMs
        Session.report(app, 0, JSONObject().put("tool_calls", calls), now)
        val second = Inbox(app, 1)
        second.add("agent", "The APK is ready to install.")
        ChatService.sides[1].inbox = second
        ChatService.sides[1].lastAgentSeenMs = now
        ChatService.sides[1].agentState = "working"
        ChatService.sides[1].unseenCount = 2
        Session.report(app, 1, JSONObject().put("tool_calls", 203), now)
        val together = Inbox(app, ChatUi.TOGETHER)
        together.add("agent", "I can take the tests.", agent = 2)
        ChatService.sides[ChatUi.TOGETHER].inbox = together
    }

    private fun chat(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        return activity
    }

    @Test
    fun day() {
        talk(86)
        val activity = chat()
        save(draw(activity.window.decorView), "1-day")
        // As with the keyboard up: one row on top and less room below. Laid out by hand, as nothing may run in between.
        activity.setCompact(true)
        val decor = activity.window.decorView
        val height = decor.height * 62 / 100
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(decor.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, decor.measuredWidth, height)
        save(draw(decor), "2-typing")
    }

    @Test
    fun nightNearTheLimit() {
        talk(243, dark = true)
        save(draw(chat().window.decorView), "3-night-limit")
    }

    @Test
    fun stoppedEarly() {
        talk(203, seenAgoMs = 6 * 60_000L, dark = true)
        ChatService.sides[0].inbox!!.add("user", "Are you there?")
        save(draw(chat().window.decorView), "4-stopped")
    }

    @Test
    fun emptyChat() {
        app.getSharedPreferences("settings", 0).edit().putString(Look.KEY, Look.DAY).commit()
        save(draw(chat().window.decorView), "5-empty")
    }

    @Test
    fun chatSheet() {
        talk(86)
        val activity = chat()
        val content = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
        fun switch(view: View): View? {
            if (view.contentDescription?.startsWith("Chat 1 is open.") == true) return view
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) switch(view.getChildAt(i))?.let { return it }
            return null
        }
        switch(content)!!.performClick()
        idle()
        val screen = activity.window.decorView
        val bitmap = draw(screen)
        val sheet = ShadowDialog.getLatestDialog().window!!.decorView
        sheet.measure(
            View.MeasureSpec.makeMeasureSpec(screen.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screen.height, View.MeasureSpec.AT_MOST),
        )
        sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.argb(115, 0, 0, 0))
        canvas.translate(0f, (screen.height - sheet.height).toFloat())
        sheet.draw(canvas)
        save(bitmap, "6-sheet")
    }

    @Test
    fun settings() {
        talk(86)
        AttachmentStore(app).saveBytes("art.png", "image/png", ByteArray(3_000), agent = 1)
        fun open(page: String?): View {
            val intent = android.content.Intent(app, SettingsActivity::class.java)
            if (page != null) intent.putExtra(SettingsActivity.EXTRA_PAGE, page)
            val activity = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().visible().get()
            idle()
            return activity.window.decorView
        }
        val home = open(null)
        // The whole page, not only the part that fits on the screen.
        val scroll = (home.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)) as android.widget.ScrollView
        val page = scroll.getChildAt(0)
        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Palette(false).canvas)
        page.draw(Canvas(bitmap))
        save(bitmap, "7-settings")
        save(draw(open(SettingsActivity.RULES)), "8-rules")
    }
}
