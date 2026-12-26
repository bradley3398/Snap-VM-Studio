package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

/**
 * Automatic PE-verified Wine DLL staging, builtin backup/rollback, merged override coordinator,
 * manifest caching, and shader-cache isolation manager for SnapVM Studio.
 *
 * Strictly obeys `ARCHITECTURE_RULES.md`:
 * - Zero external bash verb runners.
 * - Uses `ContainerLockManager.withSyncPrefixLock`, `unlinkBeforeWrite`, and `atomicCopy`/`atomicWriteText`.
 * - Zero pre-boot `.reg` writes (operates solely on `drive_c/windows/{system32,syswow64}`, manifest JSON,
 *   backup dir, and isolated shader cache dirs).
 */
object WineAutoDllManager {

    const val PE_MACHINE_I386 = 0x014C
    const val PE_MACHINE_AMD64 = 0x8664
    const val PE_MACHINE_ARM64 = 0xAA64
    const val PE_MACHINE_ARM64EC = 0xA641

    const val PE_OPT_MAGIC_PE32 = 0x010B
    const val PE_OPT_MAGIC_PE32_PLUS = 0x020B

    const val MANIFEST_FILE_NAME = ".snapvm_dll_manifest.json"
    const val BUILTIN_BACKUP_DIR_NAME = ".snapvm_builtin_dll_backups"
    const val SHADER_CACHE_DIR_NAME = "shader_caches"
    const val SHADER_CACHE_STAMP_FILE = ".snapvm_shader_cache_stamp.json"

    private const val MIN_VALID_PE_BYTES = 90L

    enum class PeTargetArch(val label: String, val windowsSubdir: String?) {
        X64("PE32+ x64 (0x8664)", "drive_c/windows/system32"),
        X86("PE32 x86 (0x014C)", "drive_c/windows/syswow64"),
        ARM64EC("ARM64EC (0xA641)", "drive_c/windows/system32"),
        ARM64("ARM64 (0xAA64)", null),
        INVALID("Invalid/Corrupt", null)
    }

    data class PeInspectionResult(
        val arch: PeTargetArch,
        val machine: Int?,
        val optionalMagic: Int?,
        val errorReason: String? = null
    ) {
        val isValidForWindowsTarget: Boolean get() = errorReason == null && arch.windowsSubdir != null
    }

    enum class DllPackCategory(val label: String) {
        DXVK("DXVK (DX8–11)"),
        VKD3D_PROTON("VKD3D-Proton (DX12)"),
        DDRAW_D7VK("D7VK / CNC-DDraw"),
        D3D_COMPILER("D3DCompiler / D3DX"),
        NVAPI("DXVK-NVAPI"),
        VCPP_REDIST("VC++ Runtime DLLs"),
        AUDIO("FAudio / XAudio / OpenAL"),
        RUNTIME_MSI("Wine Mono / Gecko")
    }

    data class PackSourceSpec(
        val dirName: String,
        val displayLabel: String,
        val category: DllPackCategory,
        val isDxWrapperPack: Boolean
    )

    val KNOWN_PACK_SOURCES: List<PackSourceSpec> = listOf(
        PackSourceSpec("wine_dxvk_gplasync", "DXVK-GPLAsync", DllPackCategory.DXVK, true),
        PackSourceSpec("wine_dxvk_sarek", "DXVK-Sarek", DllPackCategory.DXVK, true),
        PackSourceSpec("wine_dxvk", "DXVK", DllPackCategory.DXVK, true),
        PackSourceSpec("wine_dxvk_legacy", "DXVK Legacy", DllPackCategory.DXVK, true),
        PackSourceSpec("wine_vkd3d", "VKD3D-Proton", DllPackCategory.VKD3D_PROTON, true),
        PackSourceSpec("wine_d7vk", "D7VK", DllPackCategory.DDRAW_D7VK, true),
        PackSourceSpec("wine_d8vk_ddraw", "CNC-DDraw / D8VK", DllPackCategory.DDRAW_D7VK, true),
        PackSourceSpec("wine_dxvk_nvapi", "DXVK-NVAPI", DllPackCategory.NVAPI, true),
        PackSourceSpec("wine_d3dcompiler", "D3DCompiler", DllPackCategory.D3D_COMPILER, false),
        PackSourceSpec("wine_vcredist", "VC++ Redist", DllPackCategory.VCPP_REDIST, false),
        PackSourceSpec("vcredist", "VC++ Redist", DllPackCategory.VCPP_REDIST, false),
        PackSourceSpec("wine_faudio_openal", "FAudio / OpenAL", DllPackCategory.AUDIO, false),
        PackSourceSpec("wine_openal", "OpenAL", DllPackCategory.AUDIO, false)
    )

    private val WRAPPER_OVERRIDE_KEYS: Set<String> = setOf(
        "d3d8", "d3d9", "d3d10", "d3d10_1", "d3d10core",
        "d3d11", "d3d12", "d3d12core", "dxgi", "ddraw", "d3dimm",
        "glide", "glide2x", "glide3x", "nvapi", "nvapi64"
    )

    private val WINED3D_ROLLBACK_KEYS: Set<String> = setOf(
        "d3d8", "d3d9", "d3d10", "d3d10_1", "d3d10core",
        "d3d11", "d3d12", "d3d12core", "dxgi"
    )

    data class StagedDllInfo(
        val fileName: String,
        val targetFolder: String, // "system32" or "syswow64"
        val sourcePack: String,
        val category: DllPackCategory,
        val peArch: PeTargetArch,
        val sizeBytes: Long,
        val hadOriginalBackup: Boolean,
        val isDxWrapper: Boolean
    )

    data class RejectedDllEntry(
        val fileName: String,
        val sourcePack: String,
        val reason: String
    )

    data class AutoDllSyncResult(
        val cacheHit: Boolean,
        val stagedSystem32: List<StagedDllInfo>,
        val stagedSyswow64: List<StagedDllInfo>,
        val rejectedDlls: List<RejectedDllEntry>,
        val restoredBuiltinCount: Int,
        val mergedOverrides: String,
        val manifestStampHash: String,
        val monoReady: Boolean,
        val geckoReady: Boolean,
        val monoFileName: String?,
        val geckoFileName: String?,
        val activeWrapperId: String,
        val logLine: String
    ) {
        val totalStagedCount: Int get() = stagedSystem32.size + stagedSyswow64.size
    }

    data class LoadedDllsReadinessReport(
        val system32Active: List<StagedDllInfo>,
        val syswow64Active: List<StagedDllInfo>,
        val rejectedDlls: List<RejectedDllEntry>,
        val monoReady: Boolean,
        val geckoReady: Boolean,
        val monoFileName: String?,
        val geckoFileName: String?,
        val mergedOverrides: String,
        val manifestStampShort: String,
        val activeWrapperLabel: String,
        val installedPackCategories: Map<DllPackCategory, List<String>>,
        val shaderCacheKey: String
    )

    data class ShaderCacheIsolationResult(
        val cacheKey: String,
        val cacheRootDir: File,
        val dxvkCacheDir: File,
        val vkd3dCacheDir: File,
        val mesaCacheDir: File,
        val invalidatedPrevious: Boolean
    )

    /**
     * Deep PE32 / PE32+ / ARM64EC header validator.
     * Routes strictly from header machine + optional header magic and rejects:
     * - zero-byte, < 90-byte, truncated, or non-MZ / non-PE files
     * - machine/optional-magic mismatches (e.g. x64 with PE32 magic or x86 with PE32+ magic)
     * - swapped-bitness DLLs placed in an explicitly mismatched arch folder (`x64`/`x86`)
     * - pure ARM64 (`0xAA64`) DLLs and ARM64EC (`0xA641`) DLLs when not running ARM64EC runtime
     */
    fun inspectDllPeHeader(
        file: File?,
        isArm64EcRuntime: Boolean = false,
        enforceFolderBitnessMatch: Boolean = true
    ): PeInspectionResult {
        if (file == null || !file.exists() || !file.isFile) {
            return PeInspectionResult(PeTargetArch.INVALID, null, null, "File missing or not regular file")
        }
        val len = file.length()
        if (len == 0L) {
            return PeInspectionResult(PeTargetArch.INVALID, null, null, "Zero-byte DLL")
        }
        if (len < MIN_VALID_PE_BYTES) {
            return PeInspectionResult(PeTargetArch.INVALID, null, null, "Truncated file ($len bytes < $MIN_VALID_PE_BYTES)")
        }

        val parsed = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                if (b0 != 'M'.code || b1 != 'Z'.code) {
                    return@use PeInspectionResult(PeTargetArch.INVALID, null, null, "Missing MZ DOS signature")
                }
                raf.seek(0x3CL)
                val l0 = raf.read()
                val l1 = raf.read()
                val l2 = raf.read()
                val l3 = raf.read()
                if (l0 < 0 || l1 < 0 || l2 < 0 || l3 < 0) {
                    return@use PeInspectionResult(PeTargetArch.INVALID, null, null, "Truncated e_lfanew pointer")
                }
                val peOffset = ((l0 and 0xFF) or
                    ((l1 and 0xFF) shl 8) or
                    ((l2 and 0xFF) shl 16) or
                    ((l3 and 0xFF) shl 24)).toLong() and 0xFFFFFFFFL

                if (peOffset < 0x40L || peOffset + 26L > len) {
                    return@use PeInspectionResult(PeTargetArch.INVALID, null, null, "PE header offset out of bounds ($peOffset)")
                }
                raf.seek(peOffset)
                val p0 = raf.read()
                val p1 = raf.read()
                val p2 = raf.read()
                val p3 = raf.read()
                if (p0 != 'P'.code || p1 != 'E'.code || p2 != 0 || p3 != 0) {
                    return@use PeInspectionResult(PeTargetArch.INVALID, null, null, "Missing PE\\0\\0 signature")
                }
                val m0 = raf.read()
                val m1 = raf.read()
                if (m0 < 0 || m1 < 0) {
                    return@use PeInspectionResult(PeTargetArch.INVALID, null, null, "Truncated COFF machine field")
                }
                val machine = (m0 and 0xFF) or ((m1 and 0xFF) shl 8)

                // Read SizeOfOptionalHeader at peOffset + 20, optional magic at peOffset + 24
                raf.seek(peOffset + 24L)
                val om0 = raf.read()
                val om1 = raf.read()
                if (om0 < 0 || om1 < 0) {
                    return@use PeInspectionResult(PeTargetArch.INVALID, machine, null, "Truncated PE optional header magic")
                }
                val optMagic = (om0 and 0xFF) or ((om1 and 0xFF) shl 8)

                val arch = when (machine) {
                    PE_MACHINE_AMD64 -> {
                        if (optMagic != PE_OPT_MAGIC_PE32_PLUS) {
                            return@use PeInspectionResult(
                                PeTargetArch.INVALID, machine, optMagic,
                                "Bitness mismatch: AMD64 (0x8664) with non-PE32+ magic 0x${optMagic.toString(16)}"
                            )
                        }
                        PeTargetArch.X64
                    }
                    PE_MACHINE_I386 -> {
                        if (optMagic != PE_OPT_MAGIC_PE32) {
                            return@use PeInspectionResult(
                                PeTargetArch.INVALID, machine, optMagic,
                                "Bitness mismatch: i386 (0x014C) with non-PE32 magic 0x${optMagic.toString(16)}"
                            )
                        }
                        PeTargetArch.X86
                    }
                    PE_MACHINE_ARM64EC -> {
                        if (optMagic != PE_OPT_MAGIC_PE32_PLUS) {
                            return@use PeInspectionResult(
                                PeTargetArch.INVALID, machine, optMagic,
                                "Bitness mismatch: ARM64EC (0xA641) with non-PE32+ magic 0x${optMagic.toString(16)}"
                            )
                        }
                        if (!isArm64EcRuntime) {
                            return@use PeInspectionResult(
                                PeTargetArch.ARM64EC, machine, optMagic,
                                "ARM64EC DLL requires an ARM64EC Proton/Wine runtime"
                            )
                        }
                        PeTargetArch.ARM64EC
                    }
                    PE_MACHINE_ARM64 -> {
                        return@use PeInspectionResult(
                            PeTargetArch.ARM64, machine, optMagic,
                            "Pure ARM64 PE (0xAA64) cannot be staged into x64/WoW64 prefix"
                        )
                    }
                    else -> {
                        return@use PeInspectionResult(
                            PeTargetArch.INVALID, machine, optMagic,
                            "Unsupported PE machine type 0x${machine.toString(16)}"
                        )
                    }
                }

                if (enforceFolderBitnessMatch) {
                    val folderHint = detectFolderArchHint(file)
                    if (folderHint == "x64" && arch == PeTargetArch.X86) {
                        return@use PeInspectionResult(
                            PeTargetArch.INVALID, machine, optMagic,
                            "Swapped bitness: PE32 x86 DLL inside x64 folder (${file.parentFile?.name})"
                        )
                    }
                    if (folderHint == "x86" && (arch == PeTargetArch.X64 || arch == PeTargetArch.ARM64EC)) {
                        return@use PeInspectionResult(
                            PeTargetArch.INVALID, machine, optMagic,
                            "Swapped bitness: 64-bit DLL inside x86 folder (${file.parentFile?.name})"
                        )
                    }
                }

                PeInspectionResult(arch = arch, machine = machine, optionalMagic = optMagic, errorReason = null)
            }
        }.getOrElse { ex ->
            PeInspectionResult(PeTargetArch.INVALID, null, null, "PE read error: ${ex.message ?: "unknown"}")
        }
        return parsed
    }

    private fun detectFolderArchHint(file: File): String? {
        val parentLow = file.parentFile?.name?.lowercase(Locale.ROOT).orEmpty()
        val pathLow = file.absolutePath.replace('\\', '/').lowercase(Locale.ROOT)
        return when {
            parentLow in setOf("x64", "win64", "amd64", "x86_64", "system32") ||
                pathLow.contains("/x64/") || pathLow.contains("/win64/") || pathLow.contains("/amd64/") -> "x64"
            parentLow in setOf("x32", "x86", "win32", "i386", "syswow64") ||
                pathLow.contains("/x32/") || pathLow.contains("/x86/") || pathLow.contains("/win32/") || pathLow.contains("/i386/") -> "x86"
            else -> null
        }
    }

    /**
     * Resolves the ordered list of pack sources to stage for the given [wrapper].
     * Always includes support packs (D3DCompiler, VC++, FAudio/OpenAL) after graphics packs.
     */
    fun resolveActivePacksForWrapper(
        filesDir: File,
        wrapper: WineDxWrapperOption
    ): List<PackSourceSpec> {
        val selected = mutableListOf<PackSourceSpec>()
        fun addIfPresent(dirName: String) {
            val spec = KNOWN_PACK_SOURCES.firstOrNull { it.dirName == dirName } ?: return
            val dir = File(filesDir, dirName)
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath()) && selected.none { it.dirName == dirName }) {
                selected.add(spec)
            }
        }

        when (wrapper) {
            WineDxWrapperOption.DXVK_GPLASYNC -> {
                addIfPresent("wine_dxvk_gplasync")
                if (selected.isEmpty()) addIfPresent("wine_dxvk")
                if (selected.isEmpty()) addIfPresent("wine_dxvk_sarek")
                // Stage VKD3D-Proton (d3d12/d3d12core) side-by-side when installed; DXVK retains dxgi.dll ownership.
                addIfPresent("wine_vkd3d")
                addIfPresent("wine_dxvk_nvapi")
                // Still allow D7VK/DDraw side-by-side for older DirectDraw apps without overriding DXVK dxgi
                addIfPresent("wine_d7vk")
                addIfPresent("wine_d8vk_ddraw")
            }
            WineDxWrapperOption.DXVK_SAREK -> {
                addIfPresent("wine_dxvk_sarek")
                if (selected.isEmpty()) addIfPresent("wine_dxvk_legacy")
                if (selected.isEmpty()) addIfPresent("wine_dxvk")
                addIfPresent("wine_d7vk")
                addIfPresent("wine_d8vk_ddraw")
            }
            WineDxWrapperOption.DXVK_STANDARD -> {
                addIfPresent("wine_dxvk")
                if (selected.isEmpty()) addIfPresent("wine_dxvk_gplasync")
                // Stage VKD3D-Proton (d3d12/d3d12core) side-by-side when installed; DXVK retains dxgi.dll ownership.
                addIfPresent("wine_vkd3d")
                addIfPresent("wine_dxvk_nvapi")
                addIfPresent("wine_d7vk")
                addIfPresent("wine_d8vk_ddraw")
            }
            WineDxWrapperOption.VKD3D_PROTON -> {
                // Stage DXVK first so DXVK owns d3d8/d3d9/d3d10core/d3d11/dxgi, then VKD3D adds d3d12/d3d12core
                addIfPresent("wine_dxvk_gplasync")
                if (selected.none { it.category == DllPackCategory.DXVK }) addIfPresent("wine_dxvk")
                if (selected.none { it.category == DllPackCategory.DXVK }) addIfPresent("wine_dxvk_sarek")
                addIfPresent("wine_vkd3d")
                addIfPresent("wine_dxvk_nvapi")
                addIfPresent("wine_d7vk")
                addIfPresent("wine_d8vk_ddraw")
            }
            WineDxWrapperOption.CNC_DDRAW,
            WineDxWrapperOption.DGVOODOO2_WRAPPER -> {
                addIfPresent("wine_d7vk")
                addIfPresent("wine_d8vk_ddraw")
            }
            WineDxWrapperOption.WINED3D_OPENGL,
            WineDxWrapperOption.WINED3D_VULKAN -> {
                // Do not stage DX wrapper packs; WineD3D rollback will restore original builtins.
            }
        }

        // Always wire downloaded support packs (D3DCompiler, VC++ redist, FAudio/OpenAL)
        addIfPresent("wine_d3dcompiler")
        addIfPresent("wine_vcredist")
        addIfPresent("vcredist")
        addIfPresent("wine_faudio_openal")
        addIfPresent("wine_openal")

        return selected
    }

    /**
     * Stages all valid downloaded DLL packs into `drive_c/windows/{system32,syswow64}`,
     * verifies PE headers, backs up originals before overwriting, restores builtins when switching
     * back to WineD3D, caches a prefix manifest stamp for fast repeat boots, and computes merged
     * non-conflicting `WINEDLLOVERRIDES`.
     */
    fun syncPrefixDlls(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        isArm64EcRuntime: Boolean = false,
        existingEnvOverrides: String? = null,
        forceRestage: Boolean = false,
        gstreamerMissing: Boolean = false
    ): AutoDllSyncResult = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        prefixDir.mkdirs()
        val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
        val backupRoot = File(prefixDir, BUILTIN_BACKUP_DIR_NAME)
        val manifestFile = File(prefixDir, MANIFEST_FILE_NAME)

        val activePacks = resolveActivePacksForWrapper(filesDir, config.dxWrapper)
        val monoGecko = WineMonoGeckoProvisioner.deployMonoAndGecko(filesDir, prefixDir)
        val isWineD3d = config.dxWrapper == WineDxWrapperOption.WINED3D_OPENGL ||
            config.dxWrapper == WineDxWrapperOption.WINED3D_VULKAN

        val stampHash = computeManifestStamp(
            filesDir = filesDir,
            wrapper = config.dxWrapper,
            isArm64EcRuntime = isArm64EcRuntime,
            activePacks = activePacks,
            customOverrides = config.customDllOverrides,
            existingEnvOverrides = existingEnvOverrides,
            gstreamerMissing = gstreamerMissing
        )

        val prevManifest = readManifest(manifestFile)
        val diskStamp = computeManifestStamp(
            filesDir = filesDir,
            wrapper = config.dxWrapper,
            isArm64EcRuntime = isArm64EcRuntime,
            activePacks = activePacks,
            customOverrides = config.customDllOverrides,
            existingEnvOverrides = null,
            gstreamerMissing = gstreamerMissing
        )
        val normalizedIncoming = canonicalizeOverridesString(existingEnvOverrides)
        val envMatchesPrevMerged = prevManifest != null &&
            normalizedIncoming.isNotEmpty() &&
            normalizedIncoming == canonicalizeOverridesString(prevManifest.mergedOverrides)
        val prevDiskStampMatches = prevManifest != null &&
            (prevManifest.stampHash == stampHash || (prevManifest.diskStamp == diskStamp && (normalizedIncoming.isEmpty() || envMatchesPrevMerged)))
        if (!forceRestage && prevManifest != null && prevDiskStampMatches &&
            verifyManifestFilesPresent(sys32, syswow64, prevManifest)
        ) {
            val prevStagedKeys = (prevManifest.system32 + prevManifest.syswow64)
                .filter { entry ->
                    if (!isValidStagedOverrideEntry(entry, isArm64EcRuntime)) return@filter false
                    val key = WineDllCatalog.normalizeOverrideKey(entry.fileName)
                    if (key in NVAPI_OVERRIDE_KEYS) {
                        val onDiskDir = if (entry.targetFolder == "syswow64") syswow64 else sys32
                        val onDiskFile = File(onDiskDir, entry.fileName)
                        if (!onDiskFile.isFile || onDiskFile.length() < 512L) return@filter false
                        val diskArch = inspectDllPeHeader(
                            file = onDiskFile,
                            isArm64EcRuntime = isArm64EcRuntime,
                            enforceFolderBitnessMatch = false
                        ).arch
                        diskArch == PeTargetArch.X64 || (isArm64EcRuntime && diskArch == PeTargetArch.ARM64EC)
                    } else {
                        true
                    }
                }
                .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
                .filter { it.isNotEmpty() }
                .toSet()
            val prevRejectedKeys = prevManifest.rejected
                .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
                .filter { it.isNotEmpty() && it !in prevStagedKeys }
                .toSet()
            val merged = stripUnstagedNvapiOverrides(
                rawOverrides = buildMergedOverrides(
                    wrapper = config.dxWrapper,
                    stagedKeys = prevStagedKeys,
                    dxvkActive = activePacks.any { it.category == DllPackCategory.DXVK } && !isWineD3d,
                    vkd3dActive = activePacks.any { it.category == DllPackCategory.VKD3D_PROTON } && !isWineD3d,
                    ddrawActive = activePacks.any { it.category == DllPackCategory.DDRAW_D7VK } && !isWineD3d,
                    userCustomOverrides = config.customDllOverrides,
                    existingEnvOverrides = existingEnvOverrides,
                    gstreamerMissing = gstreamerMissing,
                    rejectedKeys = prevRejectedKeys
                ),
                stagedKeys = prevStagedKeys,
                userCustomOverrides = config.customDllOverrides
            )
            return@withSyncPrefixLock AutoDllSyncResult(
                cacheHit = true,
                stagedSystem32 = prevManifest.system32,
                stagedSyswow64 = prevManifest.syswow64,
                rejectedDlls = prevManifest.rejected,
                restoredBuiltinCount = 0,
                mergedOverrides = merged,
                manifestStampHash = prevManifest.stampHash,
                monoReady = monoGecko.monoReady || WineMonoGeckoProvisioner.isMonoInstalled(filesDir, prefixDir),
                geckoReady = monoGecko.geckoReady || WineMonoGeckoProvisioner.isGeckoInstalled(filesDir, prefixDir),
                monoFileName = monoGecko.monoFileName,
                geckoFileName = monoGecko.geckoFileName,
                activeWrapperId = config.dxWrapper.id,
                logLine = "[WINE-AUTO-DLL] cache=HIT stamp=${prevManifest.stampHash.take(10)} wrapper=${config.dxWrapper.id} sys32=${prevManifest.system32.size} syswow64=${prevManifest.syswow64.size}"
            )
        }

        // Track what we previously staged so we can cleanly restore builtins on WineD3D switch
        val prevSys32ByKey = prevManifest?.system32?.associateBy { it.fileName.lowercase(Locale.ROOT) }.orEmpty()
        val prevWow64ByKey = prevManifest?.syswow64?.associateBy { it.fileName.lowercase(Locale.ROOT) }.orEmpty()

        var restoredCount = 0
        if (isWineD3d) {
            restoredCount += rollbackDxWrapperDlls(
                targetDir = sys32,
                backupSubdir = File(backupRoot, "system32"),
                previouslyStaged = prevSys32ByKey
            )
            restoredCount += rollbackDxWrapperDlls(
                targetDir = syswow64,
                backupSubdir = File(backupRoot, "syswow64"),
                previouslyStaged = prevWow64ByKey
            )
        }

        val stagedSys32 = linkedMapOf<String, StagedDllInfo>()
        val stagedWow64 = linkedMapOf<String, StagedDllInfo>()
        val rejected = mutableListOf<RejectedDllEntry>()

        // Preserve non-wrapper entries if WineD3D rollback kept support DLLs
        val dxvkPresentInActive = activePacks.any { it.category == DllPackCategory.DXVK }
        val vkd3dPresentInActive = activePacks.any { it.category == DllPackCategory.VKD3D_PROTON }

        for (pack in activePacks) {
            val packDir = File(filesDir, pack.dirName)
            if (!packDir.isDirectory || Files.isSymbolicLink(packDir.toPath())) continue

            val hasX86OrX64Subdir = packDir.listFiles()?.any { child ->
                child.isDirectory && child.name.lowercase(Locale.ROOT) in setOf("x64", "x32", "x86", "win64", "win32", "amd64")
            } == true
            val dllFiles = packDir.walkTopDown()
                .onEnter { dir ->
                    if (Files.isSymbolicLink(dir.toPath())) return@onEnter false
                    val dirLow = dir.name.lowercase(Locale.ROOT)
                    if (hasX86OrX64Subdir && !isArm64EcRuntime && dirLow in setOf("arm64", "aarch64")) {
                        return@onEnter false
                    }
                    true
                }
                .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
                .sortedBy { it.absolutePath }
                .toList()

            for (dll in dllFiles) {
                val lowerName = dll.name.lowercase(Locale.ROOT)
                // Coordinate DXGI: when DXVK + VKD3D-Proton are both active, DXVK owns dxgi.dll
                if (pack.category == DllPackCategory.VKD3D_PROTON && lowerName == "dxgi.dll" && dxvkPresentInActive) {
                    continue
                }
                // Coordinate D8VK/D7VK: don't overwrite DXVK's d3d8.dll or dxgi.dll if DXVK already staged it
                if (pack.category == DllPackCategory.DDRAW_D7VK && dxvkPresentInActive && lowerName == "dxgi.dll") {
                    continue
                }

                val pe = inspectDllPeHeader(dll, isArm64EcRuntime = isArm64EcRuntime, enforceFolderBitnessMatch = true)
                if (!pe.isValidForWindowsTarget) {
                    rejected.add(
                        RejectedDllEntry(
                            fileName = dll.name,
                            sourcePack = pack.displayLabel,
                            reason = pe.errorReason ?: "Unsupported PE header"
                        )
                    )
                    continue
                }

                val isSystem32 = pe.arch == PeTargetArch.X64 || pe.arch == PeTargetArch.ARM64EC
                val folderName = if (isSystem32) "system32" else "syswow64"
                val targetDir = if (isSystem32) sys32 else syswow64
                val targetMap = if (isSystem32) stagedSys32 else stagedWow64
                val prevMap = if (isSystem32) prevSys32ByKey else prevWow64ByKey

                // Do not let lower-priority DXVK fallback overwrite an already-staged higher-priority DXVK DLL
                val existingStaged = targetMap[lowerName]
                if (existingStaged != null && existingStaged.category == pack.category) {
                    continue
                }

                val dest = File(targetDir, dll.name)
                val backupDir = File(backupRoot, folderName)
                val backupFile = File(backupDir, dll.name)

                var hadOriginalBackup = prevMap[lowerName]?.hadOriginalBackup ?: backupFile.isFile
                // Save original builtin DLL once before we overwrite it for the first time
                if (!hadOriginalBackup && !prevMap.containsKey(lowerName) && dest.isFile) {
                    backupDir.mkdirs()
                    if (ContainerLockManager.atomicCopy(dest, backupFile)) {
                        hadOriginalBackup = true
                    }
                }

                val copied = ContainerLockManager.atomicCopy(dll, dest)
                if (copied) {
                    targetMap[lowerName] = StagedDllInfo(
                        fileName = dll.name,
                        targetFolder = folderName,
                        sourcePack = pack.displayLabel,
                        category = pack.category,
                        peArch = pe.arch,
                        sizeBytes = dll.length(),
                        hadOriginalBackup = hadOriginalBackup,
                        isDxWrapper = pack.isDxWrapperPack
                    )
                }
            }
        }

        val finalSys32List = stagedSys32.values.toList()
        val finalWow64List = stagedWow64.values.toList()
        val stagedKeys = (finalSys32List + finalWow64List)
            .filter { isValidStagedOverrideEntry(it, isArm64EcRuntime) }
            .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
            .filter { it.isNotEmpty() }
            .toSet()

        val rejectedKeys = rejected
            .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
            .filter { it.isNotEmpty() && it !in stagedKeys }
            .toSet()

        val mergedOverrides = stripUnstagedNvapiOverrides(
            rawOverrides = buildMergedOverrides(
                wrapper = config.dxWrapper,
                stagedKeys = stagedKeys,
                dxvkActive = dxvkPresentInActive && !isWineD3d,
                vkd3dActive = vkd3dPresentInActive && !isWineD3d,
                ddrawActive = activePacks.any { it.category == DllPackCategory.DDRAW_D7VK } && !isWineD3d,
                userCustomOverrides = config.customDllOverrides,
                existingEnvOverrides = existingEnvOverrides,
                gstreamerMissing = gstreamerMissing,
                rejectedKeys = rejectedKeys
            ),
            stagedKeys = stagedKeys,
            userCustomOverrides = config.customDllOverrides
        )

        writeManifest(
            manifestFile = manifestFile,
            manifest = StoredManifest(
                stampHash = stampHash,
                activeWrapperId = config.dxWrapper.id,
                system32 = finalSys32List,
                syswow64 = finalWow64List,
                rejected = rejected,
                mergedOverrides = mergedOverrides,
                updatedAtMs = System.currentTimeMillis(),
                diskStamp = diskStamp
            )
        )

        val monoReady = monoGecko.monoReady || WineMonoGeckoProvisioner.isMonoInstalled(filesDir, prefixDir)
        val geckoReady = monoGecko.geckoReady || WineMonoGeckoProvisioner.isGeckoInstalled(filesDir, prefixDir)
        val logLine = buildString {
            append("[WINE-AUTO-DLL] cache=MISS stamp=${stampHash.take(10)} wrapper=${config.dxWrapper.id}")
            append(" sys32=${finalSys32List.size} syswow64=${finalWow64List.size}")
            if (rejected.isNotEmpty()) {
                val sample = rejected.take(3).joinToString(",") { "${it.fileName}(${it.reason.take(28)})" }
                append(" rejected=${rejected.size}[$sample]")
            }
            if (restoredCount > 0) append(" restoredBuiltin=$restoredCount")
            append(" mono=$monoReady gecko=$geckoReady")
        }

        AutoDllSyncResult(
            cacheHit = false,
            stagedSystem32 = finalSys32List,
            stagedSyswow64 = finalWow64List,
            rejectedDlls = rejected,
            restoredBuiltinCount = restoredCount,
            mergedOverrides = mergedOverrides,
            manifestStampHash = stampHash,
            monoReady = monoReady,
            geckoReady = geckoReady,
            monoFileName = monoGecko.monoFileName,
            geckoFileName = monoGecko.geckoFileName,
            activeWrapperId = config.dxWrapper.id,
            logLine = logLine
        )
    }

    /**
     * Merges DXVK + VKD3D-Proton + D7VK/DDraw + staged support DLLs + existing env overrides +
     * user custom overrides into a single deterministic, conflict-free `WINEDLLOVERRIDES` string.
     *
     * Rules:
     * - Lowercase normalized keys in a `LinkedHashMap` (zero duplicates).
     * - When DXVK + VKD3D-Proton are both active, `dxgi=n,b` is declared once (coordinated).
     * - DDraw slots (`ddraw`, `d3dimm`) are preserved whenever D7VK/CNC-DDraw is active or staged.
     * - User custom overrides always take highest priority over auto-generated defaults.
     * - When WineD3D is selected, wrapper keys default to `b` (builtin) unless user explicitly overrides them.
     */
    fun buildMergedOverrides(
        wrapper: WineDxWrapperOption,
        stagedKeys: Set<String> = emptySet(),
        dxvkActive: Boolean = false,
        vkd3dActive: Boolean = false,
        ddrawActive: Boolean = false,
        userCustomOverrides: Map<String, String> = emptyMap(),
        existingEnvOverrides: String? = null,
        gstreamerMissing: Boolean = false,
        rejectedKeys: Set<String> = emptySet()
    ): String {
        val ordered = LinkedHashMap<String, String>()

        fun absorbRaw(raw: String?) {
            if (raw.isNullOrBlank()) return
            raw.split(';').forEach { segment ->
                val trimmed = segment.trim()
                if (trimmed.isEmpty()) return@forEach
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val mode = normalizeOverrideMode(trimmed.substring(eq + 1))
                    if (mode.isNotEmpty()) {
                        trimmed.substring(0, eq).split(',').forEach { dll ->
                            val key = WineDllCatalog.normalizeOverrideKey(dll)
                            if (key.isNotEmpty()) ordered[key] = mode
                        }
                    }
                }
            }
        }

        // 1. Existing environment overrides as base
        absorbRaw(existingEnvOverrides)

        // 2. Wrapper defaults
        val isWineD3d = wrapper == WineDxWrapperOption.WINED3D_OPENGL ||
            wrapper == WineDxWrapperOption.WINED3D_VULKAN
        if (isWineD3d) {
            WINED3D_ROLLBACK_KEYS.forEach { ordered[it] = "b" }
        } else {
            absorbRaw(wrapper.dllOverrides)
            if (dxvkActive) {
                listOf("d3d8", "d3d9", "d3d10core", "d3d11", "dxgi").forEach {
                    if (it in stagedKeys || ordered[it] == null) ordered[it] = "n,b"
                }
            }
            if (vkd3dActive) {
                ordered["d3d12"] = "n,b"
                ordered["d3d12core"] = "n,b"
                // Coordinate single DXGI slot between DXVK and VKD3D-Proton
                ordered["dxgi"] = "n,b"
            }
            if (ddrawActive) {
                if ("ddraw" in stagedKeys || wrapper == WineDxWrapperOption.CNC_DDRAW || wrapper == WineDxWrapperOption.DGVOODOO2_WRAPPER) {
                    ordered["ddraw"] = "n,b"
                }
                if ("d3dimm" in stagedKeys) {
                    ordered["d3dimm"] = "n,b"
                }
            }
        }

        // 3. Other actually staged support DLLs (d3dcompiler_47, VC++, FAudio/XAudio, OpenAL, NVAPI)
        stagedKeys.forEach { key ->
            if (isWineD3d && key in WINED3D_ROLLBACK_KEYS) return@forEach
            if (key == "d3d12" || key == "d3d12core") {
                if (!isWineD3d) ordered[key] = "n,b"
            } else if (!ordered.containsKey(key)) {
                ordered[key] = "n,b"
            }
        }

        // 4. Optional GStreamer disabled guard when native libs are absent
        if (gstreamerMissing) {
            absorbRaw(WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES)
        }

        // 4b. When DXVK or VKD3D-Proton is active, protect Wine's PE/Unix Vulkan bridge (winevulkan / vulkan-1)
        // from stale disabled overrides so DirectX -> Vulkan -> libvulkan.so.1 always connects cleanly.
        if (!isWineD3d && (dxvkActive || vkd3dActive)) {
            if (ordered["winevulkan"] == "d") ordered["winevulkan"] = "b"
            if (ordered["vulkan-1"] == "d") ordered["vulkan-1"] = "b"
        }

        // 4c. Drop overrides for unstaged or rejected NVAPI/NVOFAPI keys + any other rejected PE DLLs
        // on both cache=MISS and cache=HIT so Box64/Wine never tries to load missing/ARM64 nvapi*.dll.
        NVAPI_OVERRIDE_KEYS.forEach { nvKey ->
            if (nvKey !in stagedKeys) {
                ordered.remove(nvKey)
            }
        }
        rejectedKeys.forEach { badKey ->
            if (badKey !in stagedKeys) {
                ordered.remove(badKey)
                if (badKey == "nvapi64" || badKey == "nvapi") {
                    NVAPI_OVERRIDE_KEYS.forEach { if (it !in stagedKeys) ordered.remove(it) }
                }
                if (badKey == "nvofapi64") {
                    ordered.remove("nvofapi")
                }
            }
        }

        // 5. User custom overrides ALWAYS win
        userCustomOverrides.forEach { (rawKey, rawVal) ->
            val key = WineDllCatalog.normalizeOverrideKey(rawKey)
            val mode = normalizeOverrideMode(rawVal)
            if (key.isNotEmpty() && mode.isNotEmpty()) {
                ordered[key] = mode
            }
        }

        return ordered.entries.joinToString(";") { (k, v) -> "$k=$v" }
    }

    internal val NVAPI_OVERRIDE_KEYS: Set<String> = setOf("nvapi", "nvapi64", "nvofapi64", "nvofapi")

    /**
     * Ensures NVAPI/NVOFAPI entries are only considered validly staged when backed by an `x86_64` PE
     * (or `ARM64EC` PE on ARM64EC runtimes), never ARM64-only or unknown/invalid binaries.
     */
    internal fun isValidStagedOverrideEntry(entry: StagedDllInfo, isArm64EcRuntime: Boolean): Boolean {
        val key = WineDllCatalog.normalizeOverrideKey(entry.fileName)
        if (key !in NVAPI_OVERRIDE_KEYS) return true
        return entry.peArch == PeTargetArch.X64 || (isArm64EcRuntime && entry.peArch == PeTargetArch.ARM64EC)
    }

    fun stripUnstagedNvapiOverrides(
        rawOverrides: String?,
        stagedKeys: Set<String>,
        userCustomOverrides: Map<String, String> = emptyMap()
    ): String {
        if (rawOverrides.isNullOrBlank()) return ""
        val customLower = userCustomOverrides.keys
            .map { WineDllCatalog.normalizeOverrideKey(it) }
            .filter { it.isNotEmpty() }
            .toSet()
        return rawOverrides.split(';')
            .map { it.trim() }
            .mapNotNull { segment ->
                if (segment.isEmpty()) return@mapNotNull null
                val eq = segment.indexOf('=')
                if (eq <= 0) return@mapNotNull segment
                val modePart = segment.substring(eq + 1)
                val keptKeys = segment.substring(0, eq)
                    .split(',')
                    .map { it.trim() }
                    .filter { rawKey ->
                        if (rawKey.isEmpty()) return@filter false
                        val normKey = WineDllCatalog.normalizeOverrideKey(rawKey)
                        !(normKey in NVAPI_OVERRIDE_KEYS && normKey !in stagedKeys && normKey !in customLower)
                    }
                if (keptKeys.isEmpty()) null else "${keptKeys.joinToString(",")}=$modePart"
            }
            .joinToString(";")
    }

    private fun normalizeOverrideMode(raw: String): String {
        val tokens = raw.trim().lowercase(Locale.ROOT)
            .replace("native", "n")
            .replace("builtin", "b")
            .replace("disabled", "d")
            .split(',')
            .map { it.trim() }
            .filter { it in setOf("n", "b", "d") }
            .distinct()
        return tokens.joinToString(",")
    }

    /**
     * Isolates DXVK, VKD3D-Proton, and Mesa shader caches per GPU driver + DX wrapper tuple so
     * switching drivers/wrappers never feeds poisoned/incompatible cache files to the new stack.
     */
    fun ensureShaderCacheIsolation(
        prefixDir: File,
        gpuDriverKey: String,
        wrapperId: String
    ): ShaderCacheIsolationResult = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        val safeKey = "${gpuDriverKey.trim()}_${wrapperId.trim()}"
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]"), "_")
            .take(64)
            .ifBlank { "default" }

        val cachesBase = File(prefixDir, SHADER_CACHE_DIR_NAME).apply { mkdirs() }
        val stampFile = File(cachesBase, SHADER_CACHE_STAMP_FILE)
        var invalidated = false

        val prevKey = runCatching {
            if (stampFile.isFile) JSONObject(stampFile.readText(StandardCharsets.UTF_8)).optString("activeKey", "") else ""
        }.getOrDefault("")

        if (prevKey.isNotEmpty() && prevKey != safeKey) {
            invalidated = true
            // Remove legacy flat cache files at prefix root that could poison the new driver/wrapper
            prefixDir.listFiles()?.forEach { f ->
                if (f.isFile && !Files.isSymbolicLink(f.toPath()) &&
                    (f.name.endsWith(".dxvk-cache", ignoreCase = true) || f.name.endsWith(".foz", ignoreCase = true))
                ) {
                    runCatching { f.delete() }
                }
            }
        }

        val activeRoot = File(cachesBase, safeKey).apply { mkdirs() }
        val dxvkDir = File(activeRoot, "dxvk").apply { mkdirs() }
        val vkd3dDir = File(activeRoot, "vkd3d").apply { mkdirs() }
        val mesaDir = File(activeRoot, "mesa").apply { mkdirs() }

        val stampJson = JSONObject()
            .put("activeKey", safeKey)
            .put("gpuDriverKey", gpuDriverKey)
            .put("wrapperId", wrapperId)
            .put("updatedAtMs", System.currentTimeMillis())
        ContainerLockManager.atomicWriteText(stampFile, stampJson.toString(2))

        ShaderCacheIsolationResult(
            cacheKey = safeKey,
            cacheRootDir = activeRoot,
            dxvkCacheDir = dxvkDir,
            vkd3dCacheDir = vkd3dDir,
            mesaCacheDir = mesaDir,
            invalidatedPrevious = invalidated
        )
    }

    fun applyShaderCacheEnvironment(env: MutableMap<String, String>, isolation: ShaderCacheIsolationResult) {
        env["DXVK_STATE_CACHE_PATH"] = isolation.dxvkCacheDir.absolutePath
        env["VKD3D_SHADER_CACHE_PATH"] = isolation.vkd3dCacheDir.absolutePath
        env["MESA_SHADER_CACHE_DIR"] = isolation.mesaCacheDir.absolutePath
        env["MESA_DISK_CACHE_SINGLE_FILE"] = "1"
    }

    /**
     * Reads live readiness status for the "Loaded DLLs & Runtime Readiness" UI panel.
     */
    fun inspectPrefixDllStatus(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        isArm64EcRuntime: Boolean = false
    ): LoadedDllsReadinessReport {
        val manifest = readManifest(File(prefixDir, MANIFEST_FILE_NAME))
        val categories = LinkedHashMap<DllPackCategory, MutableList<String>>()
        KNOWN_PACK_SOURCES.forEach { spec ->
            val dir = File(filesDir, spec.dirName)
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                val hasFiles = dir.walkTopDown()
                    .onEnter { !Files.isSymbolicLink(it.toPath()) }
                    .any { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
                if (hasFiles) {
                    categories.getOrPut(spec.category) { mutableListOf() }.add(spec.displayLabel)
                }
            }
        }
        val monoFile = WineMonoGeckoProvisioner.findMonoMsi(filesDir)
        val geckoFile = WineMonoGeckoProvisioner.findGeckoMsi(filesDir)
        val monoReady = monoFile != null || WineMonoGeckoProvisioner.isMonoInstalled(filesDir, prefixDir)
        val geckoReady = geckoFile != null || WineMonoGeckoProvisioner.isGeckoInstalled(filesDir, prefixDir)
        if (monoReady || geckoReady) {
            val labels = buildList {
                if (monoReady) add("Wine Mono")
                if (geckoReady) add("Wine Gecko")
            }
            categories[DllPackCategory.RUNTIME_MSI] = labels.toMutableList()
        }

        val activePacks = resolveActivePacksForWrapper(filesDir, config.dxWrapper)
        val stagedKeys = (manifest?.system32.orEmpty() + manifest?.syswow64.orEmpty())
            .map { WineDllCatalog.normalizeOverrideKey(it.fileName) }
            .filter { it.isNotEmpty() }
            .toSet()
        val overrides = manifest?.mergedOverrides ?: buildMergedOverrides(
            wrapper = config.dxWrapper,
            stagedKeys = stagedKeys,
            dxvkActive = activePacks.any { it.category == DllPackCategory.DXVK },
            vkd3dActive = activePacks.any { it.category == DllPackCategory.VKD3D_PROTON },
            ddrawActive = activePacks.any { it.category == DllPackCategory.DDRAW_D7VK },
            userCustomOverrides = config.customDllOverrides
        )

        val cacheKey = runCatching {
            val f = File(File(prefixDir, SHADER_CACHE_DIR_NAME), SHADER_CACHE_STAMP_FILE)
            if (f.isFile) JSONObject(f.readText(StandardCharsets.UTF_8)).optString("activeKey", "default") else "not_initialized"
        }.getOrDefault("not_initialized")

        return LoadedDllsReadinessReport(
            system32Active = manifest?.system32.orEmpty(),
            syswow64Active = manifest?.syswow64.orEmpty(),
            rejectedDlls = manifest?.rejected.orEmpty(),
            monoReady = monoReady,
            geckoReady = geckoReady,
            monoFileName = monoFile?.name,
            geckoFileName = geckoFile?.name,
            mergedOverrides = overrides,
            manifestStampShort = manifest?.stampHash?.take(10) ?: "unstaged",
            activeWrapperLabel = config.dxWrapper.label,
            installedPackCategories = categories,
            shaderCacheKey = cacheKey
        )
    }

    private fun rollbackDxWrapperDlls(
        targetDir: File,
        backupSubdir: File,
        previouslyStaged: Map<String, StagedDllInfo>
    ): Int {
        var count = 0
        previouslyStaged.values.forEach { entry ->
            if (!entry.isDxWrapper) return@forEach
            val key = WineDllCatalog.normalizeOverrideKey(entry.fileName)
            if (key !in WINED3D_ROLLBACK_KEYS && key !in WRAPPER_OVERRIDE_KEYS) return@forEach
            val dest = File(targetDir, entry.fileName)
            val backup = File(backupSubdir, entry.fileName)
            if (backup.isFile) {
                if (ContainerLockManager.atomicCopy(backup, dest)) {
                    count++
                }
            } else if (dest.exists() || Files.isSymbolicLink(dest.toPath())) {
                ContainerLockManager.unlinkBeforeWrite(dest)
                if (runCatching { dest.delete() }.getOrDefault(false)) {
                    count++
                }
            }
        }
        return count
    }

    private fun canonicalizeOverridesString(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val map = sortedMapOf<String, String>()
        raw.split(';').forEach { segment ->
            val trimmed = segment.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val mode = normalizeOverrideMode(trimmed.substring(eq + 1))
                if (mode.isNotEmpty()) {
                    trimmed.substring(0, eq).split(',').forEach { dll ->
                        val key = WineDllCatalog.normalizeOverrideKey(dll)
                        if (key.isNotEmpty()) map[key] = mode
                    }
                }
            }
        }
        return map.entries.joinToString(";") { (k, v) -> "$k=$v" }
    }

    private fun computeManifestStamp(
        filesDir: File,
        wrapper: WineDxWrapperOption,
        isArm64EcRuntime: Boolean,
        activePacks: List<PackSourceSpec>,
        customOverrides: Map<String, String>,
        existingEnvOverrides: String?,
        gstreamerMissing: Boolean
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun feed(s: String) {
            md.update(s.toByteArray(StandardCharsets.UTF_8))
            md.update('\n'.code.toByte())
        }
        feed("v=2")
        feed("wrapper=${wrapper.id}")
        feed("arm64ec=$isArm64EcRuntime")
        feed("gstMissing=$gstreamerMissing")
        feed("env=${canonicalizeOverridesString(existingEnvOverrides)}")
        customOverrides.toSortedMap().forEach { (k, v) -> feed("ovr:$k=$v") }
        activePacks.forEach { pack ->
            val dir = File(filesDir, pack.dirName)
            feed("pack:${pack.dirName}")
            if (dir.isDirectory && !Files.isSymbolicLink(dir.toPath())) {
                dir.walkTopDown()
                    .onEnter { !Files.isSymbolicLink(it.toPath()) }
                    .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
                    .sortedBy { it.absolutePath }
                    .forEach { f ->
                        feed("dll:${f.relativeTo(dir).path}|${f.length()}|${f.lastModified() / 1000L}")
                    }
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyManifestFilesPresent(
        sys32: File,
        syswow64: File,
        manifest: StoredManifest
    ): Boolean {
        if (manifest.system32.any { info ->
                val f = File(sys32, info.fileName)
                !f.isFile || f.length() != info.sizeBytes
            }
        ) return false
        if (manifest.syswow64.any { info ->
                val f = File(syswow64, info.fileName)
                !f.isFile || f.length() != info.sizeBytes
            }
        ) return false
        return true
    }

    private data class StoredManifest(
        val stampHash: String,
        val activeWrapperId: String,
        val system32: List<StagedDllInfo>,
        val syswow64: List<StagedDllInfo>,
        val rejected: List<RejectedDllEntry>,
        val mergedOverrides: String,
        val updatedAtMs: Long,
        val diskStamp: String = ""
    )

    private fun writeManifest(manifestFile: File, manifest: StoredManifest) {
        fun encodeList(list: List<StagedDllInfo>): JSONArray = JSONArray().apply {
            list.forEach { item ->
                put(
                    JSONObject()
                        .put("fileName", item.fileName)
                        .put("targetFolder", item.targetFolder)
                        .put("sourcePack", item.sourcePack)
                        .put("category", item.category.name)
                        .put("peArch", item.peArch.name)
                        .put("sizeBytes", item.sizeBytes)
                        .put("hadOriginalBackup", item.hadOriginalBackup)
                        .put("isDxWrapper", item.isDxWrapper)
                )
            }
        }
        val rejArr = JSONArray().apply {
            manifest.rejected.forEach { r ->
                put(
                    JSONObject()
                        .put("fileName", r.fileName)
                        .put("sourcePack", r.sourcePack)
                        .put("reason", r.reason)
                )
            }
        }
        val root = JSONObject()
            .put("stampHash", manifest.stampHash)
            .put("diskStamp", manifest.diskStamp)
            .put("activeWrapperId", manifest.activeWrapperId)
            .put("system32", encodeList(manifest.system32))
            .put("syswow64", encodeList(manifest.syswow64))
            .put("rejected", rejArr)
            .put("mergedOverrides", manifest.mergedOverrides)
            .put("updatedAtMs", manifest.updatedAtMs)
        ContainerLockManager.atomicWriteText(manifestFile, root.toString(2))
    }

    private fun readManifest(manifestFile: File): StoredManifest? {
        if (!manifestFile.isFile || manifestFile.length() == 0L) return null
        return runCatching {
            val root = JSONObject(manifestFile.readText(StandardCharsets.UTF_8))
            fun decodeList(arr: JSONArray?): List<StagedDllInfo> {
                if (arr == null) return emptyList()
                val out = mutableListOf<StagedDllInfo>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = runCatching { DllPackCategory.valueOf(o.optString("category")) }.getOrDefault(DllPackCategory.DXVK)
                    val arch = runCatching { PeTargetArch.valueOf(o.optString("peArch")) }.getOrDefault(PeTargetArch.INVALID)
                    val name = o.optString("fileName")
                    if (name.isBlank()) continue
                    out.add(
                        StagedDllInfo(
                            fileName = name,
                            targetFolder = o.optString("targetFolder", "system32"),
                            sourcePack = o.optString("sourcePack", "Unknown"),
                            category = cat,
                            peArch = arch,
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            hadOriginalBackup = o.optBoolean("hadOriginalBackup", false),
                            isDxWrapper = o.optBoolean("isDxWrapper", true)
                        )
                    )
                }
                return out
            }
            val rejArr = root.optJSONArray("rejected")
            val rejList = mutableListOf<RejectedDllEntry>()
            if (rejArr != null) {
                for (i in 0 until rejArr.length()) {
                    val o = rejArr.optJSONObject(i) ?: continue
                    val name = o.optString("fileName")
                    if (name.isBlank()) continue
                    rejList.add(
                        RejectedDllEntry(
                            fileName = name,
                            sourcePack = o.optString("sourcePack", "Unknown"),
                            reason = o.optString("reason", "Rejected")
                        )
                    )
                }
            }
            StoredManifest(
                stampHash = root.optString("stampHash", ""),
                activeWrapperId = root.optString("activeWrapperId", ""),
                system32 = decodeList(root.optJSONArray("system32")),
                syswow64 = decodeList(root.optJSONArray("syswow64")),
                rejected = rejList,
                mergedOverrides = root.optString("mergedOverrides", ""),
                updatedAtMs = root.optLong("updatedAtMs", 0L),
                diskStamp = root.optString("diskStamp", "")
            )
        }.getOrNull()
    }
}
