package com.merrimentlabs.ducky.ui.pond

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What happens when the time is up: the water comes back, the duck shoots up through it and lands,
 * and the timer's ring closes behind it, which is the picture on the app's icon. After that it
 * keeps celebrating, one burst every [BEAT] seconds, until the alarm is answered.
 *
 * Every value is a plain function of the seconds since the ring was first shown, so any moment can
 * be drawn or tested on its own and nothing drifts over a long ring. Heights are in units of the
 * duck's own height above the water, positive downward, so the scene fits any window.
 */
object Arrival {
    /** The pond's own duck, when it was on screen, is under the water by now: it went to get ready. */
    const val DIVE = 0.34f
    /** The duck breaks out from under the surface... */
    const val LAUNCH = 0.40f
    /** ...and lands back on it. */
    const val LANDING = 1.05f
    /** The first burst of the celebration, once the landing has settled. */
    const val CELEBRATION = 1.90f
    /** Seconds from one burst to the next, the same rhythm the pond's duck keeps. */
    const val BEAT = 1.7f
    /** How long the duck flaps and the ring pulses in each beat. */
    private const val BURST = 1.1f
    /** Where a screen that has already shown the arrival picks it up. */
    const val ARRIVED = CELEBRATION

    // The leap: a parabola over the leap's own time, 0 to 1. It starts [DEPTH] under the surface,
    // peaks [PEAK] above it and ends on it; the third coefficient follows from those three.
    private const val DEPTH = 1.15f
    private const val PEAK = 0.42f
    private val LEAP_A: Float = run {
        // y = a u^2 + b u + DEPTH with y(1) = 0 and a lowest value of -PEAK.
        val sum = DEPTH + 2f * PEAK
        sum + sqrt(sum * sum - DEPTH * DEPTH)
    }
    private val LEAP_B: Float = -(LEAP_A + DEPTH)

    /** When, in the leap's own time, the duck's waterline passes the surface on the way up. */
    private val BREACH_U: Float = DEPTH / LEAP_A
    /** The moment the duck breaks the surface: the splash starts here. */
    val BREACH: Float = LAUNCH + (LANDING - LAUNCH) * BREACH_U

    private const val TWO_PI = (2 * PI).toFloat()

    /** How far the water still has to rise: 1 at the start, 0 at rest, a little past it between. */
    fun waterLeft(t: Float): Float {
        if (t <= 0f) return 1f
        val damping = 3.6f
        val swing = 5.2f
        return exp(-damping * t) * (cos(swing * t) + damping / swing * sin(swing * t))
    }

    /** How deep the pond's duck has gone, 0 to 1.5 of its own height: slowly at first, then quickly. */
    fun dive(t: Float): Float {
        val u = (t / DIVE).coerceIn(0f, 1f)
        return 1.5f * u * u
    }

    /** How far the big duck has sunk once the ring is answered: under water when half of the scene is [gone]. */
    fun leave(gone: Float): Float = (2.2f * gone).coerceAtMost(1.6f)

    /** The pond's duck on its way under, beak first, the way it was facing. */
    fun divePose(t: Float, facing: Float): DuckPose {
        val u = (t / DIVE).coerceIn(0f, 1f)
        diving.facing = facing
        diving.rotation = facing * 34f * u
        diving.wing = 0.7f * u
        diving.lookX = 0.4f
        diving.lookY = u
        return diving
    }

    private val diving = DuckPose()

    /** Extra wave height while the water is still disturbed, 1 at the start and fading to 0. */
    fun swell(t: Float): Float = exp(-1.6f * t.coerceAtLeast(0f)) + 0.7f * pulse(t, LANDING, 2.4f)

    /** The duck's height against the surface: positive is under it. */
    fun duckRise(t: Float): Float = when {
        t < LAUNCH -> DEPTH
        t < LANDING -> {
            val u = (t - LAUNCH) / (LANDING - LAUNCH)
            LEAP_A * u * u + LEAP_B * u + DEPTH
        }
        else -> {
            val s = t - LANDING
            0.16f * exp(-3.4f * s) * sin(9f * s) + hop(t)
        }
    }

    /** A small jump on every second burst, never at the first one. */
    private fun hop(t: Float): Float {
        val c = burstTime(t)
        if (burst(t) % 2 != 1 || c >= HOP) return 0f
        val u = c / HOP
        return -0.30f * 4f * u * (1f - u)
    }

    private const val HOP = 0.42f

    /** Which burst of the celebration [t] is in, from 0; -1 before it starts. */
    fun burst(t: Float): Int = if (t < CELEBRATION) -1 else ((t - CELEBRATION) / BEAT).toInt()

    /** Seconds into the current burst's beat. */
    private fun burstTime(t: Float): Float = if (t < CELEBRATION) 0f else (t - CELEBRATION) % BEAT

    /** 0 to 1 to 0 over the burst: how hard the duck is celebrating. */
    private fun cheer(t: Float): Float {
        val c = burstTime(t)
        return if (t < CELEBRATION || c >= BURST) 0f else sin(PI.toFloat() * c / BURST)
    }

    /** How much of the timer's ring is drawn, 0 to 1. It closes as the duck lands. */
    fun ringClosed(t: Float): Float = PondMath.smoothstep(BREACH, LANDING + 0.15f, t)

    /**
     * The ring's echo spreading outward, 0 (on the ring) to 1 (gone), or -1 while there is none.
     * One leaves at the landing and one at each burst.
     */
    fun echo(t: Float): Float {
        // The landing's is quicker, so it is gone when the first burst sends the next.
        val start = LANDING + 0.1f
        val since = if (t < CELEBRATION) t - start else burstTime(t)
        val lasts = if (t < CELEBRATION) CELEBRATION - start else ECHO
        return if (since in 0f..lasts) since / lasts else -1f
    }

    private const val ECHO = 1.2f

    /**
     * How far ring [index] on the water has spread, 0 to 1, or -1 while there is none: a pair at the
     * landing and a pair with each burst, the second a little behind the first.
     */
    fun ripple(t: Float, index: Int): Float {
        val behind = 0.18f * index
        val since = (if (t < CELEBRATION) t - LANDING else burstTime(t)) - behind
        val lasts = if (t < CELEBRATION) CELEBRATION - LANDING - behind else 1.3f
        return if (since > 0f && since < lasts) since / lasts else -1f
    }

    /** Writes the duck's posture at [t] into [pose]. [still] is the one posture for reduced motion. */
    fun pose(t: Float, still: Boolean, pose: DuckPose) {
        pose.facing = 1f
        pose.lookX = 0.35f
        pose.lookY = -1f
        if (still) {
            pose.eyeOpen = 1f; pose.wing = 0.7f; pose.beak = 0.6f; pose.squash = 0f; pose.rotation = -6f
            return
        }
        val cheer = cheer(t)
        val c = burstTime(t)
        val air = if (t in LAUNCH..LANDING) sin(PI.toFloat() * (t - LAUNCH) / (LANDING - LAUNCH)) else 0f
        val landed = pulse(t, LANDING, 5.5f)
        pose.wing = when {
            t < LANDING -> 0.35f + 0.75f * (0.5f - 0.5f * cos(TWO_PI * 6f * t))
            t < CELEBRATION -> 0.95f * exp(-3f * (t - LANDING))
            else -> 0.2f + 0.85f * cheer * (0.5f - 0.5f * cos(TWO_PI * 7.5f * c))
        }
        // Two quacks to a burst, and one held through the leap.
        pose.beak = maxOf(air, landed, quack(c, 0f), quack(c, 0.36f)).coerceIn(0f, 1f)
            .let { if (t in LANDING..CELEBRATION) maxOf(air, landed) else it }
        pose.squash = -0.14f * air + 0.24f * landed * cos(13f * (t - LANDING).coerceAtLeast(0f))
        pose.rotation = when {
            t < LANDING -> -16f + 20f * PondMath.smoothstep(LAUNCH, LANDING, t)
            else -> 4f * exp(-3f * (t - LANDING)) * cos(8f * (t - LANDING)) - 6f * PondMath.smoothstep(LANDING, CELEBRATION, t)
        } + 6f * cheer * sin(TWO_PI * 4.2f * c)
        // A blink every fourth beat, in the pause after the burst.
        val blink = if (burst(t) >= 0 && burst(t) % 4 == 2 && c in 1.25f..1.41f) sin(PI.toFloat() * (c - 1.25f) / 0.16f) else 0f
        pose.eyeOpen = 1f - blink
    }

    private fun quack(c: Float, at: Float): Float = if (c > at && c < at + 0.28f) sin(PI.toFloat() * (c - at) / 0.28f) else 0f

    /** 1 at [at], fading with [rate] after it, 0 before. */
    private fun pulse(t: Float, at: Float, rate: Float): Float = if (t < at) 0f else exp(-rate * (t - at))
}
