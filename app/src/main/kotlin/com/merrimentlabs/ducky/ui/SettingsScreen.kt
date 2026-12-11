package com.merrimentlabs.ducky.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.RectangleShape
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.merrimentlabs.ducky.R
import com.merrimentlabs.ducky.TimerController
import com.merrimentlabs.ducky.TimerSettings
import com.merrimentlabs.ducky.TimerStore

/**
 * The settings page: the alarm card, the time buttons, style, color and About, in one centered
 * column that is width-capped on large screens. The bottom message bar (the answer of a check for
 * updates) sits in the same column, above the navigation bar.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit,
    // Hoisted by MainActivity so Back from the licenses screen returns to the About card.
    scrollState: ScrollState = rememberScrollState(),
    // True when coming back from the licenses screen: bring the About card into view (the
    // saved scroll offset alone misses it after a rotation, since the layout height changes).
    revealAbout: Boolean = false,
    onAboutRevealed: () -> Unit = {},
) {
    val context = LocalContext.current
    val settings by remember(context) { TimerStore.settingsFlow(context) }.collectAsState(initial = null)
    val s = settings ?: return
    val style = LocalAppStyle.current
    // The bottom message bar: the answer of a check for updates, one at a time.
    var message by remember { mutableStateOf<BarMessage?>(null) }
    val barFocus = remember { BarFocus() }

    // A centered column, width-capped so cards don't stretch edge to edge in a wide window, with
    // the house margins (SettingsMetrics). Order matters: widthIn must cap the incoming max BEFORE
    // fillMaxWidth fills it, and the side padding sits inside the cap.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val colModifier = Modifier
            .widthIn(max = SettingsMetrics.COLUMN_MAX)
            .fillMaxWidth()
            .padding(horizontal = SettingsMetrics.side(maxWidth))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .windowTopInset()
                .navigationBarsPadding()
                .verticalScroll(scrollState)
                // While a bar shows, the page can scroll its last row clear of it.
                .padding(top = SettingsMetrics.PAGE_TOP, bottom = if (message != null) 96.dp else SettingsMetrics.PAGE_BOTTOM)
        ) {
            if (style.bigHeader) {
                // Seoul: a large centered header, with the content pushed down within thumb reach.
                // Its size is the style's character, like the clock's face.
                Row(modifier = colModifier) { BackButton(onBack) }
                Text(
                    text = stringResource(R.string.settings_title),
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = colModifier.padding(top = 32.dp, bottom = 48.dp).semantics { heading() }
                )
            } else {
                TopBar(title = stringResource(R.string.settings_title), onBack = onBack, modifier = colModifier)
            }
            Column(modifier = colModifier) {
                SectionLabel(stringResource(R.string.section_alarm))
                AlarmCard(s, onBack)
                TimeButtonsCard(s.incrementsSeconds)
                StyleCard(selectedKey = s.styleKey)
                ColorCard(seedArgb = s.seedColorArgb)
                AboutCard(revealAbout, onAboutRevealed, onOpenLicenses, onUpdateAnswer = { message = it }, barFocus = barFocus)
            }
        }
        MessageBar(
            message,
            onDismiss = { message = null },
            focus = barFocus,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .then(colModifier)
                .padding(bottom = 16.dp)
        )
    }
}

/**
 * The first card: alarm sound, vibrate, Test alarm, Add widget and high contrast. Test alarm
 * is offered only while no timer is set, and leaves for the timer screen, which has the Stop
 * and +1 min controls.
 */
@Composable
private fun AlarmCard(s: TimerSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val haptic = rememberHaptic()
    val systemDefault = stringResource(R.string.system_default)
    // "Test alarm" only from idle: it must never displace a live timer.
    val timerState by remember(context) { TimerStore.stateFlow(context) }.collectAsState(initial = null)
    // A deadline already behind the clock with no ring is shown as idle everywhere, so it counts
    // as idle here too (TimerController.testAlarm applies the same rule).
    val timerIdle = timerState?.let {
        !it.isRunning(System.currentTimeMillis()) && !it.isPaused && !it.isRinging
    } ?: false

    val soundTitle = remember(s.soundUri) {
        val uri = s.soundUri?.let(Uri::parse)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        runCatching {
            RingtoneManager.getRingtone(context, uri)?.getTitle(context)
        }.getOrNull() ?: systemDefault
    }

    val soundPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri: Uri? =
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            // null is the picker's "Silent", which the store reads as "system
            // default": the opposite. Silent is not offered (SHOW_SILENT
            // below); a null from any other picker is ignored, not stored.
            if (uri != null) {
                TimerController.requestSettingsWrite(context) { TimerStore.setSoundUri(it, uri.toString()) }
            }
        }
    }

    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .focusRing(RectangleShape, focusRingColor())
                .clickable(role = Role.Button) {
                    val current = s.soundUri?.let(Uri::parse)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    soundPicker.launch(
                        Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(
                                RingtoneManager.EXTRA_RINGTONE_TYPE,
                                RingtoneManager.TYPE_ALARM
                            )
                            putExtra(
                                RingtoneManager.EXTRA_RINGTONE_TITLE,
                                context.getString(R.string.alarm_sound)
                            )
                            putExtra(
                                RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                current
                            )
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        }
                    )
                }
                .rowPadding()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                RowTitle(stringResource(R.string.alarm_sound))
                RowSubtitle(soundTitle)
            }
            RowChevron()
        }
        SettingsDivider()
        SettingsToggleRow(
            title = stringResource(R.string.vibrate),
            subtitle = null,
            checked = s.vibrate,
            onChange = {
                haptic()
                TimerController.requestSettingsWrite(context) { c -> TimerStore.setVibrate(c, it) }
            }
        )
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.test_alarm),
            subtitle = stringResource(
                if (timerIdle) R.string.test_alarm_subtitle
                else R.string.test_alarm_unavailable
            ),
            enabled = timerIdle,
            onClick = {
                haptic()
                // Off this screen's scope: onBack() below tears the
                // screen down, and the ring must not be canceled with it.
                TimerController.requestTestAlarm(context)
                onBack() // the timer screen has Stop / +1 min; this one doesn't
            }
        )
        // "Add widget": one row that opens a sheet of the four looks; picking one
        // shows the launcher's pin dialog (requestPinAppWidget, the only public way an
        // app can offer its widgets). Absent where the launcher can't pin (some
        // third-party launchers), rather than dead there.
        val widgetManager = remember { AppWidgetManager.getInstance(context) }
        if (widgetManager.isRequestPinAppWidgetSupported) {
            var showWidgetSheet by rememberSaveable { mutableStateOf(false) }
            SettingsDivider()
            SettingsActionRow(
                title = stringResource(R.string.add_widget),
                subtitle = stringResource(R.string.add_widget_subtitle),
                enabled = true,
                onClick = { haptic(); showWidgetSheet = true }
            )
            if (showWidgetSheet) {
                AddWidgetSheet(
                    onPick = { receiver ->
                        haptic()
                        showWidgetSheet = false
                        widgetManager.requestPinAppWidget(ComponentName(context, receiver), null, null)
                    },
                    onDismiss = { showWidgetSheet = false },
                )
            }
        }
        SettingsDivider()
        SettingsToggleRow(
            title = stringResource(R.string.high_contrast),
            subtitle = stringResource(R.string.high_contrast_subtitle),
            checked = s.highContrast,
            onChange = {
                haptic()
                TimerController.requestSettingsWrite(context, refreshWidgets = true) { c ->
                    TimerStore.setHighContrast(c, it)
                }
            }
        )
    }
}
