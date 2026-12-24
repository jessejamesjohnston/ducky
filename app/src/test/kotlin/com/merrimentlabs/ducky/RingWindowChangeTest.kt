package com.merrimentlabs.ducky

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.merrimentlabs.ducky.ui.FittedText
import com.merrimentlabs.ducky.ui.TimerTheme
import com.merrimentlabs.ducky.ui.pond.ArrivalStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * A window that changes under a ringing alarm: the screen must end up as it is when it opens in the
 * new window. The composition lives through every change here, as it does on a device whenever
 * Android resizes the window without starting the activity again (a foldable, a dragged divider, a
 * laptop window).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1400dp-h1400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RingWindowChangeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private data class Window(val width: Dp, val height: Dp, val density: Float = 1f)

    private val windows = mapOf(
        "a foldable, closed" to Window(411.dp, 960.dp),
        "the same, on a sharper outer screen" to Window(411.dp, 960.dp, density = 1.4f),
        "half folded" to Window(860.dp, 470.dp),
        "unfolded" to Window(860.dp, 954.dp),
        "unfolded and turned" to Window(954.dp, 860.dp),
        "half of it, in split screen" to Window(424.dp, 954.dp),
        "a phone on its side" to Window(891.dp, 411.dp),
        "a tablet" to Window(1280.dp, 800.dp),
        "the smallest window" to Window(320.dp, 320.dp),
    )

    private var window by mutableStateOf(windows.values.first())
    private var opened by mutableIntStateOf(0)
    private lateinit var stage: ArrivalStage

    /** The height of a text's first line as drawn: it follows the size the text was fitted to. */
    private fun SemanticsNodeInteraction.lineHeight(): Float {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().run { getLineBottom(0) - getLineTop(0) }
    }

    /** Everything whose size or place follows the window: the words, both answers and the duck's room. */
    private fun picture(): Map<String, Any> {
        rule.pump(3)
        val headline = rule.onNodeWithText("Time's up")
        val stop = rule.onNodeWithContentDescription("Stop alarm", useUnmergedTree = true)
        val extend = rule.onNodeWithContentDescription("Add one more minute", useUnmergedTree = true)
        return mapOf(
            "headline" to headline.lineHeight(),
            "headline's place" to headline.fetchSemanticsNode().boundsInRoot,
            "status line" to rule.onNodeWithText("5:00 timer", substring = true).lineHeight(),
            "+1 min" to extend.lineHeight(),
            "+1 min's place" to extend.fetchSemanticsNode().boundsInRoot,
            "Stop" to stop.lineHeight(),
            "Stop's place" to stop.fetchSemanticsNode().boundsInRoot,
            "the duck's room" to listOf(stage.top, stage.bottom, stage.floor),
        )
    }

    @Test
    fun `after any change of window the ring looks as if it had started there`() {
        rule.manualClock()
        val ring = TimerState(0L, totalMillis = 5 * 60_000L, ringingSinceMillis = System.currentTimeMillis(), pausedRemainingMillis = 0L)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(window.density)) {
                key(opened) {
                    TimerTheme {
                        Box(Modifier.requiredSize(window.width, window.height)) {
                            stage = remember { ArrivalStage(ring.ringingSinceMillis) }
                            RingingScreen(ring, TimerStore.DEFAULT_SEED, highContrast = false, stage = stage)
                        }
                    }
                }
            }
        }
        val openedThere = windows.mapValues { (_, it) ->
            window = it
            opened++
            picture()
        }
        for ((before, a) in windows) for ((after, b) in windows) {
            window = a
            picture()
            window = b
            assertEquals("$before, then $after", openedThere[after], picture())
        }
    }

    @Test
    fun `a fitted text follows its room both ways when only the height changes`() {
        var height by mutableStateOf(60.dp)
        rule.setContent {
            Box(Modifier.requiredSize(400.dp, height)) { FittedText("3:00", TextStyle(), smallest = 10.sp, largest = 120.sp) }
        }
        fun drawn(): Float {
            rule.waitForIdle()
            return rule.onNodeWithText("3:00").lineHeight()
        }
        val short = drawn()
        height = 300.dp
        val tall = drawn()
        assertTrue("$short, then $tall", tall > 2 * short)
        height = 60.dp
        assertEquals(short, drawn())
        height = 300.dp
        assertEquals(tall, drawn())
    }

    @Test
    fun `every text that fits itself is a FittedText`() {
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.toList()
        val fitting = sources.filter { "TextAutoSize" in it.readText() }.map { it.name }
        assertEquals("Compose doesn't update a text when only its fitting range changes", listOf("FittedText.kt"), fitting)
    }

    @Test
    fun `a fitted text follows its largest size both ways, its words unchanged`() {
        var largest by mutableStateOf(40.sp)
        rule.setContent { FittedText("3:00", TextStyle(), smallest = 10.sp, largest = largest) }
        fun drawn(): Float {
            rule.waitForIdle()
            return rule.onNodeWithText("3:00").lineHeight()
        }
        val first = drawn()
        largest = 120.sp
        val grown = drawn()
        assertTrue("$first, then $grown", grown > 2 * first)
        largest = 40.sp
        assertEquals(first, drawn())
    }
}
