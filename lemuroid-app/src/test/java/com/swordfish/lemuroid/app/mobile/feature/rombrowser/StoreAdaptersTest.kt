// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StoreAdaptersTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun builtInStoresAreSeededWithoutReplacingCustomSources() {
        val customized = RomCatalog.newSource(StoreAdapters.PSP_URL, "My PSP store", "")
        val custom = RomCatalog.newSource("https://example.org/catalog.json", "My catalog", "")
        val merged = RomCatalog.addDefaultSources(listOf(customized, custom))
        assertEquals(3, RomCatalog.defaultSources().size)
        assertEquals(4, merged.size)
        assertEquals(customized, merged.first())
        assertTrue(custom in merged)
        assertEquals(merged, RomCatalog.addDefaultSources(merged))
    }

    @Test
    fun recognizesOptInStoreAddresses() {
        assertEquals(StoreAdapters.PSP_URL, RomCatalog.newSource("https://store.ppsspp.org", "", "").url)
        assertEquals("PPSSPP Store", RomCatalog.newSource(StoreAdapters.PSP_URL, "", "").name)
        assertEquals(StoreAdapters.RETRO_URL, RomCatalog.newSource("https://github.com/retrobrews", "", "").url)
        assertEquals("https://raw.githubusercontent.com/retrobrews/nes-games/master/gamelist.xml",
            RomCatalog.newSource("https://github.com/retrobrews/nes-games", "", "").url)
        assertEquals(HomebrewHub.SOURCE_URL, RomCatalog.newSource("https://hh3.gbdev.io/", "", "").url)
        assertEquals(null, StoreAdapters.recognize("https://store.ppsspp.org.example.org/"))
    }

    @Test
    fun parsesPspGamesAndRejectsUnlicensedOrExternalDownloads() {
        val entries = StoreAdapters.parsePsp(JSONObject("""
            {"type":"PPSSPP Store","version":"1","entries":[
            {"file":"Demo","category":"actiongame","license":"freeware","en_US":{"name":"Demo"},"icon-url":"/icons/demo.png"},
            {"file":"Unknown","category":"actiongame","en_US":{"name":"Unknown"}},
            {"file":"External","category":"actiongame","license":"GPL","en_US":{"name":"External"},"download-url":"https://example.org/files/demo.zip"},
            {"file":"Utility","category":"util","license":"GPL","en_US":{"name":"Utility"}}
            ]}
        """.trimIndent()))
        assertEquals(1, entries.size)
        assertEquals("https://store.ppsspp.org/files/Demo.zip", entries[0].url)
        assertEquals("psp", entries[0].system)
        assertEquals(StoreAdapters.PSP_PACKAGE, entries[0].packageType)
        assertEquals("https://store.ppsspp.org/icons/demo.png", entries[0].coverUrl)
        assertTrue(runCatching { RomCatalog.validate(entries[0].copy(url = "https://example.org/demo.zip")) }.isFailure)
    }

    @Test
    fun parsesRetroMetadataAndRejectsTraversalAndDtd() {
        val xml = """<gameList>
            <game><path>./Demo Game.nes</path><name>Demo &amp; Game</name><image>./demo.png</image></game>
            <game><path>../escape.nes</path><name>Escape</name></game>
            <game><path>./other.gba</path><name>Wrong</name></game>
            </gameList>"""
        val entries = StoreAdapters.parseRetro("nes-games", xml)
        assertEquals(1, entries.size)
        assertEquals("Demo & Game", entries[0].title)
        assertEquals("https://raw.githubusercontent.com/retrobrews/nes-games/master/Demo%20Game.nes", entries[0].url)
        assertTrue(runCatching { StoreAdapters.parseRetro("nes-games", "<!DOCTYPE gameList><gameList/>") }.isFailure)
        val megaDrive = StoreAdapters.parseRetro("md-games", "<gameList><game><path>./Demo.bin</path><name>Demo</name></game></gameList>").single()
        assertEquals("Demo.md", megaDrive.filename)
        assertTrue(megaDrive.url.endsWith("/Demo.bin"))
    }

    @Test
    fun preservesPspAssetsAndRejectsUnsafeArchives() {
        val zip = temporary.newFile()
        val magic = byteArrayOf(0, 0x50, 0x42, 0x50, 1)
        fun archive(files: Map<String, ByteArray>) {
            ZipOutputStream(zip.outputStream()).use { output ->
                files.forEach { (name, data) ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(data)
                    output.closeEntry()
                }
            }
        }
        archive(mapOf("PSP/GAME/Demo/EBOOT.PBP" to magic, "PSP/GAME/Demo/data/asset.dat" to byteArrayOf(3)))
        val target = File(temporary.root, "game")
        PspPackage.unpack(zip, target, "Demo")
        assertTrue(File(target, "EBOOT.PBP").readBytes().contentEquals(magic))
        assertTrue(File(target, "data/asset.dat").isFile)
        assertEquals("psp-store-Demo.pbp", File(target, ".valhalla-psp-package").readText())
        archive(mapOf("../EBOOT.PBP" to magic))
        assertTrue(runCatching { PspPackage.unpack(zip, File(temporary.root, "bad"), "Bad") }.isFailure)
        archive(mapOf("a/EBOOT.PBP" to magic, "b/EBOOT.PBP" to magic))
        assertTrue(runCatching { PspPackage.unpack(zip, File(temporary.root, "ambiguous"), "Bad") }.isFailure)
    }
}
