package com.merrimentlabs.ducky

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimerMathTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Runs [block] as a device set to [tag] would: the default locale and the resources both follow it. */
    private fun inLocale(tag: String, block: (Context) -> Unit) {
        val locale = java.util.Locale.forLanguageTag(tag)
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(locale)
        try {
            val config = android.content.res.Configuration(context.resources.configuration).apply { setLocale(locale) }
            block(context.createConfigurationContext(config))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun `Ducky's words are English only, so its digits stay English in a locale that has its own`() {
        // Arabic (Egypt) and Persian each write numbers with their own digits.
        for (tag in listOf("ar-EG", "fa")) inLocale(tag) { c ->
            assertEquals("the locale under test has its own digits", false, "%d".format(5) == "5")
            assertEquals(tag, "2:30", TimerMath.formatClock(150_000L))
            assertEquals(tag, "1:02:05", TimerMath.formatClock(3_725_000L))
            assertEquals(tag, "30s", TimerMath.formatIncrement(c, 30))
            assertEquals(tag, "5m", TimerMath.formatIncrement(c, 300))
            assertEquals(tag, "1m 30s", TimerMath.formatIncrement(c, 90))
            assertEquals(tag, "+30s", TimerMath.formatAddIncrement(c, 30))
            assertEquals(tag, "1 hour 2 minutes 5 seconds", TimerMath.speakDuration(c, 3_725L))
            assertEquals(tag, "2 minutes 30 seconds", TimerMath.speakClock(c, 149_400L))
            assertEquals(tag, "about 10 minutes", TimerMath.speakApproxLeft(c, 620_000L))
        }
    }

    // Spoken durations take the English plural form, like their words, whatever the device's locale.

    @Test
    fun `a spoken 21 is plural where the device's language counts it like 1`() = inLocale("ru") { c ->
        assertEquals("21 hours 21 minutes 21 seconds", TimerMath.speakDuration(c, 21 * 3_600L + 21 * 60L + 21L))
        assertEquals("about 21 minutes", TimerMath.speakApproxLeft(c, 21 * 60_000L))
        assertEquals("1 hour 1 minute 1 second", TimerMath.speakDuration(c, 3_661L))
    }

    @Test
    fun `a spoken 31 is plural where the device's language counts it like 1`() = inLocale("ru") { c ->
        assertEquals("31 hours 31 minutes 31 seconds", TimerMath.speakDuration(c, 31 * 3_600L + 31 * 60L + 31L))
    }

    @Test
    fun `a spoken 1 is singular where the device's language has no singular`() = inLocale("ja") { c ->
        assertEquals("1 hour 1 minute 1 second", TimerMath.speakDuration(c, 3_661L))
        assertEquals("1 second", TimerMath.speakClock(c, 400L))
        assertEquals("2 hours 2 minutes 2 seconds", TimerMath.speakDuration(c, 7_322L))
    }

    @Test
    fun `a spoken duration reads the same where the device's language counts 0 as singular`() = inLocale("fr") { c ->
        // A duration leaves its zero parts out and has its own string for none left, so no 0
        // reaches a plural here. The hue is where a 0 does.
        assertEquals("0 seconds", TimerMath.speakDuration(c, 0L))
        assertEquals("1 hour 1 minute 1 second", TimerMath.speakDuration(c, 3_661L))
        assertEquals("2 hours 2 minutes 2 seconds", TimerMath.speakDuration(c, 7_322L))
    }

    @Test
    fun `tap while idle starts timer from now`() {
        assertEquals(1_030_000L, TimerMath.newEndTime(1_000_000L, 0L, 30_000L))
    }

    @Test
    fun `tap while running extends the end time`() {
        // running until 1_060_000, +1m -> 1_120_000
        assertEquals(1_120_000L, TimerMath.newEndTime(1_000_000L, 1_060_000L, 60_000L))
    }

    @Test
    fun `tap after expiry starts fresh from now, not from the stale end`() {
        assertEquals(1_030_000L, TimerMath.newEndTime(1_000_000L, 900_000L, 30_000L))
    }

    @Test
    fun `additive taps accumulate - brief example`() {
        // +1m, +1m, +30s at the same instant -> one 2:30 timer
        val now = 1_000_000L
        var end = 0L
        end = TimerMath.newEndTime(now, end, 60_000L)
        end = TimerMath.newEndTime(now, end, 60_000L)
        end = TimerMath.newEndTime(now, end, 30_000L)
        assertEquals(now + 150_000L, end)
    }

    @Test
    fun `clock formatting rounds up partial seconds`() {
        assertEquals("2:30", TimerMath.formatClock(150_000L))
        assertEquals("2:30", TimerMath.formatClock(149_400L)) // 149.4s displays as 2:30
        assertEquals("0:00", TimerMath.formatClock(0L))
        assertEquals("0:00", TimerMath.formatClock(-5L))
        assertEquals("12:00", TimerMath.formatClock(720_000L))
        assertEquals("1:02:05", TimerMath.formatClock(3_725_000L))
    }

    @Test
    fun `increment labels`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        assertEquals("30s", TimerMath.formatIncrement(context, 30))
        assertEquals("1m", TimerMath.formatIncrement(context, 60))
        assertEquals("5m", TimerMath.formatIncrement(context, 300))
        assertEquals("1m 30s", TimerMath.formatIncrement(context, 90))
        assertEquals("+1m 30s", TimerMath.formatAddIncrement(context, 90))
    }

    @Test
    fun `spoken remaining time rounds up partial seconds like the clock`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        // The readout shows 0:01 for 1 ms left; TalkBack must not say "0 seconds" for it.
        assertEquals("1 second", TimerMath.speakClock(context, 1L))
        assertEquals("1 minute 30 seconds", TimerMath.speakClock(context, 89_001L))
        assertEquals("2 minutes", TimerMath.speakClock(context, 120_000L))
        assertEquals("0 seconds", TimerMath.speakClock(context, -5_000L))
    }

    @Test
    fun `time gone by counts a second once it is over`() {
        assertEquals("0:00", TimerMath.formatElapsed(-5))
        assertEquals("0:00", TimerMath.formatElapsed(999))
        assertEquals("0:01", TimerMath.formatElapsed(1_000))
        assertEquals("1:00", TimerMath.formatElapsed(60_999))
    }
}
