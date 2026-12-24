// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.theme

import com.armsx2.config.FakeSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

/** The console look arrives once over an older install's theme and layout, then keeps out of the way. */
class ConsoleLookTest {
    private val prefs = FakeSharedPreferences()

    private fun choose(theme: String, layout: String) =
        prefs.edit().putString("ui.theme.mode", theme).putString(ConsoleLook.LayoutKey, layout).apply()

    private fun chosen() = prefs.getString("ui.theme.mode", null) to prefs.getString(ConsoleLook.LayoutKey, null)

    @Test
    fun anOlderInstallGetsTheNewLookOnceAndLaterChoicesStay() {
        choose("Black", "List")
        ConsoleLook.introduce(prefs, upstream = false)
        assertEquals(null to null, chosen())

        choose("Red", "Grid")
        ConsoleLook.introduce(prefs, upstream = false)
        assertEquals("Red" to "Grid", chosen())
    }

    @Test
    fun armsx2sOwnBuildIsLeftAlone() {
        choose("Black", "List")
        ConsoleLook.introduce(prefs, upstream = true)
        assertEquals("Black" to "List", chosen())
    }
}
