// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Only stores index data, not game files. Android may reclaim these cached indexes. */
internal object RomCatalogCache {
    private const val MAX_BYTES = 32L * 1024 * 1024
    private const val MAX_ENTRIES = 20000
    private fun file(context: Context, source: RomSource): File? {
        if (InternetArchiveCatalog.recognize(source.url) == null) return null
        val input = listOf("v1", source.url, source.permission, source.consoles.sorted().joinToString(",")).joinToString("\u0000")
        val key = MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(context.cacheDir, "rom-catalogs/$key.json")
    }

    fun read(context: Context, source: RomSource): List<RomEntry>? = runCatching {
        val file = file(context, source) ?: return null
        if (!file.isFile || file.length() !in 1..MAX_BYTES) return null
        val json = JSONArray(file.readText())
        require(json.length() in 1..MAX_ENTRIES)
        List(json.length()) { index ->
            val item = json.getJSONObject(index)
            RomCatalog.validate(RomEntry(
                title = item.getString("title"),
                url = item.getString("url"),
                filename = item.getString("filename"),
                license = item.getString("license"),
                system = item.getString("system"),
                sha256 = item.optString("sha256"),
                coverUrl = item.optString("coverUrl"),
                description = item.optString("description"),
                packageType = item.optString("packageType"),
                archiveMember = item.optString("archiveMember"),
            ))
        }.filter { InternetArchiveCatalog.includesConsole(RomCatalog.systemFor(it), source.consoles) }.takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun write(context: Context, source: RomSource, entries: List<RomEntry>) {
        runCatching {
            val file = file(context, source) ?: return
            if (entries.isEmpty() || entries.size > MAX_ENTRIES) return
            val json = JSONArray()
            entries.forEach { entry ->
                json.put(JSONObject().put("title", entry.title).put("url", entry.url)
                    .put("filename", entry.filename).put("license", entry.license).put("system", entry.system)
                    .put("sha256", entry.sha256).put("coverUrl", entry.coverUrl).put("description", entry.description)
                    .put("packageType", entry.packageType).put("archiveMember", entry.archiveMember))
            }
            val bytes = json.toString().toByteArray()
            if (bytes.size > MAX_BYTES) return
            file.parentFile?.mkdirs()
            val temp = File.createTempFile("catalog-", ".tmp", file.parentFile)
            try {
                temp.writeBytes(bytes)
                check(temp.renameTo(file))
            } finally {
                temp.delete()
            }
            file.parentFile?.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }
                ?.drop(6)?.forEach { it.delete() }
        }
    }
}
