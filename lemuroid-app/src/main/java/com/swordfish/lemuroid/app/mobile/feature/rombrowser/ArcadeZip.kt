// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import java.io.File
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** Structural and CRC integrity check, not a core-specific DAT/ROMset audit. */
internal object ArcadeZip {
    fun validate(file: File, checkCancelled: () -> Unit = {}) {
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            require(entries.isNotEmpty()) { "Arcade ROM ZIP contains no files" }
            require(entries.none { it.name.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("zip", "7z", "rar") }) {
                "This is an archive of ROM sets. Select an individual game ZIP instead."
            }
            val buffer = ByteArray(64 * 1024)
            for (entry in entries) {
                val crc = CRC32()
                var size = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        checkCancelled()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= entry.size) { "Invalid arcade ROM size: ${entry.name}" }
                        crc.update(buffer, 0, count)
                    }
                }
                require(size == entry.size && crc.value == entry.crc) { "Corrupt arcade ROM: ${entry.name}" }
            }
        }
    }
}
