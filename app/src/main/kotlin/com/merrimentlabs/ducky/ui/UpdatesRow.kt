package com.merrimentlabs.ducky.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.merrimentlabs.ducky.BuildConfig
import com.merrimentlabs.ducky.NotificationAsk
import com.merrimentlabs.ducky.R
import com.merrimentlabs.ducky.update.UpdateCheckResult
import com.merrimentlabs.ducky.update.UpdateChecker
import com.merrimentlabs.ducky.update.UpdatePrefs
import com.merrimentlabs.ducky.update.WeeklyUpdateCheck
import kotlinx.coroutines.launch

/**
 * The updates row (the house's rule 35, as one two-target row): "Check for updates", which checks
 * now when pressed, and at its far end a switch, "Check weekly", off by default. The row's line
 * always explains the row (it reads "Checking GitHub…" only while a check runs); the answer goes
 * to [onAnswer], for the page's message bar. A newer version's page opens only from the bar's
 * "View release", so nothing leaves the app without that press. Nothing asks GitHub until the
 * person presses the row or turns the switch on.
 *
 * Turning the switch on asks for the notification permission the way the house asks (rule 17): one
 * sentence of why with "Not now" and "Continue", and Android's question only from Continue.
 * Whenever the switch is on, the sentence isn't showing and no notification can be shown (Not now,
 * a refusal, or notifications turned off later), a note says a new version won't be announced, with
 * "Allow notifications" while Android would still ask and "Open Settings" after that (rule 18). Nothing is ever installed by the app: Android asks the person to confirm any
 * app installed from outside a store.
 */
@Composable
internal fun UpdatesRow(onAnswer: (BarMessage) -> Unit, barFocus: BarFocus? = null) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val haptic = rememberHaptic()
    val prefs = remember(context) { UpdatePrefs(context) }
    val scope = rememberCoroutineScope()
    var weekly by remember { mutableStateOf(prefs.weekly) }
    var checking by remember { mutableStateOf(false) }
    // A sentence left unanswered on an earlier visit shows again while Android would still ask.
    var asking by rememberSaveable { mutableStateOf(prefs.weekly && prefs.askPending && NotificationAsk.androidWillAsk(context, activity)) }
    fun answered() { asking = false; prefs.askPending = false }
    // Whether a notification can't be shown now, and whether Android would still ask; read again
    // on every return to the page, after Android's question, and after each choice here.
    var notificationsOff by remember { mutableStateOf(notificationsOff(context)) }
    var androidWillAsk by remember { mutableStateOf(NotificationAsk.androidWillAsk(context, activity)) }
    fun refresh() {
        notificationsOff = notificationsOff(context)
        androidWillAsk = NotificationAsk.androidWillAsk(context, activity)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        activity?.let { NotificationAsk.recordAnswer(it, granted) }
        answered()
        refresh()
    }
    LifecycleResumeEffect(weekly) {
        refresh()
        onPauseOrDispose {}
    }

    val subtitle = stringResource(
        when {
            checking -> R.string.update_checking
            weekly -> R.string.update_idle_on
            else -> R.string.update_idle_off
        }
    )
    val viewRelease = stringResource(R.string.update_view_release)
    // Read when the answer arrives, after composition: from the composition's resources, not the context.
    val resources = LocalResources.current

    TwoTargetSwitchRow(
        rowFocus = if (barFocus != null) Modifier.barRowFocus(barFocus) else Modifier,
        switchFocus = if (barFocus != null) Modifier.barSwitchFocus(barFocus) else Modifier,
        icon = R.drawable.ic_system_update,
        title = stringResource(R.string.update_check),
        subtitle = subtitle,
        switchLabel = stringResource(R.string.update_weekly),
        checked = weekly,
        onCheckedChange = { on ->
            haptic()
            weekly = on
            prefs.weekly = on
            WeeklyUpdateCheck.sync(context, on)
            refresh()
            asking = on && androidWillAsk
            prefs.askPending = asking
        },
        onClick = {
            // Once per press: a second press while a check runs does nothing.
            if (checking) return@TwoTargetSwitchRow
            haptic()
            checking = true
            scope.launch {
                val result = UpdateChecker.factory().check(BuildConfig.VERSION_NAME)
                checking = false
                onAnswer(
                    when (result) {
                        is UpdateCheckResult.Available -> BarMessage(
                            resources.getString(R.string.update_available, result.version), viewRelease,
                            onAction = { openLink(context, UpdateChecker.RELEASES_PAGE) }
                        )
                        UpdateCheckResult.UpToDate -> BarMessage(resources.getString(R.string.update_latest))
                        UpdateCheckResult.NoRelease -> BarMessage(resources.getString(R.string.update_no_release))
                        UpdateCheckResult.Offline -> BarMessage(resources.getString(R.string.update_offline))
                        UpdateCheckResult.Failed -> BarMessage(resources.getString(R.string.update_failed))
                    }
                )
            }
        },
    )
    if (asking) {
        PermissionAsk(
            onNotNow = { answered(); refresh() },
            onContinue = {
                // Remembered before the dialog shows, the same memory the alarm card uses.
                activity?.let { NotificationAsk.beforeAsking(it) } ?: NotificationAsk.markAsked(context)
                prefs.askPending = false
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    } else if (weekly && notificationsOff) {
        // The weekly check can't announce anything: say so, with the way to fix it (rule 18).
        NotificationsOffNote(
            canAsk = androidWillAsk,
            onAllow = {
                activity?.let { NotificationAsk.beforeAsking(it) } ?: NotificationAsk.markAsked(context)
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    }
}

/** The sentence before Android's question, with Not now and Continue at the end (rule 17). */
@Composable
private fun PermissionAsk(onNotNow: () -> Unit, onContinue: () -> Unit) {
    val start = SettingsMetrics.ROW_SIDE + 24.dp + SettingsMetrics.ICON_GAP
    Column(Modifier.fillMaxWidth().padding(start = start, end = SettingsMetrics.ROW_SIDE, bottom = 8.dp)) {
        Text(stringResource(R.string.update_ask), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onNotNow, modifier = Modifier.focusRing(CircleShape, focusRingColor())) {
                Text(stringResource(R.string.alarm_action_not_now))
            }
            Button(onClick = onContinue, modifier = Modifier.focusRing(CircleShape, focusRingColor(MaterialTheme.colorScheme.primary))) {
                Text(stringResource(R.string.alarm_action_continue))
            }
        }
    }
}

/**
 * While the weekly check is on and no notification can be shown: what won't happen, and the way to
 * fix it (rule 18). "Allow notifications" asks Android directly while it would still ask; once the
 * permission was refused for good, or Ducky's notifications are off in Android's settings, "Open
 * Settings" opens Ducky's notification settings.
 */
@Composable
private fun NotificationsOffNote(canAsk: Boolean, onAllow: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(start = SettingsMetrics.ROW_SIDE, end = SettingsMetrics.ROW_SIDE, bottom = 12.dp)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.update_notifications_off),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                modifier = Modifier.focusRing(CircleShape, focusRingColor(scheme.surfaceContainerHigh)),
                onClick = {
                    if (canAsk) onAllow()
                    else runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        )
                    }
                }
            ) { Text(stringResource(if (canAsk) R.string.update_allow else R.string.update_open_settings)) }
        }
    }
}

private fun notificationsOff(context: Context) =
    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED ||
        context.getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() != true

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
