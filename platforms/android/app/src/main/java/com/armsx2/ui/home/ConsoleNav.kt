// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The rows of the console home a pad moves through, top to bottom. */
enum class ConsoleZone { Keys, Categories, Items }

/**
 * Where the selection is in the console home: a bar of categories, and one row of tiles for the
 * category chosen. Each category remembers its own tile, and both are kept by id rather than by
 * position, so a category that appears (the first game played makes Recently Played) or a scan that
 * finishes does not move the selection to something else.
 */
class ConsoleNav {
    var zone by mutableStateOf(ConsoleZone.Items)
        private set
    var key by mutableIntStateOf(0)
        private set
    var category by mutableStateOf<String?>(null)
        private set

    private var order: List<String> = emptyList()
    private var counts: Map<String, Int> = emptyMap()
    private var keyCount = 0
    private val tiles = mutableStateMapOf<String, Int>()

    val categoryIndex: Int get() = order.indexOf(category)

    /** The categories on screen now, in order, and how many tiles each one has. */
    fun sync(categories: List<Pair<String, Int>>, keys: Int) {
        val previous = order
        order = categories.map { it.first }
        counts = categories.toMap()
        keyCount = keys
        if (key >= keys) key = (keys - 1).coerceAtLeast(0)
        if (category !in counts) {
            // The one that took its place, or the first when nothing was chosen yet.
            val at = previous.indexOf(category).coerceAtLeast(0)
            category = order.getOrNull(at.coerceAtMost(order.lastIndex.coerceAtLeast(0)))
        }
        for ((id, count) in categories) {
            val at = tiles[id] ?: continue
            if (at >= count) tiles[id] = (count - 1).coerceAtLeast(0)
        }
    }

    fun tile(id: String): Int = tiles[id] ?: 0

    fun selectTile(id: String, index: Int) {
        val count = counts[id] ?: return
        if (count == 0) return
        tiles[id] = index.coerceIn(0, count - 1)
        zone = ConsoleZone.Items
    }

    fun selectCategory(id: String) {
        if (id in counts) category = id
    }

    /** The first tile again, for a row whose contents were just replaced (a search, a new sort). */
    fun rewind(id: String) {
        tiles.remove(id)
    }

    fun toItems() {
        zone = ConsoleZone.Items
    }

    /** The next category in [step]'s direction; false at either end. */
    fun turn(step: Int): Boolean {
        val at = categoryIndex
        if (at < 0) return false
        val next = (at + step).coerceIn(0, order.lastIndex)
        if (next == at) return false
        category = order[next]
        return true
    }

    /** One press of the pad. True when the selection moved. */
    fun move(dx: Int, dy: Int): Boolean {
        if (dy != 0) {
            val next = when (zone) {
                ConsoleZone.Items -> if (dy < 0) ConsoleZone.Categories else zone
                ConsoleZone.Categories ->
                    if (dy > 0) ConsoleZone.Items else if (keyCount > 0) ConsoleZone.Keys else zone
                ConsoleZone.Keys -> if (dy > 0) ConsoleZone.Categories else zone
            }
            if (next == zone) return false
            zone = next
            return true
        }
        if (dx == 0) return false
        return when (zone) {
            ConsoleZone.Categories -> turn(dx)
            ConsoleZone.Keys -> {
                val next = (key + dx).coerceIn(0, (keyCount - 1).coerceAtLeast(0))
                (next != key).also { key = next }
            }
            ConsoleZone.Items -> {
                val id = category ?: return false
                val count = counts[id] ?: 0
                if (count == 0) return false
                val at = tile(id)
                val next = (at + dx).coerceIn(0, count - 1)
                tiles[id] = next
                next != at
            }
        }
    }
}
