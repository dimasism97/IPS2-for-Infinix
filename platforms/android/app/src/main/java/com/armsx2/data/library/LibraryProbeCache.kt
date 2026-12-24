// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.data.library

import java.io.File

/**
 * What reading each disc image said, kept between scans: opening one to find its serial is nearly all
 * of a scan's time, and the answer only changes when the file does. An entry is used only while the
 * file's size and modified time are what they were.
 *
 * One line per file: size, time, answer and path, split by tabs. The answer is what the probe
 * returned ("ps2:SLUS-20312"), or empty for a file that is no PlayStation disc, which is worth
 * remembering just as much. [version] is the app's: a newer one may read more formats, so its first
 * scan starts afresh.
 */
internal class LibraryProbeCache(private val file: File, private val version: Int) {
    private data class Entry(val length: Long, val modified: Long, val answer: String)

    private val known = HashMap<String, Entry>()
    private val used = HashSet<String>()
    private var changed = false

    init {
        runCatching {
            if (file.isFile) file.useLines { lines ->
                val rows = lines.iterator()
                if (!rows.hasNext() || rows.next() != header()) return@useLines
                rows.forEach { row ->
                    val parts = row.split('\t', limit = 4)
                    if (parts.size < 4) return@forEach
                    known[parts[3]] = Entry(
                        parts[0].toLongOrNull() ?: return@forEach, parts[1].toLongOrNull() ?: return@forEach, parts[2],
                    )
                }
            }
        }
    }

    private fun header() = "armsx2-probe-cache $version"

    /** The kept answer for [path], or [probe]'s, which is then kept. Null means "not a disc". */
    fun get(path: String, length: Long, modified: Long, probe: () -> String?): String? {
        used += path
        known[path]?.takeIf { it.length == length && it.modified == modified }?.let { return it.answer.ifEmpty { null } }
        val answer = probe()?.takeIf { '\t' !in it && '\n' !in it }.orEmpty()
        known[path] = Entry(length, modified, answer)
        changed = true
        return answer.ifEmpty { null }
    }

    /** Writes the cache, without the files this scan did not come across. */
    fun save() {
        val gone = known.keys.retainAll(used)
        if (!changed && !gone) return
        runCatching {
            val partial = File(file.path + ".part")
            partial.bufferedWriter().use { out ->
                out.appendLine(header())
                for ((path, e) in known) {
                    // A name with a line break in it would be read back as two rows.
                    if ('\n' !in path && '\r' !in path) out.appendLine("${e.length}\t${e.modified}\t${e.answer}\t$path")
                }
            }
            check(partial.renameTo(file))
        }
    }
}
