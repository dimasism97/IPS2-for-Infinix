// SPDX-FileCopyrightText: 2026 ARMSX2 Contributors
// SPDX-License-Identifier: GPL-3.0+

package com.armsx2.input

import android.view.KeyEvent
import com.armsx2.ui.touch.TouchButtonId
import com.armsx2.ui.touch.TouchLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GtTriggersTest {
    private var time = 0L
    private val pending = mutableListOf<Pair<Long, Runnable>>()
    private val sent = mutableListOf<String>()
    private val presses = GtTriggerPresses(
        now = { time },
        post = { delay, task -> pending.add(time + delay to task) },
        cancel = { task -> pending.removeAll { it.second === task } },
        send = { owner, code, down -> sent.add("$owner $code ${if (down) "down" else "up"}") },
    )

    private fun advance(ms: Long) {
        time += ms
        pending.filter { it.first <= time }.forEach { pending.remove(it); it.second.run() }
    }

    @Test fun aTapTooShortForTheGameIsHeldLongEnough() {
        presses.press("l", 102)
        advance(3)
        presses.release("l")
        assertEquals(listOf("l 102 down"), sent)
        advance(GtTriggerPresses.MIN_PRESS_MS)
        assertEquals(listOf("l 102 down", "l 102 up"), sent)
    }

    @Test fun aNormalPressIsReleasedAtOnce() {
        presses.press("l", 102)
        advance(200)
        presses.release("l")
        assertEquals(listOf("l 102 down", "l 102 up"), sent)
        assertTrue(pending.isEmpty())
    }

    @Test fun aSecondQuickTapIsItsOwnPressAndIsNotCutShort() {
        presses.press("l", 102)
        presses.release("l")
        advance(5)
        presses.press("l", 102)
        assertEquals(listOf("l 102 down", "l 102 up", "l 102 down"), sent)
        advance(100)
        assertEquals(3, sent.size)
        presses.release("l")
        assertEquals("l 102 up", sent.last())
    }

    @Test fun theButtonThatWentDownIsTheOneReleased() {
        presses.press("l", 102)
        advance(100)
        presses.press("l", 103)
        presses.release("l")
        assertEquals(listOf("l 102 down", "l 102 up"), sent)
    }

    @Test fun bothTriggersAtOnceAndReleaseAll() {
        presses.press("l", 102)
        presses.press("r", 103)
        presses.release("l")
        presses.releaseAll()
        assertEquals(setOf("l 102 up", "r 103 up"), sent.drop(2).toSet())
        advance(100)
        assertEquals(4, sent.size)
    }

    @Test fun anUnassignedTriggerDoesNothing() {
        presses.press("l", 0)
        presses.release("l")
        assertTrue(sent.isEmpty())
    }

    @Test fun keysAreToldApartByDeviceAndByScanCodeWhereThereIsNoKeyCode() {
        assertNotEquals(GtTriggers.keyToken("phone", 102, 1), GtTriggers.keyToken("pad", 102, 1))
        assertNotEquals(GtTriggers.keyToken("phone", 0, 310), GtTriggers.keyToken("phone", 0, 311))
        assertNotEquals(GtTriggers.keyToken("phone", 310, 0), GtTriggers.keyToken("phone", 0, 310))
    }

    @Test fun onlyThePhonesSpareKeysCanBeLearned() {
        assertTrue(GtTriggers.learnable(KeyEvent.KEYCODE_BUTTON_L1, 0, external = false))
        assertTrue(GtTriggers.learnable(KeyEvent.KEYCODE_UNKNOWN, 310, external = false))
        assertFalse(GtTriggers.learnable(KeyEvent.KEYCODE_UNKNOWN, 0, external = false))
        assertFalse(GtTriggers.learnable(KeyEvent.KEYCODE_BUTTON_L1, 0, external = true))
        assertFalse(GtTriggers.learnable(KeyEvent.KEYCODE_VOLUME_UP, 115, external = false))
        assertFalse(GtTriggers.learnable(KeyEvent.KEYCODE_POWER, 116, external = false))
    }

    /** A layout saved before the triggers existed gets their areas, in both orientations. */
    @Test fun theAreasCoverNoButtonThatIsOnByDefault() {
        for ((portrait, w, h) in listOf(Triple(false, 880f, 400f), Triple(true, 400f, 880f))) {
            val buttons = TouchLayout.defaultFor(portrait).buttons
            val areas = buttons.filter { it.id.kind == TouchButtonId.Kind.GTTRIGGER }
            assertEquals(2, areas.size)
            for (area in areas) for (other in buttons) {
                if (other.id == area.id || !other.enabled) continue
                val reach = (area.sizeDp + other.sizeDp) / 2
                assertTrue(
                    "${area.id} covers ${other.id}, portrait=$portrait",
                    abs(area.xFrac - other.xFrac) * w >= reach || abs(area.yFrac - other.yFrac) * h >= reach,
                )
            }
        }
    }
}
