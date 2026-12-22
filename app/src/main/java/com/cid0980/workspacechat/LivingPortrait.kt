package com.cid0980.workspacechat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * How one header picture moves. [sway] and [wave] hold one digit (0 rests, 9 moves fully) for each corner of a
 * [CELLS] by [CELLS] net over the picture, row after row. Hair, branch and ribbons have digits; face, body and
 * hands rest. [eyes] is the place of the closed eyes in the picture, in its own pixels.
 */
internal class Living(val eyes: IntArray, sway: String, wave: String? = null, val pivotX: Float = 0f, val pivotY: Float = 0f) {
    val sway = weights(sway)
    val wave = wave?.let(::weights)

    private fun weights(digits: String): FloatArray {
        require(digits.length == CORNERS * CORNERS) { "The net has ${digits.length} corners" }
        return FloatArray(digits.length) { (digits[it] - '0') / 9f }
    }

    /** The corners of the net [t] seconds into the motion, for a picture drawn [width] by [height] at 0, 0. */
    fun net(t: Float, width: Float, height: Float, out: FloatArray) {
        val turn = if (wave == null) 0f else waveAngle(t)
        val turnCos = cos(turn)
        val turnSin = sin(turn)
        for (row in 0 until CORNERS) for (column in 0 until CORNERS) {
            val at = row * CORNERS + column
            val u = column / CELLS.toFloat()
            val v = row / CELLS.toFloat()
            var x = u * width
            var y = v * height
            val weight = sway[at]
            if (weight > 0f) {
                // The motion runs down the hair: the tips follow later than the roots.
                val phase = (2 * PI).toFloat() * t / SWAY_SECONDS - 3.4f * v - 1.2f * u
                x += weight * REACH * width * (sin(phase) + .3f * sin(1.9f * phase + 1f))
                y += weight * REACH * width * .35f * cos(phase)
            }
            val turned = wave?.get(at) ?: 0f
            if (turned > 0f && turn != 0f) {
                val dx = u * width - pivotX * width
                val dy = v * height - pivotY * height
                x += turned * (dx * turnCos - dy * turnSin - dx)
                y += turned * (dx * turnSin + dy * turnCos - dy)
            }
            out[at * 2] = x
            out[at * 2 + 1] = y
        }
    }

    companion object {
        const val CELLS = 24
        const val CORNERS = CELLS + 1
        /** The furthest the tips move, as a share of the picture's width. */
        const val REACH = .03f
        private const val SWAY_SECONDS = 3.6f
        private const val WAVE_EVERY = 9f

        /** Three small waves of the hand every nine seconds, and rest between them. */
        fun waveAngle(t: Float): Float {
            val at = (t % WAVE_EVERY - 1f) / 2.4f
            if (at <= 0f || at >= 1f) return 0f
            return .157f * sin(at * 6f * PI.toFloat()) * sin(at * PI.toFloat())
        }

        /** How far the eyes are closed, 0 to 1: a quick blink about every four seconds, now and then a double one. */
        fun blink(t: Float): Float {
            val round = (t / 4.2f).toInt()
            val at = t - round * 4.2f - 2f
            fun once(from: Float): Float {
                val p = at - from
                return when {
                    p < 0f || p >= .28f -> 0f
                    p < .08f -> p / .08f
                    p < .14f -> 1f
                    else -> 1f - (p - .14f) / .14f
                }
            }
            return if (round % 3 == 2) maxOf(once(0f), once(.36f)) else once(0f)
        }

        fun forChat(chat: Int): Living = when (chat) {
            0 -> CHAT1
            1 -> CHAT2
            2 -> CHAT3
            else -> TOGETHER
        }

        private val CHAT1 = Living(
            intArrayOf(72, 158, 232, 246),
            "0000000000000026544321000000000000000001554332100000000000000000025433210000000000000000001443321000" +
            "0000000000000001444321100000000000000000145432210000000000000000004544322100000000000000000355443310" +
            "0010000000000000256544310001000000000000015665541000200000000000001245543000020000000000000100111000" +
            "0020000000000001210000000002442000000001332100000000355300000000244431000000146651000000034444300000" +
            "0266651000000035555520000147774000000001566665200025787300000000146666651002588720000000003777777400" +
            "2589610000000003788888720259841000000000388888884125972000000000028999998522585000000000002899999952" +
            "2584000000000002799999952",
        )
        private val CHAT2 = Living(
            intArrayOf(222, 66, 317, 129),
            "0000000000000000000000000000000000000000000000011000000000000000000000035310000000000000000000003642" +
            "0000000000000000000002321000000000000000001000000000001100000000000210000000012211000000000231000000" +
            "0133221000000000243000000133332111000000014410000013433221110000001331000001344332221000000000000000" +
            "1354433321000000000000000245544433100000000001222124655544310000000012456422466655420000000012346652" +
            "2477533200000000012346652257740011000000001234665225885124300000000123466522588756731111111112346652" +
            "2599988853333332222346652259999998888887322234665225999999999999843333466522599999999999984333446652" +
            "2599999999999985444456652",
        )
        private val CHAT3 = Living(
            intArrayOf(174, 109, 279, 184),
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000001100000000111000000" +
            "0000001100000000122100000000000100000000012221000000000110000000000233210000000022000000000024432000" +
            "0000133000000000024443100000025300000000002555410000004630000000000155553000002662000000000015666400" +
            "0146751000000000016777510247872000000000002677762025884000000000000278887202598200000000000038888830" +
            "2597100000000000038999830258510000000000004999983013320000000000000599998300000000000000000059999830" +
            "0000000000000000059999830",
        )
        private val TOGETHER = Living(
            intArrayOf(191, 78, 303, 139),
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000000011000000000000000" +
            "0000000121000000011000000000000122100001111100000000000133310000111221000000001244430000012121110000" +
            "0024444420000023221122000024555552000002322213420013566666300000121222454202467777620000000023256531" +
            "2467777510000000024466642257888740000111112677764225899972000012222268887422589996100012333224888752" +
            "2478884111123333322799852011223212222444443258875200000012222344444323432210000001333333333333320000" +
            "0000002333333333333331000",
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
            "0000000000000000000000000000000000000000000000000000000000000000000011222210000000000000000004888985" +
            "0000000000000000006999985000000000000000001799998500000000000000000289999850000000000000000038899862" +
            "0000000000000000036664100000000000000000002334100000000000000000000111100000000000000000000000000000" +
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
            "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
            "0000000000000000000000000",
            pivotX = .77f, pivotY = .625f,
        )
    }
}

/**
 * The character at the top of a chat. Her hair, the branch and the ribbons sway, she blinks, petals fall behind
 * her, and in Together she waves. It is all drawn from one picture and a small one of her closed eyes, so
 * opening a chat loads no frames. She keeps still when [moving] is off or the phone's animations are off.
 */
internal class LivingPortrait(context: Context, private val art: Bitmap, private val shut: Bitmap, private val living: Living, private val artWidth: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val net = FloatArray(Living.CORNERS * Living.CORNERS * 2)
    private val eyes = RectF()
    private val petal = Path().apply {
        moveTo(0f, -1f)
        cubicTo(.75f, -.6f, .75f, .35f, .24f, .95f)
        lineTo(0f, .7f)
        lineTo(-.24f, .95f)
        cubicTo(-.75f, .35f, -.75f, -.6f, 0f, -1f)
        close()
    }
    /** Whether petals fall behind her. */
    var withPetals = true
        set(value) { field = value; invalidate() }

    private var since = 0L
    private var seconds = 0f

    /** Whether she moves. Stopping keeps the moment she is in, so going on does not jump. */
    var moving = false
        set(value) {
            if (field == value) return
            field = value
            removeCallbacks(next)
            if (value) { since = SystemClock.uptimeMillis() - (seconds * 1000).toLong(); next.run() }
        }

    /** About thirty pictures a second are smooth for this slow motion and ask half of what the screen could show. */
    private val next: Runnable = object : Runnable {
        override fun run() {
            if (!moving) return
            // After an hour the count starts again, so the numbers stay small and exact.
            seconds = (SystemClock.uptimeMillis() - since) % 3_600_000L / 1000f
            invalidate()
            postDelayed(this, FRAME_MS)
        }
    }

    override fun onDetachedFromWindow() { moving = false; super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val roomX = (width - paddingLeft - paddingRight).toFloat()
        val roomY = (height - paddingTop - paddingBottom).toFloat()
        if (roomX <= 0f || roomY <= 0f) return
        val scale = min(roomX / art.width, roomY / art.height)
        val w = art.width * scale
        val h = art.height * scale
        canvas.save()
        // She stands at the end of her place, on its lower edge.
        canvas.translate(width - paddingRight - w, height - paddingBottom - h)
        if (withPetals) petals(canvas, w, h)
        living.net(seconds, w, h, net)
        canvas.drawBitmapMesh(art, Living.CELLS, Living.CELLS, net, 0, null, 0, paint)
        val closed = Living.blink(seconds)
        if (closed > 0f) {
            val part = w / artWidth
            eyes.set(living.eyes[0] * part, living.eyes[1] * part, living.eyes[2] * part, living.eyes[3] * part)
            paint.alpha = (closed * 255).toInt()
            canvas.drawBitmap(shut, null, eyes, paint)
            paint.alpha = 255
        }
        canvas.restore()
    }

    private fun petals(canvas: Canvas, w: Float, h: Float) {
        petalPaint.color = PETAL
        for (i in 0 until PETALS) {
            val fall = (seconds / (6f + i * 1.1f) + i * .23f) % 1f
            petalPaint.alpha = (220 * min(1f, min(fall * 6f, (1f - fall) * 4f))).toInt()
            canvas.save()
            canvas.translate(w * (.98f - .17f * i - .25f * fall + .03f * sin(seconds * 1.7f + i)), h * (fall * 1.05f - .03f))
            canvas.rotate((seconds * 1.1f + i) * 57.3f)
            // A petal that turns in the air looks narrower and wider again.
            canvas.scale(w * .018f * (.55f + .45f * abs(cos(seconds * 1.9f + i))), w * .018f)
            canvas.drawPath(petal, petalPaint)
            canvas.restore()
        }
    }

    private companion object {
        const val FRAME_MS = 33L
        const val PETALS = 5
        const val PETAL = 0xFFF7B0C4.toInt()
    }
}
