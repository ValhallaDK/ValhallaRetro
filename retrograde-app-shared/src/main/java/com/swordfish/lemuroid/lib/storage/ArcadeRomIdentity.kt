package com.swordfish.lemuroid.lib.storage

import com.swordfish.lemuroid.lib.library.SystemID
import java.io.File

/** An arcade set is identified by its original ZIP basename and explicitly chosen core. */
object ArcadeRomIdentity {
    private val mameLabel = Regex("(?<![a-z0-9])mame[\\W_]*2003[\\W_]*plus(?![a-z])", RegexOption.IGNORE_CASE)
    private val fbneoLabel = Regex("(?<![a-z0-9])(?:fb[\\W_]*neo|final[\\W_]*burn[\\W_]*neo)(?![a-z])", RegexOption.IGNORE_CASE)
    private val entryKey = Regex("[0-9a-f]{64}")

    fun isArcade(system: SystemID?): Boolean =
        system == SystemID.MAME2003PLUS || system == SystemID.FBNEO

    fun systemFromLabel(label: String): SystemID? {
        val mame = mameLabel.containsMatchIn(label)
        val fbneo = fbneoLabel.containsMatchIn(label)
        return when {
            mame && !fbneo -> SystemID.MAME2003PLUS
            fbneo && !mame -> SystemID.FBNEO
            else -> null
        }
    }

    /** Trust only the downloader's exact root/system/entry-key/original.zip layout. */
    fun managedSystem(root: File, file: File): SystemID? =
        runCatching {
            if (!file.extension.equals("zip", true)) return@runCatching null
            val canonical = file.canonicalFile
            val keyDirectory = canonical.parentFile ?: return@runCatching null
            val systemDirectory = keyDirectory.parentFile ?: return@runCatching null
            if (!canonical.extension.equals("zip", true) ||
                !entryKey.matches(keyDirectory.name) ||
                systemDirectory.parentFile != root.canonicalFile
            ) return@runCatching null
            SystemID.entries.firstOrNull { isArcade(it) && it.dbname == systemDirectory.name }
        }.getOrNull()
}
