// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the pad goes on the console home, and that the selection holds still when the rows change. */
class ConsoleNavTest {
    private fun nav(vararg categories: Pair<String, Int>, keys: Int = 3) =
        ConsoleNav().apply { sync(categories.toList(), keys) }

    @Test
    fun startsOnTheFirstTileOfTheFirstCategory() {
        val nav = nav("recent" to 2, "games" to 5)
        assertEquals("recent", nav.category)
        assertEquals(0, nav.tile("recent"))
        assertEquals(ConsoleZone.Items, nav.zone)
    }

    @Test
    fun leftAndRightStopAtTheEndsOfTheRow() {
        val nav = nav("games" to 2)
        assertFalse(nav.move(-1, 0))
        assertTrue(nav.move(1, 0))
        assertFalse(nav.move(1, 0))
        assertEquals(1, nav.tile("games"))
    }

    @Test
    fun upGoesToTheCategoriesThenTheKeysAndDownComesBack() {
        val nav = nav("games" to 2, "settings" to 3)
        assertTrue(nav.move(0, -1))
        assertEquals(ConsoleZone.Categories, nav.zone)
        assertTrue(nav.move(1, 0))
        assertEquals("settings", nav.category)
        assertTrue(nav.move(0, -1))
        assertEquals(ConsoleZone.Keys, nav.zone)
        assertFalse(nav.move(0, -1))
        assertTrue(nav.move(1, 0))
        assertEquals(1, nav.key)
        nav.move(0, 1)
        nav.move(0, 1)
        assertEquals(ConsoleZone.Items, nav.zone)
        assertFalse(nav.move(0, 1))
    }

    @Test
    fun eachCategoryRemembersItsTile() {
        val nav = nav("games" to 5, "settings" to 3)
        nav.selectTile("games", 3)
        assertTrue(nav.turn(1))
        assertEquals(0, nav.tile("settings"))
        assertTrue(nav.turn(-1))
        assertEquals(3, nav.tile("games"))
        assertFalse(nav.turn(-1))
    }

    @Test
    fun aCategoryThatAppearsDoesNotMoveTheSelection() {
        val nav = nav("games" to 5, "settings" to 3)
        nav.selectTile("games", 2)
        nav.sync(listOf("recent" to 1, "games" to 5, "settings" to 3), 3)
        assertEquals("games", nav.category)
        assertEquals(2, nav.tile("games"))
    }

    @Test
    fun aCategoryThatGoesLeavesTheOneInItsPlace() {
        val nav = nav("recent" to 1, "games" to 5, "settings" to 3)
        nav.selectCategory("games")
        nav.sync(listOf("recent" to 1, "settings" to 3), 3)
        assertEquals("settings", nav.category)
        nav.sync(listOf("recent" to 1), 3)
        assertEquals("recent", nav.category)
    }

    @Test
    fun aRowThatShrinksKeepsTheSelectionOnIt() {
        val nav = nav("games" to 5)
        nav.selectTile("games", 4)
        nav.sync(listOf("games" to 2), 3)
        assertEquals(1, nav.tile("games"))
        nav.sync(listOf("games" to 0), 3)
        assertEquals(0, nav.tile("games"))
        assertFalse(nav.move(1, 0))
        nav.selectTile("games", 3)
        assertEquals(0, nav.tile("games"))
    }

    @Test
    fun rewindGoesBackToTheFirstTile() {
        val nav = nav("games" to 5)
        nav.selectTile("games", 4)
        nav.rewind("games")
        assertEquals(0, nav.tile("games"))
    }

    @Test
    fun nothingToShowIsNotACrash() {
        val nav = ConsoleNav()
        nav.sync(emptyList(), 0)
        assertFalse(nav.move(1, 0))
        assertFalse(nav.turn(1))
        nav.move(0, -1)
        assertFalse(nav.move(0, -1))
    }
}
