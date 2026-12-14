package com.merrimentlabs.ducky

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.requestFocus
import org.junit.Assert.assertFalse
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings and the licenses screen inside MainActivity, on a phone-height window: the gear,
 * the back arrows, the system Back (BackHandler), and the About card brought back into view
 * when the licenses screen closes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class SettingsNavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val app: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        reset()
        rule.manualClock()
    }

    @After
    fun tearDown() = reset()

    private fun reset() = runBlocking {
        TimerStore.clearTimer(app)
        TimerStore.setStyle(app, TimerStore.DEFAULT_STYLE)
    }

    private val licensesRow = "Open-source notices, The open-source software Ducky is built with"

    private fun openSettings() {
        rule.awaitNode { onNodeWithContentDescription("Settings") }.performClick()
        rule.awaitNode { onNodeWithText("Vibrate") }
    }

    private fun systemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.pump(5)
    }

    /** The About card scrolls back into view with an animation: pump until it is on screen. */
    private fun awaitLicensesRowOnScreen() {
        val deadline = System.currentTimeMillis() + 5_000
        val node = rule.onNodeWithContentDescription(licensesRow)
        while (runCatching { node.assertIsDisplayed() }.isFailure) {
            if (System.currentTimeMillis() > deadline) { node.assertIsDisplayed(); return }
            rule.pump(1)
        }
    }

    private fun openLicenses() {
        // The row is below the fold; its one spoken action is the same click.
        rule.onNodeWithContentDescription(licensesRow).performSemanticsAction(SemanticsActions.OnClick)
        rule.awaitNode { onNodeWithText("Libraries") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    @Test
    fun `system Back closes Settings`() {
        openSettings()
        rule.onNodeWithText("Vibrate").assertIsDisplayed()
        systemBack()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    /** A hardware Escape key, pressed and released, as a laptop keyboard sends it. */
    private fun escape() {
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE))
        }
        rule.pump(5)
    }

    @Test
    fun `Escape closes Settings, as Back does`() {
        openSettings()
        escape()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    @Test
    fun `Escape closes Settings while a row has keyboard focus`() {
        openSettings()
        rule.onNodeWithText("Vibrate").performScrollTo()
        val row = rule.onNode(hasText("Vibrate", substring = true) and hasClickAction())
        row.requestFocus()
        row.assertIsFocused()
        escape()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    @Test
    fun `Escape from the licenses goes back one level, to Settings`() {
        openSettings()
        openLicenses()
        escape()
        rule.awaitNode { onNodeWithText("Vibrate") }
        rule.onNodeWithText("Libraries").assertDoesNotExist()
        escape()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    @Test
    fun `a canceled Escape release does not go back`() {
        openSettings()
        // What a window sends when it loses focus between the press and the release, for example
        // to the full-screen alarm: the release, marked canceled.
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
            rule.activity.dispatchKeyEvent(
                KeyEvent.changeFlags(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE), KeyEvent.FLAG_CANCELED),
            )
        }
        rule.pump(5)
        rule.onNodeWithText("Vibrate").assertExists()
    }

    @Test
    fun `Escape on the timer screen leaves the app open`() {
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        escape()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        assertFalse(rule.activity.isFinishing)
    }

    @Test
    fun `the back arrow closes Settings`() {
        openSettings()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    @Test
    fun `system Back from the licenses returns to Settings at the About card`() {
        openSettings()
        rule.onNodeWithContentDescription(licensesRow).assertIsNotDisplayed()
        openLicenses()
        systemBack()
        rule.awaitNode { onNodeWithContentDescription(licensesRow) }
        awaitLicensesRowOnScreen()
        rule.onNodeWithText("Libraries").assertDoesNotExist()
        // One more Back leaves Settings too.
        systemBack()
        rule.awaitNode { onNodeWithContentDescription("Settings") }
        rule.onNodeWithText("Vibrate").assertDoesNotExist()
    }

    @Test
    fun `the licenses back arrow returns to Settings at the About card`() {
        openSettings()
        openLicenses()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.awaitNode { onNodeWithContentDescription(licensesRow) }
        awaitLicensesRowOnScreen()
    }
}
