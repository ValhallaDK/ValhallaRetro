// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import android.text.Html
import android.text.style.URLSpan
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import okhttp3.HttpUrl
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Standards-based catalogs and public directory indexes on user-authorized servers. */
internal object DirectoryCatalog {
    private const val MAX_PAGES = 48
    private const val MAX_DEPTH = 3
    private const val MAX_GAMES = 5000
    private val directoryTitle = Regex(
        "<(?:title|h1)(?:\\s[^>]*)?>\\s*(?:index of|directory listing for)\\s",
        RegexOption.IGNORE_CASE,
    )
    private val indexClient by lazy {
        RomCatalog.client.newBuilder().followRedirects(false).callTimeout(8, TimeUnit.SECONDS).build()
    }
    private val aliases = mapOf(
        "nes" to "nes", "nintendoentertainmentsystem" to "nes",
        "snes" to "snes", "supernintendo" to "snes", "supernintendoentertainmentsystem" to "snes",
        "n64" to "n64", "nintendo64" to "n64", "gb" to "gb", "gameboy" to "gb",
        "gbc" to "gbc", "gameboycolor" to "gbc", "gba" to "gba", "gameboyadvance" to "gba",
        "md" to "md", "genesis" to "md", "megadrive" to "md", "segagenesis" to "md", "segamegadrive" to "md",
        "sms" to "sms", "mastersystem" to "sms", "segamastersystem" to "sms",
        "psx" to "psx", "ps1" to "psx", "playstation" to "psx", "sonyplaystation" to "psx", "sonyps1" to "psx",
        "psp" to "psp", "playstationportable" to "psp", "sonypsp" to "psp",
        "nds" to "nds", "nintendods" to "nds", "nintendo3ds" to "3ds", "3ds" to "3ds",
        "gamecube" to "gcn", "nintendogamecube" to "gcn", "gcn" to "gcn", "gg" to "gg", "gamegear" to "gg",
        "atari2600" to "atari2600", "atari7800" to "atari7800", "lynx" to "lynx",
        "segacd" to "scd", "pce" to "pce", "pcengine" to "pce", "turbografx16" to "pce",
        "2600" to "atari2600", "7800" to "atari7800", "ds" to "nds", "mame2003plus" to "mame2003plus",
    )

    internal fun consoleFromName(value: String): String {
        ArcadeRomIdentity.systemFromLabel(value)?.let { return it.dbname }
        val normalized = value.substringBeforeLast('.', value).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
        aliases[normalized]?.let { return it }
        for (prefix in listOf("nintendo", "sega", "sony", "atari", "nec", "arcade")) {
            if (normalized.startsWith(prefix)) aliases[normalized.removePrefix(prefix)]?.let { return it }
        }
        return ""
    }

    fun systemHint(url: HttpUrl, filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        for (segment in url.pathSegments.dropLast(1).asReversed()) {
            val hint = consoleFromName(segment).takeIf { it.isNotBlank() } ?: continue
            val game = GameSystem.findById(hint)
            if (ext == "zip" || ext in game.supportedExtensions + game.uniqueExtensions) return hint
        }
        return ""
    }

    private fun links(html: String): List<String> {
        val parsed = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY)
        return parsed.getSpans(0, parsed.length, URLSpan::class.java).take(MAX_GAMES * 2).map { it.url }
    }

    private fun sameOrigin(first: HttpUrl, second: HttpUrl) =
        second.isHttps && second.host == first.host && second.port == first.port &&
            second.username.isEmpty() && second.password.isEmpty()

    private fun descendant(root: HttpUrl, url: HttpUrl): Boolean =
        sameOrigin(root, url) && url.encodedPath.startsWith(root.encodedPath) &&
            url.encodedPath != root.encodedPath && url.query == null &&
            url.pathSegments.none { it in setOf(".", "..") || it.contains('/') || it.contains('\\') }

    internal fun childDirectories(root: HttpUrl, page: HttpUrl, urls: List<String>): List<HttpUrl> =
        urls.mapNotNull { link ->
            page.resolve(link)?.newBuilder()?.fragment(null)?.build()?.takeIf {
                it.encodedPath.endsWith("/") && descendant(root, it) && descendant(page, it)
            }
        }.distinct()

    internal fun isDirectoryIndex(base: HttpUrl, html: String): Boolean =
        base.encodedPath.endsWith("/") && directoryTitle.containsMatchIn(html)

    fun read(base: HttpUrl, first: String, permission: String): List<RomEntry> {
        if (first.trimStart().startsWith("<?xml") || first.trimStart().startsWith("<gameList")) {
            return parseXml(base, first, permission)
        }

        val initialLinks = links(first)
        // General websites retain the original direct-file support. Only actual directory
        // indexes may be traversed; never visit intermediate game pages or execute scripts.
        if (!isDirectoryIndex(base, first)) return RomCatalog.directIndexEntries(base, initialLinks.asSequence(), permission)

        val entries = linkedMapOf<String, RomEntry>()
        val pending = ArrayDeque<Pair<HttpUrl, Int>>()
        val seen = mutableSetOf(base)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45)
        fun addDirectory(page: HttpUrl, pageLinks: List<String>, depth: Int) {
            RomCatalog.directIndexEntries(page, pageLinks.asSequence(), permission).forEach {
                val url = page.resolve(it.url)
                if (url != null && descendant(base, url) && entries.size < MAX_GAMES) entries[it.url] = it
            }
            if (depth < MAX_DEPTH) {
                childDirectories(base, page, pageLinks).forEach {
                    if (seen.size < MAX_PAGES && seen.add(it)) pending.addLast(it to depth + 1)
                }
            }
        }
        addDirectory(base, initialLinks, 0)
        while (pending.isNotEmpty() && entries.size < MAX_GAMES && System.nanoTime() < deadline) {
            val (dir, depth) = pending.removeFirst()
            // Directory failures are isolated. Redirects and login pages are never followed.
            val body = runCatching {
                indexClient.newCall(Request.Builder().url(dir).build()).execute().use { response ->
                    check(response.isSuccessful && response.request.url == dir)
                    RomCatalog.boundedBody(checkNotNull(response.body))
                }
            }.getOrNull() ?: continue
            if (isDirectoryIndex(dir, body)) addDirectory(dir, links(body), depth)
        }
        return entries.values.toList()
    }

    internal fun parseXml(base: HttpUrl, xml: String, permission: String): List<RomEntry> {
        require(permission.isNotBlank())
        require(!xml.contains("<!DOCTYPE", ignoreCase = true)) { "DTD not permitted" }
        val factory = DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences = false }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        require(document.documentElement.tagName == "gameList") { "Unsupported XML catalog" }
        val games = document.getElementsByTagName("game")
        require(games.length <= MAX_GAMES)
        return (0 until games.length).mapNotNull { index ->
            runCatching {
                val item = games.item(index) as Element
                fun field(name: String) = item.getElementsByTagName(name).item(0)?.textContent.orEmpty().trim()
                val url = base.resolve(field("path")) ?: error("Invalid game path")
                require(sameOrigin(base, url) && url.query == null)
                val filename = url.pathSegments.last()
                val title = field("name").ifBlank { filename.substringBeforeLast('.') }.take(150)
                val image = field("image").takeIf { it.isNotBlank() }?.let { base.resolve(it) }
                    ?.takeIf { sameOrigin(base, it) }?.toString().orEmpty()
                RomCatalog.validate(RomEntry(title, url.toString(), filename, permission, systemHint(url, filename),
                    coverUrl = image, description = field("desc").take(1000)))
            }.getOrNull()
        }.distinctBy { it.url }
    }
}
