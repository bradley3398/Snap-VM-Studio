package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Section 12: SnapCapture (PNG screenshots & session recording manifest into `~/SnapShared/Captures`)
 * and Per-Container Lifecycle Macros (`onBoot`, `onLaunch`, `onExit`) + Reusable Workspace Recipes.
 */
object SnapCaptureAndMacrosEngine {

    enum class MacroLifecycleHook(val key: String, val label: String) {
        ON_BOOT("onBoot", "On Container Boot"),
        ON_LAUNCH("onLaunch", "On App Launch"),
        ON_EXIT("onExit", "On Session Exit")
    }

    data class ContainerMacro(
        val id: String,
        val containerScope: String,
        val hook: MacroLifecycleHook,
        val command: String,
        val enabled: Boolean = true
    )

    data class WorkspaceRecipe(
        val id: String,
        val title: String,
        val subtitle: String,
        val engineSummary: String,
        val steps: List<String>
    )

    val BUILTIN_WORKSPACE_RECIPES: List<WorkspaceRecipe> = listOf(
        WorkspaceRecipe(
            id = "recipe_dev_workstation",
            title = "Full-Stack Linux Dev Workstation",
            subtitle = "Ubuntu 26.04 + XFCE 4.20 + Python/Node/Rust + SnapAI",
            engineSummary = "SnapLinux + SnapShell + SnapAI",
            steps = listOf(
                "Provision Ubuntu 26.04 LTS with XFCE 4.20 HiDPI",
                "Install Python & Web/TypeScript SnapDev Stacks",
                "Link ~/SnapShared and verify PulseAudio 127.0.0.1:4713"
            )
        ),
        WorkspaceRecipe(
            id = "recipe_windows_gaming_arm64ec",
            title = "Proton 11 ARM64EC Sharp Gaming Desk",
            subtitle = "120Hz VSync + ClearType LCD + Auto-Backup Saves",
            engineSummary = "Wine/Proton ARM64EC + Turnip/Vulkan HAL",
            steps = listOf(
                "Audit libc++_shared.so & quarantine libc++.so shadows",
                "Enable ClearType LCD fonts & 1:1 X11 surface scaling",
                "Attach onExit macro to auto-backup saves to ~/SnapShared/Saves"
            )
        ),
        WorkspaceRecipe(
            id = "recipe_qemu_alpine_lab",
            title = "Instant QEMU Alpine ARM64 NetLab",
            subtitle = "VirtIO-GPU + VirtIO-9p SnapShared + SSH Port Forward",
            engineSummary = "QEMU aarch64 + VirtIO-Net hostfwd",
            steps = listOf(
                "Download Alpine 3.21 aarch64 ISO with 3x StatFs preflight",
                "Attach VirtIO-9p ~/SnapShared mount + hostfwd tcp::2222-:22",
                "Boot with viewport-matched EDID resolution"
            )
        )
    )

    fun capturesDir(filesDir: File): File =
        File(SnapShellEngine.sharedDir(filesDir), AppBrandConfig.CAPTURES_SUBDIR).apply { mkdirs() }

    /**
     * Saves a crisp lossless PNG screenshot into `~/SnapShared/Captures/` strictly on `Dispatchers.IO`.
     */
    suspend fun savePngScreenshot(
        filesDir: File,
        bitmap: Bitmap,
        prefix: String = "snapvm"
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = capturesDir(filesDir)
            val safe = prefix.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "snapvm" }
            val out = File(dir, "${safe}_${System.currentTimeMillis()}.png")
            FileOutputStream(out).use { fos ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    throw IllegalStateException("PNG compression returned false")
                }
                fos.flush()
            }
            out
        }
    }

    fun macrosStoreFile(filesDir: File): File =
        File(filesDir, "snapvm_macros_v2.tsv")

    fun loadMacros(filesDir: File): List<ContainerMacro> {
        val f = macrosStoreFile(filesDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines()
                .filter { it.isNotBlank() }
                .mapNotNull { line ->
                    val p = line.split('\t')
                    if (p.size < 5) return@mapNotNull null
                    val hook = MacroLifecycleHook.entries.firstOrNull { it.key == p[2] } ?: return@mapNotNull null
                    ContainerMacro(
                        id = p[0],
                        containerScope = p[1],
                        hook = hook,
                        command = p[3],
                        enabled = p[4].toBooleanStrictOrNull() ?: true
                    )
                }
        }.getOrDefault(emptyList())
    }

    fun saveMacros(filesDir: File, macros: List<ContainerMacro>) {
        runCatching {
            val f = macrosStoreFile(filesDir)
            f.writeText(
                macros.joinToString("\n") { m ->
                    val cleanCmd = m.command.replace('\t', ' ').replace('\n', ' ')
                    "${m.id}\t${m.containerScope}\t${m.hook.key}\t$cleanCmd\t${m.enabled}"
                }
            )
        }
    }
}
