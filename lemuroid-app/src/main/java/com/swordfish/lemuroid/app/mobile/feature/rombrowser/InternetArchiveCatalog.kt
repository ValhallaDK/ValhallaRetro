// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import com.swordfish.lemuroid.lib.library.GameSystem
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/** User-added public Internet Archive software catalogs. License metadata is informational, not verified permission. */
internal object InternetArchiveCatalog {
    internal const val UNKNOWN_LICENSE = "License information unavailable or unverified — download only with permission"
    private const val PAGE_SIZE = 300
    private const val MAX_FILES = 15000
    private const val MAX_GAMES = 20000
    private const val MAX_ROM_BYTES = 4L * 1024 * 1024 * 1024
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    private val client by lazy {
        RomCatalog.client.newBuilder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    }

    private fun itemId(value: String): String? {
        val url = value.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.host !in setOf("archive.org", "www.archive.org") || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        val parts = url.pathSegments.dropLastWhile { it.isEmpty() }
        if (parts.size != 2 || parts[0] !in setOf("details", "download", "metadata")) return null
        return parts[1].takeIf { idPattern.matches(it) }
    }

    fun recognize(value: String): Pair<String, String>? {
        val id = itemId(value) ?: return null
        return "https://archive.org/details/$id" to ("Internet Archive: " + id.replace('_', ' ').replace('-', ' ')).take(80)
    }

    private fun urlFor(vararg segments: String): HttpUrl =
        HttpUrl.Builder().scheme("https").host("archive.org").apply {
            segments.forEach { addPathSegment(it) }
        }.build()

    private fun fetch(url: HttpUrl): JSONObject =
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful && response.request.url == url) { "Internet Archive HTTP ${response.code}" }
            val result = JSONObject(RomCatalog.boundedBody(checkNotNull(response.body)))
            check(!result.has("error")) { "Internet Archive item unavailable" }
            result
        }

    private fun restricted(item: JSONObject): Boolean =
        listOf("private", "access-restricted-item", "is_dark", "restricted").any {
            item.optString(it).lowercase(Locale.ROOT) in setOf("true", "1", "yes")
        }

    internal fun licenseOf(item: JSONObject): String? {
        fun map(value: String): String? {
            val text = value.trim().lowercase(Locale.ROOT)
            if (text in setOf("public domain", "cc0", "cc0-1.0", "unlicense", "mit", "gpl-2.0-only", "gpl-3.0-only",
                    "gpl-2.0-or-later", "gpl-3.0-or-later", "bsd-2-clause", "bsd-3-clause", "apache-2.0")) return value.trim()
            val uri = text.toHttpUrlOrNull() ?: return null
            if (uri.host !in setOf("creativecommons.org", "www.creativecommons.org")) return null
            val parts = uri.pathSegments.dropLastWhile { it.isEmpty() }
            if (parts == listOf("publicdomain", "zero", "1.0")) return "CC0 1.0"
            if (parts == listOf("publicdomain", "mark", "1.0")) return "Public Domain Mark 1.0"
            if (parts.size == 3 && parts[0] == "licenses" &&
                parts[1] in setOf("by", "by-sa", "by-nc", "by-nc-sa", "by-nd", "by-nc-nd") &&
                parts[2] in setOf("1.0", "2.0", "2.5", "3.0", "4.0")) {
                return "CC ${parts[1].uppercase(Locale.ROOT)} ${parts[2]}"
            }
            return null
        }
        // Do not infer distribution permission from descriptions, availability or the archive host.
        for (field in listOf("licenseurl", "license", "rights")) {
            if (item.has(field) && !item.isNull(field)) {
                val value = item.opt(field)
                if (value is JSONArray) {
                    if (value.length() != 1) return null
                    return map(value.optString(0))
                }
                return map(item.optString(field))
            }
        }
        return null
    }

    fun read(value: String, permission: String, consoles: Set<String> = emptySet()): List<RomEntry>? {
        val id = itemId(value) ?: return null
        val info = fetch(urlFor("metadata", id, "metadata")).getJSONObject("result")
        check(!restricted(info)) { "Internet Archive item is restricted" }
        check(info.optString("mediatype") == "software") { "This Internet Archive item is not a software catalog" }
        val count = fetch(urlFor("metadata", id, "files_count")).optInt("result", -1)
        check(count in 1..MAX_FILES) { "Archive file list is empty or too large (maximum $MAX_FILES files)" }
        val entries = linkedMapOf<String, RomEntry>()
        val archives = linkedMapOf<String, Pair<String, String>>()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
        for (start in 0 until count step PAGE_SIZE) {
            check(System.nanoTime() < deadline) { "Archive catalog timed out; choose a smaller item" }
            val url = urlFor("metadata", id, "files").newBuilder()
                .addQueryParameter("start", start.toString())
                .addQueryParameter("count", minOf(PAGE_SIZE, count - start).toString())
                .build()
            val page = fetch(url).getJSONArray("result")
            check(page.length() in 1..PAGE_SIZE) { "Incomplete archive file catalog" }
            parseFiles(id, info, page).filter { includesConsole(it.system, consoles) }.forEach {
                if (entries.size < MAX_GAMES) entries[it.url] = it
            }
            if (permission.isNotBlank()) {
                for (i in 0 until page.length()) {
                    val file = page.optJSONObject(i) ?: continue
                    val name = file.optString("name")
                    if (restricted(file) || file.optString("source") != "original" ||
                        !RemoteZip.safePath(name) || !name.endsWith(".zip", true)) continue
                    val console = DirectoryCatalog.consoleFromName(name.substringAfterLast('/'))
                    if (console.isBlank() || !includesConsole(console, consoles) || archives.size >= 24) continue
                    val license = licenseOf(file) ?: licenseOf(info)
                    val label = license?.let { "Internet Archive metadata: $it" } ?: UNKNOWN_LICENSE
                    archives[urlFor("download", id, *name.split('/').toTypedArray()).toString()] = console to label
                }
            }
        }
        // Inspect only named console bundles, never fetch a complete archive. Keep independent games even if a server refuses ranges.
        for ((archiveUrl, pair) in archives) {
            if (System.nanoTime() >= deadline || entries.size >= MAX_GAMES) break
            runCatching { RemoteZip.catalogEntries(archiveUrl, pair.second, pair.first) }.getOrDefault(emptyList())
                .filter { includesConsole(it.system, consoles) }.forEach {
                if (entries.size < MAX_GAMES) entries[it.url + "\u0000" + it.archiveMember] = it
            }
        }
        check(entries.isNotEmpty()) { "No supported public ROM files found in this item" }
        return entries.values.toList()
    }

    internal fun includesConsole(system: String, consoles: Set<String>): Boolean =
        consoles.isEmpty() || system in consoles

    internal fun parseFiles(id: String, info: JSONObject, files: JSONArray): List<RomEntry> {
        require(idPattern.matches(id) && !restricted(info))
        val itemLicense = licenseOf(info)
        return (0 until files.length()).mapNotNull { index ->
            runCatching {
                val file = files.getJSONObject(index)
                require(!restricted(file) && file.optString("source") == "original")
                val actualLicense = if (listOf("licenseurl", "license", "rights").any { file.has(it) }) {
                    licenseOf(file)
                } else {
                    itemLicense
                }
                val path = file.getString("name").split('/')
                require(path.isNotEmpty() && path.size <= 12 && path.all {
                    it.isNotBlank() && it !in setOf(".", "..") && !it.startsWith(".") &&
                        it.none { ch -> ch == '\\' || ch == ':' || ch.isISOControl() }
                })
                val filename = path.last()
                val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
                // Multi-file disc descriptor and playlist files cannot be imported alone.
                require(ext !in setOf("cue", "m3u", "m3u8", "7z", "rar"))
                // A named console bundle is an index source, not a playable ROM itself.
                require(ext != "zip" || DirectoryCatalog.consoleFromName(filename).isBlank())
                val size = file.optLong("size", -1)
                require(size in 1..MAX_ROM_BYTES)
                val url = urlFor("download", id, *path.toTypedArray())
                val hint = DirectoryCatalog.systemHint(url, filename)
                val inferred = GameSystem.findByUniqueFileExtension(ext)?.id?.dbname.orEmpty()
                val system = hint.ifEmpty { inferred }
                // Do not present arbitrary archives, BIOS packs or other software as playable ROMs.
                require(system.isNotBlank())
                val title = filename.substringBeforeLast('.').replace('_', ' ').take(150)
                require(!title.contains("bios", ignoreCase = true) && !title.contains("firmware", ignoreCase = true))
                val licenseLabel = actualLicense?.let { "Internet Archive metadata: $it" } ?: UNKNOWN_LICENSE
                RomCatalog.validate(RomEntry(title, url.toString(), filename, licenseLabel, system))
            }.getOrNull()
        }.distinctBy { it.url }
    }
}
