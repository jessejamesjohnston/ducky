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
class UpdatesRowTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application get() = rule.activity.application
    private val github = FakeGitHub()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before fun fakeGitHub() { UpdateChecker.factory = { github.checker } }
    @After fun realGitHub() { UpdateChecker.factory = { UpdateChecker() } }

    private var visible by mutableStateOf(true)

    private fun show() {
        rule.setContent { TimerTheme { if (visible) SettingsScreen(onBack = {}, onOpenLicenses = {}) } }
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
        val end = license.positionInRoot.x + license.size.width - with(rule.density) { 8.dp.toPx() }
        assertEquals(end, s.positionInRoot.x + s.size.width, with(rule.density) { 2.dp.toPx() })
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
        assertTrue("the ask is remembered with the alarm card's", !NotificationAsk.androidWillAsk(app, null))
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

    @Test
    fun afterOneRefusalTheNoteOffersAllowNotificationsWhichAsksAndroidDirectly() {
        // One "Don't allow": Android would still ask once more.
        UpdatePrefs(app).weekly = true
        NotificationAsk.markAsked(app)
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, true)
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
        NotificationAsk.markAsked(app)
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
