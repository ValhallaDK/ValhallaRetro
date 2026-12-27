// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale

/** Optional provider using the public Homebrew Hub API, not a website scraper. */
internal object HomebrewHub {
    const val SOURCE_URL = "https://hh3.gbdev.io/api/search"
    private const val MAX_PAGES = 30
    private const val PAGE_SIZE = 100
    private val sourceUrl = SOURCE_URL.toHttpUrl()
    private val platformDirectories = mapOf(
        "GB" to "database-gb",
        "GBC" to "database-gb",
        "GBA" to "database-gba",
        "NES" to "database-nes",
    )
    private val allowedLicenses = setOf(
        "MIT", "MIT-0", "0BSD", "BSD-2-Clause", "BSD-3-Clause", "Apache-2.0",
        "Zlib", "ISC", "Unlicense", "CC0-1.0", "Public Domain", "WTFPL",
        "GPL-2.0", "GPL-3.0", "GPL-2.0-only", "GPL-2.0-or-later",
        "GPL-3.0-only", "GPL-3.0-or-later", "LGPL-2.1-only", "LGPL-2.1-or-later",
        "LGPL-3.0-only", "LGPL-3.0-or-later", "AGPL-3.0-only", "AGPL-3.0-or-later",
        "MPL-2.0", "CC-BY-3.0", "CC-BY-4.0", "CC-BY-SA-3.0", "CC-BY-SA-4.0",
    )

    fun read(): List<RomEntry> {
        val entries = mutableListOf<RomEntry>()
        for (page in 1..MAX_PAGES) {
            val url = sourceUrl.newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("results", PAGE_SIZE.toString())
                .addQueryParameter("sort", "slug")
                .addQueryParameter("order", "asc")
                .build()
            val root = RomCatalog.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                check(response.isSuccessful) { "Homebrew Hub HTTP ${response.code}" }
                check(response.request.url.isHttps && response.request.url.host == sourceUrl.host) {
                    "Unexpected Homebrew Hub redirect"
                }
                JSONObject(RomCatalog.boundedBody(checkNotNull(response.body)))
            }
            val total = root.getInt("page_total")
            check(root.getInt("page_current") == page) { "Unexpected Homebrew Hub page" }
            entries.addAll(parsePage(root))
            if (page >= total) break
            check(page < MAX_PAGES) { "Homebrew Hub catalog exceeds page limit" }
        }
        return entries.distinctBy { it.url }
    }

    internal fun parsePage(root: JSONObject): List<RomEntry> {
        val array = root.getJSONArray("entries")
        require(array.length() <= PAGE_SIZE) { "Homebrew Hub page too large" }
        return List(array.length()) { array.optJSONObject(it) }
            .mapNotNull { item -> item?.let { runCatching { parseEntry(it) }.getOrNull() } }
    }

    private fun parseEntry(item: JSONObject): RomEntry? {
        // Only games/demos with explicit redistribution-friendly license metadata.
        // Exclude hacks, music cartridges, paid games, patches and external-only entries.
        if (item.optString("typetag") !in setOf("game", "demo") ||
            item.optBoolean("commercial") || item.optBoolean("nsfw")) return null
        val license = item.optString("gameLicense").ifBlank { item.optString("license") }
        val assetsLicense = item.optString("assetsLicense")
        if (license !in allowedLicenses || (assetsLicense.isNotBlank() && assetsLicense !in allowedLicenses)) return null
        val platform = item.optString("platform").uppercase(Locale.ROOT)
        val directory = platformDirectories[platform] ?: return null
        val basepath = item.optString("basepath")
        if (basepath != directory) return null
        val slug = item.optString("slug")
        if (!slug.matches(Regex("[a-zA-Z0-9_-]{1,120}"))) return null
        val files = item.optJSONArray("files") ?: return null
        val candidates = List(files.length()) { files.optJSONObject(it) }.filterNotNull().filter { file ->
            val filename = file.optString("filename")
            val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
            file.optString("type", "rom") == "rom" &&
                file.optBoolean("playable", true) &&
                ext == platform.lowercase(Locale.ROOT) && safeFilename(filename)
        }
        val file = candidates.firstOrNull { it.optBoolean("default") } ?: candidates.firstOrNull() ?: return null
        val filename = file.getString("filename")
        val prefix = sourceUrl.newBuilder().encodedPath("/static/")
            .addPathSegment(basepath).addPathSegment("entries").addPathSegment(slug)
        val url = prefix.build().newBuilder().addPathSegment(filename).build().toString()
        val cover = item.optJSONArray("screenshots")?.optString(0).orEmpty().takeIf {
            safeFilename(it) && it.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg", "webp", "gif")
        }?.let { prefix.build().newBuilder().addPathSegment(it).build().toString() }.orEmpty()
        val rights = if (assetsLicense.isNotBlank() && assetsLicense != license) "$license / assets: $assetsLicense" else license
        return RomCatalog.validate(
            RomEntry(
                title = item.optString("title").trim().take(150),
                url = url,
                filename = filename,
                license = rights,
                system = platform.lowercase(Locale.ROOT),
                sha256 = file.optJSONObject("hash")?.optString("sha256").orEmpty(),
                coverUrl = cover,
                description = item.optString("description").take(1000),
            ),
        )
    }

    private fun safeFilename(value: String): Boolean =
        value.length in 1..180 && !value.startsWith(".") && value.none { it in "/\\:" || it.isISOControl() }
}
