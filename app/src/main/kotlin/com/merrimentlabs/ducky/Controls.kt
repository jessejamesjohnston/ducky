package com.merrimentlabs.ducky

import com.merrimentlabs.ducky.ui.Figtree
import com.merrimentlabs.ducky.ui.focusRingColor
import com.merrimentlabs.ducky.ui.focusRing
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.merrimentlabs.ducky.ui.LocalAppStyle
import kotlin.math.roundToInt

/** The button block under the pond: the quick-add row over Cancel. */
@Composable
internal fun Controls(
    increments: List<Int>,
    running: Boolean,
    paused: Boolean,
    context: android.content.Context,
    onIncrement: (Int) -> Unit,
    onCancel: () -> Unit,
    /** 0 = the phone size, 1 = the largest (see [stackedGrowth]). */
    grow: Float = 0f,
) {
    fun grown(from: Int, to: Int) = (from + (to - from) * grow).roundToInt()
    Row(
        horizontalArrangement = Arrangement.spacedBy(grown(10, 16).dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    ) {
        increments.forEach { seconds ->
            ChunkyButton(
                label = TimerMath.formatAddIncrement(context, seconds),
                spokenLabel = stringResource(
                    R.string.a11y_add_time, TimerMath.speakDuration(context, seconds.toLong())
                ),
                emphasized = true,
                enabled = true,
                heightDp = grown(96, 136),
                fontSize = grown(22, 30),
                modifier = Modifier.weight(1f),
                onClick = { onIncrement(seconds) }
            )
        }
    }
    ChunkyButton(
        label = stringResource(R.string.action_cancel),
        spokenLabel = stringResource(R.string.a11y_cancel_timer),
        emphasized = false,
        enabled = running || paused,
        heightDp = grown(64, 88),
        fontSize = grown(17, 22),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = grown(12, 16).dp),
        onClick = onCancel
    )
}

/**
 * The same buttons as one column that fills its height, beside the pond on a tablet or a laptop:
 * large enough to hit with a wet hand and to read from the other side of the kitchen, with no
 * empty half beside the water.
 */
@Composable
internal fun ControlsColumn(
    increments: List<Int>,
    running: Boolean,
    paused: Boolean,
    context: android.content.Context,
    onIncrement: (Int) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        increments.forEach { seconds ->
            ChunkyButton(
                label = TimerMath.formatAddIncrement(context, seconds),
                spokenLabel = stringResource(
                    R.string.a11y_add_time, TimerMath.speakDuration(context, seconds.toLong())
                ),
                emphasized = true,
                enabled = true,
                heightDp = null,
                fontSize = 40,
                modifier = Modifier.fillMaxWidth().weight(1f),
                onClick = { onIncrement(seconds) }
            )
        }
        ChunkyButton(
            label = stringResource(R.string.action_cancel),
            spokenLabel = stringResource(R.string.a11y_cancel_timer),
            emphasized = false,
            enabled = running || paused,
            heightDp = null,
            fontSize = 26,
            modifier = Modifier.fillMaxWidth().weight(0.7f),
            onClick = onCancel
        )
    }
}

/** From this height a window beside the pond has room for [ControlsColumn]; a phone in landscape doesn't. */
internal val COLUMN_FROM = 480.dp

/** The column's width: about a third of the window, never thinner than a phone's thumb room. */
internal fun controlsColumnWidth(window: Dp): Dp = (window * 0.30f).coerceIn(264.dp, 420.dp)

/**
 * The stacked layout's growth with the window's width: 0 below [STACKED_GROW_FROM] (every phone
 * held upright), 1 from [STACKED_GROW_TO] (a tablet in portrait, an unfolded foldable).
 */
internal fun stackedGrowth(width: Dp): Float =
    ((width - STACKED_GROW_FROM) / (STACKED_GROW_TO - STACKED_GROW_FROM)).coerceIn(0f, 1f)

internal val STACKED_GROW_FROM = 600.dp
internal val STACKED_GROW_TO = 760.dp
/** The stacked controls' widest, fully grown (520 dp on phones). */
internal val STACKED_MAX_WIDTH = 720.dp

/** [text] in capitals when the style shouts its labels. */
internal fun stringResourceStyled(text: String, caps: Boolean) =
    if (caps) text.uppercase() else text

/**
 * The one button of this app: a big tile that follows the active style: a filled tonal
 * rounded square (Mountain View), a capsule (Seoul), a thin outline (London) or a saturated,
 * gradient-filled tile (Beijing).
 */
@Composable
fun ChunkyButton(
    label: String,
    emphasized: Boolean,
    enabled: Boolean,
    /** Null leaves the height to [modifier]. */
    heightDp: Int?,
    fontSize: Int,
    modifier: Modifier = Modifier,
    spokenLabel: String? = null,
    /** Over the pond's water, where a tint or an outline would sink into it: always a solid fill. */
    onWater: Boolean = false,
    onClick: () -> Unit,
) {
    val style = LocalAppStyle.current
    val shape = style.tileShape
    // Beijing: accent surfaces get a soft top-to-bottom gradient.
    val gradient =
        if (style.gradientAccents && emphasized && enabled && !style.outlined)
            Brush.verticalGradient(
                listOf(
                    lerp(MaterialTheme.colorScheme.primary, Color.White, 0.22f),
                    lerp(MaterialTheme.colorScheme.primary, Color.Black, 0.08f),
                )
            )
        else null
    val bg = when {
        onWater && emphasized -> MaterialTheme.colorScheme.primary
        onWater -> MaterialTheme.colorScheme.surface
        style.outlined -> Color.Transparent
        !enabled -> MaterialTheme.colorScheme.surface
        emphasized && style.vividButtons -> MaterialTheme.colorScheme.primary
        emphasized -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val fg = when {
        onWater && !emphasized -> MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f)
        onWater -> MaterialTheme.colorScheme.onPrimary.copy(alpha = if (enabled) 1f else 0.6f)
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        style.outlined -> if (emphasized) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurface
        emphasized && style.vividButtons -> MaterialTheme.colorScheme.onPrimary
        emphasized -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        !style.outlined -> null
        !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        emphasized -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(if (heightDp != null) Modifier.height(heightDp.dp) else Modifier)
            .focusRing(shape, if (bg.alpha == 0f) focusRingColor() else focusRingColor(bg))
            .clip(shape)
            .let { m -> if (gradient != null) m.background(gradient) else m.background(bg) }
            .let { m ->
                if (borderColor != null) m.border(BorderStroke(1.5.dp, borderColor), shape) else m
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        // One line that shrinks to fit: wrapped at a large font scale, a long preset ("+1m 30s")
        // would break at the space and show only "+1m" on a button that adds 90 seconds.
        BasicText(
            text = if (style.upperCaseLabels) label.uppercase() else label,
            style = TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontFamily = style.labelFont ?: Figtree,
                textAlign = TextAlign.Center,
                color = fg,
            ),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = fontSize.sp),
            modifier = Modifier.padding(horizontal = 6.dp).then(
                if (spokenLabel != null) Modifier.semantics { contentDescription = spokenLabel }
                else Modifier
            )
        )
    }
}

