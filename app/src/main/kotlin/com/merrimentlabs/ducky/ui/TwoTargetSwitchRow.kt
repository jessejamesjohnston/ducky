package com.merrimentlabs.ducky.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A settings row with two targets, as Android's own Settings draws its Wi-Fi and Bluetooth rows:
 * the row does one thing when pressed, and a switch at its far end, behind a thin vertical divider,
 * does another (the updates row: the row checks now, the switch turns on the weekly check).
 *
 * - The row: icon, [title] and [subtitle] in the normal text column; pressing it anywhere but the
 *   switch calls [onClick]. A screen reader hears it as one button, "[title], [subtitle]", and
 *   hears a new [subtitle] when it changes.
 * - The switch: its own focus stop, labeled [switchLabel] with its state, since it has no visible
 *   label of its own; the subtitle says what it does. Its drawn end edge lines up with the drawn
 *   end of the other rows' open-in-browser arrows.
 * - Each target is at least 48dp each way and draws its own focus ring; the keyboard reaches the
 *   row, then the switch. The arrangement is the same at every width: only the title and subtitle
 *   wrap. Relative placement, so a right-to-left layout mirrors it.
 */
@Composable
internal fun TwoTargetSwitchRow(
    icon: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchLabel: String,
    modifier: Modifier = Modifier,
    // Focus wiring from the page (the message bar's place in the Tab order); before each target's focusable.
    rowFocus: Modifier = Modifier,
    switchFocus: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    // The switch's track fills its box, so the box ends where the link arrows' ink ends, not their box.
    val end = SettingsMetrics.ROW_END_BEFORE_ICON + SettingsMetrics.LINK_ARROW_INK_INSET
    Row(modifier.fillMaxWidth().padding(end = end), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = SettingsMetrics.ROW_MIN_HEIGHT)
                .then(rowFocus)
                .focusRing(RectangleShape, focusRingColor())
                .clickable(role = Role.Button, onClick = onClick)
                // One phrase for the whole row; a changed subtitle is read out.
                .clearAndSetSemantics {
                    contentDescription = "$title, $subtitle"
                    role = Role.Button
                    liveRegion = LiveRegionMode.Polite
                }
                .padding(start = SettingsMetrics.ROW_SIDE, end = 12.dp, top = SettingsMetrics.ROW_VERTICAL, bottom = SettingsMetrics.ROW_VERTICAL),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.padding(end = SettingsMetrics.ICON_GAP).size(24.dp)
            )
            Column {
                RowTitle(title)
                RowSubtitle(subtitle)
            }
        }
        Box(Modifier.width(1.dp).height(32.dp).background(scheme.outline))
        Spacer(Modifier.width(12.dp))
        // The 48dp target, its ring and its label sit on the box; the switch inside only draws.
        Box(
            Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .then(switchFocus)
                .focusRing(RoundedCornerShape(24.dp), focusRingColor())
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .semantics { contentDescription = switchLabel },
            contentAlignment = Alignment.Center
        ) {
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = scheme.primary, checkedThumbColor = scheme.onPrimary)
            )
        }
    }
}
