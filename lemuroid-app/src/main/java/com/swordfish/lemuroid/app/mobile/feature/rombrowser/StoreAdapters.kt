// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.StringReader
import org.xml.sax.InputSource
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Opt-in adapters for the original publishers' public homebrew catalogs. */
internal object StoreAdapters {
    const val PSP_URL = "https://store.ppsspp.org/index.json"
    const val RETRO_URL = "https://retrobrews.github.io/"
    const val PSP_PACKAGE = "psp-homebrew"
    private const val RETRO_PERMISSION = "RetroBrews: free distribution from original project only; see individual terms"
    private val retroRepos = linkedMapOf(
        "nes-games" to "nes",
        "snes-games" to "snes",
        "gba-games" to "gba",
        "gbc-games" to "gbc",
        "md-games" to "md",
        "sms-games" to "sms",
    )
    private val slug = Regex("[A-Za-z0-9_-]{1,100}")

    fun recognize(value: String): Pair<String, String>? {
        InternetArchiveCatalog.recognize(value)?.let { return it }
        val url = value.toHttpUrl()
        if (!url.isHttps || url.port != 443 || url.query != null) return null
        val path = url.encodedPath.trimEnd('/')
        return when {
            url.host == "store.ppsspp.org" && path in setOf("", "/index.json") ->
                PSP_URL to "PPSSPP Store"
            url.host == "hh3.gbdev.io" && path in setOf("", "/api/search") ->
                HomebrewHub.SOURCE_URL to "Homebrew Hub"
            url.host == "retrobrews.github.io" && path.isEmpty() ->
                RETRO_URL to "RetroBrews"
            url.host == "github.com" && path == "/retrobrews" ->
                RETRO_URL to "RetroBrews"
            else -> retroRepos.keys.firstNotNullOfOrNull { repo ->
                if ((url.host == "github.com" && path in setOf("/retrobrews/$repo", "/retrobrews/$repo/blob/master/gamelist.xml")) ||
                    (url.host == "raw.githubusercontent.com" && path == "/retrobrews/$repo/master/gamelist.xml")) {
                    retroFeed(repo) to "RetroBrews - ${retroRepos.getValue(repo).uppercase(Locale.ROOT)}"
                } else {
                    null
                }
            }
        }
    }

    private fun retroFeed(repo: String) = "https://raw.githubusercontent.com/retrobrews/$repo/master/gamelist.xml"

    fun isPspDownload(value: String): Boolean {
        val url = runCatching { value.toHttpUrl() }.getOrNull() ?: return false
        return url.isHttps && url.host == "store.ppsspp.org" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.query == null &&
            url.pathSegments.size == 2 && url.pathSegments[0] == "files" &&
            url.pathSegments[1].endsWith(".zip") && slug.matches(url.pathSegments[1].removeSuffix(".zip"))
    }

    fun read(url: String): List<RomEntry>? {
        val entries = when (url) {
            PSP_URL -> parsePsp(JSONObject(fetch(PSP_URL)))
            RETRO_URL -> retroRepos.keys.flatMap { repo -> parseRetro(repo, fetch(retroFeed(repo))) }
            else -> {
                val repo = retroRepos.keys.firstOrNull { retroFeed(it) == url } ?: return null
                parseRetro(repo, fetch(url))
            }
        }
        check(entries.isNotEmpty()) { "No supported homebrew games found" }
        return entries.distinctBy { it.url }
    }

    private fun fetch(value: String): String {
        val url = value.toHttpUrl()
        return RomCatalog.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "Store HTTP ${response.code}" }
            check(response.request.url.isHttps && response.request.url.host == url.host) { "Unexpected store redirect" }
            RomCatalog.boundedBody(checkNotNull(response.body))
        }
    }

    internal fun parsePsp(root: JSONObject): List<RomEntry> {
        require(root.optString("type") == "PPSSPP Store" && root.optString("version") == "1") {
            "Unknown PPSSPP catalog format"
        }
        val items = root.getJSONArray("entries")
        require(items.length() <= 5000)
        val base = PSP_URL.toHttpUrl()
        return (0 until items.length()).mapNotNull { index ->
            runCatching {
                val item = items.getJSONObject(index)
                require(item.optString("category") in setOf("actiongame", "puzzlegame", "strategygame", "adventuregame", "rpg", "sportsgame", "racinggame"))
                val license = item.getString("license")
                require(license.lowercase(Locale.ROOT) in setOf("freeware", "gpl", "gplv2", "gplv3", "mit", "bsd", "public domain", "cc0"))
                val file = item.getString("file")
                require(slug.matches(file))
                val link = item.optString("download-url").ifBlank { "/files/$file.zip" }
                val download = base.resolve(link)?.toString() ?: error("Invalid download")
                require(isPspDownload(download))
                val localized = item.optJSONObject("da_DK")
                val english = item.getJSONObject("en_US")
                val title = localized?.optString("name").orEmpty().ifBlank { english.getString("name") }
                val description = localized?.optString("description").orEmpty().ifBlank { english.optString("description") }
                val cover = item.optString("icon-url").takeIf { it.isNotBlank() }?.let { base.resolve(it) }
                    ?.takeIf { it.isHttps && it.host == base.host }?.toString().orEmpty()
                RomCatalog.validate(
                    RomEntry(title.take(150), download, "$file.zip", "PPSSPP Store: $license", "psp",
                        coverUrl = cover, description = description.take(1000), packageType = PSP_PACKAGE),
                )
            }.getOrNull()
        }
    }

    internal fun parseRetro(repo: String, xml: String): List<RomEntry> {
        val system = retroRepos.getValue(repo)
        // A DTD is never needed. Reject it before parsing, including on Android's XML implementation.
        require(!xml.contains("<!DOCTYPE", ignoreCase = true)) { "DTD not permitted" }
        val factory = DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences = false }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        require(document.documentElement.tagName == "gameList") { "Unknown RetroBrews catalog format" }
        val items = document.getElementsByTagName("game")
        require(items.length <= 5000)
        val base = retroFeed(repo).toHttpUrl()
        fun safeFile(value: String): String {
            val name = value.trim().removePrefix("./")
            require(name.isNotEmpty() && !name.startsWith(".") && name.none { it in "/\\:" || it.isISOControl() })
            return name
        }
        fun fileUrl(name: String): HttpUrl = base.newBuilder()
            .removePathSegment(base.pathSegments.lastIndex).addPathSegment(name).build()
        return (0 until items.length).mapNotNull { index ->
            runCatching {
                val item = items.item(index) as Element
                fun field(name: String) = item.getElementsByTagName(name).item(0)?.textContent.orEmpty().trim()
                val name = safeFile(field("path"))
                val extension = name.substringAfterLast('.').lowercase(Locale.ROOT)
                // Do not mistake unrelated binaries or archives for games.
                val entrySystem = if (repo == "gbc-games" && extension == "gb") "gb" else system
                require(extension in when (entrySystem) {
                    "nes" -> setOf("nes")
                    "snes" -> setOf("smc", "sfc")
                    "gba" -> setOf("gba")
                    "gb" -> setOf("gb")
                    "gbc" -> setOf("gbc")
                    "md" -> setOf("md", "bin", "smd")
                    "sms" -> setOf("sms")
                    else -> emptySet()
                })
                // RetroBrews explicitly identifies these raw BIN files as Mega Drive ROMs.
                val filename = if (entrySystem == "md" && extension == "bin") name.substringBeforeLast('.') + ".md" else name
                val image = runCatching { safeFile(field("image")) }.getOrNull()
                    ?.takeIf { it.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg") }
                    ?.let { fileUrl(it).toString() }.orEmpty()
                RomCatalog.validate(
                    RomEntry(field("name").ifBlank { name.substringBeforeLast('.') }.take(150),
                        fileUrl(name).toString(), filename, RETRO_PERMISSION, entrySystem,
                        coverUrl = image, description = field("desc").take(1000)),
                )
            }.getOrNull()
        }
    }
}
