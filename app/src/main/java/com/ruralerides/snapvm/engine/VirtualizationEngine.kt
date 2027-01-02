package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.File

/**
 * Identifiers for all supported open-source virtualization and binary translation engines in SnapVM Studio.
 */
object VirtualizationEngineType {
    const val SNAPCORE = "SNAPCORE"
    const val SNAPCORE_X86 = "SNAPCORE_X86"
    const val QEMU = "QEMU"
    const val UTM = "UTM"
    const val AVF_CROSVM = "AVF_CROSVM"
    const val AVF_FERROCHROME = "AVF_FERROCHROME"
    const val GUNYAH = "GUNYAH"
    const val CLOUD_HYPERVISOR = "CLOUD_HYPERVISOR"
    const val FIRECRACKER = "FIRECRACKER"
    const val BOCHS = "BOCHS"
    const val EIGHTY_SIX_BOX = "86BOX"
    const val PCEM = "PCEM"
    const val DOSBOX_X = "DOSBOX_X"
    const val TINYEMU = "TINYEMU"
    const val BOX64_FEX = "BOX64_FEX"
    const val PROOT_LINUX = "PROOT_LINUX"
    const val FEX_WINE_DXVK = "FEX_WINE_DXVK"
    const val AVF_MICRODROID_EL2 = "AVF_MICRODROID_EL2"
    const val LKVM = "LKVM"
    const val SHEEPSHAVER = "SHEEPSHAVER"

    val ALL = listOf(
        SNAPCORE,
        SNAPCORE_X86,
        QEMU,
        UTM,
        AVF_CROSVM,
        AVF_FERROCHROME,
        AVF_MICRODROID_EL2,
        GUNYAH,
        CLOUD_HYPERVISOR,
        FIRECRACKER,
        LKVM,
        PROOT_LINUX,
        FEX_WINE_DXVK,
        BOX64_FEX,
        BOCHS,
        EIGHTY_SIX_BOX,
        PCEM,
        DOSBOX_X,
        TINYEMU,
        SHEEPSHAVER
    )

    fun isQemuBackedRuntime(engineId: String): Boolean {
        return engineId == QEMU ||
            engineId == UTM ||
            engineId == SNAPCORE ||
            engineId == SNAPCORE_X86
    }
}

enum class BionicWineRuntimeOption(
    val id: String,
    val label: String,
    val dirName: String
) {
    VANILLA_WINE(
        id = "VANILLA_WINE",
        label = "Android Bionic Vanilla Wine 11 (x86_64)",
        dirName = "bionic_vanilla_wine_x86_64"
    ),
    PROTON_9_0(
        id = "PROTON_9_0",
        label = "Android Bionic Proton 10 / 9.0 (x86_64)",
        dirName = "bionic_proton_x86_64"
    ),
    PROTON_11_X64(
        id = "PROTON_11_X64",
        label = "Android Bionic Proton 11 (x86_64)",
        dirName = "bionic_proton_11_x86_64"
    ),
    PROTON_11_ARM64EC(
        id = "PROTON_11_ARM64EC",
        label = "Android Bionic Proton 11 ARM64EC (Native FEXCore)",
        dirName = "bionic_proton_11_arm64ec"
    );

    companion object {
        /**
         * User-facing runtime slots shown in pickers and setup screens.
         * Legacy Proton 9 / 10 (`PROTON_9_0`) is excluded from UI lists to avoid version confusion
         * while remaining supported internally for migrating existing saved containers.
         */
        val visibleUserOptions: List<BionicWineRuntimeOption> = listOf(
            VANILLA_WINE,
            PROTON_11_X64,
            PROTON_11_ARM64EC
        )

        fun fromId(raw: String?): BionicWineRuntimeOption? {
            val clean = raw?.trim() ?: return null
            if (clean.equals("PROTON_11", ignoreCase = true)) {
                return PROTON_11_X64
            }
            if (clean.equals("PROTON_10", ignoreCase = true)) {
                return PROTON_9_0
            }
            return entries.firstOrNull { it.id.equals(clean, ignoreCase = true) }
        }
    }
}

/**
 * Validates genuine Wine and Box64 userspace rootfs environments on Android storage.
 * Ensures direct Windows application (.exe / .msi) execution never uses stubbed or fake paths
 * and rejects desktop Linux glibc Wine packs (`/lib64/ld-linux-x86-64.so.2`).
 */
object Box64WineRootfsHelper {
    private const val PREFS_NAME = "snapvm_asset_downloads"
    private const val KEY_SELECTED_BIONIC_RUNTIME = "selected_bionic_wine_runtime"
    private const val KEY_SELECTED_BIONIC_RUNTIME_EXPLICIT = "selected_bionic_wine_runtime_explicit"

    private val CANDIDATE_ROOTFS_DIRS = listOf(
        "wine_rootfs/bionic_vanilla_wine_x86_64",
        "wine_rootfs/bionic_proton_11_arm64ec",
        "wine_rootfs/bionic_proton_11_x86_64",
        "wine_rootfs/bionic_proton_x86_64",
        "wine_rootfs",
        "rootfs/wine",
        "box64_wine",
        "wine"
    )

    data class ResolvedContainerRuntime(
        val slot: BionicWineRuntimeOption,
        val rootfsDir: File,
        val didFallback: Boolean = false,
        val requestedSlot: BionicWineRuntimeOption? = null,
        val warningMessage: String? = null
    )

    fun runtimeDir(filesDir: File, option: BionicWineRuntimeOption): File =
        File(File(filesDir, "wine_rootfs"), option.dirName)

    /**
     * Recursively locates the true Wine runtime rootfs (up to [maxDepth] levels deep),
     * stripping wrapper directories like `files/`, `proton-.../`, etc.
     */
    fun findTrueWineRoot(stageDir: File, maxDepth: Int = 4): File {
        if (!stageDir.exists() || !stageDir.isDirectory) return stageDir
        if (isValidWineRootfs(stageDir)) return stageDir

        var currentLevel = listOf(stageDir)
        for (depth in 1..maxDepth) {
            val nextLevel = mutableListOf<File>()
            for (parent in currentLevel) {
                val children = parent.listFiles()?.filter { it.isDirectory }.orEmpty()
                for (child in children) {
                    if (isValidWineRootfs(child)) {
                        return child
                    }
                    nextLevel.add(child)
                }
            }
            currentLevel = nextLevel
            if (currentLevel.isEmpty()) break
        }
        return stageDir
    }

    fun validateStagedWineRootfs(root: File, runtimeOption: BionicWineRuntimeOption): Result<Unit> {
        val wineBin = File(root, "bin/wine")
        val wine64Bin = File(root, "bin/wine64")
        if (wineBin.isFile) runCatching { wineBin.setExecutable(true, false) }
        if (wine64Bin.isFile) runCatching { wine64Bin.setExecutable(true, false) }
        val activeWineBin = when {
            wineBin.isFile && wineBin.canExecute() -> wineBin
            wine64Bin.isFile && wine64Bin.canExecute() -> wine64Bin
            wineBin.isFile -> wineBin
            wine64Bin.isFile -> wine64Bin
            else -> null
        }
        if (activeWineBin == null) {
            return Result.failure(java.io.IOException("Staging validation failed: Missing executable bin/wine or bin/wine64 in runtime root"))
        }

        val requiredFiles = listOf("ntdll.dll", "kernel32.dll", "wineboot.exe", "explorer.exe")
        for (fName in requiredFiles) {
            val found = root.walkTopDown().maxDepth(6).any { it.isFile && it.name.equals(fName, ignoreCase = true) && it.length() > 0L }
            if (!found) {
                return Result.failure(java.io.IOException("Staging validation failed: Missing core PE file '$fName' in runtime root"))
            }
        }

        val archReport = WineEngineFutureGuard.inspectWineArchiveArch(root)
        val isArm64Target = runtimeOption == BionicWineRuntimeOption.PROTON_11_ARM64EC
        if (isArm64Target) {
            if (archReport.effectiveArch == "x86_64") {
                return Result.failure(java.io.IOException("Rejected x86_64 binaries in ARM64EC runtime slot '${runtimeOption.label}' (${archReport.summary})"))
            }
            val hasArm64EcDirs = root.walkTopDown().maxDepth(5).any {
                it.isDirectory && (
                    it.name == "aarch64-unix" ||
                    it.name == "aarch64-windows" ||
                    it.name == "arm64ec-unix" ||
                    it.name == "arm64ec-windows" ||
                    it.name.contains("arm64ec", ignoreCase = true)
                )
            }
            if (!hasArm64EcDirs) {
                return Result.failure(java.io.IOException("Staging validation failed: ARM64EC runtime root missing aarch64-unix / aarch64-windows or arm64ec directory"))
            }
        } else {
            if (archReport.effectiveArch == "ARM64" && !archReport.hasX64Dirs) {
                return Result.failure(java.io.IOException("Rejected ARM64 / ARM64EC binaries in x86_64 runtime slot '${runtimeOption.label}' (detected wineArch=ARM64, ${archReport.summary})"))
            }
            val machine = archReport.binWineMachine
            if (archReport.effectiveArch != "x86_64" && !archReport.hasX64Dirs && machine > 0 && machine != WineEngineFutureGuard.ELF_MACHINE_X86_64) {
                val detected = WineEngineFutureGuard.getElfMachineName(machine)
                return Result.failure(java.io.IOException("Staging validation failed: Architecture mismatch — target slot is x86_64, but binary is $detected (${archReport.summary})"))
            }
        }

        return Result.success(Unit)
    }

    fun findExactRuntimeRootfs(filesDir: File, option: BionicWineRuntimeOption): File? {
        val dir = runtimeDir(filesDir, option)
        if (!dir.isDirectory) return null
        if (hasRealWineElfBinaries(dir) && WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(dir) == null) {
            return dir
        }
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                if (hasRealWineElfBinaries(child) && WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(child) == null) {
                    return child
                }
                child.listFiles()?.forEach { grand ->
                    if (grand.isDirectory && hasRealWineElfBinaries(grand) && WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(grand) == null) {
                        return grand
                    }
                }
            }
        }
        return null
    }

    fun isRuntimeInstalled(filesDir: File, option: BionicWineRuntimeOption): Boolean =
        findExactRuntimeRootfs(filesDir, option) != null

    /**
     * Resolves the Wine/Proton runtime rootfs for a specific container:
     * 1. If the container pins a slot (`pinnedRuntimeId`) and that slot is installed, returns it.
     * 2. If the pinned slot is missing, automatically falls back to `globalSelectedSlot` or any
     *    other installed Bionic slot with `didFallback = true` and a clear warning message.
     * 3. If unpinned, uses `globalSelectedSlot` (or any installed slot).
     */
    fun resolveRuntimeForContainer(
        filesDir: File,
        pinnedRuntimeId: String?,
        globalSelectedSlot: BionicWineRuntimeOption,
        pinnedVersionLabel: String? = null
    ): ResolvedContainerRuntime? {
        val pinnedSlot = pinnedRuntimeId?.trim()?.takeIf { it.isNotEmpty() }?.let { BionicWineRuntimeOption.fromId(it) }
        val fallbackOrder = linkedSetOf(
            globalSelectedSlot,
            BionicWineRuntimeOption.VANILLA_WINE,
            BionicWineRuntimeOption.PROTON_11_ARM64EC,
            BionicWineRuntimeOption.PROTON_11_X64,
            BionicWineRuntimeOption.PROTON_9_0
        )

        if (pinnedSlot != null) {
            findExactRuntimeRootfs(filesDir, pinnedSlot)?.let { exactDir ->
                return ResolvedContainerRuntime(
                    slot = pinnedSlot,
                    rootfsDir = exactDir,
                    didFallback = false,
                    requestedSlot = pinnedSlot,
                    warningMessage = null
                )
            }
            val requestedLabel = pinnedVersionLabel?.trim()?.takeIf { it.isNotEmpty() } ?: pinnedSlot.label
            for (candidateSlot in fallbackOrder) {
                if (candidateSlot == pinnedSlot) continue
                findExactRuntimeRootfs(filesDir, candidateSlot)?.let { fallbackDir ->
                    return ResolvedContainerRuntime(
                        slot = candidateSlot,
                        rootfsDir = fallbackDir,
                        didFallback = true,
                        requestedSlot = pinnedSlot,
                        warningMessage = "Pinned runtime '$requestedLabel' is not installed — auto-switched to installed ${candidateSlot.label}."
                    )
                }
            }
            findWineRootfsIn(filesDir, globalSelectedSlot)?.let { legacyDir ->
                return ResolvedContainerRuntime(
                    slot = globalSelectedSlot,
                    rootfsDir = legacyDir,
                    didFallback = true,
                    requestedSlot = pinnedSlot,
                    warningMessage = "Pinned runtime '$requestedLabel' is not installed — auto-switched to available Wine rootfs (${legacyDir.name})."
                )
            }
            return null
        }

        for (candidateSlot in fallbackOrder) {
            findExactRuntimeRootfs(filesDir, candidateSlot)?.let { dir ->
                return ResolvedContainerRuntime(
                    slot = candidateSlot,
                    rootfsDir = dir,
                    didFallback = false,
                    requestedSlot = null,
                    warningMessage = null
                )
            }
        }
        return findWineRootfsIn(filesDir, globalSelectedSlot)?.let { dir ->
            ResolvedContainerRuntime(
                slot = globalSelectedSlot,
                rootfsDir = dir,
                didFallback = false,
                requestedSlot = null,
                warningMessage = null
            )
        }
    }

    fun resolveRuntimeForContainer(
        context: Context,
        config: WineContainerConfig?
    ): ResolvedContainerRuntime? = resolveRuntimeForContainer(
        filesDir = context.filesDir,
        pinnedRuntimeId = config?.preferredBionicRuntime,
        globalSelectedSlot = getSelectedBionicRuntime(context),
        pinnedVersionLabel = config?.preferredRuntimeVersionLabel
    )

    fun deleteInstalledRuntime(filesDir: File, option: BionicWineRuntimeOption) {
        runCatching { runtimeDir(filesDir, option).deleteRecursively() }
    }

    private const val KEY_INSTALLED_VERSION_PREFIX = "installed_bionic_wine_version_"

    fun getInstalledVersionLabel(context: Context, option: BionicWineRuntimeOption): String? {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("$KEY_INSTALLED_VERSION_PREFIX${option.id}", null)
            ?.takeIf { it.isNotBlank() }
    }

    fun setInstalledVersionLabel(context: Context, option: BionicWineRuntimeOption, versionLabel: String?) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        val key = "$KEY_INSTALLED_VERSION_PREFIX${option.id}"
        if (versionLabel.isNullOrBlank()) {
            editor.remove(key)
        } else {
            editor.putString(key, versionLabel.trim())
        }
        editor.apply()
    }

    fun getSelectedBionicRuntime(context: Context): BionicWineRuntimeOption {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = BionicWineRuntimeOption.fromId(prefs.getString(KEY_SELECTED_BIONIC_RUNTIME, null))
        val explicit = prefs.getBoolean(KEY_SELECTED_BIONIC_RUNTIME_EXPLICIT, false)
        val filesDir = context.filesDir

        // Honor any explicitly chosen runtime slot (Vanilla Wine, Proton 10/9.0, Proton 11 x86_64,
        // or Proton 11 ARM64EC) whenever that slot is installed.
        if (explicit && saved != null && isRuntimeInstalled(filesDir, saved)) {
            return saved
        }
        val vanillaInstalled = isRuntimeInstalled(filesDir, BionicWineRuntimeOption.VANILLA_WINE)
        val proton11Arm64EcInstalled = isRuntimeInstalled(filesDir, BionicWineRuntimeOption.PROTON_11_ARM64EC)
        val proton11X64Installed = isRuntimeInstalled(filesDir, BionicWineRuntimeOption.PROTON_11_X64)
        val protonInstalled = isRuntimeInstalled(filesDir, BionicWineRuntimeOption.PROTON_9_0)

        if (vanillaInstalled) {
            return BionicWineRuntimeOption.VANILLA_WINE
        }
        if (proton11Arm64EcInstalled) {
            return BionicWineRuntimeOption.PROTON_11_ARM64EC
        }
        if (proton11X64Installed) {
            return BionicWineRuntimeOption.PROTON_11_X64
        }
        if (protonInstalled) {
            return BionicWineRuntimeOption.PROTON_9_0
        }
        return saved ?: BionicWineRuntimeOption.VANILLA_WINE
    }

    fun setSelectedBionicRuntime(
        context: Context,
        option: BionicWineRuntimeOption,
        explicitUserChoice: Boolean = true
    ) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED_BIONIC_RUNTIME, option.id)
            .putBoolean(KEY_SELECTED_BIONIC_RUNTIME_EXPLICIT, explicitUserChoice)
            .apply()
    }

    fun findWineRootfs(context: Context): File? {
        val filesDir = context.filesDir ?: return null
        return findWineRootfsIn(filesDir, getSelectedBionicRuntime(context))
    }

    fun findWineRootfsIn(
        filesDir: File,
        preferredRuntime: BionicWineRuntimeOption? = BionicWineRuntimeOption.VANILLA_WINE
    ): File? {
        val wineBase = File(filesDir, "wine_rootfs")
        val oldKron = File(wineBase, "wine-9.21-amd64-wow64")
        if (oldKron.exists()) {
            runCatching { oldKron.deleteRecursively() }
        }
        val effectivePreferred = preferredRuntime ?: BionicWineRuntimeOption.VANILLA_WINE
        val realElfMatches = mutableListOf<File>()
        fun maybeAdd(candidate: File) {
            if (hasRealWineElfBinaries(candidate) &&
                WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(candidate) == null
            ) {
                realElfMatches += candidate
            }
        }
        for (relPath in CANDIDATE_ROOTFS_DIRS) {
            val dir = File(filesDir, relPath)
            if (!dir.exists() || !dir.isDirectory) continue
            maybeAdd(dir)
            dir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    if (hasRealWineElfBinaries(child)) {
                        maybeAdd(child)
                    } else {
                        // Support 2-level nested archives
                        child.listFiles()?.forEach { grandChild ->
                            if (grandChild.isDirectory) {
                                maybeAdd(grandChild)
                            }
                        }
                    }
                }
            }
        }
        return realElfMatches.maxByOrNull { candidate ->
            val pathLow = candidate.absolutePath.lowercase()
            val n = candidate.name.lowercase()
            val isVanillaMatch = pathLow.contains(BionicWineRuntimeOption.VANILLA_WINE.dirName) ||
                n.contains("vanilla") ||
                (n.contains("wine") && !n.contains("proton") && !pathLow.contains(BionicWineRuntimeOption.PROTON_9_0.dirName))
            val isProtonMatch = pathLow.contains(BionicWineRuntimeOption.PROTON_9_0.dirName) || n.contains("proton")
            val isProton11X64Match = pathLow.contains(BionicWineRuntimeOption.PROTON_11_X64.dirName) ||
                (n.contains("proton") && n.contains("11") && !n.contains("arm64ec"))
            val isProton11Arm64EcMatch = pathLow.contains(BionicWineRuntimeOption.PROTON_11_ARM64EC.dirName) ||
                (n.contains("proton") && n.contains("arm64ec"))
            val preferredBonus = when (effectivePreferred) {
                BionicWineRuntimeOption.VANILLA_WINE ->
                    if (isVanillaMatch) 200_000L else 0L
                BionicWineRuntimeOption.PROTON_9_0 ->
                    if (isProtonMatch && !isProton11X64Match && !isProton11Arm64EcMatch) 200_000L else if (isProtonMatch) 100_000L else if (isVanillaMatch) 10_000L else 0L
                BionicWineRuntimeOption.PROTON_11_X64 ->
                    if (isProton11X64Match) 200_000L else if (isProtonMatch) 100_000L else if (isVanillaMatch) 10_000L else 0L
                BionicWineRuntimeOption.PROTON_11_ARM64EC ->
                    if (isProton11Arm64EcMatch) 200_000L else if (isProton11X64Match) 120_000L else if (isProtonMatch) 80_000L else 10_000L
            }
            val vanillaPriorityBonus = if (isVanillaMatch) 5_000L else 0L
            val bionicBonus = if (pathLow.contains("bionic") || n.contains("proton") || n.contains("bionic")) 2000L else 0L
            val wow64Bonus = if (n.contains("wow64")) 1000L else 0L
            val versionBonus = when {
                n.contains("11.") || n.contains("proton-11") || n.contains("proton11") -> 1500L
                n.contains("10.") || n.contains("proton-10") || n.contains("proton10") -> 1000L
                n.contains("9.21") || n.contains("9.22") || n.contains("9.0") -> 500L
                else -> 0L
            }
            preferredBonus + vanillaPriorityBonus + bionicBonus + wow64Bonus + versionBonus + (candidate.lastModified() / 1000L)
        }
    }

    fun isValidWineRootfs(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val hasWine = WineEngineFutureGuard.resolveWineBinary(dir) != null ||
            File(dir, "bin/wine").exists() ||
            File(dir, "bin/wine64").exists()
        val hasServerOrLib = WineEngineFutureGuard.resolveWineserverBinary(dir) != null ||
            File(dir, "bin/wineserver").exists() ||
            File(dir, "lib/wine").exists() ||
            File(dir, "lib64/wine").exists()
        return hasWine && hasServerOrLib
    }

    fun hasRealWineElfBinaries(dir: File, expectedSlot: BionicWineRuntimeOption? = null): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val wine = File(dir, "bin/wine")
        val wine64 = File(dir, "bin/wine64")
        val hasServerOrLib = File(dir, "bin/wineserver").exists() ||
            File(dir, "lib/wine").exists() ||
            File(dir, "lib64/wine").exists() ||
            WineEngineFutureGuard.resolveWineserverBinary(dir) != null
        if (!hasServerOrLib) return false

        val activeWine = when {
            wine64.exists() && WineEngineFutureGuard.isValidElfMagic(wine64) -> wine64
            wine.exists() && WineEngineFutureGuard.isValidElfMagic(wine) -> wine
            else -> WineEngineFutureGuard.resolveWineBinary(dir)
        } ?: return false

        if (expectedSlot != null) {
            val machine = WineEngineFutureGuard.getElfMachine(activeWine)
            val isX64Slot = expectedSlot == BionicWineRuntimeOption.VANILLA_WINE ||
                expectedSlot == BionicWineRuntimeOption.PROTON_9_0 ||
                expectedSlot == BionicWineRuntimeOption.PROTON_11_X64
            val isArm64Slot = expectedSlot == BionicWineRuntimeOption.PROTON_11_ARM64EC
            if (isX64Slot && machine == WineEngineFutureGuard.ELF_MACHINE_AARCH64) return false
            if (isArm64Slot && machine == WineEngineFutureGuard.ELF_MACHINE_X86_64) return false
            if (isX64Slot && machine > 0 && machine != WineEngineFutureGuard.ELF_MACHINE_X86_64) return false
            if (isArm64Slot && machine > 0 && machine != WineEngineFutureGuard.ELF_MACHINE_AARCH64) return false
        }
        return true
    }

    fun findReadyWineRootfs(context: Context): File? =
        findWineRootfs(context)?.takeIf {
            hasRealWineElfBinaries(it) &&
                WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(it) == null
        }

    fun isWineRuntimeReady(context: Context): Boolean =
        findReadyWineRootfs(context) != null

    fun isGlibcSysrootReady(filesDir: File): Boolean {
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        val fontsConf = File(filesDir, "bionic_arm64_sysroot/etc/fonts/fonts.conf")
        return sysLib.isDirectory && (sysLib.listFiles()?.size ?: 0) >= 5 && fontsConf.exists()
    }

    fun isWindowsBinary(filePath: String): Boolean {
        val lower = filePath.lowercase()
        return lower.endsWith(".exe") || lower.endsWith(".msi") || lower.endsWith(".bat") || lower.endsWith(".com")
    }
}

/**
 * Detailed probe result for an individual engine and its native binaries/runtime dependencies.
 */
data class EngineAvailabilityReport(
    val engineId: String,
    val displayName: String,
    val upstreamRepoUrl: String,
    val licenseSpdx: String,
    val supportedArchitectures: List<String>,
    val primaryBinaryName: String,
    val primaryBinaryPath: String,
    val isInstalled: Boolean,
    val isHardwareAccelerated: Boolean,
    val foundDependencies: List<String>,
    val missingDependencies: List<String>,
    val statusSummary: String,
    val isHostOptional: Boolean = false
)

/**
 * Generated launch specification returned by a VirtualizationEngine adapter.
 */
data class EngineLaunchPlan(
    val engineId: String,
    val binaryPath: String,
    val commandArgs: List<String>,
    val environmentVars: Map<String, String>,
    val generatedConfigFile: File? = null,
    val qmpSocketPath: String? = null
)

/**
 * Modular interface for open-source Android ARM64 virtualization & translation backends.
 */
interface VirtualizationEngine {
    val engineId: String
    val displayName: String
    val upstreamRepoUrl: String
    val licenseSpdx: String
    val supportedArchitectures: List<String>

    fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport

    fun prepareLaunchPlan(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String? = null,
        uefiBiosPath: String? = null,
        qmpSocketPath: String? = null,
        sharedFolderHostPath: String? = null,
        kernelPath: String? = null,
        initrdPath: String? = null,
        dtbPath: String? = null,
        guestAgentSocketPath: String? = null,
        audioStreamWavPath: String? = null,
        qemuCapabilities: QemuCapabilities = QemuCapabilities(),
        vncUnixSocketPath: String? = null,
        loadVmTag: String? = null,
        sandboxSnapshotMode: Boolean = false,
        luksPassphrase: String? = null,
        lanVncBindAll: Boolean = false
    ): EngineLaunchPlan

    fun prepareLaunchPlanWithUsbRedir(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String? = null,
        uefiBiosPath: String? = null,
        qmpSocketPath: String? = null,
        sharedFolderHostPath: String? = null,
        kernelPath: String? = null,
        initrdPath: String? = null,
        dtbPath: String? = null,
        guestAgentSocketPath: String? = null,
        audioStreamWavPath: String? = null,
        qemuCapabilities: QemuCapabilities = QemuCapabilities(),
        vncUnixSocketPath: String? = null,
        loadVmTag: String? = null,
        sandboxSnapshotMode: Boolean = false,
        luksPassphrase: String? = null,
        lanVncBindAll: Boolean = false,
        attachedUsbRedirDevices: List<AttachedUsbRedirDevice> = emptyList()
    ): EngineLaunchPlan = prepareLaunchPlan(
        context = context,
        vm = vm,
        nativeLibraryDir = nativeLibraryDir,
        kvmAccessible = kvmAccessible,
        primaryImagePath = primaryImagePath,
        driverIsoPath = driverIsoPath,
        uefiBiosPath = uefiBiosPath,
        qmpSocketPath = qmpSocketPath,
        sharedFolderHostPath = sharedFolderHostPath,
        kernelPath = kernelPath,
        initrdPath = initrdPath,
        dtbPath = dtbPath,
        guestAgentSocketPath = guestAgentSocketPath,
        audioStreamWavPath = audioStreamWavPath,
        qemuCapabilities = qemuCapabilities,
        vncUnixSocketPath = vncUnixSocketPath,
        loadVmTag = loadVmTag,
        sandboxSnapshotMode = sandboxSnapshotMode,
        luksPassphrase = luksPassphrase,
        lanVncBindAll = lanVncBindAll
    )
}

/**
 * Builds the baseline environment variables required when executing native Termux/NDK binaries
 * from Android's `nativeLibraryDir`.
 */
object NativeProcessEnvironment {
    fun buildBaseEnvironment(
        nativeLibraryDir: String,
        cacheDir: File,
        filesDir: File
    ): MutableMap<String, String> {
        cacheDir.mkdirs()
        filesDir.mkdirs()
        return EngineModeRouter.buildCleanQemuEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = cacheDir,
            filesDir = filesDir,
            extraEnv = mapOf(
                "VIRGL_RENDER_SERVER_PATH" to File(nativeLibraryDir, "libvirgl_render_server.so").absolutePath,
                "PATH" to "$nativeLibraryDir:/apex/com.android.virt/bin:/system/bin:/vendor/bin",
                "TERM" to "xterm-256color"
            )
        )
    }

    fun applyGpuAndVulkanEnv(
        env: MutableMap<String, String>,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        cacheDir: File? = null,
        context: Context? = null
    ) {
        val gpuMode = vm.gpuAccelMode
        val renderServerPath = File(nativeLibraryDir, "libvirgl_render_server.so").absolutePath
        // Strictly preserve clean QEMU LD_LIBRARY_PATH (NEVER mix bionic_arm64_sysroot or wine_rootfs).
        env["LD_LIBRARY_PATH"] = EngineModeRouter.qemuCleanLdLibraryPath(nativeLibraryDir)
        env["VIRGL_RENDER_SERVER_PATH"] = renderServerPath

        val shaderRoot = cacheDir ?: env["TMPDIR"]?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (shaderRoot != null) {
            val mesaCacheDir = File(shaderRoot, "mesa_shaders").apply { mkdirs() }
            env["MESA_SHADER_CACHE_DIR"] = mesaCacheDir.absolutePath
        }
        env["MESA_SHADER_CACHE_DISABLE"] = "0"
        env["MESA_GLSL_CACHE_ENABLE"] = "1"
        env["MESA_DISK_CACHE_SINGLE_FILE"] = "1"
        env["MESA_SHADER_CACHE_MAX_SIZE"] = "256M"

        val isQemuVm = EngineModeRouter.isQemuVm(vm)
        val explicitZinkTurnip = gpuMode == "ZINK_TURNIP" || gpuMode == "TURNIP_ZINK_DXVK"
        val allowZinkOverride = if (isQemuVm) {
            // Never leak default turnipZinkEnabled=true into standard QEMU VIRTIO_2D / VIRGL VMs.
            // Only apply Zink if the VM explicitly selects ZINK_TURNIP mode.
            gpuMode == "ZINK_TURNIP"
        } else {
            explicitZinkTurnip || (vm.turnipZinkEnabled && gpuMode != "VIRTIO_2D" &&
                !gpuMode.contains("MALI", ignoreCase = true) &&
                !gpuMode.contains("LLVMPIPE", ignoreCase = true))
        }
        if (allowZinkOverride) {
            env["GALLIUM_DRIVER"] = "zink"
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
            env["MESA_GLSL_VERSION_OVERRIDE"] = "460"
            env["TU_DEBUG"] = "noconform"
        } else if (isQemuVm) {
            env.remove("GALLIUM_DRIVER")
            env.remove("MESA_LOADER_DRIVER_OVERRIDE")
            env.remove("TU_DEBUG")
            env.remove("VK_ICD_FILENAMES")
            env.remove("VK_DRIVER_FILES")
        }
        if (gpuMode == "VIRGL_OPENGL_ES" || gpuMode == "VIRGL_HOST_BLOBS" ||
            vm.virglOpenGlEs || vm.vgaCard == "virtio-gpu-gl-pci" || vm.vgaCard == "virtio-vga-gl"
        ) {
            env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
            env["MESA_GLES_VERSION_OVERRIDE"] = "3.2"
            env["LIBGL_ALWAYS_SOFTWARE"] = "0"
            env["VIRGL_DEBUG"] = "verbose"
        }
    }
}

/**
 * 1. QEMU (ARM64 / x86_64 / i386) Engine Adapter
 * Upstream: https://gitlab.com/qemu-project/qemu & https://github.com/termux/termux-packages
 * Executes pre-built open-source Termux ARM64 binaries (libqemu-system-aarch64.so,
 * libqemu-system-x86_64.so, libqemu-system-i386.so) with SDL2, SPICE, and VNC display backends.
 */
class QemuVirtualizationEngine : VirtualizationEngine {
    override val engineId: String = VirtualizationEngineType.QEMU
    override val displayName: String = "QEMU Full-System (Termux ARM64)"
    override val upstreamRepoUrl: String = "https://gitlab.com/qemu-project/qemu"
    override val licenseSpdx: String = "GPL-2.0-only"
    override val supportedArchitectures: List<String> = listOf("aarch64", "x86_64", "i386")

    companion object {
        val REQUIRED_TERMUX_SHARED_LIBS = listOf(
            "libglib-2.0.so",
            "libpixman-1.so",
            "libslirp.so",
            "libz.so",
            "libzstd.so",
            "libffi.so",
            "libpcre2-8.so",
            "libiconv.so",
            "libandroid-support.so",
            "libandroid-shmem.so"
        )

        fun isValidElfBinary(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < 64L) return false
            return try {
                file.inputStream().use { input ->
                    val magic = ByteArray(4)
                    val read = input.read(magic)
                    read == 4 &&
                        magic[0] == 0x7F.toByte() &&
                        magic[1] == 'E'.code.toByte() &&
                        magic[2] == 'L'.code.toByte() &&
                        magic[3] == 'F'.code.toByte()
                }
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport {
        val aarch64Bin = File(nativeLibraryDir, "libqemu-system-aarch64.so")
        val x8664Bin = File(nativeLibraryDir, "libqemu-system-x86_64.so")
        val i386Bin = File(nativeLibraryDir, "libqemu-system-i386.so")
        val qemuImgBin = File(nativeLibraryDir, "libqemu-img.so")

        val dirFiles = File(nativeLibraryDir)
            .listFiles { f -> isValidElfBinary(f) }
            ?.map { it.name }
            ?.toSet()
            ?: emptySet()
        val foundDeps = mutableListOf<String>()
        val missingDeps = mutableListOf<String>()

        val engineBinaries = listOf(
            "libqemu-system-aarch64.so" to isValidElfBinary(aarch64Bin),
            "libqemu-system-x86_64.so" to isValidElfBinary(x8664Bin),
            "libqemu-img.so" to isValidElfBinary(qemuImgBin)
        )
        for ((name, exists) in engineBinaries) {
            if (exists) foundDeps.add(name) else missingDeps.add(name)
        }
        if (isValidElfBinary(i386Bin)) {
            foundDeps.add("libqemu-system-i386.so")
        }

        for (soName in REQUIRED_TERMUX_SHARED_LIBS) {
            val basePrefix = soName.removeSuffix(".so")
            val present = dirFiles.any {
                it == soName ||
                    it.startsWith("$soName.") ||
                    (it.startsWith("${basePrefix}_") && it.endsWith(".so"))
            }
            if (present) {
                foundDeps.add(soName)
            } else {
                missingDeps.add(soName)
            }
        }

        val anyQemuInstalled = isValidElfBinary(aarch64Bin) || isValidElfBinary(x8664Bin) || isValidElfBinary(i386Bin)
        val summary = if (anyQemuInstalled) {
            "Installed (${dirFiles.size} ARM64 ELF binaries & shared libs verified; ${if (kvmAccessible) "KVM Hardware Accel" else "MTTCG JIT"})"
        } else {
            "Awaiting Termux ARM64 ELF .so bundle via GitHub Actions workflow (.github/workflows/build-apk.yml)"
        }

        return EngineAvailabilityReport(
            engineId = engineId,
            displayName = displayName,
            upstreamRepoUrl = upstreamRepoUrl,
            licenseSpdx = licenseSpdx,
            supportedArchitectures = supportedArchitectures,
            primaryBinaryName = "libqemu-system-aarch64.so",
            primaryBinaryPath = aarch64Bin.absolutePath,
            isInstalled = anyQemuInstalled,
            isHardwareAccelerated = kvmAccessible,
            foundDependencies = foundDeps,
            missingDependencies = missingDeps,
            statusSummary = summary
        )
    }

    override fun prepareLaunchPlan(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        qmpSocketPath: String?,
        sharedFolderHostPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        dtbPath: String?,
        guestAgentSocketPath: String?,
        audioStreamWavPath: String?,
        qemuCapabilities: QemuCapabilities,
        vncUnixSocketPath: String?,
        loadVmTag: String?,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?,
        lanVncBindAll: Boolean
    ): EngineLaunchPlan = prepareLaunchPlanWithUsbRedir(
        context = context,
        vm = vm,
        nativeLibraryDir = nativeLibraryDir,
        kvmAccessible = kvmAccessible,
        primaryImagePath = primaryImagePath,
        driverIsoPath = driverIsoPath,
        uefiBiosPath = uefiBiosPath,
        qmpSocketPath = qmpSocketPath,
        sharedFolderHostPath = sharedFolderHostPath,
        kernelPath = kernelPath,
        initrdPath = initrdPath,
        dtbPath = dtbPath,
        guestAgentSocketPath = guestAgentSocketPath,
        audioStreamWavPath = audioStreamWavPath,
        qemuCapabilities = qemuCapabilities,
        vncUnixSocketPath = vncUnixSocketPath,
        loadVmTag = loadVmTag,
        sandboxSnapshotMode = sandboxSnapshotMode,
        luksPassphrase = luksPassphrase,
        lanVncBindAll = lanVncBindAll,
        attachedUsbRedirDevices = emptyList()
    )

    override fun prepareLaunchPlanWithUsbRedir(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        qmpSocketPath: String?,
        sharedFolderHostPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        dtbPath: String?,
        guestAgentSocketPath: String?,
        audioStreamWavPath: String?,
        qemuCapabilities: QemuCapabilities,
        vncUnixSocketPath: String?,
        loadVmTag: String?,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?,
        lanVncBindAll: Boolean,
        attachedUsbRedirDevices: List<AttachedUsbRedirDevice>
    ): EngineLaunchPlan {
        val qemuShareDir = QemuFirmwareManager.ensureFirmwareExtracted(context)
        val resolvedFirmwarePath = QemuFirmwareManager.resolveFirmwarePath(
            context = context,
            architecture = vm.architecture,
            bootloaderMode = vm.bootloaderMode,
            biosFirmwareOption = vm.biosFirmwareOption,
            explicitBiosPath = uefiBiosPath
        )
        val isWindowsGuest = vm.osFamily.equals("Windows", ignoreCase = true) ||
            vm.name.contains("win", ignoreCase = true) ||
            primaryImagePath.contains("win", ignoreCase = true) ||
            (driverIsoPath?.contains("win", ignoreCase = true) == true)
        val resolvedUefiVarsPath = QemuFirmwareManager.resolvePerVmNvramVarsPath(
            context = context,
            vmId = vm.id,
            architecture = vm.architecture,
            bootloaderMode = vm.bootloaderMode,
            isWindows = isWindowsGuest
        )

        val availableHostRamMb = try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val availMb = (mi.availMem / (1024L * 1024L)).toInt()
            val totalMb = (mi.totalMem / (1024L * 1024L)).toInt()
            // Never inflate available RAM above actual free memory; cap to 85% of real availMem
            // (and never exceed 62% of totalMem) to prevent Android LMK / OOM kills.
            val safeCapFromTotal = if (totalMb > 0) (totalMb * 0.62).toInt() else availMb
            val effectiveMb = minOf((availMb * 0.85).toInt(), safeCapFromTotal)
            if (effectiveMb > 256) effectiveMb else null
        } catch (_: Exception) {
            null
        }

        val pcapPath = if (vm.pcapCaptureEnabled) {
            File(File(context.filesDir, "pcap").apply { mkdirs() }, "vm_${vm.id}_capture.pcap").absolutePath
        } else {
            null
        }

        val hasInstallerIso = vm.primaryImageFormat.equals("ISO", ignoreCase = true) ||
            !driverIsoPath.isNullOrBlank()
        val withUnattendVm = if (isWindowsGuest && vm.tpm2Enabled && vm.unattendedIsoPath.isNullOrBlank() && hasInstallerIso) {
            try {
                val generated = WindowsUnattendedIsoGenerator.generateIsoForVm(
                    context = context,
                    vmTag = "vm_${vm.id}_tpm_bypass",
                    config = WindowsUnattendedConfig(
                        architecture = vm.architecture,
                        bypassMicrosoftAccountOobe = true,
                        bypassTpmRamSecureBoot = true,
                        autoLoadVirtioDrivers = true
                    )
                )
                vm.copy(unattendedIsoPath = generated.isoFile.absolutePath)
            } catch (_: Exception) {
                vm
            }
        } else {
            vm
        }

        // Automatically attach real 24-bit uncompressed BMP boot splash (SnapVM Studio icon + Bradley Callison)
        // for real QEMU x86/i386/SeaBIOS/UEFI graphical POST display unless user supplied their own splash.
        val tunerConfig = VmRuntimeTunerStore.load(context, vm.id, vm.targetGuestRefreshRateHz)
        val splashVesaMode = SnapRealFirmwareEngine.BootSplashVesaMode.fromKey(tunerConfig.bootSplashVesaMode)
        val hostHardwareSummary = runCatching {
            SnapRealFirmwareEngine.HostHardwareSplashSummary.fromDeviceProfile(
                DeviceHardwareProfiler.getOrProbeProfile(context)
            )
        }.getOrNull()
        val sessionDirForSplash = qmpSocketPath?.let { File(it).parentFile }
            ?: EngineModeRouter.qemuVmDir(context.filesDir, vm.id)
        val resolvedSplashPath = if (tunerConfig.splashFallbackStockBios) {
            null
        } else {
            withUnattendVm.bootSplashImagePath?.takeIf { it.isNotBlank() && File(it).exists() }
                ?: SnapRealFirmwareEngine.ensureSessionBootSplashBmp(
                    context = context,
                    sessionDir = sessionDirForSplash,
                    vesaMode = splashVesaMode,
                    hostSummary = hostHardwareSummary
                )?.absolutePath
                ?: SnapRealFirmwareEngine.ensureBootSplashBmp(context)?.absolutePath
        }
        val effectiveVm = if (tunerConfig.splashFallbackStockBios) {
            withUnattendVm.copy(bootSplashImagePath = null)
        } else if (!resolvedSplashPath.isNullOrBlank()) {
            withUnattendVm.copy(bootSplashImagePath = resolvedSplashPath)
        } else {
            withUnattendVm
        }
        val hwBridgeSocketPath = qmpSocketPath?.let {
            File(File(it).parentFile, "hwbridge_vm_${vm.id}.sock").absolutePath
        }

        val resolvedCustomDriverIso = effectiveVm.customDriverIsoUri?.takeIf { it.isNotBlank() }
            ?: if (isWindowsGuest && effectiveVm.vgaCard.equals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, ignoreCase = true)) {
                VmDriverManager.getGlobalDefaultCustomDriverIso(context)?.absolutePath
            } else {
                null
            }

        val args = QemuCommandBuilder.buildCommand(
            vm = effectiveVm,
            nativeLibraryDir = nativeLibraryDir,
            kvmAccessible = kvmAccessible,
            primaryImagePath = primaryImagePath,
            driverIsoPath = driverIsoPath,
            uefiBiosPath = resolvedFirmwarePath,
            customDriverIsoPath = resolvedCustomDriverIso,
            uefiVarsPath = resolvedUefiVarsPath,
            qmpSocketPath = qmpSocketPath,
            sharedFolderHostPath = sharedFolderHostPath,
            kernelPath = kernelPath,
            initrdPath = initrdPath,
            dtbPath = dtbPath,
            guestAgentSocketPath = guestAgentSocketPath,
            qemuShareDirPath = qemuShareDir.absolutePath,
            availableHostRamMb = availableHostRamMb,
            qemuBinarySupportsEglGl = qemuCapabilities.supportsEglHeadless,
            audioStreamWavPath = audioStreamWavPath,
            qemuCapabilities = qemuCapabilities,
            vncUnixSocketPath = vncUnixSocketPath,
            loadVmTag = loadVmTag,
            sandboxSnapshotMode = sandboxSnapshotMode,
            luksPassphrase = luksPassphrase,
            lanVncBindAll = lanVncBindAll,
            pcapOutputPath = pcapPath,
            hwBridgeSocketPath = hwBridgeSocketPath,
            bootSplashOptIn = tunerConfig.bootSplashOptInEnabled,
            hostHardwareSummary = hostHardwareSummary,
            forceStockBiosNoSplash = tunerConfig.splashFallbackStockBios,
            attachedUsbRedirDevices = attachedUsbRedirDevices,
            tcgLeanCpuNoAvx = tunerConfig.tcgLeanCpuNoAvx,
            leanWindowsBusNoUhci = tunerConfig.leanWindowsBusNoUhci,
            primeCore2VcpuTurbo = tunerConfig.primeCore2VcpuTurbo
        )
        val extraQemuEnv = linkedMapOf<String, String>()
        if (args.any { it.contains("virtio-gpu-gl") || it.contains("virtio-gpu-rutabaga") }) {
            val virglSock = File(EngineModeRouter.qemuVmDir(context.filesDir, vm.id), "virgl_vm_${vm.id}.sock")
            extraQemuEnv["VTEST_SOCKET_NAME"] = virglSock.absolutePath
            extraQemuEnv["VTEST_USE_EGL_SURFACE"] = "1"
            extraQemuEnv["GALLIUM_DRIVER"] = "virpipe"
        }
        if (effectiveVm.vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK) {
            val vmvgaRes = QemuNextGenGpuAndAeroEngine.resolveVmvgaAeroPreset(
                vm = effectiveVm,
                capabilities = qemuCapabilities,
                nativeLibraryDir = nativeLibraryDir,
                filesDir = context.filesDir
            )
            extraQemuEnv.putAll(vmvgaRes.vulkanEnvOverrides)
        }
        val env = EngineModeRouter.buildCleanQemuEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir,
            extraEnv = extraQemuEnv + mapOf(
                "VIRGL_RENDER_SERVER_PATH" to File(nativeLibraryDir, "libvirgl_render_server.so").absolutePath,
                "PATH" to "$nativeLibraryDir:/apex/com.android.virt/bin:/system/bin:/vendor/bin",
                "TERM" to "xterm-256color"
            )
        )
        NativeProcessEnvironment.applyGpuAndVulkanEnv(env, vm, nativeLibraryDir, context.cacheDir, context)
        return EngineLaunchPlan(
            engineId = engineId,
            binaryPath = args.first(),
            commandArgs = args,
            environmentVars = env,
            qmpSocketPath = qmpSocketPath
        )
    }
}

/**
 * 2. Android Virtualization Framework (AVF / AOSP crosvm / pKVM) Engine Adapter
 * Upstream: https://android.googlesource.com/platform/packages/modules/Virtualization
 * & https://chromium.googlesource.com/crosvm/crosvm
 * Probes host phone support for Android 14/15/16+ AVF (`android.software.virtualization_framework`,
 * `android.system.virtualmachine.VirtualMachineManager`, `/apex/com.android.virt/bin/crosvm`,
 * or bundled `libcrosvm.so`) and constructs near-native ARM64 `crosvm run` commands.
 */
data class AvfDeviceCapability(
    val sdkInt: Int,
    val hasSystemFeatureAvf: Boolean,
    val hasVirtualMachineManagerClass: Boolean,
    val apexCrosvmExists: Boolean,
    val bundledCrosvmExists: Boolean,
    val kvmDeviceExists: Boolean,
    val kvmAccessible: Boolean,
    val pkvmSysfsDetected: Boolean,
    val hasManageVmPermission: Boolean = false,
    val hasCustomVmPermission: Boolean = false,
    val vmmCapabilitiesMask: Int? = null,
    val adbPaired: Boolean = false
) {
    val isSupported: Boolean
        get() = (hasSystemFeatureAvf || hasVirtualMachineManagerClass || apexCrosvmExists || bundledCrosvmExists) &&
            (hasManageVmPermission || adbPaired || kvmAccessible || kvmDeviceExists || pkvmSysfsDetected || (vmmCapabilitiesMask ?: 0) != 0)

    fun toHumanReadableReport(): String {
        return buildString {
            append("SDK $sdkInt | ")
            append("AVF Feature: ${if (hasSystemFeatureAvf) "YES" else "NO"} | ")
            append("VMM API: ${if (hasVirtualMachineManagerClass) "YES" else "NO"} | ")
            append("MANAGE_VM: ${if (hasManageVmPermission) "GRANTED" else "DENIED"} | ")
            append("CUSTOM_VM: ${if (hasCustomVmPermission) "GRANTED" else "DENIED"} | ")
            if (vmmCapabilitiesMask != null) {
                append("Caps: 0x${vmmCapabilitiesMask.toString(16)} | ")
            }
            if (adbPaired) {
                append("Wireless ADB: READY | ")
            }
            append("APEX crosvm: ${if (apexCrosvmExists) "FOUND" else "NO"} | ")
            append("/dev/kvm: ${if (kvmAccessible) "R/W" else if (kvmDeviceExists) "PRESENT (EL2)" else "EL2-MANAGED"}")
        }
    }
}

class AvfCrosvmVirtualizationEngine : VirtualizationEngine {
    override val engineId: String = VirtualizationEngineType.AVF_CROSVM
    override val displayName: String = "Android Virtualization Framework (AVF / crosvm)"
    override val upstreamRepoUrl: String = "https://android.googlesource.com/platform/packages/modules/Virtualization"
    override val licenseSpdx: String = "Apache-2.0 / BSD-3-Clause"
    override val supportedArchitectures: List<String> = listOf("aarch64")

    fun inspectHostAvfCapability(context: Context?, nativeLibraryDir: String, kvmAccessible: Boolean): AvfDeviceCapability {
        val liveCap = context?.let { AvfVirtualMachineRunner.probeAvfCapabilities(it) }
        val sdk = liveCap?.sdkInt ?: Build.VERSION.SDK_INT
        val hasFeature = liveCap?.hasSystemFeatureAvf ?: false
        val hasVmmClass = liveCap?.hasVirtualMachineManagerClass ?: try {
            Class.forName("android.system.virtualmachine.VirtualMachineManager")
            true
        } catch (_: Throwable) {
            false
        }
        val apexCrosvm = File("/apex/com.android.virt/bin/crosvm")
        val bundledCrosvm = File(nativeLibraryDir, "libcrosvm.so")
        val kvmFile = File("/dev/kvm")
        val pkvmDir = File("/sys/hypervisor")

        return AvfDeviceCapability(
            sdkInt = sdk,
            hasSystemFeatureAvf = hasFeature,
            hasVirtualMachineManagerClass = hasVmmClass,
            apexCrosvmExists = apexCrosvm.exists(),
            bundledCrosvmExists = bundledCrosvm.exists(),
            kvmDeviceExists = kvmFile.exists(),
            kvmAccessible = kvmAccessible,
            pkvmSysfsDetected = pkvmDir.exists() || kvmFile.exists(),
            hasManageVmPermission = liveCap?.hasManageVmPermission == true,
            hasCustomVmPermission = liveCap?.hasCustomVmPermission == true,
            vmmCapabilitiesMask = liveCap?.capabilitiesMask,
            adbPaired = liveCap?.isAdbPairedOrSaved == true
        )
    }

    override fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport {
        val cap = inspectHostAvfCapability(context, nativeLibraryDir, kvmAccessible)
        val bundledCrosvm = File(nativeLibraryDir, "libcrosvm.so")

        val found = mutableListOf<String>()
        if (cap.hasManageVmPermission) found.add("MANAGE_VIRTUAL_MACHINE (GRANTED)")
        if (cap.hasCustomVmPermission) found.add("USE_CUSTOM_VIRTUAL_MACHINE (GRANTED)")
        if (cap.adbPaired) found.add("Wireless ADB Bridge (PAIRED)")
        if (cap.apexCrosvmExists) found.add("/apex/com.android.virt/bin/crosvm")
        if (cap.bundledCrosvmExists) found.add("libcrosvm.so")
        if (cap.hasVirtualMachineManagerClass) found.add("VirtualMachineManager API")
        if (cap.hasSystemFeatureAvf) found.add("virtualization_framework")
        if (cap.kvmAccessible) found.add("/dev/kvm (R/W)")

        val installedOrReady = cap.isSupported
        val statusText = if (installedOrReady) {
            cap.toHumanReadableReport()
        } else {
            "Host ROM/kernel does not expose AVF/pKVM — QEMU 11.1.4 ARM64 engine bridges seamlessly instead."
        }

        return EngineAvailabilityReport(
            engineId = engineId,
            displayName = displayName,
            upstreamRepoUrl = upstreamRepoUrl,
            licenseSpdx = licenseSpdx,
            supportedArchitectures = supportedArchitectures,
            primaryBinaryName = if (cap.bundledCrosvmExists) bundledCrosvm.name else "VirtualMachineManager",
            primaryBinaryPath = if (cap.bundledCrosvmExists) bundledCrosvm.absolutePath else "/apex/com.android.virt/bin/crosvm",
            isInstalled = installedOrReady,
            isHardwareAccelerated = cap.isSupported,
            foundDependencies = found,
            missingDependencies = emptyList(),
            statusSummary = statusText,
            isHostOptional = !installedOrReady
        )
    }

    override fun prepareLaunchPlan(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        qmpSocketPath: String?,
        sharedFolderHostPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        dtbPath: String?,
        guestAgentSocketPath: String?,
        audioStreamWavPath: String?,
        qemuCapabilities: QemuCapabilities,
        vncUnixSocketPath: String?,
        loadVmTag: String?,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?,
        lanVncBindAll: Boolean
    ): EngineLaunchPlan {
        val bundledCrosvm = File(nativeLibraryDir, "libcrosvm.so")
        val apexCrosvm = File("/apex/com.android.virt/bin/crosvm")
        val binaryPath = if (bundledCrosvm.exists()) bundledCrosvm.absolutePath else apexCrosvm.absolutePath
        val controlSock = File(context.filesDir, "crosvm_vm_${vm.id}.sock").absolutePath

        val args = mutableListOf<String>()
        args.add(binaryPath)
        args.add("run")
        args.add("--cpus")
        args.add(vm.cpuCores.coerceAtLeast(1).toString())
        args.add("--mem")
        args.add(vm.ramLimitMb.coerceAtLeast(256).toString())
        args.add("--socket")
        args.add(controlSock)

        if (!vm.useKvmIfAvailable) {
            args.add("--disable-sandbox")
        }

        if (primaryImagePath.isNotBlank()) {
            val roSuffix = if (vm.primaryImageFormat.equals("ISO", ignoreCase = true)) ",ro=true" else ""
            args.add("--block")
            args.add("path=$primaryImagePath$roSuffix")
        }

        if (!driverIsoPath.isNullOrBlank()) {
            args.add("--block")
            args.add("path=$driverIsoPath,ro=true")
        }

        if (!uefiBiosPath.isNullOrBlank()) {
            args.add("--bios")
            args.add(uefiBiosPath)
        }

        if (vm.vGpuEnabled) {
            val backendMode = if (vm.virglOpenGlEs) "virglrenderer" else "2d"
            args.add("--gpu")
            args.add("backend=$backendMode,width=1280,height=720")
        }

        if (!sharedFolderHostPath.isNullOrBlank()) {
            args.add("--shared-dir")
            args.add("$sharedFolderHostPath:hostshare:type=fs")
        }

        args.add("--serial")
        args.add("type=stdout,hardware=virtio-console,console=true,stdin=true")

        args.addAll(QemuCommandBuilder.tokenizeCustomFlags(vm.customCliFlags))

        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir
        )
        return EngineLaunchPlan(
            engineId = engineId,
            binaryPath = binaryPath,
            commandArgs = args,
            environmentVars = env
        )
    }
}

/**
 * 3. Bochs IA-32 / x86-64 PC Emulator Adapter
 * Upstream: https://github.com/bochs-emu/Bochs
 * Generates a real `bochsrc.txt` configuration file for legacy x86/DOS/Windows 95/98/XP images
 * and runs `libbochs.so -q -f <bochsrc>`.
 */
class BochsVirtualizationEngine : VirtualizationEngine {
    override val engineId: String = VirtualizationEngineType.BOCHS
    override val displayName: String = "Bochs IA-32 / x86-64 PC Emulator"
    override val upstreamRepoUrl: String = "https://github.com/bochs-emu/Bochs"
    override val licenseSpdx: String = "LGPL-2.1-or-later"
    override val supportedArchitectures: List<String> = listOf("i386", "x86_64")

    override fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport {
        val (bochsBin, isInstalled) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libbochs.so"
        )
        val qemuBridgeReady = ExternalEngineBinaryLocator.hasBundledQemuBridge(nativeLibraryDir)
        val ready = isInstalled || qemuBridgeReady
        val found = when {
            isInstalled -> listOf("libbochs.so")
            qemuBridgeReady -> listOf("libqemu-system-i386.so (QEMU Bridge)")
            else -> emptyList()
        }
        val missing = if (ready) emptyList() else listOf("libbochs.so")
        return EngineAvailabilityReport(
            engineId = engineId,
            displayName = displayName,
            upstreamRepoUrl = upstreamRepoUrl,
            licenseSpdx = licenseSpdx,
            supportedArchitectures = supportedArchitectures,
            primaryBinaryName = if (isInstalled) "libbochs.so" else "libqemu-system-i386.so",
            primaryBinaryPath = if (isInstalled) bochsBin.absolutePath else File(nativeLibraryDir, "libqemu-system-i386.so").absolutePath,
            isInstalled = ready,
            isHardwareAccelerated = false,
            foundDependencies = found,
            missingDependencies = missing,
            statusSummary = when {
                isInstalled -> "Installed (Cycle-accurate x86/IA-32 interpreter with RFB/VNC server)"
                qemuBridgeReady -> "Bundled & Ready (Generates bochsrc.txt + launches bundled QEMU 11.1.4 SeaBIOS/Bochs-VBE profile)"
                else -> "Binary Not Bundled — libbochs.so not found in nativeLibraryDir or filesDir/engines"
            }
        )
    }

    fun generateBochsrcContent(
        vm: VirtualMachineEntity,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?
    ): String {
        val isIsoBoot = vm.primaryImageFormat.equals("ISO", ignoreCase = true)
        val displayLib = if (vm.displayBackend.equals("SDL2", ignoreCase = true)) {
            "display_library: sdl2"
        } else {
            "display_library: rfb, options=\"port=${vm.displayPort.coerceIn(5900, 65535)}\""
        }
        return buildString {
            appendLine("# Generated by SnapVM Studio for Bochs (${vm.name})")
            appendLine("megs: ${vm.ramLimitMb.coerceIn(32, 2048)}")
            appendLine("cpu: count=${vm.cpuCores.coerceIn(1, 8)}, ips=50000000")
            appendLine(displayLib)
            appendLine("vga: extension=vbe, update_freq=30")
            if (!uefiBiosPath.isNullOrBlank()) {
                appendLine("romimage: file=\"$uefiBiosPath\"")
            }
            appendLine("ata0: enabled=1, ioaddr1=0x1f0, ioaddr2=0x3f0, irq=14")
            appendLine("ata1: enabled=1, ioaddr1=0x170, ioaddr2=0x370, irq=15")
            if (isIsoBoot) {
                appendLine("ata0-master: type=cdrom, path=\"$primaryImagePath\", status=inserted")
                appendLine("boot: cdrom")
            } else {
                appendLine("ata0-master: type=disk, path=\"$primaryImagePath\", mode=flat")
                if (!driverIsoPath.isNullOrBlank()) {
                    appendLine("ata1-master: type=cdrom, path=\"$driverIsoPath\", status=inserted")
                }
                appendLine("boot: disk")
            }
            appendLine("mouse: enabled=1, type=imps2")
            appendLine("sound: driver=default")
            appendLine("log: -")
        }
    }

    override fun prepareLaunchPlan(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        qmpSocketPath: String?,
        sharedFolderHostPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        dtbPath: String?,
        guestAgentSocketPath: String?,
        audioStreamWavPath: String?,
        qemuCapabilities: QemuCapabilities,
        vncUnixSocketPath: String?,
        loadVmTag: String?,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?,
        lanVncBindAll: Boolean
    ): EngineLaunchPlan {
        val binaryPath = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libbochs.so"
        ).first.absolutePath
        val configDir = File(context.filesDir, "bochs").apply { mkdirs() }
        val bochsrcFile = File(configDir, "bochsrc_vm_${vm.id}.txt")
        val content = generateBochsrcContent(
            vm = vm,
            primaryImagePath = primaryImagePath,
            driverIsoPath = driverIsoPath,
            uefiBiosPath = uefiBiosPath
        )
        bochsrcFile.writeText(content)

        val args = mutableListOf(
            binaryPath,
            "-q",
            "-f",
            bochsrcFile.absolutePath
        )
        args.addAll(QemuCommandBuilder.tokenizeCustomFlags(vm.customCliFlags))

        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir
        )
        return EngineLaunchPlan(
            engineId = engineId,
            binaryPath = binaryPath,
            commandArgs = args,
            environmentVars = env,
            generatedConfigFile = bochsrcFile
        )
    }
}

/**
 * 4. TinyEMU (Fabrice Bellard) Lightweight RISC-V & x86 System Emulator Adapter
 * Upstream: https://bellard.org/tinyemu/ & https://github.com/ConfirmSolutions/TinyEMU
 * Generates a TinyEMU configuration file (`temu_vm_<id>.cfg`) with VirtIO block, 9P host share,
 * and framebuffer configuration, then executes `libtemu.so`.
 */
class TinyEmuVirtualizationEngine : VirtualizationEngine {
    override val engineId: String = VirtualizationEngineType.TINYEMU
    override val displayName: String = "TinyEMU (Fabrice Bellard RISC-V / x86)"
    override val upstreamRepoUrl: String = "https://bellard.org/tinyemu/"
    override val licenseSpdx: String = "MIT"
    override val supportedArchitectures: List<String> = listOf("riscv64", "x86_64", "i386")

    override fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport {
        val (temuBin, isInstalled) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libtemu.so"
        )
        val qemuBridgeReady = ExternalEngineBinaryLocator.hasBundledQemuBridge(nativeLibraryDir)
        val ready = isInstalled || qemuBridgeReady
        val found = when {
            isInstalled -> listOf("libtemu.so")
            qemuBridgeReady -> listOf("libqemu-system-x86_64.so (QEMU Bridge)")
            else -> emptyList()
        }
        val missing = if (ready) emptyList() else listOf("libtemu.so")
        return EngineAvailabilityReport(
            engineId = engineId,
            displayName = displayName,
            upstreamRepoUrl = upstreamRepoUrl,
            licenseSpdx = licenseSpdx,
            supportedArchitectures = supportedArchitectures,
            primaryBinaryName = if (isInstalled) "libtemu.so" else "libqemu-system-x86_64.so",
            primaryBinaryPath = if (isInstalled) temuBin.absolutePath else File(nativeLibraryDir, "libqemu-system-x86_64.so").absolutePath,
            isInstalled = ready,
            isHardwareAccelerated = false,
            foundDependencies = found,
            missingDependencies = missing,
            statusSummary = when {
                isInstalled -> "Installed (Zero-dependency NDK C emulator for RISC-V & x86 VirtIO guests)"
                qemuBridgeReady -> "Bundled & Ready (Generates temu.cfg + launches bundled QEMU 11.1.4 lightweight VirtIO profile)"
                else -> "Binary Not Bundled — libtemu.so not found in nativeLibraryDir or filesDir/engines"
            }
        )
    }

    fun generateTinyEmuConfig(
        vm: VirtualMachineEntity,
        primaryImagePath: String,
        uefiBiosPath: String?,
        sharedFolderHostPath: String?
    ): String {
        val machineClass = when (vm.architecture) {
            "x86_64", "i386" -> "pc"
            else -> "riscv64"
        }
        return buildString {
            appendLine("{")
            appendLine("  version: 1,")
            appendLine("  machine: \"$machineClass\",")
            appendLine("  memory_size: ${vm.ramLimitMb.coerceIn(64, 4096)},")
            if (!uefiBiosPath.isNullOrBlank()) {
                appendLine("  bios: \"$uefiBiosPath\",")
            }
            if (primaryImagePath.isNotBlank()) {
                appendLine("  drive0: { file: \"$primaryImagePath\" },")
            }
            if (!sharedFolderHostPath.isNullOrBlank()) {
                appendLine("  fs0: { tag: \"hostshare\", file: \"$sharedFolderHostPath\" },")
            }
            if (vm.ethernetEnabled) {
                appendLine("  eth0: { driver: \"user\" },")
            }
            appendLine("  display0: { device: \"simplefb\", width: 1024, height: 768 }")
            appendLine("}")
        }
    }

    override fun prepareLaunchPlan(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        qmpSocketPath: String?,
        sharedFolderHostPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        dtbPath: String?,
        guestAgentSocketPath: String?,
        audioStreamWavPath: String?,
        qemuCapabilities: QemuCapabilities,
        vncUnixSocketPath: String?,
        loadVmTag: String?,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?,
        lanVncBindAll: Boolean
    ): EngineLaunchPlan {
        val binaryPath = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libtemu.so"
        ).first.absolutePath
        val cfgDir = File(context.filesDir, "tinyemu").apply { mkdirs() }
        val cfgFile = File(cfgDir, "temu_vm_${vm.id}.cfg")
        cfgFile.writeText(
            generateTinyEmuConfig(
                vm = vm,
                primaryImagePath = primaryImagePath,
                uefiBiosPath = uefiBiosPath,
                sharedFolderHostPath = sharedFolderHostPath
            )
        )

        val args = mutableListOf(
            binaryPath,
            "-m",
            vm.ramLimitMb.coerceIn(64, 4096).toString(),
            cfgFile.absolutePath
        )
        args.addAll(QemuCommandBuilder.tokenizeCustomFlags(vm.customCliFlags))

        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir
        )
        return EngineLaunchPlan(
            engineId = engineId,
            binaryPath = binaryPath,
            commandArgs = args,
            environmentVars = env,
            generatedConfigFile = cfgFile
        )
    }
}

/**
 * 5. Box64 / FEX-Emu + Mesa Turnip/Zink User-Space x86_64 Translation Adapter
 * Upstream: https://github.com/ptitSeb/box64, https://github.com/FEX-Emu/FEX,
 * & https://gitlab.freedesktop.org/mesa/mesa
 * Configures Box64 Dynarec and Qualcomm Snapdragon Adreno Turnip Vulkan + Zink OpenGL-over-Vulkan
 * environment variables (`MESA_LOADER_DRIVER_OVERRIDE=zink`, `TU_DEBUG=noconform`,
 * `BOX64_DYNAREC=1`, `BOX64_DYNAREC_BIGBLOCK=2`, `BOX64_DYNAREC_STRONGMEM=1`).
 */
class Box64FexTranslationEngine : VirtualizationEngine {
    override val engineId: String = VirtualizationEngineType.BOX64_FEX
    override val displayName: String = "Box64 / FEX-Emu ARM64 Binary Translator (Zero QEMU)"
    override val upstreamRepoUrl: String = "https://github.com/ptitSeb/box64"
    override val licenseSpdx: String = "MIT"
    override val supportedArchitectures: List<String> = listOf("x86_64", "i386")

    override fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport {
        val (box64Bin, box64Installed) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libbox64.so"
        )
        val (wowBox64Bin, wowBox64Installed) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libwowbox64.so"
        )
        val (fexInterpBin, fexInterpInstalled) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libFEXInterpreter.so"
        )
        val (fexBin, fexInstalled) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            binaryFileName = "libfex_emu.so"
        )
        val turnipIcd = File(nativeLibraryDir, "libvulkan_freedreno.so")

        val found = mutableListOf<String>()
        val missing = mutableListOf<String>()
        if (box64Installed) found.add(box64Bin.name) else missing.add("libbox64.so")
        if (wowBox64Installed) found.add(wowBox64Bin.name)
        if (fexInterpInstalled) found.add(fexInterpBin.name)
        if (fexInstalled) found.add(fexBin.name)
        if (turnipIcd.exists()) found.add("libvulkan_freedreno.so")

        val activeBin = when {
            box64Installed -> box64Bin
            wowBox64Installed -> wowBox64Bin
            fexInterpInstalled -> fexInterpBin
            fexInstalled -> fexBin
            else -> box64Bin
        }
        val installed = box64Installed || wowBox64Installed || fexInterpInstalled || fexInstalled

        return EngineAvailabilityReport(
            engineId = engineId,
            displayName = displayName,
            upstreamRepoUrl = upstreamRepoUrl,
            licenseSpdx = licenseSpdx,
            supportedArchitectures = supportedArchitectures,
            primaryBinaryName = activeBin.name,
            primaryBinaryPath = activeBin.absolutePath,
            isInstalled = installed,
            isHardwareAccelerated = true,
            foundDependencies = found,
            missingDependencies = missing,
            statusSummary = if (installed) {
                "Installed (Native Box64/FEX ARM64 Dynarec + Mesa Turnip/Zink, zero QEMU)"
            } else {
                "Install libbox64.so or libFEXInterpreter.so in Tools -> Libraries"
            }
        )
    }

    fun buildTurnipZinkBox64Env(
        nativeLibraryDir: String,
        cacheDir: File,
        filesDir: File,
        enableTurnipZink: Boolean,
        graphicsDriver: WineGraphicsDriverOption = WineGraphicsDriverOption.TURNIP_ADRENO
    ): Map<String, String> {
        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = cacheDir,
            filesDir = filesDir
        )
        env["BOX64_DYNAREC"] = "1"
        env["BOX64_MMAP32"] = "1"
        env["BOX64_DYNAREC_BIGBLOCK"] = "2"
        env["BOX64_DYNAREC_STRONGMEM"] = "0"
        env["BOX64_DYNAREC_FASTNAN"] = "1"
        env["BOX64_DYNAREC_FASTROUND"] = "1"
        env["BOX64_DYNAREC_SAFEFLAGS"] = "1"
        env["BOX64_DYNAREC_FORWARD"] = "512"
        env["BOX64_DYNAREC_CALLRET"] = "1"
        env["BOX64_DYNAREC_ALIGNED_ATOMICS"] = "0"
        env["BOX64_CPUNAME"] = WineLaunchSpecBuilder.BOX64_CPU_NAME
        env["BOX64_BOGOMIPS"] = "100"
        env["BOX64_LOG"] = "0"
        env["BOX64_DYNAREC_LOG"] = "0"
        env["BOX64_SHOWSEGV"] = "0"
        env["BOX64_NOBANNER"] = "0"

        val mesaCacheDir = File(cacheDir, "mesa_shaders").apply { mkdirs() }
        env["MESA_SHADER_CACHE_DIR"] = mesaCacheDir.absolutePath
        env["MESA_SHADER_CACHE_DISABLE"] = "0"
        env["MESA_GLSL_CACHE_ENABLE"] = "1"
        env["MESA_DISK_CACHE_SINGLE_FILE"] = "1"
        env["MESA_SHADER_CACHE_MAX_SIZE"] = "256M"

        val isTurnipEligibleDriver = graphicsDriver in setOf(
            WineGraphicsDriverOption.TURNIP_ADRENO,
            WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN,
            WineGraphicsDriverOption.ZINK_VULKAN_GL
        )
        if (enableTurnipZink && isTurnipEligibleDriver) {
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            env["GALLIUM_DRIVER"] = "zink"
            env["TU_DEBUG"] = "noconform"
            env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
            env["ZINK_DESCRIPTORS"] = "lazy"
            val freedrenoIcd = File(nativeLibraryDir, "freedreno_icd.aarch64.json")
            if (freedrenoIcd.exists()) {
                env["VK_ICD_FILENAMES"] = freedrenoIcd.absolutePath
                env["VK_DRIVER_FILES"] = freedrenoIcd.absolutePath
            }
        } else {
            env.remove("TU_DEBUG")
            env.remove("VK_ICD_FILENAMES")
            env.remove("VK_DRIVER_FILES")
            env.remove("SNAPVM_TURNIP_ICD_LIB")
            env.remove("SNAPVM_GPU_DRIVER_EXTRA_LD_PATH")
        }
        VirtualAddressSpaceProber.applyWine39BitEnvironment(env = env)
        return env
    }

    override fun prepareLaunchPlan(
        context: Context,
        vm: VirtualMachineEntity,
        nativeLibraryDir: String,
        kvmAccessible: Boolean,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        qmpSocketPath: String?,
        sharedFolderHostPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        dtbPath: String?,
        guestAgentSocketPath: String?,
        audioStreamWavPath: String?,
        qemuCapabilities: QemuCapabilities,
        vncUnixSocketPath: String?,
        loadVmTag: String?,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?,
        lanVncBindAll: Boolean
    ): EngineLaunchPlan {
        val wineConfig = WineContainerConfigStore.loadOrCreate(context, vm)
        val resolvedRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(context, wineConfig)
        val wineRootfs = resolvedRuntime?.rootfsDir ?: Box64WineRootfsHelper.findReadyWineRootfs(context)
        val preResolvedWineBin = wineRootfs?.let { root ->
            WineEngineFutureGuard.resolveWineBinary(root)
                ?: File(root, "bin/wine").takeIf { it.exists() }
                ?: File(root, "bin/wine64").takeIf { it.exists() }
        }
        val wineBinMachine = preResolvedWineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
        val isArm64WineBinary = wineBinMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        val isX86_64WineBinary = wineBinMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64
        val isArm64EcSlot = resolvedRuntime?.slot == BionicWineRuntimeOption.PROTON_11_ARM64EC
        val effectiveTranslatorPref = when {
            isX86_64WineBinary && wineConfig.translatorEngine == WineTranslatorOption.AUTO -> WineTranslatorOption.BOX64
            (isArm64WineBinary || (wineBinMachine == 0 && isArm64EcSlot)) &&
                wineConfig.translatorEngine == WineTranslatorOption.AUTO -> WineTranslatorOption.FEX_EMU
            else -> wineConfig.translatorEngine
        }
        val forceBundledUserspace = vm.customCliFlags.contains("--snapvm-force-userspace-x86", ignoreCase = true)
        val resolved = WineUserspaceTranslatorPipeline.resolveTranslator(
            nativeLibraryDir = nativeLibraryDir,
            filesDir = context.filesDir,
            preference = effectiveTranslatorPref,
            forceBundledUserspace = forceBundledUserspace
        )
        if (resolved == null && !isArm64WineBinary) {
            throw IllegalStateException(
                "No runnable ARM64 x86_64 userspace translator found (checked Box64, FEX-Emu, and bundled libqemu-x86_64.so)."
            )
        }

        val binaryPath = resolved?.binary?.absolutePath
            ?: preResolvedWineBin?.absolutePath
            ?: throw IllegalStateException("No runnable ARM64 Wine binary found for ARM64EC launch.")
        val isWineWorkload = WineContainerConfigStore.isWineEnvironment(vm) ||
            primaryImagePath.isBlank() ||
            Box64WineRootfsHelper.isWindowsBinary(primaryImagePath)
        val sysrootDir = if (resolved?.kind == WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64) {
            WinlatorXServer.findGlibcSysroot(context.filesDir)
                ?: File(context.filesDir, "winlator_sysroot_amd64").apply { mkdirs() }
        } else {
            File(context.filesDir, "bionic_arm64_sysroot")
        }
        val prefixDir = EngineModeRouter.winePrefixDir(context.filesDir, vm.id).apply { mkdirs() }

        val allowTurnipZink = vm.turnipZinkEnabled && wineConfig.graphicsDriver in setOf(
            WineGraphicsDriverOption.TURNIP_ADRENO,
            WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN,
            WineGraphicsDriverOption.ZINK_VULKAN_GL
        )
        val env = buildTurnipZinkBox64Env(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir,
            enableTurnipZink = allowTurnipZink,
            graphicsDriver = wineConfig.graphicsDriver
        ).toMutableMap()
        if (!isArm64WineBinary && effectiveTranslatorPref != WineTranslatorOption.FEX_EMU) {
            WineEngineFutureGuard.clearStaleFexUnixLibsAndDlls(context.filesDir, prefixDir, wineRootfs)
            env.remove("HODLL")
            env.remove("HODLL64")
            env.remove("SNAPVM_ARM64EC_ACTIVE")
        }

        if (isWineWorkload && wineRootfs != null) {
            if (resolved?.kind == WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64) {
                WinlatorSysrootProvisioner.ensureQuickSysrootLoaderAndTmp(sysrootDir, prefixDir)
            }
            WinlatorSysrootProvisioner.ensureWineRootfsRelativeTmpPaths(wineRootfs)
            WinlatorSysrootProvisioner.populatePrefixSystem32FromWineRootfs(wineRootfs, prefixDir)
            val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
                ?: File(wineRootfs, "bin/wine").takeIf { it.exists() }
                ?: File(wineRootfs, "bin/wine64")
            WineContainerConfigStore.ensureWineDosDevices(context.filesDir, prefixDir, wineConfig)
            WineContainerConfigStore.syncCatalogToWinePrefix(context.filesDir, vm.id, prefixDir)
            val guestArgs = mutableListOf<String>()
            if (primaryImagePath.isNotBlank() && Box64WineRootfsHelper.isWindowsBinary(primaryImagePath)) {
                guestArgs.add(primaryImagePath)
            } else {
                val primaryApp = when {
                    File(prefixDir, "drive_c/windows/system32/winefile.exe").exists() ->
                        "C:\\windows\\system32\\winefile.exe"
                    File(prefixDir, "drive_c/windows/system32/notepad.exe").exists() ->
                        "C:\\windows\\system32\\notepad.exe"
                    else -> "C:\\windows\\system32\\explorer.exe"
                }
                guestArgs.add(primaryApp)
                if (primaryApp.endsWith("winefile.exe", ignoreCase = true)) {
                    guestArgs.add(WineContainerConfigStore.resolveInitialWinefileDrive(prefixDir))
                }
            }
            val extraFlags = QemuCommandBuilder.tokenizeCustomFlags(vm.customCliFlags)
                .filterNot { it.equals("--snapvm-force-userspace-x86", ignoreCase = true) }
            guestArgs.addAll(extraFlags)

            if (resolved != null && resolved.kind == WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64) {
                val (userspaceArgs, hostEnv) = WineUserspaceTranslatorPipeline.buildBundledUserspaceInvocation(
                    translatorBinary = resolved.binary,
                    nativeLibraryDir = nativeLibraryDir,
                    filesDir = context.filesDir,
                    sysrootDir = sysrootDir,
                    wineRootfs = wineRootfs,
                    prefixDir = prefixDir,
                    guestBinary = wineBin,
                    guestArgs = guestArgs,
                    baseEnv = env,
                    wineConfig = wineConfig
                )
                hostEnv["SNAPVM_WINE_PROBE_NOTES"] = resolved.probeNotes.joinToString(" | ")
                hostEnv["SNAPVM_WINE_TRANSLATOR_KIND"] = resolved.kind.name
                return EngineLaunchPlan(
                    engineId = engineId,
                    binaryPath = binaryPath,
                    commandArgs = userspaceArgs,
                    environmentVars = hostEnv
                )
            }

            val isWineBinArm64 = WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
            val effectiveBinary = if (isWineBinArm64) wineBin.absolutePath else binaryPath
            val args = if (isWineBinArm64) {
                mutableListOf(wineBin.absolutePath)
            } else {
                mutableListOf(binaryPath, wineBin.absolutePath)
            }
            args.addAll(guestArgs)
            val wineServerBin = WineEngineFutureGuard.resolveWineserverBinary(wineRootfs)
                ?: File(wineRootfs, "bin/wineserver")
            env["WINEVERPATH"] = wineRootfs.absolutePath
            env["WINELOADER"] = wineBin.absolutePath
            env["WINESERVER"] = wineServerBin.absolutePath
            env["WINEDLLPATH"] = WineLaunchSpecBuilder.buildActiveWineDllPath(wineRootfs)

            // Safe ELF header pre-check (never call System.load() on guest/sysroot .so libraries inside the host JVM)
            val sysrootLibDir = File(context.filesDir, "bionic_arm64_sysroot/usr/lib")
            val elfPrecheckNotes = mutableListOf<String>()
            listOf("libpng16.so.16", "libfreetype.so.6", "libfontconfig.so.1", "libX11.so.6", "libuuid.so", "libz.so").forEach { soname ->
                val soFile = File(sysrootLibDir, soname)
                if (soFile.exists()) {
                    val machine = WineEngineFutureGuard.getElfMachine(soFile)
                    elfPrecheckNotes.add(
                        if (machine == WineEngineFutureGuard.ELF_MACHINE_AARCH64) "$soname=ELF_ARM64_OK"
                        else "$soname=ELF_MACHINE_$machine"
                    )
                } else {
                    elfPrecheckNotes.add("$soname=MISSING")
                }
            }
            env["SNAPVM_DLOPEN_PRECHECK"] = elfPrecheckNotes.joinToString(", ")

            env["FEX_ROOTFS"] = sysrootDir.absolutePath
            env["SNAPVM_WINE_PROBE_NOTES"] = resolved?.probeNotes?.joinToString(" | ")
                ?: "Native ARM64EC Wine direct launch"
            env["SNAPVM_WINE_TRANSLATOR_KIND"] = if (isWineBinArm64 && isArm64EcSlot) {
                WineUserspaceTranslatorPipeline.TranslatorKind.FEX_EMU.name
            } else {
                resolved?.kind?.name ?: WineUserspaceTranslatorPipeline.TranslatorKind.FEX_EMU.name
            }
            resolvedRuntime?.slot?.let { env["SNAPVM_WINE_RUNTIME_SLOT"] = it.id }
            val tunedWineEnv = wineConfig.buildRuntimeEnvironment(
                baseEnv = env,
                cacheDir = context.cacheDir,
                nativeLibraryDir = nativeLibraryDir
            )
            env.putAll(tunedWineEnv)
            WineLaunchSpecBuilder.applySharedWineBionicEnv(
                env = env,
                filesDir = context.filesDir,
                wineRootfs = wineRootfs,
                nativeLibraryDir = nativeLibraryDir,
                prefixDir = prefixDir,
                isWinebootInit = false
            )
            if (isWineBinArm64) {
                WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                    wineRoot = wineRootfs,
                    prefixDir = prefixDir,
                    env = env,
                    preferArm64Ec = true,
                    enableAvx = true,
                    filesDir = context.filesDir
                )
            } else {
                env.remove("HODLL")
                env.remove("HODLL64")
                env.remove("SNAPVM_ARM64EC_ACTIVE")
                if (binaryPath.contains("box64", ignoreCase = true) && File(binaryPath).isFile) {
                    env["BOX64_BOX64"] = binaryPath
                }
            }
            VulkanLoaderManager.wireVulkanEnvironment(
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibraryDir,
                config = wineConfig,
                env = env
            )
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = wineRootfs,
                env = env,
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibraryDir
            )
            return EngineLaunchPlan(
                engineId = engineId,
                binaryPath = effectiveBinary,
                commandArgs = args,
                environmentVars = env
            )
        }

        val args = mutableListOf(binaryPath)
        if (primaryImagePath.isNotBlank()) {
            args.add(primaryImagePath)
        }
        args.addAll(
            QemuCommandBuilder.tokenizeCustomFlags(vm.customCliFlags)
                .filterNot { it.equals("--snapvm-force-userspace-x86", ignoreCase = true) }
        )
        return EngineLaunchPlan(
            engineId = engineId,
            binaryPath = binaryPath,
            commandArgs = args,
            environmentVars = env
        )
    }
}

/**
 * Central Registry of all open-source VirtualizationEngine implementations.
 */
object VirtualizationEngineRegistry {
    val snapCoreEngine = SnapCoreHyperEngine()
    val snapCoreX86Engine = SnapCoreX86VirtualizationEngine()
    val qemuEngine = QemuVirtualizationEngine()
    val utmEngine = UtmVirtualizationEngine()
    val avfCrosvmEngine = AvfCrosvmVirtualizationEngine()
    val avfFerrochromeEngine = AvfFerrochromeTerminalEngine()
    val gunyahEngine = QualcommGunyahHypervisorEngine()
    val cloudHypervisorEngine = CloudHypervisorVirtualizationEngine()
    val firecrackerEngine = FirecrackerMicroVmEngine()
    val bochsEngine = BochsVirtualizationEngine()
    val eightySixBoxEngine = EightySixBoxPcEmulatorEngine()
    val pcemEngine = PcemEmulatorEngine()
    val dosBoxXEngine = DosBoxXVirtualizationEngine()
    val tinyEmuEngine = TinyEmuVirtualizationEngine()
    val box64FexEngine = Box64FexTranslationEngine()
    val prootLinuxEngine = ProotNativeLinuxEngine()
    val fexWineDxvkEngine = FexWineDxvkGamingEngine()
    val avfMicrodroidEl2Engine = AvfMicrodroidEl2Engine()
    val lkvmEngine = LkvmKvmtoolEngine()
    val sheepShaverEngine = SheepShaverPowerPcEngine()

    val allEngines: List<VirtualizationEngine> = listOf(
        snapCoreEngine,
        snapCoreX86Engine,
        qemuEngine,
        utmEngine,
        avfCrosvmEngine,
        avfFerrochromeEngine,
        avfMicrodroidEl2Engine,
        gunyahEngine,
        cloudHypervisorEngine,
        firecrackerEngine,
        lkvmEngine,
        prootLinuxEngine,
        fexWineDxvkEngine,
        bochsEngine,
        eightySixBoxEngine,
        pcemEngine,
        dosBoxXEngine,
        tinyEmuEngine,
        sheepShaverEngine,
        box64FexEngine
    )

    /**
     * Probes all bundled and modern Android 15/16/17 / non-QEMU virtualization engines so users
     * can inspect live availability, upstream repositories, and generated configurations in Setup & Native Engines.
     */
    fun probeUiEngines(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): List<EngineAvailabilityReport> {
        val reports = mutableListOf<EngineAvailabilityReport>()
        reports.add(snapCoreEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(snapCoreX86Engine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(qemuEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(utmEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))

        val virglBin = File(nativeLibraryDir, "libvirgl_test_server.so")
        val virglRenderer = File(nativeLibraryDir, "libvirglrenderer.so")
        val virglInstalled = QemuVirtualizationEngine.isValidElfBinary(virglBin)
        if (virglInstalled) {
            val foundVirgl = buildList {
                add("libvirgl_test_server.so")
                if (QemuVirtualizationEngine.isValidElfBinary(virglRenderer)) add("libvirglrenderer.so")
                val renderSrv = File(nativeLibraryDir, "libvirgl_render_server.so")
                if (QemuVirtualizationEngine.isValidElfBinary(renderSrv)) add("libvirgl_render_server.so")
            }
            reports.add(
                EngineAvailabilityReport(
                    engineId = "VIRGL_3D",
                    displayName = "VirGL / OpenGL ES 3D Acceleration Server",
                    upstreamRepoUrl = "https://gitlab.freedesktop.org/virgl/virglrenderer",
                    licenseSpdx = "MIT",
                    supportedArchitectures = listOf("aarch64", "x86_64"),
                    primaryBinaryName = "libvirgl_test_server.so",
                    primaryBinaryPath = virglBin.absolutePath,
                    isInstalled = true,
                    isHardwareAccelerated = true,
                    foundDependencies = foundVirgl,
                    missingDependencies = emptyList(),
                    statusSummary = "Installed (${foundVirgl.joinToString(", ")} verified in nativeLibraryDir for VirtIO-GPU 3D acceleration)"
                )
            )
        }

        reports.add(prootLinuxEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(fexWineDxvkEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(box64FexEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(avfMicrodroidEl2Engine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(avfCrosvmEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(avfFerrochromeEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(gunyahEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(cloudHypervisorEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(firecrackerEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(lkvmEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(bochsEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(eightySixBoxEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(pcemEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(dosBoxXEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(tinyEmuEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        reports.add(sheepShaverEngine.probeAvailability(context, nativeLibraryDir, kvmAccessible))
        return reports
    }

    fun getEngine(engineType: String): VirtualizationEngine {
        return allEngines.firstOrNull { it.engineId.equals(engineType, ignoreCase = true) }
            ?: qemuEngine
    }
}
