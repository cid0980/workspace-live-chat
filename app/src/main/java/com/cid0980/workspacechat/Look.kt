package com.cid0980.workspacechat

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration

/** Day, night, or whatever the phone is set to. */
internal object Look {
    const val KEY = "theme"
    const val DAY = "day"
    const val NIGHT = "night"
    const val PHONE = "phone"
    val CHOICES = listOf(DAY to "Day", NIGHT to "Night", PHONE to "Follow the phone")

    /** A choice made with the older dark mode switch still counts; with none at all the phone decides. */
    fun choice(prefs: SharedPreferences): String = prefs.getString(KEY, null)
        ?: if (!prefs.contains("dark")) PHONE else if (prefs.getBoolean("dark", false)) NIGHT else DAY

    fun dark(context: Context): Boolean = when (choice(context.getSharedPreferences("settings", Context.MODE_PRIVATE))) {
        NIGHT -> true
        DAY -> false
        else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
}
