package com.cid0980.workspacechat

import android.content.Context
import androidx.core.graphics.ColorUtils

/**
 * The colour of the app: the sakura palette turned to another hue. Only the hue is chosen here. The lightness of
 * every colour is set so that it is exactly as bright as its sakura one, which keeps each contrast of the
 * palette: a shade can never make text harder to read.
 */
enum class Shade(val key: String, val label: String, private val hue: Float, private val strength: Float) {
    SAKURA("sakura", "Sakura pink", HOME_HUE, 1f),
    WISTERIA("wisteria", "Wisteria violet", 268f, .9f),
    SKY("sky", "Sky blue", 212f, .9f),
    MATCHA("matcha", "Matcha green", 128f, .55f),
    AMBER("amber", "Autumn amber", 28f, .85f);

    fun of(color: Int): Int {
        if (this == SAKURA) return color
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        // Greys, black and white have no hue to turn.
        if (hsl[1] < .02f) return color
        // The plum of the night keeps a little of its distance from the pink.
        val apart = (hsl[0] - HOME_HUE + 540f) % 360f - 180f
        hsl[0] = (hue + apart * .2f + 360f) % 360f
        hsl[1] = hsl[1] * strength
        val wanted = ColorUtils.calculateLuminance(color)
        var low = 0f
        var high = 1f
        repeat(14) {
            hsl[2] = (low + high) / 2
            if (ColorUtils.calculateLuminance(ColorUtils.HSLToColor(hsl)) < wanted) low = hsl[2] else high = hsl[2]
        }
        return ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(hsl), color ushr 24)
    }

    companion object {
        const val KEY = "shade"

        fun chosen(context: Context): Shade {
            val saved = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.key == saved } ?: SAKURA
        }
    }
}

private const val HOME_HUE = 340f
