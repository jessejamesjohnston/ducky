package com.merrimentlabs.ducky.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.merrimentlabs.ducky.R
import kotlinx.coroutines.delay

/**
 * One message for the bottom message bar: [text], and an optional action ([actionLabel], [onAction]).
 * [id] tells a new message from an old one with the same words, so a repeat restarts the bar.
 */
data class BarMessage(val text: String, val actionLabel: String? = null, val onAction: (() -> Unit)? = null, val id: Long = System.nanoTime())

/**
 * The app's bottom message bar: a snackbar drawn inside the app's own layout, never a system toast.
 *
 * - It shows for Android's recommended time for its content ([barTimeoutMillis]): 6 seconds for a
 *   plain answer and 10 with an action (rule 35), longer when the person asked Android for more
 *   time to act.
 * - It is announced to screen readers when it appears.
 * - Its action and its Close button are focusable, so a keyboard reaches them while it shows, and
 *   it stays while either has focus.
 * - A new message replaces the one showing.
 *
 * - It never takes focus when it appears. With [focus], the keyboard reaches its controls right
 *   after the row that produced the answer, and closing it from one of its controls puts focus
 *   back on that row.
 *
 * The caller places it above the system bars and inside its content column.
 */
@Composable
internal fun MessageBar(message: BarMessage?, onDismiss: () -> Unit, modifier: Modifier = Modifier, focus: BarFocus? = null) {
    val showing = message != null
    SideEffect { focus?.showing = showing }
    if (message == null) return
    val accessibility = LocalAccessibilityManager.current
    var focused by remember(message.id) { mutableStateOf(false) }
    val timeout = barTimeoutMillis(accessibility, hasAction = message.actionLabel != null)
    LaunchedEffect(message.id, focused) {
        // While the person is on the bar with the keyboard, it waits for them.
        if (focused) return@LaunchedEffect
        delay(timeout)
        onDismiss()
    }
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.inverseSurface,
        contentColor = scheme.inverseOnSurface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.onFocusChanged { focused = it.hasFocus },
    ) {
        // Closing from a control in the bar hands focus back to the row; never otherwise.
        fun close() {
            if (focused) focus?.row?.let { runCatching { it.requestFocus() } }
            onDismiss()
        }
        val hasAction = message.actionLabel != null && message.onAction != null
        Row(Modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
            if (hasAction) {
                TextButton(
                    onClick = { message.onAction!!.invoke(); close() },
                    modifier = Modifier.then(if (focus != null) Modifier.barFirstFocus(focus) else Modifier).heightIn(min = 48.dp).focusRing(CircleShape, scheme.inversePrimary)
                ) {
                    Text(message.actionLabel!!, color = scheme.inversePrimary)
                }
            }
            val closeFocus = when {
                focus == null -> Modifier
                hasAction -> Modifier.barLastFocus(focus)
                else -> Modifier.barFirstFocus(focus).barLastFocus(focus)
            }
            IconButton(onClick = { close() }, modifier = closeFocus.focusRing(CircleShape, scheme.inversePrimary)) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.action_close), modifier = Modifier.size(24.dp))
            }
        }
    }
}

/**
 * The keyboard path through the updates row and the message bar under it. While the bar shows,
 * Tab goes from the row to the bar's controls ("View release", then Close) and from them on to the
 * row's switch, and Shift+Tab back the same way, although the bar is drawn at the bottom of the page.
 */
internal class BarFocus {
    val row = FocusRequester()
    val switch = FocusRequester()
    val barFirst = FocusRequester()
    val barLast = FocusRequester()
    var showing by mutableStateOf(false)
}

/** On the updates row: while the bar shows, the next stop is the bar's first control. */
internal fun Modifier.barRowFocus(f: BarFocus): Modifier = focusRequester(f.row).focusProperties { if (f.showing) next = f.barFirst }

/** On the row's switch: while the bar shows, the stop before it is the bar's last control. */
internal fun Modifier.barSwitchFocus(f: BarFocus): Modifier = focusRequester(f.switch).focusProperties { if (f.showing) previous = f.barLast }

/** On the bar's first control: back goes to the row. */
private fun Modifier.barFirstFocus(f: BarFocus): Modifier = focusRequester(f.barFirst).focusProperties { previous = f.row }

/** On the bar's last control: on goes to the switch. */
private fun Modifier.barLastFocus(f: BarFocus): Modifier = focusRequester(f.barLast).focusProperties { next = f.switch }

/**
 * How long a bar shows: Android's recommended timeout (the person's "time to take action" setting)
 * for a bar of text with a Close icon, and controls when it has an action, from the house's
 * 6 seconds for a plain answer and 10 seconds with an action (consistency rule 35; Material's
 * 4-second short duration was too fast to read, and a tap meant for Close landed on the row beneath).
 */
internal fun barTimeoutMillis(accessibility: AccessibilityManager?, hasAction: Boolean): Long {
    val base = if (hasAction) LONG_MS else SHORT_MS
    return accessibility?.calculateRecommendedTimeoutMillis(base, containsIcons = true, containsText = true, containsControls = hasAction) ?: base
}

private const val SHORT_MS = 6_000L
private const val LONG_MS = 10_000L
