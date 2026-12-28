/*
 * LocalGameLibraryProvider.kt
 *
 * Copyright (C) 2017 Retrograde Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.swordfish.lemuroid.lib.storage.local

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.leanback.preference.LeanbackPreferenceFragment
import com.swordfish.lemuroid.common.kotlin.extractEntryToFile
import com.swordfish.lemuroid.common.kotlin.isZipped
import com.swordfish.lemuroid.lib.R
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.library.db.entity.DataFile
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import com.swordfish.lemuroid.lib.storage.BaseStorageFile
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import com.swordfish.lemuroid.lib.storage.RomFiles
import com.swordfish.lemuroid.lib.storage.StorageFile
import com.swordfish.lemuroid.lib.storage.StorageProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

class LocalStorageProvider(
    private val context: Context,
    private val directoriesManager: DirectoriesManager,
) : StorageProvider {
    override val id: String = "local"

    override val name: String = context.getString(R.string.local_storage)

    override val uriSchemes = listOf("file")

    override val prefsFragmentClass: Class<LeanbackPreferenceFragment>? = null

    override val enabledByDefault = true

    override fun listBaseStorageFiles(): Flow<List<BaseStorageFile>> =
        flow {
            val root = getExternalFolder() ?: directoriesManager.getInternalRomsDirectory()
            val downloaded = directoriesManager.getDownloadedRomsDirectory()
            walkDirectory(root).collect { emit(it) }
            // Avoid walking the same files twice if a legacy directory contains downloaded ROMs.
            if (downloaded.canonicalPath != root.canonicalPath &&
                !downloaded.canonicalPath.startsWith(root.canonicalPath.trimEnd(File.separatorChar) + File.separator)) {
                walkDirectory(downloaded).collect { emit(it) }
            }
        }

    override fun getStorageFile(baseStorageFile: BaseStorageFile): StorageFile? {
        val file = baseStorageFile.uri.path?.let { File(it) }
        val packageFile = file?.parentFile?.let { pspPackage(it) }
        if (packageFile != null && packageFile.uri == baseStorageFile.uri) {
            return StorageFile(packageFile.name, packageFile.size, uri = packageFile.uri, path = packageFile.path, systemID = SystemID.PSP)
        }
        // Arcade cores read a complete set, not a single entry from the ZIP.
        val arcadeSystem = file?.let { ArcadeRomIdentity.managedSystem(directoriesManager.getDownloadedRomsDirectory(), it) }
        if (arcadeSystem != null) {
            return StorageFile(baseStorageFile.name, baseStorageFile.size, uri = baseStorageFile.uri,
                path = baseStorageFile.path, systemID = arcadeSystem)
        }
        return DocumentFileParser.parseDocumentFile(context, baseStorageFile)
    }

    // Only the app-managed PSP store directory can use this package marker.
    // Keep sibling assets on disk but do not index them as independent games.
    private fun pspPackage(directory: File): BaseStorageFile? {
        val root = File(directoriesManager.getDownloadedRomsDirectory(), "psp")
        if (directory.parentFile?.canonicalFile != root.canonicalFile) return null
        val marker = File(directory, ".valhalla-psp-package")
        val boot = File(directory, "EBOOT.PBP")
        if (!marker.isFile || marker.length() !in 1..160 || !boot.isFile) return null
        val name = marker.readText().trim()
        if (!name.matches(Regex("psp-store-[A-Za-z0-9_-]{1,100}\\.pbp"))) return null
        return BaseStorageFile(name, boot.length(), boot.toUri(), boot.path)
    }

    private fun getExternalFolder(): File? {
        val prefString = context.getString(R.string.pref_key_legacy_external_folder)
        val preferenceManager = SharedPreferencesHelper.getLegacySharedPreferences(context)
        return preferenceManager.getString(prefString, null)?.let { File(it) }
    }

    private fun walkDirectory(rootDirectory: File): Flow<List<BaseStorageFile>> =
        flow {
            val directories = mutableListOf(rootDirectory)
            val downloadRoot = directoriesManager.getDownloadedRomsDirectory()

            while (directories.isNotEmpty()) {
                val directory = directories.removeAt(0)
                val psp = pspPackage(directory)
                if (psp != null) {
                    emit(listOf(psp))
                    continue
                }
                val groups =
                    directory
                        .listFiles()
                        ?.filterNot { it.name.startsWith(".") }
                        ?.groupBy { it.isDirectory } ?: mapOf()

                val newDirectories = groups[true] ?: listOf()
                val newFiles = groups[false] ?: listOf()

                directories.addAll(newDirectories)
                emit(newFiles.map {
                    BaseStorageFile(it.name, it.length(), it.toUri(), it.path,
                        ArcadeRomIdentity.managedSystem(downloadRoot, it))
                })
            }
        }

    // There is no need to handle anything. Data file have to be in the same directory for detection we expect them
    // to still be there.
    private fun getDataFile(dataFile: DataFile): File {
        val dataFilePath = Uri.parse(dataFile.fileUri).path
        return File(dataFilePath)
    }

    private fun getGameRom(game: Game): File {
        val gamePath = Uri.parse(game.fileUri).path
        val originalFile = File(gamePath)
        if (!originalFile.isZipped() || originalFile.name == game.fileName ||
            ArcadeRomIdentity.managedSystem(directoriesManager.getDownloadedRomsDirectory(), originalFile) != null) {
            return originalFile
        }

        val cacheFile = GameCacheUtils.getCacheFileForGame(LOCAL_STORAGE_CACHE_SUBFOLDER, context, game)
        if (cacheFile.exists()) {
            return cacheFile
        }

        if (originalFile.isZipped()) {
            val stream = ZipInputStream(originalFile.inputStream())
            stream.extractEntryToFile(game.fileName, cacheFile)
        }

        return cacheFile
    }

    override fun getGameRomFiles(
        game: Game,
        dataFiles: List<DataFile>,
        allowVirtualFiles: Boolean,
    ): RomFiles = RomFiles.Standard(listOf(getGameRom(game)) + dataFiles.map { getDataFile(it) })

    override fun getInputStream(uri: Uri): InputStream = File(uri.path).inputStream()

    companion object {
        const val LOCAL_STORAGE_CACHE_SUBFOLDER = "local-storage-games"
    }
}
