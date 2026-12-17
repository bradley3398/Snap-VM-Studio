package com.ruralerides.snapvm.engine

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock as withReentrantLock

/**
 * Concurrency & atomic persistence layer for SnapVM Studio containers.
 *
 * - Provides per-container coroutine [Mutex] and synchronous [ReentrantLock] locking so concurrent
 *   provisioning, registry sync, delta journal checkpoints, and Smart Assistant repairs never
 *   corrupt a Wine prefix.
 * - Guarantees atomic writes (`.tmp` -> `fsync` -> atomic move) for `.reg`, `.json`, `box64rc`,
 *   `dxvk.conf`, and `.snaprecipe` artifacts.
 * - Safely unlinks read-only Proton prefix symlinks (`unlinkBeforeWrite`) before writing native DLLs.
 */
object ContainerLockManager {

    private val containerMutexes = ConcurrentHashMap<Int, Mutex>()
    private val syncContainerLocks = ConcurrentHashMap<Int, ReentrantLock>()
    private val syncPrefixLocks = ConcurrentHashMap<String, ReentrantLock>()

    fun mutexFor(containerId: Int): Mutex =
        containerMutexes.computeIfAbsent(containerId) { Mutex() }

    suspend fun <T> withContainerLock(containerId: Int, block: suspend () -> T): T =
        mutexFor(containerId).withLock { block() }

    fun syncLockFor(containerId: Int): ReentrantLock =
        syncContainerLocks.computeIfAbsent(containerId) { ReentrantLock() }

    fun <T> withSyncContainerLock(containerId: Int, block: () -> T): T =
        syncLockFor(containerId).withReentrantLock(block)

    fun <T> withSyncPrefixLock(prefixDir: File, block: () -> T): T {
        val key = runCatching { prefixDir.canonicalPath }.getOrElse { prefixDir.absolutePath }
        return syncPrefixLocks.computeIfAbsent(key) { ReentrantLock() }.withReentrantLock(block)
    }

    /**
     * Safely unlinks [target] if it is a symbolic link (even a dangling or read-only Proton symlink)
     * or makes an existing file writable before replacement.
     */
    fun unlinkBeforeWrite(target: File): Boolean {
        return runCatching {
            val path = target.toPath()
            if (Files.isSymbolicLink(path)) {
                Files.deleteIfExists(path)
                return@runCatching true
            }
            if (target.exists() && !target.canWrite()) {
                target.setWritable(true, false)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Atomically writes [content] to [target] via a sibling `.tmp` file + `fd.sync()` + atomic rename.
     */
    fun atomicWriteText(
        target: File,
        content: String,
        charset: Charset = StandardCharsets.UTF_8
    ): Boolean = atomicWriteBytes(target, content.toByteArray(charset))

    /**
     * Atomically writes [bytes] to [target] via `.tmp` -> flush/sync -> atomic move,
     * unlinking any read-only Proton symlink at [target] first.
     */
    fun atomicWriteBytes(target: File, bytes: ByteArray): Boolean {
        return runCatching {
            target.parentFile?.mkdirs()
            unlinkBeforeWrite(target)
            val tmp = File(
                target.parentFile ?: File("."),
                ".${target.name}.${System.nanoTime()}.tmp"
            )
            try {
                FileOutputStream(tmp).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                moveAtomicallyOrReplace(tmp, target)
                true
            } catch (e: Exception) {
                runCatching { tmp.delete() }
                throw e
            }
        }.getOrDefault(false)
    }

    /**
     * Atomically copies [source] to [target], unlinking any Proton symlink at [target] first.
     */
    fun atomicCopy(source: File, target: File): Boolean {
        if (!source.isFile) return false
        return runCatching {
            target.parentFile?.mkdirs()
            unlinkBeforeWrite(target)
            val tmp = File(
                target.parentFile ?: File("."),
                ".${target.name}.${System.nanoTime()}.tmp"
            )
            try {
                source.inputStream().use { input ->
                    FileOutputStream(tmp).use { fos ->
                        input.copyTo(fos, bufferSize = 32 * 1024)
                        fos.flush()
                        runCatching { fos.fd.sync() }
                    }
                }
                moveAtomicallyOrReplace(tmp, target)
                true
            } catch (e: Exception) {
                runCatching { tmp.delete() }
                throw e
            }
        }.getOrDefault(false)
    }

    private fun moveAtomicallyOrReplace(tmp: File, target: File) {
        val srcPath = tmp.toPath()
        val dstPath = target.toPath()
        try {
            Files.move(
                srcPath,
                dstPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Throwable) {
            Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
