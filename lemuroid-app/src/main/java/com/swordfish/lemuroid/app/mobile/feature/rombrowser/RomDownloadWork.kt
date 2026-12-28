// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.swordfish.lemuroid.app.shared.library.LibraryIndexScheduler
import com.swordfish.lemuroid.app.utils.android.createSyncForegroundInfo
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

class RomDownloadWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var temporary: File? = null
        var staging: File? = null
        try {
            val entry = RomCatalog.validate(
                RomEntry(
                    title = inputData.getString("title").orEmpty(),
                    url = inputData.getString("url").orEmpty(),
                    filename = inputData.getString("filename").orEmpty(),
                    license = inputData.getString("license").orEmpty(),
                    system = inputData.getString("system").orEmpty(),
                    sha256 = inputData.getString("sha256").orEmpty(),
                    packageType = inputData.getString("packageType").orEmpty(),
                    archiveMember = inputData.getString("archiveMember").orEmpty(),
                ),
            )
            val ext = entry.filename.substringAfterLast('.').lowercase(Locale.ROOT)
            val destination = destinationFor(applicationContext, entry)
            val packageDirectory = checkNotNull(destination.parentFile)
            val pspPackage = entry.packageType == StoreAdapters.PSP_PACKAGE
            val directory = (if (pspPackage) checkNotNull(packageDirectory.parentFile) else packageDirectory).apply { mkdirs() }
            if (destination.isFile && destination.length() > 0L) {
                LibraryIndexScheduler.scheduleLibrarySync(applicationContext)
                return@withContext Result.success(workDataOf("imported" to true, "romUri" to destination.toUri().toString()))
            }
            check(directory.usableSpace > RESERVED_BYTES) { "Not enough storage" }
            val partial = File(directory, ".$id.part")
            temporary = partial
            setForeground(createSyncForegroundInfo(NOTIFICATION_ID, notification(entry.title, -1)))
            val digest = MessageDigest.getInstance("SHA-256")
            if (entry.archiveMember.isNotBlank()) {
                val workerContext = coroutineContext
                RemoteZip.download(entry.url, entry.archiveMember, partial) { workerContext.ensureActive() }
                partial.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        workerContext.ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        digest.update(buffer, 0, size)
                    }
                }
                setProgress(workDataOf("percent" to 100, "bytes" to partial.length()))
            } else RomCatalog.client.newCall(Request.Builder().url(entry.url).build()).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                check(response.request.url.isHttps) { "Insecure redirect" }
                if (pspPackage) check(StoreAdapters.isPspDownload(response.request.url.toString())) { "Unexpected PSP redirect" }
                val body = checkNotNull(response.body)
                check(body.contentType()?.subtype?.lowercase(Locale.ROOT) !in setOf("html", "json", "xml")) {
                    "The server returned a webpage instead of a ROM"
                }
                val total = body.contentLength()
                check(total <= MAX_BYTES) { "ROM exceeds 4 GiB limit" }
                check(total <= 0 || total <= directory.usableSpace - RESERVED_BYTES) { "Not enough storage" }
                var count = 0L
                var lastUpdate = 0L
                body.byteStream().use { input ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            count += read
                            check(count <= MAX_BYTES) { "ROM exceeds 4 GiB limit" }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUpdate >= 750) {
                                val percent = if (total > 0) (count * 100 / total).toInt().coerceIn(0, 100) else -1
                                setProgress(workDataOf("percent" to percent, "bytes" to count))
                                setForeground(createSyncForegroundInfo(NOTIFICATION_ID, notification(entry.title, percent)))
                                lastUpdate = now
                            }
                        }
                    }
                }
                check(count > 0 && (total < 0 || count == total)) { "Incomplete download" }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(entry.sha256.isEmpty() || entry.sha256 == hash) { "SHA-256 mismatch" }
            if (ext == "zip") {
                validateZip(partial)
                if (ArcadeRomIdentity.isArcade(SystemID.entries.firstOrNull { it.dbname == entry.system })) {
                    val workerContext = coroutineContext
                    ArcadeZip.validate(partial) { workerContext.ensureActive() }
                }
            }
            // Never expose partial files or overwrite an existing game.
            if (pspPackage) {
                val unpack = File(directory, ".$id.unpack")
                staging = unpack
                check(!unpack.exists() || unpack.deleteRecursively()) { "Cannot clear staging directory" }
                val workerContext = coroutineContext
                PspPackage.unpack(partial, unpack, entry.filename.removeSuffix(".zip")) { workerContext.ensureActive() }
                coroutineContext.ensureActive()
                check(!packageDirectory.exists() && unpack.renameTo(packageDirectory)) { "Could not move PSP package into library" }
            } else {
                coroutineContext.ensureActive()
                check(!destination.exists()) { "Destination already exists" }
                check(partial.renameTo(destination)) { "Could not move ROM into library" }
            }
            LibraryIndexScheduler.scheduleLibrarySync(applicationContext)
            Result.success(workDataOf("imported" to true, "romUri" to destination.toUri().toString()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Terminal per-item error, without poisoning the remainder of the serial queue.
            Result.success(workDataOf("error" to (error.message ?: "Download failed").take(300)))
        } finally {
            temporary?.delete()
            staging?.deleteRecursively()
        }
    }

    private fun validateZip(file: File) {
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            var total = 0L
            var count = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val path = entry.name.replace('\\', '/')
                check(!path.startsWith("/") && ':' !in path && ".." !in path.split('/')) { "Unsafe ZIP path" }
                check(++count <= 10000 && entry.size in 0..MAX_EXPANDED_BYTES) { "Unsafe ZIP size" }
                total += entry.size
                check(total <= MAX_EXPANDED_BYTES) { "ZIP expands beyond limit" }
            }
            check(count > 0) { "Empty ZIP" }
        }
    }

    private fun notification(title: String, percent: Int): android.app.Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "ROM downloads", NotificationManager.IMPORTANCE_LOW))
        }
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText("ValhallaRetro")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .build()
    }

    companion object {
        const val QUEUE = "valhalla-rom-downloads"
        const val TITLE_TAG = "rom-title:"
        private const val CHANNEL = "valhalla_rom_downloads"
        private const val NOTIFICATION_ID = 42157
        private const val MAX_BYTES = 4L * 1024 * 1024 * 1024
        private const val MAX_EXPANDED_BYTES = 8L * 1024 * 1024 * 1024
        private const val RESERVED_BYTES = 64L * 1024 * 1024
        const val ENTRY_TAG = "rom-entry:"

        // Stable identity lets the same catalog entry be played again without another download.
        internal fun entryKey(entry: RomEntry): String {
            val rom = RomCatalog.validate(entry)
            val data = (listOf(rom.url, rom.filename, rom.system, rom.sha256) + listOfNotNull(rom.packageType.takeIf { it.isNotEmpty() }, rom.archiveMember.takeIf { it.isNotEmpty() })).joinToString("\u0000")
            return MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        internal fun destinationFor(context: Context, entry: RomEntry): File {
            val rom = RomCatalog.validate(entry)
            val ext = rom.filename.substringAfterLast('.').lowercase(Locale.ROOT)
            val system = rom.system.ifEmpty { GameSystem.findByUniqueFileExtension(ext)?.id?.dbname ?: "auto" }
            val root = DirectoriesManager(context).getDownloadedRomsDirectory()
            return File(File(File(root, system), entryKey(rom)), if (rom.packageType == StoreAdapters.PSP_PACKAGE) "EBOOT.PBP" else rom.filename)
        }

        internal fun enqueue(context: Context, entry: RomEntry): UUID {
            val rom = RomCatalog.validate(entry)
            val request = OneTimeWorkRequestBuilder<RomDownloadWork>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(
                    "title" to rom.title,
                    "url" to rom.url,
                    "filename" to rom.filename,
                    "license" to rom.license,
                    "system" to rom.system,
                    "sha256" to rom.sha256,
                    "packageType" to rom.packageType,
                    "archiveMember" to rom.archiveMember,
                ))
                .addTag(QUEUE)
                .addTag(TITLE_TAG + rom.title)
                .addTag(ENTRY_TAG + entryKey(rom))
                .build()
            WorkManager.getInstance(context).beginUniqueWork(QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request).enqueue()
            return request.id
        }
    }
}
