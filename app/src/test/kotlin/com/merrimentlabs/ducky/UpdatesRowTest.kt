package com.merrimentlabs.ducky

import android.Manifest
import android.app.Application
import android.app.job.JobScheduler
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.merrimentlabs.ducky.ui.SettingsScreen
import com.merrimentlabs.ducky.ui.TimerTheme
import com.merrimentlabs.ducky.update.FakeGitHub
import com.merrimentlabs.ducky.update.UpdateChecker
import com.merrimentlabs.ducky.update.UpdatePrefs
import com.merrimentlabs.ducky.update.WeeklyUpdateCheck
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The updates row in About (rule 35): off by default, quiet until asked, every answer a check can
 * give in the message bar, and the notification ask before the weekly check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h2200dp")
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class UpdatesRowTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application get() = rule.activity.application
    private val github = FakeGitHub()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before fun fakeGitHub() { UpdateChecker.factory = { github.checker } }
    @After fun realGitHub() { UpdateChecker.factory = { UpdateChecker() } }

    private var visible by mutableStateOf(true)
    private lateinit var inputMode: InputModeManager

    private fun show() {
        rule.setContent {
            TimerTheme {
                inputMode = LocalInputModeManager.current
                if (visible) SettingsScreen(onBack = {}, onOpenLicenses = {})
            }
        }
        rule.awaitNode { onNode(hasContentDescription("Check weekly") and hasClickAction()) }
    }

    /** Leaves Settings and comes back: nothing the page remembered survives, only what is stored. */
    private fun visitAgain() {
        rule.runOnIdle { visible = false }
        rule.waitForIdle()
        rule.runOnIdle { visible = true }
        rule.awaitNode { onNode(hasContentDescription("Check weekly") and hasClickAction()) }
    }

    private fun switch() = rule.onNode(hasContentDescription("Check weekly") and hasClickAction())
    private fun checkNow() = rule.onNode(hasContentDescription("Check for updates, ", substring = true) and hasClickAction())
    private fun line() = checkNow().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    private val idleOff = "Check for updates, Select to check now. The switch checks weekly."
    private val ask = "Ducky tells you about a new version with a notification. Allow notifications so it can show."

    @Test
    fun offByDefaultAndNothingIsContactedUntilAsked() {
        show()
        assertEquals(ToggleableState.Off, switch().fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(idleOff, line())
        rule.waitForIdle()
        assertTrue("nothing asked GitHub", github.asked.isEmpty())
        assertNull("no weekly job", scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        rule.onNodeWithText("Releases").assertDoesNotExist()
    }

    @Test
    fun theRowSitsAfterLicenseAndBeforeHelp() {
        show()
        val license = rule.onNode(hasContentDescription("License, ", substring = true)).fetchSemanticsNode().positionInRoot.y
        val updates = switch().fetchSemanticsNode().positionInRoot.y
        val help = rule.onNode(hasContentDescription("Help, ", substring = true)).fetchSemanticsNode().positionInRoot.y
        assertTrue(license < updates && updates < help)
    }

    @Test
    fun theSwitchMeetsTheOtherRowsTrailingIcons() {
        show()
        val license = rule.onNode(hasContentDescription("License, ", substring = true)).fetchSemanticsNode()
        val s = switch().fetchSemanticsNode()
        // The arrow's box ends 8dp in from the row's end and its ink 2.5dp further in; the switch's
        // box, which its track fills, ends at the ink (TwoTargetSwitchRowTest checks the pixels).
        val end = license.positionInRoot.x + license.size.width - with(rule.density) { 10.5.dp.toPx() }
        assertEquals(end, s.positionInRoot.x + s.size.width, with(rule.density) { 0.5.dp.toPx() })
    }

    @Test
    fun switchingOnSchedulesTheWeeklyCheckAndExplainsBeforeAndroidAsks() {
        show()
        switch().performClick()
        assertTrue(UpdatePrefs(app).weekly)
        assertEquals("the first check waits for the week's last day", WeeklyUpdateCheck.FLEX_MS, scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)?.flexMillis)
        assertEquals("Check for updates, Checks weekly. Select to check now.", line())
        assertTrue("switching on asks GitHub nothing by itself", github.asked.isEmpty())
        // Rule 17: one sentence of why, then Not now and Continue; Android's question only from Continue.
        rule.onNodeWithText(ask).assertExists()
        assertNull(shadowOf(rule.activity).lastRequestedPermission)
        rule.onNodeWithText("Continue").performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(rule.activity).lastRequestedPermission?.requestedPermissions?.toList())
        assertFalse("the ask is remembered with the alarm card's", NotificationAsk.pending(app))
    }

    @Test
    fun aSentenceLeftUnansweredShowsAgainOnTheNextVisit() {
        show()
        switch().performClick()
        rule.onNodeWithText(ask).assertExists()
        visitAgain()
        rule.onNodeWithText(ask).assertExists()
        rule.onNodeWithText("Continue").performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(rule.activity).lastRequestedPermission?.requestedPermissions?.toList())
    }

    @Test
    fun afterNotNowTheSentenceDoesNotComeBack() {
        show()
        switch().performClick()
        rule.onNodeWithText("Not now").performClick()
        visitAgain()
        rule.onNodeWithText(ask).assertDoesNotExist()
    }

    @Test
    fun anUnansweredSentenceStaysAwayOnceAndroidWouldNotAsk() {
        show()
        switch().performClick()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        visitAgain()
        rule.onNodeWithText(ask).assertDoesNotExist()
    }

    private val offNote = "Notifications are off, so a new version won't be announced"

    /** Android's rationale flag as it would stand now. */
    private fun rationale(on: Boolean) = shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, on)

    /** Ducky asks and Android answers "Don't allow", as Android leaves its flags (rule 18 reads the answer). */
    private fun dontAllow(rationaleAfter: Boolean) {
        NotificationAsk.beforeAsking(rule.activity)
        rationale(rationaleAfter)
        NotificationAsk.recordAnswer(rule.activity, granted = false)
    }

    /** The first "Don't allow" (Android then offers a rationale), then the second (it no longer does). */
    private fun refuseTwice() {
        rationale(false)
        dontAllow(rationaleAfter = true)
        dontAllow(rationaleAfter = false)
    }

    private fun noteAction(): String? = listOf("Allow notifications", "Open Settings")
        .firstOrNull { rule.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun neverAskedSwitchingOnShowsTheSentenceAndNoNote() {
        show()
        switch().performClick()
        rule.onNodeWithText(ask).assertExists()
        rule.onNodeWithText(offNote).assertDoesNotExist()
    }

    @Test
    fun refusedOnceTheNoteOffersAllowNotifications() {
        UpdatePrefs(app).weekly = true
        rationale(false)
        dontAllow(rationaleAfter = true)
        show()
        rule.onNodeWithText(offNote).assertExists()
        assertEquals("Allow notifications", noteAction())
    }

    @Test
    fun refusedTwiceTheNoteOffersOpenSettingsUntilNotificationsAreAllowed() {
        UpdatePrefs(app).weekly = true
        refuseTwice()
        show()
        rule.onNodeWithText(offNote).assertExists()
        assertEquals("Open Settings", noteAction())
        // Allowed in Android's settings, then taken back: the refusal no longer stands, Android would ask.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        visitAgain()
        rule.onNodeWithText(offNote).assertDoesNotExist()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        visitAgain()
        assertEquals("Allow notifications", noteAction())
    }

    @Test
    fun allowedThenTakenBackSwitchingOnShowsTheSentence() {
        // Asked once and allowed; later revoked in Android's settings or by its reset for unused apps.
        rationale(false)
        NotificationAsk.beforeAsking(rule.activity)
        NotificationAsk.recordAnswer(rule.activity, granted = true)
        show()
        switch().performClick()
        rule.onNodeWithText(ask).assertExists()
        assertEquals(null, noteAction())
    }

    @Test
    fun aFirstQuestionDismissedWithBackStillLetsAndroidAsk() {
        show()
        switch().performClick()
        rule.onNodeWithText("Continue").performClick()
        // Back on Android's dialog: no grant, and no rationale either.
        rationale(false)
        NotificationAsk.recordAnswer(rule.activity, granted = false)
        visitAgain()
        rule.onNodeWithText(offNote).assertExists()
        assertEquals("Allow notifications", noteAction())
    }

    @Test
    fun androidAnsweringWithoutADialogAfterAnEarlierAskIsRefusedForGood() {
        UpdatePrefs(app).weekly = true
        rationale(false)
        NotificationAsk.markAsked(app)
        dontAllow(rationaleAfter = false)
        show()
        assertEquals("Open Settings", noteAction())
    }

    @Test
    fun afterOneRefusalTheNoteOffersAllowNotificationsWhichAsksAndroidDirectly() {
        // One "Don't allow": Android would still ask once more.
        UpdatePrefs(app).weekly = true
        rationale(false)
        dontAllow(rationaleAfter = true)
        show()
        rule.onNodeWithText(ask).assertDoesNotExist()
        rule.onNodeWithText(offNote).assertExists()
        rule.onNodeWithText("Open Settings").assertDoesNotExist()
        rule.onNodeWithText("Allow notifications").performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(rule.activity).lastRequestedPermission?.requestedPermissions?.toList())
        assertTrue("no Settings page opened", shadowOf(app).nextStartedActivity?.action != Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    }

    @Test
    fun afterNotNowTheNoteOffersAllowNotifications() {
        show()
        switch().performClick()
        rule.onNodeWithText("Not now").performClick()
        rule.onNodeWithText(offNote).assertExists()
        rule.onNodeWithText("Allow notifications").performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(rule.activity).lastRequestedPermission?.requestedPermissions?.toList())
    }

    @Test
    fun notificationsTurnedOffLaterShowTheNoteWithOpenSettings() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        show()
        switch().performClick()
        rule.onNodeWithText(offNote).assertDoesNotExist()
        shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(false)
        visitAgain()
        rule.onNodeWithText(offNote).assertExists()
        rule.onNodeWithText("Open Settings").assertExists()
        rule.onNodeWithText("Allow notifications").assertDoesNotExist()
    }

    @Test
    fun allowingNotificationsClearsTheNote() {
        show()
        switch().performClick()
        rule.onNodeWithText("Not now").performClick()
        rule.onNodeWithText(offNote).assertExists()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        visitAgain()
        rule.onNodeWithText(offNote).assertDoesNotExist()
    }

    @Test
    fun withTheSwitchOffThereIsNoNote() {
        NotificationAsk.markAsked(app)
        show()
        rule.onNodeWithText(offNote).assertDoesNotExist()
    }

    @Test
    fun notNowKeepsTheSwitchOnAndAsksNothing() {
        show()
        switch().performClick()
        rule.onNodeWithText("Not now").performClick()
        assertNull(shadowOf(rule.activity).lastRequestedPermission)
        rule.onNodeWithText(ask).assertDoesNotExist()
        assertTrue(UpdatePrefs(app).weekly)
    }

    @Test
    fun withNotificationsAllowedSwitchingOnAsksNothing() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        show()
        switch().performClick()
        rule.onNodeWithText(ask).assertDoesNotExist()
        rule.onNodeWithText(offNote).assertDoesNotExist()
        assertNull(shadowOf(rule.activity).lastRequestedPermission)
    }

    @Test
    fun withNotificationsRefusedForGoodANoteOffersOpenSettings() {
        refuseTwice()
        show()
        switch().performClick()
        rule.onNodeWithText(ask).assertDoesNotExist()
        rule.onNodeWithText(offNote).assertExists()
        rule.onNodeWithText("Open Settings").performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(app.packageName, opened.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun switchingOffCancelsTheWeeklyCheck() {
        show()
        switch().performClick()
        rule.onNodeWithText("Not now").performClick()
        switch().performClick()
        assertFalse(UpdatePrefs(app).weekly)
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
        assertEquals(idleOff, line())
    }

    @Test
    fun anInstallThatHadTheWeeklyCheckOnShowsItOn() {
        UpdatePrefs(app).weekly = true
        show()
        assertEquals(ToggleableState.On, switch().fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        assertTrue(github.asked.isEmpty())
    }

    /** Presses the row, waits for the bar to say [words], and checks the row's line didn't change. */
    private fun answers(words: String) {
        checkNow().performSemanticsAction(SemanticsActions.OnClick)
        rule.awaitNode { onNode(hasText(words)) }
        assertEquals("the row's line still explains the row", idleOff, line())
    }

    @Test
    fun theLatestVersionIsSaidInTheBar() {
        github.body = """{"tag_name":"v0.0.1"}"""
        show()
        answers("You have the latest version")
        assertEquals(1, github.asked.size)
        rule.onNode(hasContentDescription("Close") and hasClickAction()).performClick()
        rule.onNodeWithText("You have the latest version").assertDoesNotExist()
    }

    @Test
    fun aNewerVersionOpensItsPageOnlyFromViewRelease() {
        github.body = """{"tag_name":"v9.0.0","html_url":"https://example.com/elsewhere"}"""
        show()
        answers("Version 9.0.0 is available")
        assertNull("nothing left the app on its own", shadowOf(app).nextStartedActivity)
        rule.onNode(hasText("View release") and hasClickAction()).performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened?.action)
        assertEquals("https://github.com/jessejamesjohnston/ducky/releases/latest", opened?.dataString)
        rule.onNodeWithText("Version 9.0.0 is available").assertDoesNotExist()
    }

    @Test
    fun noConnectionAndOddAnswersSayWhatHappenedAndEachReplacesTheLast() {
        github.offline = true
        show()
        answers("Couldn't reach GitHub. Check your connection and try again.")
        github.offline = false
        github.code = 404
        answers("No release is published yet")
        assertTrue("the new bar replaced the old", rule.onAllNodes(hasText("Couldn't reach GitHub. Check your connection and try again.")).fetchSemanticsNodes().isEmpty())
        github.code = 500
        answers("GitHub didn't answer with a release. Try again later.")
        assertEquals(3, github.asked.size)
    }

    private fun closeButton() = rule.onNode(hasContentDescription("Close") and hasClickAction())
    private fun viewRelease() = rule.onNode(hasText("View release") and hasClickAction())
    private fun tab(from: androidx.compose.ui.test.SemanticsNodeInteraction, shift: Boolean = false) = from.performKeyInput {
        if (shift) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab)
    }

    @Test
    fun withTheBarShowingItsControlsAreTheNextTabStopsAfterTheRowThenTheSwitch() {
        github.body = """{"tag_name":"v9.0.0"}"""
        show()
        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        checkNow().requestFocus()
        checkNow().performKeyInput { pressKey(Key.Enter) }
        rule.awaitNode { onNode(hasText("Version 9.0.0 is available")) }
        checkNow().assertIsFocused()
        tab(checkNow())
        viewRelease().assertIsFocused()
        tab(viewRelease())
        closeButton().assertIsFocused()
        tab(closeButton())
        switch().assertIsFocused()
        tab(switch(), shift = true)
        closeButton().assertIsFocused()
        tab(closeButton(), shift = true)
        viewRelease().assertIsFocused()
        tab(viewRelease(), shift = true)
        checkNow().assertIsFocused()
    }

    @Test
    fun aPlainAnswersCloseIsTheNextStopAndClosingItReturnsFocusToTheRow() {
        github.body = """{"tag_name":"v0.0.1"}"""
        show()
        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        checkNow().requestFocus()
        checkNow().performKeyInput { pressKey(Key.Enter) }
        rule.awaitNode { onNode(hasText("You have the latest version")) }
        checkNow().assertIsFocused()
        tab(checkNow())
        closeButton().assertIsFocused()
        tab(closeButton())
        switch().assertIsFocused()
        tab(switch(), shift = true)
        closeButton().assertIsFocused()
        closeButton().performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        rule.onNodeWithText("You have the latest version").assertDoesNotExist()
        checkNow().assertIsFocused()
    }

    @Test
    fun withoutTheBarTheSwitchFollowsTheRow() {
        show()
        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        checkNow().requestFocus()
        tab(checkNow())
        switch().assertIsFocused()
    }

    @Test
    fun theLineReadsCheckingForTheWholeOfASlowOfflineWait() {
        val release = CountDownLatch(1)
        github.stream = { release.await(5, TimeUnit.SECONDS); throw java.net.SocketTimeoutException("timed out") }
        show()
        checkNow().performSemanticsAction(SemanticsActions.OnClick)
        repeat(5) {
            rule.awaitNode { onNode(hasContentDescription("Check for updates, Checking GitHub…")) }
            Thread.sleep(100)
        }
        release.countDown()
        rule.awaitNode { onNode(hasText("Couldn't reach GitHub. Check your connection and try again.")) }
        assertEquals(idleOff, line())
    }

    @Test
    fun aSecondPressWhileACheckRunsIsIgnored() {
        val release = CountDownLatch(1)
        github.stream = { release.await(5, TimeUnit.SECONDS); ByteArrayInputStream("""{"tag_name":"v0.0.1"}""".toByteArray()) }
        show()
        checkNow().performSemanticsAction(SemanticsActions.OnClick)
        rule.awaitNode { onNode(hasContentDescription("Check for updates, Checking GitHub…")) }
        checkNow().performSemanticsAction(SemanticsActions.OnClick)
        release.countDown()
        rule.awaitNode { onNode(hasText("You have the latest version")) }
        assertEquals(1, github.asked.size)
    }
}
