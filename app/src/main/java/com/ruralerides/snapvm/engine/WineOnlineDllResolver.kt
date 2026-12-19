package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Online Multi-DLL Resolver, Official Runtime Mapper, Polite ETag Config Refresher,
 * and Proton Symlink-Safe Batch DLL Importer.
 *
 * - Aggregates ALL unique missing DLLs into one resolution card while suppressing
 *   intentionally `=d` disabled DLLs (e.g. `mfplat.dll` when `userProvidedNativeMf=false`).
 * - Routes imported PE `0x8664` -> `system32`, `0x014C` -> `syswow64`, strictly skips `0xAA64`,
 *   unlinks read-only Proton symlinks before copying, and updates `user.reg` atomically
 *   ONLY when `system.reg` is healthy (`>= 50 KB`, `#arch=win64`).
 */
object WineOnlineDllResolver {

    const val CONFIG_CACHE_TTL_MS = 60L * 60L * 1000L // 60 minutes

    enum class DllResolutionKind {
        OFFICIAL_RUNTIME_INSTALL,
        OS_ONLY_SAFE_BYPASS,
        USER_IMPORT_OR_SEARCH
    }

    data class DllResolutionItem(
        val dllName: String,
        val kind: DllResolutionKind,
        val runtimeId: String?,
        val actionLabel: String,
        val explanation: String
    )

    data class AggregatedMissingDllPlan(
        val items: List<DllResolutionItem>,
        val suppressedDisabledDlls: List<String>,
        val recommendedRuntimeIds: List<String>
    )

    data class SingleDllImportResult(
        val imported: Boolean,
        val dllName: String,
        val archLabel: String,
        val destinationDir: File?,
        val message: String
    )

    data class BatchDllImportSummary(
        val importedCount: Int,
        val skippedArm64Count: Int,
        val failedCount: Int,
        val importedNames: List<String>,
        val message: String
    )

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun parseDisabledDllsFromOverrides(overrides: String?): Set<String> {
        if (overrides.isNullOrBlank()) return emptySet()
        val disabled = linkedSetOf<String>()
        overrides.split(';').forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) {
                val mode = part.substring(eq + 1).trim().lowercase(Locale.ROOT)
                if (mode == "d" || mode == "disabled" || mode.isEmpty()) {
                    part.substring(0, eq).split(',').forEach { key ->
                        val norm = key.trim().lowercase(Locale.ROOT).removeSuffix(".dll")
                        if (norm.isNotEmpty()) {
                            disabled += "$norm.dll"
                        }
                    }
                }
            }
        }
        return disabled
    }

    fun buildAggregatedPlan(
        rawMissingDlls: Collection<String>,
        activeOverrides: String?
    ): AggregatedMissingDllPlan {
        val intentionallyDisabled = parseDisabledDllsFromOverrides(activeOverrides)
        val unique = rawMissingDlls
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.endsWith(".dll") }
            .distinct()

        val suppressed = mutableListOf<String>()
        val items = mutableListOf<DllResolutionItem>()
        val runtimeIds = linkedSetOf<String>()

        unique.forEach { dll ->
            if (dll in intentionallyDisabled) {
                suppressed += dll
                return@forEach
            }
            val item = resolveSingleDll(dll)
            items += item
            item.runtimeId?.let { runtimeIds += it }
        }

        return AggregatedMissingDllPlan(
            items = items,
            suppressedDisabledDlls = suppressed,
            recommendedRuntimeIds = runtimeIds.toList()
        )
    }

    fun resolveSingleDll(dllRaw: String): DllResolutionItem {
        val dll = dllRaw.trim().lowercase(Locale.ROOT)
        return when {
            dll.startsWith("vcruntime") || dll.startsWith("msvcp") || dll.startsWith("msvcr") ||
                dll.startsWith("concrt") || dll.startsWith("vcomp") || dll.startsWith("mfc") ||
                dll.startsWith("atl") || dll == "ucrtbase.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "vcpp_2015_2022_x64",
                actionLabel = "Install Visual C++ (x64/x86)",
                explanation = "Official Microsoft Visual C++ Redistributable provides $dll."
            )
            dll.startsWith("d3dx") || dll.startsWith("d3dcompiler") || dll.startsWith("d3dcsx") ||
                dll.startsWith("xinput") || dll.startsWith("xaudio2") || dll.startsWith("x3daudio") ||
                dll.startsWith("xactengine") || dll.startsWith("xapofx") -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "directx_june_2010",
                actionLabel = "Install DirectX June 2010",
                explanation = "Official DirectX June 2010 offline redistributable provides $dll."
            )
            dll == "d3d8to9.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "d3d8to9_wrapper",
                actionLabel = "Deploy d3d8to9 Wrapper",
                explanation = "Open-source crosire/d3d8to9 translates Direct3D 8 calls into Direct3D 9 ($dll)."
            )
            dll == "d3d8.dll" || dll == "d3d9.dll" || dll == "d3d10core.dll" || dll == "d3d11.dll" || dll == "dxgi.dll" ->
                DllResolutionItem(
                    dllName = dll,
                    kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                    runtimeId = "dxvk_open_source",
                    actionLabel = "Deploy DXVK / WineD3D",
                    explanation = "Open-source DXVK or built-in WineD3D provides $dll."
                )
            dll == "d3d12.dll" || dll == "d3d12core.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "vkd3d_proton",
                actionLabel = "Deploy VKD3D-Proton",
                explanation = "Open-source VKD3D-Proton provides Direct3D 12 ($dll)."
            )
            dll == "nvapi.dll" || dll == "nvapi64.dll" || dll == "nvofapi64.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "dxvk_nvapi",
                actionLabel = "Deploy DXVK-NVAPI",
                explanation = "Open-source DXVK-NVAPI provides NVIDIA API translation ($dll)."
            )
            dll == "ddraw.dll" || dll == "d3dimm.dll" || dll == "dinput.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "d7vk_cnc_ddraw",
                actionLabel = "Deploy D7VK / CNC-DDraw",
                explanation = "Open-source D7VK / CNC-DDraw / DXWrapper provides classic DirectDraw/DInput ($dll)."
            )
            dll == "openal32.dll" || dll == "soft_oal.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "openal_soft",
                actionLabel = "Deploy OpenAL Soft",
                explanation = "Open-source OpenAL Soft provides $dll."
            )
            dll == "dsound.dll" || dll == "dinput8.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "dxwrapper_compat",
                actionLabel = "Deploy DXWrapper / DSOAL",
                explanation = "Open-source DXWrapper / DSOAL provides drop-in $dll compatibility."
            )
            dll == "faudio.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "faudio_audio",
                actionLabel = "Deploy FAudio",
                explanation = "Open-source FAudio provides XAudio2/XACT/X3DAudio playback ($dll)."
            )
            dll == "sdl2.dll" || dll == "sdl3.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "sdl_win_runtime",
                actionLabel = "Deploy SDL2 / SDL3",
                explanation = "Official open-source SDL Windows DLL provides gamepad & audio support ($dll)."
            )
            dll == "glfw3.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "glfw3_win64",
                actionLabel = "Deploy GLFW 3.5 DLL",
                explanation = "Official GLFW Win64 binary provides OpenGL/Vulkan windowing ($dll)."
            )
            dll == "glew32.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "glew_win64",
                actionLabel = "Deploy GLEW 2.3 DLL",
                explanation = "Official GLEW OpenGL extension loader provides $dll."
            )
            dll == "sqlite3.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "sqlite3_win64",
                actionLabel = "Deploy SQLite 3 DLL",
                explanation = "Official sqlite.org Win64 build provides $dll."
            )
            dll.startsWith("libcurl") || dll.startsWith("libssl-3") || dll.startsWith("libcrypto-3") || dll == "zlib1.dll" ->
                DllResolutionItem(
                    dllName = dll,
                    kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                    runtimeId = "curl_win64",
                    actionLabel = "Deploy cURL / OpenSSL 3",
                    explanation = "Official curl.se Win64 MinGW bundle provides $dll."
                )
            dll.startsWith("avcodec") || dll.startsWith("avformat") || dll.startsWith("avutil") ||
                dll.startsWith("swscale") || dll.startsWith("swresample") -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "ffmpeg_shared_win64",
                actionLabel = "Deploy FFmpeg Win64 DLLs",
                explanation = "Official BtbN FFmpeg shared Win64 build provides $dll."
            )
            dll == "coreclr.dll" || dll == "hostfxr.dll" || dll == "hostpolicy.dll" || dll.startsWith("wpfgfx_cor") ->
                DllResolutionItem(
                    dllName = dll,
                    kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                    runtimeId = "dotnet_desktop_8",
                    actionLabel = "Install .NET 8 Desktop",
                    explanation = "Official Microsoft .NET 8 Desktop Runtime provides modern CoreCLR ($dll)."
                )
            dll == "mscoree.dll" || dll == "clr.dll" || dll == "mono-2.0-bdwgc.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "wine_mono",
                actionLabel = "Install Wine Mono (.NET)",
                explanation = "Wine Mono provides open-source .NET support ($dll)."
            )
            dll == "libarm64ecfex.dll" || dll == "libwow64fex.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "fexcore_arm64ec",
                actionLabel = "Install FEXCore ARM64EC",
                explanation = "FEXCore ARM64EC / WoW64 emulator module bundled with Wine 10/11 & Proton 10/11 ($dll)."
            )
            dll == "winedmo.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "winedmo_proton_media",
                actionLabel = "Install Proton Media (winedmo)",
                explanation = "Proton 10/11 DMO media backend provides $dll without GStreamer."
            )
            dll == "wineffmpeg.dll" -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                runtimeId = "ffmpeg_shared_win64",
                actionLabel = "Enable FFmpeg Backend",
                explanation = "Wine 10/11 FFmpeg Media Foundation backend provides $dll."
            )
            dll == "dxil.dll" || dll == "dxcompiler.dll" || dll == "d3d9on12.dll" || dll == "d3d11on12.dll" ->
                DllResolutionItem(
                    dllName = dll,
                    kind = DllResolutionKind.OFFICIAL_RUNTIME_INSTALL,
                    runtimeId = "vkd3d_proton",
                    actionLabel = "Deploy VKD3D-Proton / DXC",
                    explanation = "DirectX 12 / Shader Model 6 pipeline runtime ($dll)."
                )
            dll.startsWith("mfplat") || dll.startsWith("mfreadwrite") || dll == "evr.dll" || dll == "wmvcore.dll" ->
                DllResolutionItem(
                    dllName = dll,
                    kind = DllResolutionKind.OS_ONLY_SAFE_BYPASS,
                    runtimeId = null,
                    actionLabel = "Bypass Media Foundation",
                    explanation = "$dll is a Windows OS media component. Bypass cleanly (=d) or import your own licensed copy."
                )
            else -> DllResolutionItem(
                dllName = dll,
                kind = DllResolutionKind.USER_IMPORT_OR_SEARCH,
                runtimeId = null,
                actionLabel = "Import .dll",
                explanation = "Import a valid x64 or x86 copy of $dll or search its official redistributable."
            )
        }
    }

    /**
     * Imports a single `.dll` into the right Windows system folder by inspecting its PE Machine header:
     * - `0x8664` (x64) -> `drive_c/windows/system32`
     * - `0x014C` (x86) -> `drive_c/windows/syswow64`
     * - `0xAA64` (ARM64) -> REJECTED!
     * Always unlinks Proton read-only symlinks before copying.
     */
    fun importSingleDllFile(sourceDll: File, prefixDir: File): SingleDllImportResult {
        if (!sourceDll.isFile || !sourceDll.name.lowercase(Locale.ROOT).endsWith(".dll")) {
            return SingleDllImportResult(false, sourceDll.name, "Invalid", null, "Not a .dll file.")
        }
        val machine = WineEngineFutureGuard.inspectPeMachine(sourceDll)
        return when (machine) {
            WineEngineFutureGuard.PE_MACHINE_AMD64 -> {
                val destDir = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
                val ok = ProtonRuntimeAuditor.installDllSymlinkSafe(sourceDll, File(destDir, sourceDll.name))
                SingleDllImportResult(ok, sourceDll.name, "x64", destDir, if (ok) "Installed ${sourceDll.name} (x64) to system32." else "Copy failed.")
            }
            WineEngineFutureGuard.PE_MACHINE_I386 -> {
                val destDir = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
                val ok = ProtonRuntimeAuditor.installDllSymlinkSafe(sourceDll, File(destDir, sourceDll.name))
                SingleDllImportResult(ok, sourceDll.name, "x86", destDir, if (ok) "Installed ${sourceDll.name} (x86) to syswow64." else "Copy failed.")
            }
            WineEngineFutureGuard.PE_MACHINE_ARM64 -> SingleDllImportResult(
                false,
                sourceDll.name,
                "ARM64 (Blocked)",
                null,
                "Skipped ${sourceDll.name}: ARM64 PE (0xAA64) cannot load in x64/x86 Wine."
            )
            else -> SingleDllImportResult(
                false,
                sourceDll.name,
                "Unknown",
                null,
                "Skipped ${sourceDll.name}: invalid or corrupted PE header."
            )
        }
    }

    fun batchImportDllFiles(
        dllFiles: List<File>,
        prefixDir: File
    ): BatchDllImportSummary {
        var imported = 0
        var skippedArm64 = 0
        var failed = 0
        val importedNames = mutableListOf<String>()

        dllFiles.forEach { file ->
            val res = importSingleDllFile(file, prefixDir)
            when {
                res.imported -> {
                    imported++
                    importedNames += res.dllName
                }
                res.archLabel.contains("ARM64") -> skippedArm64++
                else -> failed++
            }
        }

        if (importedNames.isNotEmpty() && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            appendNativeBuiltinOverridesToUserReg(prefixDir, importedNames)
            // If user explicitly imported native mfplat.dll, mark userProvidedNativeMf=true in .snapvm_meta.json
            if (importedNames.any { it.equals("mfplat.dll", ignoreCase = true) }) {
                val prev = WineEngineFutureGuard.readPrefixMeta(prefixDir)
                if (prev != null) {
                    WineEngineFutureGuard.writePrefixMeta(prefixDir, prev.copy(userProvidedNativeMf = true))
                }
            }
        }

        return BatchDllImportSummary(
            importedCount = imported,
            skippedArm64Count = skippedArm64,
            failedCount = failed,
            importedNames = importedNames,
            message = "Imported $imported DLL(s)" +
                (if (skippedArm64 > 0) ", skipped $skippedArm64 ARM64" else "") +
                (if (failed > 0) ", $failed invalid" else "")
        )
    }

    fun appendNativeBuiltinOverridesToUserReg(prefixDir: File, dllNames: List<String>): Boolean {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile) return false
        val current = runCatching { userReg.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return false
        val sectionKey = "Software\\\\Wine\\\\DllOverrides"
        val normalizedNames = dllNames
            .map { WineDllCatalog.normalizeOverrideKey(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (normalizedNames.isEmpty()) return true

        val lines = current.lines().toMutableList()
        var secStartIdx = -1
        var secEndIdx = lines.size
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                val secName = trimmed.substringAfter("[").substringBefore("]").trim()
                if (secStartIdx < 0 && secName.equals(sectionKey, ignoreCase = true)) {
                    secStartIdx = i
                } else if (secStartIdx >= 0) {
                    secEndIdx = i
                    break
                }
            }
        }

        val updated = if (secStartIdx >= 0) {
            val existingKeyLineIndices = HashMap<String, Int>()
            for (i in (secStartIdx + 1) until secEndIdx) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("\"") && trimmed.contains("\"=")) {
                    val key = trimmed.substring(1).substringBefore("\"")
                        .trim()
                        .lowercase(Locale.ROOT)
                        .removeSuffix(".dll")
                    if (key.isNotEmpty() && key !in existingKeyLineIndices) {
                        existingKeyLineIndices[key] = i
                    }
                }
            }
            val toInsert = mutableListOf<String>()
            for (name in normalizedNames) {
                val entryLine = "\"$name\"=\"native,builtin\""
                val existingIdx = existingKeyLineIndices[name]
                if (existingIdx != null) {
                    lines[existingIdx] = entryLine
                } else {
                    toInsert += entryLine
                }
            }
            if (toInsert.isNotEmpty()) {
                var insertPos = secEndIdx
                while (insertPos > secStartIdx + 1 && lines[insertPos - 1].isBlank()) {
                    insertPos--
                }
                lines.addAll(insertPos, toInsert)
            }
            lines.joinToString("\n").trimEnd('\n') + "\n"
        } else {
            val epochSec = System.currentTimeMillis() / 1000L
            val entriesBlock = normalizedNames.joinToString("\n") { "\"$it\"=\"native,builtin\"" }
            val prefixText = current.trimEnd('\r', '\n')
            "$prefixText\n\n[$sectionKey] $epochSec\n$entriesBlock\n"
        }
        return ContainerLockManager.atomicWriteText(userReg, updated)
    }

    /**
     * Loads a bundled asset JSON (`dll_sources.json`, `compat_rules.json`, `compat_profiles.json`, `catalog.json`),
     * optionally refreshing from a polite remote raw JSON URL with ETag + 60-minute cache TTL.
     */
    suspend fun loadConfigJsonWithPoliteRefresh(
        context: Context,
        assetName: String,
        remoteUrl: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val cacheDir = File(context.filesDir, "remote_config_cache").apply { mkdirs() }
        val cachedFile = File(cacheDir, assetName)
        val etagFile = File(cacheDir, "$assetName.etag")
        val now = System.currentTimeMillis()

        if (!remoteUrl.isNullOrBlank()) {
            val isStale = !cachedFile.isFile || (now - cachedFile.lastModified() > CONFIG_CACHE_TTL_MS)
            if (isStale) {
                runCatching {
                    val reqBuilder = Request.Builder()
                        .url(remoteUrl)
                        .header("User-Agent", "SnapVM-Studio/2026")
                    if (etagFile.isFile) {
                        val etag = etagFile.readText(StandardCharsets.UTF_8).trim()
                        if (etag.isNotEmpty()) reqBuilder.header("If-None-Match", etag)
                    }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code == 304 && cachedFile.isFile) {
                            cachedFile.setLastModified(now)
                        } else if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            if (body.trim().startsWith("{")) {
                                JSONObject(body) // validate JSON before saving
                                ContainerLockManager.atomicWriteText(cachedFile, body)
                                resp.header("ETag")?.let { ContainerLockManager.atomicWriteText(etagFile, it) }
                            }
                        }
                    }
                }
            }
        }

        if (cachedFile.isFile) {
            runCatching { return@withContext JSONObject(cachedFile.readText(StandardCharsets.UTF_8)) }
        }
        runCatching {
            val text = context.assets.open(assetName).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            JSONObject(text)
        }.getOrDefault(JSONObject())
    }
}
