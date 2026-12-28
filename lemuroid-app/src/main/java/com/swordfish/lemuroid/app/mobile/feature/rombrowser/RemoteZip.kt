// SPDX-License-Identifier: GPL-3.0-or-later
package com.swordfish.lemuroid.app.mobile.feature.rombrowser

import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.storage.ArcadeRomIdentity
import java.util.Locale
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** Read standard ZIP directories and individual entries over HTTP byte ranges, never a full archive. */
internal object RemoteZip {
    private const val TAIL = 65557L
    private const val MAX_DIRECTORY = 16L * 1024 * 1024
    private const val MAX_ENTRY = 4L * 1024 * 1024 * 1024
    private const val RESERVED = 64L * 1024 * 1024
    private val rangePattern = Regex("bytes (\\d+)-(\\d+)/(\\d+)")
    private val client by lazy {
        RomCatalog.client.newBuilder().callTimeout(120, TimeUnit.SECONDS).build()
    }

    internal data class Member(
        val path: String,
        val method: Int,
        val flags: Int,
        val crc: Long,
        val compressed: Long,
        val size: Long,
        val localOffset: Long,
    )

    internal interface Ranges {
        val total: Long
        fun <T> read(start: Long, length: Long, block: (InputStream) -> T): T
    }

    private data class Tail(val start: Long, val total: Long, val bytes: ByteArray, val validator: String?)

    fun safePath(path: String): Boolean =
        path.length in 1..1024 && path.split('/').size <= 12 && path.split('/').all {
            it.isNotBlank() && it !in setOf(".", "..") && !it.startsWith(".") &&
                it.none { ch -> ch == '\\' || ch == ':' || ch.isISOControl() }
        }

    private fun responseRange(value: String?): Triple<Long, Long, Long> {
        val match = rangePattern.matchEntire(value.orEmpty()) ?: error("Server does not provide byte ranges")
        val (start, end, total) = match.destructured
        return Triple(start.toLong(), end.toLong(), total.toLong()).also {
            check(it.first >= 0 && it.second >= it.first && it.third > it.second)
        }
    }

    private fun request(url: String, range: String, validator: String? = null): Request =
        Request.Builder().url(RomCatalog.validUrl(url))
            .header("Range", range)
            .header("Accept-Encoding", "identity")
            .apply { if (validator != null) header("If-Range", validator) }
            .build()

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val output = ByteArrayOutputStream(length)
        val buffer = ByteArray(8192)
        while (output.size() < length) {
            val read = input.read(buffer, 0, minOf(buffer.size, length - output.size()))
            check(read > 0) { "Truncated ZIP range" }
            output.write(buffer, 0, read)
        }
        check(input.read() == -1) { "Unexpected ZIP range length" }
        return output.toByteArray()
    }

    private class HttpRanges(private val url: String) : Ranges {
        val tail = client.newCall(request(url, "bytes=-$TAIL")).execute().use { response ->
            check(response.code == 206 && response.request.url.isHttps) { "Server does not support partial ZIP downloads" }
            check(response.header("Content-Encoding").let { it == null || it.equals("identity", true) })
            val (start, end, total) = responseRange(response.header("Content-Range"))
            check(end == total - 1 && end - start + 1 == minOf(TAIL, total)) { "Invalid ZIP suffix range" }
            val validator = response.header("ETag")?.takeUnless { it.startsWith("W/") } ?: response.header("Last-Modified")
            val bytes = readExactly(checkNotNull(response.body).byteStream(), (end - start + 1).toInt())
            Tail(start, total, bytes, validator)
        }
        override val total: Long = tail.total

        override fun <T> read(start: Long, length: Long, block: (InputStream) -> T): T {
            check(start >= 0 && length > 0 && length <= total && start <= total - length)
            val end = start + length - 1
            return client.newCall(request(url, "bytes=$start-$end", tail.validator)).execute().use { response ->
                check(response.code == 206 && response.request.url.isHttps) { "Server rejected ZIP byte range" }
                check(response.header("Content-Encoding").let { it == null || it.equals("identity", true) })
                check(responseRange(response.header("Content-Range")) == Triple(start, end, total)) { "ZIP changed or invalid range" }
                val body = checkNotNull(response.body)
                check(body.contentLength() < 0 || body.contentLength() == length)
                block(body.byteStream())
            }
        }
    }

    private fun u16(bytes: ByteArray, p: Int): Int =
        (bytes[p].toInt() and 255) or ((bytes[p + 1].toInt() and 255) shl 8)

    private fun u32(bytes: ByteArray, p: Int): Long =
        u16(bytes, p).toLong() or (u16(bytes, p + 2).toLong() shl 16)

    private fun decode(bytes: ByteArray, start: Int, length: Int, flags: Int): String =
        String(bytes, start, length, if ((flags and 0x800) != 0) Charsets.UTF_8 else Charset.forName("CP437"))

    fun catalogEntries(url: String, license: String, console: String = ""): List<RomEntry> =
        catalogEntriesFromMembers(url, license, console, list(url))

    internal fun catalogEntriesFromMembers(url: String, license: String, console: String, members: List<Member>): List<RomEntry> {
        val base = url.toHttpUrl()
        return members.mapNotNull { member ->
            runCatching {
                val filename = member.path.substringAfterLast('/')
                val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
                require(ext !in setOf("cue", "m3u", "m3u8", "7z", "rar"))
                val hintUrl = base.newBuilder().apply {
                    member.path.split('/').forEach { addPathSegment(it) }
                }.build()
                val hint = DirectoryCatalog.systemHint(hintUrl, filename)
                // Arcade bundles contain complete per-game ZIPs, not individually playable
                // chip dumps. Never interpret loose .bin/.rom files as console games.
                val arcade = SystemID.entries.firstOrNull { it.dbname == console }
                if (ArcadeRomIdentity.isArcade(arcade)) require(ext == "zip")
                require(ext != "zip" || DirectoryCatalog.consoleFromName(filename).isBlank())
                val inferred = GameSystem.findByUniqueFileExtension(ext)?.id?.dbname.orEmpty()
                val consoleMatches = console.takeIf { it.isNotBlank() }?.let {
                    val game = GameSystem.findById(it)
                    ext == "zip" || ext in game.supportedExtensions + game.uniqueExtensions
                } == true
                val system = hint.ifEmpty { inferred.ifEmpty { if (consoleMatches) console else "" } }
                require(system.isNotBlank())
                val title = filename.substringBeforeLast('.').replace('_', ' ').take(150)
                require(!title.contains("bios", ignoreCase = true) && !title.contains("firmware", ignoreCase = true))
                RomCatalog.validate(RomEntry(title, url, filename, license, system, archiveMember = member.path))
            }.getOrNull()
        }
    }

    fun list(url: String): List<Member> {
        val ranges = HttpRanges(url)
        return directory(ranges, ranges.tail.bytes)
    }

    internal fun directory(ranges: Ranges, tail: ByteArray): List<Member> {
        val end = (tail.size - 22 downTo 0).firstOrNull {
            u32(tail, it) == 0x06054b50L && it + 22 + u16(tail, it + 20) == tail.size
        } ?: error("ZIP end of directory not found")
        val count = u16(tail, end + 10)
        val length = u32(tail, end + 12)
        val start = u32(tail, end + 16)
        check(u16(tail, end + 4) == 0 && u16(tail, end + 6) == 0 && u16(tail, end + 8) == count) { "Multi-volume ZIP not supported" }
        check(count in 1..50000 && length in 1..MAX_DIRECTORY && start < 0xffffffffL && start + length <= ranges.total) {
            "ZIP64 or oversized ZIP directory not supported"
        }
        val bytes = ranges.read(start, length) { readExactly(it, length.toInt()) }
        val members = ArrayList<Member>(minOf(count, 10000))
        var p = 0
        repeat(count) {
            check(p + 46 <= bytes.size && u32(bytes, p) == 0x02014b50L) { "Invalid ZIP central directory" }
            val flags = u16(bytes, p + 8)
            val method = u16(bytes, p + 10)
            val crc = u32(bytes, p + 16)
            val compressed = u32(bytes, p + 20)
            val size = u32(bytes, p + 24)
            val nameLength = u16(bytes, p + 28)
            val extra = u16(bytes, p + 30)
            val comment = u16(bytes, p + 32)
            val disk = u16(bytes, p + 34)
            val local = u32(bytes, p + 42)
            val next = p + 46 + nameLength + extra + comment
            check(next <= bytes.size) { "Truncated ZIP central directory" }
            val name = decode(bytes, p + 46, nameLength, flags)
            if (disk == 0 && safePath(name) && (flags and 0x41) == 0 && method in setOf(0, 8) &&
                size in 1..MAX_ENTRY && compressed in 1..MAX_ENTRY && size != 0xffffffffL &&
                compressed != 0xffffffffL && local + 30 <= start && compressed <= start - local &&
                (method != 0 || size == compressed)) {
                members.add(Member(name, method, flags, crc, compressed, size, local))
            }
            p = next
        }
        return members.groupBy { it.path }.values.filter { it.size == 1 }.map { it.single() }
    }

    fun download(url: String, path: String, target: File, checkActive: () -> Unit = {}) {
        val ranges = HttpRanges(url)
        val member = directory(ranges, ranges.tail.bytes).firstOrNull { it.path == path } ?: error("ROM no longer found in ZIP")
        check(member.size <= checkNotNull(target.parentFile).usableSpace - RESERVED) { "Not enough storage" }
        extract(ranges, member, target, checkActive)
    }

    internal fun extract(ranges: Ranges, member: Member, target: File, checkActive: () -> Unit = {}) {
        val header = ranges.read(member.localOffset, 30) { readExactly(it, 30) }
        check(u32(header, 0) == 0x04034b50L && u16(header, 6) == member.flags && u16(header, 8) == member.method)
        val nameLength = u16(header, 26)
        val extraLength = u16(header, 28)
        check(nameLength > 0)
        val name = ranges.read(member.localOffset + 30, nameLength.toLong()) {
            decode(readExactly(it, nameLength), 0, nameLength, member.flags)
        }
        check(name == member.path) { "ZIP member name mismatch" }
        val offset = member.localOffset + 30 + nameLength + extraLength
        val crc = CRC32()
        var written = 0L
        ranges.read(offset, member.compressed) { stream ->
            val inflater = if (member.method == 8) Inflater(true) else null
            try {
                val input = if (inflater != null) InflaterInputStream(stream, inflater) else stream
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        written += size
                        check(written <= member.size && written <= MAX_ENTRY) { "ZIP member exceeds declared size" }
                        crc.update(buffer, 0, size)
                        output.write(buffer, 0, size)
                    }
                }
                check(inflater == null || inflater.finished()) { "Incomplete compressed ZIP data" }
            } finally {
                inflater?.end()
            }
        }
        check(written == member.size && crc.value == member.crc) { "ZIP member checksum mismatch" }
    }
}
