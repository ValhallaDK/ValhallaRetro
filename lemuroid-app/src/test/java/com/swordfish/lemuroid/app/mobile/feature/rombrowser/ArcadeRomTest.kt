// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArcadeRomTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun identifiesPreciseArcadeSetsButNotGenericMame() {
        assertEquals("mame2003plus", DirectoryCatalog.consoleFromName("MAME 2003-Plus Reference Set.zip"))
        assertEquals("mame2003plus", DirectoryCatalog.consoleFromName("mame2003_plus"))
        assertEquals("fbneo", DirectoryCatalog.consoleFromName("FinalBurn Neo - Arcade Games.zip"))
        assertEquals("", DirectoryCatalog.consoleFromName("MAME 2003"))
        assertEquals("", DirectoryCatalog.consoleFromName("MAME 0.78"))
        assertEquals("", DirectoryCatalog.consoleFromName("MAME 2003 Plus and FBNeo"))
        assertEquals("mame2003plus", DirectoryCatalog.systemHint(
            "https://example.org/MAME%202003-Plus%20Reference%20Set/example.zip".toHttpUrl(), "example.zip"))
        assertEquals("fbneo", DirectoryCatalog.systemHint(
            "https://example.org/FinalBurn%20Neo/example.zip".toHttpUrl(), "example.zip"))
        assertEquals("mame2003plus", RomCatalog.validate(RomEntry("Demo",
            "https://example.org/MAME%202003-Plus/example.zip", "example.zip", "CC0", "")).system)
    }

    @Test
    fun sameRomNameInDifferentSetsSelectsDifferentCoreAndKeepsZipName() {
        val root = folder.newFolder("downloaded-roms")
        val key = "a".repeat(64)
        val mameFile = File(root, "mame2003plus/$key/demo.zip")
        val fbFile = File(root, "fbneo/$key/demo.zip")
        val mame = ArcadeRomIdentity.managedSystem(root, mameFile)
        val fb = ArcadeRomIdentity.managedSystem(root, fbFile)
        assertEquals(SystemID.MAME2003PLUS, mame)
        assertEquals(SystemID.FBNEO, fb)
        assertEquals(CoreID.MAME2003PLUS, GameSystem.findById(mame!!.dbname).systemCoreConfigs.single().coreID)
        assertEquals(CoreID.FBNEO, GameSystem.findById(fb!!.dbname).systemCoreConfigs.single().coreID)
        assertEquals("demo.zip", mameFile.name)
        assertNull(ArcadeRomIdentity.managedSystem(root, File(root, "auto/$key/fbneo.zip")))
        assertNull(ArcadeRomIdentity.managedSystem(root, File(folder.root, "other/mame2003plus/$key/demo.zip")))
        assertNull(ArcadeRomIdentity.managedSystem(root, File(root, "mame2003plus/not-managed/demo.zip")))
        assertNull(ArcadeRomIdentity.managedSystem(root, File(root, "mame2003plus/$key/demo.bin")))
    }

    @Test
    fun arcadeBundleIndexesGameZipsNotLooseChips() {
        fun member(path: String) = RemoteZip.Member(path, 0, 0, 0, 20, 20, 0)
        val results = RemoteZip.catalogEntriesFromMembers(
            "https://example.org/MAME%202003-Plus%20Reference%20Set.zip", "CC0", "mame2003plus",
            listOf(member("roms/demo.zip"), member("roms/chip.bin"), member("roms/example.nes")),
        )
        val game = results.single()
        assertEquals("mame2003plus", game.system)
        assertEquals("demo.zip", game.filename)
        assertEquals("roms/demo.zip", game.archiveMember)
        assertEquals("demo.zip", RomCatalog.validate(game.copy(title = "Pretty catalog title")).filename)
    }

    @Test
    fun archiveCatalogDistinguishesOuterBundleFromPerGameZip() {
        val entries = InternetArchiveCatalog.parseFiles("mame_2003_plus_reference", JSONObject("{}"), JSONArray("""[
            {"name":"MAME 2003 Plus.zip","source":"original","size":"2048"},
            {"name":"roms/demo.zip","source":"original","size":"32"}
        ]"""))
        assertEquals("demo.zip", entries.single().filename)
        assertEquals("mame2003plus", entries.single().system)
    }

    @Test
    fun checksWholeRomZipAndRejectsNestedCatalog() {
        fun zip(name: String, member: String): File = folder.newFile(name).apply {
            ZipOutputStream(outputStream()).use {
                it.putNextEntry(ZipEntry(member))
                it.write(byteArrayOf(1, 2, 3))
                it.closeEntry()
            }
        }
        val single = zip("demo.zip", "chip.rom")
        val original = single.readBytes()
        ArcadeZip.validate(single)
        assertArrayEquals(original, single.readBytes())
        assertTrue(runCatching { ArcadeZip.validate(zip("bundle.zip", "other.zip")) }.isFailure)
        val stored = folder.newFile("stored.zip")
        val payload = byteArrayOf(1, 2, 3)
        val memberName = "chip.rom"
        ZipOutputStream(stored.outputStream()).use {
            it.putNextEntry(ZipEntry(memberName).apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                crc = CRC32().apply { update(payload) }.value
            })
            it.write(payload)
            it.closeEntry()
        }
        ArcadeZip.validate(stored)
        // Flip a byte in the stored member but leave its central-directory CRC intact.
        val corrupt = stored.readBytes()
        corrupt[30 + memberName.length] = 9
        stored.writeBytes(corrupt)
        assertTrue(runCatching { ArcadeZip.validate(stored) }.isFailure)
        // A truncated archive must fail even if its extension is .zip.
        single.writeBytes(original.copyOf(10))
        assertTrue(runCatching { ArcadeZip.validate(single) }.isFailure)
    }
}
