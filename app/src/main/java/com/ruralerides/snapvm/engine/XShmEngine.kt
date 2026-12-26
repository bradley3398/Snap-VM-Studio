package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import android.graphics.Color
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Modular `MIT-SHM` 1.2 shared-memory extension engine for [WinlatorXServer].
 *
 * Supports:
 * - `X_ShmQueryVersion` (minor 0) -> 1.2 with `sharedPixmaps = false` (matching XWayland/Glamor so
 *   Cairo 1.18 / GTK3 / Qt use explicit `X_ShmPutImage` dirty-rect uploads instead of assuming
 *   server-side Android Bitmaps are directly CPU-mapped)
 * - `X_ShmAttach` (minor 1) -> returns X11 `BadAccess` if SysV `shmid` cannot be mapped so clients
 *   cleanly fall back to `X_ShmCreateSegment` or core `PutImage`
 * - `X_ShmDetach` (minor 2)
 * - `X_ShmPutImage` (minor 3) -> zero-socket-copy pixel blit (depth 24/32/8/1) + `ShmCompletion` event
 * - `X_ShmGetImage` (minor 4) -> direct framebuffer copy into mapped shared memory
 * - `X_ShmCreatePixmap` (minor 5) -> creates a live-synced SHM-backed X11 pixmap (refreshed from the
 *   mapped buffer on read so late client writes are always visible)
 * - `X_ShmAttachFd` (minor 6) -> maps a client-supplied file descriptor passed via Unix `SCM_RIGHTS`
 * - `X_ShmCreateSegment` (minor 7) -> allocates a server-backed temp shm file and returns its FD to the client
 */
internal class XShmEngine(
    private val shmBaseDir: File?,
    private val shmEventBase: Int,
    private val shmMajorOpcode: Int,
    private val blitPixelsToDrawable: (drawableId: Int, pixels: IntArray, w: Int, h: Int, dstX: Int, dstY: Int) -> Unit,
    private val resolveDrawableBitmap: (Int) -> Bitmap?,
    private val registerPixmap: (pixmapId: Int, width: Int, height: Int, depth: Int, bitmap: Bitmap) -> Unit,
    private val sendShmCompletionEvent: (WinlatorXServer.X11ClientSession, ByteArray) -> Unit,
    private val shmErrorBase: Int = WinlatorXServer.SHM_ERROR_BASE,
    private val registerShmPixmap: ((pixmapId: Int, width: Int, height: Int, depth: Int, bitmap: Bitmap, segId: Int, offset: Int) -> Unit)? = null
) {

    data class ShmSegment(
        val segId: Int,
        val sizeBytes: Int,
        val readOnly: Boolean,
        val buffer: ByteBuffer,
        val backingFile: File? = null,
        val raf: RandomAccessFile? = null,
        val ownerClientId: Int = -1
    ) {
        fun close() {
            runCatching { raf?.close() }
            backingFile?.let { f -> runCatching { f.delete() } }
        }
    }

    private val segments = ConcurrentHashMap<Int, ShmSegment>()
    private val shmBlitsCounter = AtomicLong(0L)

    fun totalShmBlits(): Long = shmBlitsCounter.get()

    fun activeSegmentCount(): Int = segments.size

    fun clear() {
        segments.values.forEach { it.close() }
        segments.clear()
    }

    fun releaseClientSegments(clientId: Int): Int {
        if (clientId < 0) return 0
        var released = 0
        val it = segments.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.value.ownerClientId == clientId) {
                it.remove()
                entry.value.close()
                released++
            }
        }
        return released
    }

    fun attachMemoryBufferForTest(
        segId: Int,
        buffer: ByteBuffer,
        readOnly: Boolean = false,
        ownerClientId: Int = -1
    ) {
        segments[segId]?.close()
        segments[segId] = ShmSegment(
            segId = segId,
            sizeBytes = buffer.capacity(),
            readOnly = readOnly,
            buffer = buffer,
            ownerClientId = ownerClientId
        )
    }

    /**
     * Synchronizes the latest client-written bytes from a live SHM segment into an `X_ShmCreatePixmap`
     * bitmap before the server composites or copies from it.
     */
    fun syncPixmapFromShm(
        segId: Int,
        offset: Int,
        width: Int,
        height: Int,
        depth: Int,
        bitmap: Bitmap
    ): Boolean {
        if (bitmap.isRecycled || width <= 0 || height <= 0) return false
        val seg = segments[segId] ?: return false
        return copySegmentToBitmap(seg, offset, width, height, depth, bitmap)
    }

    /**
     * Dispatches a `MIT-SHM` request (`opcode == SHM_OPCODE`, `minor == dataByte`).
     * Returns a pair `(replyOrErrorBytes?, optionalFdToSend?)`.
     */
    fun handleRequest(
        client: WinlatorXServer.X11ClientSession,
        minorOpcode: Int,
        body: ByteArray,
        seq: Int,
        receivedFds: Array<FileDescriptor>? = null
    ): Pair<ByteArray?, FileDescriptor?> {
        val order = client.byteOrder
        val bb = ByteBuffer.wrap(body).order(order)
        return when (minorOpcode) {
            0 -> { // X_ShmQueryVersion -> 1.2 (sharedPixmaps = false so Cairo/GTK3 uses explicit X_ShmPutImage sync)
                val reply = allocateReply(order, 32, seq, dataByte = 0) // sharedPixmaps = false
                reply.putShort(8, 1) // major = 1
                reply.putShort(10, 2) // minor = 2
                reply.putShort(12, 0) // uid
                reply.putShort(14, 0) // gid
                reply.put(16, 2) // pixmapFormat = ZPixmap (2)
                reply.array() to null
            }

            1 -> { // X_ShmAttach (SysV shmid — file-backed or libandroid-shmem abstract socket SCM_RIGHTS)
                if (body.size < 8) {
                    return buildX11Error(order, errorCode = 16 /* BadLength */, seq = seq, badResourceId = 0, minorOpcode = 1) to null
                }
                val segId = bb.int
                val shmId = bb.int
                val readOnly = if (bb.remaining() >= 1) bb.get().toInt() != 0 else false
                val candidate = shmBaseDir?.let { File(it, "snapvm_shm_$shmId") }
                val attached = when {
                    candidate != null && candidate.isFile && candidate.length() > 0L ->
                        attachFileSegment(segId, candidate, readOnly, deleteOnClose = false, ownerClientId = client.clientId) != null
                    client.supportsMitShm -> {
                        val resolved = runCatching { androidShmemFdResolver(shmId) }.getOrNull()
                        if (resolved != null && resolved.first.valid()) {
                            attachFileDescriptorSegment(
                                segId = segId,
                                fd = resolved.first,
                                readOnly = readOnly,
                                ownerClientId = client.clientId,
                                hintedSizeBytes = resolved.second
                            )
                        } else {
                            false
                        }
                    }
                    else -> false
                }
                if (!attached) {
                    buildX11Error(order, errorCode = 10 /* BadAccess */, seq = seq, badResourceId = segId, minorOpcode = 1) to null
                } else {
                    null to null
                }
            }

            2 -> { // X_ShmDetach
                if (body.size >= 4) {
                    segments.remove(bb.int)?.close()
                }
                null to null
            }

            3 -> { // X_ShmPutImage
                handleShmPutImage(client, bb, seq) to null
            }

            4 -> { // X_ShmGetImage
                handleShmGetImage(client, bb, seq) to null
            }

            5 -> { // X_ShmCreatePixmap
                handleShmCreatePixmap(client, bb, seq) to null
            }

            6 -> { // X_ShmAttachFd (MIT-SHM 1.2)
                if (body.size < 4) {
                    return buildX11Error(order, errorCode = 16 /* BadLength */, seq = seq, badResourceId = 0, minorOpcode = 6) to null
                }
                val segId = bb.int
                val readOnly = if (bb.remaining() >= 1) bb.get().toInt() != 0 else false
                val fd = receivedFds?.firstOrNull()
                val attached = if (fd != null && fd.valid()) {
                    attachFileDescriptorSegment(segId, fd, readOnly, ownerClientId = client.clientId)
                } else {
                    false
                }
                if (!attached) {
                    buildX11Error(order, errorCode = 10 /* BadAccess */, seq = seq, badResourceId = segId, minorOpcode = 6) to null
                } else {
                    null to null
                }
            }

            7 -> { // X_ShmCreateSegment (MIT-SHM 1.2)
                if (body.size < 8) {
                    return buildX11Error(order, errorCode = 16 /* BadLength */, seq = seq, badResourceId = 0, minorOpcode = 7) to null
                }
                val segId = bb.int
                val size = bb.int.coerceIn(4096, 64 * 1024 * 1024)
                val readOnly = if (bb.remaining() >= 1) bb.get().toInt() != 0 else false
                // SCM_RIGHTS FD passing requires a real Unix LocalSocket; never reply nfd=1 without a valid FD.
                if (client.localSocket == null) {
                    return buildX11Error(order, errorCode = 10 /* BadAccess */, seq = seq, badResourceId = segId, minorOpcode = 7) to null
                }
                val created = createBackingSegment(segId, size, readOnly, ownerClientId = client.clientId)
                if (created != null && created.valid()) {
                    val reply = allocateReply(order, 32, seq, dataByte = 1) // nfd = 1
                    reply.array() to created
                } else {
                    buildX11Error(order, errorCode = 10 /* BadAccess */, seq = seq, badResourceId = segId, minorOpcode = 7) to null
                }
            }

            else -> null to null
        }
    }

    private fun attachFileSegment(
        segId: Int,
        file: File,
        readOnly: Boolean,
        deleteOnClose: Boolean,
        ownerClientId: Int = -1
    ): FileDescriptor? {
        return runCatching {
            val mode = if (readOnly) "r" else "rw"
            val raf = RandomAccessFile(file, mode)
            val len = raf.length().coerceIn(1L, 64L * 1024L * 1024L)
            val mapMode = if (readOnly) FileChannel.MapMode.READ_ONLY else FileChannel.MapMode.READ_WRITE
            val mapped: MappedByteBuffer = raf.channel.map(mapMode, 0L, len)
            segments.remove(segId)?.close()
            segments[segId] = ShmSegment(
                segId = segId,
                sizeBytes = len.toInt(),
                readOnly = readOnly,
                buffer = mapped,
                backingFile = if (deleteOnClose) file else null,
                raf = raf,
                ownerClientId = ownerClientId
            )
            raf.fd
        }.getOrNull()
    }

    internal var androidShmemFdResolver: (Int) -> Pair<FileDescriptor, Long?>? = ::resolveAndroidShmemFd

    /**
     * Resolves an Android `libandroid-shmem.so` ashmem file descriptor over its Linux abstract
     * Unix socket (`/dev/shm/%08x-%d` or `/dev/shm/%08x`) using `SCM_RIGHTS` ancillary FDs so
     * Wine's `winex11.drv` `X_ShmAttach` requests attach real shared-memory segments (`shm > 0`).
     */
    private fun resolveAndroidShmemFd(shmId: Int): Pair<FileDescriptor, Long?>? {
        val pid = (shmId ushr 16) and 0xFFFF
        val uid = runCatching { android.os.Process.myUid() }.getOrNull()
        val candidates = buildList {
            if (pid > 0 && uid != null) add(String.format(java.util.Locale.US, "/dev/shm/%08x-%d", uid, pid))
            if (pid > 0) add(String.format(java.util.Locale.US, "/dev/shm/%08x", pid))
            add(String.format(java.util.Locale.US, "/dev/shm/%08x", shmId))
            if (uid != null) add(String.format(java.util.Locale.US, "/dev/shm/%08x-%d", uid, shmId))
        }.distinct()
        val reqBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(shmId).array()
        for (sockName in candidates) {
            val result = runCatching {
                android.net.LocalSocket().use { sock ->
                    sock.connect(
                        android.net.LocalSocketAddress(
                            sockName,
                            android.net.LocalSocketAddress.Namespace.ABSTRACT
                        )
                    )
                    sock.soTimeout = 400
                    sock.outputStream.write(reqBytes)
                    sock.outputStream.flush()
                    val respBuf = ByteArray(16)
                    val readBytes = sock.inputStream.read(respBuf)
                    val ancilFd = sock.ancillaryFileDescriptors?.firstOrNull { it.valid() } ?: return@use null
                    val dupFd = runCatching { android.system.Os.dup(ancilFd) }.getOrNull() ?: ancilFd
                    val hintedSize = when {
                        readBytes >= 8 -> ByteBuffer.wrap(respBuf, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long.takeIf { it in 1L..(64L * 1024L * 1024L) }
                        readBytes >= 4 -> (ByteBuffer.wrap(respBuf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL).takeIf { it in 1L..(64L * 1024L * 1024L) }
                        else -> null
                    }
                    dupFd to hintedSize
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun attachFileDescriptorSegment(
        segId: Int,
        fd: FileDescriptor,
        readOnly: Boolean,
        ownerClientId: Int = -1,
        hintedSizeBytes: Long? = null
    ): Boolean {
        return runCatching {
            val stream = java.io.FileInputStream(fd)
            val channel = stream.channel
            val rawSize = runCatching { channel.size() }.getOrDefault(0L)
            val resolvedSize = when {
                rawSize > 0L -> rawSize
                hintedSizeBytes != null && hintedSizeBytes > 0L -> hintedSizeBytes
                else -> 4096L
            }
            val size = resolvedSize.coerceIn(1L, 64L * 1024L * 1024L)
            val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, size)
            segments.remove(segId)?.close()
            segments[segId] = ShmSegment(
                segId = segId,
                sizeBytes = size.toInt(),
                readOnly = true, // FileInputStream always maps READ_ONLY
                buffer = mapped,
                ownerClientId = ownerClientId
            )
            stream.close()
            true
        }.getOrDefault(false)
    }

    private fun createBackingSegment(segId: Int, size: Int, readOnly: Boolean, ownerClientId: Int = -1): FileDescriptor? {
        val dir = (shmBaseDir ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp")).apply { mkdirs() }
        val file = File(dir, "snapvm_xshm_${segId}_${System.nanoTime()}.bin")
        return runCatching {
            val raf = RandomAccessFile(file, "rw")
            raf.setLength(size.toLong())
            val mapped = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0L, size.toLong())
            segments.remove(segId)?.close()
            segments[segId] = ShmSegment(
                segId = segId,
                sizeBytes = size,
                readOnly = readOnly,
                buffer = mapped,
                backingFile = file,
                raf = raf,
                ownerClientId = ownerClientId
            )
            raf.fd
        }.getOrNull()
    }

    private fun handleShmPutImage(client: WinlatorXServer.X11ClientSession, bb: ByteBuffer, seq: Int): ByteArray? {
        if (bb.remaining() < 36) return null
        val drawableId = bb.int
        bb.int // gc
        val totalW = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
        val totalH = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
        val srcX = (bb.short.toInt() and 0xFFFF).coerceIn(0, totalW - 1)
        val srcY = (bb.short.toInt() and 0xFFFF).coerceIn(0, totalH - 1)
        val srcW = (bb.short.toInt() and 0xFFFF).coerceIn(1, totalW - srcX)
        val srcH = (bb.short.toInt() and 0xFFFF).coerceIn(1, totalH - srcY)
        val dstX = bb.short.toInt()
        val dstY = bb.short.toInt()
        val depth = bb.get().toInt() and 0xFF
        val format = bb.get().toInt() and 0xFF // 0=XYBitmap, 1=XYPixmap, 2=ZPixmap
        val sendEvent = bb.get().toInt() != 0
        bb.get() // pad
        val segId = bb.int
        val offset = bb.int.coerceAtLeast(0)

        val seg = segments[segId]
            ?: return buildX11Error(client.byteOrder, errorCode = shmErrorBase, seq = seq, badResourceId = segId, minorOpcode = 3)

        if (format == 2 && (depth == 24 || depth == 32)) {
            val strideBytes = totalW.toLong() * 4L
            val neededEnd = offset.toLong() + (srcY + srcH - 1).toLong() * strideBytes + (srcX + srcW).toLong() * 4L
            if (neededEnd in 1L..seg.sizeBytes.toLong()) {
                val pixels = client.acquirePutImageBuffer(srcW * srcH)
                val dup = seg.buffer.duplicate().order(client.byteOrder)
                var outIdx = 0
                if (depth == 24 && client.byteOrder == ByteOrder.LITTLE_ENDIAN) {
                    if ((offset and 3) == 0) {
                        dup.position(offset)
                        val intBuf = dup.asIntBuffer()
                        for (row in 0 until srcH) {
                            intBuf.position((srcY + row) * totalW + srcX)
                            intBuf.get(pixels, outIdx, srcW)
                            val rowEnd = outIdx + srcW
                            var i = outIdx
                            while (i < rowEnd) {
                                pixels[i] = pixels[i] or (0xFF shl 24)
                                i++
                            }
                            outIdx = rowEnd
                        }
                    } else {
                        for (row in 0 until srcH) {
                            var pos = offset + (srcY + row) * (totalW * 4) + srcX * 4
                            for (col in 0 until srcW) {
                                pixels[outIdx++] = dup.getInt(pos) or (0xFF shl 24)
                                pos += 4
                            }
                        }
                    }
                } else {
                    val le = client.byteOrder == ByteOrder.LITTLE_ENDIAN
                    for (row in 0 until srcH) {
                        var pos = offset + (srcY + row) * (totalW * 4) + srcX * 4
                        for (col in 0 until srcW) {
                            val word = dup.getInt(pos)
                            pixels[outIdx++] = if (depth == 32) {
                                if (le) {
                                    XRenderEngine.unpremultiplyBgraToStraightArgb(
                                        word and 0xFF,
                                        (word ushr 8) and 0xFF,
                                        (word ushr 16) and 0xFF,
                                        (word ushr 24) and 0xFF
                                    )
                                } else {
                                    XRenderEngine.unpremultiplyBgraToStraightArgb(
                                        (word ushr 24) and 0xFF,
                                        (word ushr 16) and 0xFF,
                                        (word ushr 8) and 0xFF,
                                        word and 0xFF
                                    )
                                }
                            } else {
                                (0xFF shl 24) or ((word ushr 24) and 0xFF shl 16) or (((word ushr 16) and 0xFF) shl 8) or ((word ushr 8) and 0xFF)
                            }
                            pos += 4
                        }
                    }
                }
                shmBlitsCounter.incrementAndGet()
                blitPixelsToDrawable(drawableId, pixels, srcW, srcH, dstX, dstY)
            }
        } else if (format == 2 && depth == 8) {
            val stride = ((totalW + 3) / 4) * 4
            val neededEnd = offset.toLong() + (srcY + srcH - 1).toLong() * stride.toLong() + (srcX + srcW).toLong()
            if (neededEnd in 1L..seg.sizeBytes.toLong()) {
                val pixels = client.acquirePutImageBuffer(srcW * srcH)
                val dup = seg.buffer.duplicate()
                var outIdx = 0
                for (row in 0 until srcH) {
                    val rowOff = offset + (srcY + row) * stride + srcX
                    for (col in 0 until srcW) {
                        val a = dup.get(rowOff + col).toInt() and 0xFF
                        pixels[outIdx++] = (a shl 24) or 0x00FFFFFF
                    }
                }
                shmBlitsCounter.incrementAndGet()
                blitPixelsToDrawable(drawableId, pixels, srcW, srcH, dstX, dstY)
            }
        } else if ((format == 0 || format == 1) && depth == 1) {
            val stride = ((totalW + 31) / 32) * 4
            val neededEnd = offset.toLong() + (srcY + srcH).toLong() * stride.toLong()
            if (neededEnd in 1L..seg.sizeBytes.toLong()) {
                val pixels = client.acquirePutImageBuffer(srcW * srcH)
                val dup = seg.buffer.duplicate()
                val lsbFirst = client.byteOrder == ByteOrder.LITTLE_ENDIAN
                var outIdx = 0
                for (row in 0 until srcH) {
                    val rowOff = offset + (srcY + row) * stride
                    for (col in 0 until srcW) {
                        val bitIndex = srcX + col
                        val byteVal = dup.get(rowOff + (bitIndex ushr 3)).toInt() and 0xFF
                        val bitPos = if (lsbFirst) (bitIndex and 7) else (7 - (bitIndex and 7))
                        val set = ((byteVal ushr bitPos) and 1) != 0
                        pixels[outIdx++] = if (set) Color.WHITE else Color.TRANSPARENT
                    }
                }
                shmBlitsCounter.incrementAndGet()
                blitPixelsToDrawable(drawableId, pixels, srcW, srcH, dstX, dstY)
            }
        }

        if (sendEvent) {
            val ev = ByteBuffer.allocate(32).order(client.byteOrder)
            ev.put(shmEventBase.toByte()) // ShmCompletion event
            ev.put(0)
            ev.putShort(0) // seq filled by sendEvent
            ev.putInt(drawableId)
            ev.putShort(3) // minorEvent = X_ShmPutImage
            ev.put(shmMajorOpcode.toByte())
            ev.put(0)
            ev.putInt(segId)
            ev.putInt(offset)
            sendShmCompletionEvent(client, ev.array())
        }
        return null
    }

    private fun handleShmGetImage(client: WinlatorXServer.X11ClientSession, bb: ByteBuffer, seq: Int): ByteArray {
        val order = client.byteOrder
        if (bb.remaining() < 28) {
            return allocateReply(order, 32, seq, dataByte = 24).array()
        }
        val drawableId = bb.int
        val x = bb.short.toInt()
        val y = bb.short.toInt()
        val w = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
        val h = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
        bb.int // planeMask
        bb.get(); bb.get(); bb.get(); bb.get() // format + pad
        val segId = bb.int
        val offset = bb.int.coerceAtLeast(0)

        val seg = segments[segId]
            ?: return buildX11Error(order, errorCode = shmErrorBase, seq = seq, badResourceId = segId, minorOpcode = 4)
        val srcBmp = resolveDrawableBitmap(drawableId)?.takeUnless { it.isRecycled }
        var writtenBytes = 0
        val neededBytes = w.toLong() * h.toLong() * 4L
        if (!seg.readOnly && srcBmp != null && offset.toLong() + neededBytes <= seg.sizeBytes.toLong()) {
            val count = w * h
            val pixels = client.acquirePutImageBuffer(count)
            val safeX = x.coerceIn(0, (srcBmp.width - 1).coerceAtLeast(0))
            val safeY = y.coerceIn(0, (srcBmp.height - 1).coerceAtLeast(0))
            val safeW = w.coerceAtMost(srcBmp.width - safeX).coerceAtLeast(1)
            val safeH = h.coerceAtMost(srcBmp.height - safeY).coerceAtLeast(1)
            runCatching { srcBmp.getPixels(pixels, 0, w, safeX, safeY, safeW, safeH) }
            val dup = seg.buffer.duplicate().order(order)
            dup.position(offset)
            for (i in 0 until count) {
                dup.putInt(pixels[i])
            }
            writtenBytes = count * 4
        }
        val reply = allocateReply(order, 32, seq, dataByte = 24)
        reply.putInt(8, WinlatorXServer.TRUE_COLOR_VISUAL_ID)
        reply.putInt(12, writtenBytes)
        return reply.array()
    }

    private fun handleShmCreatePixmap(client: WinlatorXServer.X11ClientSession, bb: ByteBuffer, seq: Int): ByteArray? {
        if (bb.remaining() < 24) return null
        val pid = bb.int
        bb.int // drawable
        val w = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
        val h = (bb.short.toInt() and 0xFFFF).coerceIn(1, 4096)
        val depth = bb.get().toInt() and 0xFF
        bb.get(); bb.get(); bb.get()
        val segId = bb.int
        val offset = bb.int.coerceAtLeast(0)

        val seg = segments[segId]
            ?: return buildX11Error(client.byteOrder, errorCode = shmErrorBase, seq = seq, badResourceId = segId, minorOpcode = 5)
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        copySegmentToBitmap(seg, offset, w, h, depth, bmp)
        val safeDepth = depth.coerceAtLeast(1)
        val shmRegistrar = registerShmPixmap
        if (shmRegistrar != null) {
            shmRegistrar(pid, w, h, safeDepth, bmp, segId, offset)
        } else {
            registerPixmap(pid, w, h, safeDepth, bmp)
        }
        return null
    }

    private fun copySegmentToBitmap(
        seg: ShmSegment,
        offset: Int,
        w: Int,
        h: Int,
        depth: Int,
        bmp: Bitmap
    ): Boolean {
        if (depth == 24 || depth == 32) {
            val neededBytes = w.toLong() * h.toLong() * 4L
            if (offset.toLong() + neededBytes > seg.sizeBytes.toLong()) return false
            val count = w * h
            val pixels = IntArray(count)
            val dup = seg.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            var pos = offset
            if (depth == 24) {
                for (i in 0 until count) {
                    pixels[i] = dup.getInt(pos) or (0xFF shl 24)
                    pos += 4
                }
            } else {
                for (i in 0 until count) {
                    val word = dup.getInt(pos)
                    pixels[i] = XRenderEngine.unpremultiplyBgraToStraightArgb(
                        word and 0xFF,
                        (word ushr 8) and 0xFF,
                        (word ushr 16) and 0xFF,
                        (word ushr 24) and 0xFF
                    )
                    pos += 4
                }
            }
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            return true
        } else if (depth == 8) {
            val stride = ((w + 3) / 4) * 4
            val neededBytes = h.toLong() * stride.toLong()
            if (offset.toLong() + neededBytes > seg.sizeBytes.toLong()) return false
            val pixels = IntArray(w * h)
            val dup = seg.buffer.duplicate()
            var outIdx = 0
            for (row in 0 until h) {
                val rowOff = offset + row * stride
                for (col in 0 until w) {
                    val a = dup.get(rowOff + col).toInt() and 0xFF
                    pixels[outIdx++] = (a shl 24) or 0x00FFFFFF
                }
            }
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            return true
        }
        return false
    }

    private fun buildX11Error(
        order: ByteOrder,
        errorCode: Int,
        seq: Int,
        badResourceId: Int,
        minorOpcode: Int
    ): ByteArray {
        val bb = ByteBuffer.allocate(32).order(order)
        bb.put(0, 0) // X11 Error packet
        bb.put(1, (errorCode and 0xFF).toByte())
        bb.putShort(2, (seq and 0xFFFF).toShort())
        bb.putInt(4, badResourceId)
        bb.putShort(8, (minorOpcode and 0xFFFF).toShort())
        bb.put(10, (shmMajorOpcode and 0xFF).toByte())
        return bb.array()
    }

    private fun allocateReply(order: ByteOrder, totalBytes: Int, seq: Int, dataByte: Int): ByteBuffer {
        val aligned = ((totalBytes.coerceAtLeast(32) + 3) / 4) * 4
        val bb = ByteBuffer.allocate(aligned).order(order)
        bb.put(0, 1)
        bb.put(1, dataByte.toByte())
        bb.putShort(2, (seq and 0xFFFF).toShort())
        bb.putInt(4, (aligned - 32) / 4)
        return bb
    }
}
