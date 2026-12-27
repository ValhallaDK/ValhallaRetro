// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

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
