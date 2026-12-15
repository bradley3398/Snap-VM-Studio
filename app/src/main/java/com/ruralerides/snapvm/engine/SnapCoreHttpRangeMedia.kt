package com.ruralerides.snapvm.engine

import java.net.HttpURLConnection
import java.net.URL
import java.util.LinkedHashMap

/**
 * Real HTTP `Range` block-cached disk/ISO streamer allowing large remote `.iso`/`.img` URLs
 * to be mounted in SnapCore without downloading the entire image into RAM at once.
 */
class SnapCoreHttpRangeMedia(
    val urlString: String,
    val displayName: String,
    val blockSizeBytes: Int = 65_536,
    private val maxCachedBlocks: Int = 64
) {
    var totalLengthBytes: Long = -1L
        private set
    var supportsRanges: Boolean = false
        private set
    var cacheHits: Long = 0L
        private set
    var cacheMisses: Long = 0L
        private set

    private val blockCache = object : LinkedHashMap<Long, ByteArray>(maxCachedBlocks, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
            size > maxCachedBlocks
    }

    fun probeRemoteMetadata(): Boolean {
        return try {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "SnapVM-Studio-RangeStreamer/1.0")
            }
            val code = conn.responseCode
            if (code in 200..399) {
                totalLengthBytes = conn.contentLengthLong
                val acceptRanges = conn.getHeaderField("Accept-Ranges")
                supportsRanges = acceptRanges?.contains("bytes", ignoreCase = true) == true || totalLengthBytes > 0
                conn.disconnect()
                true
            } else {
                conn.disconnect()
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Reads [length] bytes starting at [byteOffset] using LRU-cached HTTP `Range` blocks.
     */
    fun readRange(byteOffset: Long, length: Int): ByteArray? {
        if (byteOffset < 0L || length <= 0) return ByteArray(0)
        val out = ByteArray(length)
        var written = 0
        var cursor = byteOffset
        while (written < length) {
            val blockIndex = cursor / blockSizeBytes
            val inBlockOffset = (cursor % blockSizeBytes).toInt()
            val block = getOrFetchBlock(blockIndex) ?: break
            if (inBlockOffset >= block.size) break
            val copyLen = minOf(length - written, block.size - inBlockOffset)
            System.arraycopy(block, inBlockOffset, out, written, copyLen)
            written += copyLen
            cursor += copyLen
        }
        return if (written == 0) null else if (written == length) out else out.copyOf(written)
    }

    private fun getOrFetchBlock(blockIndex: Long): ByteArray? {
        synchronized(blockCache) {
            blockCache[blockIndex]?.let {
                cacheHits++
                return it
            }
        }
        cacheMisses++
        val start = blockIndex * blockSizeBytes
        val end = start + blockSizeBytes - 1
        val fetched = fetchHttpRangeBytes(start, end) ?: return null
        synchronized(blockCache) {
            blockCache[blockIndex] = fetched
        }
        return fetched
    }

    private fun fetchHttpRangeBytes(start: Long, end: Long): ByteArray? {
        return try {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("Range", "bytes=$start-$end")
                setRequestProperty("User-Agent", "SnapVM-Studio-RangeStreamer/1.0")
            }
            val code = conn.responseCode
            if (code == 206 || code == 200) {
                val contentRange = conn.getHeaderField("Content-Range")
                if (contentRange != null && contentRange.contains("/")) {
                    contentRange.substringAfter("/").trim().toLongOrNull()?.let { totalLengthBytes = it }
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                if (code == 200 && bytes.size > blockSizeBytes) {
                    val s = start.toInt().coerceIn(0, bytes.size)
                    val e = minOf(bytes.size, s + blockSizeBytes)
                    bytes.copyOfRange(s, e)
                } else {
                    bytes
                }
            } else {
                conn.disconnect()
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
