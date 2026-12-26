package com.ruralerides.snapvm.engine

import android.content.Context
import android.system.Os
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class VulkanLoaderType(val displayName: String) {
    KHRONOS("Khronos Bionic (ICD-capable)"),
    SYSTEM("Android System (Qualcomm Adreno)"),
    MISSING("Missing / Unresolved")
}

data class ResolvedVulkanLoader(
    val type: VulkanLoaderType,
    val libFile: File?,
    val directory: File?,
    val isFallback: Boolean,
    val note: String
)

/**
 * Ensures a valid ARM64 Bionic `libvulkan.so.1` loader always exists before Wine/Box64 starts.
 *
 * Distinguishes the Khronos Bionic loader (which respects `VK_ICD_FILENAMES` and loads Turnip)
 * from Android's `/system/lib64/libvulkan.so` (which ignores ICD variables and cannot load Turnip).
 */
object VulkanLoaderManager {

    const val KHRONOS_SUBDIR = "bionic_arm64_sysroot/usr/lib/vulkan_khronos"
    const val SYSTEM_SUBDIR = "bionic_arm64_sysroot/usr/lib/vulkan_system"
    const val LOADER_SONAME = "libvulkan.so.1"
    const val LOADER_BASE = "libvulkan.so"

    const val TERMUX_PACKAGES_URL =
        "https://packages-cf.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages"
    const val TERMUX_BASE_URL =
        "https://packages-cf.termux.dev/apt/termux-main/"
    const val FALLBACK_DEB_URL =
        "https://packages-cf.termux.dev/apt/termux-main/pool/main/v/vulkan-loader-generic/vulkan-loader-generic_1.4.371_aarch64.deb"

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun khronosLoaderDir(filesDir: File): File =
        File(filesDir, KHRONOS_SUBDIR).apply { mkdirs() }

    fun systemLoaderDir(filesDir: File): File =
        File(filesDir, SYSTEM_SUBDIR).apply { mkdirs() }

    data class VulkanLoaderValidation(
        val file: File,
        val exists: Boolean,
        val isArm64BionicElf: Boolean,
        val isPageSizeCompliant: Boolean,
        val dtNeeded: List<String>,
        val privateSystemDeps: List<String>,
        val missingDeps: List<String>,
        val isValid: Boolean,
        val reason: String
    )

    private val PRIVATE_ANDROID_PLATFORM_LIBS = setOf(
        "libgraphicsenv.so",
        "libvndksupport.so",
        "libhidlbase.so",
        "libandroid_runtime.so",
        "libutils.so",
        "libbase.so",
        "libbinder.so"
    )

    private val PUBLIC_ANDROID_BIONIC_LIBS = setOf(
        "libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so", "libandroid.so",
        "libnativewindow.so", "libsync.so", "libEGL.so", "libGLESv2.so", "libGLESv3.so",
        "libstdc++.so", "libc++_shared.so", "libpthread.so", "librt.so", "ld-android.so"
    )

    fun createRelativeSymlinkOrCopy(linkFile: File, target: String, parentDir: File) {
        if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
            runCatching { Files.deleteIfExists(linkFile.toPath()) }
        }
        val created = runCatching {
            Files.createSymbolicLink(linkFile.toPath(), Paths.get(target))
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false) || runCatching {
            Os.symlink(target, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)

        if (!created) {
            val targetFile = if (target.startsWith("/")) File(target) else File(parentDir, target)
            if (targetFile.isFile) {
                runCatching { targetFile.copyTo(linkFile, overwrite = true) }
            }
        }
    }

    fun setExecutablePermissions(file: File) {
        runCatching { file.setReadable(true, false) }
        runCatching { file.setExecutable(true, false) }
        runCatching { Os.chmod(file.absolutePath, 0x1ED /* 0755 */) }
    }

    /**
     * Validates ELF magic/architecture (ARM64 Bionic), 16 KB page alignment on 16 KB kernels,
     * and `DT_NEEDED` resolvability before exposing any `libvulkan.so.1` to Wine.
     */
    fun validateVulkanLoaderFile(
        file: File,
        searchDirs: List<File> = emptyList(),
        hostPageSizeBytes: Long = WineEngineFutureGuard.probeHostPageSizeBytes(),
        rejectPrivateSystemDeps: Boolean = false
    ): VulkanLoaderValidation {
        val exists = file.exists() && file.length() > 0L
        if (!exists) {
            return VulkanLoaderValidation(
                file = file,
                exists = false,
                isArm64BionicElf = false,
                isPageSizeCompliant = false,
                dtNeeded = emptyList(),
                privateSystemDeps = emptyList(),
                missingDeps = emptyList(),
                isValid = false,
                reason = "Missing or 0-byte Vulkan loader (${file.absolutePath})"
            )
        }
        val elf = ElfSoInspector.inspect(file)
        val isArm64Bionic = elf.isValidElf && elf.classification == ElfClassification.ARM64_BIONIC_COMPATIBLE
        if (!isArm64Bionic) {
            return VulkanLoaderValidation(
                file = file,
                exists = true,
                isArm64BionicElf = false,
                isPageSizeCompliant = false,
                dtNeeded = emptyList(),
                privateSystemDeps = emptyList(),
                missingDeps = emptyList(),
                isValid = false,
                reason = "Invalid ARM64 Bionic ELF (${elf.diagnosticNote})"
            )
        }
        val alignReport = QemuElf16KbInspector.inspectElfLoadAlignment(file)
        val needs16Kb = hostPageSizeBytes >= QemuElf16KbInspector.PAGE_SIZE_16KB
        val pageCompliant = alignReport.is64BitElf && (
            !needs16Kb || alignReport.segmentCount == 0 || alignReport.is16KbAligned
        )
        if (!pageCompliant) {
            return VulkanLoaderValidation(
                file = file,
                exists = true,
                isArm64BionicElf = true,
                isPageSizeCompliant = false,
                dtNeeded = emptyList(),
                privateSystemDeps = emptyList(),
                missingDeps = emptyList(),
                isValid = false,
                reason = "4KB-only ELF on ${hostPageSizeBytes}B kernel (minAlign=0x${alignReport.minLoadAlignment.toString(16)})"
            )
        }
        val needed = elf.neededLibs
        val privateDeps = needed.filter { it in PRIVATE_ANDROID_PLATFORM_LIBS }
        val effectiveDirs = buildList {
            file.parentFile?.let { add(it) }
            addAll(searchDirs)
            add(File("/system/lib64"))
            add(File("/vendor/lib64"))
        }.distinct()
        val missingDeps = needed.filter { dep ->
            dep !in PUBLIC_ANDROID_BIONIC_LIBS &&
                dep !in PRIVATE_ANDROID_PLATFORM_LIBS &&
                effectiveDirs.none { d -> File(d, dep).let { it.exists() && it.length() > 0L } }
        }
        val valid = missingDeps.isEmpty() && (!rejectPrivateSystemDeps || privateDeps.isEmpty())
        val reason = when {
            rejectPrivateSystemDeps && privateDeps.isNotEmpty() ->
                "References namespace-restricted Android platform DT_NEEDED: ${privateDeps.joinToString(",")}"
            missingDeps.isNotEmpty() ->
                "Missing DT_NEEDED: ${missingDeps.joinToString(",")}"
            else -> "Verified ARM64 Bionic Vulkan loader (pageSize=${hostPageSizeBytes}B, dtNeeded=${needed.size})"
        }
        return VulkanLoaderValidation(
            file = file,
            exists = true,
            isArm64BionicElf = true,
            isPageSizeCompliant = true,
            dtNeeded = needed,
            privateSystemDeps = privateDeps,
            missingDeps = missingDeps,
            isValid = valid,
            reason = reason
        )
    }

    /**
     * Checks whether [file] is a genuine Khronos ARM64 Bionic `libvulkan.so.1` (NOT a symlink
     * to `/system/` or `/vendor/`), valid ELF64, and compliant with host page size.
     */
    fun isKhronosLoader(file: File): Boolean {
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) return false
        if (file.parentFile?.name == "vulkan_system") return false

        if (Files.isSymbolicLink(file.toPath())) {
            val target = runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrNull()
            if (target != null && (target.contains("/system/") || target.contains("/vendor/"))) {
                return false
            }
        }

        val validation = validateVulkanLoaderFile(file)
        return validation.isArm64BionicElf && validation.isPageSizeCompliant && validation.missingDeps.isEmpty()
    }

    /**
     * Checks for an existing Khronos Bionic `libvulkan.so.1` inside `<filesDir>/custom_so/arm64_bionic/`,
     * `<bionicSysroot>/usr/lib/vulkan_khronos/`, `<bionicSysroot>/usr/lib/`, or APK-bundled
     * `<nativeLibraryDir>/libvulkan_loader_generic.so`.
     */
    fun findKhronosLoader(filesDir: File, nativeLibraryDir: String? = null): File? {
        fun ensureSiblingBaseLink(loaderFile: File) {
            val parent = loaderFile.parentFile ?: return
            if (loaderFile.name == LOADER_SONAME) {
                val base = File(parent, LOADER_BASE)
                if (!base.exists() && !Files.isSymbolicLink(base.toPath())) {
                    createRelativeSymlinkOrCopy(base, LOADER_SONAME, parent)
                }
            } else if (loaderFile.name == LOADER_BASE) {
                val soname = File(parent, LOADER_SONAME)
                if (!soname.exists() && !Files.isSymbolicLink(soname.toPath())) {
                    createRelativeSymlinkOrCopy(soname, LOADER_BASE, parent)
                }
            }
        }

        // 1. Check custom_so/arm64_bionic first
        val customDir = File(filesDir, "custom_so/arm64_bionic")
        listOf(File(customDir, LOADER_SONAME), File(customDir, LOADER_BASE)).forEach { f ->
            if (isKhronosLoader(f)) {
                ensureSiblingBaseLink(f)
                return f
            }
        }

        // 2. Check bionic_arm64_sysroot/usr/lib/vulkan_khronos
        val khronosDir = File(filesDir, KHRONOS_SUBDIR)
        listOf(File(khronosDir, LOADER_SONAME), File(khronosDir, LOADER_BASE)).forEach { f ->
            if (isKhronosLoader(f)) {
                ensureSiblingBaseLink(f)
                return f
            }
        }

        // 3. Check bionic_arm64_sysroot/usr/lib (installed via Termux vulkan-loader-generic)
        //    and stage it into vulkan_khronos/ so LD_LIBRARY_PATH isolation stays clean.
        val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        listOf(File(sysrootLib, LOADER_SONAME), File(sysrootLib, LOADER_BASE)).forEach { f ->
            if (isKhronosLoader(f)) {
                val stagedDir = khronosLoaderDir(filesDir)
                val stagedSoname = File(stagedDir, LOADER_SONAME)
                val stagedBase = File(stagedDir, LOADER_BASE)
                createRelativeSymlinkOrCopy(stagedSoname, f.absolutePath, stagedDir)
                createRelativeSymlinkOrCopy(stagedBase, LOADER_SONAME, stagedDir)
                return if (stagedSoname.exists() || Files.isSymbolicLink(stagedSoname.toPath())) stagedSoname else f
            }
        }

        // 4. Check APK-bundled 16KB-aligned Khronos loader (`libvulkan_loader_generic.so`)
        //    in nativeLibraryDir so Tier 2c (libvulkan_wrapper.so) and Turnip work out of the box
        //    with zero external downloads.
        if (!nativeLibraryDir.isNullOrBlank()) {
            val bundledLoader = File(nativeLibraryDir, "libvulkan_loader_generic.so")
            if (isKhronosLoader(bundledLoader)) {
                val stagedDir = khronosLoaderDir(filesDir)
                val stagedSoname = File(stagedDir, LOADER_SONAME)
                val stagedBase = File(stagedDir, LOADER_BASE)
                createRelativeSymlinkOrCopy(stagedSoname, bundledLoader.absolutePath, stagedDir)
                createRelativeSymlinkOrCopy(stagedBase, LOADER_SONAME, stagedDir)
                return if (stagedSoname.exists() || Files.isSymbolicLink(stagedSoname.toPath())) stagedSoname else bundledLoader
            }
        }

        return null
    }

    /**
     * Parses an ICD JSON (`library_path`) and validates its underlying ARM64 Bionic `.so`
     * (ELF header, 16KB page-size compliance, and `DT_NEEDED` resolvability across [searchDirs]).
     */
    fun validateIcdSharedLibrary(
        icdFile: File,
        searchDirs: List<File> = emptyList(),
        hostPageSizeBytes: Long = WineEngineFutureGuard.probeHostPageSizeBytes()
    ): VulkanLoaderValidation? {
        if (!icdFile.isFile || icdFile.length() == 0L) return null
        val libPath = runCatching {
            JSONObject(icdFile.readText(Charsets.UTF_8))
                .optJSONObject("ICD")
                ?.optString("library_path")
                ?.trim()
                .orEmpty()
        }.getOrNull().orEmpty()
        if (libPath.isEmpty()) return null
        val libFile = if (libPath.startsWith("/")) File(libPath) else File(icdFile.parentFile, libPath)
        return validateVulkanLoaderFile(
            file = libFile,
            searchDirs = searchDirs,
            hostPageSizeBytes = hostPageSizeBytes,
            rejectPrivateSystemDeps = false
        )
    }

    /**
     * Searches `/vendor/lib64/hw/` for an OEM Vulkan HAL ICD (e.g. `vulkan.adreno.so`,
     * `vulkan.mali.so`, `vulkan.samsung.so`) and generates an ICD JSON so the Khronos Bionic
     * loader can drive OEM System Vulkan cleanly without Android namespace-blocked `/system/lib64/libvulkan.so`.
     */
    fun ensureVendorOemIcdJson(
        filesDir: File,
        vendorHwDirs: List<File> = listOf(File("/vendor/lib64/hw"), File("/odm/lib64/hw"))
    ): File? {
        val candidate = vendorHwDirs
            .filter { it.isDirectory }
            .flatMap { dir ->
                dir.listFiles { f ->
                    f.isFile && f.name.startsWith("vulkan.") && f.name.endsWith(".so") && f.canRead() && f.length() > 0L
                }.orEmpty().toList()
            }
            .firstOrNull { f ->
                val v = validateVulkanLoaderFile(f)
                v.isArm64BionicElf && v.isPageSizeCompliant
            } ?: return null
        val icdDir = File(filesDir, "gpu_drivers/system_oem").apply { mkdirs() }
        val icdFile = File(icdDir, "system_oem_icd.json")
        val json = JSONObject().apply {
            put("file_format_version", "1.0.0")
            put("ICD", JSONObject().apply {
                put("library_path", candidate.absolutePath)
                put("api_version", "1.3.296")
            })
        }
        ContainerLockManager.atomicWriteText(icdFile, json.toString(2))
        return icdFile.takeIf { it.isFile && it.length() > 0L }
    }

    /**
     * Creates or updates the `<filesDir>/bionic_arm64_sysroot/usr/lib/vulkan_system/` directory
     * containing a verified POSIX symlink `libvulkan.so.1 -> /system/lib64/libvulkan.so`.
     * Purges any broken/dangling/invalid `vulkan_system/libvulkan.so.1` and returns `null` if
     * the system library cannot be validated so callers cleanly step down to `WINED3D_OPENGL`.
     */
    fun ensureSystemLoader(
        filesDir: File,
        systemVulkanPath: String = "/system/lib64/libvulkan.so"
    ): File? {
        val sysDir = systemLoaderDir(filesDir)
        val targetLink = File(sysDir, LOADER_SONAME)
        val symlinkBase = File(sysDir, LOADER_BASE)
        val hostSysLib = File(systemVulkanPath)

        fun purgeStaleWrapper() {
            runCatching { Files.deleteIfExists(targetLink.toPath()) }
            runCatching { Files.deleteIfExists(symlinkBase.toPath()) }
        }

        if (!hostSysLib.exists() && !Files.isSymbolicLink(hostSysLib.toPath())) {
            purgeStaleWrapper()
            return null
        }

        val validation = validateVulkanLoaderFile(
            file = hostSysLib,
            searchDirs = listOf(File(filesDir, "bionic_arm64_sysroot/usr/lib")),
            rejectPrivateSystemDeps = true
        )
        if (!validation.isValid) {
            purgeStaleWrapper()
            return null
        }

        createRelativeSymlinkOrCopy(targetLink, systemVulkanPath, sysDir)
        createRelativeSymlinkOrCopy(symlinkBase, LOADER_SONAME, sysDir)
        return if (targetLink.exists() && targetLink.length() > 0L) targetLink else {
            purgeStaleWrapper()
            null
        }
    }

    fun parseFilenameForPackage(packagesBody: String, packageName: String): String? {
        var currentPkg: String? = null
        packagesBody.lineSequence().forEach { line ->
            val active = currentPkg
            when {
                line.isEmpty() -> currentPkg = null
                line.startsWith("Package: ") -> {
                    val pkg = line.substring(9).trim()
                    currentPkg = if (pkg.equals(packageName, ignoreCase = true)) pkg else null
                }
                active != null && line.startsWith("Filename: ") -> {
                    val fn = line.substring(10).trim()
                    if (fn.isNotEmpty()) return fn
                }
            }
        }
        return null
    }

    private fun resolveTermuxDebUrl(cacheDir: File?, onProgress: (String) -> Unit): String {
        if (cacheDir != null) {
            val cachedRes = UpstreamRepoCacheManager.fetchText(cacheDir, TERMUX_PACKAGES_URL)
            val body = cachedRes.getOrNull()?.bodyText
            if (!body.isNullOrBlank()) {
                val fn = parseFilenameForPackage(body, "vulkan-loader-generic")
                if (!fn.isNullOrBlank()) {
                    return TERMUX_BASE_URL + fn.trimStart('/')
                }
            }
        }

        // Try direct index fetch
        val liveBody = runCatching {
            onProgress("Checking Termux package index for vulkan-loader-generic...")
            val req = Request.Builder()
                .url(TERMUX_PACKAGES_URL)
                .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()

        if (!liveBody.isNullOrBlank()) {
            val fn = parseFilenameForPackage(liveBody, "vulkan-loader-generic")
            if (!fn.isNullOrBlank()) {
                return TERMUX_BASE_URL + fn.trimStart('/')
            }
        }

        return FALLBACK_DEB_URL
    }

    /**
     * Downloads and unpacks `vulkan-loader-generic` from Termux into `bionic_arm64_sysroot/usr/lib/vulkan_khronos/`.
     */
    suspend fun provisionKhronosLoader(
        filesDir: File,
        cacheDir: File? = null,
        onProgress: (String) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val khronosDir = khronosLoaderDir(filesDir)
            val targetLib = File(khronosDir, LOADER_SONAME)
            val targetSymlink = File(khronosDir, LOADER_BASE)

            // 1. Check if already installed
            if (isKhronosLoader(targetLib)) {
                onProgress("Khronos Vulkan loader is already installed.")
                return@runCatching targetLib
            }

            // 2. Check if available in custom_so/arm64_bionic
            val customSoDir = File(filesDir, "custom_so/arm64_bionic")
            val existingCustom = File(customSoDir, LOADER_SONAME).takeIf { isKhronosLoader(it) }
                ?: File(customSoDir, LOADER_BASE).takeIf { isKhronosLoader(it) }
            if (existingCustom != null) {
                onProgress("Copying existing Khronos loader from custom_so...")
                existingCustom.copyTo(targetLib, overwrite = true)
                createRelativeSymlinkOrCopy(targetSymlink, LOADER_SONAME, khronosDir)
                setExecutablePermissions(targetLib)
                return@runCatching targetLib
            }

            // 3. Resolve deb URL
            val debUrl = resolveTermuxDebUrl(cacheDir, onProgress)
            onProgress("Downloading Khronos Vulkan loader from Termux...")

            val stageDir = File(cacheDir ?: filesDir, "vulkan_loader_dl").apply { mkdirs() }
            val debFile = File(stageDir, "vulkan-loader-generic.deb")

            try {
                ResumableHttpDownloader.download(
                    url = debUrl,
                    targetFile = debFile,
                    notificationTitle = "SnapVM: Vulkan Loader",
                    resumeIfPossible = true
                ).getOrThrow()

                onProgress("Extracting Khronos Vulkan loader package...")
                val extractDir = File(stageDir, "unpacked").apply {
                    if (exists()) deleteRecursively()
                    mkdirs()
                }
                val diag = WinlatorSysrootProvisioner.unpackDebDataWithDiagnostics(debFile, extractDir)
                if (diag.extractedFileCount <= 0) {
                    throw IOException("Failed to unpack debian archive: $debUrl")
                }

                // Locate the largest real libvulkan.so* file (not symlink)
                var bestSoFile: File? = null
                extractDir.walkTopDown().forEach { f ->
                    if (f.isFile && f.length() > 0L && f.name.startsWith("libvulkan.so")) {
                        val currentBest = bestSoFile
                        if (currentBest == null || f.length() > currentBest.length()) {
                            bestSoFile = f
                        }
                    }
                }

                val soFile = bestSoFile
                    ?: throw IOException("No libvulkan.so found inside vulkan-loader-generic package")

                soFile.copyTo(targetLib, overwrite = true)
                createRelativeSymlinkOrCopy(targetSymlink, LOADER_SONAME, khronosDir)
                setExecutablePermissions(targetLib)

                if (!isKhronosLoader(targetLib)) {
                    throw IOException("Installed libvulkan.so.1 failed ELF64 AArch64 Bionic validation")
                }

                onProgress("Khronos Vulkan loader provisioned successfully.")
                targetLib
            } finally {
                runCatching { stageDir.deleteRecursively() }
            }
        }
    }

    suspend fun provisionKhronosLoader(
        context: Context,
        onProgress: (String) -> Unit = {}
    ): Result<File> = provisionKhronosLoader(context.filesDir, context.cacheDir, onProgress)

    private fun cleanBox64EmulatedLibs(env: MutableMap<String, String>) {
        val emulated = env["BOX64_EMULATED_LIBS"] ?: return
        val filtered = emulated.split(':')
            .map { it.trim() }
            .filterNot { it.contains("libvulkan.so") }
            .filter { it.isNotEmpty() }
        if (filtered.isNotEmpty()) {
            env["BOX64_EMULATED_LIBS"] = filtered.joinToString(":")
        } else {
            env.remove("BOX64_EMULATED_LIBS")
        }
    }

    /**
     * Wires `LD_LIBRARY_PATH`, `VK_ICD_FILENAMES`, `VK_DRIVER_FILES`, and `BOX64_VULKAN=1` in strict priority order.
     */
    fun wireVulkanEnvironment(
        filesDir: File,
        nativeLibraryDir: String,
        config: WineContainerConfig,
        env: MutableMap<String, String>,
        systemVulkanPath: String = "/system/lib64/libvulkan.so",
        onLog: (String, String) -> Unit = { _, _ -> }
    ): ResolvedVulkanLoader {
        val verified = WineEngineFutureGuard.resolveVerifiedGpuStack(
            filesDir = filesDir,
            nativeLibraryDir = nativeLibraryDir,
            config = config,
            env = env,
            forceSafeMode = false,
            systemVulkanPath = systemVulkanPath,
            onLog = onLog
        )
        return ResolvedVulkanLoader(
            type = verified.loaderType,
            libFile = verified.loaderLib,
            directory = verified.loaderDir,
            isFallback = verified.isFallback,
            note = verified.logLine
        )
    }
}
