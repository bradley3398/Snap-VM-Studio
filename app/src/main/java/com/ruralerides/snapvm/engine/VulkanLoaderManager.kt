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
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun khronosLoaderDir(filesDir: File): File =
        File(filesDir, KHRONOS_SUBDIR).apply { mkdirs() }

    fun systemLoaderDir(filesDir: File): File =
        File(filesDir, SYSTEM_SUBDIR).apply { mkdirs() }

    fun createRelativeSymlinkOrCopy(linkFile: File, target: String, parentDir: File) {
        if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
            runCatching { Files.deleteIfExists(linkFile.toPath()) }
        }
        val created = runCatching {
            Files.createSymbolicLink(linkFile.toPath(), Paths.get(target))
            true
        }.recoverCatching {
            Os.symlink(target, linkFile.absolutePath)
            true
        }.getOrDefault(false)

        if (!created) {
            val targetFile = if (target.startsWith("/")) File(target) else File(parentDir, target)
            if (targetFile.isFile) {
                targetFile.copyTo(linkFile, overwrite = true)
            }
        }
    }

    fun setExecutablePermissions(file: File) {
        runCatching { file.setReadable(true, false) }
        runCatching { file.setExecutable(true, false) }
        runCatching { Os.chmod(file.absolutePath, 0x1ED /* 0755 */) }
    }

    /**
     * Checks whether [file] is a genuine Khronos ARM64 Bionic `libvulkan.so.1` (NOT a symlink
     * to `/system/` or `/vendor/`).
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

        val insp = ElfSoInspector.inspect(file)
        if (!insp.isValidElf) return false
        return insp.classification == ElfClassification.ARM64_BIONIC_COMPATIBLE
    }

    /**
     * Checks for an existing Khronos Bionic `libvulkan.so.1` inside `<filesDir>/custom_so/arm64_bionic/`
     * or `<bionicSysroot>/usr/lib/vulkan_khronos/`.
     */
    fun findKhronosLoader(filesDir: File): File? {
        // 1. Check custom_so/arm64_bionic first
        val customDir = File(filesDir, "custom_so/arm64_bionic")
        listOf(File(customDir, LOADER_SONAME), File(customDir, LOADER_BASE)).forEach { f ->
            if (isKhronosLoader(f)) return f
        }

        // 2. Check bionic_arm64_sysroot/usr/lib/vulkan_khronos
        val khronosDir = File(filesDir, KHRONOS_SUBDIR)
        listOf(File(khronosDir, LOADER_SONAME), File(khronosDir, LOADER_BASE)).forEach { f ->
            if (isKhronosLoader(f)) return f
        }

        return null
    }

    /**
     * Creates or updates the `<filesDir>/bionic_arm64_sysroot/usr/lib/vulkan_system/` directory
     * containing a POSIX symlink `libvulkan.so.1 -> /system/lib64/libvulkan.so`.
     */
    fun ensureSystemLoader(
        filesDir: File,
        systemVulkanPath: String = "/system/lib64/libvulkan.so"
    ): File? {
        val sysDir = systemLoaderDir(filesDir)
        val targetLink = File(sysDir, LOADER_SONAME)
        val symlinkBase = File(sysDir, LOADER_BASE)
        val hostSysLib = File(systemVulkanPath)

        if (!hostSysLib.exists() && !Files.isSymbolicLink(hostSysLib.toPath())) {
            return if (targetLink.exists() || Files.isSymbolicLink(targetLink.toPath())) targetLink else null
        }

        createRelativeSymlinkOrCopy(targetLink, systemVulkanPath, sysDir)
        createRelativeSymlinkOrCopy(symlinkBase, LOADER_SONAME, sysDir)
        return targetLink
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
        val effectiveSource = config.effectiveGpuDriverSource()
        val isTurnipOrSoftware = effectiveSource == WineGpuDriverSource.BUNDLED_TURNIP_A8XX ||
            effectiveSource == WineGpuDriverSource.CUSTOM_TURNIP ||
            effectiveSource == WineGpuDriverSource.LLVMPIPE_CPU

        if (isTurnipOrSoftware) {
            val khronosLib = findKhronosLoader(filesDir)
            if (khronosLib != null && khronosLib.isFile) {
                val khronosDir = khronosLib.parentFile ?: khronosLoaderDir(filesDir)

                // Prepend <bionicSysroot>/usr/lib/vulkan_khronos FIRST in LD_LIBRARY_PATH
                val currentLd = env["LD_LIBRARY_PATH"].orEmpty().split(':').filter { it.isNotBlank() }
                val newLd = buildList {
                    add(khronosDir.absolutePath)
                    currentLd.filterNot { it == khronosDir.absolutePath || it.contains("vulkan_system") }.forEach { add(it) }
                }.distinct().joinToString(":")
                env["LD_LIBRARY_PATH"] = newLd

                // Resolve ICD
                val resolvedGpu = TurnipDriverManager.resolveVulkanIcdAndLdPaths(filesDir, nativeLibraryDir, config)
                val icdPath = resolvedGpu.icdJsonPath
                if (icdPath != null && File(icdPath).isFile) {
                    val isValidIcd = runCatching {
                        val obj = JSONObject(File(icdPath).readText(Charsets.UTF_8))
                        val lib = obj.optJSONObject("ICD")?.optString("library_path")
                        !lib.isNullOrBlank() && File(lib).isFile
                    }.getOrDefault(false)
                    if (isValidIcd) {
                        env["VK_ICD_FILENAMES"] = icdPath
                        env["VK_DRIVER_FILES"] = icdPath
                    }
                }

                env["BOX64_VULKAN"] = "1"
                cleanBox64EmulatedLibs(env)

                val activeIcd = env["VK_ICD_FILENAMES"] ?: "none"
                onLog("SYSTEM", "[WINE-VULKAN] loader=khronos | path=${khronosLib.absolutePath} | icd=$activeIcd")

                return ResolvedVulkanLoader(
                    type = VulkanLoaderType.KHRONOS,
                    libFile = khronosLib,
                    directory = khronosDir,
                    isFallback = false,
                    note = "Khronos Bionic libvulkan.so.1 active"
                )
            } else {
                // Offline fallback to system loader
                val sysLib = ensureSystemLoader(filesDir, systemVulkanPath)
                onLog(
                    "STDERR",
                    "[WINE-VULKAN] Khronos libvulkan.so.1 not downloaded yet; temporarily using system libvulkan.so.1 symlink (connect online to enable Turnip ICD)"
                )

                if (sysLib != null) {
                    val sysDir = sysLib.parentFile ?: systemLoaderDir(filesDir)
                    val currentLd = env["LD_LIBRARY_PATH"].orEmpty().split(':').filter { it.isNotBlank() }
                    val newLd = buildList {
                        add(sysDir.absolutePath)
                        currentLd.filterNot { it == sysDir.absolutePath || it.contains("vulkan_khronos") }.forEach { add(it) }
                    }.distinct().joinToString(":")
                    env["LD_LIBRARY_PATH"] = newLd
                    env["BOX64_VULKAN"] = "1"
                    cleanBox64EmulatedLibs(env)

                    val activeIcd = env["VK_ICD_FILENAMES"] ?: "system"
                    onLog("SYSTEM", "[WINE-VULKAN] loader=system | path=${sysLib.absolutePath} | icd=$activeIcd")

                    return ResolvedVulkanLoader(
                        type = VulkanLoaderType.SYSTEM,
                        libFile = sysLib,
                        directory = sysDir,
                        isFallback = true,
                        note = "[WINE-VULKAN] Khronos libvulkan.so.1 not downloaded yet; temporarily using system libvulkan.so.1 symlink (connect online to enable Turnip ICD)"
                    )
                } else {
                    onLog("STDERR", "[WINE-VULKAN] loader=missing | path=none | icd=${env["VK_ICD_FILENAMES"] ?: "none"}")
                    return ResolvedVulkanLoader(
                        type = VulkanLoaderType.MISSING,
                        libFile = null,
                        directory = null,
                        isFallback = true,
                        note = "No Vulkan loader found"
                    )
                }
            }
        } else {
            // System Vulkan (Qualcomm Adreno) selected
            val sysLib = ensureSystemLoader(filesDir, systemVulkanPath)
            env.remove("VK_ICD_FILENAMES")
            env.remove("VK_DRIVER_FILES")
            env["BOX64_VULKAN"] = "1"
            cleanBox64EmulatedLibs(env)

            if (sysLib != null) {
                val sysDir = sysLib.parentFile ?: systemLoaderDir(filesDir)
                val currentLd = env["LD_LIBRARY_PATH"].orEmpty().split(':').filter { it.isNotBlank() }
                val newLd = buildList {
                    add(sysDir.absolutePath)
                    currentLd.filterNot { it == sysDir.absolutePath || it.contains("vulkan_khronos") }.forEach { add(it) }
                }.distinct().joinToString(":")
                env["LD_LIBRARY_PATH"] = newLd

                onLog("SYSTEM", "[WINE-VULKAN] loader=system | path=${sysLib.absolutePath} | icd=system")

                return ResolvedVulkanLoader(
                    type = VulkanLoaderType.SYSTEM,
                    libFile = sysLib,
                    directory = sysDir,
                    isFallback = false,
                    note = "System Vulkan active"
                )
            } else {
                onLog("STDERR", "[WINE-VULKAN] loader=missing | path=none | icd=system")
                return ResolvedVulkanLoader(
                    type = VulkanLoaderType.MISSING,
                    libFile = null,
                    directory = null,
                    isFallback = false,
                    note = "System Vulkan missing"
                )
            }
        }
    }
}
