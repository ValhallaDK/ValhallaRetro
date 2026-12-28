// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternetArchiveCatalogTest {
    @Test
    fun consoleSelectionLimitsCatalog() {
        assertTrue(InternetArchiveCatalog.includesConsole("snes", emptySet()))
        assertTrue(InternetArchiveCatalog.includesConsole("snes", setOf("snes", "gba")))
        assertTrue(!InternetArchiveCatalog.includesConsole("nes", setOf("snes", "gba")))
        assertEquals(setOf("snes"), RomCatalog.newSource("https://archive.org/details/example-catalog", "", "", setOf("snes", "invalid")).consoles)
    }

    @Test
    fun recognizesUserEnteredArchiveItemAddresses() {
        val expected = "https://archive.org/details/example-catalog"
        assertEquals(expected, RomCatalog.newSource("https://archive.org/download/example-catalog/", "", "").url)
        assertEquals(expected, RomCatalog.newSource(expected, "", "").url)
        assertEquals(expected, RomCatalog.newSource("https://archive.org/metadata/example-catalog", "", "").url)
        assertNull(InternetArchiveCatalog.recognize("https://archive.org.example.org/download/example-catalog"))
        assertNull(InternetArchiveCatalog.recognize("https://archive.org/download/example-catalog/game.nes"))
        assertTrue(RomCatalog.defaultSources().none { it.url.contains("archive.org") })
    }

    @Test
    fun recognizesExplicitLicensesButNotClaimsInDescriptions() {
        assertEquals("CC BY 4.0", InternetArchiveCatalog.licenseOf(JSONObject("""{"licenseurl":"https://creativecommons.org/licenses/by/4.0/"}""")))
        assertNull(InternetArchiveCatalog.licenseOf(JSONObject("""{"description":"free public domain games"}""")))
        assertNull(InternetArchiveCatalog.licenseOf(JSONObject("""{"licenseurl":"https://example.org/licenses/by/4.0/"}""")))
    }

    @Test
    fun indexesSupportedPublicRomFilesRegardlessOfLicenseMetadata() {
        val info = JSONObject("""{"mediatype":"software","licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"}""")
        val files = JSONArray("""[
            {"name":"Nintendo - NES/Demo Game.nes","source":"original","size":"32768"},
            {"name":"Sony - PS1/Test Disc.chd","source":"original","size":"100000"},
            {"name":"PSP/Private.pbp","source":"original","size":"1000","private":"true"},
            {"name":"PSP/Converted.pbp","source":"derivative","size":"1000"},
            {"name":"Nintendo - NES/../Bad.nes","source":"original","size":"10"},
            {"name":"Nintendo - NES/Unknown.7z","source":"original","size":"1000"},
            {"name":"Nintendo - NES/No Rights.nes","source":"original","size":"1000","license":"All rights reserved"},
            {"name":"PSP/Huge.iso","source":"original","size":"9000000000"},
            {"name":"PSP/Bios.pbp","source":"original","size":"1000"},
            {"name":"Unknown/Package.zip","source":"original","size":"1000"}
        ]""")
        val entries = InternetArchiveCatalog.parseFiles("example-catalog", info, files)
        assertEquals(listOf("nes", "psx", "nes"), entries.map { it.system })
        assertEquals(InternetArchiveCatalog.UNKNOWN_LICENSE, entries.last().license)
        assertEquals("https://archive.org/download/example-catalog/Nintendo%20-%20NES/Demo%20Game.nes", entries.first().url)
        val unknown = InternetArchiveCatalog.parseFiles("example-catalog", JSONObject("""{"mediatype":"software"}"""), files)
        assertEquals(entries.map { it.url }, unknown.map { it.url })
        assertTrue(unknown.all { it.license == InternetArchiveCatalog.UNKNOWN_LICENSE })
    }
}
