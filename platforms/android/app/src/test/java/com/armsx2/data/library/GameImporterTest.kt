package com.armsx2.data.library

import com.armsx2.data.library.GameImporter.Kind
import com.armsx2.data.library.GameImporter.Status
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class GameImporterTest {
    @get:Rule val temp = TemporaryFolder()

    private val mb = 1024 * 1024
    private val games by lazy { File(temp.root, "PS2 Games") }
    private val game = Random(1).nextBytes(20 * mb)
    private val bios = Random(2).nextBytes(4 * mb)
    private val biosNames = mutableListOf<String>()

    private fun importer(cancelled: () -> Boolean = { false }, free: Long = Long.MAX_VALUE / 2) = GameImporter(
        folder = games,
        takeBios = { file, name -> file.readBytes().contentEquals(bios).also { if (it) biosNames += name } },
        cancelled = cancelled,
        freeSpace = { free },
    )

    private fun source(file: File, name: String = file.name) = GameImporter.Source(name) { Files.newByteChannel(file.toPath()) }

    private fun file(name: String, bytes: ByteArray) = File(temp.root, name).apply { writeBytes(bytes) }

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>) = File(temp.root, name).also { zip ->
        ZipOutputStream(zip.outputStream()).use { out ->
            entries.forEach { (path, bytes) -> out.putNextEntry(ZipEntry(path)); out.write(bytes); out.closeEntry() }
        }
    }

    private fun sevenZ(name: String, vararg entries: Pair<String, ByteArray>) = File(temp.root, name).also { file ->
        SevenZOutputFile(file).use { out ->
            entries.forEach { (path, bytes) ->
                out.putArchiveEntry(SevenZArchiveEntry().apply { this.name = path; size = bytes.size.toLong() })
                out.write(bytes)
                out.closeArchiveEntry()
            }
        }
    }

    private fun everything() = games.walkTopDown().filter { it.isFile }.map { it.relativeTo(games).path }.toSet()

    @Test fun discImageIsCopied() {
        assertEquals(listOf(Status.IMPORTED), importer().import(source(file("Game.iso", game))).map { it.status })
        assertArrayEquals(game, File(games, "Game.iso").readBytes())
        assertEquals(setOf("Game.iso"), everything())
    }

    @Test fun sameFileIsNotCopiedTwiceButAnotherOfItsNameIsKept() {
        importer().import(source(file("Game.iso", game)))
        assertEquals(Status.ALREADY_THERE, importer().import(source(file("Game.iso", game))).single().status)
        val other = game.copyOf(game.size - 2048)
        assertEquals("Game (2).iso", importer().import(source(file("Game.iso", other))).single().name)
        assertEquals(setOf("Game.iso", "Game (2).iso"), everything())
    }

    @Test fun oneGameInAZipGoesStraightIntoTheFolder() {
        val zip = zip("Game (USA).zip", "readme.txt" to ByteArray(10), "disc/Game (USA).iso" to game)
        assertEquals(Status.IMPORTED, importer().import(source(zip)).single().status)
        assertEquals(setOf("Game (USA).iso"), everything())
        assertArrayEquals(game, File(games, "Game (USA).iso").readBytes())
    }

    @Test fun formatIsReadFromTheFileNotItsName() {
        val zip = zip("a.zip", "Game.iso" to game)
        assertEquals(Status.IMPORTED, importer().import(source(zip, name = "download")).single().status)
    }

    @Test fun sevenZIsUnpacked() {
        val archive = sevenZ("Two.7z", "notes.txt" to ByteArray(99), "Disc 1.iso" to game, "x.nfo" to ByteArray(5), "Disc 2.iso" to game.reversedArray())
        assertEquals(listOf(Status.IMPORTED, Status.IMPORTED), importer().import(source(archive)).map { it.status })
        assertEquals(setOf("Two/Disc 1.iso", "Two/Disc 2.iso"), everything())
        assertArrayEquals(game.reversedArray(), File(games, "Two/Disc 2.iso").readBytes())
    }

    @Test fun cueAndItsTracksStayTogether() {
        val zip = zip("Old Game.zip", "Old Game.cue" to "FILE".toByteArray(), "Old Game.bin" to game)
        assertEquals(listOf("Old Game.bin"), importer().import(source(zip)).map { it.name })
        assertEquals(setOf("Old Game/Old Game.cue", "Old Game/Old Game.bin"), everything())
    }

    @Test fun pathsInAnArchiveCannotLeaveTheFolder() {
        val zip = zip("evil.zip", "../../../evil.iso" to game, "..\\..\\worse.iso" to game.reversedArray())
        importer().import(source(zip))
        assertEquals(setOf("evil/evil.iso", "evil/worse.iso"), everything())
        assertEquals(setOf("PS2 Games", "evil.zip"), temp.root.list()!!.toSet())
    }

    @Test fun biosGoesToItsOwnPlaceAloneOrInAZip() {
        assertEquals(Status.BIOS, importer().import(source(file("SCPH-70004.bin", bios))).single().status)
        assertEquals(Status.BIOS, importer().import(source(zip("bios.zip", "scph.bin" to bios, "scph.nvm" to ByteArray(1024)))).single().status)
        assertEquals(listOf("SCPH-70004.bin", "scph.bin"), biosNames)
        assertEquals(emptySet<String>(), everything())
    }

    @Test fun whatIsNoGameIsLeftAlone() {
        assertEquals(Status.NOT_A_GAME, importer().import(source(file("photo.jpg", game))).single().status)
        assertEquals(Status.NOT_A_GAME, importer().import(source(zip("docs.zip", "a.txt" to ByteArray(4)))).single().status)
        assertEquals(Status.NOT_A_GAME, importer().import(source(zip("mac.zip", "__MACOSX/._Game.iso" to game))).single().status)
        assertEquals(emptySet<String>(), everything())
    }

    @Test fun rarIsNamedAsSuch() {
        val rar = file("Game.rar", byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00) + ByteArray(100))
        assertEquals(Status.RAR, importer().import(source(rar)).single().status)
    }

    @Test fun damagedArchivesLeaveNothingBehind() {
        val whole = zip("Game.zip", "Game.iso" to game).readBytes()
        // One wrong byte in the middle of the (incompressible, so stored-like) data: its sum is wrong.
        val flipped = whole.copyOf().also { it[whole.size / 2] = (it[whole.size / 2] + 1).toByte() }
        assertEquals(Status.DAMAGED, importer().import(source(file("flipped.zip", flipped))).single().status)
        val cut = importer().import(source(file("cut.zip", whole.copyOf(whole.size / 2)))).single().status
        assertTrue("$cut", cut == Status.DAMAGED || cut == Status.FAILED)
        assertEquals(emptySet<String>(), everything())
    }

    @Test fun fullPhoneIsNoticedBeforeAnythingIsWritten() {
        val zip = zip("Game.zip", "Game.iso" to game)
        assertEquals(Status.NO_SPACE, importer(free = GameImporter.SPARE_BYTES + mb).import(source(zip)).single().status)
        assertEquals(Status.NO_SPACE, importer(free = GameImporter.SPARE_BYTES + mb).import(source(file("Game.iso", game))).single().status)
        assertFalse(games.exists())
    }

    @Test fun cancellingRemovesTheHalfWrittenFile() {
        var asked = 0
        val outcome = importer(cancelled = { ++asked > 5 }).import(source(file("Game.iso", game))).single()
        assertEquals(Status.CANCELLED, outcome.status)
        assertEquals(emptySet<String>(), everything())
    }

    @Test fun cleanUpRemovesOnlyItsOwnLeftovers() {
        File(games, "Set").mkdirs()
        File(games, ".Game.iso.part").writeText("x")
        File(games, "Set/.Game.iso.part").writeText("x")
        File(games, "movie.part").writeText("x")
        GameImporter.cleanUp(games)
        assertEquals(setOf("movie.part"), everything())
    }

    @Test fun namesAreSafeForAnSdCard() {
        assertEquals("Ratchet_ Clank.iso", GameImporter.safeName("a/b/Ratchet: Clank.iso"))
        assertEquals("game", GameImporter.safeName("..."))
        assertEquals(Kind.SIDECAR, GameImporter.kindOf("x/Game.CUE", 80))
        assertEquals(Kind.GAME, GameImporter.kindOf("Game.chd", 900L * mb))
        assertEquals(Kind.OTHER, GameImporter.kindOf("Game.iso", 100))
    }
}
