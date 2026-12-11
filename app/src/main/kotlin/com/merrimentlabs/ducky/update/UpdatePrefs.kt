package com.merrimentlabs.ducky.update

import android.content.Context
import androidx.core.content.edit

/**
 * What the weekly update check remembers: whether it is on (off until the person turns it on),
 * the last version it announced, so each version is announced once, and whether its notification
 * sentence still waits for an answer. Kept in their own small preferences file, apart from the
 * timer's state. Android's device backup copies it (data_extraction_rules.xml); a restored "on"
 * is scheduled again the first time Ducky opens ([WeeklyUpdateCheck.syncWithSwitch]), and a
 * restored waiting sentence is only shown again.
 */
class UpdatePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The weekly check is on. */
    var weekly: Boolean
        get() = prefs.getBoolean(WEEKLY, false)
        set(value) = prefs.edit { putBoolean(WEEKLY, value) }

    /**
     * The notification sentence is waiting for an answer: the switch was turned on and the person
     * left without Not now or Continue, so the next visit shows it again.
     */
    var askPending: Boolean
        get() = prefs.getBoolean(ASK_PENDING, false)
        set(value) = prefs.edit { putBoolean(ASK_PENDING, value) }

    /** The last version the weekly check announced, if any. */
    var lastAnnounced: String?
        get() = prefs.getString(LAST_ANNOUNCED, null)
        set(value) = prefs.edit { putString(LAST_ANNOUNCED, value) }

    private companion object {
        const val FILE = "updates"
        const val WEEKLY = "weekly"
        const val LAST_ANNOUNCED = "last_announced"
        const val ASK_PENDING = "ask_pending"
    }
}
