package com.armsx2.data.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AutoLibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private val mb = 1024L * 1024

    @Test fun walkStaysOutOfAndroidAndHiddenFolders() {
        listOf("Download/a.iso", "PS2 Games/Set/b.chd", "Android/data/c.iso", ".trash/d.iso", "Games/Android/e.iso", "Download/f.txt")
            .forEach { File(temp.root, it).apply { parentFile!!.mkdirs(); writeText("x") } }
        val seen = mutableSetOf<String>()
        AutoLibrary.walk(temp.root, { name, _ -> AutoLibrary.mayBeGame(name, 900 * mb) }) { seen += it.name }
        assertEquals(setOf("a.iso", "b.chd", "e.iso"), seen)
    }

    @Test fun biosCandidates() {
        assertTrue(AutoLibrary.mayBeBios("SCPH-70004.bin", 4 * mb))
        assertFalse(AutoLibrary.mayBeBios("game.bin", 700 * mb))
        assertTrue(AutoLibrary.mayBeBiosZip("ps2 bios.zip", 3 * mb))
        assertFalse(AutoLibrary.mayBeBiosZip("holiday.zip", 3 * mb))
    }

    @Test fun wholePhoneIsAddedOnce() {
        val once = AutoLibrary.added(listOf("content://x"))
        assertEquals(listOf(AutoLibrary.FOLDER, "content://x"), once)
        assertEquals(once, AutoLibrary.added(once))
    }

    @Test fun probeCacheAsksOnlyAboutChangedFiles() {
        val file = File(temp.root, "cache.tsv")
        var asked = 0
        LibraryProbeCache(file, 1).apply {
            assertEquals("ps2:A", get("/a.iso", 10, 1) { asked++; "ps2:A" })
            assertNull(get("/b.iso", 10, 1) { asked++; null })
            save()
        }
        LibraryProbeCache(file, 1).apply {
            assertEquals("ps2:A", get("/a.iso", 10, 1) { asked++; "wrong" })
            assertNull(get("/b.iso", 10, 1) { asked++; "wrong" })
            assertEquals(2, asked)
            assertEquals("ps2:C", get("/a.iso", 11, 1) { "ps2:C" })
        }
        assertEquals("new", LibraryProbeCache(file, 2).get("/a.iso", 10, 1) { "new" })
    }
}
