// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.data.library

import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SeekableByteChannel
import java.util.zip.CRC32

/**
 * Puts games shared to the app, or picked in it, into the "PS2 Games" folder: a disc image as it is,
 * and those inside a ZIP or 7z unpacked. A BIOS among them goes where the core reads them.
 *
 * Nothing here needs Android, so all of it is tested on a computer. [ImportActivity] is the screen,
 * and gives the BIOS check, which only the core can make.
 *
 * A file is written under a hidden name and renamed once it is whole, so an import that was cut
 * short never leaves half a game in the library.
 */
internal class GameImporter(
    private val folder: File,
    /** Stores a file as a BIOS if it is one, and says whether it was. The file stays the caller's. */
    private val takeBios: (File, String) -> Boolean,
    private val onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> },
    private val cancelled: () -> Boolean = { false },
    private val freeSpace: (File) -> Long = File::getUsableSpace,
) {
    enum class Status {
        IMPORTED, ALREADY_THERE, BIOS,
        /** An archive with no game in it, or a file that is none. */
        NOT_A_GAME,
        RAR, PASSWORD, DAMAGED, NO_SPACE,
        /** A 7z packed with a dictionary larger than this phone can hold. */
        TOO_MUCH_MEMORY,
        FAILED, CANCELLED,
    }

    data class Outcome(val name: String, val status: Status)

    /** A file to import. [open] gives a new channel over it each time. */
    class Source(val name: String, val open: () -> SeekableByteChannel)

    internal enum class Kind { GAME, MAYBE_BIOS, SIDECAR, OTHER }

    private class Cancelled : IOException()
    private class NoSpace : IOException()
    private class Damaged : IOException()

    fun import(source: Source): List<Outcome> = try {
        source.open().use { channel ->
            when (formatOf(channel)) {
                Format.RAR -> listOf(Outcome(source.name, Status.RAR))
                Format.ZIP -> ZipArchive(channel).use { unpack(source.name, it) }
                Format.SEVEN_Z -> SevenZArchive(channel).use { unpack(source.name, it) }
                Format.NONE -> listOf(single(source.name, channel))
            }
        }
    } catch (e: Exception) {
        listOf(Outcome(source.name, statusOf(e)))
    } catch (e: OutOfMemoryError) {
        listOf(Outcome(source.name, Status.TOO_MUCH_MEMORY))
    }

    private fun statusOf(e: Exception): Status = when (e) {
        is Cancelled -> Status.CANCELLED
        is NoSpace -> Status.NO_SPACE
        is PasswordRequiredException -> Status.PASSWORD
        is MemoryLimitException -> Status.TOO_MUCH_MEMORY
        is Damaged, is java.util.zip.ZipException, is java.io.EOFException -> Status.DAMAGED
        // The disk filled up while writing, by something else as much as by this.
        is IOException -> if (freeSpace(existing(folder)) < SPARE_BYTES / 2) Status.NO_SPACE else Status.FAILED
        else -> Status.FAILED
    }

    // ----- one file -----

    private fun single(name: String, channel: SeekableByteChannel): Outcome {
        val size = channel.size()
        channel.position(0)
        val kind = kindOf(name, size)
        if (kind == Kind.OTHER) return Outcome(name, Status.NOT_A_GAME)
        return store(folder, name, size, kind) { Channels.newInputStream(channel) }
    }

    /** Writes one file into [into], or to the BIOS folder if it turns out to be one. */
    private fun store(into: File, name: String, size: Long, kind: Kind, crc: Long = -1, open: () -> InputStream): Outcome {
        val safe = safeName(name)
        val target = freeName(into, safe, size) ?: return Outcome(safe, Status.ALREADY_THERE)
        if (freeSpace(existing(into)) < size + SPARE_BYTES) throw NoSpace()
        if (!into.isDirectory && !into.mkdirs()) throw IOException("cannot create $into")
        val partial = File(into, ".${target.name}$PARTIAL")
        try {
            copy(open(), partial, target.name, size, crc)
            if (kind == Kind.MAYBE_BIOS) {
                if (takeBios(partial, safe)) return Outcome(safe, Status.BIOS)
                // As small as a BIOS but not one: a disc image is hardly ever that small, and only these are.
                if (extensionOf(name) !in AutoLibrary.extensions || size < MIN_GAME_BYTES) return Outcome(safe, Status.NOT_A_GAME)
            }
            if (!partial.renameTo(target)) throw IOException("cannot rename $partial")
            return Outcome(target.name, Status.IMPORTED)
        } finally {
            partial.delete()
        }
    }

    private fun copy(input: InputStream, output: File, name: String, size: Long, crc: Long) {
        val sum = if (crc >= 0) CRC32() else null
        val buffer = ByteArray(COPY_BYTES)
        var done = 0L
        onProgress(name, 0, size)
        output.outputStream().use { out ->
            while (true) {
                if (cancelled()) throw Cancelled()
                val read = input.read(buffer)
                if (read < 0) break
                // More than the archive said: do not let it fill the phone.
                if (done + read > size) throw Damaged()
                out.write(buffer, 0, read)
                sum?.update(buffer, 0, read)
                done += read
                onProgress(name, done, size)
            }
        }
        if (done != size || (sum != null && sum.value != crc)) throw Damaged()
    }

    // ----- archives -----

    internal data class Item(val index: Int, val name: String, val size: Long, val crc: Long = -1)

    private interface Archive : Closeable {
        val items: List<Item>

        /** Gives each of [wanted] in the order they are in the archive: a solid 7z has only that one. */
        fun read(wanted: Set<Int>, visit: (Item, () -> InputStream) -> Unit)
    }

    private fun unpack(archiveName: String, archive: Archive): List<Outcome> {
        val kinds = archive.items.associateWith { kindOf(it.name, it.size) }.filterValues { it != Kind.OTHER }
        val games = kinds.filterValues { it != Kind.SIDECAR }
        if (games.isEmpty()) {
            val packed = archive.items.any { extensionOf(it.name) in ARCHIVES }
            // A folder of split or nested archives is as good as one it cannot read.
            return listOf(Outcome(archiveName, if (packed) Status.FAILED else Status.NOT_A_GAME))
        }
        // A cue sheet or a playlist only means something beside its discs.
        val wanted = kinds.keys.associateBy { it.index }
        // Several files belong together: keep them so.
        val into = if (wanted.size == 1) folder else File(folder, safeName(archiveName.substringBeforeLast('.')))
        val needed = kinds.keys.filter { freeName(into, safeName(it.name), it.size) != null }.sumOf { it.size }
        if (freeSpace(existing(into)) < needed + SPARE_BYTES) throw NoSpace()
        val outcomes = mutableListOf<Outcome>()
        try {
            archive.read(wanted.keys) { item, open ->
                val kind = kinds.getValue(item)
                val outcome = store(into, baseName(item.name), item.size, kind, item.crc, open)
                if (kind != Kind.SIDECAR) outcomes += outcome
            }
        } catch (e: Exception) {
            if (e is Cancelled || outcomes.isEmpty()) throw e
            // The games before the bad one are whole and stay.
            outcomes += Outcome(archiveName, statusOf(e))
        }
        return outcomes
    }

    private class ZipArchive(channel: SeekableByteChannel) : Archive {
        private val zip = ZipFile.builder().setSeekableByteChannel(channel).get()
        private val entries: List<ZipArchiveEntry> = zip.entries.toList()
        override val items = entries.mapIndexedNotNull { index, entry ->
            if (entry.isDirectory) null else Item(index, entry.name, entry.size, entry.crc)
        }

        override fun read(wanted: Set<Int>, visit: (Item, () -> InputStream) -> Unit) {
            for (item in items) {
                if (item.index !in wanted) continue
                val entry = entries[item.index]
                if (entry.generalPurposeBit.usesEncryption()) throw PasswordRequiredException(entry.name)
                visit(item) { zip.getInputStream(entry) }
            }
        }

        override fun close() = zip.close()
    }

    private class SevenZArchive(channel: SeekableByteChannel) : Archive {
        private val file = SevenZFile.builder().setSeekableByteChannel(channel)
            .setMaxMemoryLimitKiB(MAX_DICTIONARY_KIB).get()
        override val items = file.entries.mapIndexedNotNull { index, entry ->
            if (entry.isDirectory || !entry.hasStream()) null else Item(index, entry.name.orEmpty(), entry.size)
        }

        override fun read(wanted: Set<Int>, visit: (Item, () -> InputStream) -> Unit) {
            val byIndex = items.associateBy { it.index }
            val last = wanted.maxOrNull() ?: return
            for (index in 0..last) {
                file.nextEntry ?: return
                // The library checks each file's sum as it is read to its end.
                if (index in wanted) visit(byIndex.getValue(index)) { Current(file) }
            }
        }

        /** The entry the archive is at. Closing it must not close the archive. */
        private class Current(private val file: SevenZFile) : InputStream() {
            override fun read(): Int = file.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = file.read(b, off, len)
        }

        override fun close() = file.close()
    }

    internal enum class Format { ZIP, SEVEN_Z, RAR, NONE }

    companion object {
        private const val PARTIAL = ".part"
        private const val COPY_BYTES = 1 shl 20
        private const val MIN_GAME_BYTES = 2L * 1024 * 1024

        /** Left free on the phone after an import. */
        internal const val SPARE_BYTES = 200L * 1024 * 1024

        /** 7-Zip's largest preset uses 64 MB; "ultra" by hand up to 256 MB. */
        private const val MAX_DICTIONARY_KIB = 300 * 1024

        private val SIDECARS = setOf("cue", M3uPlaylist.EXTENSION)
        private val ARCHIVES = setOf("zip", "7z", "rar", "001")

        /** What a file is by its first bytes: its name may be anything by the time it is shared. */
        internal fun formatOf(channel: SeekableByteChannel): Format {
            val head = ByteBuffer.allocate(6)
            channel.position(0)
            while (head.hasRemaining() && channel.read(head) > 0) Unit
            channel.position(0)
            val b = head.array()
            fun starts(vararg bytes: Int) = head.position() >= bytes.size && bytes.indices.all { b[it] == bytes[it].toByte() }
            return when {
                starts(0x50, 0x4B, 0x03, 0x04) || starts(0x50, 0x4B, 0x05, 0x06) -> Format.ZIP
                starts(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> Format.SEVEN_Z
                starts(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> Format.RAR
                else -> Format.NONE
            }
        }

        fun isArchiveName(name: String): Boolean = extensionOf(name) in setOf("zip", "7z", "rar")

        internal fun extensionOf(name: String): String = baseName(name).substringAfterLast('.', "").lowercase()

        /** The last part of a path, whichever way its slashes lean: nothing is written outside the folder. */
        internal fun baseName(path: String): String = path.replace('\\', '/').trimEnd('/').substringAfterLast('/')

        internal fun kindOf(path: String, size: Long): Kind {
            val name = baseName(path)
            val extension = extensionOf(name)
            return when {
                // What macOS adds beside each file of a zip it makes.
                name.startsWith(".") || path.startsWith("__MACOSX/") -> Kind.OTHER
                extension in SIDECARS -> Kind.SIDECAR
                AutoLibrary.mayBeBios(name, size) -> Kind.MAYBE_BIOS
                AutoLibrary.mayBeGame(name, size) -> Kind.GAME
                else -> Kind.OTHER
            }
        }

        /** [name] without what an SD card's file system, or a hidden file's dot, does not allow. */
        internal fun safeName(name: String): String =
            baseName(name).replace(Regex("""[\x00-\x1F:*?"<>|]"""), "_").trimStart('.').trim().trimEnd('.')
                .ifBlank { "game" }

        /** Where [name] can go in [into]: beside a different file of that name, it gets a number.
         *  Null when the same file is there already. */
        internal fun freeName(into: File, name: String, size: Long): File? {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            var number = 1
            while (true) {
                val file = File(into, if (number == 1) name else "${name.substring(0, dot)} ($number)${name.substring(dot)}")
                if (!file.exists()) return file
                if (file.isFile && file.length() == size) return null
                number++
            }
        }

        private fun existing(folder: File): File = generateSequence(folder) { it.parentFile }.firstOrNull { it.exists() } ?: folder

        /** Removes what an import that was cut short left behind. */
        fun cleanUp(folder: File) {
            folder.walkTopDown().maxDepth(2)
                .filter { it.isFile && it.name.startsWith(".") && it.name.endsWith(PARTIAL) }.toList()
                .forEach { it.delete() }
        }
    }
}
