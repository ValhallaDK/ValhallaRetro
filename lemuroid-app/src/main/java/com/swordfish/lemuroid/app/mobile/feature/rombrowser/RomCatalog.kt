// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import android.content.Context
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class RomEntry(
    val title: String,
    val url: String,
    val filename: String,
    val license: String,
    val system: String,
    val sha256: String = "",
    val coverUrl: String = "",
    val description: String = "",
    val packageType: String = "",
    val archiveMember: String = "",
)

internal data class RomSource(
    val url: String,
    val name: String,
    val permission: String = "",
    val consoles: Set<String> = emptySet(),
)

internal object RomCatalog {
    private const val MAX_CATALOG_BYTES = 2 * 1024 * 1024
    private const val MAX_ENTRIES = 5000
    const val OWNER_PERMISSION = "User-confirmed authorized source"

    val client: OkHttpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    fun validUrl(value: String): String {
        require(value.length <= 2048) { "URL too long" }
        val url = value.trim().toHttpUrlOrNull() ?: error("Invalid URL")
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty()) { "Use HTTPS without embedded credentials" }
        return url.toString()
    }

    fun validate(entry: RomEntry): RomEntry {
        val filename = entry.filename.trim()
        require(filename.length in 1..180 && filename != "." && filename != ".." &&
            !filename.startsWith(".") && filename.none { it in "/\\:" || it.isISOControl() }) {
            "Invalid filename"
        }
        val extension = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val rawSystem = entry.system.trim().lowercase(Locale.ROOT)
        val system = ArcadeRomIdentity.systemFromLabel(rawSystem)?.dbname ?: rawSystem.ifEmpty {
            if (extension == "zip") {
                val hint = entry.url.toHttpUrlOrNull()?.let { DirectoryCatalog.systemHint(it, filename) }
                hint?.takeIf { ArcadeRomIdentity.isArcade(SystemID.entries.firstOrNull { id -> id.dbname == it }) }.orEmpty()
            } else ""
        }
        val supported = GameSystem.all().flatMap { it.supportedExtensions + it.uniqueExtensions }.toSet() + "zip"
        require(extension in supported) { "Unsupported ROM extension" }
        require(system.isEmpty() || SystemID.entries.any { it.dbname == system }) { "Unknown console identifier" }
        if (system.isNotEmpty() && extension != "zip") {
            val gameSystem = GameSystem.findById(system)
            require(extension in gameSystem.supportedExtensions + gameSystem.uniqueExtensions) { "File extension does not match console" }
        }
        require(entry.title.isNotBlank() && entry.title.length <= 150) { "Invalid title" }
        require(entry.license.isNotBlank() && entry.license.length <= 160) { "A distribution license or permission is required" }
        val hash = entry.sha256.trim().lowercase(Locale.ROOT)
        require(hash.isEmpty() || hash.matches(Regex("[0-9a-f]{64}"))) { "Invalid SHA-256" }
        require(entry.packageType.isEmpty() || (entry.packageType == StoreAdapters.PSP_PACKAGE &&
            system == "psp" && extension == "zip" && StoreAdapters.isPspDownload(entry.url))) { "Invalid PSP package" }
        require(entry.archiveMember.isEmpty() || (entry.packageType.isEmpty() &&
            RemoteZip.safePath(entry.archiveMember) && entry.archiveMember.substringAfterLast('/') == filename &&
            entry.url.toHttpUrlOrNull()?.pathSegments?.lastOrNull()?.endsWith(".zip", ignoreCase = true) == true)) { "Invalid archive member" }
        val cover = entry.coverUrl.trim().takeIf { it.isNotEmpty() }?.let(::validUrl).orEmpty()
        require(entry.description.length <= 1000) { "Description too long" }
        return entry.copy(url = validUrl(entry.url), filename = filename, system = system, sha256 = hash, coverUrl = cover)
    }

    internal fun boundedBody(body: okhttp3.ResponseBody): String {
        val bytes = body.byteStream().use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                check(output.size() + count <= MAX_CATALOG_BYTES) { "Catalog too large" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return String(bytes, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
    }

    fun read(source: RomSource): List<RomEntry> {
        val url = validUrl(source.url)
        if (url == HomebrewHub.SOURCE_URL) return HomebrewHub.read()
        InternetArchiveCatalog.read(url, source.permission, source.consoles)?.let { return it }
        StoreAdapters.read(url)?.let { return it }
        if (url.toHttpUrlOrNull()?.pathSegments?.lastOrNull()?.endsWith(".zip", ignoreCase = true) == true) {
            require(source.permission.isNotBlank()) { "A distribution license or permission is required for ZIP catalogs" }
            return RemoteZip.catalogEntries(url, source.permission, DirectoryCatalog.consoleFromName(url.toHttpUrlOrNull()!!.pathSegments.last()))
                .also { require(it.isNotEmpty()) { "No supported ROM files found inside ZIP" } }
        }
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            check(response.request.url.isHttps) { "Insecure redirect" }
            val contents = boundedBody(checkNotNull(response.body))
            if (contents.startsWith("<")) {
                require(source.permission.isNotBlank()) { "A distribution license or permission is required for file indexes" }
                val entries = DirectoryCatalog.read(response.request.url, contents, source.permission)
                require(entries.isNotEmpty()) { "No supported direct ROM links or directory index found. Download pages requiring scripts, login or access checks are not supported." }
                return entries
            }
            val root = JSONObject(contents)
            val items = root.getJSONArray("roms")
            require(items.length() <= MAX_ENTRIES) { "Too many catalog entries" }
            return List(items.length()) { index ->
                val item = items.getJSONObject(index)
                val filename = item.getString("filename")
                val link = response.request.url.resolve(item.getString("url")) ?: error("Invalid ROM link")
                validate(
                    RomEntry(
                        title = item.getString("title"),
                        url = link.toString(),
                        filename = filename,
                        license = item.getString("license"),
                        system = item.optString("system"),
                        sha256 = item.optString("sha256"),
                        coverUrl = item.optString("coverUrl").takeIf { it.isNotBlank() }
                            ?.let { response.request.url.resolve(it)?.toString() ?: error("Invalid cover URL") }.orEmpty(),
                        description = item.optString("description"),
                    ),
                )
            }
        }
    }

    // Only direct file links on the supplied page, no crawling, scripts, cookies,
    // intermediary download pages, or host-specific extraction.
    internal fun directIndexEntries(base: HttpUrl, links: Sequence<String>, permission: String): List<RomEntry> {
        require(permission.isNotBlank() && permission.length <= 160)
        return links.take(MAX_ENTRIES * 2).mapNotNull { link ->
            runCatching {
                val url = base.resolve(link)?.newBuilder()?.fragment(null)?.build() ?: error("Invalid link")
                require(url.host == base.host && url.port == base.port)
                val filename = url.pathSegments.last()
                val title = filename.substringBeforeLast('.').replace('_', ' ').take(150)
                validate(RomEntry(title, url.toString(), filename, permission, DirectoryCatalog.systemHint(url, filename)))
            }.getOrNull()
        }.distinctBy { it.url }.take(MAX_ENTRIES).toList()
    }

    fun newSource(url: String, name: String, permission: String, consoles: Set<String> = emptySet()): RomSource {
        val original = validUrl(url)
        val recognized = StoreAdapters.recognize(original)
        val normalized = recognized?.first ?: original
        val label = name.trim().ifEmpty { recognized?.second ?: normalized.toHttpUrlOrNull()!!.host }
        require(label.length <= 80 && permission.trim().length <= 160)
        val validConsoles = consoles.filter { id -> GameSystem.all().any { it.id.dbname == id } }.toSet()
        return RomSource(normalized, label, permission.trim(), validConsoles)
    }

    // Built-in, publisher-authorized homebrew catalogs. No commercial ROMs are bundled.
    internal fun defaultSources(): List<RomSource> =
        listOf(StoreAdapters.RETRO_URL, StoreAdapters.PSP_URL, HomebrewHub.SOURCE_URL)
            .map { newSource(it, "", "") }

    internal fun addDefaultSources(existing: List<RomSource>): List<RomSource> =
        (existing + defaultSources()).distinctBy { it.url }

    fun configuredSources(context: Context): List<RomSource> {
        val prefs = context.getSharedPreferences("rom_browser", Context.MODE_PRIVATE)
        val saved = prefs.getString("configured_sources", null)
        val existing = if (saved == null) {
            sources(context).mapNotNull { runCatching { newSource(it, "", "") }.getOrNull() }
        } else {
            runCatching {
                val json = JSONArray(saved)
                List(json.length()) { index ->
                    val item = json.getJSONObject(index)
                    val consoles = item.optJSONArray("consoles")
                    val selected = if (consoles == null) emptySet() else (0 until consoles.length()).map { consoles.getString(it) }.toSet()
                    newSource(item.getString("url"), item.optString("name"), item.optString("permission"), selected)
                }
            }.getOrDefault(emptyList())
        }

        // Seed both new installations and existing installs exactly once.
        // A store removed by the user stays removed on subsequent launches.
        if (prefs.getBoolean("default_homebrew_stores_v1", false)) return existing
        val merged = addDefaultSources(existing)
        prefs.edit()
            .putString("configured_sources", encodeSources(merged))
            .putBoolean("default_homebrew_stores_v1", true)
            .apply()
        return merged
    }

    private fun encodeSources(sources: List<RomSource>): String {
        val json = JSONArray()
        sources.forEach { source ->
            json.put(JSONObject().put("url", source.url).put("name", source.name).put("permission", source.permission)
                .put("consoles", JSONArray(source.consoles.sorted())))
        }
        return json.toString()
    }

    fun saveConfiguredSources(context: Context, sources: List<RomSource>) {
        context.getSharedPreferences("rom_browser", Context.MODE_PRIVATE).edit()
            .putString("configured_sources", encodeSources(sources))
            .putBoolean("default_homebrew_stores_v1", true)
            .apply()
    }

    fun systemFor(entry: RomEntry): String =
        entry.system.ifEmpty {
            GameSystem.findByUniqueFileExtension(entry.filename.substringAfterLast('.').lowercase(Locale.ROOT))?.id?.dbname.orEmpty()
        }

    fun sources(context: Context, key: String = "sources"): List<String> {
        val saved = context.getSharedPreferences("rom_browser", Context.MODE_PRIVATE).getString(key, "[]")
        return runCatching {
            val json = JSONArray(saved ?: "[]")
            List(json.length()) { json.getString(it) }
        }.getOrDefault(emptyList())
    }

    fun saveSources(context: Context, sources: List<String>, key: String = "sources") {
        context.getSharedPreferences("rom_browser", Context.MODE_PRIVATE)
            .edit().putString(key, JSONArray(sources).toString()).apply()
    }
}
