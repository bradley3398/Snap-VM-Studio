package com.ruralerides.snapvm.engine

import java.io.File

/**
 * Cross-Engine Shared Fabric connecting Linux PRoot containers, Wine/Proton prefixes (`S:\` and
 * `C:\SnapVM_Apps\SnapShared`), and QEMU Virtual Machines (`virtio-9p` / VVFAT shared folder).
 *
 * Uses pure-Kotlin JSON serialization/parsing so all handoff & traversal guards execute identically
 * on Android devices and unmocked JVM unit tests.
 */
object SnapCrossEngineFabric {

    const val HANDOFF_MANIFEST_NAME = "snap_wine_handoff.json"
    private const val FABRIC_DIR_NAME = "snap_shared_fabric"

    data class PendingWineHandoff(
        val guestRelativePath: String,
        val arguments: String,
        val requestedAtMs: Long,
        val sourceEngine: String
    )

    fun ensureSharedFabricDir(filesDir: File): File {
        val dir = File(filesDir, FABRIC_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val handoffDir = File(dir, "handoff")
        if (!handoffDir.exists()) handoffDir.mkdirs()
        return dir
    }

    /**
     * Installs `/usr/local/bin/snap-open-windows` inside [distroRoot] so Linux desktop apps and
     * terminals can queue a Windows `.exe`/`.msi` into the shared fabric for instant Wine handoff.
     */
    fun installSnapOpenWindowsHelper(distroRoot: File): File? {
        val binDir = File(distroRoot, "usr/local/bin").apply { mkdirs() }
        val helper = File(binDir, "snap-open-windows")
        val script = """
            #!/bin/sh
            set -eu
            if [ "${'$'}#" -lt 1 ]; then
                echo "Usage: snap-open-windows <file-in-shared-fabric> [args]" >&2
                exit 1
            fi
            TARGET="${'$'}1"
            shift || true
            ARGS="${'$'}*"
            SHARED_DIR="${'$'}{SNAP_SHARED_FABRIC_DIR:-/mnt/snap_shared}"
            mkdir -p "${'$'}SHARED_DIR/handoff"
            BASENAME="${'$'}(basename -- "${'$'}TARGET")"
            if [ -f "${'$'}TARGET" ]; then
                cp -f "${'$'}TARGET" "${'$'}SHARED_DIR/handoff/${'$'}BASENAME"
                REL="handoff/${'$'}BASENAME"
            else
                REL="${'$'}TARGET"
            fi
            TS="${'$'}(date +%s)000"
            printf '{"guestRelativePath":"%s","arguments":"%s","requestedAtMs":%s,"sourceEngine":"linux_proot"}\n' \
                "${'$'}REL" "${'$'}ARGS" "${'$'}TS" > "${'$'}SHARED_DIR/$HANDOFF_MANIFEST_NAME"
            echo "Queued Wine handoff: ${'$'}REL"
        """.trimIndent() + "\n"
        helper.writeText(script, Charsets.UTF_8)
        runCatching { helper.setExecutable(true, false) }
        return helper
    }

    /**
     * Reads and validates any pending cross-engine Wine handoff manifest inside [filesDir].
     * Strictly rejects path traversal (`..`), leading `/`, backslashes escaping root, or null bytes.
     */
    fun consumePendingWineHandoff(filesDir: File, consume: Boolean = true): PendingWineHandoff? {
        val sharedDir = ensureSharedFabricDir(filesDir)
        val manifestFile = File(sharedDir, HANDOFF_MANIFEST_NAME)
        if (!manifestFile.isFile) return null

        val raw = runCatching { manifestFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (consume) {
            runCatching { manifestFile.delete() }
        }
        if (raw.isBlank() || !raw.trimStart().startsWith("{")) return null

        val guestRel = extractJsonString(raw, "guestRelativePath")?.trim().orEmpty()
        val args = extractJsonString(raw, "arguments").orEmpty()
        val requestedAt = extractJsonLong(raw, "requestedAtMs") ?: System.currentTimeMillis()
        val sourceEngine = extractJsonString(raw, "sourceEngine")?.trim().orEmpty().ifEmpty { "linux_proot" }

        if (!isSafeRelativeGuestPath(sharedDir, guestRel)) {
            return null
        }

        return PendingWineHandoff(
            guestRelativePath = guestRel,
            arguments = args,
            requestedAtMs = requestedAt,
            sourceEngine = sourceEngine
        )
    }

    private fun isSafeRelativeGuestPath(sharedDir: File, relativePath: String): Boolean {
        if (relativePath.isBlank()) return false
        if (relativePath.startsWith("/") || relativePath.startsWith("\\") || relativePath.contains('\u0000')) return false
        val normalized = relativePath.replace('\\', '/')
        if (normalized.split('/').any { it == ".." }) return false
        val resolved = runCatching { File(sharedDir, normalized).canonicalFile }.getOrNull() ?: return false
        val rootCanonical = runCatching { sharedDir.canonicalFile }.getOrNull() ?: return false
        val isInside = resolved.path.startsWith(rootCanonical.path + File.separator) || resolved.path == rootCanonical.path
        return isInside && resolved.isFile
    }

    private fun extractJsonString(json: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return null
        return m.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
    }

    private fun extractJsonLong(json: String, key: String): Long? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?[0-9]+)").find(json) ?: return null
        return m.groupValues[1].toLongOrNull()
    }
}
