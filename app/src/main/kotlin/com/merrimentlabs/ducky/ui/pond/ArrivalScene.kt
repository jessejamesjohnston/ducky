package com.merrimentlabs.ducky.ui.pond

import android.view.Display
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Where the pond's duck floated and how high its water stood when the time ran out, in pixels of the whole window. */
class DuckSpot(val x: Float, val y: Float, val scale: Float, val facing: Float, val surface: Float)

/**
 * One ring's picture: how far it has played, and where the ringing screen's layout left room for
 * it, in pixels of the whole window. [session] identifies the ring. [from] is the pond it takes
 * over from, when the pond was on screen: its duck dives and its water rises, where the alarm
 * over a lock screen starts from an empty window.
 */
class ArrivalStage(val session: Long, val from: DuckSpot? = null) {
    /** Seconds of the arrival shown so far. */
    internal var seconds by mutableFloatStateOf(0f)

    /** Once the ring is answered, how far the picture has gone: 0 to 1. */
    internal var gone by mutableFloatStateOf(0f)

    /** The space between the words and the buttons, written on layout. */
    var top by mutableFloatStateOf(Float.NaN)
    var bottom by mutableFloatStateOf(Float.NaN)

    /** Where the buttons begin. The water reaches at least this high, wherever the words have scrolled to. */
    var floor by mutableFloatStateOf(Float.NaN)
}

/**
 * The picture behind a ringing alarm: water across the whole window, the duck as large as the space
 * between the words and the buttons allows, and the timer's ring behind it (see [Arrival] for what
 * they do). Decoration: it has no semantics, and under reduced motion it is one still picture.
 *
 * The arrival plays once for each ring; coming back to the screen (a rotation, a resized window)
 * finds the duck already there.
 */
@Composable
fun ArrivalScene(
    stage: ArrivalStage,
    colors: PondColors,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    // The ring it was played for, not a flag: a saved flag would come back for the next ring too.
    var arrivedFor by rememberSaveable { mutableLongStateOf(0L) }
    remember(stage) { stage.also { if (arrivedFor == it.session) it.seconds = max(it.seconds, Arrival.ARRIVED) } }
    LaunchedEffect(stage, reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        var last = 0L
        var dark = 0f
        while (true) {
            withFrameNanos { now ->
                // Counted in frames drawn, so a slow first frame delays the arrival and never skips it.
                val frame = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                last = now
                // An alarm that wakes the phone draws before the screen is lit: the arrival waits for eyes.
                if (stage.seconds == 0f && dark < LONGEST_WAIT && !isLit(view.display)) dark += frame else stage.seconds += frame
            }
            if (stage.seconds >= Arrival.ARRIVED) arrivedFor = stage.session
        }
    }

    val duck = remember { DuckPainter() }
    val pose = remember { DuckPose() }
    Spacer(
        modifier.drawWithCache {
            val art = ArrivalArt(size, density, stage, colors)
            onDrawBehind {
                Arrival.pose(stage.seconds, reducedMotion, pose)
                drawArrival(if (reducedMotion) null else stage.seconds, stage.gone, art, stage.from, colors, duck, pose)
            }
        }
    )
}

/** The longest the arrival waits for a screen that never says it is lit. */
private const val LONGEST_WAIT = 1.5f

/** Whether [display] shows what is drawn on it; one that can't be asked counts as lit. */
internal fun isLit(display: Display?): Boolean =
    display == null || display.state !in setOf(Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND)

/**
 * The scene of a ring that was just answered: its duck dives and its water fades over the pond that
 * takes its place. It draws no sky, so the pond's own words are readable from the first frame, and
 * the buttons under it already work. [onGone] is called at the end.
 */
@Composable
fun ArrivalLeaves(stage: ArrivalStage, colors: PondColors, onGone: () -> Unit, modifier: Modifier = Modifier) {
    val gone = rememberUpdatedState(onGone)
    remember(stage) { stage.also { it.gone = FIRST_STEP } }
    LaunchedEffect(stage) {
        animate(FIRST_STEP, 1f, animationSpec = tween(LEAVES_MS, easing = LinearOutSlowInEasing)) { value, _ -> stage.gone = value }
        gone.value()
    }
    ArrivalScene(stage, colors, reducedMotion = false, modifier.fillMaxSize().graphicsLayer { alpha = 1f - stage.gone })
}

private const val LEAVES_MS = 280

/** Where the way out starts, so that its first frame already shows the pond. */
private const val FIRST_STEP = 0.15f

/** The scene's sizes and the paths each frame refills: built once per window size. */
private class ArrivalArt(size: Size, private val density: Float, stage: ArrivalStage, c: PondColors) {
    private fun dp(v: Float) = v * density

    val w = size.width
    val h = size.height
    private val floor = if (stage.floor.isNaN()) h * 0.75f else stage.floor
    val top = (if (stage.top.isNaN()) h * 0.25f else stage.top).coerceAtMost(floor - dp(LEAST_WATER))
    private val bottom = (if (stage.bottom.isNaN()) h * 0.70f else stage.bottom).coerceIn(top, floor)

    /** Pixels per unit of the duck's artwork: bounded by the window's width and by the room it has. */
    val duckScale: Float
    val waterline: Float
    val duckX = w / 2f

    init {
        val room = (bottom - top).coerceAtLeast(0f)
        // Above the water the picture needs the ring's height, below it the duck's keel.
        val units = RING_ABOVE + KEEL
        duckScale = min(min(w * 0.56f, dp(420f)) / DuckPainter.WIDTH_UNITS, room / units).coerceAtLeast(dp(0.35f))
        // Centered in the room, or as low as the duck allows: the words keep their air.
        val spare = (room - units * duckScale).coerceAtLeast(0f)
        waterline = (top + spare * 0.55f + RING_ABOVE * duckScale).coerceAtMost(max(bottom - KEEL * duckScale, top + dp(LEAST_WATER)))
    }

    /** The ring sits around the duck as it does on the icon, its foot under the water. */
    val ringRadius = RING_RADIUS * duckScale
    val ringCenter = Offset(duckX, waterline - RING_LIFT * duckScale)
    val ringStroke = Stroke(width = max(6.5f * duckScale, dp(4f)), cap = StrokeCap.Round)
    val ringColor = lerp(c.sky, c.waterTop, if (c.highContrast) 1f else if (c.dark) 0.75f else 0.70f)
    val ringTrack = lerp(c.sky, c.waterTop, if (c.dark) 0.22f else 0.20f)

    val waterBrush = Brush.verticalGradient(0f to c.waterTop, 1f to c.waterDeep, startY = 0f, endY = (h - waterline) * 0.95f)
    val crestStroke = Stroke(width = dp(2f), cap = StrokeCap.Round)
    val lineStroke = Stroke(width = dp(3f), cap = StrokeCap.Round)
    val rippleStroke = Stroke(width = dp(2f))
    val back = Path()
    val front = Path()
    val crest = Path()
    val waveLength = (w * 0.95f).coerceIn(dp(260f), dp(640f))
    val waveHeight = dp(5f) + 0.012f * h

    val hazeH = dp(90f)
    /** The haze goes on under the surface's lowest trough, or its flat edge shows between the two waves. */
    val hazeBelow = waveHeight * HIGHEST_WAVES
    /** Full strength from the surface's mean down: a gradient keeps its last color past its end. */
    val hazeBrush = Brush.verticalGradient(listOf(Color.Transparent, c.haze.copy(alpha = 0.7f)), startY = -hazeH, endY = 0f)

    val splash = Splash(duckScale)

    fun px(v: Float) = dp(v)

    companion object {
        /** In the duck's artwork units, measured from its waterline. */
        const val RING_RADIUS = 56f
        const val RING_LIFT = 20f
        const val RING_ABOVE = RING_RADIUS + RING_LIFT + 14f
        const val KEEL = 18f
        /** The least the water stands above the buttons, in dp. */
        const val LEAST_WATER = 24f
    }
}

/** Drops thrown up when the duck breaks the surface and again when it lands: the same every time. */
private class Splash(scale: Float) {
    val n = 26
    private val random = Random(5)
    /** Sideways and upward speed and size, in the duck's artwork units per second. */
    val vx = FloatArray(n) { i -> (if (i % 2 == 0) -1f else 1f) * (14f + 120f * random.nextFloat()) * scale }
    val vy = FloatArray(n) { -(70f + 170f * random.nextFloat()) * scale }
    val r = FloatArray(n) { (1.1f + 1.9f * random.nextFloat()) * scale }
    val gravity = 330f * scale
}

private const val POINTS = 72
/** The waves at rest, and what the arrival's swell adds at its strongest, in wave heights. */
private const val CALM_WAVES = 0.8f
private const val SWOLLEN_WAVES = 2.2f
/** Taller than any wave of the scene: the swell starts at 1 and has died down by the landing, which adds less. */
private const val HIGHEST_WAVES = CALM_WAVES + SWOLLEN_WAVES
private const val TWO_PI = (2 * PI).toFloat()

/** The surface's height at [x] around its mean. Two waves that never line up, as in the pond. */
private fun wave(x: Float, t: Float, length: Float, lag: Float): Float =
    0.62f * sin(TWO_PI * x / length - 1.5f * t + lag) + 0.38f * sin(TWO_PI * x / (length * 0.43f) + 2.3f * t + 1.3f + lag)

/** Draws the scene [seconds] after the ring began, or its one still picture when null; [gone] of it has left. */
private fun DrawScope.drawArrival(
    seconds: Float?, gone: Float, a: ArrivalArt, from: DuckSpot?, c: PondColors, duck: DuckPainter, pose: DuckPose,
) {
    val t = seconds ?: Arrival.ARRIVED
    val still = seconds == null
    // The water comes up from the window's foot, or from where the pond's water stood.
    val start = from?.surface ?: a.h
    val mean = a.waterline + (start - a.waterline) * (if (still) 0f else Arrival.waterLeft(t))
    // The pond was nearly still, so its water takes a moment to be stirred up.
    val stirred = if (from == null || still) 1f else 0.2f + 0.8f * PondMath.smoothstep(0f, Arrival.DIVE, t)
    val amp = a.waveHeight * (CALM_WAVES + if (still) 0f else SWOLLEN_WAVES * Arrival.swell(t)) * stirred

    if (gone == 0f) drawRect(c.sky)
    drawRing(if (still) 1f else Arrival.ringClosed(t), if (still) -1f else Arrival.echo(t), a, c)

    // The surface's paths are drawn around its mean, so the water's gradient hangs from it.
    val floor = a.h - mean + a.px(1f)
    a.back.rewind(); a.front.rewind(); a.crest.rewind()
    for (i in 0..POINTS) {
        val x = a.w * i / POINTS
        val y = amp * wave(x, t, a.waveLength, 0f)
        val behind = amp * 0.85f * wave(x, t * 0.8f, a.waveLength * 1.21f, 2.1f) - a.px(7f)
        if (i == 0) {
            a.back.moveTo(x, behind); a.front.moveTo(x, y); a.crest.moveTo(x, y)
        } else {
            a.back.lineTo(x, behind); a.front.lineTo(x, y); a.crest.lineTo(x, y)
        }
    }
    a.back.lineTo(a.w, floor); a.back.lineTo(0f, floor); a.back.close()
    a.front.lineTo(a.w, floor); a.front.lineTo(0f, floor); a.front.close()

    val underDuck = mean + amp * wave(a.duckX, t, a.waveLength, 0f)
    translate(top = mean) {
        drawRect(a.hazeBrush, Offset(0f, -a.hazeH), Size(a.w, a.hazeH + a.hazeBelow))
        drawPath(a.back, c.backWave, alpha = if (c.highContrast) 1f else 0.62f)
    }
    if (from != null && !still && t < Arrival.DIVE) {
        val y = from.y - DuckPainter.TOP * from.scale * Arrival.dive(t)
        with(duck) { drawDuck(Arrival.divePose(t, from.facing), from.x, y, from.scale, c.duckOutline) }
    }
    val rise = if (still) 0f else Arrival.duckRise(t) + Arrival.leave(gone)
    with(duck) { drawDuck(pose, a.duckX, underDuck - DuckPainter.TOP * a.duckScale * rise, a.duckScale, c.duckOutline) }
    translate(top = mean) {
        drawPath(a.front, a.waterBrush)
        drawPath(a.crest, c.crest, alpha = if (c.dark) 0.55f else 0.85f, style = a.crestStroke)
        c.surfaceLine?.let { drawPath(a.crest, it, style = a.lineStroke) }
    }
    if (still) return
    translate(top = mean) { clipPath(a.front) { translate(top = -mean) { drawRipples(t, a, c, underDuck) } } }
    drawSplash(t - Arrival.BREACH, a, c, 1f, underDuck)
    drawSplash(t - Arrival.LANDING, a, c, 0.62f, underDuck)
}

/** The timer's ring, closing clockwise from the top, and its echo spreading out like sound. */
private fun DrawScope.drawRing(closed: Float, echo: Float, a: ArrivalArt, c: PondColors) {
    if (closed <= 0f) return
    val corner = Offset(a.ringCenter.x - a.ringRadius, a.ringCenter.y - a.ringRadius)
    val box = Size(a.ringRadius * 2f, a.ringRadius * 2f)
    drawCircle(a.ringTrack, a.ringRadius, a.ringCenter, style = a.ringStroke, alpha = min(1f, closed * 4f))
    drawArc(a.ringColor, -90f, 360f * closed, useCenter = false, topLeft = corner, size = box, style = a.ringStroke)
    if (echo >= 0f) {
        val out = 1f - (1f - echo) * (1f - echo)
        val radius = a.ringRadius * (1f + 0.55f * out)
        // It fades before it reaches the words above, so it never runs through them.
        val headroom = ((a.ringCenter.y - radius - a.top) / a.px(20f)).coerceIn(0f, 1f)
        drawCircle(
            a.ringColor, radius, a.ringCenter,
            alpha = headroom * (1f - echo) * (if (c.dark) 0.45f else 0.55f), style = Stroke(a.ringStroke.width * (1f - 0.7f * out)),
        )
    }
}

/** Rings on the water around the duck: one set at the landing, one with each burst. */
private fun DrawScope.drawRipples(t: Float, a: ArrivalArt, c: PondColors, surfaceY: Float) {
    for (i in 0 until 2) {
        val age = Arrival.ripple(t, i)
        if (age < 0f) continue
        val spread = 1f - (1f - age) * (1f - age)
        val rx = (DuckPainter.RIGHT + 60f * spread) * a.duckScale
        val y = surfaceY + 6f * a.duckScale
        drawOval(
            c.crest, Offset(a.duckX - rx, y - rx * 0.13f), Size(rx * 2f, rx * 0.26f),
            alpha = (1f - age) * (if (c.dark) 0.40f else 0.65f), style = a.rippleStroke,
        )
    }
}

private fun DrawScope.drawSplash(since: Float, a: ArrivalArt, c: PondColors, force: Float, surfaceY: Float) {
    if (since <= 0f || since > 1.6f) return
    val s = a.splash
    for (i in 0 until s.n) {
        val y = s.vy[i] * force * since + 0.5f * s.gravity * since * since
        if (y > 0f) continue // back in the water
        val x = a.duckX + s.vx[i] * force * since + (if (i % 2 == 0) -1f else 1f) * 16f * a.duckScale
        val center = Offset(x, surfaceY + y)
        val r = s.r[i] * (0.7f + 0.3f * force)
        drawCircle(c.droplet, r, center)
        drawCircle(Color.White, r * 0.38f, Offset(center.x - r * 0.3f, center.y - r * 0.3f), alpha = 0.7f)
    }
}
