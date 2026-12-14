package com.merrimentlabs.ducky

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.merrimentlabs.ducky.ui.Leaves
import com.merrimentlabs.ducky.ui.SettingsActionRow
import com.merrimentlabs.ducky.ui.SettingsCard
import com.merrimentlabs.ducky.ui.SettingsDivider
import com.merrimentlabs.ducky.ui.TimerTheme
import com.merrimentlabs.ducky.ui.TwoTargetSwitchRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two-target row: the row does one thing, the switch another, the same at every width, mirrored right to left. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class TwoTargetSwitchRowTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val line = "Select to check now. The switch checks weekly."
    private var checked by mutableStateOf(false)
    private var presses by mutableIntStateOf(0)
    private lateinit var inputMode: InputModeManager

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                TimerTheme {
                    inputMode = LocalInputModeManager.current
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.padding(16.dp)) {
                            SettingsCard {
                                SettingsActionRow("License", "Apache License 2.0", enabled = true, icon = R.drawable.ic_license, leaves = Leaves.BROWSER) {}
                                SettingsDivider()
                                TwoTargetSwitchRow(R.drawable.ic_system_update, "Check for updates", line, { presses++ }, checked, { checked = it }, "Check weekly")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun row(): SemanticsNodeInteraction = compose.onNode(hasContentDescription("Check for updates, ", substring = true) and hasClickAction())
    private fun switch(): SemanticsNodeInteraction = compose.onNode(hasContentDescription("Check weekly") and hasClickAction())
    private fun other(): SemanticsNodeInteraction = compose.onNode(hasContentDescription("License, ", substring = true))
    private fun SemanticsNodeInteraction.box(): Rect = fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
    private fun px(dp: Float) = with(compose.density) { dp.dp.toPx() }

    @Test
    fun theRowIsAButtonThatSaysItsLineAndTheSwitchIsLabeledWithItsState() {
        show()
        val r = row().fetchSemanticsNode().config
        assertEquals(Role.Button, r.getOrNull(SemanticsProperties.Role))
        assertEquals("Check for updates, $line", r[SemanticsProperties.ContentDescription].single())
        val s = switch().fetchSemanticsNode().config
        assertEquals(Role.Switch, s.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.Off, s.getOrNull(SemanticsProperties.ToggleableState))
    }

    @Test
    fun pressingTheSwitchDoesNotCheckAndPressingTheRowDoesNotFlipTheSwitch() {
        show()
        switch().performClick()
        assertTrue(checked)
        assertEquals("the switch started no check", 0, presses)
        row().performClick()
        assertEquals(1, presses)
        assertTrue("the row left the switch as it was", checked)
    }

    @Test
    fun eachTargetIsAtLeast48Square() {
        show()
        for (target in listOf(row(), switch())) {
            val b = target.box()
            assertTrue("$b", b.width >= px(48f) - 0.5f && b.height >= px(48f) - 0.5f)
        }
    }

    @Test
    fun theKeyboardReachesTheRowThenTheSwitch() {
        show()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        row().requestFocus()
        row().assertIsFocused()
        row().performKeyInput { pressKey(Key.Tab) }
        switch().assertIsFocused()
        switch().performKeyInput { pressKey(Key.Spacebar) }
        assertTrue(checked)
        assertEquals(0, presses)
    }

    /** Same arrangement at every width: the switch on the row's line, at the far end, meeting the other rows' trailing icons. */
    private fun sameArrangement() {
        show()
        val r = row().box()
        val s = switch().box()
        val o = other().box()
        assertTrue("the switch is beside the row, not below it", s.top < r.bottom && s.bottom > r.top)
        assertTrue("the row ends before the switch", r.right <= s.left)
        // Other rows end their arrow's box 8dp in from the row's end and its ink 2.5dp further in;
        // the switch's box, which its track fills, ends at the ink.
        assertEquals("the switch's end meets the other rows' drawn arrows", o.right - px(10.5f), s.right, px(0.5f))
        assertFalse("nothing overlaps", r.overlaps(s))
    }

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun onANarrowPhone() = sameArrangement()
    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi", fontScale = 2f) fun onANarrowPhoneAt200() = sameArrangement()
    @Test @Config(qualifiers = "w800dp-h1280dp-xhdpi") fun onATablet() = sameArrangement()
    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi") fun inTheDeclaredWindow() = sameArrangement()
    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi") fun onALaptop() = sameArrangement()

    /**
     * The rightmost column inside [box] where something is drawn on the card: anything that
     * differs from the card color beside it by more than an anti-aliased fringe.
     */
    private fun inkEnd(image: android.graphics.Bitmap, box: Rect, card: Int): Int {
        fun differs(c: Int) = maxOf(
            kotlin.math.abs(android.graphics.Color.red(c) - android.graphics.Color.red(card)),
            kotlin.math.abs(android.graphics.Color.green(c) - android.graphics.Color.green(card)),
            kotlin.math.abs(android.graphics.Color.blue(c) - android.graphics.Color.blue(card)),
        ) > 64
        for (x in box.right.toInt() - 1 downTo box.left.toInt()) {
            for (y in box.top.toInt() until box.bottom.toInt()) if (differs(image.getPixel(x, y))) return x
        }
        return -1
    }

    /** The house rule compares what is drawn: the switch's track ends where the link arrows' ink ends. */
    private fun drawnEndsMeet(checkedNow: Boolean) {
        checked = checkedNow
        show()
        compose.waitForIdle()
        // captureToImage waits for a frame Robolectric never schedules here: draw the window by hand.
        val decor = compose.activity.window.decorView
        val image = android.graphics.Bitmap.createBitmap(decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { decor.draw(android.graphics.Canvas(image)) }
        val o = other().fetchSemanticsNode().boundsInWindow
        val s = switch().fetchSemanticsNode().boundsInWindow
        // The card color, from the row's own end padding, past anything drawn.
        val card = image.getPixel(o.right.toInt() - 2, o.center.y.toInt())
        val arrow = inkEnd(image, o, card)
        val track = inkEnd(image, Rect(s.left, s.top, o.right - 1f, s.bottom), card)
        assertTrue("the arrow was drawn", arrow > o.center.x)
        assertTrue("the switch was drawn", track > s.left)
        // Half a dp, but never under the one pixel a 2.5dp offset can round by at 1x.
        assertEquals("the switch's drawn end meets the arrow's (px, at ${compose.density.density}x)", arrow.toFloat(), track.toFloat(), maxOf(px(0.5f), 1f))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w360dp-h740dp-xxhdpi")
    fun theSwitchEndsWhereTheArrowsAreDrawnOff() = drawnEndsMeet(false)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w360dp-h740dp-xxhdpi")
    fun theSwitchEndsWhereTheArrowsAreDrawnOn() = drawnEndsMeet(true)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun theSwitchEndsWhereTheArrowsAreDrawnOnALaptop() = drawnEndsMeet(false)

    @Test @Config(qualifiers = "w1040dp-h700dp-mdpi")
    fun rightToLeftMirrors() {
        show(LayoutDirection.Rtl)
        assertTrue("the switch is at the left end, the row to its right", switch().box().right <= row().box().left)
    }
}
