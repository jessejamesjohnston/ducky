package com.merrimentlabs.ducky

import android.view.Display
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.merrimentlabs.ducky.ui.AppStyle
import com.merrimentlabs.ducky.ui.pond.ArrivalLeaves
import com.merrimentlabs.ducky.ui.pond.ArrivalScene
import com.merrimentlabs.ducky.ui.pond.ArrivalStage
import com.merrimentlabs.ducky.ui.pond.PondColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The arrival's first moment, and an answered ring's picture on its way out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-mdpi")
class ArrivalSceneTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test
    fun `it covers the whole window while it fades, then is gone`() {
        rule.manualClock()
        var size = IntSize.Zero
        var gone = false
        rule.setContent {
            Box(Modifier.size(300.dp, 600.dp)) {
                val colors = PondColors.from(TimerStore.DEFAULT_SEED, AppStyle.MOUNTAIN_VIEW, false, false, MaterialTheme.colorScheme)
                ArrivalLeaves(ArrivalStage(1L), colors, onGone = { gone = true }, Modifier.onSizeChanged { size = it })
            }
        }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(IntSize(300, 600), size)
        assertFalse(gone)
        rule.mainClock.advanceTimeBy(400)
        assertTrue(gone)
    }

    @Test
    fun `on a dark screen the arrival waits to be seen, but not forever`() {
        rule.manualClock()
        val display = rule.activity.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        shadowOf(display).setState(Display.STATE_OFF)
        val stage = ArrivalStage(1L)
        rule.setContent {
            val colors = PondColors.from(TimerStore.DEFAULT_SEED, AppStyle.MOUNTAIN_VIEW, false, false, MaterialTheme.colorScheme)
            ArrivalScene(stage, colors, reducedMotion = false, Modifier.size(300.dp, 600.dp))
        }
        rule.mainClock.advanceTimeBy(800)
        assertEquals("nothing has played yet", 0f, stage.seconds, 0f)
        rule.mainClock.advanceTimeBy(1_200)
        assertTrue("a screen that never says it is lit still gets its duck", stage.seconds > 0f)
    }

    @Test
    fun `lit, it starts at once`() {
        rule.manualClock()
        val stage = ArrivalStage(1L)
        rule.setContent {
            val colors = PondColors.from(TimerStore.DEFAULT_SEED, AppStyle.MOUNTAIN_VIEW, false, false, MaterialTheme.colorScheme)
            ArrivalScene(stage, colors, reducedMotion = false, Modifier.size(300.dp, 600.dp))
        }
        rule.mainClock.advanceTimeBy(300)
        assertTrue("${stage.seconds}", stage.seconds > 0.2f)
    }
}
