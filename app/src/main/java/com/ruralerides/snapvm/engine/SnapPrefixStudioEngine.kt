package com.ruralerides.snapvm.engine

import android.system.Os
import androidx.compose.runtime.Immutable
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Unified Prefix Studio Engine for BOTH Wine/Proton Prefixes and Linux Prefix Templates.
 *
 * Capabilities:
 * - 5 one-tap Wine/Proton Prefix Templates (Proton 11 ARM64EC Gaming, Classic Win7/XP Retro,
 *   Windows Apps / Electron, Steam Windows Bridge, Clean Minimal Blank).
 * - Pure-Kotlin Runtime & DLL Manager (VC++ AIO, DXVK, VKD3D-Proton, D7VK, DirectX 9-11,
 *   Wine Mono, Wine Gecko, CoreFonts, OpenAL, PhysX) — zero external shell helper dependencies.
 * - Windows Version Switcher (`win11`, `win10`, `win7`, `winxp`), Drive Letter Mapper (`D:`, `E:`, `G:`),
 *   Save-Game Vault backup/restore, and non-destructive Reset Registry & System32 (keeping games & saves).
 * - 6 one-tap Linux Prefix Templates + Save Any Container as Reusable Master Template
 *   (`filesDir/snaplinux_templates/`) + per-container Clean Snapshots & Instant Restore.
 *
 * Strictly executes all archive, filesystem, and compression I/O on `Dispatchers.IO`.
 */
object SnapPrefixStudioEngine {

    const val LINUX_TEMPLATES_DIR_NAME = "snaplinux_templates"
    const val SNAPSHOTS_SUBDIR_NAME = "snapshots"
    const val CLEAN_SNAPSHOT_FILENAME = "clean_snapshot.tar.gz"

    // =========================================================================
    // 1. WINE / PROTON PREFIX TEMPLATES (5 PRESETS)
    // =========================================================================

    enum class WinePrefixTemplate(
        val id: String,
        val title: String,
        val badge: String,
        val subtitle: String,
        val recommendedRuntime: BionicWineRuntimeOption,
        val windowsVersion: String,
        val dxWrapper: WineDxWrapperOption,
        val environmentType: WineEnvironmentType,
        val steamOptimized: Boolean,
        val chromiumShims: Boolean,
        val defaultDllOverrides: Map<String, String>
    ) {
        PROTON_11_ARM64EC_GAMING(
            id = "proton_11_arm64ec_gaming",
            title = "Proton 11 ARM64EC Gaming",
            badge = "DXVK + VKD3D",
            subtitle = "Native FEXCore ARM64EC + DXVK-GPLAsync + VKD3D-Proton + XInput controller + high FPS pacing",
            recommendedRuntime = BionicWineRuntimeOption.PROTON_11_ARM64EC,
            windowsVersion = "win10",
            dxWrapper = WineDxWrapperOption.VKD3D_PROTON,
            environmentType = WineEnvironmentType.GAMING,
            steamOptimized = true,
            chromiumShims = false,
            defaultDllOverrides = mapOf(
                "d3d11" to "n,b",
                "d3d12" to "n,b",
                "dxgi" to "n,b",
                "d3d10core" to "n,b",
                "vcruntime140" to "n,b",
                "ucrtbase" to "n,b"
            )
        ),
        CLASSIC_WIN7_XP_RETRO(
            id = "classic_win7_xp_retro",
            title = "Classic Win7 / XP Retro",
            badge = "32-bit + D7VK",
            subtitle = "Windows 7/XP compatibility mode with WineD3D/D7VK, legacy DirectX 7-9, and 32-bit WoW64 tuning",
            recommendedRuntime = BionicWineRuntimeOption.VANILLA_WINE,
            windowsVersion = "win7",
            dxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
            environmentType = WineEnvironmentType.GAMING,
            steamOptimized = false,
            chromiumShims = false,
            defaultDllOverrides = mapOf(
                "ddraw" to "n,b",
                "d3d8" to "n,b",
                "d3d9" to "n,b",
                "dinput8" to "n,b"
            )
        ),
        WINDOWS_APPS_ELECTRON(
            id = "windows_apps_electron",
            title = "Windows Apps / Electron",
            badge = "HiDPI + Shims",
            subtitle = "Windows 10 + ClearType LCD subpixel fonts + Chromium/Electron --no-sandbox compatibility + PDF printer",
            recommendedRuntime = BionicWineRuntimeOption.PROTON_11_X64,
            windowsVersion = "win10",
            dxWrapper = WineDxWrapperOption.DXVK_SAREK,
            environmentType = WineEnvironmentType.SOFTWARE,
            steamOptimized = false,
            chromiumShims = true,
            defaultDllOverrides = mapOf(
                "ucrtbase" to "n,b",
                "vcruntime140" to "n,b",
                "msvcp140" to "n,b"
            )
        ),
        STEAM_WINDOWS_BRIDGE(
            id = "steam_windows_bridge",
            title = "Steam Windows Bridge",
            badge = "Steam VGUI",
            subtitle = "Proton 11 ARM64EC pre-tuned for Steam Windows client (-vgui low overhead) + Auto Save-Game Vault",
            recommendedRuntime = BionicWineRuntimeOption.PROTON_11_ARM64EC,
            windowsVersion = "win10",
            dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
            environmentType = WineEnvironmentType.GAMING,
            steamOptimized = true,
            chromiumShims = true,
            defaultDllOverrides = mapOf(
                "d3d11" to "n,b",
                "dxgi" to "n,b",
                "d3dcompiler_47" to "n,b",
                "vcruntime140" to "n,b",
                "ucrtbase" to "n,b"
            )
        ),
        CLEAN_MINIMAL_BLANK(
            id = "clean_minimal_blank",
            title = "Clean Minimal Blank",
            badge = "Pristine",
            subtitle = "Zero overrides, zero extra shims — pristine default Wine prefix for debugging or custom setups",
            recommendedRuntime = BionicWineRuntimeOption.VANILLA_WINE,
            windowsVersion = "win10",
            dxWrapper = WineDxWrapperOption.WINED3D_VULKAN,
            environmentType = WineEnvironmentType.SOFTWARE,
            steamOptimized = false,
            chromiumShims = false,
            defaultDllOverrides = emptyMap()
        );

        companion object {
            fun fromId(raw: String?): WinePrefixTemplate =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: PROTON_11_ARM64EC_GAMING
        }
    }

    fun buildConfigFromWineTemplate(
        containerId: Int,
        customName: String = "",
        template: WinePrefixTemplate,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
    ): WineContainerConfig {
        val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
        val gpuDriver = if (isAdreno) WineGraphicsDriverOption.TURNIP_ADRENO else WineGraphicsDriverOption.VIRGL_OPENGL
        val effectiveDx = if (!isAdreno && template.dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC) {
            WineDxWrapperOption.DXVK_SAREK
        } else {
            template.dxWrapper
        }
        val useEsync = deviceProfile?.kernel?.supportsEsync == true && template.environmentType == WineEnvironmentType.GAMING
        val syncPrim = if (useEsync) WineSyncPrimitiveOption.ESYNC else WineSyncPrimitiveOption.SERVER
        val name = customName.trim().ifBlank { template.title }

        return WineContainerConfig(
            containerId = containerId,
            name = name,
            environmentType = template.environmentType,
            screenSize = if (template.environmentType == WineEnvironmentType.GAMING) "1280x720" else "1600x900",
            windowsVersion = template.windowsVersion,
            dpiScale = if (template == WinePrefixTemplate.WINDOWS_APPS_ELECTRON) 144 else 120,
            wineDesktopTheme = if (template.environmentType == WineEnvironmentType.GAMING) {
                WineDesktopThemeOption.SNAPVM_ARENA_GAMING.id
            } else {
                WineDesktopThemeOption.SNAPVM_CYBER.id
            },
            productivityCompatFixesEnabled = template.chromiumShims,
            steamGamingFixesEnabled = template.steamOptimized,
            gamingModeEnabled = template.environmentType == WineEnvironmentType.GAMING,
            steamVguiLowOverhead = template.steamOptimized,
            autoBrowserCompatShimsEnabled = template.chromiumShims,
            chromium39BitSafeMode = template.chromiumShims,
            clearTypeSubpixelEnabled = true,
            graphicsDriver = gpuDriver,
            dxWrapper = effectiveDx,
            syncPrimitive = syncPrim,
            box64Preset = if (template.environmentType == WineEnvironmentType.GAMING) {
                WinlatorBox64Preset.PERFORMANCE
            } else {
                WinlatorBox64Preset.COMPATIBILITY
            },
            audioBufferMs = if (template.environmentType == WineEnvironmentType.GAMING) 40 else 80,
            customDllOverrides = template.defaultDllOverrides,
            customEnvVars = mapOf(
                "WINEDEBUG" to "-all",
                "WINE_LARGE_ADDRESS_AWARE" to "1",
                "MESA_VK_WSI_PRESENT_MODE" to "mailbox"
            ),
            preferredBionicRuntime = template.recommendedRuntime.id,
            preferredRuntimeVersionLabel = template.recommendedRuntime.label
        )
    }

    // =========================================================================
    // 2. PURE-KOTLIN RUNTIME & DLL MANAGER (ZERO EXTERNAL HELPER DEPENDENCIES)
    // =========================================================================

    @Immutable
    data class SnapRuntimeDllPack(
        val id: String,
        val title: String,
        val category: String,
        val description: String,
        val probeDlls: List<String>,
        val recommendedOverrides: Map<String, String>
    )

    val RUNTIME_DLL_CATALOG: List<SnapRuntimeDllPack> = listOf(
        SnapRuntimeDllPack(
            id = "vcpp_aio",
            title = "VC++ 2005–2022 Redistributable AIO",
            category = "C++ Runtime",
            description = "Universal CRT, vcruntime140, msvcp140, and legacy msvcr120/100 overrides for modern PC games and apps.",
            probeDlls = listOf("ucrtbase.dll", "vcruntime140.dll", "msvcp140.dll"),
            recommendedOverrides = mapOf(
                "ucrtbase" to "n,b",
                "vcruntime140" to "n,b",
                "vcruntime140_1" to "n,b",
                "msvcp140" to "n,b",
                "msvcr120" to "n,b"
            )
        ),
        SnapRuntimeDllPack(
            id = "dxvk_2x",
            title = "DXVK 2.x (DirectX 8/9/10/11 → Vulkan)",
            category = "DirectX",
            description = "Translates Direct3D 8–11 directly to Vulkan with GPLAsync shader compilation.",
            probeDlls = listOf("d3d11.dll", "d3d10core.dll", "d3d9.dll", "dxgi.dll"),
            recommendedOverrides = mapOf(
                "d3d9" to "n,b",
                "d3d10core" to "n,b",
                "d3d11" to "n,b",
                "dxgi" to "n,b"
            )
        ),
        SnapRuntimeDllPack(
            id = "vkd3d_proton",
            title = "VKD3D-Proton (DirectX 12 → Vulkan)",
            category = "DirectX",
            description = "High-performance Direct3D 12 Vulkan translation layer for modern AAA titles.",
            probeDlls = listOf("d3d12.dll", "d3d12core.dll"),
            recommendedOverrides = mapOf(
                "d3d12" to "n,b",
                "d3d12core" to "n,b"
            )
        ),
        SnapRuntimeDllPack(
            id = "d7vk_retro",
            title = "D7VK (DirectDraw / DirectX 7 → Vulkan)",
            category = "Retro DirectX",
            description = "Hardware-accelerated DirectDraw and Direct3D 7 wrapper for classic Windows 98/XP/Win7 titles.",
            probeDlls = listOf("ddraw.dll"),
            recommendedOverrides = mapOf(
                "ddraw" to "n,b"
            )
        ),
        SnapRuntimeDllPack(
            id = "directx_9_11_compilers",
            title = "DirectX 9/10/11 Shader Compilers (d3dcompiler & d3dx)",
            category = "DirectX",
            description = "Configures d3dcompiler_47, d3dcompiler_43, and d3dx9_43 native/builtin routing.",
            probeDlls = listOf("d3dcompiler_47.dll"),
            recommendedOverrides = mapOf(
                "d3dcompiler_47" to "n,b",
                "d3dcompiler_43" to "n,b",
                "d3dx9_43" to "n,b"
            )
        ),
        SnapRuntimeDllPack(
            id = "wine_mono",
            title = "Wine Mono (.NET Framework Runtime)",
            category = "Managed Runtime",
            description = "Open-source .NET runtime enabling C# / WPF / WinForms apps and Unity tools inside Wine.",
            probeDlls = listOf("mscoree.dll"),
            recommendedOverrides = mapOf("mscoree" to "b,n")
        ),
        SnapRuntimeDllPack(
            id = "wine_gecko",
            title = "Wine Gecko (Embedded MSHTML Engine)",
            category = "Web Runtime",
            description = "Gecko-based HTML rendering engine for Windows installers, game launchers, and help viewers.",
            probeDlls = listOf("mshtml.dll"),
            recommendedOverrides = mapOf("mshtml" to "b,n")
        ),
        SnapRuntimeDllPack(
            id = "corefonts",
            title = "CoreFonts (Liberation / DejaVu Metric-Compatible Fonts)",
            category = "Typography",
            description = "Metric-compatible Arial, Times, Courier, and Segoe replacements preventing garbled dialog text.",
            probeDlls = emptyList(),
            recommendedOverrides = emptyMap()
        ),
        SnapRuntimeDllPack(
            id = "openal",
            title = "OpenAL Soft 3D Audio",
            category = "Audio",
            description = "3D positional audio library required by classic idTech, Unreal, and indie Windows games.",
            probeDlls = listOf("openal32.dll"),
            recommendedOverrides = mapOf("openal32" to "n,b")
        ),
        SnapRuntimeDllPack(
            id = "physx",
            title = "PhysX CPU/Legacy Physics Support",
            category = "Physics",
            description = "Configures PhysXLoader and legacy physics DLL override hooks for older PC games.",
            probeDlls = listOf("physxloader.dll"),
            recommendedOverrides = mapOf("physxloader" to "n,b", "cudart32_30_9" to "n,b")
        )
    )

    data class RuntimePackApplyResult(
        val packId: String,
        val copiedDlls: Int,
        val appliedOverrides: Map<String, String>,
        val summary: String
    )

    fun inspectInstalledRuntimePacks(prefixDir: File): Set<String> {
        val sys32 = File(prefixDir, "drive_c/windows/system32")
        val markerDir = File(prefixDir, ".snapvm_runtime_packs")
        val installed = linkedSetOf<String>()
        RUNTIME_DLL_CATALOG.forEach { pack ->
            val hasMarker = File(markerDir, "${pack.id}.installed").isFile
            val hasDlls = pack.probeDlls.isNotEmpty() && pack.probeDlls.all { dll ->
                val f = File(sys32, dll)
                f.isFile && f.length() > 0L
            }
            if (hasMarker || hasDlls) {
                installed += pack.id
            }
        }
        return installed
    }

    /**
     * Stages available DLLs for [pack] from [wineRoot] (if present) into `system32`/`syswow64`,
     * writes the runtime pack marker, and returns merged `WINEDLLOVERRIDES` entries.
     * Never writes `.reg` files prior to first Wine boot.
     */
    suspend fun applyRuntimeDllPack(
        prefixDir: File,
        pack: SnapRuntimeDllPack,
        wineRoot: File?
    ): RuntimePackApplyResult = withContext(Dispatchers.IO) {
        val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        val syswow = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        var copied = 0

        if (wineRoot != null) {
            for (dll in pack.probeDlls) {
                val dst64 = File(sys32, dll)
                if (!dst64.isFile || dst64.length() == 0L) {
                    val src64 = listOf(
                        File(wineRoot, "lib/wine/x86_64-windows/$dll"),
                        File(wineRoot, "lib/wine/arm64ec-windows/$dll"),
                        File(wineRoot, "lib/wine/aarch64-windows/$dll"),
                        File(wineRoot, "lib64/wine/x86_64-windows/$dll")
                    ).firstOrNull { it.isFile && it.length() > 0L }
                    if (src64 != null && runCatching { src64.copyTo(dst64, overwrite = true); true }.getOrDefault(false)) {
                        copied++
                    }
                }
                val dst32 = File(syswow, dll)
                if (!dst32.isFile || dst32.length() == 0L) {
                    val src32 = File(wineRoot, "lib/wine/i386-windows/$dll")
                        .takeIf { it.isFile && it.length() > 0L }
                    if (src32 != null && runCatching { src32.copyTo(dst32, overwrite = true); true }.getOrDefault(false)) {
                        copied++
                    }
                }
            }
        }

        val markerDir = File(prefixDir, ".snapvm_runtime_packs").apply { mkdirs() }
        RootfsSafeIo.safeWriteFileAtomic(
            File(markerDir, "${pack.id}.installed"),
            "pack=${pack.id}\ntimestamp=${System.currentTimeMillis()}\ncopiedDlls=$copied\n"
        )

        RuntimePackApplyResult(
            packId = pack.id,
            copiedDlls = copied,
            appliedOverrides = pack.recommendedOverrides,
            summary = "${pack.title} configured ($copied DLLs staged, ${pack.recommendedOverrides.size} overrides)"
        )
    }

    // =========================================================================
    // 3. WINDOWS VERSION SWITCHER, DRIVE MAPPER, SAVE VAULT & RESET REGISTRY
    // =========================================================================

    enum class WindowsVersionTarget(
        val id: String,
        val label: String,
        val productName: String,
        val currentVersion: String,
        val currentBuild: String
    ) {
        WIN11("win11", "Windows 11", "Microsoft Windows 11", "10.0", "22631"),
        WIN10("win10", "Windows 10", "Microsoft Windows 10", "10.0", "19045"),
        WIN7("win7", "Windows 7", "Microsoft Windows 7", "6.1", "7601"),
        WINXP("winxp", "Windows XP", "Microsoft Windows XP", "5.1", "2600");

        companion object {
            fun fromId(raw: String?): WindowsVersionTarget =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: WIN10
        }
    }

    /**
     * Safely switches the prefix's Windows version inside `user.reg` ONLY if the prefix has already
     * completed first Wine boot (`hasHealthyWin64SystemReg`). Never creates premature `.reg` files.
     */
    suspend fun updateWindowsVersionSafe(
        prefixDir: File,
        target: WindowsVersionTarget
    ): Boolean = withContext(Dispatchers.IO) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withContext false
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return@withContext false
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            runCatching {
                val text = userReg.readText(Charsets.UTF_8)
                val section = "[Software\\\\Wine]"
                val lines = text.lines().toMutableList()
                val idx = lines.indexOfFirst { it.trim().startsWith(section, ignoreCase = true) }
                val kv = "\"Version\"=\"${target.id}\""
                val updated = if (idx < 0) {
                    buildString {
                        append(text.trimEnd())
                        appendLine()
                        appendLine()
                        appendLine("$section 1700000000")
                        appendLine(kv)
                    }
                } else {
                    var end = idx + 1
                    var replaced = false
                    while (end < lines.size && !lines[end].trim().startsWith("[")) {
                        if (lines[end].trim().startsWith("\"Version\"=", ignoreCase = true)) {
                            lines[end] = kv
                            replaced = true
                            break
                        }
                        end++
                    }
                    if (!replaced) lines.add(end, kv)
                    lines.joinToString("\n") + "\n"
                }
                ContainerLockManager.unlinkBeforeWrite(userReg)
                ContainerLockManager.atomicWriteText(userReg, updated, Charsets.UTF_8)
            }.getOrDefault(false)
        }
    }

    /**
     * Maps a Windows drive letter (`D:`, `E:`, `G:`, etc.) inside `<prefixDir>/dosdevices/` to [hostDir].
     */
    suspend fun mapPrefixDriveLetter(
        prefixDir: File,
        letter: Char,
        hostDir: File
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanChar = letter.lowercaseChar()
        if (cleanChar !in 'd'..'y') return@withContext false
        hostDir.mkdirs()
        val dosdevices = File(prefixDir, "dosdevices").apply { mkdirs() }
        val linkFile = File(dosdevices, "${cleanChar}:")
        runCatching {
            Files.deleteIfExists(linkFile.toPath())
            val ok = runCatching {
                Os.symlink(hostDir.absolutePath, linkFile.absolutePath)
                Files.isSymbolicLink(linkFile.toPath())
            }.getOrDefault(false)
            if (!ok) {
                Files.createSymbolicLink(linkFile.toPath(), Paths.get(hostDir.absolutePath))
            }
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
    }

    fun listMappedDriveLetters(prefixDir: File): Map<String, String> {
        val dosdevices = File(prefixDir, "dosdevices")
        if (!dosdevices.isDirectory) return emptyMap()
        val result = linkedMapOf<String, String>()
        dosdevices.listFiles()?.sortedBy { it.name }?.forEach { entry ->
            if (entry.name.length == 2 && entry.name[1] == ':') {
                val target = runCatching { Files.readSymbolicLink(entry.toPath()).toString() }
                    .getOrElse { entry.canonicalPath }
                result[entry.name.uppercase(Locale.ROOT)] = target
            }
        }
        return result
    }

    /**
     * Restores previously vaulted saves from `filesDir/SnapShared/Saves/<slug>/` back into
     * `<prefixDir>/drive_c/users/`.
     */
    suspend fun restorePrefixSavesFromVault(
        filesDir: File,
        prefixDir: File,
        containerSlug: String
    ): WineV2SharpnessAndStorageEngine.SavesBackupResult = withContext(Dispatchers.IO) {
        val safeSlug = containerSlug.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "container" }
        val vaultDir = File(filesDir, "${AppBrandConfig.SHARED_DIR_NAME}/${AppBrandConfig.SAVES_SUBDIR}/$safeSlug")
        val usersDir = File(prefixDir, "drive_c/users").apply { mkdirs() }
        var restored = 0
        var totalBytes = 0L

        if (vaultDir.isDirectory) {
            runCatching {
                Files.walkFileTree(
                    vaultDir.toPath(),
                    emptySet(),
                    7,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (attrs.isSymbolicLink || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                            val rel = vaultDir.toPath().relativize(file).toString()
                            val dst = File(usersDir, rel)
                            dst.parentFile?.mkdirs()
                            runCatching {
                                Files.copy(file, dst.toPath(), StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS)
                                restored++
                                totalBytes += attrs.size()
                            }
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                            FileVisitResult.CONTINUE
                    }
                )
            }
        }
        WineV2SharpnessAndStorageEngine.SavesBackupResult(
            copiedFiles = restored,
            totalBytes = totalBytes,
            destinationDir = usersDir,
            summary = "Restored $restored save files (${totalBytes / 1024} KB) from Save-Game Vault"
        )
    }

    data class PrefixResetResult(
        val removedRegistryFiles: Int,
        val cleanedSystemDirs: Boolean,
        val preservedUserDataDirs: List<String>,
        val summary: String
    )

    /**
     * Non-destructive **Reset Registry & System32 (Keeping Games & Saves)**:
     * Deletes corrupted Wine registry hives (`system.reg`, `user.reg`, `userdef.reg`, `.update-timestamp`),
     * refreshes `drive_c/windows/system32` and `syswow64`, and leaves `drive_c/users`, `drive_c/Games`,
     * `drive_c/Program Files`, and `drive_c/Program Files (x86)` completely untouched!
     */
    suspend fun resetRegistryAndSystem32KeepingUserData(prefixDir: File): PrefixResetResult =
        withContext(Dispatchers.IO) {
            ContainerLockManager.withSyncPrefixLock(prefixDir) {
                var removedRegs = 0
                listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp").forEach { name ->
                    val f = File(prefixDir, name)
                    if (f.exists() && runCatching { f.delete() }.getOrDefault(false)) {
                        removedRegs++
                    }
                }
                val sys32 = File(prefixDir, "drive_c/windows/system32")
                val syswow = File(prefixDir, "drive_c/windows/syswow64")
                val cleanedSys = runCatching {
                    if (sys32.exists()) RootfsSafeIo.deleteDirectoryNoFollow(sys32)
                    if (syswow.exists()) RootfsSafeIo.deleteDirectoryNoFollow(syswow)
                    sys32.mkdirs()
                    syswow.mkdirs()
                    true
                }.getOrDefault(false)

                val preserved = listOf(
                    "drive_c/users",
                    "drive_c/Games",
                    "drive_c/Program Files",
                    "drive_c/Program Files (x86)"
                ).filter { File(prefixDir, it).exists() }

                PrefixResetResult(
                    removedRegistryFiles = removedRegs,
                    cleanedSystemDirs = cleanedSys,
                    preservedUserDataDirs = preserved,
                    summary = "Reset $removedRegs registry hives & refreshed system32/syswow64; preserved ${preserved.size} game/save folders."
                )
            }
        }

    // =========================================================================
    // 4. LINUX PREFIX TEMPLATES (6 PRESETS) & REUSABLE MASTER TEMPLATES
    // =========================================================================

    enum class LinuxPrefixTemplate(
        val id: String,
        val title: String,
        val badge: String,
        val subtitle: String,
        val distroId: String,
        val desktopProfile: SnapLinuxContainerEngine.DesktopGuiProfile,
        val layout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout,
        val themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
        val powerProfile: SnapLinuxContainerConfigStore.LinuxPowerProfile,
        val prewireSteamBox64: Boolean,
        val enableMangoHud: Boolean,
        val enableConkyHud: Boolean,
        val defaultFeaturePackId: String? = null
    ) {
        DEBIAN_13_DAILY(
            id = "debian_13_daily",
            title = "Debian 13 Daily Driver",
            badge = "XFCE4 Flagship",
            subtitle = "Obsidian Rural theme, Win11 taskbar, Firefox/Chromium auto-resolver, Thunar Power-OS suite",
            distroId = "debian_13",
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.BALANCED,
            prewireSteamBox64 = false,
            enableMangoHud = false,
            enableConkyHud = true,
            defaultFeaturePackId = "office_docs"
        ),
        DEBIAN_13_STEAM_GAMING(
            id = "debian_13_steam_gaming",
            title = "Debian 13 Steam & Gaming Box",
            badge = "Box64 + Steam",
            subtitle = "Pre-wired Box64/FEX + Steam ARM64 + MangoHud FPS overlay + Turnip/Zink Turbo profile",
            distroId = "debian_13",
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.PERFORMANCE_TURBO,
            prewireSteamBox64 = true,
            enableMangoHud = true,
            enableConkyHud = false,
            defaultFeaturePackId = "steam_gaming"
        ),
        UBUNTU_LTS_DEV_PRO(
            id = "ubuntu_lts_dev_pro",
            title = "Ubuntu LTS Developer Pro",
            badge = "ARM64 Dev",
            subtitle = "Ubuntu 24.04 ARM64 (ports.ubuntu.com) with developer toolchain, Git, Python 3, Neovim & Conky HUD",
            distroId = "ubuntu_24_04",
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.UBUNTU_LEFT_DOCK,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.BALANCED,
            prewireSteamBox64 = false,
            enableMangoHud = false,
            enableConkyHud = true,
            defaultFeaturePackId = "developer_pro"
        ),
        ALPINE_ULTRA_LIGHT(
            id = "alpine_ultra_light",
            title = "Alpine Ultra-Light Fast Boot",
            badge = "< 40 MB Fast",
            subtitle = "Instant-extract Alpine 3.21 + LXQt/XFCE Eco Cool profile for rapid desktop & lightweight browsing",
            distroId = "alpine_3_21",
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.CLASSIC_DESKTOP,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.ECO_COOL,
            prewireSteamBox64 = false,
            enableMangoHud = false,
            enableConkyHud = false
        ),
        CREATIVE_STUDIO(
            id = "creative_studio",
            title = "Creative Studio (Media & Design)",
            badge = "HiDPI Creator",
            subtitle = "Debian 13 + macOS-style Glass Dock + GIMP/Inkscape/Kdenlive/Audacity post-boot Creator Pack",
            distroId = "debian_13",
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.MACOS_STYLE,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.BALANCED,
            prewireSteamBox64 = false,
            enableMangoHud = false,
            enableConkyHud = true,
            defaultFeaturePackId = "creator_media"
        ),
        MINIMAL_HEADLESS_CLI(
            id = "minimal_headless_cli",
            title = "Minimal Headless CLI Server",
            badge = "SSH + Servers",
            subtitle = "Alpine 3.21 headless container tuned for SSH (:2222), code-server, aria2-rpc, and SnapShell",
            distroId = "alpine_3_21",
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.CLASSIC_DESKTOP,
            themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
            powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.ECO_COOL,
            prewireSteamBox64 = false,
            enableMangoHud = false,
            enableConkyHud = false,
            defaultFeaturePackId = "network_server"
        );

        companion object {
            fun fromId(raw: String?): LinuxPrefixTemplate =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: DEBIAN_13_DAILY
        }
    }

    fun buildConfigFromLinuxTemplate(
        containerId: String,
        customName: String = "",
        template: LinuxPrefixTemplate,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile? = null
    ): SnapLinuxContainerConfigStore.SnapLinuxContainerConfig {
        val base = SnapLinuxContainerConfigStore.createSmartDefaults(
            containerId = containerId,
            name = customName.trim().ifBlank { template.title },
            distroId = template.distroId,
            deviceProfile = deviceProfile
        )
        return base.copy(
            desktopProfileId = template.desktopProfile.id,
            desktopLayout = template.layout,
            themeId = template.themeId,
            powerProfile = template.powerProfile,
            prewireSteamBox64 = template.prewireSteamBox64,
            enableMangoHud = template.enableMangoHud,
            enableConkyHud = template.enableConkyHud,
            audioLatencyPresetId = if (template.prewireSteamBox64) "gaming_40" else "balanced_80"
        )
    }

    @Immutable
    data class ReusableMasterTemplate(
        val id: String,
        val name: String,
        val sourceDistroId: String,
        val desktopProfileId: String,
        val archiveFile: File,
        val sizeBytes: Long,
        val createdAtMs: Long
    )

    fun linuxTemplatesDir(filesDir: File): File =
        File(filesDir, LINUX_TEMPLATES_DIR_NAME).apply { mkdirs() }

    /**
     * Compresses an existing configured SnapLinux container into a reusable Master Template
     * archive (`filesDir/snaplinux_templates/<id>.tar.gz`) using atomic `.part` -> rename on `Dispatchers.IO`.
     */
    suspend fun saveContainerAsMasterTemplate(
        filesDir: File,
        instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        templateName: String = "${instance.displayTitle} Template"
    ): Result<ReusableMasterTemplate> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = linuxTemplatesDir(filesDir)
            val slug = SnapLinuxContainerEngine.sanitizeContainerId(templateName) + "_" + (System.currentTimeMillis() % 10000L)
            val destArchive = File(dir, "$slug.tar.gz")
            val partArchive = File(dir, "$slug.tar.gz.part")

            try {
                tarGzipDirectory(instance.rootDir, partArchive)
                atomicMove(partArchive, destArchive)
            } catch (t: Throwable) {
                runCatching { partArchive.delete() }
                throw t
            }

            val now = System.currentTimeMillis()
            val metaFile = File(dir, "$slug.meta")
            RootfsSafeIo.safeWriteFileAtomic(
                metaFile,
                buildString {
                    appendLine("id=$slug")
                    appendLine("name=$templateName")
                    appendLine("distroId=${instance.distro.id}")
                    appendLine("desktopProfileId=${instance.config.desktopProfileId}")
                    appendLine("createdAtMs=$now")
                }
            )
            // Mark source config as a template source
            val updatedCfg = instance.config.copy(isMasterTemplateSource = true)
            runCatching { SnapLinuxContainerConfigStore.saveConfig(instance.containerDir, updatedCfg) }

            ReusableMasterTemplate(
                id = slug,
                name = templateName,
                sourceDistroId = instance.distro.id,
                desktopProfileId = instance.config.desktopProfileId,
                archiveFile = destArchive,
                sizeBytes = destArchive.length(),
                createdAtMs = now
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    fun listMasterTemplates(filesDir: File): List<ReusableMasterTemplate> {
        val dir = File(filesDir, LINUX_TEMPLATES_DIR_NAME)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".tar.gz") && it.length() > 0L }
            ?.map { archive ->
                val slug = archive.name.removeSuffix(".tar.gz")
                val meta = File(dir, "$slug.meta")
                val props = if (meta.isFile) {
                    runCatching {
                        meta.readLines().mapNotNull { l ->
                            val i = l.indexOf('=')
                            if (i > 0) l.substring(0, i) to l.substring(i + 1) else null
                        }.toMap()
                    }.getOrDefault(emptyMap())
                } else emptyMap()
                ReusableMasterTemplate(
                    id = slug,
                    name = props["name"] ?: slug.replace('_', ' '),
                    sourceDistroId = props["distroId"] ?: "debian_13",
                    desktopProfileId = props["desktopProfileId"] ?: SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20.id,
                    archiveFile = archive,
                    sizeBytes = archive.length(),
                    createdAtMs = props["createdAtMs"]?.toLongOrNull() ?: archive.lastModified()
                )
            }
            ?.sortedByDescending { it.createdAtMs }
            .orEmpty()
    }

    suspend fun createContainerFromMasterTemplate(
        filesDir: File,
        template: ReusableMasterTemplate,
        newContainerName: String,
        isAdrenoGpu: Boolean = false
    ): Result<SnapLinuxContainerEngine.InstalledSnapLinuxInstance> = withContext(Dispatchers.IO) {
        runCatching {
            val newId = SnapLinuxContainerEngine.generateUniqueContainerId(filesDir, newContainerName, template.sourceDistroId)
            val cDir = SnapLinuxContainerEngine.containerDir(filesDir, newId)
            val rootfsDir = File(cDir, "rootfs").apply { mkdirs() }
            val stats = FileInputStream(template.archiveFile).use { fis ->
                SnapLinuxContainerEngine.extractRootfsTarArchive(fis, template.archiveFile.name, rootfsDir)
            }
            val detectedPm = SnapLinuxContainerEngine.detectPackageManager(rootfsDir)
            val distro = SnapLinuxContainerEngine.DISTRO_CATALOG.firstOrNull { it.id == template.sourceDistroId }
                ?.copy(pkgManager = detectedPm)
                ?: SnapLinuxContainerEngine.DISTRO_CATALOG.first().copy(pkgManager = detectedPm)

            val cfg = SnapLinuxContainerConfigStore.createSmartDefaults(
                containerId = newId,
                name = newContainerName,
                distroId = distro.id
            ).copy(desktopProfileId = template.desktopProfileId)

            SnapLinuxContainerConfigStore.saveConfig(cDir, cfg)
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = filesDir,
                distroRoot = rootfsDir,
                desktopProfile = cfg.desktopProfile,
                dpi = cfg.dpi,
                scaleFactor = cfg.hidpiScale,
                themeId = cfg.themeId,
                desktopLayout = cfg.desktopLayout,
                screenWidth = cfg.screenWidth,
                screenHeight = cfg.screenHeight,
                isAdrenoGpu = isAdrenoGpu,
                enableMangoHud = cfg.enableMangoHud,
                distroId = distro.id
            )
            SnapLinuxContainerEngine.InstalledSnapLinuxInstance(
                distro = distro,
                rootDir = rootfsDir,
                desktopProfile = cfg.desktopProfile,
                hidpiScale = cfg.hidpiScale,
                createdAtMs = cfg.createdAtMs,
                diskBytes = stats.totalBytes,
                fileCount = stats.extractedFiles,
                containerId = newId,
                containerDir = cDir,
                config = cfg
            )
        }
    }

    fun deleteMasterTemplate(template: ReusableMasterTemplate): Boolean {
        val meta = File(template.archiveFile.parentFile, "${template.id}.meta")
        runCatching { meta.delete() }
        return runCatching { template.archiveFile.delete() }.getOrDefault(false)
    }

    // =========================================================================
    // 5. CONTAINER CLEAN SNAPSHOTS & ONE-TAP ROLLBACK (SECTION 4)
    // =========================================================================

    fun cleanSnapshotFile(instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance): File =
        File(File(instance.containerDir, SNAPSHOTS_SUBDIR_NAME), CLEAN_SNAPSHOT_FILENAME)

    fun hasCleanSnapshot(instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance): Boolean {
        val f = cleanSnapshotFile(instance)
        return f.isFile && f.length() >= 20L
    }

    suspend fun saveContainerCleanSnapshot(
        instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = cleanSnapshotFile(instance)
            dest.parentFile?.mkdirs()
            val part = File(dest.parentFile, "$CLEAN_SNAPSHOT_FILENAME.part")
            try {
                tarGzipDirectory(instance.rootDir, part)
                atomicMove(part, dest)
            } catch (t: Throwable) {
                runCatching { part.delete() }
                throw t
            }
            dest
        }
    }

    suspend fun restoreContainerCleanSnapshot(
        instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance
    ): Result<SnapLinuxContainerEngine.RootfsExtractionStats> = withContext(Dispatchers.IO) {
        runCatching {
            val snap = cleanSnapshotFile(instance)
            if (!snap.isFile || snap.length() == 0L) {
                throw IllegalStateException("No clean snapshot saved for '${instance.displayTitle}'.")
            }
            if (instance.rootDir.exists()) {
                RootfsSafeIo.deleteDirectoryNoFollow(instance.rootDir)
            }
            instance.rootDir.mkdirs()
            FileInputStream(snap).use { fis ->
                SnapLinuxContainerEngine.extractRootfsTarArchive(fis, snap.name, instance.rootDir)
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun tarGzipDirectory(sourceRoot: File, outTarGz: File) {
        outTarGz.parentFile?.mkdirs()
        val rootPath = sourceRoot.toPath()
        FileOutputStream(outTarGz).use { fos ->
            BufferedOutputStream(fos, 64 * 1024).use { bos ->
                GZIPOutputStream(bos).use { gzos ->
                    TarArchiveOutputStream(gzos).use { tar ->
                        tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                        tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                        val buf = ByteArray(32 * 1024)
                        Files.walkFileTree(
                            rootPath,
                            emptySet(),
                            Int.MAX_VALUE,
                            object : SimpleFileVisitor<Path>() {
                                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                                    if (dir == rootPath) return FileVisitResult.CONTINUE
                                    val rel = rootPath.relativize(dir).toString().replace('\\', '/')
                                    if (rel == "tmp" || rel.startsWith("tmp/") ||
                                        rel == "proc" || rel.startsWith("proc/") ||
                                        rel == "sys" || rel.startsWith("sys/") ||
                                        rel == "dev" || rel.startsWith("dev/")
                                    ) {
                                        return FileVisitResult.SKIP_SUBTREE
                                    }
                                    runCatching {
                                        val entry = TarArchiveEntry(dir.toFile(), "$rel/")
                                        tar.putArchiveEntry(entry)
                                        tar.closeArchiveEntry()
                                    }
                                    return FileVisitResult.CONTINUE
                                }

                                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                                    val rel = rootPath.relativize(file).toString().replace('\\', '/')
                                    if (rel.startsWith("tmp/") || rel.startsWith("proc/") || rel.startsWith("sys/") || rel.startsWith("dev/")) {
                                        return FileVisitResult.CONTINUE
                                    }
                                    runCatching {
                                        if (attrs.isSymbolicLink) {
                                            val linkTarget = Files.readSymbolicLink(file).toString()
                                            val entry = TarArchiveEntry(rel, TarArchiveEntry.LF_SYMLINK).apply {
                                                linkName = linkTarget
                                            }
                                            tar.putArchiveEntry(entry)
                                            tar.closeArchiveEntry()
                                        } else if (attrs.isRegularFile) {
                                            val item = file.toFile()
                                            val entry = TarArchiveEntry(item, rel).apply {
                                                size = attrs.size()
                                                mode = if (item.canExecute()) 0b111101101 else 0b110100100 // 0755 or 0644
                                            }
                                            tar.putArchiveEntry(entry)
                                            FileInputStream(item).use { fis ->
                                                var n = fis.read(buf)
                                                while (n > 0) {
                                                    tar.write(buf, 0, n)
                                                    n = fis.read(buf)
                                                }
                                            }
                                            tar.closeArchiveEntry()
                                        }
                                    }
                                    return FileVisitResult.CONTINUE
                                }

                                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                                    FileVisitResult.CONTINUE
                            }
                        )
                    }
                }
            }
        }
    }

    private fun atomicMove(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val moved = runCatching {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        }.getOrDefault(false)
        if (!moved) {
            if (!src.renameTo(dst)) {
                src.copyTo(dst, overwrite = true)
                src.delete()
            }
        }
    }
}
