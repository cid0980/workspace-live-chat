package com.cid0980.workspacechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LivingPortraitTest {
    private fun corners(living: Living, t: Float) = FloatArray(Living.CORNERS * Living.CORNERS * 2).also { living.net(t, 480f, 480f, it) }

    @Test fun theFaceRestsWhileTheHairMoves() {
        val step = 480f / Living.CELLS
        for (chat in 0..ChatUi.TOGETHER) {
            val living = Living.forChat(chat)
            var moved = 0f
            for (tenth in 0..200) {
                val net = corners(living, tenth / 10f)
                for (row in 0 until Living.CORNERS) for (column in 0 until Living.CORNERS) {
                    val at = row * Living.CORNERS + column
                    val far = maxOf(abs(net[at * 2] - column * step), abs(net[at * 2 + 1] - row * step))
                    moved = maxOf(moved, far)
                    // The closed eyes are laid over the picture, so nothing under them may move.
                    val x = column / Living.CELLS.toFloat()
                    val y = row / Living.CELLS.toFloat()
                    val size = if (chat == 0) 510f else if (chat == 1) 501f else if (chat == 2) 499f else 457f
                    if (x * size > living.eyes[0] && x * size < living.eyes[2] && y * 520f > living.eyes[1] && y * 520f < living.eyes[3]) {
                        assertEquals("chat $chat at $column, $row", 0f, far, 0.01f)
                    }
                }
            }
            assertTrue("chat $chat moved $moved", moved > 8f)
        }
    }

    @Test fun sheBlinksForAMomentAndThenLooksAgain() {
        assertEquals(0f, Living.blink(0f), 0f)
        assertEquals(1f, Living.blink(2.1f), 0f)
        assertEquals(0f, Living.blink(2.5f), 0f)
        assertEquals("a double blink", 1f, Living.blink(2 * 4.2f + 2.47f), 0f)
    }

    @Test fun sheWavesOnlyInTogetherAndRestsBetween() {
        assertEquals(0f, Living.waveAngle(.5f), 0f)
        assertEquals(0f, Living.waveAngle(5f), 0f)
        assertTrue(abs(Living.waveAngle(2.4f)) > .05f)
        assertEquals(listOf(false, false, false, true), (0..ChatUi.TOGETHER).map { Living.forChat(it).wave != null })
    }
}
