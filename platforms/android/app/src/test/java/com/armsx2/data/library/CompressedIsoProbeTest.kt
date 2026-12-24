package com.armsx2.data.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

class CompressedIsoProbeTest {
    @get:Rule val temp = TemporaryFolder()

    /** A disc of 20 sectors with nothing on it but SYSTEM.CNF. */
    private fun disc(cnf: String): ByteArray {
        val image = ByteArray(20 * 2048)
        val data = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN)
        image[16 * 2048] = 1
        "CD001".toByteArray().copyInto(image, 16 * 2048 + 1)
        data.putInt(16 * 2048 + 158, 18).putInt(16 * 2048 + 166, 2048)
        val name = "SYSTEM.CNF;1".toByteArray()
        val at = 18 * 2048
        image[at] = 46
        data.putInt(at + 2, 19).putInt(at + 10, cnf.length)
        image[at + 32] = name.size.toByte()
        name.copyInto(image, at + 33)
        cnf.toByteArray().copyInto(image, 19 * 2048)
        return image
    }

    private fun cso(image: ByteArray): ByteArray {
        val blocks = image.toList().chunked(2048).map { block ->
            val deflater = Deflater(9, true).apply { setInput(block.toByteArray()); finish() }
            val out = ByteArray(4096)
            out.copyOf(deflater.deflate(out))
        }
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(24 + (blocks.size + 1) * 4).order(ByteOrder.LITTLE_ENDIAN)
        head.put("CISO".toByteArray()).putInt(24).putLong(image.size.toLong()).putInt(2048).put(1).put(0).putShort(0)
        var at = head.capacity()
        blocks.forEach { head.putInt(at); at += it.size }
        head.putInt(at)
        out.write(head.array())
        blocks.forEach(out::write)
        return out.toByteArray()
    }

    private fun probe(bytes: ByteArray) = CompressedIsoProbe.probe(temp.newFile().apply { writeBytes(bytes) })

    @Test fun ps2DiscInACsoHasItsSerial() =
        assertEquals("ps2:SLUS-20312", probe(cso(disc("BOOT2 = cdrom0:\\SLUS_203.12;1\r\nVER = 1.00\r\n"))))

    @Test fun ps1DiscIsToldApart() =
        assertEquals("ps1:SLUS-00594", probe(cso(disc("BOOT = cdrom:\\SLUS_005.94;1\r\n"))))

    @Test fun otherFilesAreNoDisc() {
        assertNull(probe(cso(ByteArray(20 * 2048))))
        assertNull(probe(ByteArray(10)))
        assertNull(probe(disc("BOOT2 = cdrom0:\\SLUS_203.12;1")))
    }

    @Test fun lz4BlockWithAnOverlappingCopy() {
        // "ab", then ten more bytes from two back, then "end" as the last literals.
        val packed = byteArrayOf(0x26, 'a'.code.toByte(), 'b'.code.toByte(), 2, 0, 0x30, 'e'.code.toByte(), 'n'.code.toByte(), 'd'.code.toByte())
        assertArrayEquals("ababababababend".toByteArray(), CompressedIsoProbe.unpackLz4(packed, packed.size, 15))
        assertNull(CompressedIsoProbe.unpackLz4(byteArrayOf(0x10, 1, 9, 0), 4, 15))
    }
}
