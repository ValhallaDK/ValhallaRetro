// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import android.content.Context
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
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
)

internal object RomCatalog {
    private const val MAX_CATALOG_BYTES = 2 * 1024 * 1024
    private const val MAX_ENTRIES = 5000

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
        val system = entry.system.trim().lowercase(Locale.ROOT)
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
        val cover = entry.coverUrl.trim().takeIf { it.isNotEmpty() }?.let(::validUrl).orEmpty()
        require(entry.description.length <= 1000) { "Description too long" }
        return entry.copy(url = validUrl(entry.url), filename = filename, system = system, sha256 = hash, coverUrl = cover)
    }

    fun read(source: String): List<RomEntry> {
        val url = validUrl(source)
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            check(response.request.url.isHttps) { "Insecure redirect" }
            val body = checkNotNull(response.body)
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
            val root = JSONObject(String(bytes, Charsets.UTF_8))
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

    fun systemFor(entry: RomEntry): String =
        entry.system.ifEmpty {
            GameSystem.findByUniqueFileExtension(entry.filename.substringAfterLast('.'))?.id?.dbname.orEmpty()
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
