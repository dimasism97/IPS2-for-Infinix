// SPDX-FileCopyrightText: 2026 ARMSX2 Contributors
// SPDX-License-Identifier: GPL-3.0+

package com.armsx2.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.armsx2.i18n.str
import com.armsx2.input.GtTriggers
import com.armsx2.input.GtTriggers.Side
import kotlinx.coroutines.delay

/** On-screen buttons, GT Trigger or both, and what each trigger presses. In the Controls settings
 *  and the in-game menu. */
@Composable
internal fun GtTriggerSection() {
    GtTriggers.ensureLoaded()
    CollapsibleSection(str("pad.gt.section"), initiallyExpanded = false) {
        HelpText(str("pad.gt.help"))
        SegmentedRow(
            label = str("pad.gt.mode.label"),
            options = listOf(str("pad.gt.mode.off"), str("pad.gt.mode.both"), str("pad.gt.mode.replace")),
            selectedIndex = GtTriggers.mode.intValue,
            description = str("pad.gt.mode.description"),
            onChange = { GtTriggers.setMode(it) },
        )
        if (!GtTriggers.enabled) return@CollapsibleSection
        TargetRow(Side.LEFT, str("pad.gt.left.label"))
        TargetRow(Side.RIGHT, str("pad.gt.right.label"))
        ToggleRow(
            str("pad.gt.markers.label"),
            GtTriggers.showMarkers.value,
            description = str("pad.gt.markers.description"),
        ) { GtTriggers.setShowMarkers(it) }
        SettingsDivider()
        DetectRow(Side.LEFT, str("pad.gt.detect.left"))
        DetectRow(Side.RIGHT, str("pad.gt.detect.right"))
    }
}

@Composable
private fun TargetRow(side: Side, label: String) {
    val codes = listOf(0) + GtTriggers.choices.map { it.first }
    SegmentedGridRow(
        label = label,
        options = listOf(str("pad.gt.none")) + GtTriggers.choices.map { it.second },
        selectedIndex = codes.indexOf(GtTriggers.target(side)).coerceAtLeast(0),
        columns = 5,
        onChange = { GtTriggers.setTarget(side, codes[it]) },
    )
}

@Composable
private fun DetectRow(side: Side, label: String) {
    val listening = GtTriggers.capture.value == side
    var heardNothing by remember { mutableStateOf(false) }
    if (listening) {
        LaunchedEffect(Unit) {
            delay(LISTEN_MS)
            heardNothing = true
            GtTriggers.capture.value = null
        }
        // Leaving the screen stops it, or the next key pressed anywhere would be taken.
        DisposableEffect(Unit) {
            onDispose { if (GtTriggers.capture.value == side) GtTriggers.capture.value = null }
        }
    }
    DescribedActionRow(
        controllerId = "gt-detect-${side.name}",
        label = label,
        description = when {
            listening -> str("pad.gt.detect.listening")
            GtTriggers.hasKey(side) -> str("pad.gt.detect.found")
            heardNothing -> str("pad.gt.detect.nothing")
            else -> str("pad.gt.detect.idle")
        },
    ) {
        heardNothing = false
        when {
            listening -> GtTriggers.capture.value = null
            GtTriggers.hasKey(side) -> GtTriggers.clearKey(side)
            else -> GtTriggers.capture.value = side
        }
    }
}

private const val LISTEN_MS = 10_000L
