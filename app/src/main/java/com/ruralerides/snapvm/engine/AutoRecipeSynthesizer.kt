package com.ruralerides.snapvm.engine

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.ln

/**
 * Zero-LLM Auto-Recipe Synthesizer & Shareable `.snaprecipe` Card Engine.
 *
 * Inspects any Windows `.exe`'s PE header, section Shannon entropy (packer/DRM detection),
 * Import Address Table (IAT) DLL names, sibling runtime markers, and host GPU/CPU capabilities
 * to synthesize an optimal launch recipe (`box64rc`, `dxvk.conf`, `WINEDLLOVERRIDES`, D3D route,
 * Sync mode, Windows version, compatibility score) and serialize/deserialize `.snaprecipe` files
 * or compact copyable share codes.
 */
object AutoRecipeSynthesizer {

    const val RECIPE_SCHEMA_VERSION = 2

    data class SynthesizedRecipe(
        val schemaVersion: Int = RECIPE_SCHEMA_VERSION,
        val appName: String,
        val exeFileName: String,
        val peArch: String,
        val detectedEngine: String,
        val isPackedOrHighEntropy: Boolean,
        val importedDlls: List<String>,
        val missingImportedDlls: List<String>,
        val compatibilityScore: Int, // 0..100
        val recommendedWindowsVersion: String,
        val recommendedD3dRoute: String,
        val recommendedSyncMode: String,
        val recommendedHodll: String,
        val extraArgs: List<String>,
        val envVars: Map<String, String>,
        val dllOverrides: String,
        val box64Rc: WineEngineFutureGuard.Box64RcConfig,
        val rationale: String
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("schemaVersion", schemaVersion)
            put("appName", appName)
            put("exeFileName", exeFileName)
            put("peArch", peArch)
            put("detectedEngine", detectedEngine)
            put("isPackedOrHighEntropy", isPackedOrHighEntropy)
            put("importedDlls", JSONArray(importedDlls))
            put("missingImportedDlls", JSONArray(missingImportedDlls))
            put("compatibilityScore", compatibilityScore)
            put("recommendedWindowsVersion", recommendedWindowsVersion)
            put("recommendedD3dRoute", recommendedD3dRoute)
            put("recommendedSyncMode", recommendedSyncMode)
            put("recommendedHodll", recommendedHodll)
            put("extraArgs", JSONArray(extraArgs))
            put("envVars", JSONObject(envVars))
            put("dllOverrides", dllOverrides)
            put("box64Rc", JSONObject().apply {
                put("callret", box64Rc.callret)
                put("x87Double", box64Rc.x87Double)
                put("fastRound", box64Rc.fastRound)
                put("bigBlock", box64Rc.bigBlock)
                put("strongMem", box64Rc.strongMem)
                put("safeFlags", box64Rc.safeFlags)
                put("weakBarrier", box64Rc.weakBarrier)
                put("mmap32", box64Rc.mmap32)
            })
            put("rationale", rationale)
        }

        fun toJsonString(): String = toJson().toString(2)

        fun toShareCode(): String {
            val compact = toJson().toString().toByteArray(StandardCharsets.UTF_8)
            val encoded = runCatching {
                Base64.encodeToString(compact, Base64.NO_WRAP or Base64.URL_SAFE)
            }.getOrElse {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(compact)
            }
            return "SNAPRECIPE2:$encoded"
        }
    }

    fun fromJsonString(rawJson: String): SynthesizedRecipe? = runCatching {
        val obj = JSONObject(rawJson)
        val envObj = obj.optJSONObject("envVars") ?: JSONObject()
        val envMap = linkedMapOf<String, String>()
        envObj.keys().forEach { k -> envMap[k] = envObj.optString(k, "") }

        val rcObj = obj.optJSONObject("box64Rc") ?: JSONObject()
        val rc = WineEngineFutureGuard.Box64RcConfig(
            callret = rcObj.optInt("callret", 1),
            x87Double = rcObj.optInt("x87Double", 1),
            fastRound = rcObj.optInt("fastRound", 1),
            bigBlock = rcObj.optInt("bigBlock", 1),
            strongMem = rcObj.optInt("strongMem", 1),
            safeFlags = rcObj.optInt("safeFlags", 2),
            weakBarrier = rcObj.optInt("weakBarrier", 1),
            mmap32 = rcObj.optBoolean("mmap32", false)
        )

        SynthesizedRecipe(
            schemaVersion = obj.optInt("schemaVersion", RECIPE_SCHEMA_VERSION),
            appName = obj.optString("appName", "Unknown App"),
            exeFileName = obj.optString("exeFileName", "app.exe"),
            peArch = obj.optString("peArch", "x64"),
            detectedEngine = obj.optString("detectedEngine", "Generic Win32"),
            isPackedOrHighEntropy = obj.optBoolean("isPackedOrHighEntropy", false),
            importedDlls = jsonArrayToStrings(obj.optJSONArray("importedDlls")),
            missingImportedDlls = jsonArrayToStrings(obj.optJSONArray("missingImportedDlls")),
            compatibilityScore = obj.optInt("compatibilityScore", 75),
            recommendedWindowsVersion = obj.optString("recommendedWindowsVersion", "win10"),
            recommendedD3dRoute = obj.optString("recommendedD3dRoute", "dxvk_modern"),
            recommendedSyncMode = obj.optString("recommendedSyncMode", "auto"),
            recommendedHodll = obj.optString("recommendedHodll", "auto"),
            extraArgs = jsonArrayToStrings(obj.optJSONArray("extraArgs")),
            envVars = envMap,
            dllOverrides = obj.optString("dllOverrides", ""),
            box64Rc = rc,
            rationale = obj.optString("rationale", "")
        )
    }.getOrNull()

    fun fromShareCode(code: String): SynthesizedRecipe? {
        val trimmed = code.trim()
        val payload = trimmed.removePrefix("SNAPRECIPE2:")
        val bytes = runCatching {
            Base64.decode(payload, Base64.URL_SAFE)
        }.getOrElse {
            runCatching { java.util.Base64.getUrlDecoder().decode(payload) }.getOrNull()
        } ?: return null
        return fromJsonString(String(bytes, StandardCharsets.UTF_8))
    }

    fun exportRecipeFile(recipe: SynthesizedRecipe, destFile: File): Boolean =
        ContainerLockManager.atomicWriteText(destFile, recipe.toJsonString())

    fun synthesizeForExecutable(
        exeFile: File,
        prefixDir: File? = null,
        gpuCaps: VulkanCapabilityProber.VulkanCapabilities = VulkanCapabilityProber.probeHostCapabilities()
    ): SynthesizedRecipe {
        val machine = WineEngineFutureGuard.inspectPeMachine(exeFile)
        val peArch = when (machine) {
            WineEngineFutureGuard.PE_MACHINE_AMD64 -> "x64"
            WineEngineFutureGuard.PE_MACHINE_I386 -> "x86"
            WineEngineFutureGuard.PE_MACHINE_ARM64 -> "ARM64 (Unsupported)"
            else -> "Unknown"
        }

        val imports = scanAsciiDllImports(exeFile)
        val entropy = computeSampleShannonEntropy(exeFile)
        val highEntropy = entropy >= 7.35
        val parentDir = exeFile.parentFile
        val siblingNames = parentDir?.listFiles()?.map { it.name.lowercase(Locale.ROOT) }?.toSet().orEmpty()
        val lowerExe = exeFile.name.lowercase(Locale.ROOT)
        val lowerImports = imports.map { it.lowercase(Locale.ROOT) }.toSet()

        val missing = if (prefixDir != null) {
            findMissingDlls(imports, parentDir, prefixDir)
        } else emptyList()

        if (machine == WineEngineFutureGuard.PE_MACHINE_ARM64) {
            return SynthesizedRecipe(
                appName = exeFile.nameWithoutExtension,
                exeFileName = exeFile.name,
                peArch = peArch,
                detectedEngine = "Windows ARM64 PE (Blocked)",
                isPackedOrHighEntropy = highEntropy,
                importedDlls = imports,
                missingImportedDlls = missing,
                compatibilityScore = 0,
                recommendedWindowsVersion = "win10",
                recommendedD3dRoute = "wined3d_opengl",
                recommendedSyncMode = "server",
                recommendedHodll = "auto",
                extraArgs = emptyList(),
                envVars = emptyMap(),
                dllOverrides = "",
                box64Rc = WineEngineFutureGuard.Box64RcConfig(),
                rationale = "PE Machine 0xAA64 (ARM64) cannot run under x86_64 Wine/Box64. Download the x64 or x86 build."
            )
        }

        val isGecko = lowerExe.contains("firefox") || lowerExe.contains("palemoon") ||
            lowerExe.contains("waterfox") || "xul.dll" in siblingNames || "xul.dll" in lowerImports
        val isChromium = lowerExe.contains("chrome") || lowerExe.contains("freetube") ||
            lowerExe.contains("brave") || lowerExe.contains("discord") || lowerExe.contains("code.exe") ||
            "v8_context_snapshot.bin" in siblingNames || "licenses.chromium.html" in siblingNames
        val isUnity = "unityplayer.dll" in siblingNames || "unityplayer.dll" in lowerImports || "gameassembly.dll" in siblingNames
        val isUnreal = "engine" in siblingNames || "ue4prereqsetup_x64.exe" in siblingNames
        val isDotNet = "mscoree.dll" in lowerImports || "mscorlib.dll" in siblingNames
        val isLegacyDdraw = "ddraw.dll" in lowerImports || "glide2x.dll" in lowerImports || "d3dim.dll" in lowerImports
        val usesD3d12 = "d3d12.dll" in lowerImports
        val usesD3d9To11 = "d3d9.dll" in lowerImports || "d3d11.dll" in lowerImports || "dxgi.dll" in lowerImports

        val env = linkedMapOf<String, String>()
        val extraArgs = mutableListOf<String>()
        var winVer = "win10"
        var overrides = ""
        var rc = WineEngineFutureGuard.Box64RcConfig()
        var engineLabel = "Standard Win32"
        var d3dRoute = if (gpuCaps.isVulkan13OrHigher) "dxvk_modern" else "dxvk_sarek"
        var score = 88

        when {
            isGecko -> {
                engineLabel = "Gecko / Firefox Browser"
                d3dRoute = "wined3d_opengl"
                overrides = WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
                env["MOZ_DISABLE_CONTENT_SANDBOX"] = "1"
                env["MOZ_DISABLE_GPU_SANDBOX"] = "1"
                env["MOZ_DISABLE_RDD_SANDBOX"] = "1"
                env["MOZ_WEBRENDER"] = "0"
                env["MOZ_ACCELERATED"] = "0"
                env["MOZ_CRASHREPORTER_DISABLE"] = "1"
                env["BOX64_MMAP32"] = "1"
                rc = WineEngineFutureGuard.Box64RcConfig(callret = 0, bigBlock = 1, strongMem = 1, safeFlags = 2, mmap32 = true)
                score = if (peArch == "x86") 94 else 82
            }
            isChromium -> {
                engineLabel = "Chromium / Electron"
                d3dRoute = "wined3d_opengl"
                overrides = WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
                extraArgs += listOf("--no-sandbox", "--disable-gpu", "--disable-gpu-sandbox", "--disable-dev-shm-usage", "--single-process", "--js-flags=--max-old-space-size=512")
                env["BOX64_MMAP32"] = "1"
                rc = WineEngineFutureGuard.Box64RcConfig(callret = 0, bigBlock = 0, strongMem = 2, safeFlags = 2, mmap32 = true)
                score = 78
            }
            isUnity -> {
                engineLabel = "Unity (Mono / IL2CPP)"
                overrides = "d3d11,dxgi=n,b"
                rc = WineEngineFutureGuard.Box64RcConfig(callret = 0, bigBlock = 0, strongMem = 1, safeFlags = 2, weakBarrier = 1)
                score = 90
            }
            isUnreal -> {
                engineLabel = "Unreal Engine 4 / 5"
                d3dRoute = if (usesD3d12 && gpuCaps.supportsVkd3dProton) "vkd3d_proton" else d3dRoute
                overrides = if (d3dRoute == "vkd3d_proton") "d3d11,d3d12,d3d12core,dxgi=n,b" else "d3d11,dxgi=n,b"
                rc = WineEngineFutureGuard.Box64RcConfig(callret = 1, bigBlock = 3, strongMem = 1, safeFlags = 1, weakBarrier = 2)
                score = 84
            }
            isDotNet -> {
                engineLabel = ".NET / C# (Wine Mono)"
                d3dRoute = "wined3d_opengl"
                overrides = "mscoree=b"
                rc = WineEngineFutureGuard.Box64RcConfig(callret = 0, bigBlock = 0, strongMem = 2, safeFlags = 2)
                score = 86
            }
            isLegacyDdraw -> {
                engineLabel = "Classic Win32 / DirectDraw / D3D7"
                winVer = "winxp"
                d3dRoute = "d7vk"
                overrides = "ddraw,d3dimm=n,b"
                rc = WineEngineFutureGuard.Box64RcConfig(x87Double = 1, bigBlock = 1, strongMem = 1)
                score = 92
            }
            usesD3d12 -> {
                engineLabel = "Direct3D 12 Native App"
                d3dRoute = if (gpuCaps.supportsVkd3dProton) "vkd3d_proton" else "wined3d_opengl"
                overrides = if (d3dRoute == "vkd3d_proton") "d3d12,d3d12core,dxgi=n,b" else WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES
                score = if (gpuCaps.supportsVkd3dProton) 85 else 68
            }
            usesD3d9To11 -> {
                engineLabel = "Direct3D 9-11 App"
                overrides = "d3d9,d3d10core,d3d11,dxgi=n,b"
                score = 91
            }
            else -> {
                engineLabel = "Win32 Desktop App"
                d3dRoute = "wined3d_opengl"
                score = 93
            }
        }

        if (highEntropy) {
            rc = rc.copy(strongMem = maxOf(rc.strongMem, 2), bigBlock = 0, safeFlags = 2)
            score = (score - 8).coerceAtLeast(35)
        }
        if (missing.isNotEmpty()) {
            score = (score - (missing.size * 5).coerceAtMost(25)).coerceAtLeast(30)
        }

        val rationale = buildString {
            append("Detected $engineLabel ($peArch, entropy=${"%.2f".format(Locale.US, entropy)}). ")
            append("Routed graphics=$d3dRoute, winVer=$winVer, STRONGMEM=${rc.strongMem}. ")
            if (highEntropy) append("High entropy suggests packer/compression; enabled strict memory ordering. ")
            if (missing.isNotEmpty()) append("Missing ${missing.size} DLL(s): ${missing.take(4).joinToString()}.")
        }.trim()

        return SynthesizedRecipe(
            appName = exeFile.nameWithoutExtension,
            exeFileName = exeFile.name,
            peArch = peArch,
            detectedEngine = engineLabel,
            isPackedOrHighEntropy = highEntropy,
            importedDlls = imports,
            missingImportedDlls = missing,
            compatibilityScore = score.coerceIn(0, 100),
            recommendedWindowsVersion = winVer,
            recommendedD3dRoute = d3dRoute,
            recommendedSyncMode = "auto",
            recommendedHodll = "auto",
            extraArgs = extraArgs,
            envVars = env,
            dllOverrides = overrides,
            box64Rc = rc,
            rationale = rationale
        )
    }

    /**
     * Lightweight, fast PE Import DLL scanner (reads bounded slices of the binary to find
     * referenced `*.dll` import strings without allocating large heap buffers).
     */
    fun scanAsciiDllImports(exeFile: File): List<String> {
        if (!exeFile.isFile || exeFile.length() < 64L) return emptyList()
        val found = linkedSetOf<String>()
        val regex = Regex("""\b([A-Za-z0-9_\-\.]{2,48}\.dll)\b""", RegexOption.IGNORE_CASE)
        runCatching {
            val maxRead = exeFile.length().coerceAtMost(2L * 1024L * 1024L).toInt()
            val buf = ByteArray(maxRead)
            RandomAccessFile(exeFile, "r").use { raf ->
                raf.readFully(buf)
            }
            val ascii = String(buf, StandardCharsets.ISO_8859_1)
            regex.findAll(ascii).forEach { m ->
                val dll = m.groupValues[1].lowercase(Locale.ROOT)
                if (!dll.startsWith(".") && dll.count { it == '.' } <= 2) {
                    found += dll
                }
            }
        }
        return found.take(64).toList()
    }

    fun findMissingDlls(imports: List<String>, exeParentDir: File?, prefixDir: File): List<String> {
        val coreAlwaysBuiltin = setOf(
            "kernel32.dll", "ntdll.dll", "user32.dll", "gdi32.dll", "advapi32.dll",
            "shell32.dll", "ole32.dll", "oleaut32.dll", "comctl32.dll", "comdlg32.dll",
            "msvcrt.dll", "ws2_32.dll", "winmm.dll", "shlwapi.dll", "version.dll",
            "crypt32.dll", "rpcrt4.dll", "imm32.dll", "secur32.dll", "bcrypt.dll",
            "winhttp.dll", "wininet.dll", "iphlpapi.dll", "uxtheme.dll", "dwmapi.dll",
            "psapi.dll", "setupapi.dll", "userenv.dll", "netapi32.dll", "opengl32.dll"
        )
        val sys32 = File(prefixDir, "drive_c/windows/system32")
        val syswow64 = File(prefixDir, "drive_c/windows/syswow64")
        return imports.filter { dll ->
            val low = dll.lowercase(Locale.ROOT)
            if (low in coreAlwaysBuiltin || low.startsWith("api-ms-win-") || low.startsWith("ext-ms-win-")) {
                false
            } else {
                val present = (exeParentDir != null && File(exeParentDir, dll).exists()) ||
                    File(sys32, dll).exists() ||
                    File(syswow64, dll).exists()
                !present
            }
        }
    }

    fun computeSampleShannonEntropy(file: File): Double {
        if (!file.isFile || file.length() == 0L) return 0.0
        val sampleSize = file.length().coerceAtMost(256L * 1024L).toInt()
        val counts = IntArray(256)
        runCatching {
            file.inputStream().use { ins ->
                val buf = ByteArray(sampleSize)
                val read = ins.read(buf)
                if (read <= 0) return 0.0
                for (i in 0 until read) {
                    counts[buf[i].toInt() and 0xFF]++
                }
                var entropy = 0.0
                val total = read.toDouble()
                for (c in counts) {
                    if (c > 0) {
                        val p = c / total
                        entropy -= p * (ln(p) / ln(2.0))
                    }
                }
                return entropy
            }
        }
        return 0.0
    }

    private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) add(s)
            }
        }
    }
}
