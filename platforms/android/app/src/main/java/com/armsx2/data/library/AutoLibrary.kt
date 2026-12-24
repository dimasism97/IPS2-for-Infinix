// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.data.library

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.storage.StorageManager
import com.armsx2.BiosInfo
import com.armsx2.BuildConfig
import com.armsx2.arcade.Arcade
import com.armsx2.EmuState
import com.armsx2.runtime.MainActivityRuntime
import kr.co.iefriends.pcsx2.NativeApp
import java.io.File
import java.util.zip.ZipInputStream

/**
 * The library's "Whole phone" folder: instead of the player picking folders, every drive is looked
 * through and whatever is a PlayStation 2 game is in the library, wherever it was downloaded or
 * copied to.
 *
 * It is one entry in the list of game folders ([FOLDER]), beside any folder picked by hand, so it is
 * added, removed and remembered like one. It needs All files access, and does nothing without it.
 *
 * A picked folder lists every file with a disc's extension; a whole phone cannot, as a `.bin` or an
 * `.iso` there is usually something else. So here a file counts only once it has been read and found
 * to be a PlayStation disc ([GameLibraryRepository]). [LibraryProbeCache] keeps each answer, which is
 * what makes looking again each time the app opens cheap.
 */
object AutoLibrary {
    /** Stands in the list of game folders for the whole phone. Not a path, so nothing opens it. */
    const val FOLDER = "armsx2-auto:phone"

    /** Where games shared to the app or unpacked by it go: visible in any file manager, and kept
     *  when the app is removed. */
    const val IMPORT_FOLDER_NAME = "PS2 Games"

    /** Disc images looked at. ELFs are left out: a phone has program files that are no game, and an
     *  arcade game's loose files are only told apart inside a folder picked for them. */
    val extensions = setOf("iso", "chd", "cso", "zso", "gz", "bin", "mdf", "img", "nrg", "dump", M3uPlaylist.EXTENSION)

    /** Smaller than any PS2 disc image, compressed ones included. */
    private const val MIN_GAME_BYTES = 2L * 1024 * 1024

    private const val MAX_DEPTH = 12

    /** At the top of a drive: Android's own folders, and those that hold only media. */
    private val SKIPPED_AT_ROOT = setOf(
        "android", "dcim", "pictures", "movies", "music", "ringtones", "alarms", "notifications",
        "podcasts", "audiobooks", "recordings", "lost.dir", "system volume information",
    )

    fun granted(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

    /** Whether this build can ask for All files access (the Play build may not). */
    val offered: Boolean get() = BuildConfig.STORAGE_ALL_FILES && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun isOn(directories: List<String> = MainActivityRuntime.romsDirs.value): Boolean = FOLDER in directories

    /** The phone's storage, and any SD card or USB drive in it. */
    fun roots(context: Context): List<File> {
        if (!granted()) return emptyList()
        val volumes = runCatching {
            context.getSystemService(StorageManager::class.java).storageVolumes
                .filter { it.state == Environment.MEDIA_MOUNTED }
                .mapNotNull { it.directory }
        }.getOrDefault(emptyList())
        return volumes.ifEmpty { listOf(Environment.getExternalStorageDirectory()) }.filter { it.isDirectory }
    }

    fun importFolder(): File = File(Environment.getExternalStorageDirectory(), IMPORT_FOLDER_NAME)

    /** Whether to stay out of a folder called [name], [depth] folders below the top of its drive. */
    internal fun skips(name: String, depth: Int): Boolean =
        name.startsWith(".") || (depth == 0 && name.lowercase() in SKIPPED_AT_ROOT)

    /** Whether a file could be a game, before it is read. A playlist is a few lines of text. */
    internal fun mayBeGame(name: String, length: Long): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (name.startsWith(".") || extension !in extensions) return false
        return extension == M3uPlaylist.EXTENSION || length >= MIN_GAME_BYTES
    }

    /** Every file below [root] that [accept] takes, given its name and size. */
    internal fun walk(root: File, accept: (String, Long) -> Boolean, visit: (File) -> Unit) {
        fun look(directory: File, depth: Int) {
            for (file in directory.listFiles() ?: return) {
                if (file.isDirectory) {
                    if (depth < MAX_DEPTH && !skips(file.name, depth)) look(file, depth + 1)
                } else if (accept(file.name, file.length())) {
                    visit(file)
                }
            }
        }
        look(root, 0)
    }

    // ----- looking again -----

    private const val LOOK_AGAIN_MS = 20_000L
    private var lastLookAt = 0L

    /** The app has come in front: a game copied to the phone meanwhile should be in the library.
     *  The library looks the next time it is on screen, which is at once unless a game is running. */
    fun onAppOpened() {
        if (!MainActivityRuntime.setupComplete.value || !isOn() || !granted()) return
        if (MainActivityRuntime.eState.value != EmuState.STOPPED) return
        val now = SystemClock.elapsedRealtime()
        if (lastLookAt != 0L && now - lastLookAt < LOOK_AGAIN_MS) return
        lastLookAt = now
        LibraryRefresh.request()
    }

    /** The library's folders with the whole phone added, first. */
    fun added(directories: List<String>): List<String> =
        if (FOLDER in directories) directories else listOf(FOLDER) + directories

    // ----- the BIOS -----

    data class FoundBios(val file: File, val info: BiosInfo)

    // A PS2 BIOS dump is 4 MB; the few that are padded or cut are well inside this.
    private val BIOS_BYTES = 1L * 1024 * 1024..16L * 1024 * 1024
    private val BIOS_EXTENSIONS = setOf("bin", "rom", "rom0", "bios", "")
    private const val MAX_BIOS_ZIP_BYTES = 128L * 1024 * 1024
    private val BIOS_ZIP_NAME = Regex("""bios|scph|ps2""", RegexOption.IGNORE_CASE)

    internal fun mayBeBios(name: String, length: Long): Boolean =
        !name.startsWith(".") && length in BIOS_BYTES && name.substringAfterLast('.', "").lowercase() in BIOS_EXTENSIONS

    /** A zip is only opened when its name says BIOS: opening every one on the phone would be slow. */
    internal fun mayBeBiosZip(name: String, length: Long): Boolean =
        name.endsWith(".zip", ignoreCase = true) && length in 1..MAX_BIOS_ZIP_BYTES && BIOS_ZIP_NAME.containsMatchIn(name)

    /**
     * Looks for the player's own PS2 BIOS on the phone and copies each one found to where the core
     * reads them. Returns them newest version first, so the first is the one to start with. An
     * arcade board's BIOS starts no PS2 disc and is left out. Slow: call it off the main thread.
     */
    fun findBioses(context: Context): List<FoundBios> {
        val target = MainActivityRuntime.internalBiosDir(context).apply { mkdirs() }
        val found = LinkedHashMap<String, FoundBios>()
        fun take(file: File) {
            val info = biosInfo(file) ?: return
            if (Arcade.isArcadeBios(info)) return
            val copy = if (file.parentFile?.canonicalPath == target.canonicalPath) file else storeBios(file, target) ?: return
            found.putIfAbsent(copy.name, FoundBios(copy, info))
        }
        target.listFiles()?.filter { it.isFile && mayBeBios(it.name, it.length()) }?.forEach(::take)
        for (root in roots(context)) {
            walk(root, { name, length -> mayBeBios(name, length) || mayBeBiosZip(name, length) }) { file ->
                runCatching {
                    if (file.name.endsWith(".zip", ignoreCase = true)) biosesInZip(file, target, ::take) else take(file)
                }
            }
        }
        return found.values.sortedByDescending { it.info.version }
    }

    fun biosInfo(file: File): BiosInfo? = runCatching {
        NativeApp.getBiosInfoFromFd(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd())
    }.getOrNull()

    private fun biosesInZip(zip: File, target: File, take: (File) -> Unit) {
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = entry.name.substringAfterLast('/')
                if (entry.isDirectory || name.substringAfterLast('.', "").lowercase() !in BIOS_EXTENSIONS) continue
                val unpacked = File(target, ".${safeName(name)}.unpack")
                try {
                    // Its size may be missing from the zip, so the copy is what is limited and measured.
                    unpacked.outputStream().use { out -> copyAtMost(input, out, BIOS_BYTES.last) }
                    if (unpacked.length() !in BIOS_BYTES || biosInfo(unpacked) == null) continue
                    val named = File(target, safeName(name))
                    if (named.exists() || unpacked.renameTo(named)) take(named)
                } finally {
                    unpacked.delete()
                }
            }
        }
    }

    /** Copies [source] into [target] under a name the core can open. Null when it could not be. */
    fun storeBios(source: File, target: File): File? {
        val copy = File(target, safeName(source.name))
        if (copy.length() == source.length() && copy.length() > 0) return copy
        val partial = File(target, ".${copy.name}.import")
        return runCatching {
            source.copyTo(partial, overwrite = true)
            if (copy.exists()) copy.delete()
            check(partial.renameTo(copy))
            copy
        }.getOrElse {
            partial.delete()
            null
        }
    }

    internal fun safeName(name: String): String = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "bios.bin" }

    /** Copies [input] until it ends or has given one byte more than [limit], enough to tell it is too long. */
    private fun copyAtMost(input: java.io.InputStream, output: java.io.OutputStream, limit: Long) {
        val buffer = ByteArray(64 * 1024)
        var left = limit + 1
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (read < 0) return
            output.write(buffer, 0, read)
            left -= read
        }
    }
}
