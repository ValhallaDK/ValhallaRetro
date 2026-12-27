// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RomCatalogTest {
    private val rom = RomEntry(
        "Homebrew demo", "https://example.org/demo.gba", "demo.gba", "CC0-1.0", "gba",
    )

    @Test
    fun acceptsValidRom() {
        assertEquals(rom, RomCatalog.validate(rom))
    }

    @Test
    fun acceptsAutoDetection() {
        assertEquals("", RomCatalog.validate(rom.copy(system = "")).system)
    }

    @Test
    fun downloadIdentityDoesNotDependOnDisplayTitle() {
        assertEquals(RomDownloadWork.entryKey(rom), RomDownloadWork.entryKey(rom.copy(title = "Other title")))
        assertTrue(RomDownloadWork.entryKey(rom) != RomDownloadWork.entryKey(rom.copy(url = "https://example.org/other.gba")))
        assertTrue(RomDownloadWork.entryKey(rom) != RomDownloadWork.entryKey(rom.copy(sha256 = "a".repeat(64))))
    }

    @Test
    fun acceptsNamedSourceAndDefaultsToHost() {
        assertEquals(
            RomSource("https://example.org/files/", "example.org", "CC0-1.0"),
            RomCatalog.newSource("https://example.org/files/", "", " CC0-1.0 "),
        )
        assertEquals("Homebrew", RomCatalog.newSource("https://example.org/", " Homebrew ", "").name)
        assertTrue(runCatching { RomCatalog.newSource("http://example.org/", "", "") }.isFailure)
    }

    @Test
    fun directIndexOnlyAcceptsSupportedSameHostFileLinks() {
        val entries = RomCatalog.directIndexEntries(
            "https://example.org/files/".toHttpUrl(),
            sequenceOf(
                "demo.gba", "demo.gba#duplicate", "other%20game.n64", "../page.html",
                "https://elsewhere.example/game.gba", "http://example.org/insecure.gba", "game.apk",
                "https://example.org/files/encoded%2Fname.gba", "javascript:alert(1)",
            ),
            "CC0-1.0",
        )
        assertEquals(listOf("demo.gba", "other game.n64"), entries.map { it.filename })
        assertEquals("https://example.org/files/demo.gba", entries.first().url)
        assertEquals("CC0-1.0", entries.first().license)
        assertTrue(runCatching {
            RomCatalog.directIndexEntries("https://example.org/".toHttpUrl(), sequenceOf("demo.gba"), "")
        }.isFailure)
    }

    @Test
    fun rejectsUnsafeFilenameAndUrls() {
        listOf(
            rom.copy(filename = "../game.gba"),
            rom.copy(filename = "folder\\game.gba"),
            rom.copy(filename = "game.apk"),
            rom.copy(url = "http://example.org/demo.gba"),
            rom.copy(url = "file:///data/local/tmp/demo.gba"),
            rom.copy(url = "https://user:pass@example.org/demo.gba"),
            rom.copy(system = "unknown"),
            rom.copy(system = "nes"),
            rom.copy(license = ""),
            rom.copy(sha256 = "bad"),
            rom.copy(coverUrl = "http://example.org/cover.png"),
            rom.copy(description = "x".repeat(1001)),
        ).forEach { invalid ->
            assertTrue(runCatching { RomCatalog.validate(invalid) }.isFailure)
        }
    }
}
