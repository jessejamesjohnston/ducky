package com.merrimentlabs.ducky

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import java.util.Locale

/**
 * Pure timer arithmetic. Additive kitchen-timer semantics:
 * a tap while idle starts a timer of that length; a tap while running
 * extends the running timer. The AlarmManager alarm is the source of truth
 * for firing; these functions only compute what to schedule/display.
 */
object TimerMath {

    /** New absolute end time after adding [addMillis] at wall-clock [nowMillis]. */
    fun newEndTime(nowMillis: Long, currentEndMillis: Long, addMillis: Long): Long =
        if (currentEndMillis > nowMillis) currentEndMillis + addMillis
        else nowMillis + addMillis

    /**
     * Whole seconds left in [millis], a part second counting as a full one: the one rounding rule
     * for every remaining time Ducky shows or speaks, so the last second reads 0:01, not 0:00.
     */
    fun wholeSecondsLeft(millis: Long): Long = (millis.coerceAtLeast(0) + 999) / 1000

    /**
     * [String.format] with English digits. Ducky's words are English only, so its numbers are
     * too: formatted in the device's locale (what String.format, Context.getString and the plural
     * getters do with their arguments), a locale with its own digits would write them into
     * English text. Every number Ducky formats itself goes through here.
     */
    fun english(pattern: String, vararg args: Any): String = String.format(Locale.US, pattern, *args)

    /**
     * [context]'s resources, set to English, for reading a plural. Android picks a plural's form
     * by the device's language, and Ducky's words are English whatever that is: Russian counts 21
     * like 1 and would say "1 minute" for it, Japanese has no singular and would say "1 minutes",
     * French counts 0 as singular and would say "0 degree". English resources pick the form the
     * words need.
     */
    // Lint warns that an app bundle split by language could leave the asked-for language's strings
    // off the device. Ducky's only strings are the default set, which is always installed.
    @SuppressLint("AppBundleLocaleChanges")
    private fun englishResources(context: Context): Resources {
        val us = Configuration(context.resources.configuration).apply { setLocale(Locale.US) }
        return context.createConfigurationContext(us).resources
    }

    /** The plural [id] for [n], its form and its digits both English. */
    fun englishPlural(context: Context, @PluralsRes id: Int, n: Int): String =
        english(englishResources(context).getQuantityString(id, n), n)

    /** "2:30", "12:00", "1:02:05": for the widget/app countdown. */
    fun formatClock(millis: Long): String {
        val totalSec = wholeSecondsLeft(millis)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) english("%d:%02d:%02d", h, m, s) else english("%d:%02d", m, s)
    }

    /**
     * Time gone by, as [formatClock] writes it. Counting up, a second counts once it is over: a
     * ring that has just begun has been ringing for 0:00.
     */
    fun formatElapsed(millis: Long): String = formatClock(millis.coerceAtLeast(0) / 1000 * 1000)

    /** "30s", "1m", "5m", "1m 30s": for increment button labels. */
    fun formatIncrement(context: Context, seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return when {
            m == 0 -> english(context.getString(R.string.increment_seconds), s)
            s == 0 -> english(context.getString(R.string.increment_minutes), m)
            else -> english(context.getString(R.string.increment_minutes_seconds), m, s)
        }
    }

    /** "+30s": the label on a button that adds [seconds]. */
    fun formatAddIncrement(context: Context, seconds: Int): String =
        context.getString(R.string.increment_add, formatIncrement(context, seconds))

    /** "30 seconds", "1 minute 30 seconds": the spoken form, in English, for screen readers. */
    fun speakDuration(context: Context, totalSeconds: Long): String {
        if (totalSeconds <= 0) return context.getString(R.string.a11y_zero_seconds)
        val res = englishResources(context)
        val h = (totalSeconds / 3600).toInt()
        val m = ((totalSeconds % 3600) / 60).toInt()
        val s = (totalSeconds % 60).toInt()
        val parts = mutableListOf<String>()
        if (h > 0) parts += english(res.getQuantityString(R.plurals.duration_hours, h), h)
        if (m > 0) parts += english(res.getQuantityString(R.plurals.duration_minutes, m), m)
        if (s > 0) parts += english(res.getQuantityString(R.plurals.duration_seconds, s), s)
        return parts.joinToString(" ")
    }

    /**
     * Whole minutes to speak for a running widget, or null for "under a minute". A widget's
     * description is written when it renders and read whenever TalkBack gets to it, up to one
     * display tick (15 s on a long timer) later, so it speaks no finer than a minute, rounded to
     * the nearest one and said with "about".
     */
    fun approxMinutesLeft(millis: Long): Long? =
        if (millis < 60_000L) null else (millis + 30_000L) / 60_000L

    /** "about 2 minutes", "about 1 hour 5 minutes", or "under a minute", for a running widget. */
    fun speakApproxLeft(context: Context, millis: Long): String =
        approxMinutesLeft(millis)?.let { context.getString(R.string.a11y_about, speakDuration(context, it * 60)) }
            ?: context.getString(R.string.a11y_under_a_minute)

    /** Spoken remaining time from millis (rounds as [wholeSecondsLeft], like formatClock). */
    fun speakClock(context: Context, millis: Long): String =
        speakDuration(context, wholeSecondsLeft(millis))
}
