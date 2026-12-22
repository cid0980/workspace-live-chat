package com.cid0980.workspacechat

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ShareActivityTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() = TestState.reset(app)

    private fun find(view: View, words: String): TextView? {
        if (view is TextView && view.text.toString() == words) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), words)?.let { return it }
        return null
    }

    private fun share(intent: Intent) = Robolectric.buildActivity(ShareActivity::class.java, intent).setup().get()

    private fun pick(activity: ShareActivity, chat: String) {
        var view: View = find(activity.window.decorView, chat)!!
        while (!view.hasOnClickListeners()) view = view.parent as View
        view.performClick()
        val until = System.currentTimeMillis() + 5_000
        while (!activity.isFinishing && System.currentTimeMillis() < until) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
        assertTrue(activity.isFinishing)
    }

    @Test
    fun sharedTextGoesWholeToTheChatThatWasPicked() {
        ChatNames.save(app, 1, "Garden")
        val words = (1..500).joinToString(" ") { "word$it" }
        val activity = share(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words))
        assertNotNull(find(activity.window.decorView, "Share to a chat"))
        assertNotNull(find(activity.window.decorView, "Chat 2"))
        pick(activity, "Garden")
        val sent = ChatService.sharedInbox(app, 1).messages()
        assertEquals(words, (0 until sent.length()).joinToString(" ") { sent.getJSONObject(it).getString("text").substringAfter('\n') })
        assertEquals(0, ChatService.sharedInbox(app, 0).messages().length())
    }

    @Test
    fun aFileAddressOfTheAppItselfIsNotTaken() {
        val own = java.io.File(app.filesDir, "secret.txt").apply { writeText("token") }
        val activity = share(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, Uri.fromFile(own)))
        assertNotNull(find(activity.window.decorView, "There is nothing in this share that the app can take"))
        pick(activity, "Chat 1")
        assertEquals(0, ChatService.sharedInbox(app, 0).messages().length())
    }
}
