package com.merrimentlabs.ducky

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.merrimentlabs.ducky.ui.Figtree
import com.merrimentlabs.ducky.ui.LocalAppStyle
import com.merrimentlabs.ducky.ui.pond.ArrivalScene
import com.merrimentlabs.ducky.ui.pond.ArrivalStage
import com.merrimentlabs.ducky.ui.pond.PondColors
import com.merrimentlabs.ducky.ui.pond.rememberReducedMotion
import kotlinx.coroutines.delay

/**
 * The ringing alarm, the same on the full-screen alarm and inside the app: the duck arrives on the
 * returning water, over the two outcomes every other surface offers, "+1 min" and "Stop". The duck
 * is the character here, never a control.
 *
 * Everything grows with the window, so a tablet across the kitchen says "Time's up" as plainly as
 * a phone in the hand. [top] holds what the app shows above the words (its header and any banner);
 * [stage] is the ring's picture, which the app hands over from its pond and keeps for the way back.
 *
 * The two buttons are measured first and never give up their height: whatever stands above them
 * (a banner, large text, a short window) scrolls instead, and the duck takes what is left.
 */
@Composable
internal fun RingingScreen(
    state: TimerState,
    seed: Int,
    highContrast: Boolean,
    modifier: Modifier = Modifier,
    stage: ArrivalStage = remember(state.ringingSinceMillis) { ArrivalStage(state.ringingSinceMillis) },
    top: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val style = LocalAppStyle.current
    val dark = isSystemInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val colors = remember(seed, style, dark, highContrast, scheme) { PondColors.from(seed, style, dark, highContrast, scheme) }

    // A tap turns the buttons off while it is carried out: the controller's session guard makes a
    // second tap harmless, but the screen shouldn't invite one. A new ring starts with working
    // buttons, and so does this one if it is still ringing a moment later: the tap's save failed (a
    // full disk), and a ring must never be left without its Stop.
    val session = state.ringingSinceMillis
    var acted by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session, acted) {
        if (acted) {
            delay(RETRY_AFTER_MS)
            acted = false
        }
    }
    fun act(request: () -> Unit) {
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        acted = true
        request()
    }

    Box(modifier.fillMaxSize()) {
        ArrivalScene(stage, colors, rememberReducedMotion(), Modifier.matchParentSize())
        BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
            val size = ringingSize(maxWidth, maxHeight)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize()) {
                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { stage.floor = it.positionInRoot().y + it.size.height }
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    ) {
                        top()
                        Headline(state, size, Modifier.padding(start = 24.dp, end = 24.dp, top = size.gap))
                        // The duck's room: whatever the words and the buttons leave.
                        Spacer(
                            Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp).onGloballyPositioned {
                                stage.top = it.positionInRoot().y
                                stage.bottom = stage.top + it.size.height
                            }
                        )
                    }
                }
                AlarmActions(
                    enabled = !acted,
                    sideBySide = size.actionsSideBySide,
                    height = size.actionHeight,
                    modifier = Modifier
                        .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
                        .widthIn(max = size.actionsWidth)
                        .fillMaxWidth(),
                    onExtend = { act { TimerController.requestExtendRing(context, session) } },
                    onStop = { act { TimerController.requestStopRing(context, session) } },
                )
            }
        }
    }
}

/** How long a tapped button stays off before the ring, still going, gets it back. */
private const val RETRY_AFTER_MS = 2_000L

/** "Time's up", then which timer it was and how long it has been ringing. */
@Composable
private fun Headline(state: TimerState, size: RingingSize, modifier: Modifier) {
    val style = LocalAppStyle.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(500)
            }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        // One line, as large as the window's width allows: this is read from across a room.
        BasicText(
            text = stringResourceStyled(stringResource(R.string.alarm_done), style.upperCaseLabels),
            style = LocalTextStyle.current.merge(
                TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = style.labelFont ?: Figtree,
                    textAlign = TextAlign.Center,
                )
            ),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = with(LocalDensity.current) { size.headline.toSp() }),
            modifier = Modifier.semantics { heading() },
        )
        val elapsed = TimerMath.formatElapsed(now - state.ringingSinceMillis)
        Text(
            // total == 0 is the Settings "Test alarm" (no duration to name).
            text = if (state.totalMillis > 0) {
                stringResource(R.string.ringing_status, TimerMath.formatClock(state.totalMillis), elapsed)
            } else {
                stringResource(R.string.ringing_status_test, elapsed)
            },
            style = MaterialTheme.typography.titleMedium,
            fontSize = MaterialTheme.typography.titleMedium.fontSize * size.status,
            lineHeight = MaterialTheme.typography.titleMedium.lineHeight * size.status,
            fontFamily = style.labelFont ?: Figtree,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** How large the ringing screen's parts are in a window. */
internal data class RingingSize(
    val headline: Dp,
    /** The status line's size, as a multiple of a phone's. */
    val status: Float,
    val gap: Dp,
    val actionsSideBySide: Boolean,
    val actionHeight: Dp,
    val actionsWidth: Dp,
)

/**
 * The words take the window's width up to a third of its height, so they stay a headline and the
 * duck keeps its room. The buttons sit side by side wherever stacking them would cost the duck
 * more than it gives them: in a wide window and in a short one.
 */
internal fun ringingSize(width: Dp, height: Dp): RingingSize {
    val headline = minOf(width * 0.19f, height * 0.17f, 176.dp)
    val roomy = width >= 600.dp && height >= 480.dp
    return RingingSize(
        headline = headline,
        status = (headline / 72.dp).coerceIn(1f, 1.6f),
        gap = (height * 0.03f).coerceIn(4.dp, 40.dp),
        actionsSideBySide = width >= 600.dp || height < 560.dp,
        actionHeight = if (roomy) 96.dp else 72.dp,
        actionsWidth = if (roomy) (width * 0.72f).coerceAtMost(840.dp) else 640.dp,
    )
}

/** The two answers to an alarm, in the same order everywhere, drawn to stand out on the water. */
@Composable
private fun AlarmActions(
    enabled: Boolean,
    sideBySide: Boolean,
    height: Dp,
    modifier: Modifier,
    onExtend: () -> Unit,
    onStop: () -> Unit,
) {
    @Composable
    fun Action(label: String, spoken: String, emphasized: Boolean, modifier: Modifier, onClick: () -> Unit) = ChunkyButton(
        label = label,
        spokenLabel = spoken,
        emphasized = emphasized,
        enabled = enabled,
        heightDp = height.value.toInt(),
        fontSize = if (height > 80.dp) 26 else 20,
        onWater = true,
        modifier = modifier,
        onClick = onClick,
    )

    @Composable
    fun both(each: Modifier) {
        Action(stringResource(R.string.action_extend), stringResource(R.string.a11y_extend_alarm), false, each, onExtend)
        Action(stringResource(R.string.action_stop), stringResource(R.string.a11y_stop_alarm), true, each, onStop)
    }
    if (sideBySide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) { both(Modifier.weight(1f)) }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) { both(Modifier.fillMaxWidth()) }
    }
}
