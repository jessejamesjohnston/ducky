package com.merrimentlabs.ducky.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit

/**
 * One line of text, as large as its room allows between [smallest] and [largest], in every window
 * it is shown in.
 *
 * Compose (foundation 1.9 to 1.13) fits a text that is already on screen again only for some
 * changes, so two are helped along here. Without them a text kept the size of the window it was
 * first drawn in, on a foldable that was closed and opened again.
 * - A new range: it is left out of the comparison that decides whether to update the text. The
 *   style is compared, so [largest] is set there too, although fitting ignores it.
 * - More height at the same width: the old layout still fits, so it is kept (see [RoomHeight]).
 */
@Composable
internal fun FittedText(text: String, style: TextStyle, smallest: TextUnit, largest: TextUnit, modifier: Modifier = Modifier) {
    val room = remember { RoomHeight() }
    BasicText(
        text = text,
        style = style.copy(fontSize = largest),
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = smallest, maxFontSize = largest),
        modifier = modifier.layout { measurable, constraints ->
            // Another least width makes Compose lay the text out again. One pixel is never seen:
            // every text is wider than that.
            val leastWidth = (constraints.minWidth + room.changes(constraints.maxHeight) % 2).coerceAtMost(constraints.maxWidth)
            val placeable = measurable.measure(constraints.copy(minWidth = leastWidth))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        },
    )
}

/** Counts how often the height a text may take has changed. */
private class RoomHeight {
    private var height = -1
    private var changes = 0

    /** The number of changes so far, [now] included. */
    fun changes(now: Int): Int {
        if (now != height) {
            height = now
            changes++
        }
        return changes
    }
}
