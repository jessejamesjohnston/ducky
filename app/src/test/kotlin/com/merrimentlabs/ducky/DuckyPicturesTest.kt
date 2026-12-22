package com.merrimentlabs.ducky

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.merrimentlabs.ducky.ui.AppStyle
import com.merrimentlabs.pictures.Look
import com.merrimentlabs.pictures.PictureKit
import com.merrimentlabs.pictures.PictureStage
import com.merrimentlabs.pictures.PictureWindow
import com.merrimentlabs.pictures.Shot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Ducky's screens as reference pictures (see PictureKit). The app's classes are instrumented so
 * they read Robolectric's clock, which stands still: a running timer is drawn at the same second,
 * and the water at the same height, every time.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], instrumentedPackages = ["com.merrimentlabs.ducky"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DuckyPicturesTest(@Suppress("unused") private val file: String, private val shot: Shot, private val look: Look) {
    @get:Rule val rule = createEmptyComposeRule()

    private val context: Application = org.robolectric.RuntimeEnvironment.getApplication()
    private val realWidgetRefresher = TimerController.widgetRefresher

    @Before fun setUp() {
        TimerController.widgetRefresher = {}
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowSystemClock.advanceBy(Duration.ofDays(20_000))
        FullScreenTip.dismiss(context)
        reset()
    }

    @After fun tearDown() {
        reset()
        TimerController.resetWidgetDelivery()
        TimerController.widgetRefresher = realWidgetRefresher
    }

    private fun reset() = runBlocking {
        TimerStore.clearTimer(context)
        TimerStore.setStyle(context, TimerStore.DEFAULT_STYLE)
        TimerStore.setSeedColor(context, TimerStore.DEFAULT_SEED)
        TimerStore.setHighContrast(context, false)
    }

    @Test fun picture() = PictureKit.check(rule, shot, look)

    companion object {
        private const val MINUTE = 60_000L
        /** The duck has landed and is in its first burst of celebration. */
        private const val LANDED = 2_300L
        private val FOLD = Look(PictureWindow.FOLD)

        private fun PictureStage.timer(save: suspend () -> Unit) {
            runBlocking { save() }
            launch<MainActivity>()
        }

        private fun PictureStage.alarm(at: Long, style: AppStyle = AppStyle.MOUNTAIN_VIEW) {
            runBlocking {
                TimerStore.setStyle(context, style.key)
                TimerStore.setTimer(context, System.currentTimeMillis(), 5 * MINUTE)
                TimerStore.setRinging(context, System.currentTimeMillis() - 4_000)
            }
            launch<AlarmActivity>()
            waitForText("ringing for", ignoreCase = true)
            settle = at
        }

        private val SHOTS = listOf(
            Shot("timer", "idle", Look.EVERY + FOLD) {
                timer { }
                waitForText("Add time to start")
            },
            Shot("timer", "running", Look.EVERY + FOLD) {
                timer { TimerStore.setTimer(context, System.currentTimeMillis() + 14 * MINUTE + 25_000, 20 * MINUTE) }
                waitForText("Tap to pause")
            },
            Shot("timer", "paused", Look.BRIEF) {
                timer {
                    TimerStore.setTimer(context, System.currentTimeMillis() + 4 * MINUTE, 10 * MINUTE)
                    TimerStore.setPaused(context, 4 * MINUTE)
                }
                waitForText("tap to resume")
            },
            Shot("timer", "ringing", Look.EVERY + FOLD) {
                timer {
                    TimerStore.setTimer(context, System.currentTimeMillis(), 5 * MINUTE)
                    TimerStore.setRinging(context, System.currentTimeMillis() - 4_000)
                }
                waitForText("Stop")
                settle = LANDED
            },
            // Notifications refused: the banner stays through every ring, over the buttons that end it.
            Shot("timer", "ringing-banner", listOf(Look(PictureWindow.PHONE), Look.LARGE_TEXT, Look(PictureWindow.PHONE_LANDSCAPE), Look(PictureWindow.LAPTOP), Look(PictureWindow.SMALLEST))) {
                val nm = context.getSystemService(NotificationManager::class.java)
                shadowOf(nm).setNotificationsEnabled(false)
                timer {
                    TimerStore.setTimer(context, System.currentTimeMillis(), 5 * MINUTE)
                    TimerStore.setRinging(context, System.currentTimeMillis() - 4_000)
                }
                waitForText("Notifications are off")
                settle = LANDED
            },
            Shot("alarm", "ringing", Look.EVERY + FOLD) { alarm(LANDED) },
            Shot("alarm", "london", Look.BRIEF) { alarm(LANDED, AppStyle.LONDON) },
            Shot("alarm", "beijing", Look.BRIEF) { alarm(LANDED, AppStyle.BEIJING) },
            Shot("alarm", "high-contrast", Look.PHONE) {
                runBlocking { TimerStore.setHighContrast(context, true) }
                alarm(LANDED)
            },
            // Phone landscape and a split screen: the least height the alarm gets.
            Shot("alarm", "short", listOf(Look(PictureWindow.PHONE_LANDSCAPE), Look(PictureWindow.PHONE_LANDSCAPE, fontScale = 2f))) { alarm(LANDED) },
            Shot("timer", "running-short", listOf(Look(PictureWindow.PHONE_LANDSCAPE))) {
                timer { TimerStore.setTimer(context, System.currentTimeMillis() + 14 * MINUTE + 25_000, 20 * MINUTE) }
                waitForText("Tap to pause")
            },
            // The README's pictures (tools/readme-images).
            Shot("readme", "pond", listOf(Look(PictureWindow.README_PHONE))) {
                timer { TimerStore.setTimer(context, System.currentTimeMillis() + 20_500, MINUTE) }
                waitForText("Tap to pause")
            },
            Shot("readme", "pond-wide", listOf(Look(PictureWindow.README_TABLET))) {
                timer { TimerStore.setTimer(context, System.currentTimeMillis() + 3 * MINUTE + 54_500, 5 * MINUTE) }
                waitForText("Tap to pause")
            },
            Shot("readme", "alarm", listOf(Look(PictureWindow.README_PHONE))) { alarm(LANDED) },
            Shot("readme", "settings", listOf(Look(PictureWindow.README_PHONE))) {
                timer { }
                waitForText("Add time to start")
                tapLabel("Settings")
                waitForText("Time buttons")
            },
        ) + listOf(200L, 500L, 700L, 900L, 1_100L, 1_400L).map { at ->
            // The arrival, moment by moment: water, leap, landing.
            Shot("arrival", at.toString().padStart(4, '0'), listOf(Look(PictureWindow.PHONE))) { alarm(at) }
        } + listOf(
            Shot("settings", "top", Look.EVERY + FOLD) {
                timer { }
                waitForText("Add time to start")
                tapLabel("Settings")
                waitForText("Time buttons")
            },
            Shot("settings", "about", Look.EVERY) {
                timer { }
                waitForText("Add time to start")
                tapLabel("Settings")
                waitForText("Time buttons")
                scrollToEnd()
            },
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots(): List<Array<Any>> {
            PictureKit.assertNoStrays(SHOTS)
            return Shot.cases(SHOTS)
        }
    }
}
