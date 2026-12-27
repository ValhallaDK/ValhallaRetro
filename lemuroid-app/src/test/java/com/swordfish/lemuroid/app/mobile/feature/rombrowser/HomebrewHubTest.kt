// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomebrewHubTest {
    private fun game() = JSONObject(
        """
        {
          "title": "Original demo", "slug": "original-demo", "basepath": "database-gb",
          "platform": "GB", "typetag": "game", "gameLicense": "MIT", "assetsLicense": "CC0-1.0",
          "screenshots": ["screenshot 1.png"], "description": "Original little puzzle game",
          "files": [
            {"filename": "old.gb", "playable": true},
            {"filename": "demo.gb", "default": true, "playable": true,
             "hash": {"sha256": "${"a".repeat(64)}"}}
          ]
        }
        """.trimIndent(),
    )

    private fun parse(vararg entries: JSONObject) =
        HomebrewHub.parsePage(JSONObject().put("entries", JSONArray(entries.toList())))

    @Test
    fun mapsPlayableLicensedGameAndScreenshot() {
        val entry = parse(game()).single()
        assertEquals("Original demo", entry.title)
        assertEquals("gb", entry.system)
        assertEquals("https://hh3.gbdev.io/static/database-gb/entries/original-demo/demo.gb", entry.url)
        assertEquals("https://hh3.gbdev.io/static/database-gb/entries/original-demo/screenshot%201.png", entry.coverUrl)
        assertEquals("a".repeat(64), entry.sha256)
        assertEquals("MIT / assets: CC0-1.0", entry.license)
    }

    @Test
    fun excludesUnlicensedCommercialMusicAndUnsafeEntries() {
        val badEntries = arrayOf(
            game().put("gameLicense", "unknown"),
            game().put("assetsLicense", "All rights reserved"),
            game().put("typetag", "music"),
            game().put("typetag", "hackrom"),
            game().put("commercial", true),
            game().put("basepath", "../external"),
            game().put("slug", "../unsafe"),
            game().put("files", JSONArray().put(JSONObject().put("filename", "../demo.gb"))),
            game().put("files", JSONArray().put(JSONObject().put("filename", "demo.gb").put("playable", false))),
        )
        assertTrue(parse(*badEntries).isEmpty())
    }

    @Test
    fun acceptsLegacyLicenseMetadata() {
        val item = game()
        item.remove("gameLicense")
        item.remove("assetsLicense")
        item.put("license", "Zlib")
        assertEquals("Zlib", parse(item).single().license)
    }
}
