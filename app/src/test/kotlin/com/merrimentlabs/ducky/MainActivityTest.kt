package com.merrimentlabs.ducky

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.graphics.toArgb
import android.view.KeyboardShortcutGroup
import android.view.WindowInsetsController
import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.ducky.ui.AppStyle
import com.merrimentlabs.ducky.ui.PRESET_SEEDS
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowAppTask

/**
 * The timer screen as a person uses it: quick-add, pause, cancel, the ringing actions, the
 * alarm-blocked banner and the settings pages it opens, the notification ask, Ctrl+comma, and
 * the launcher-icon swap on leaving. State is persisted BEFORE launch (empty rule), since the
 * screen's effects key off the first state it reads.
 */
@RunWith(RobolectricTestRunner::class)
// A phone-sized screen: Robolectric's default 320x470 dp puts the controls off the bottom.
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class MainActivityTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val realWidgetRefresher = TimerController.widgetRefresher
    private var scenario: ActivityScenario<MainActivity>? = null
    private var activity: MainActivity? = null
    private val controllerMutex =
        TimerController::class.java.getDeclaredField("mutex").apply { isAccessible = true }
            .get(null) as kotlinx.coroutines.sync.Mutex

    @Before
    fun reset() {
        TimerController.widgetRefresher = {}
        resetStore()
    }

    @After
    fun restore() {
        scenario?.close()
        shadowOf(context as android.app.Application).checkActivities(false)
        // A request* command may still be running under the controller's lock: let it finish.
        runBlocking { controllerMutex.lock(); controllerMutex.unlock() }
        TimerController.resetWidgetDelivery()
        TimerController.widgetRefresher = realWidgetRefresher
        resetStore()
    }

    private fun resetStore() = runBlocking {
        TimerStore.clearTimer(context)
        TimerStore.setStyle(context, TimerStore.DEFAULT_STYLE)
        TimerStore.setSeedColor(context, TimerStore.DEFAULT_SEED)
    }

    private fun state() = runBlocking { TimerStore.state(context) }

    private fun launch(): MainActivity {
        rule.manualClock()
        scenario = ActivityScenario.launch(MainActivity::class.java).also { sc ->
            sc.onActivity { activity = it }
        }
        return activity!!
    }

    private fun settle() = repeat(3) {
        rule.pump(1)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitTrue(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!done()) {
            if (System.currentTimeMillis() > deadline) fail("condition not reached in 5 s")
            rule.pump(1)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun alarmChannel(importance: Int) {
        nm.deleteNotificationChannel(TimerController.ALARM_CHANNEL_ID)
        nm.createNotificationChannel(NotificationChannel(TimerController.ALARM_CHANNEL_ID, "alarm", importance))
    }

    private fun grantNotifications() =
        shadowOf(context as android.app.Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    /**
     * Delivers the system's answer to a permission request the way ComponentActivity does: as an
     * activity result carrying the permissions and their grant results.
     */
    private fun answerPermissionRequest(request: ShadowActivity.PermissionsRequest, result: Int) {
        val data = Intent()
            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSIONS, request.requestedPermissions)
            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, intArrayOf(result))
        activity!!.activityResultRegistry.dispatchResult(request.requestCode, android.app.Activity.RESULT_OK, data)
    }

    // ---- Launch ----

    @Test
    fun `opening the app re-arms a running timer whose alarm is gone`() {
        // As Android 14 leaves it after a force-stop: the deadline is saved, the alarm is not.
        val end = System.currentTimeMillis() + 10 * 60_000L
        runBlocking { TimerStore.setTimer(context, end, 10 * 60_000L) }
        val alarms = shadowOf(context.getSystemService(android.app.AlarmManager::class.java))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        launch()
        awaitTrue { alarms.scheduledAlarms.any { it.triggerAtMs == end } }
    }

    // ---- Countdown controls ----

    @Test
    fun `a quick-add tile starts a timer and the readout counts it`() {
        grantNotifications()
        launch()
        rule.awaitNode { onNodeWithText("Add time to start") }
        rule.onNodeWithContentDescription("Cancel timer").assertIsNotEnabled()

        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.performClick()
        awaitTrue { state().totalMillis == 30_000L }
        assertTrue(state().isRunning(System.currentTimeMillis()))
        rule.awaitNode { onNodeWithText("Tap to pause") }
        rule.awaitNode { onNodeWithContentDescription("seconds remaining", substring = true) }
        rule.onNodeWithContentDescription("Cancel timer").assertIsEnabled()
    }

    @Test
    fun `tapping the pond pauses and resumes, and Cancel clears`() {
        grantNotifications()
        runBlocking { TimerController.addTime(context, 300_000L) }
        launch()
        rule.awaitNode { onNodeWithText("Tap to pause") }.performClick()
        awaitTrue { state().isPaused }
        rule.awaitNode { onNodeWithText("Paused · tap to resume") }
        rule.awaitNode { onNodeWithContentDescription("Timer paused, ", substring = true) }

        rule.onNodeWithText("Paused · tap to resume").performClick()
        awaitTrue { state().isRunning(System.currentTimeMillis()) }
        rule.awaitNode { onNodeWithText("Tap to pause") }

        rule.onNodeWithContentDescription("Cancel timer").performClick()
        awaitTrue { state().totalMillis == 0L }
        rule.awaitNode { onNodeWithText("Add time to start") }
    }

    @Test
    fun `the pond takes keyboard focus while a timer runs`() {
        grantNotifications()
        runBlocking { TimerController.addTime(context, 300_000L) }
        launch()
        val pond = rule.awaitNode { onNodeWithText("Tap to pause") }
        pond.performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        rule.onNodeWithText("Tap to pause").assertIsFocused()
    }

    // ---- Ringing ----

    @Test
    fun `a ring in the app offers Stop, and Stop ends this ring`() {
        grantNotifications()
        val session = ringing()
        launch()
        rule.awaitNode { onNodeWithText("Time's up") }
        rule.awaitNode { onNodeWithText("1:00 timer · ringing for", substring = true) }
        rule.onNodeWithContentDescription("Add 30 seconds").assertDoesNotExist()
        rule.awaitNode { onNodeWithContentDescription("Stop alarm") }.performClick()
        awaitTrue { !state().isRinging }
        assertNotEquals(session, state().ringingSinceMillis)
        rule.awaitNode { onNodeWithText("Add time to start") }
    }

    @Test
    fun `the pond's controls work while an answered ring's picture fades`() {
        grantNotifications()
        ringing()
        launch()
        rule.awaitNode { onNodeWithContentDescription("Stop alarm") }.performClick()
        awaitTrue { !state().isRinging }
        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.performClick()
        awaitTrue { state().isRunning(System.currentTimeMillis()) }
        rule.awaitNode { onNodeWithText("Tap to pause") }
        rule.pump(30)
        rule.onNodeWithText("Time's up").assertDoesNotExist()
    }

    @Test
    fun `on a phone the headline leaves room for the alarm's card, which Android drops down over the app`() {
        grantNotifications()
        ringing()
        launch()
        val top = rule.awaitNode { onNodeWithText("Time's up") }.getUnclippedBoundsInRoot().top
        assertTrue("$top", top >= 120.dp)
    }

    private fun bothAnswersKeepTheirHeight(windowHeight: Int) {
        // Notifications refused: the banner stays up through every ring, and this screen is then the
        // only one that can stop the alarm.
        shadowOf(nm).setNotificationsEnabled(false)
        NotificationAsk.markAsked(context)
        ringing()
        launch()
        for (answer in listOf("Stop alarm", "Add one more minute")) {
            val box = rule.awaitNode { onNodeWithContentDescription(answer) }.getUnclippedBoundsInRoot()
            assertEquals("$answer at $box", 72f, box.height.value, 0.5f)
            assertTrue("$answer at $box", box.top >= 0.dp && box.bottom <= windowHeight.dp)
        }
    }

    // Native graphics here: the default renderer measures text far too narrow, so nothing would wrap.
    @Test
    @Config(qualifiers = "w411dp-h420dp", fontScale = 2f)
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `at the largest text in a split screen under a banner both answers keep their height`() = bothAnswersKeepTheirHeight(420)

    @Test
    @Config(qualifiers = "w320dp-h320dp")
    fun `in the smallest window under a banner both answers keep their height`() = bothAnswersKeepTheirHeight(320)

    @Test
    @Config(qualifiers = "w915dp-h412dp-land", fontScale = 2f)
    fun `on a phone's side under a banner both answers keep their height`() = bothAnswersKeepTheirHeight(412)

    @Test
    fun `+1 min in the app turns the ring into a fresh minute`() {
        grantNotifications()
        ringing()
        launch()
        rule.awaitNode { onNodeWithContentDescription("Add one more minute") }.performClick()
        awaitTrue { state().isRunning(System.currentTimeMillis()) }
        assertEquals(TimerController.EXTEND_MILLIS, state().totalMillis)
        rule.awaitNode { onNodeWithText("Tap to pause") }
    }

    private fun ringing(): Long = runBlocking {
        TimerStore.setTimer(context, System.currentTimeMillis() - 5_000L, 60_000L)
        val session = System.currentTimeMillis() - 5_000L
        TimerStore.setRinging(context, session)
        session
    }

    // ---- Alarm-blocked banner ----

    @Test
    fun `the full-screen banner opens the full-screen-intent page for this app`() {
        // Robolectric has no shadow for canUseFullScreenIntent: the binder stub answers false.
        grantNotifications()
        launch()
        rule.awaitNode { onNodeWithText("Let the alarm fill the screen when time's up, even on the lock screen") }
            .performClick()
        val started = shadowOf(activity!!).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, started.action)
        assertEquals("package:${context.packageName}", started.dataString)
    }

    @Test
    fun `a quiet alarm channel banner opens that channel's settings`() {
        grantNotifications()
        alarmChannel(NotificationManager.IMPORTANCE_DEFAULT)
        launch()
        rule.awaitNode {
            onNodeWithText("Timer alarms are set not to pop up, so the alarm can't show")
        }.performClick()
        val started = shadowOf(activity!!).nextStartedActivity
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, started.action)
        assertEquals(TimerController.ALARM_CHANNEL_ID, started.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    @Test
    fun `a missing settings page falls back to the app's notification settings`() {
        grantNotifications()
        // Only the app notification page resolves; the full-screen page does not exist here.
        val app = context as android.app.Application
        shadowOf(app).checkActivities(true)
        val settingsApp = ComponentName("com.android.settings", "com.android.settings.AppNotifications")
        shadowOf(context.packageManager).addActivityIfNotPresent(settingsApp)
        shadowOf(context.packageManager).addIntentFilterForActivity(
            settingsApp,
            IntentFilter(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) },
        )
        launch()
        rule.awaitNode { onNodeWithText("Let the alarm fill the screen when time's up, even on the lock screen") }
            .performClick()
        val started = shadowOf(activity!!).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.action)
        assertEquals(context.packageName, started.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun `not now hides the full-screen tip, and it stays hidden`() {
        grantNotifications()
        launch()
        rule.awaitNode { onNodeWithText("Not now") }.performClick()
        awaitTrue { FullScreenTip.dismissed(context) }
        rule.pump()
        rule.onNodeWithText("Let the alarm fill the screen when time's up, even on the lock screen").assertDoesNotExist()
        assertNull("not now opened nothing", shadowOf(activity!!).nextStartedActivity)
    }

    @Test
    fun `the notifications banner has no not-now`() {
        shadowOf(nm).setNotificationsEnabled(false)
        NotificationAsk.markAsked(context)
        launch()
        // Refused for good, as recorded from Android's answer (asked before, and no dialog now).
        NotificationAsk.beforeAsking(activity!!)
        NotificationAsk.recordAnswer(activity!!, granted = false)
        scenario!!.moveToState(Lifecycle.State.STARTED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        rule.awaitNode { onNodeWithText("Notifications are off, so the alarm can't show when time's up") }
        rule.onNodeWithText("Not now").assertDoesNotExist()
        // Refused for good: the fix is Android's settings page.
        rule.onNodeWithText("Notifications are off, so the alarm can't show when time's up").performClick()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(activity!!).nextStartedActivity?.action)
    }

    @Test
    fun `after one no, the banner asks with the system dialog again instead of opening Settings`() {
        shadowOf(nm).setNotificationsEnabled(false)
        NotificationAsk.markAsked(context)
        launch()
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, true)
        // A resume re-reads whether Android would still show its dialog.
        scenario!!.moveToState(Lifecycle.State.STARTED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        rule.awaitNode { onNodeWithText("The alarm can't show when time's up") }
        rule.awaitNode { onNodeWithText("Allow notifications") }.performClick()
        val request = shadowOf(activity!!).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), request.requestedPermissions.toList())
        val next = shadowOf(activity!!).nextStartedActivity
        assertFalse("no Settings page: $next", next?.action.orEmpty().startsWith("android.settings"))
    }

    // ---- Notification ask (at the moment of need, never at launch) ----

    @Test
    fun `when a timer is set the reason shows first, Android's dialog opens only from Continue, then the answer shows`() {
        shadowOf(nm).setNotificationsEnabled(false)
        launch()
        rule.awaitNode { onNodeWithText("Add time to start") }
        // Nothing set yet: no ask, and no complaint about notifications.
        assertNull(shadowOf(activity!!).lastRequestedPermission)
        rule.onNodeWithText("Notifications are off, so the alarm can't show when time's up").assertDoesNotExist()

        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.performClick()
        rule.awaitNode {
            onNodeWithText("Ducky rings through a notification. Allow notifications so the alarm can show.")
        }
        rule.pump(2)
        assertNull("the reason is on screen before the dialog, not with it", shadowOf(activity!!).lastRequestedPermission)
        rule.onNodeWithText("Continue").performClick()
        awaitTrue { shadowOf(activity!!).lastRequestedPermission != null }
        val request = shadowOf(activity!!).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), request.requestedPermissions.toList())
        assertFalse(NotificationAsk.pending(context)) // remembered before the dialog shows

        // The first "Don't allow": Android then offers a rationale, so it would still ask, and the
        // banner asks with its dialog again.
        val rationale = { on: Boolean -> shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, on) }
        rationale(true)
        answerPermissionRequest(request, PackageManager.PERMISSION_DENIED)
        rule.awaitNode { onNodeWithText("The alarm can't show when time's up") }
        rule.awaitNode { onNodeWithText("Allow notifications") }.performClick()
        rule.awaitNode { onNodeWithText("Ducky rings through a notification. Allow notifications so the alarm can show.") }
        assertTrue("the first answer was recorded as not refused for good", NotificationAsk.androidWillAsk(context, null))
        val next = shadowOf(activity!!).nextStartedActivity
        assertFalse("no Settings page after one refusal: $next", next?.action.orEmpty().startsWith("android.settings"))
    }

    @Test
    fun `allowed then taken back, the banner asks with Android's dialog, not Settings`() {
        shadowOf(nm).setNotificationsEnabled(false)
        launch()
        // Asked once and allowed; the permission was later taken back (no rationale on Android 13+ then).
        NotificationAsk.beforeAsking(activity!!)
        NotificationAsk.recordAnswer(activity!!, granted = true)
        scenario!!.moveToState(Lifecycle.State.STARTED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.performClick()
        rule.awaitNode { onNodeWithText("The alarm can't show when time's up") }
        rule.awaitNode { onNodeWithText("Allow notifications") }.performClick()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(activity!!).lastRequestedPermission?.requestedPermissions?.toList())
    }

    @Test
    fun `not now asks nothing and leaves an Allow notifications banner for later`() {
        shadowOf(nm).setNotificationsEnabled(false)
        launch()
        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.performClick()
        rule.awaitNode { onNodeWithText("Not now") }.performClick()
        rule.awaitNode { onNodeWithText("The alarm can't show when time's up") }
        assertNull("nothing asked", shadowOf(activity!!).lastRequestedPermission)
        assertTrue("still unasked, so a later ask is Android's real first one", NotificationAsk.deferred(context))
        rule.onNodeWithText("Allow notifications").performClick()
        awaitTrue { shadowOf(activity!!).lastRequestedPermission != null }
    }

    @Test
    fun `after not now the banner and its Allow notifications button come back after every resume`() {
        shadowOf(nm).setNotificationsEnabled(false)
        launch()
        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.performClick()
        rule.awaitNode { onNodeWithText("Not now") }.performClick()
        rule.awaitNode { onNodeWithText("The alarm can't show when time's up") }
        repeat(2) {
            // Home and back, the screen off and on, the sound picker: a pause and a resume.
            scenario!!.moveToState(Lifecycle.State.STARTED)
            scenario!!.moveToState(Lifecycle.State.RESUMED)
            rule.pump(2)
            rule.awaitNode { onNodeWithText("The alarm can't show when time's up") }
            rule.onNodeWithText("Allow notifications").assertExists()
            rule.onNodeWithText("Continue").assertDoesNotExist()
        }
        rule.onNodeWithText("Allow notifications").performClick()
        awaitTrue { shadowOf(activity!!).lastRequestedPermission != null }
    }

    @Test
    fun `allowing notifications during a ring asks the ring service to repost its card`() {
        shadowOf(nm).setNotificationsEnabled(false)
        ringing()
        AlarmRingService.running = true
        try {
            launch()
            rule.awaitNode { onNodeWithText("Continue") }.performClick()
            awaitTrue { shadowOf(activity!!).lastRequestedPermission != null }
            val request = shadowOf(activity!!).lastRequestedPermission
            grantNotifications()
            answerPermissionRequest(request, PackageManager.PERMISSION_GRANTED)
            val started = generateSequence { shadowOf(context as android.app.Application).nextStartedService }
                .firstOrNull { it.action == AlarmRingService.ACTION_REPOST }
            assertNotNull("repost requested", started)
        } finally {
            AlarmRingService.running = false
        }
    }

    @Test
    fun `a timer already running when the app opens triggers the ask too`() {
        runBlocking { TimerController.addTime(context, 300_000L) }
        launch()
        rule.awaitNode { onNodeWithText("Continue") }.performClick()
        awaitTrue { shadowOf(activity!!).lastRequestedPermission != null }
        assertEquals(
            Manifest.permission.POST_NOTIFICATIONS,
            shadowOf(activity!!).lastRequestedPermission.requestedPermissions.single(),
        )
    }

    // ---- The window on a laptop ----

    private fun appearance() = activity!!.window.insetsController!!.systemBarsAppearance

    @Test
    fun `in light the caption and the bars sit on the page color with dark icons, and the task says Ducky`() {
        grantNotifications()
        launch()
        rule.pump(2)
        val light = WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        assertEquals(light, appearance() and light)
        assertTrue(appearance() and WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND != 0)
        // Robolectric keeps the last setTaskDescription in Activity's own field, with no accessor.
        val task = android.app.Activity::class.java.getDeclaredField("mTaskDescription")
            .apply { isAccessible = true }.get(activity!!) as android.app.ActivityManager.TaskDescription
        assertEquals("Ducky", task.label)
        val page = com.merrimentlabs.ducky.ui.Palette.light(TimerStore.DEFAULT_SEED, monochrome = false).background
        assertEquals(page.toArgb(), task.primaryColor)
    }

    @Test
    @Config(qualifiers = "night")
    fun `in dark the caption and the bars get light icons`() {
        grantNotifications()
        launch()
        rule.pump(2)
        assertEquals(0, appearance() and WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS)
        assertEquals(0, appearance() and WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
    }

    @Test
    fun `the system shortcuts sheet lists Ctrl+comma for Settings`() {
        grantNotifications()
        launch()
        val groups = mutableListOf<KeyboardShortcutGroup>()
        activity!!.onProvideKeyboardShortcuts(groups, null, 0)
        val item = groups.single { it.label == "Ducky" }.items.single()
        assertEquals("Settings", item.label)
        assertEquals(KeyEvent.KEYCODE_COMMA, item.keycode)
        assertEquals(KeyEvent.META_CTRL_ON, item.modifiers)
    }

    @Test
    fun `the main window declares the family's size and is resizable`() {
        val manifest = listOf(java.io.File("src/main/AndroidManifest.xml"), java.io.File("app/src/main/AndroidManifest.xml")).first { it.exists() }
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest)
        val ns = "http://schemas.android.com/apk/res/android"
        val activities = doc.getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as org.w3c.dom.Element }
            .single { it.getAttributeNS(ns, "name") == ".MainActivity" }
        assertEquals("true", main.getAttributeNS(ns, "resizeableActivity"))
        val layout = main.getElementsByTagName("layout").item(0) as org.w3c.dom.Element
        assertEquals("1040dp", layout.getAttributeNS(ns, "defaultWidth"))
        assertEquals("700dp", layout.getAttributeNS(ns, "defaultHeight"))
        assertEquals("320dp", layout.getAttributeNS(ns, "minWidth"))
        assertEquals("320dp", layout.getAttributeNS(ns, "minHeight"))
    }

    @Test
    fun `in a desktop window the timer screen starts below the caption bar`() {
        grantNotifications()
        launch()
        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }
        val density = context.resources.displayMetrics.density
        scenario!!.onActivity { a ->
            val insets = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.captionBar(), androidx.core.graphics.Insets.of(0, (40 * density).toInt(), 0, 0))
                .build()
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(a.window.decorView, insets)
        }
        rule.waitForIdle()
        val under = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            .filter { it.boundsInRoot.top / density < 39.5f }.map { it.config.toString().take(80) }
        assertEquals("controls under the caption bar", emptyList<String>(), under)
    }

    // ---- Navigation ----

    /**
     * Presses Tab (or Shift+Tab) [count] times on the window, from wherever focus is, and names
     * each control it lands on: its content description, or its text.
     */
    private fun tabStops(count: Int, shift: Boolean = false): List<String> = (1..count).map {
        rule.onRoot().performKeyInput {
            if (shift) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab)
        }
        settle()
        val node = rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().singleOrNull()
            ?: return@map "(nothing)"
        val c = node.config
        c.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: c.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString(" ")
            ?: "(unnamed)"
    }

    /**
     * Tab from no focus on the timer screen with a timer running and the full-screen tip showing,
     * once round and back to the start: the top bar's gear, the tip's buttons, the pond, then the
     * controls (reading order, house rule 21).
     */
    private fun assertTimerScreenTabOrder() {
        grantNotifications()
        runBlocking { TimerController.addTime(context, 300_000L) }
        launch()
        rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }
        val order = tabStops(9)
        assertEquals("Tab order", "Settings", order.first())
        assertEquals("Tab comes back round to the gear", "Settings", order.last())
        assertEquals(
            "Tab order",
            listOf("Settings", "Open Settings", "Not now", "remaining", "Add 30 seconds", "Add 1 minute", "Add 5 minutes", "Cancel timer"),
            order.dropLast(1).map { stop -> if (stop.endsWith("remaining")) "remaining" else if (stop.endsWith("Open Settings")) "Open Settings" else stop },
        )
        // Shift+Tab from the gear goes back round to the last control.
        assertEquals("Shift+Tab from the gear", listOf("Cancel timer"), tabStops(1, shift = true))
    }

    @Test
    fun `on a phone Tab goes from the top bar's gear down through the screen`() = assertTimerScreenTabOrder()

    @Test
    @Config(qualifiers = "w1276dp-h700dp")
    fun `in a laptop window Tab also starts at the gear, though it sits over the controls`() = assertTimerScreenTabOrder()

    @Test
    fun `Ctrl+comma opens Settings, other chords do not`() {
        grantNotifications()
        val a = launch()
        rule.awaitNode { onNodeWithText("Add time to start") }
        val shifted = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_COMMA, 0,
            KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
        assertFalse(a.onKeyShortcut(KeyEvent.KEYCODE_COMMA, shifted))
        val bareComma = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_COMMA, 0, 0)
        assertFalse(a.onKeyShortcut(KeyEvent.KEYCODE_COMMA, bareComma))
        val plainS = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_S, 0, KeyEvent.META_CTRL_ON)
        assertFalse(a.onKeyShortcut(KeyEvent.KEYCODE_S, plainS))
        settle()
        rule.onNodeWithText("Alarm sound").assertDoesNotExist()

        val ctrlComma = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_COMMA, 0, KeyEvent.META_CTRL_ON)
        assertTrue(a.onKeyShortcut(KeyEvent.KEYCODE_COMMA, ctrlComma))
        rule.awaitNode { onNodeWithText("Alarm sound") }
    }

    @Test
    fun `back from the licenses lands on Settings, by system back or the screen's own arrow`() {
        grantNotifications()
        val a = launch()
        rule.awaitNode { onNodeWithText("Add time to start") }
        a.onKeyShortcut(
            KeyEvent.KEYCODE_COMMA,
            KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_COMMA, 0, KeyEvent.META_CTRL_ON),
        )
        openLicenses()
        a.onBackPressedDispatcher.onBackPressed()
        rule.awaitNode { onNodeWithContentDescription("Open-source notices, ", substring = true) }
        rule.onNodeWithText("Ducky is built with the software below. Tap any to read its license.")
            .assertDoesNotExist()

        openLicenses()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.awaitNode { onNodeWithContentDescription("Open-source notices, ", substring = true) }
        rule.onNodeWithText("Ducky is built with the software below. Tap any to read its license.")
            .assertDoesNotExist()

        // And back from Settings returns to the timer.
        a.onBackPressedDispatcher.onBackPressed()
        rule.awaitNode { onNodeWithText("Add time to start") }
    }

    private fun openLicenses() {
        // The row sits far down Settings. performScrollTo never converges under the manual clock
        // (the pond keeps the layout busy), so the row's click action is invoked directly.
        rule.awaitNode {
            onNodeWithContentDescription("Open-source notices, ", substring = true)
        }.performSemanticsAction(SemanticsActions.OnClick)
        rule.awaitNode { onNodeWithText("Ducky is built with the software below. Tap any to read its license.") }
    }

    // ---- Leaving: the launcher icon follows the accent ----

    @Test
    fun `leaving the app swaps the launcher icon to the accent`() {
        grantNotifications()
        runBlocking { TimerStore.setSeedColor(context, PRESET_SEEDS[0]) } // red
        launch()
        rule.awaitNode { onNodeWithText("Add time to start") }
        scenario!!.moveToState(Lifecycle.State.CREATED) // Home: stopped, not finishing
        val red = LauncherIcon.aliasComponent(context.packageName, 0)
        awaitTrue {
            context.packageManager.getComponentEnabledSetting(red) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
    }

    @Test
    fun `no icon swap while something the app opened is on top of it`() {
        grantNotifications()
        runBlocking { TimerStore.setSeedColor(context, PRESET_SEEDS[0]) }
        val a = launch()
        rule.awaitNode { onNodeWithText("Add time to start") }
        // The sound picker (another app's activity) sits on top of us in our task.
        val task = ShadowAppTask.newInstance()
        shadowOf(task).setTaskInfo(ActivityManager.RecentTaskInfo().apply {
            taskId = a.taskId
            topActivity = ComponentName("com.android.providers.media", "RingtonePickerActivity")
        })
        shadowOf(context.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(task))
        scenario!!.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            context.packageManager.getComponentEnabledSetting(LauncherIcon.aliasComponent(context.packageName, 0)),
        )
    }

    // ---- Styles ----

    @Test
    fun `London shouts its labels in outlined tiles`() {
        grantNotifications()
        runBlocking {
            TimerStore.setStyle(context, AppStyle.LONDON.key)
            TimerController.addTime(context, 300_000L)
        }
        launch()
        rule.awaitNode { onNodeWithText("TAP TO PAUSE") }
        rule.awaitNode { onNodeWithText("CANCEL") }.assertIsEnabled()
        rule.onNodeWithText("+30S").assertExists()
        rule.onNodeWithText("DUCKY").assertExists()
    }

    @Test
    fun `London's idle Cancel tile is drawn disabled`() {
        grantNotifications()
        runBlocking { TimerStore.setStyle(context, AppStyle.LONDON.key) }
        launch()
        rule.awaitNode { onNodeWithText("CANCEL") }.assertIsNotEnabled()
        rule.awaitNode { onNodeWithText("ADD TIME TO START") }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `Beijing fills accent tiles with a gradient, Mountain View with a flat color`() {
        grantNotifications()
        runBlocking { TimerStore.setStyle(context, AppStyle.BEIJING.key) }
        launch()
        assertTrue(topAndBottomDiffer())
        scenario!!.close()

        runBlocking { TimerStore.setStyle(context, AppStyle.MOUNTAIN_VIEW.key) }
        launch()
        assertFalse(topAndBottomDiffer())
    }

    /** Compares the "+30s" tile's fill just inside its top and bottom edges. */
    private fun topAndBottomDiffer(): Boolean {
        val tile = rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }
        settle()
        val bounds = tile.fetchSemanticsNode().boundsInWindow
        // captureToImage waits for a frame the manual clock never draws; draw the window instead.
        val root = activity!!.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val x = bounds.center.x.toInt()
        val top = bitmap.getPixel(x, bounds.top.toInt() + 4)
        val bottom = bitmap.getPixel(x, bounds.bottom.toInt() - 5)
        assertNotEquals("the tile was not drawn", 0, Color.alpha(top))
        return top != bottom
    }

    // ---- Wide screens ----

    @Test
    @Config(qualifiers = "w900dp-h480dp-land")
    fun `a wide landscape screen puts the controls beside the pond`() {
        grantNotifications()
        launch()
        val pond = rule.awaitNode { onNodeWithText("Add time to start") }.fetchSemanticsNode().boundsInRoot
        val add = rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.fetchSemanticsNode().boundsInRoot
        assertTrue("controls $add should be right of the pond $pond", add.left >= pond.right)
    }

    @Test
    @Config(qualifiers = "w859dp-h954dp")
    fun `an unfolded foldable held upright stacks the pond over bigger buttons`() {
        grantNotifications()
        launch()
        val pond = rule.awaitNode { onNodeWithText("Add time to start") }.fetchSemanticsNode().boundsInRoot
        val add = rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.fetchSemanticsNode().boundsInRoot
        val dp = activity!!.resources.displayMetrics.density
        assertTrue("stacked: controls $add below the pond text $pond", add.top > pond.bottom)
        assertTrue("grown buttons: ${add.height / dp} dp", add.height / dp > 120f)
    }

    @Test
    @Config(qualifiers = "w900dp-h480dp-land")
    fun `beside the controls the settings cog sits at the window's top end`() {
        grantNotifications()
        launch()
        val add = rule.awaitNode { onNodeWithContentDescription("Add 30 seconds") }.fetchSemanticsNode().boundsInRoot
        val cog = rule.awaitNode { onNodeWithContentDescription("Settings") }.fetchSemanticsNode().boundsInRoot
        val width = activity!!.window.decorView.width.toFloat()
        val dp = activity!!.resources.displayMetrics.density
        assertTrue("cog $cog over the controls (right of ${add.left})", cog.left > add.left)
        assertTrue("cog near the right edge: ${width - cog.right} px", width - cog.right < 40f * dp)
        assertTrue("cog above the controls", cog.bottom < add.top)
        // Exactly where the header row would put it: its 48dp target 24dp in from the end and 10dp
        // below the top inset, so the 40dp button inside sits 4dp further in each way.
        val top = androidx.core.view.ViewCompat.getRootWindowInsets(activity!!.window.decorView)!!
            .getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
        assertEquals("cog's end inset", 28f * dp + top.right, width - cog.right, 0.5f)
        assertEquals("cog's top", 14f * dp + top.top, cog.top, 0.5f)
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.awaitNode { onNodeWithText("Alarm sound") }
    }
}
