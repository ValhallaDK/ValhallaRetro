// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteZipTest {
    @get:Rule val folder = TemporaryFolder()

    private class MemoryRanges(private val bytes: ByteArray) : RemoteZip.Ranges {
        override val total = bytes.size.toLong()
        var bytesRead = 0L
        override fun <T> read(start: Long, length: Long, block: (InputStream) -> T): T {
            require(start >= 0 && length > 0 && start + length <= total)
            bytesRead += length
            return block(ByteArrayInputStream(bytes, start.toInt(), length.toInt()))
        }
    }

    private fun archive(): Pair<ByteArray, ByteArray> {
        val demo = "synthetic ROM test data".repeat(100).toByteArray()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            val filler = ByteArray(1024 * 1024) { (it % 255).toByte() }
            val stored = ZipEntry("SNES/other.sfc").apply {
                method = ZipEntry.STORED
                size = filler.size.toLong()
                crc = CRC32().apply { update(filler) }.value
            }
            zip.putNextEntry(stored)
            zip.write(filler)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("SNES/Example.sfc"))
            zip.write(demo)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("../unsafe.sfc"))
            zip.write(byteArrayOf(1))
            zip.closeEntry()
        }
        return out.toByteArray() to demo
    }

    @Test
    fun readsOnlyDirectoryAndSelectedMember() {
        val (bytes, demo) = archive()
        val ranges = MemoryRanges(bytes)
        val members = RemoteZip.directory(ranges, bytes.takeLast(65557).toByteArray())
        assertEquals(listOf("SNES/other.sfc", "SNES/Example.sfc"), members.map { it.path })
        val target = File(folder.root, "Example.sfc")
        RemoteZip.extract(ranges, members.last(), target)
        assertArrayEquals(demo, target.readBytes())
        assertTrue(ranges.bytesRead < bytes.size / 10)
    }

    @Test
    fun rejectsInvalidChecksumAndUnsafePaths() {
        val (bytes, _) = archive()
        val ranges = MemoryRanges(bytes)
        val member = RemoteZip.directory(ranges, bytes.takeLast(65557).toByteArray()).last()
        assertTrue(runCatching { RemoteZip.extract(ranges, member.copy(crc = 0), File(folder.root, "bad.sfc")) }.isFailure)
        assertTrue(!RemoteZip.safePath("../bad.sfc"))
        assertTrue(!RemoteZip.safePath("foo\\bad.sfc"))
    }

    @Test
    fun distinguishesMembersOfSameArchive() {
        val entry = RomEntry("Demo", "https://example.org/NES.zip", "example.nes", "CC0", "nes", archiveMember = "a/example.nes")
        assertTrue(RomDownloadWork.entryKey(entry) != RomDownloadWork.entryKey(entry.copy(archiveMember = "b/example.nes")))
        assertEquals("snes", DirectoryCatalog.consoleFromName("Nintendo - SNES.zip"))
        assertEquals("gba", DirectoryCatalog.consoleFromName("Nintendo - Game Boy Advance.zip"))
    }
}
