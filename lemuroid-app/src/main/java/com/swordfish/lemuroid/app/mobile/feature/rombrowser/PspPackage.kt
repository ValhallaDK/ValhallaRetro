// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

internal object PspPackage {
    private const val MAX_BYTES = 8L * 1024 * 1024 * 1024
    private const val RESERVED = 64L * 1024 * 1024

    /** Extract one homebrew game and its sibling assets into an unpublished staging directory. */
    fun unpack(zipFile: File, target: File, slug: String, checkActive: () -> Unit = {}) {
        require(slug.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        check(target.mkdir()) { "Cannot create PSP staging directory" }
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().asSequence().take(10001).toList()
            require(entries.size in 1..10000) { "Too many package entries" }
            val paths = entries.associateWith { entry ->
                val path = entry.name.trimEnd('/')
                require(path.isNotBlank() && path.split('/').all {
                    it.isNotBlank() && it != "." && it != ".." && it.none { ch -> ch in "\\:" || ch.isISOControl() }
                }) { "Unsafe package path" }
                path
            }
            val launchers = paths.filter { (entry, path) -> !entry.isDirectory && path.substringAfterLast('/').equals("EBOOT.PBP", true) }
            require(launchers.size == 1) { "PSP package must contain exactly one EBOOT.PBP" }
            val launcher = launchers.values.single()
            val prefix = launcher.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val selected = paths.filter { (entry, path) -> !entry.isDirectory && path.startsWith(prefix) }
            var expected = 0L
            selected.keys.forEach {
                require(it.size in 0..MAX_BYTES) { "Unsafe package size" }
                expected += it.size
                require(expected <= MAX_BYTES) { "PSP package exceeds storage limit" }
            }
            check(expected <= target.usableSpace - RESERVED) { "Not enough storage" }
            val seen = mutableSetOf<String>()
            var written = 0L
            for ((entry, path) in selected) {
                checkActive()
                val relative = if (path == launcher) "EBOOT.PBP" else path.removePrefix(prefix)
                require(!relative.startsWith(".valhalla-psp-package", true) && seen.add(relative.lowercase(Locale.ROOT))) { "Duplicate or reserved package file" }
                val destination = File(target, relative).canonicalFile
                require(destination.path.startsWith(target.canonicalPath + File.separator)) { "Unsafe package path" }
                check(destination.parentFile?.let { it.isDirectory || it.mkdirs() } == true && !destination.exists())
                var fileBytes = 0L
                zip.getInputStream(entry).use { input ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            checkActive()
                            val size = input.read(buffer)
                            if (size < 0) break
                            written += size
                            fileBytes += size
                            check(written <= MAX_BYTES && fileBytes <= entry.size) { "PSP package exceeds declared size" }
                            output.write(buffer, 0, size)
                        }
                    }
                }
                check(fileBytes == entry.size) { "Incomplete PSP package file" }
            }
        }
        val boot = File(target, "EBOOT.PBP")
        val magic = ByteArray(4)
        require(boot.inputStream().use { it.read(magic) } == 4 && magic.contentEquals(byteArrayOf(0, 0x50, 0x42, 0x50))) {
            "Invalid PSP executable"
        }
        // Scanner uses a distinct logical filename for each package to avoid save-state collisions.
        File(target, ".valhalla-psp-package").writeText("psp-store-$slug.pbp")
    }
}
