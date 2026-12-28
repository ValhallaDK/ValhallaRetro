// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryCatalogTest {
    @Test
    fun onlyIndexesExplicitSameOriginChildDirectories() {
        val root = "https://example.org/roms/".toHttpUrl()
        val links = listOf("Nintendo%2064/", "NES/", "../", "/outside/", "page.html", "https://elsewhere.org/roms/other/", "NES/?sort=1", "NES/#anchor")
        val dirs = DirectoryCatalog.childDirectories(root, root, links)
        assertEquals(listOf("https://example.org/roms/Nintendo%2064/", "https://example.org/roms/NES/"), dirs.map { it.toString() })
        assertTrue(DirectoryCatalog.isDirectoryIndex(root, "<title>Index of /roms/</title>"))
        assertFalse(DirectoryCatalog.isDirectoryIndex(root, "<title>Game downloads</title>"))
        assertFalse(DirectoryCatalog.isDirectoryIndex("https://example.org/roms/game.html".toHttpUrl(), "<title>Index of /roms/</title>"))
    }

    @Test
    fun recognizesConsoleFoldersForAmbiguousExtensions() {
        val games = RomCatalog.directIndexEntries(
            "https://example.org/roms/Nintendo%2064/".toHttpUrl(),
            sequenceOf("demo.zip", "demo.n64", "wrong.gba"),
            RomCatalog.OWNER_PERMISSION,
        )
        assertEquals(listOf("n64", "n64", ""), games.map { it.system })
        assertEquals("gba", RomCatalog.systemFor(games.last()))
    }

    @Test
    fun parsesGenericGameListIncludingCoverAndRejectsExternalFiles() {
        val xml = """<gameList>
            <game><path>NES/demo.nes</path><name>Test Game</name><image>covers/test.png</image></game>
            <game><path>https://elsewhere.org/other.nes</path><name>External</name></game>
            </gameList>"""
        val entries = DirectoryCatalog.parseXml("https://example.org/roms/gamelist.xml".toHttpUrl(), xml, "CC0")
        assertEquals(1, entries.size)
        assertEquals("Test Game", entries.single().title)
        assertEquals("nes", entries.single().system)
        assertEquals("https://example.org/roms/covers/test.png", entries.single().coverUrl)
        assertTrue(runCatching { DirectoryCatalog.parseXml("https://example.org/".toHttpUrl(), "<!DOCTYPE gameList><gameList/>", "CC0") }.isFailure)
    }
}
