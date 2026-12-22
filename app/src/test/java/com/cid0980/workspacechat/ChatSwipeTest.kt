package com.cid0980.workspacechat

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.VideoView
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ChatSwipeTest {
    private fun horizontalControlDoesNotStartReplySwipe(control: View, dx: Float) {
        val parent = SwipeRow(RuntimeEnvironment.getApplication(), android.graphics.Color.BLACK, 1f).apply { onSwipe = {} }
        parent.addView(control, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val width = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY)
        parent.measure(width, height)
        parent.layout(0, 0, 400, 200)
        val start = android.os.SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, 200f, 100f, 0)
        val move = MotionEvent.obtain(start, start + 100L, MotionEvent.ACTION_MOVE, 200f + dx, 100f, 0)
        try {
            assertFalse(parent.onInterceptTouchEvent(down))
            assertFalse(parent.onInterceptTouchEvent(move))
        } finally {
            down.recycle(); move.recycle()
        }
    }

    private fun horizontalControlDoesNotStartPageSwipe(control: View, dx: Float) {
        val parent = ChatSwipe(RuntimeEnvironment.getApplication(), 24f, {}, {})
        parent.addView(control, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val width = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY)
        parent.measure(width, height)
        parent.layout(0, 0, 400, 200)
        val start = android.os.SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, 200f, 100f, 0)
        val move = MotionEvent.obtain(start, start + 100L, MotionEvent.ACTION_MOVE, 200f + dx, 100f, 0)
        try {
            assertFalse(parent.onInterceptTouchEvent(down))
            assertFalse(parent.onInterceptTouchEvent(move))
        } finally {
            down.recycle(); move.recycle()
        }
    }

    @Test
    fun draggingAudioSeekBarDoesNotSwitchChatsOrStartAReply() {
        for (dx in listOf(-140f, 140f)) {
            horizontalControlDoesNotStartPageSwipe(SeekBar(RuntimeEnvironment.getApplication()), dx)
            horizontalControlDoesNotStartReplySwipe(SeekBar(RuntimeEnvironment.getApplication()), dx)
        }
    }

    @Test
    fun draggingOverVideoSurfaceDoesNotSwitchChatsOrStartAReply() {
        for (dx in listOf(-140f, 140f)) {
            horizontalControlDoesNotStartPageSwipe(VideoView(RuntimeEnvironment.getApplication()), dx)
            horizontalControlDoesNotStartReplySwipe(VideoView(RuntimeEnvironment.getApplication()), dx)
        }
    }
}
