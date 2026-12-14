package com.merrimentlabs.ducky

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.merrimentlabs.ducky.update.WeeklyUpdateCheck
import com.merrimentlabs.ducky.ui.paintWindow
import android.view.Menu
import android.view.KeyboardShortcutInfo
import android.view.KeyboardShortcutGroup
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.merrimentlabs.ducky.ui.LicensesScreen
import com.merrimentlabs.ducky.ui.SettingsScreen
import com.merrimentlabs.ducky.ui.TimerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    // Asked when a timer is first set (TimerScreen), never at launch. The result is not read
    // here on purpose: the permission dialog is its own activity, so dismissing it resumes us
    // and the readiness check in TimerScreen re-runs; a denial surfaces as the banner.
    // The answer also bumps [notificationAnswers], so the banner moves on from the reason even
    // when the system answers without showing a dialog (no pause/resume to notice it by).
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            NotificationAsk.recordAnswer(this, granted)
            notificationAnswers.intValue++
            // A ring playing now posted its card while notifications were off: post it again.
            if (granted) AlarmRingService.repostIfRinging(this)
        }

    private val notificationAnswers = mutableIntStateOf(0)

    /**
     * The launcher icon follows the accent by swapping activity-aliases, and Android closes a
     * task when the alias that started it is disabled. So the swap waits until the user has
     * really left: we stop while this screen is still the top of our task (Home, Recents,
     * another app), or while finishing (backed out). If something we opened sits on top of us
     * in our task (the sound picker, a browser page), the user is still here: no swap yet.
     * (onUserLeaveHint was tried first; it also fires when we launch the picker ourselves.)
     */
    private fun syncLauncherIcon() {
        val app = applicationContext
        CoroutineScope(Dispatchers.Default).launch {
            LauncherIcon.apply(app, TimerStore.settings(app).seedColorArgb)
        }
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        val top = runCatching {
            getSystemService(android.app.ActivityManager::class.java).appTasks
                .firstOrNull { it.taskInfo.taskId == taskId }?.taskInfo?.topActivity
        }.getOrNull()
        if (isFinishing || top == null || top.className == MainActivity::class.java.name) syncLauncherIcon()
    }

    /** Bumped by Ctrl+comma; the composition opens Settings when it changes. */
    private val settingsShortcut = mutableIntStateOf(0)

    /** Lists Ctrl+comma in the system's keyboard shortcuts sheet (Meta+/). */
    override fun onProvideKeyboardShortcuts(
        data: MutableList<KeyboardShortcutGroup>,
        menu: Menu?,
        deviceId: Int,
    ) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += KeyboardShortcutGroup(
            getString(R.string.app_name),
            listOf(KeyboardShortcutInfo(getString(R.string.settings_title), KeyEvent.KEYCODE_COMMA, KeyEvent.META_CTRL_ON)),
        )
    }

    // Ctrl+key presses no view handled arrive here.
    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_COMMA && event.isCtrlPressed &&
            !event.isAltPressed && !event.isShiftPressed && !event.isMetaPressed
        ) {
            settingsShortcut.intValue++
            return true
        }
        return super.onKeyShortcut(keyCode, event)
    }

    /**
     * Escape goes back one level, as Back does: the licenses to Settings, Settings to the timer.
     * On the timer screen there is nothing to go back to, and Escape does nothing rather than
     * closing the app. Dialogs and the widget sheet are windows of their own, so their keys never
     * reach this: each closes on Escape by itself (the widget sheet through its own key listener).
     * A canceled release (the window lost focus mid-press, say to the full-screen alarm) does nothing.
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyUp(keyCode, event)
        if (!event.isCanceled && onBackPressedDispatcher.hasEnabledCallbacks()) onBackPressedDispatcher.onBackPressed()
        return true
    }

    /** Remembered before the dialog shows, so a rotation while it is up never asks twice. */
    private fun askNotifications() {
        NotificationAsk.beforeAsking(this)
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * Whether Android would still show its dialog ([NotificationAsk.androidWillAsk]): after one
     * "Don't allow" it shows it once more; after the second, recorded from that answer, it answers
     * by itself, so the fix there is the settings page. Also false when the permission is granted
     * and the app's notifications are switched off (only Settings turns them back on).
     */
    private fun canAskNotificationsAgain(): Boolean = NotificationAsk.androidWillAsk(this, this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TimerController.requestRearm(this)
        // Android can drop the weekly update check's job (a force stop) while its switch says on.
        WeeklyUpdateCheck.syncWithSwitch(applicationContext)
        enableEdgeToEdge()
        setContent {
            TimerTheme {
                // The caption bar and the system bars follow the page color.
                val page = MaterialTheme.colorScheme.background
                val label = stringResource(R.string.app_name)
                LaunchedEffect(page) { paintWindow(page, label) }
                // rememberSaveable: a tablet rotation recreates the activity;
                // a plain remember would bounce the user out of Settings.
                var showSettings by rememberSaveable { mutableStateOf(false) }
                // Settings > About > Open-source notices (back returns to Settings).
                var showLicenses by rememberSaveable { mutableStateOf(false) }
                // Settings' scroll position lives here, outside the Settings composable, so it
                // survives a trip to the licenses screen (Back lands on the About card) and a
                // rotation. Leaving Settings for the timer resets it: Settings opens at the top.
                val settingsScroll = rememberScrollState()
                LaunchedEffect(showSettings) { if (!showSettings) settingsScroll.scrollTo(0) }
                var revealAbout by rememberSaveable { mutableStateOf(false) }
                // Ctrl+comma (onKeyShortcut) opens Settings from anywhere.
                LaunchedEffect(settingsShortcut.intValue) {
                    if (settingsShortcut.intValue > 0) { showSettings = true; showLicenses = false }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    if (showSettings && showLicenses) {
                        BackHandler { showLicenses = false; revealAbout = true }
                        LicensesScreen(onBack = { showLicenses = false; revealAbout = true })
                    } else if (showSettings) {
                        BackHandler { showSettings = false }
                        SettingsScreen(
                            onBack = { showSettings = false },
                            onOpenLicenses = { showLicenses = true },
                            scrollState = settingsScroll,
                            revealAbout = revealAbout,
                            onAboutRevealed = { revealAbout = false },
                        )
                    } else {
                        TimerScreen(
                            onOpenSettings = { showSettings = true },
                            onAskNotifications = ::askNotifications,
                            canAskNotifications = ::canAskNotificationsAgain,
                            notificationAnswers = notificationAnswers.intValue,
                        )
                    }
                }
            }
        }
    }
}
