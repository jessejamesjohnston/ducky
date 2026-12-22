package com.merrimentlabs.ducky

import androidx.compose.ui.unit.dp
import com.merrimentlabs.ducky.ui.pond.Arrival
import com.merrimentlabs.ducky.ui.pond.DuckPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ringing screen's timeline: water, leap, landing, ring, then a celebration that never drifts. */
class ArrivalTest {
    private fun frames(from: Float, to: Float) = generateSequence(from) { it + 1f / 60f }.takeWhile { it <= to }.toList()

    @Test fun `the water comes back from nothing and settles`() {
        assertEquals(1f, Arrival.waterLeft(0f), 0f)
        assertTrue("most of it is back when the duck leaps", Arrival.waterLeft(Arrival.LAUNCH) < 0.25f)
        assertEquals(0f, Arrival.waterLeft(3f), 0.001f)
    }

    @Test fun `the duck waits under water, clears it, and lands back on it`() {
        assertTrue(Arrival.duckRise(0f) > 1f)
        val leap = frames(Arrival.LAUNCH, Arrival.LANDING)
        val peak = leap.minOf(Arrival::duckRise)
        assertEquals("the top of the leap", -0.42f, peak, 0.01f)
        assertEquals(0f, Arrival.duckRise(Arrival.LANDING), 0.001f)
        assertTrue("the splash starts as it breaks the surface", Arrival.BREACH in Arrival.LAUNCH..Arrival.LANDING)
        assertEquals(0f, Arrival.duckRise(Arrival.BREACH), 0.12f)
        // One leap: down only after up, with no jump between two frames.
        leap.zipWithNext { a, b -> assertTrue(kotlin.math.abs(Arrival.duckRise(a) - Arrival.duckRise(b)) < 0.2f) }
        assertEquals("no jolt as it starts", Arrival.duckRise(Arrival.LAUNCH - 0.001f), Arrival.duckRise(Arrival.LAUNCH), 0.02f)
    }

    @Test fun `the pond's duck dives from where it floated and is gone before the big one leaps`() {
        assertEquals("no jump from the pond's last frame", 0f, Arrival.dive(0f), 0f)
        assertEquals(0f, Arrival.divePose(0f, facing = -1f).rotation, 0f)
        frames(0f, Arrival.DIVE).map(Arrival::dive).zipWithNext { a, b -> assertTrue(b > a) }
        assertTrue("all of it is under water", Arrival.dive(Arrival.DIVE) > 1.3f)
        assertTrue(Arrival.DIVE < Arrival.LAUNCH)
        assertTrue("beak first to the left", Arrival.divePose(Arrival.DIVE, facing = -1f).rotation < -20f)
        assertTrue("beak first to the right", Arrival.divePose(Arrival.DIVE, facing = 1f).rotation > 20f)
    }

    @Test fun `answered, the big duck is under water before its picture is half gone`() {
        assertEquals(0f, Arrival.leave(0f), 0f)
        assertTrue("even from the top of the leap", Arrival.leave(0.75f) - 0.42f > 1.1f)
        assertTrue(Arrival.leave(0.5f) > 1f)
    }

    @Test fun `the timer's ring is open at the breach and closed once the duck has landed`() {
        assertEquals(0f, Arrival.ringClosed(Arrival.BREACH), 0f)
        assertEquals(1f, Arrival.ringClosed(Arrival.CELEBRATION), 0f)
        frames(0f, 2f).map(Arrival::ringClosed).zipWithNext { a, b -> assertTrue(b >= a) }
    }

    @Test fun `the duck flaps, quacks and hops for as long as the alarm rings`() {
        val pose = DuckPose()
        for (start in listOf(Arrival.CELEBRATION, 600f * Arrival.BEAT + Arrival.CELEBRATION)) {
            var wing = 0f; var beak = 0f; var hop = 0f; var echo = -1f
            for (t in frames(start, start + 2f * Arrival.BEAT)) {
                Arrival.pose(t, still = false, pose)
                wing = maxOf(wing, pose.wing); beak = maxOf(beak, pose.beak)
                hop = minOf(hop, Arrival.duckRise(t)); echo = maxOf(echo, Arrival.echo(t))
                assertTrue("eye ${pose.eyeOpen}", pose.eyeOpen in 0f..1f)
                assertTrue("rotation ${pose.rotation}", kotlin.math.abs(pose.rotation) < 25f)
            }
            assertTrue("wings $wing", wing > 0.8f)
            assertTrue("beak $beak", beak > 0.9f)
            assertTrue("hop $hop", hop < -0.25f)
            assertTrue("the ring's echo spreads", echo > 0.9f)
        }
        assertEquals("the first burst has no hop", 0, Arrival.burst(Arrival.CELEBRATION) % 2)
    }

    @Test fun `every ring and echo has faded before the next one starts`() {
        for (spread in listOf(Arrival::echo, { t: Float -> Arrival.ripple(t, 0) }, { t: Float -> Arrival.ripple(t, 1) })) {
            // Smaller than a frame ago means it went back to the start or away (-1): only once it had faded.
            frames(0f, 12f).zipWithNext { a, b ->
                if (spread(b) < spread(a)) assertTrue("cut short at $a: ${spread(a)}", spread(a) > 0.95f)
            }
        }
    }

    @Test fun `without animations the duck stands in one glad pose`() {
        val a = DuckPose().also { Arrival.pose(0f, still = true, it) }
        val b = DuckPose().also { Arrival.pose(9.3f, still = true, it) }
        assertEquals(listOf(a.wing, a.beak, a.rotation, a.eyeOpen), listOf(b.wing, b.beak, b.rotation, b.eyeOpen))
        assertTrue(a.wing > 0.5f && a.beak > 0.3f)
    }

    @Test fun `the words and the buttons grow with the window, and the buttons pair up where height is short`() {
        val phone = ringingSize(412.dp, 915.dp)
        val tablet = ringingSize(1280.dp, 800.dp)
        val split = ringingSize(412.dp, 420.dp)
        assertTrue(tablet.headline > phone.headline && tablet.actionHeight > phone.actionHeight)
        assertEquals(1.6f, tablet.status, 0.1f)
        assertTrue(!phone.actionsSideBySide && tablet.actionsSideBySide && split.actionsSideBySide)
        assertTrue("a headline never takes the duck's room", split.headline <= 420.dp * 0.17f)
    }
}
