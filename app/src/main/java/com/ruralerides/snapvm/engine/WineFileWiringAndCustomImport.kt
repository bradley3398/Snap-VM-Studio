package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Unified custom `.wcp` / `.so` / `.zip` / `contents.json` importer and end-to-end
 * Wine file auto-wiring + live File Wiring Inspector engine.
 *
 * All I/O executes strictly on [Dispatchers.IO] with ELF/PE architecture validation
 * and zero mocked or placeholder files.
 */
object WineFileWiringAndCustomImport {

    enum class CustomImportTarget(val id: String, val label: String) {
        AUTO_DETECT("AUTO", "Auto-Detect (.wcp / .so / .zip)"),
        WINE_VANILLA("WINE_VANILLA", "Vanilla Wine Slot (.wcp)"),
        PROTON_9_10("PROTON_9_10", "Proton 10 / 9.0 Slot (.wcp)"),
        PROTON_11_X64("PROTON_11_X64", "Proton 11 x86_64 Slot (.wcp)"),
        PROTON_11_ARM64EC("PROTON_11_ARM64EC", "Proton 11 ARM64EC Slot (.wcp)"),
        FEXCORE_TRANSLATOR("FEXCORE", "FEXCore / Box64 Translator (.wcp / .so)"),
        GPU_VULKAN_DRIVER("GPU_DRIVER", "Turnip / Vulkan Driver (.zip / .so)"),
        BIONIC_SYSROOT_SO("BIONIC_SO", "Bionic ARM64 Sysroot (.so)");

        companion object {
            val visibleUserTargets: List<CustomImportTarget> = entries.filter { it != PROTON_9_10 }
        }
    }

    enum class WiringStatus(val label: String) {
        WIRED("Wired"),
        PARTIAL("Partial"),
        MISSING("Missing")
    }

    data class WiringSubsystemCheck(
        val id: String,
        val title: String,
        val status: WiringStatus,
        val detail: String,
        val fileCount: Int,
        val suggestedAssetId: VmAssetId? = null
    )

    data class WineFileWiringReport(
        val containerName: String,
        val resolvedRuntimeLabel: String,
        val didFallback: Boolean,
        val fallbackWarning: String?,
        val wiredCount: Int,
        val totalChecks: Int,
        val checks: List<WiringSubsystemCheck>,
        val generatedAtMs: Long = System.currentTimeMillis()
    ) {
        val allHealthy: Boolean get() = wiredCount == totalChecks && totalChecks > 0
    }

    data class WineAutoWireResult(
        val runtimeSlotLabel: String,
        val didFallback: Boolean,
        val fallbackWarning: String?,
        val stagedDxDllCount: Int,
        val stagedFexDllCount: Int,
        val stagedFontCount: Int,
        val monoGeckoMirroredCount: Int,
        val turnipIcdWired: Boolean,
        val bionicLinksRepaired: Boolean,
        val logSummary: String
    )

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Classifies an incoming filename or URL into the right [CustomImportTarget] when the user
     * chooses [CustomImportTarget.AUTO_DETECT].
     */
    fun detectTargetForFileName(fileName: String): CustomImportTarget {
        val low = fileName.trim().lowercase(Locale.ROOT)
        if (low.endsWith(".so") || low.contains(".so.")) {
            return when {
                low.contains("vulkan_freedreno") || low.contains("turnip") || low.startsWith("vulkan.") ->
                    CustomImportTarget.GPU_VULKAN_DRIVER
                low.contains("box64") || low.contains("fexinterpreter") || low.contains("fex_emu") ->
                    CustomImportTarget.FEXCORE_TRANSLATOR
                else -> CustomImportTarget.BIONIC_SYSROOT_SO
            }
        }
        if (low.contains("turnip") || low.contains("adreno") || low.contains("freedreno") || low.contains("a8xx")) {
            return CustomImportTarget.GPU_VULKAN_DRIVER
        }
        if (low.contains("fexcore") || low.contains("box64") || low.contains("wowbox64") || low.contains("libarm64ecfex")) {
            return CustomImportTarget.FEXCORE_TRANSLATOR
        }
        if (low.contains("proton")) {
            return when {
                low.contains("arm64ec") || low.contains("aarch64-ec") -> CustomImportTarget.PROTON_11_ARM64EC
                low.contains("11.") || low.contains("proton-11") || low.contains("proton11") -> CustomImportTarget.PROTON_11_X64
                else -> CustomImportTarget.PROTON_9_10
            }
        }
        if (low.contains("wine") || low.endsWith(".wcp") || low.endsWith(".wcp.xz") || low.endsWith(".wcp.zst")) {
            return CustomImportTarget.WINE_VANILLA
        }
        return CustomImportTarget.BIONIC_SYSROOT_SO
    }

    /**
     * Downloads a custom `.wcp`, `.wcp.xz`, `.wcp.zst`, `.so`, `.zip`, `.tar.gz`, `.msi`, or
     * Winlator `contents.json` catalog URL directly over HTTPS on [Dispatchers.IO] and wires it
     * into the appropriate SnapVM runtime/sysroot/driver directory.
     */
    suspend fun importFromCustomUrl(
        context: Context,
        rawUrl: String,
        target: CustomImportTarget = CustomImportTarget.AUTO_DETECT,
        onProgress: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
                throw IOException("Enter a valid https:// download link (.wcp, .so, .zip, .tar.gz, .msi, or contents.json).")
            }

            var effectiveUrl = trimmed
            if (trimmed.lowercase(Locale.ROOT).endsWith(".json")) {
                onProgress("Reading live Winlator contents.json catalog...")
                effectiveUrl = resolveFirstDownloadUrlFromCatalogJson(trimmed, target)
                    ?: throw IOException("No downloadable .wcp or .so entry matched inside that contents.json feed.")
                onProgress("Resolved live package: ${effectiveUrl.substringAfterLast('/')}")
            }

            val fileName = effectiveUrl.substringAfterLast('/').substringBefore('?')
                .ifBlank { "custom_import_${System.currentTimeMillis()}.wcp" }
            val importTmpDir = File(context.cacheDir, "snapvm_custom_imports").apply { mkdirs() }
            val stagedFile = File(importTmpDir, fileName)
            try {
                onProgress("Downloading $fileName...")
                val req = Request.Builder()
                    .url(effectiveUrl)
                    .header("User-Agent", "SnapVM-Studio/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} downloading $fileName")
                    }
                    val body = resp.body ?: throw IOException("Empty response body from server")
                    FileOutputStream(stagedFile).use { out ->
                        body.byteStream().copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                if (stagedFile.length() < 128L) {
                    throw IOException("Downloaded file '$fileName' is empty or invalid (${stagedFile.length()} bytes).")
                }
                onProgress("Verifying & wiring $fileName...")
                installStagedCustomFile(
                    filesDir = context.filesDir,
                    context = context,
                    stagedFile = stagedFile,
                    fileNameHint = fileName,
                    target = target
                ).getOrThrow()
            } finally {
                runCatching { stagedFile.delete() }
            }
        }
    }

    /**
     * Imports a user-picked local `.wcp`, `.wcp.xz`, `.so`, `.zip`, `.tar.gz`, `.msi`, or `.ttf`
     * file via Android SAF URI on [Dispatchers.IO] and wires it cleanly into SnapVM.
     */
    suspend fun importFromLocalUri(
        context: Context,
        uri: Uri,
        displayNameHint: String = "",
        target: CustomImportTarget = CustomImportTarget.AUTO_DETECT,
        onProgress: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedName = displayNameHint.trim().ifBlank { queryDisplayName(context, uri) }
                .ifBlank { "local_import_${System.currentTimeMillis()}.wcp" }
            val importTmpDir = File(context.cacheDir, "snapvm_custom_imports").apply { mkdirs() }
            val stagedFile = File(importTmpDir, resolvedName.replace('/', '_'))
            try {
                onProgress("Copying $resolvedName into staging...")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(stagedFile).use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IOException("Could not open selected local file stream.")
                if (stagedFile.length() < 128L) {
                    throw IOException("Selected file '$resolvedName' is empty or unreadable.")
                }
                onProgress("Verifying & wiring $resolvedName...")
                installStagedCustomFile(
                    filesDir = context.filesDir,
                    context = context,
                    stagedFile = stagedFile,
                    fileNameHint = resolvedName,
                    target = target
                ).getOrThrow()
            } finally {
                runCatching { stagedFile.delete() }
            }
        }
    }

    /**
     * Routes a staged file on disk into its validated SnapVM destination directory, creating
     * required symlinks and updating version metadata. Publicly testable without Android Context.
     */
    fun installStagedCustomFile(
        filesDir: File,
        context: Context?,
        stagedFile: File,
        fileNameHint: String,
        target: CustomImportTarget = CustomImportTarget.AUTO_DETECT
    ): Result<String> = runCatching {
        val cleanName = fileNameHint.trim().ifBlank { stagedFile.name }
        val low = cleanName.lowercase(Locale.ROOT)

        // Direct .msi -> Wine Mono or Gecko
        if (low.endsWith(".msi")) {
            val subDir = if (low.contains("mono")) "wine_rootfs/share/wine/mono" else "wine_rootfs/share/wine/gecko"
            val destDir = File(filesDir, subDir).apply { mkdirs() }
            val dest = File(destDir, cleanName)
            stagedFile.copyTo(dest, overwrite = true)
            WineMonoGeckoProvisioner.deployMonoAndGecko(filesDir)
            return@runCatching "Wired ${if (low.contains("mono")) "Wine Mono" else "Wine Gecko"} MSI ($cleanName) into share/wine."
        }

        // Direct .ttf / .otf -> Core Windows Fonts
        if (low.endsWith(".ttf") || low.endsWith(".otf")) {
            val fontsDir = File(filesDir, "wine_core_fonts").apply { mkdirs() }
            val sysFonts = File(filesDir, "bionic_arm64_sysroot/usr/share/fonts").apply { mkdirs() }
            stagedFile.copyTo(File(fontsDir, cleanName), overwrite = true)
            stagedFile.copyTo(File(sysFonts, cleanName), overwrite = true)
            return@runCatching "Wired font '$cleanName' into Core Windows Fonts & Fontconfig."
        }

        val resolvedTarget = if (target == CustomImportTarget.AUTO_DETECT) {
            detectTargetForFileName(cleanName)
        } else {
            target
        }

        when (resolvedTarget) {
            CustomImportTarget.BIONIC_SYSROOT_SO -> {
                val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
                if (low.endsWith(".so") || low.contains(".so.")) {
                    val elfMachine = WineEngineFutureGuard.getElfMachine(stagedFile)
                    if (elfMachine > 0 && elfMachine != WineEngineFutureGuard.ELF_MACHINE_AARCH64) {
                        throw IOException("Rejected '$cleanName': expected ARM64 Bionic .so (ELF AArch64), got machine 0x${elfMachine.toString(16)}.")
                    }
                    val dest = File(sysLib, cleanName)
                    stagedFile.copyTo(dest, overwrite = true)
                    dest.setExecutable(true)
                    createSonameAliases(sysLib, dest)
                    "Wired ARM64 Bionic library '$cleanName' into bionic_arm64_sysroot/usr/lib."
                } else {
                    val tmpOut = File(filesDir, "tmp_bionic_so_import_${System.currentTimeMillis()}").apply { mkdirs() }
                    try {
                        VmAssetDownloadManager.unpackArchiveToDirectory(stagedFile, tmpOut)
                        var copied = 0
                        tmpOut.walkTopDown().filter { it.isFile && (it.name.endsWith(".so") || it.name.contains(".so.")) }.forEach { so ->
                            val m = WineEngineFutureGuard.getElfMachine(so)
                            if (m <= 0 || m == WineEngineFutureGuard.ELF_MACHINE_AARCH64) {
                                val dest = File(sysLib, so.name)
                                so.copyTo(dest, overwrite = true)
                                dest.setExecutable(true)
                                createSonameAliases(sysLib, dest)
                                copied++
                            }
                        }
                        if (copied == 0) {
                            throw IOException("No ARM64 Bionic .so libraries found inside '$cleanName'.")
                        }
                        "Extracted & wired $copied ARM64 Bionic .so library file(s) from '$cleanName'."
                    } finally {
                        runCatching { tmpOut.deleteRecursively() }
                    }
                }
            }

            CustomImportTarget.GPU_VULKAN_DRIVER -> {
                val isA8xx = low.contains("a8xx") || low.contains("830") || low.contains("8xx")
                val outDir = File(filesDir, if (isA8xx) "wine_turnip_a8xx" else "wine_turnip_vk").apply { mkdirs() }
                if (low.endsWith(".so")) {
                    val dest = File(outDir, cleanName)
                    stagedFile.copyTo(dest, overwrite = true)
                    dest.setExecutable(true)
                    TurnipDriverManager.writeFreedrenoIcdJson(outDir, dest)
                    val driverDir = File(TurnipDriverManager.gpuDriversRootDir(filesDir), if (isA8xx) "turnip_a8xx_pack" else "turnip_adreno_pack").apply { mkdirs() }
                    dest.copyTo(File(driverDir, dest.name), overwrite = true)
                    TurnipDriverManager.writeFreedrenoIcdJson(driverDir, File(driverDir, dest.name))
                    "Wired Vulkan GPU driver '${dest.name}' + ICD JSON (${if (isA8xx) "Turnip A8xx" else "Turnip Vulkan"})."
                } else {
                    if (low.endsWith(".zip")) {
                        runCatching { TurnipDriverManager.importAdrenoToolsZipFile(filesDir, stagedFile, cleanName) }
                    }
                    VmAssetDownloadManager.unpackArchiveToDirectory(stagedFile, outDir)
                    val soFiles = outDir.walkTopDown().filter { it.isFile && it.name.endsWith(".so", ignoreCase = true) }.toList()
                    val primarySo = soFiles.firstOrNull { it.name.startsWith("libvulkan_freedreno") }
                        ?: soFiles.firstOrNull { it.name.startsWith("vulkan.") }
                        ?: soFiles.firstOrNull()
                        ?: throw IOException("No Vulkan .so driver found inside '$cleanName'.")
                    TurnipDriverManager.writeFreedrenoIcdJson(outDir, primarySo)
                    val driverDir = File(TurnipDriverManager.gpuDriversRootDir(filesDir), if (isA8xx) "turnip_a8xx_pack" else "turnip_adreno_pack").apply { mkdirs() }
                    primarySo.copyTo(File(driverDir, primarySo.name), overwrite = true)
                    TurnipDriverManager.writeFreedrenoIcdJson(driverDir, File(driverDir, primarySo.name))
                    "Extracted & wired Vulkan driver '${primarySo.name}' + ICD JSON from '$cleanName'."
                }
            }

            CustomImportTarget.FEXCORE_TRANSLATOR -> {
                val fexDir = File(filesDir, "wine_fexcore_dlls").apply { mkdirs() }
                val sys32Out = File(fexDir, "system32").apply { mkdirs() }
                val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
                val enginesDir = File(filesDir, "engines").apply { mkdirs() }
                var dllCount = 0
                var soCount = 0
                if (low.endsWith(".so")) {
                    val destName = when {
                        low.contains("box64") -> "libbox64.so"
                        low.contains("fexinterpreter") || low.contains("fex_emu") -> "libFEXInterpreter.so"
                        else -> cleanName
                    }
                    val dest = if (destName == "libbox64.so" || destName == "libFEXInterpreter.so") {
                        File(enginesDir, destName)
                    } else {
                        File(sysLib, destName)
                    }
                    stagedFile.copyTo(dest, overwrite = true)
                    dest.setExecutable(true)
                    soCount++
                } else {
                    VmAssetDownloadManager.unpackArchiveToDirectory(stagedFile, fexDir)
                    fexDir.walkTopDown().filter { it.isFile }.forEach { f ->
                        val fn = f.name.lowercase(Locale.ROOT)
                        when {
                            fn.endsWith(".dll") -> {
                                if (f.parentFile != sys32Out) runCatching { f.copyTo(File(sys32Out, f.name), overwrite = true) }
                                dllCount++
                            }
                            fn.endsWith(".so") && WineEngineFutureGuard.getElfMachine(f) == WineEngineFutureGuard.ELF_MACHINE_AARCH64 -> {
                                val dest = if (fn.contains("box64")) File(enginesDir, "libbox64.so")
                                else if (fn.contains("fexinterpreter") || fn.contains("fex_emu")) File(enginesDir, "libFEXInterpreter.so")
                                else File(sysLib, f.name)
                                f.copyTo(dest, overwrite = true)
                                dest.setExecutable(true)
                                soCount++
                            }
                        }
                    }
                    val boxRes = VmAssetDownloadManager.extractTranslatorBinaryToEngines(
                        filesDir,
                        if (low.contains("box64")) VmAssetId.BOX64_ARM64_BINARY else VmAssetId.FEX_EMU_ARM64_BINARY,
                        stagedFile
                    )
                    if (boxRes.isSuccess) soCount++
                }
                if (dllCount == 0 && soCount == 0) {
                    throw IOException("No FEXCore/Box64 .so or .dll binaries found inside '$cleanName'.")
                }
                "Wired FEXCore/Box64 package '$cleanName' ($dllCount DLL(s), $soCount ARM64 .so binary/lib(s))."
            }

            CustomImportTarget.WINE_VANILLA,
            CustomImportTarget.PROTON_9_10,
            CustomImportTarget.PROTON_11_X64,
            CustomImportTarget.PROTON_11_ARM64EC,
            CustomImportTarget.AUTO_DETECT -> {
                val slot = when (resolvedTarget) {
                    CustomImportTarget.PROTON_9_10 -> BionicWineRuntimeOption.PROTON_9_0
                    CustomImportTarget.PROTON_11_X64 -> BionicWineRuntimeOption.PROTON_11_X64
                    CustomImportTarget.PROTON_11_ARM64EC -> BionicWineRuntimeOption.PROTON_11_ARM64EC
                    else -> BionicWineRuntimeOption.VANILLA_WINE
                }
                val targetDir = Box64WineRootfsHelper.runtimeDir(filesDir, slot)
                val stagingDir = File(File(filesDir, "wine_rootfs"), "${slot.dirName}.import_staging")
                runCatching { stagingDir.deleteRecursively() }
                stagingDir.mkdirs()
                try {
                    VmAssetDownloadManager.unpackArchiveToDirectory(stagedFile, stagingDir)
                    val resolvedRoot = findNestedWineRoot(stagingDir)
                        ?: throw IOException("No valid Wine/Proton binaries (bin/wine) found inside '$cleanName'.")
                    val glibcErr = WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(resolvedRoot)
                    if (glibcErr != null) {
                        throw IOException("Rejected desktop glibc Wine archive '$cleanName': $glibcErr")
                    }
                    runCatching { targetDir.deleteRecursively() }
                    targetDir.mkdirs()
                    resolvedRoot.copyRecursively(targetDir, overwrite = true)
                    File(targetDir, "bin").listFiles()?.forEach { it.setExecutable(true) }
                    val label = cleanName
                        .removeSuffix(".wcp.xz")
                        .removeSuffix(".wcp.zst")
                        .removeSuffix(".wcp")
                        .removeSuffix(".tar.xz")
                        .removeSuffix(".tar.gz")
                    if (context != null) {
                        Box64WineRootfsHelper.setInstalledVersionLabel(context, slot, label)
                        Box64WineRootfsHelper.setSelectedBionicRuntime(context, slot, explicitUserChoice = true)
                    }
                    "Installed & activated '$label' into ${slot.label}."
                } finally {
                    runCatching { stagingDir.deleteRecursively() }
                }
            }
        }
    }

    /**
     * Auto-wires ALL installed SnapVM Wine packs into a container prefix & runtime rootfs:
     * - Matching DirectX DLLs (`DXVK_SAREK`, `DXVK_GPLASYNC`, `DXVK_STANDARD`, `VKD3D_PROTON`, `D7VK`, `CNC_DDRAW`, `NVAPI`, `OpenAL`)
     * - FEXCore ARM64EC / WoW64 PE DLLs & ARM64 Unix `.so` libraries
     * - Wine Mono + 64-bit & 32-bit Wine Gecko MSIs mirrored into the active runtime slot
     * - Core Windows Fonts into `drive_c/windows/Fonts` & Fontconfig
     * - Turnip A8xx / A7xx Vulkan ICD JSON + Bionic ARM64 `.so` soname symlink repair
     *
     * Never writes `system.reg` unless [WineEngineFutureGuard.hasHealthyWin64SystemReg] passes.
     */
    fun autoWireAllWineFilesForContainer(
        filesDir: File,
        nativeLibraryDir: String,
        prefixDir: File,
        config: WineContainerConfig,
        resolvedRuntime: Box64WineRootfsHelper.ResolvedContainerRuntime?,
        gpuFamilyOverride: AdrenoGpuFamily? = null
    ): WineAutoWireResult {
        prefixDir.mkdirs()
        val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }

        // 1. DirectX DLL staging matched to container's dxWrapper
        var stagedDx = 0
        when (config.dxWrapper) {
            WineDxWrapperOption.DXVK_SAREK -> {
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_sarek"), prefixDir)
                if (stagedDx == 0) {
                    stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_legacy"), prefixDir)
                }
                if (stagedDx == 0) {
                    stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                }
            }
            WineDxWrapperOption.DXVK_GPLASYNC -> {
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_gplasync"), prefixDir)
                if (stagedDx == 0) {
                    stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                }
                if (File(filesDir, "wine_vkd3d").isDirectory) {
                    val skips = if (stagedDx > 0) setOf("dxgi.dll") else emptySet()
                    stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_vkd3d"), prefixDir, skips)
                }
            }
            WineDxWrapperOption.DXVK_STANDARD -> {
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                if (File(filesDir, "wine_vkd3d").isDirectory) {
                    val skips = if (stagedDx > 0) setOf("dxgi.dll") else emptySet()
                    stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_vkd3d"), prefixDir, skips)
                }
            }
            WineDxWrapperOption.VKD3D_PROTON -> {
                val dxvkStaged = WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_gplasync"), prefixDir)
                    .takeIf { it > 0 } ?: WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                stagedDx += dxvkStaged
                val skips = if (dxvkStaged > 0) setOf("dxgi.dll") else emptySet()
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_vkd3d"), prefixDir, skips)
            }
            WineDxWrapperOption.CNC_DDRAW,
            WineDxWrapperOption.DGVOODOO2_WRAPPER -> {
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_d7vk"), prefixDir)
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_d8vk_ddraw"), prefixDir)
            }
            WineDxWrapperOption.WINED3D_VULKAN,
            WineDxWrapperOption.WINED3D_OPENGL -> Unit
        }
        // Fallback to any installed DXVK pack if wrapper-specific staging staged 0 DLLs
        if (stagedDx == 0 && config.dxWrapper != WineDxWrapperOption.WINED3D_OPENGL && config.dxWrapper != WineDxWrapperOption.WINED3D_VULKAN) {
            val fallbackDxDirs = listOf("wine_dxvk_gplasync", "wine_dxvk_sarek", "wine_dxvk", "wine_dxvk_legacy", "wine_vkd3d", "wine_d7vk", "wine_d8vk_ddraw")
            fallbackDxDirs.forEach { name ->
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, name), prefixDir)
            }
        }
        // Stage D7VK automatically when installed and container uses DXVK-Sarek or custom ddraw/d3d7 overrides
        val wantsD7vk = config.dxWrapper == WineDxWrapperOption.DXVK_SAREK ||
            config.customDllOverrides.keys.any { it.equals("ddraw", true) || it.equals("d3d7", true) }
        if (wantsD7vk && File(filesDir, "wine_d7vk").isDirectory) {
            stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_d7vk"), prefixDir, setOf("dxgi.dll"))
        }
        // Stage NVAPI, D3DCompiler, VC++ runtime & OpenAL/FAudio support packs when installed
        listOf("wine_dxvk_nvapi", "wine_d3dcompiler", "wine_vcredist", "vcredist", "wine_faudio_openal", "wine_openal").forEach { dirName ->
            val dir = File(filesDir, dirName)
            if (dir.isDirectory) {
                stagedDx += WineFixesAndDxToolkit.deployPackDllsIntoPrefix(dir, prefixDir)
            }
        }

        // 2. Stage FEXCore ARM64EC / WoW64 PE DLLs + companion ARM64 .so libraries ONLY when ARM64EC/FEX is active;
        //    when switching back to Box64 or Vanilla Wine (x86_64 ELF 0x3E), clear stale FEX unixlibs/DLLs cleanly.
        var stagedFex = 0
        val fexPackDir = File(filesDir, "wine_fexcore_dlls")
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        val runtimeRoot = resolvedRuntime?.rootfsDir
        val runtimeWineBin = runtimeRoot?.let { WineEngineFutureGuard.resolveWineBinary(it) }
        val runtimeMachine = runtimeWineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
        val wantsFexArm64Ec = when {
            config.translatorEngine == WineTranslatorOption.FEX_EMU -> runtimeMachine != WineEngineFutureGuard.ELF_MACHINE_X86_64
            config.translatorEngine == WineTranslatorOption.BOX64 -> false
            runtimeMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64 -> true
            runtimeMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64 -> false
            else -> resolvedRuntime?.slot == BionicWineRuntimeOption.PROTON_11_ARM64EC
        }
        if (wantsFexArm64Ec && fexPackDir.isDirectory) {
            fexPackDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val fn = f.name.lowercase(Locale.ROOT)
                when {
                    fn.endsWith(".dll") && (fn.contains("fex") || fn.contains("arm64ec") || fn.contains("wow64")) -> {
                        val dest = File(sys32, f.name)
                        if (ProtonRuntimeAuditor.installDllSymlinkSafe(f, dest)) {
                            stagedFex++
                        }
                        if (fn.contains("wow64")) {
                            ProtonRuntimeAuditor.installDllSymlinkSafe(f, File(syswow64, f.name))
                        }
                    }
                    fn.endsWith(".so") && WineEngineFutureGuard.getElfMachine(f) == WineEngineFutureGuard.ELF_MACHINE_AARCH64 -> {
                        sysLib.mkdirs()
                        val dest = File(sysLib, f.name)
                        if (!dest.exists() || dest.length() != f.length()) {
                            runCatching {
                                f.copyTo(dest, overwrite = true)
                                dest.setExecutable(true)
                                stagedFex++
                            }
                        }
                    }
                }
            }
        } else if (!wantsFexArm64Ec) {
            WineEngineFutureGuard.clearStaleFexUnixLibsAndDlls(
                filesDir = filesDir,
                prefixDir = prefixDir,
                wineRoot = runtimeRoot
            )
        }

        // 3. Wire Core Windows Fonts into prefix drive_c/windows/Fonts & sysroot
        var stagedFonts = 0
        val coreFontsDir = File(filesDir, "wine_core_fonts")
        if (coreFontsDir.isDirectory) {
            val winFontsDir = File(prefixDir, "drive_c/windows/Fonts").apply { mkdirs() }
            val sysFontsDir = File(filesDir, "bionic_arm64_sysroot/usr/share/fonts").apply { mkdirs() }
            coreFontsDir.walkTopDown()
                .filter { it.isFile && (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true)) && it.length() > 1024L }
                .forEach { font ->
                    val destWin = File(winFontsDir, font.name)
                    if (!destWin.exists() || destWin.length() != font.length()) {
                        runCatching {
                            font.copyTo(destWin, overwrite = true)
                            stagedFonts++
                        }
                    }
                    val destSys = File(sysFontsDir, font.name)
                    if (!destSys.exists()) {
                        runCatching { font.copyTo(destSys, overwrite = true) }
                    }
                }
        }

        // 4. Wire Wine Mono & Gecko (x64 + x86) into shared dir AND active runtime slot
        var monoGeckoCount = 0
        runCatching {
            val deploy = WineMonoGeckoProvisioner.deployMonoAndGecko(filesDir, prefixDir)
            if (deploy.monoReady) monoGeckoCount++
            if (deploy.geckoReady) monoGeckoCount++
        }
        val activeRootfs = resolvedRuntime?.rootfsDir
        if (activeRootfs != null && activeRootfs.isDirectory) {
            listOf("mono", "gecko").forEach { sub ->
                val sharedSub = File(filesDir, "wine_rootfs/share/wine/$sub")
                val slotSub = File(activeRootfs, "share/wine/$sub")
                if (sharedSub.isDirectory) {
                    slotSub.mkdirs()
                    sharedSub.listFiles()?.filter { it.isFile && it.name.endsWith(".msi", true) && it.length() > 1024L }?.forEach { msi ->
                        val dest = File(slotSub, msi.name)
                        if (!dest.exists() || dest.length() != msi.length()) {
                            runCatching {
                                msi.copyTo(dest, overwrite = true)
                                monoGeckoCount++
                            }
                        }
                    }
                }
            }
        }

        // 5. Verify Turnip A8xx / A7xx ICD JSON wiring ONLY on Turnip-capable Adreno GPUs
        var turnipWired = false
        val effectiveGpuFamily = gpuFamilyOverride ?: VulkanDriverManager.probeHostGpu(allowEglProbe = false).family
        val nonTurnipDriverSelected = config.graphicsDriver in setOf(
            WineGraphicsDriverOption.MALI_PANVK_ZINK,
            WineGraphicsDriverOption.VORTEK_UNIVERSAL,
            WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN,
            WineGraphicsDriverOption.ADRENO_PROPRIETARY_VK,
            WineGraphicsDriverOption.VIRGL_OPENGL,
            WineGraphicsDriverOption.LLVMPIPE_CPU
        )
        if (effectiveGpuFamily.supportsTurnip && !nonTurnipDriverSelected) {
            listOf("wine_turnip_a8xx" to "turnip_a8xx_pack", "wine_turnip_vk" to "turnip_adreno_pack").forEach { (dirName, packId) ->
                val dir = File(filesDir, dirName)
                if (dir.isDirectory) {
                    val primarySo = dir.walkTopDown().firstOrNull { it.isFile && it.name.endsWith(".so", true) }
                    if (primarySo != null) {
                        runCatching {
                            TurnipDriverManager.writeFreedrenoIcdJson(dir, primarySo)
                            val gpuDir = File(TurnipDriverManager.gpuDriversRootDir(filesDir), packId).apply { mkdirs() }
                            val targetSo = File(gpuDir, primarySo.name)
                            if (!targetSo.exists() || targetSo.length() != primarySo.length()) {
                                primarySo.copyTo(targetSo, overwrite = true)
                            }
                            TurnipDriverManager.writeFreedrenoIcdJson(gpuDir, targetSo)
                            turnipWired = true
                        }
                    }
                }
            }
        }

        // 6. Repair Bionic ARM64 .so links if sysroot present
        val linksRepaired = if (sysLib.isDirectory) {
            runCatching { WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(filesDir, nativeLibraryDir) }.getOrDefault(false)
        } else {
            false
        }

        val slotLabel = resolvedRuntime?.slot?.label ?: "None"
        val logSummary = "[WINE-AUTO-WIRE] slot=$slotLabel | dxDlls=$stagedDx | fex=$stagedFex | fonts=$stagedFonts | monoGecko=$monoGeckoCount | turnipIcd=$turnipWired | bionicLinks=$linksRepaired"
        return WineAutoWireResult(
            runtimeSlotLabel = slotLabel,
            didFallback = resolvedRuntime?.didFallback == true,
            fallbackWarning = resolvedRuntime?.warningMessage,
            stagedDxDllCount = stagedDx,
            stagedFexDllCount = stagedFex,
            stagedFontCount = stagedFonts,
            monoGeckoMirroredCount = monoGeckoCount,
            turnipIcdWired = turnipWired,
            bionicLinksRepaired = linksRepaired,
            logSummary = logSummary
        )
    }

    /**
     * Live real-disk audit of every Wine file subsystem for the **Wine File Wiring Inspector**.
     */
    fun auditWineFileWiring(
        filesDir: File,
        nativeLibraryDir: String,
        prefixDir: File?,
        config: WineContainerConfig?,
        globalSelectedSlot: BionicWineRuntimeOption = BionicWineRuntimeOption.PROTON_11_X64,
        installedVersionLabelProvider: (BionicWineRuntimeOption) -> String? = { null }
    ): WineFileWiringReport {
        val resolved = Box64WineRootfsHelper.resolveRuntimeForContainer(
            filesDir = filesDir,
            pinnedRuntimeId = config?.preferredBionicRuntime,
            globalSelectedSlot = globalSelectedSlot,
            pinnedVersionLabel = config?.preferredRuntimeVersionLabel
        )
        val checks = mutableListOf<WiringSubsystemCheck>()

        // 1. Active Wine / Proton Runtime ELF
        val runtimeLabel = if (resolved != null) {
            val ver = installedVersionLabelProvider(resolved.slot)?.takeIf { it.isNotBlank() }
                ?: ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(resolved.rootfsDir)
            if (resolved.didFallback) "${resolved.slot.label} ($ver • Fallback)" else "${resolved.slot.label} ($ver)"
        } else {
            "Not Installed"
        }
        val runtimeAsset = when (config?.resolvedPinnedRuntimeOption() ?: globalSelectedSlot) {
            BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
            BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
            BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
            BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
        }
        checks += WiringSubsystemCheck(
            id = "runtime_elf",
            title = "Wine / Proton Runtime (.wcp)",
            status = when {
                resolved == null -> WiringStatus.MISSING
                resolved.didFallback -> WiringStatus.PARTIAL
                else -> WiringStatus.WIRED
            },
            detail = resolved?.warningMessage ?: if (resolved != null) runtimeLabel else "Download Vanilla Wine or Proton .wcp",
            fileCount = if (resolved != null) 1 else 0,
            suggestedAssetId = if (resolved == null || resolved.didFallback) runtimeAsset else null
        )

        // 2. Translator (Box64 / FEXCore ARM64EC)
        val (boxPath, hasBox) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, filesDir, "libbox64.so")
        val (fexPath, hasFex) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, filesDir, "libFEXInterpreter.so")
        val boxReady = hasBox && ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(boxPath)
        val fexReady = hasFex && ExternalEngineBinaryLocator.isRunnableAndroidArm64Executable(fexPath)
        val fexDllCount = File(filesDir, "wine_fexcore_dlls").takeIf { it.isDirectory }
            ?.walkTopDown()?.count { it.isFile && (it.name.endsWith(".dll", true) || it.name.endsWith(".so", true)) } ?: 0
        val needsArm64EcFex = resolved?.slot == BionicWineRuntimeOption.PROTON_11_ARM64EC
        val translatorStatus = when {
            needsArm64EcFex && (fexReady || fexDllCount > 0) -> WiringStatus.WIRED
            !needsArm64EcFex && boxReady -> WiringStatus.WIRED
            boxReady || fexReady || fexDllCount > 0 -> WiringStatus.PARTIAL
            else -> WiringStatus.MISSING
        }
        checks += WiringSubsystemCheck(
            id = "translator",
            title = "CPU Translator (Box64 / FEXCore)",
            status = translatorStatus,
            detail = buildList {
                if (boxReady) add("Box64 OK")
                if (fexReady) add("FEX-Emu OK")
                if (fexDllCount > 0) add("FEXCore DLLs ($fexDllCount)")
            }.ifEmpty { listOf("No ARM64 translator binary wired") }.joinToString(" • "),
            fileCount = (if (boxReady) 1 else 0) + (if (fexReady) 1 else 0) + fexDllCount,
            suggestedAssetId = if (needsArm64EcFex && fexDllCount == 0) VmAssetId.FEXCORE_ARM64EC_DLL_PACK
            else if (!boxReady) VmAssetId.BOX64_ARM64_BINARY else null
        )

        // 3. Bionic ARM64 .so Sysroot
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        val soCount = sysLib.listFiles()?.count { it.name.endsWith(".so") || it.name.contains(".so.") } ?: 0
        val coreSoPresent = listOf("libX11.so.6", "libfreetype.so.6", "libfontconfig.so.1", "libpng16.so.16")
            .count { File(sysLib, it).exists() || Files.isSymbolicLink(File(sysLib, it).toPath()) }
        checks += WiringSubsystemCheck(
            id = "bionic_so",
            title = "Bionic ARM64 .so Sysroot (X11/Fonts/GL)",
            status = when {
                coreSoPresent == 4 && soCount >= 20 -> WiringStatus.WIRED
                soCount > 0 -> WiringStatus.PARTIAL
                else -> WiringStatus.MISSING
            },
            detail = "$soCount .so files wired ($coreSoPresent/4 core X11/Font links)",
            fileCount = soCount,
            suggestedAssetId = if (coreSoPresent < 4 || soCount < 20) VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64 else null
        )

        // 4. TLS, Audio & GStreamer .so Libraries
        val mediaTlsChecks = listOf("libgnutls.so.30", "libpulse.so.0", "libasound.so.2", "libopenal.so.1", "libgstreamer-1.0.so.0")
        val mediaTlsHit = mediaTlsChecks.count { name ->
            val f = File(sysLib, name)
            f.exists() || Files.isSymbolicLink(f.toPath())
        }
        checks += WiringSubsystemCheck(
            id = "tls_audio_media_so",
            title = "TLS, Audio & GStreamer .so Libs",
            status = when {
                mediaTlsHit >= 4 -> WiringStatus.WIRED
                mediaTlsHit >= 1 -> WiringStatus.PARTIAL
                else -> WiringStatus.MISSING
            },
            detail = "$mediaTlsHit/${mediaTlsChecks.size} core TLS/Pulse/ALSA/OpenAL/GStreamer .so wired",
            fileCount = mediaTlsHit,
            suggestedAssetId = if (mediaTlsHit < 4) VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64 else null
        )

        // 5. GPU Vulkan / Turnip A7xx-A8xx & Zink .so
        val hasTurnipA8 = File(filesDir, "wine_turnip_a8xx").let { d -> d.isDirectory && d.walkTopDown().any { it.name.endsWith(".so", true) } }
        val hasTurnip = File(filesDir, "wine_turnip_vk").let { d -> d.isDirectory && d.walkTopDown().any { it.name.endsWith(".so", true) } }
        val hasKhronos = VulkanLoaderManager.findKhronosLoader(filesDir) != null
        val hasZink = File(filesDir, "wine_zink_mesa").let { d -> d.isDirectory && d.walkTopDown().any { it.isFile && it.length() > 1024L } }
        val gpuCount = listOf(hasTurnipA8, hasTurnip, hasKhronos, hasZink).count { it }
        checks += WiringSubsystemCheck(
            id = "gpu_so",
            title = "GPU Vulkan / Turnip A7xx-A8xx & Zink",
            status = when {
                (hasTurnipA8 || hasTurnip) && hasKhronos -> WiringStatus.WIRED
                gpuCount > 0 -> WiringStatus.PARTIAL
                else -> WiringStatus.MISSING
            },
            detail = buildList {
                if (hasTurnipA8) add("Turnip A8xx")
                if (hasTurnip) add("Turnip Vulkan")
                if (hasKhronos) add("Khronos Loader")
                if (hasZink) add("Mesa Zink")
            }.ifEmpty { listOf("Using system Vulkan/OpenGL fallback") }.joinToString(" • "),
            fileCount = gpuCount,
            suggestedAssetId = if (!hasTurnipA8 && !hasTurnip) VmAssetId.TURNIP_MESA_VK_PACK else null
        )

        // 6. DirectX Wrappers (DXVK / Sarek / VKD3D / D7VK)
        val dxDirs = listOf("wine_dxvk_gplasync", "wine_dxvk_sarek", "wine_dxvk", "wine_dxvk_legacy", "wine_vkd3d", "wine_d7vk", "wine_d8vk_ddraw")
        val installedDxPacks = dxDirs.count { name ->
            File(filesDir, name).let { d -> d.isDirectory && d.walkTopDown().any { it.isFile && it.name.endsWith(".dll", true) } }
        }
        val isWineD3d = config?.dxWrapper == WineDxWrapperOption.WINED3D_OPENGL ||
            config?.dxWrapper == WineDxWrapperOption.WINED3D_VULKAN
        val coreDxNames = listOf("d3d9.dll", "d3d11.dll", "dxgi.dll", "d3d12.dll", "ddraw.dll")
        val s32 = prefixDir?.let { File(it, "drive_c/windows/system32") }
        val swow = prefixDir?.let { File(it, "drive_c/windows/syswow64") }
        val hasWindowsDir = prefixDir != null && prefixDir.isDirectory &&
            (File(prefixDir, "drive_c/windows").isDirectory || File(prefixDir, "drive_c").isDirectory)

        var prefixDxCount = if (hasWindowsDir) {
            coreDxNames.count { name ->
                (s32 != null && File(s32, name).exists()) || (swow != null && File(swow, name).exists())
            }
        } else 0

        // Auto-stage installed DirectX wrappers into prefix when prefix exists but has 0 staged DX DLLs
        if (prefixDir != null && prefixDir.isDirectory && prefixDxCount == 0 && installedDxPacks >= 1 && !isWineD3d) {
            runCatching {
                val effectiveWrapper = config?.dxWrapper ?: WineDxWrapperOption.DXVK_GPLASYNC
                when (effectiveWrapper) {
                    WineDxWrapperOption.DXVK_SAREK -> {
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_sarek"), prefixDir)
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_legacy"), prefixDir)
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                    }
                    WineDxWrapperOption.DXVK_GPLASYNC -> {
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_gplasync"), prefixDir)
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                    }
                    WineDxWrapperOption.DXVK_STANDARD -> {
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                    }
                    WineDxWrapperOption.VKD3D_PROTON -> {
                        val c1 = WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_gplasync"), prefixDir)
                        if (c1 == 0) {
                            WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk"), prefixDir)
                        }
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_vkd3d"), prefixDir)
                    }
                    WineDxWrapperOption.CNC_DDRAW,
                    WineDxWrapperOption.DGVOODOO2_WRAPPER -> {
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_d7vk"), prefixDir)
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_d8vk_ddraw"), prefixDir)
                    }
                    else -> Unit
                }
                val stagedCheck = coreDxNames.count { name ->
                    (s32 != null && File(s32, name).exists()) || (swow != null && File(swow, name).exists())
                }
                if (stagedCheck == 0) {
                    dxDirs.forEach { name ->
                        WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, name), prefixDir)
                    }
                }
                if (File(filesDir, "wine_d7vk").isDirectory) {
                    WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_d7vk"), prefixDir)
                }
                if (File(filesDir, "wine_dxvk_nvapi").isDirectory) {
                    WineFixesAndDxToolkit.deployPackDllsIntoPrefix(File(filesDir, "wine_dxvk_nvapi"), prefixDir)
                }
            }
            prefixDxCount = coreDxNames.count { name ->
                (s32 != null && File(s32, name).exists()) || (swow != null && File(swow, name).exists())
            }
        }

        val dxStatus = when {
            isWineD3d -> WiringStatus.WIRED
            installedDxPacks >= 1 && (prefixDir == null || !hasWindowsDir || prefixDxCount >= 1) -> WiringStatus.WIRED
            installedDxPacks >= 1 -> WiringStatus.PARTIAL
            else -> WiringStatus.MISSING
        }
        val dxDetail = when {
            isWineD3d -> "$installedDxPacks pack(s) installed • WineD3D native route active"
            prefixDir != null && hasWindowsDir -> "$installedDxPacks pack(s) installed • $prefixDxCount core DX DLL(s) staged in prefix"
            prefixDir != null && !hasWindowsDir -> "$installedDxPacks pack(s) installed • Auto-stages into prefix on first launch"
            else -> "$installedDxPacks pack(s) installed"
        }

        checks += WiringSubsystemCheck(
            id = "dx_wrappers",
            title = "DirectX Wrappers (DXVK / Sarek / VKD3D / D7VK)",
            status = dxStatus,
            detail = dxDetail,
            fileCount = installedDxPacks,
            suggestedAssetId = if (installedDxPacks == 0) {
                if (config?.dxWrapper == WineDxWrapperOption.DXVK_SAREK) VmAssetId.DXVK_SAREK_PACK else VmAssetId.DXVK_GPLASYNC_PACK
            } else null
        )

        // 7. Wine Mono & Gecko (x64 + x86)
        val hasMono = File(filesDir, "wine_rootfs/share/wine/mono").listFiles()?.any { it.name.endsWith(".msi", true) && it.length() > 1024L } == true
        val hasGecko64 = File(filesDir, "wine_rootfs/share/wine/gecko").listFiles()?.any { it.name.endsWith(".msi", true) && it.name.contains("x86_64", true) && it.length() > 1024L } == true
        val hasGecko32 = File(filesDir, "wine_rootfs/share/wine/gecko").listFiles()?.any { it.name.endsWith(".msi", true) && !it.name.contains("x86_64", true) && it.length() > 1024L } == true
        val mgCount = listOf(hasMono, hasGecko64, hasGecko32).count { it }
        checks += WiringSubsystemCheck(
            id = "mono_gecko",
            title = "Wine Mono (.NET) & Gecko (x64 + x86)",
            status = when (mgCount) {
                3 -> WiringStatus.WIRED
                1, 2 -> WiringStatus.PARTIAL
                else -> WiringStatus.MISSING
            },
            detail = listOf(
                if (hasMono) "Mono OK" else "Mono missing",
                if (hasGecko64) "Gecko x64 OK" else "Gecko x64 missing",
                if (hasGecko32) "Gecko x86 OK" else "Gecko x86 missing"
            ).joinToString(" • "),
            fileCount = mgCount,
            suggestedAssetId = when {
                !hasMono -> VmAssetId.WINE_MONO_PACKAGE
                !hasGecko64 -> VmAssetId.WINE_GECKO_PACKAGE
                !hasGecko32 -> VmAssetId.WINE_GECKO_X86_PACKAGE
                else -> null
            }
        )

        // 8. Core Windows Fonts & Prefix Drives
        val fontCount = File(filesDir, "wine_core_fonts").takeIf { it.isDirectory }
            ?.walkTopDown()?.count { it.isFile && (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true)) } ?: 0
        val hasDriveC = prefixDir == null || File(prefixDir, "dosdevices/c:").exists() || Files.isSymbolicLink(File(prefixDir, "dosdevices/c:").toPath())
        checks += WiringSubsystemCheck(
            id = "fonts_prefix",
            title = "Core Windows Fonts & Prefix Drives",
            status = when {
                fontCount >= 4 && hasDriveC -> WiringStatus.WIRED
                fontCount > 0 || hasDriveC -> WiringStatus.PARTIAL
                else -> WiringStatus.MISSING
            },
            detail = "$fontCount core font(s) installed • dosdevices C: ${if (hasDriveC) "OK" else "Pending"}",
            fileCount = fontCount,
            suggestedAssetId = if (fontCount == 0) VmAssetId.WINE_CORE_FONTS_PACK else null
        )

        val wired = checks.count { it.status == WiringStatus.WIRED }
        return WineFileWiringReport(
            containerName = config?.name ?: "Global Wine Workspace",
            resolvedRuntimeLabel = runtimeLabel,
            didFallback = resolved?.didFallback == true,
            fallbackWarning = resolved?.warningMessage,
            wiredCount = wired,
            totalChecks = checks.size,
            checks = checks
        )
    }

    private fun resolveFirstDownloadUrlFromCatalogJson(catalogUrl: String, target: CustomImportTarget): String? {
        val req = Request.Builder()
            .url(catalogUrl)
            .header("User-Agent", "SnapVM-Studio/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string()?.trim().orEmpty()
            if (!body.startsWith("[")) return null
            val arr = JSONArray(body)
            val candidates = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val remoteUrl = obj.optString("remoteUrl", "").ifBlank { obj.optString("downloadUrl", "") }.trim()
                if (!remoteUrl.startsWith("https://")) continue
                val meta = "${obj.optString("type", "")} ${obj.optString("verName", "")} $remoteUrl".lowercase(Locale.ROOT)
                candidates += remoteUrl to meta
            }
            val filtered = candidates.asReversed().filter { (_, meta) ->
                when (target) {
                    CustomImportTarget.PROTON_11_ARM64EC -> meta.contains("proton") && meta.contains("arm64ec")
                    CustomImportTarget.PROTON_11_X64 -> meta.contains("proton") && meta.contains("11") && !meta.contains("arm64ec")
                    CustomImportTarget.PROTON_9_10 -> meta.contains("proton")
                    CustomImportTarget.WINE_VANILLA -> meta.contains("wine") && !meta.contains("proton")
                    CustomImportTarget.FEXCORE_TRANSLATOR -> meta.contains("fex") || meta.contains("box64")
                    CustomImportTarget.GPU_VULKAN_DRIVER -> meta.contains("turnip") || meta.contains("adreno")
                    else -> true
                }
            }
            return filtered.firstOrNull()?.first ?: candidates.lastOrNull()?.first
        }
    }

    private fun findNestedWineRoot(root: File): File? {
        if (Box64WineRootfsHelper.hasRealWineElfBinaries(root)) return root
        root.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                if (Box64WineRootfsHelper.hasRealWineElfBinaries(child)) return child
                child.listFiles()?.forEach { grand ->
                    if (grand.isDirectory && Box64WineRootfsHelper.hasRealWineElfBinaries(grand)) return grand
                }
            }
        }
        return null
    }

    private fun createSonameAliases(sysLib: File, installedSo: File) {
        val name = installedSo.name
        val soIdx = name.indexOf(".so")
        if (soIdx <= 0) return
        val baseSo = name.substring(0, soIdx + 3) // e.g. libfoo.so
        val aliases = mutableSetOf(baseSo)
        val suffix = name.substring(soIdx + 3)
        if (suffix.startsWith(".")) {
            val major = suffix.removePrefix(".").substringBefore('.')
            if (major.isNotEmpty() && major.all { it.isDigit() }) {
                aliases += "$baseSo.$major"
            }
        }
        aliases.filter { it != name }.forEach { aliasName ->
            val linkFile = File(sysLib, aliasName)
            if (!linkFile.exists() && !Files.isSymbolicLink(linkFile.toPath())) {
                runCatching {
                    Files.createSymbolicLink(linkFile.toPath(), installedSo.toPath())
                }.onFailure {
                    runCatching { installedSo.copyTo(linkFile, overwrite = false) }
                }
            }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }
}
