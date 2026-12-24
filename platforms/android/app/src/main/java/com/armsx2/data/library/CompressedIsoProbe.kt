// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.data.library

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/**
 * Finds the serial inside a CSO or ZSO image, which the core's own probe does not read. The same
 * formats hold PSP games, far more often on a phone than PS2 ones, so the extension alone says
 * nothing; the disc's SYSTEM.CNF does.
 *
 * Both are the disc in blocks (2 KB as a rule) with a table of where each one starts. CSO packs a
 * block with deflate, ZSO with LZ4; a table entry's top bit marks one stored as it is.
 */
internal object CompressedIsoProbe {
    private const val CSO = 0x4F534943 // "CISO"
    private const val ZSO = 0x4F53495A // "ZISO"
    private const val HEADER_BYTES = 24
    private const val SECTOR = 2048
    private const val STORED = 0x80000000L
    private val SERIAL = Regex("""([A-Z]{4})_(\d{3})\.(\d{2})""", RegexOption.IGNORE_CASE)

    /** "ps2:SLUS-20312", "ps1:SLUS-00594", or null when [file] is not a PlayStation or PS2 disc. */
    fun probe(file: File): String? = runCatching {
        RandomAccessFile(file, "r").use { raf -> Image.open(raf)?.let(::serialIn) }
    }.getOrNull()

    private fun serialIn(image: Image): String? {
        // The disc's description: "CD001" one byte in, and the root folder's record at 156.
        val volume = image.read(16L * SECTOR, SECTOR) ?: return null
        if (String(volume, 1, 5, Charsets.US_ASCII) != "CD001") return null
        val cnf = findInRoot(image, le32(volume, 156 + 2), le32(volume, 156 + 10).toInt(), "SYSTEM.CNF") ?: return null
        val text = String(image.read(cnf.first * SECTOR, cnf.second.coerceAtMost(4096)) ?: return null, Charsets.ISO_8859_1)
        return serialFromCnf(text)
    }

    /** From the text of SYSTEM.CNF: `BOOT2 = cdrom0:\SLUS_203.12;1` on a PS2 disc, `BOOT = ...` on a PS1 one. */
    internal fun serialFromCnf(text: String): String? {
        val (platform, at) = text.indexOf("BOOT2").takeIf { it >= 0 }?.let { "ps2" to it }
            ?: text.indexOf("BOOT").takeIf { it >= 0 }?.let { "ps1" to it } ?: return null
        val (letters, three, two) = SERIAL.find(text.substring(at).lineSequence().first())?.destructured ?: return null
        return "$platform:${letters.uppercase()}-$three$two"
    }

    /** Where [name] is, as its first sector and length, from the root folder at [sector]. */
    private fun findInRoot(image: Image, sector: Long, length: Int, name: String): Pair<Long, Int>? {
        val folder = image.read(sector * SECTOR, length.coerceIn(0, 64 * SECTOR)) ?: return null
        var at = 0
        while (at + 33 < folder.size) {
            val size = folder[at].toInt() and 0xFF
            // Records do not cross a sector: the rest of this one is empty.
            if (size == 0) {
                at = (at / SECTOR + 1) * SECTOR
                continue
            }
            val nameLength = folder[at + 32].toInt() and 0xFF
            if (at + 33 + nameLength > folder.size) return null
            val found = String(folder, at + 33, nameLength, Charsets.US_ASCII).substringBefore(';')
            if (found.equals(name, ignoreCase = true)) return le32(folder, at + 2) to le32(folder, at + 10).toInt()
            at += size
        }
        return null
    }

    private fun le32(bytes: ByteArray, at: Int): Long =
        ByteBuffer.wrap(bytes, at, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

    private class Image(
        private val raf: RandomAccessFile, private val lz4: Boolean, private val size: Long,
        private val blockSize: Int, private val shift: Int,
    ) {
        fun read(offset: Long, length: Int): ByteArray? {
            if (offset < 0 || length <= 0 || offset + length > size) return null
            val out = ByteArray(length)
            var done = 0
            while (done < length) {
                val at = offset + done
                val block = block(at / blockSize) ?: return null
                val from = (at % blockSize).toInt()
                val count = minOf(length - done, block.size - from)
                if (count <= 0) return null
                block.copyInto(out, done, from, from + count)
                done += count
            }
            return out
        }

        private fun block(index: Long): ByteArray? {
            val table = ByteArray(8)
            raf.seek(HEADER_BYTES + index * 4)
            raf.readFully(table)
            val entry = le32(table, 0)
            val start = (entry and STORED.inv()) shl shift
            val end = (le32(table, 4) and STORED.inv()) shl shift
            val expected = minOf(blockSize.toLong(), size - index * blockSize).toInt()
            // The next block may start a little later than this one ends, so the length is an upper bound.
            val packed = ByteArray((end - start).coerceIn(0, blockSize * 2L + 64).toInt())
            raf.seek(start)
            val got = raf.read(packed)
            if (got <= 0) return null
            if (entry and STORED != 0L) return packed.copyOf(minOf(got, expected))
            return if (lz4) unpackLz4(packed, got, expected) else inflate(packed, got, expected)
        }

        companion object {
            fun open(raf: RandomAccessFile): Image? {
                val header = ByteArray(HEADER_BYTES)
                if (raf.length() < HEADER_BYTES) return null
                raf.readFully(header)
                val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val magic = fields.getInt(0)
                if (magic != CSO && magic != ZSO) return null
                // Version 2 of CSO marks its blocks another way, and nothing makes PS2 images in it.
                if (header[20].toInt() > 1) return null
                val blockSize = fields.getInt(16)
                if (blockSize !in SECTOR..(1 shl 20)) return null
                return Image(raf, magic == ZSO, fields.getLong(8), blockSize, header[21].toInt() and 0x1F)
            }
        }
    }

    private fun inflate(packed: ByteArray, length: Int, expected: Int): ByteArray? {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(packed, 0, length)
            val out = ByteArray(expected)
            var done = 0
            while (done < expected) {
                val count = inflater.inflate(out, done, expected - done)
                if (count == 0) break
                done += count
            }
            out.takeIf { done == expected }
        } finally {
            inflater.end()
        }
    }

    /** One raw LZ4 block, unpacked to [expected] bytes. Bytes after its end are left alone. */
    internal fun unpackLz4(packed: ByteArray, length: Int, expected: Int): ByteArray? {
        val out = ByteArray(expected)
        var from = 0
        var to = 0
        fun more(start: Int): Int {
            var total = start
            if (start == 15) {
                do {
                    if (from >= length) return -1
                    val b = packed[from++].toInt() and 0xFF
                    total += b
                } while (b == 255)
            }
            return total
        }
        while (from < length && to < expected) {
            val token = packed[from++].toInt() and 0xFF
            val literals = more(token shr 4)
            if (literals < 0 || from + literals > length || to + literals > expected) return null
            packed.copyInto(out, to, from, from + literals)
            from += literals
            to += literals
            if (to == expected) break
            if (from + 2 > length) return null
            val back = (packed[from].toInt() and 0xFF) or ((packed[from + 1].toInt() and 0xFF) shl 8)
            from += 2
            val copied = more(token and 15)
            if (copied < 0 || back == 0 || back > to || to + copied + 4 > expected) return null
            // Byte by byte: a copy may read what it is writing.
            repeat(copied + 4) {
                out[to] = out[to - back]
                to++
            }
        }
        return out.takeIf { to == expected }
    }
}
