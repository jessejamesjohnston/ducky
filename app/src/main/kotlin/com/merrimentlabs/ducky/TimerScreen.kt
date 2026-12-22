package com.merrimentlabs.ducky

import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import com.merrimentlabs.ducky.ui.windowTopInset
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.merrimentlabs.ducky.ui.focusRingShown
import androidx.compose.foundation.shape.CircleShape
import com.merrimentlabs.ducky.ui.focusRingColor
import com.merrimentlabs.ducky.ui.focusRing
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.merrimentlabs.ducky.ui.AppStyle
import com.merrimentlabs.ducky.ui.LocalAppStyle
import com.merrimentlabs.ducky.ui.pond.ArrivalLeaves
import com.merrimentlabs.ducky.ui.pond.ArrivalStage
import com.merrimentlabs.ducky.ui.pond.Pond
import com.merrimentlabs.ducky.ui.pond.PondColors
import com.merrimentlabs.ducky.ui.pond.PondSim
import com.merrimentlabs.ducky.ui.pond.pondInk
import com.merrimentlabs.ducky.ui.pond.rememberReducedMotion
import kotlinx.coroutines.delay

/**
 * The timer screen: the pond with its header and the controls, plus the alarm-setup card while
 * something would stop the alarm from ringing. Collects the timer and settings from TimerStore
 * and sends every tap through TimerController.
 */
@Composable
internal fun TimerScreen(
    onOpenSettings: () -> Unit,
    onAskNotifications: () -> Unit,
    canAskNotifications: () -> Boolean,
    notificationAnswers: Int,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val style = LocalAppStyle.current
    // Remembered: this screen recomposes four times a second while a timer runs, and a flow built
    // anew each time would cancel and restart its collection on every pass.
    val state by remember(context) { TimerStore.stateFlow(context) }.collectAsState(initial = null)
    val settings by remember(context) { TimerStore.settingsFlow(context) }.collectAsState(initial = null)

    // Display tick only: AlarmManager owns firing, DataStore owns end time.
    // Runs only while a deadline is set: paused / idle / ringing screens have
    // nothing that changes with the clock.
    // Only while the screen is started: a backgrounded app must not keep waking for it.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state?.endTimeMillis, lifecycle) {
        now = System.currentTimeMillis()
        if ((state?.endTimeMillis ?: 0L) <= 0L) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(250)
            }
        }
    }

    val s = state ?: return
    val running = s.isRunning(now)
    val paused = s.isPaused
    val remaining = if (paused) s.pausedRemainingMillis else (s.endTimeMillis - now).coerceAtLeast(0)
    val increments = settings?.incrementsSeconds ?: TimerStore.DEFAULT_INCREMENTS

    fun haptic() = view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    fun onIncrement(seconds: Int) {
        haptic(); TimerController.requestAddTime(context, seconds * 1000L)
    }

    // Can a set timer actually alert? Re-checked on every resume: coming back
    // from the system settings page (or the permission dialog) is exactly
    // when the answer changes.
    var blocker by remember { mutableStateOf<AlarmBlocker?>(null) }
    // Notifications are asked for the first time a timer is set here (started in the app, or
    // found running from a widget): first the reason on the banner, then Android's dialog
    // from its Continue.
    // Before that, missing notifications are not reported: nothing is set that could ring.
    var askPending by remember { mutableStateOf(NotificationAsk.pending(context)) }
    // Saveable: a rotation while the system dialog is up keeps the reason on the banner.
    var asking by rememberSaveable { mutableStateOf(false) }
    // The reason is on screen with Not now and Continue; Android's dialog waits for Continue.
    var explaining by rememberSaveable { mutableStateOf(false) }
    // Notifications off and Android still shows its dialog: the card asks there, no Settings trip.
    var askAgain by remember { mutableStateOf(false) }
    // "Not now" on the full-screen tip: the alarm still rings and shows its card without it.
    var fullScreenTipDismissed by remember { mutableStateOf(FullScreenTip.dismissed(context)) }
    LifecycleResumeEffect(Unit) {
        blocker = AlarmReadiness.check(context)
        askPending = NotificationAsk.pending(context)
        askAgain = canAskNotifications() || NotificationAsk.deferred(context)
        onPauseOrDispose { }
    }
    // The answer came back (with or without a dialog): show what is true now.
    LaunchedEffect(notificationAnswers) {
        if (notificationAnswers > 0) {
            asking = false
            blocker = AlarmReadiness.check(context)
            askPending = NotificationAsk.pending(context)
            askAgain = canAskNotifications() || NotificationAsk.deferred(context)
        }
    }
    // A ring counts as "set" too: Test alarm before any timer, or opening the app to a ring
    // started from a widget, is exactly when notifications matter.
    val timerSet = running || paused || s.isRinging
    LaunchedEffect(timerSet) {
        if (timerSet && NotificationAsk.pending(context) && !asking) explaining = true
    }
    val shownBlocker = when {
        explaining -> AlarmBlocker.NOTIFICATIONS_OFF
        blocker == AlarmBlocker.NOTIFICATIONS_OFF && askPending -> null
        blocker == AlarmBlocker.FULL_SCREEN_OFF && fullScreenTipDismissed -> null
        else -> blocker
    }
    fun openFix(b: AlarmBlocker) {
        haptic()
        if (b == AlarmBlocker.NOTIFICATIONS_OFF && askAgain) {
            asking = true
            onAskNotifications()
            return
        }
        // A missing settings page (odd OEM builds) falls back to the app's
        // notification settings rather than crashing the timer.
        runCatching { context.startActivity(AlarmReadiness.settingsIntent(context, b)) }
            .onFailure {
                context.startActivity(
                    AlarmReadiness.settingsIntent(context, AlarmBlocker.NOTIFICATIONS_OFF)
                )
            }
    }

    val onToggle = { haptic(); TimerController.requestTogglePause(context) }
    val onCancel = { haptic(); TimerController.requestCancel(context) }

    PondScreen(
        s = s,
        style = style,
        seed = settings?.seedColorArgb ?: TimerStore.DEFAULT_SEED,
        highContrast = settings?.highContrast ?: false,
        remaining = remaining,
        running = running,
        paused = paused,
        blocker = shownBlocker,
        askingNotifications = asking,
        askAgain = askAgain,
        explainingNotifications = explaining,
        onContinueAsk = {
            haptic()
            explaining = false
            asking = true
            askPending = false
            onAskNotifications()
        },
        onDismissBlocker = {
            haptic()
            if (explaining) {
                // Not now: nothing was asked, so Android would still show its dialog; the banner
                // says what won't work and offers "Allow notifications", after every resume too.
                NotificationAsk.defer(context)
                explaining = false
                askPending = false
                askAgain = true
            } else {
                FullScreenTip.dismiss(context)
                fullScreenTipDismissed = true
            }
        },
        increments = increments,
        context = context,
        onSettings = { haptic(); onOpenSettings() },
        onFix = { openFix(it) },
        onToggle = onToggle,
        onIncrement = ::onIncrement,
        onCancel = onCancel,
    )
}

@Composable
private fun Header(style: AppStyle, onSettings: (() -> Unit)?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)
    ) {
        Text(
            text = stringResourceStyled(stringResource(R.string.app_name), style.upperCaseLabels),
            style = MaterialTheme.typography.headlineSmall,
            fontFamily = style.labelFont,
            color = MaterialTheme.colorScheme.onSurface
        )
        Box(modifier = Modifier.weight(1f))
        // Without the cog the row keeps its height: the water's top line hangs off it.
        if (onSettings != null) SettingsButton(onSettings) else Spacer(Modifier.size(48.dp))
    }
}

@Composable
private fun SettingsButton(onSettings: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onSettings, modifier = modifier.focusRing(CircleShape, focusRingColor())) {
        Icon(
            painter = painterResource(R.drawable.ic_settings),
            contentDescription = stringResource(R.string.a11y_open_settings),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}


/**
 * The pond screen: the water fills everything above the controls, edge to edge and up under
 * the status bar; the header floats over the sky. The readout sits in the middle and changes
 * ink where the water crosses it. Semantics: one clickable node (pause /
 * resume) whose readout announces the time and state; the pond itself is decoration.
 */
@Composable
private fun PondScreen(
    s: TimerState,
    style: AppStyle,
    seed: Int,
    highContrast: Boolean,
    remaining: Long,
    running: Boolean,
    paused: Boolean,
    blocker: AlarmBlocker?,
    askingNotifications: Boolean,
    askAgain: Boolean,
    explainingNotifications: Boolean,
    onContinueAsk: () -> Unit,
    onDismissBlocker: () -> Unit,
    increments: List<Int>,
    context: android.content.Context,
    onSettings: () -> Unit,
    onFix: (AlarmBlocker) -> Unit,
    onToggle: () -> Unit,
    onIncrement: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val colors = remember(seed, style, dark, highContrast, scheme) {
        PondColors.from(seed, style, dark, highContrast, scheme)
    }
    val sim = remember { PondSim() }
    val reduced = rememberReducedMotion()
    val press = remember { MutableInteractionSource() }
    LaunchedEffect(press) {
        press.interactions.collect { i ->
            if (i is PressInteraction.Press) sim.poke(i.pressPosition.x + sim.areaLeft)
        }
    }

    // The last ring's picture, until it has faded over the pond.
    var leaving by remember { mutableStateOf<ArrivalStage?>(null) }
    if (s.isRinging) {
        // Read before the pond hears of the ring, which empties it.
        val stage = remember(s.ringingSinceMillis) { ArrivalStage(s.ringingSinceMillis, sim.spot()) }
        SideEffect {
            leaving = stage.takeIf { !reduced }
            // The pond hears of the ring though it isn't drawn: when the ring ends, it refills from empty.
            sim.setState(s)
        }
        RingingScreen(s, seed, highContrast, stage = stage) {
            Column(Modifier.windowTopInset()) {
                Header(style, onSettings)
                blocker?.let {
                    AlarmBlockedBanner(
                        it, style, askingNotifications, askAgain, onFix = { onFix(it) }, onDismiss = onDismissBlocker,
                        explaining = explainingNotifications, onContinue = onContinueAsk,
                    )
                } ?: Spacer(Modifier.height(cardRoom(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.toSize().toDpSize() })))
            }
        }
        return
    }

    val pondArea: @Composable (Modifier, Boolean) -> Unit = { mod, besideControls ->
        Box(
            modifier = mod.onGloballyPositioned {
                val p = it.positionInRoot()
                sim.originX = p.x; sim.originY = p.y
            }
        ) {
            Pond(sim, s, colors, reduced, style.cardCorner, Modifier.matchParentSize(), squareBottomCorners = besideControls)
            Column(modifier = Modifier.fillMaxSize().windowTopInset()) {
                Column(
                    modifier = Modifier.onGloballyPositioned {
                        sim.headerBottom = it.positionInRoot().y + it.size.height - sim.originY
                    }
                ) {
                    // Beside the controls the cog moves to the window's top end (over them).
                    Header(style, onSettings = if (besideControls) null else onSettings)
                    blocker?.let {
                        AlarmBlockedBanner(
                            it, style, askingNotifications, askAgain, onFix = { onFix(it) }, onDismiss = onDismissBlocker,
                            explaining = explainingNotifications, onContinue = onContinueAsk,
                        )
                    }
                }
                // The press ripple is replaced by the pond's own splash, so keyboard focus
                // (Tab on a Googlebook) needs its own visible mark.
                val focused by press.collectIsFocusedAsState()
                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .onGloballyPositioned { sim.areaLeft = it.positionInRoot().x - sim.originX }
                        .then(
                            if (focused) Modifier
                                .padding(FOCUS_INSET)
                                .border(3.dp, colors.inkAbove, RoundedCornerShape(style.cardCorner))
                            else Modifier
                        )
                        // Its own 3dp ring (above), in the ink that reads on the water.
                        .semantics { focusRingShown = focused }
                        .clickable(
                            interactionSource = press,
                            indication = null,
                            enabled = running || paused,
                            onClickLabel = stringResource(
                                if (paused) R.string.a11y_resume_timer else R.string.a11y_pause_timer
                            ),
                            role = Role.Button,
                            onClick = onToggle,
                        )
                ) {
                    // The focus ring's inset is not the window's size: Tab must not resize the clock.
                    val ring = if (focused) FOCUS_INSET * 2 else 0.dp
                    PondReadout(sim, colors, style, clockSize(maxWidth + ring, maxHeight + ring), remaining, running, paused, context)
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val twoPane = maxWidth >= 600.dp && maxWidth > maxHeight
        if (twoPane) {
            val column = maxHeight >= COLUMN_FROM
            val columnWidth = controlsColumnWidth(maxWidth)
            Box(modifier = Modifier.fillMaxSize()) {
                // The header's cog, at the window's top end over the controls: same row height and
                // inset as the header (10 dp down, 24 dp in). Tab follows placement order, so it is
                // placed first to be the first stop, as the top bar is on a phone; zIndex keeps it
                // drawn above the panes.
                SettingsButton(
                    onSettings,
                    Modifier
                        .align(Alignment.TopEnd)
                        .zIndex(1f)
                        .windowTopInset()
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.End))
                        .padding(top = 10.dp, end = 24.dp),
                )
                Row(modifier = Modifier.fillMaxSize()) {
                    pondArea(Modifier.weight(1f).fillMaxHeight(), true)
                    // On a tablet or a laptop the pond takes the room and the buttons fill a
                    // column beside it, under the cog. A phone in landscape splits in half.
                    if (column) ControlsColumn(
                        increments, running, paused, context, onIncrement, onCancel,
                        Modifier
                            .windowTopInset()
                            .navigationBarsPadding()
                            .padding(start = 24.dp, end = 24.dp, top = 68.dp, bottom = 24.dp)
                            .width(columnWidth)
                            .fillMaxHeight(),
                    ) else Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .windowTopInset()
                            .navigationBarsPadding()
                            .padding(end = 8.dp)
                    ) {
                        Column(modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                            Controls(increments, running, paused, context, onIncrement, onCancel)
                        }
                    }
                }
            }
        } else {
            // Stacked on a wide window (an unfolded foldable held upright, a tablet in portrait):
            // the buttons grow with the width instead of sitting at phone size under a big pond.
            val grow = stackedGrowth(maxWidth)
            Column(modifier = Modifier.fillMaxSize()) {
                pondArea(Modifier.fillMaxWidth().weight(1f), false)
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = 520.dp + (STACKED_MAX_WIDTH - 520.dp) * grow)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(top = 12.dp)
                ) {
                    Controls(increments, running, paused, context, onIncrement, onCancel, grow)
                }
            }
        }
    }
    leaving?.let { ArrivalLeaves(it, colors, onGone = { leaving = null }) }
}

/**
 * Room above "Time's up" for the alarm's own card, which Android drops down over the app and leaves
 * there: without it the card covers the words. A wide window's card is clear of them, and a short
 * window needs the height for the duck.
 */
internal fun cardRoom(window: DpSize): Dp = if (window.width < 600.dp && window.height >= 700.dp) 40.dp else 0.dp

/** How far inside the pond its keyboard focus ring sits. */
private val FOCUS_INSET = 6.dp

/** The clock on a phone. */
private val CLOCK = 76.dp

/**
 * How tall the clock's digits are set for the pond they sit in: as on a phone up to 600 dp wide,
 * then growing with the window, so the time left reads from across the kitchen. The width leaves
 * the duck room beside "14:25"; the height leaves water above and below.
 */
internal fun clockSize(width: Dp, height: Dp): Dp =
    if (width < 600.dp) CLOCK else minOf(width * 0.20f, height * 0.34f, 240.dp).coerceAtLeast(CLOCK)

/**
 * Time and hint, drawn twice: once in the sky's ink clipped above the water, once in the
 * water's ink clipped below it. Only the first copy carries semantics.
 */
@Composable
private fun PondReadout(
    sim: PondSim,
    colors: PondColors,
    style: AppStyle,
    clockSize: Dp,
    remaining: Long,
    running: Boolean,
    paused: Boolean,
    context: android.content.Context,
) {
    val spokenTime = when {
        paused -> stringResource(R.string.a11y_paused_remaining, TimerMath.speakClock(context, remaining))
        running -> stringResource(R.string.a11y_remaining, TimerMath.speakClock(context, remaining))
        else -> stringResource(R.string.a11y_no_timer)
    }
    val hint = stringResourceStyled(
        stringResource(
            when {
                paused -> R.string.hint_paused
                running -> R.string.hint_running
                else -> R.string.hint_idle
            }
        ),
        style.upperCaseLabels
    )
    val clock = TimerMath.formatClock(remaining)
    Box(
        modifier = Modifier.onGloballyPositioned {
            val p = it.positionInRoot()
            sim.setReadoutBounds(p.x, p.y, it.size.width.toFloat(), it.size.height.toFloat())
        }
    ) {
        ReadoutLayer(clock, hint, style, clockSize, colors.inkAbove, colors.inkAboveSoft, spokenTime,
            Modifier.pondInk(sim, above = true))
        ReadoutLayer(clock, hint, style, clockSize, colors.inkUnder, colors.inkUnder, null,
            Modifier.pondInk(sim, above = false).clearAndSetSemantics { })
    }
}

@Composable
private fun ReadoutLayer(
    clock: String,
    hint: String,
    style: AppStyle,
    clockSize: Dp,
    ink: Color,
    softInk: Color,
    spokenTime: String?,
    modifier: Modifier,
) {
    val hintGrowth = (clockSize / CLOCK).coerceIn(1f, 1.6f)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        // One line, as big as the pond allows up to the full size: a short window (split screen
        // beside a recipe) at large text squeezed the pond until a fixed-size clock was clipped
        // away. Weighted without fill, it gets the height the hint below leaves.
        BasicText(
            text = clock,
            // BasicText applies no theme on its own: merge the theme's text style (letter
            // spacing included), as a Material Text would.
            style = LocalTextStyle.current.merge(
                TextStyle(color = ink, fontWeight = style.clockWeight, fontFamily = style.clockFont)
            ),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 20.sp,
                // In a phone's pond the clock follows the text size; past that it follows the window.
                maxFontSize = (if (clockSize == CLOCK) CLOCK.value else with(LocalDensity.current) { maxOf(clockSize.toSp().value, CLOCK.value) }).sp *
                    (if (style.clockFont == FontFamily.Monospace) 0.82f else 1f),
            ),
            modifier = Modifier.weight(1f, fill = false).then(
                if (spokenTime != null) Modifier.semantics { contentDescription = spokenTime }
                else Modifier
            )
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.titleMedium,
            fontSize = MaterialTheme.typography.titleMedium.fontSize * hintGrowth,
            lineHeight = MaterialTheme.typography.titleMedium.lineHeight * hintGrowth,
            fontFamily = style.labelFont,
            color = softInk,
        )
    }
}

