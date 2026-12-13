package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class MissingDllFixKind {
    VCREDIST_2015_2022,
    DIRECTX_LEGACY_RUNTIME,
    WINE_MONO_RUNTIME,
    CUSTOM_DLL_IMPORT
}

data class DetectedMissingDll(
    val dllName: String,
    val neededBy: String?,
    val fixKind: MissingDllFixKind,
    val softwarePackageId: VmSoftwarePackageId?,
    val actionLabel: String,
    val description: String,
    val detectedAtMs: Long = System.currentTimeMillis()
)

data class ImportedCustomDllRecord(
    val dllBaseName: String,
    val fileName: String,
    val arch: WinePeArch,
    val targetSubdir: String,
    val importedAtMs: Long = System.currentTimeMillis()
)

data class CustomDllImportResult(
    val success: Boolean,
    val dllBaseName: String,
    val fileName: String,
    val arch: WinePeArch,
    val targetFile: File?,
    val registryUpdated: Boolean,
    val updatedConfig: WineContainerConfig?,
    val summary: String
)

/**
 * Watches Wine stdout/stderr for `err:module:import_dll Library <dll> ... not found`,
 * ignores harmless plugin probes (such as VLC's `WinSCard.dll` inside `\plugins\`),
 * maps missing runtimes directly to SnapVM's real installers, and provides a 1-tap
 * PE-header-aware custom `.dll` importer (`0x8664 -> system32/`, `0x014C -> syswow64/`)
 * with automatic `"<dll>"="native,builtin"` `user.reg` registration.
 */
object WineMissingDllDetector {

    private const val IMPORTED_DLLS_MANIFEST = ".snapvm_imported_dlls.json"

    private val IMPORT_DLL_REGEX = Regex(
        """err:module:import_dll\s+Library\s+([^\s(]+\.dll)\s*(?:\(which is needed by L"([^"]+)"\))?.*?not found""",
        RegexOption.IGNORE_CASE
    )

    private val VCREDIST_DLLS = setOf(
        "vcruntime140.dll",
        "vcruntime140_1.dll",
        "msvcp140.dll",
        "msvcp140_1.dll",
        "msvcp140_2.dll",
        "concrt140.dll",
        "vcomp140.dll",
        "ucrtbase.dll",
        "api-ms-win-crt-runtime-l1-1-0.dll"
    )

    fun parseLine(line: String): DetectedMissingDll? {
        if (line.isBlank()) return null
        val match = IMPORT_DLL_REGEX.find(line) ?: return null
        val dllName = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (dllName.isEmpty()) return null
        val neededBy = match.groupValues.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }

        // Ignore optional plugin misses (e.g., VLC plugins probing WinSCard.dll)
        val lowLine = line.lowercase(Locale.ROOT)
        val lowNeededBy = neededBy?.lowercase(Locale.ROOT).orEmpty()
        if (lowLine.contains("\\plugins\\") || lowNeededBy.contains("\\plugins\\")) {
            return null
        }

        val lowDll = dllName.lowercase(Locale.ROOT)
        return when {
            lowDll in VCREDIST_DLLS -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.VCREDIST_2015_2022,
                softwarePackageId = VmSoftwarePackageId.VCREDIST_2015_2022_X64,
                actionLabel = "Install Visual C++ 2015–2022",
                description = "App needs $dllName from Visual C++ 2015–2022 Runtime."
            )
            lowDll == "d3dcompiler_43.dll" ||
                lowDll == "d3dcompiler_47.dll" ||
                lowDll.startsWith("d3dx9_") ||
                lowDll.startsWith("d3dx10_") ||
                lowDll.startsWith("d3dx11_") ||
                lowDll.startsWith("xinput1_") ||
                lowDll.startsWith("xaudio2_") -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.DIRECTX_LEGACY_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME,
                actionLabel = "Install DirectX June 2010",
                description = "App needs $dllName from Microsoft DirectX End-User Runtime (June 2010)."
            )
            lowDll == "mscoree.dll" -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.WINE_MONO_RUNTIME,
                softwarePackageId = VmSoftwarePackageId.WINE_MONO_RUNTIME,
                actionLabel = "Install Wine Mono",
                description = ".NET app requires Wine Mono runtime ($dllName)."
            )
            else -> DetectedMissingDll(
                dllName = dllName,
                neededBy = neededBy,
                fixKind = MissingDllFixKind.CUSTOM_DLL_IMPORT,
                softwarePackageId = null,
                actionLabel = "Import Custom .dll",
                description = "Missing library $dllName. Pick a local .dll file to copy into system32/syswow64 and register native,builtin."
            )
        }
    }

    fun buildDetectedMissingDll(dllName: String, neededBy: String? = null): DetectedMissingDll {
        val dummyLine = "err:module:import_dll Library $dllName (which is needed by L\"${neededBy ?: "app.exe"}\") not found"
        return parseLine(dummyLine) ?: DetectedMissingDll(
            dllName = dllName,
            neededBy = neededBy,
            fixKind = MissingDllFixKind.CUSTOM_DLL_IMPORT,
            softwarePackageId = null,
            actionLabel = "Import Custom .dll",
            description = "Missing library $dllName."
        )
    }

    fun inspectPeArchitecture(dllFile: File): WinePeArch {
        val machine = WinePePreFlightScanner.inspectPeMachineHeader(dllFile)
        return when (machine) {
            0x8664 -> WinePeArch.X64
            0x014C -> WinePeArch.X86
            else -> WinePeArch.UNKNOWN
        }
    }

    fun isPe64Dll(dllFile: File): Boolean = inspectPeArchitecture(dllFile) != WinePeArch.X86

    fun targetSystemFolderName(dllFile: File): String =
        if (isPe64Dll(dllFile)) "drive_c/windows/system32" else "drive_c/windows/syswow64"

    fun importCustomDll(
        prefixDir: File,
        config: WineContainerConfig,
        filesDir: File?,
        sourceFile: File,
        displayName: String = sourceFile.name
    ): CustomDllImportResult {
        if (!sourceFile.isFile || sourceFile.length() == 0L) {
            return CustomDllImportResult(
                success = false,
                dllBaseName = "",
                fileName = displayName,
                arch = WinePeArch.UNKNOWN,
                targetFile = null,
                registryUpdated = false,
                updatedConfig = null,
                summary = "Selected .dll file is empty or unreadable."
            )
        }
        val sanitizedFileName = displayName.trim().substringAfterLast('/').substringAfterLast('\\')
            .let { if (it.endsWith(".dll", ignoreCase = true) || it.endsWith(".drv", ignoreCase = true)) it else "$it.dll" }
        val dllBaseName = WineDllCatalog.normalizeOverrideKey(sanitizedFileName)
            .ifBlank { sanitizedFileName.substringBeforeLast('.').lowercase(Locale.ROOT) }
        val arch = inspectPeArchitecture(sourceFile)
        val subdir = if (arch == WinePeArch.X86) "drive_c/windows/syswow64" else "drive_c/windows/system32"
        val destDir = File(prefixDir, subdir).apply { mkdirs() }
        val destFile = File(destDir, sanitizedFileName)
        val copied = runCatching {
            sourceFile.copyTo(destFile, overwrite = true)
            true
        }.getOrDefault(false)
        if (!copied) {
            return CustomDllImportResult(
                success = false,
                dllBaseName = dllBaseName,
                fileName = sanitizedFileName,
                arch = arch,
                targetFile = null,
                registryUpdated = false,
                updatedConfig = null,
                summary = "Failed to copy $sanitizedFileName into $subdir"
            )
        }

        val updatedOverrides = LinkedHashMap(config.customDllOverrides)
        updatedOverrides[dllBaseName] = "native,builtin"
        val updatedConfig = config.copy(customDllOverrides = updatedOverrides)
        if (filesDir != null) {
            runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
        }

        val regUpdated = writeSingleDllOverrideToUserRegIfReady(prefixDir, dllBaseName, "native,builtin")
        saveImportedRecord(
            prefixDir = prefixDir,
            record = ImportedCustomDllRecord(
                dllBaseName = dllBaseName,
                fileName = sanitizedFileName,
                arch = arch,
                targetSubdir = subdir
            )
        )

        val archLabel = when (arch) {
            WinePeArch.X64 -> "64-bit (0x8664) → system32"
            WinePeArch.X86 -> "32-bit (0x014C) → syswow64"
            WinePeArch.UNKNOWN -> "Fallback → system32"
        }
        val regLabel = if (regUpdated) "HKCU\\Software\\Wine\\DllOverrides = native,builtin" else "queued in container config until prefix boots"
        return CustomDllImportResult(
            success = true,
            dllBaseName = dllBaseName,
            fileName = sanitizedFileName,
            arch = arch,
            targetFile = destFile,
            registryUpdated = regUpdated,
            updatedConfig = updatedConfig,
            summary = "Imported $sanitizedFileName ($archLabel) & set \"$dllBaseName\"=\"native,builtin\" ($regLabel)"
        )
    }

    fun listImportedCustomDlls(prefixDir: File): List<ImportedCustomDllRecord> {
        val manifest = File(prefixDir, IMPORTED_DLLS_MANIFEST)
        if (!manifest.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(manifest.readText(StandardCharsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val base = o.optString("dllBaseName", "").trim()
                    val fn = o.optString("fileName", "").trim()
                    val subdir = o.optString("targetSubdir", "drive_c/windows/system32")
                    val archStr = o.optString("arch", "X64")
                    val arch = runCatching { WinePeArch.valueOf(archStr) }.getOrDefault(WinePeArch.UNKNOWN)
                    if (base.isNotEmpty() && fn.isNotEmpty()) {
                        add(
                            ImportedCustomDllRecord(
                                dllBaseName = base,
                                fileName = fn,
                                arch = arch,
                                targetSubdir = subdir,
                                importedAtMs = o.optLong("importedAtMs", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun removeCustomDllImport(
        prefixDir: File,
        config: WineContainerConfig,
        filesDir: File?,
        dllBaseName: String
    ): WineContainerConfig {
        val normKey = WineDllCatalog.normalizeOverrideKey(dllBaseName).ifBlank { dllBaseName.lowercase(Locale.ROOT) }
        val records = listImportedCustomDlls(prefixDir)
        records.filter { it.dllBaseName.equals(normKey, ignoreCase = true) }.forEach { rec ->
            runCatching { File(File(prefixDir, rec.targetSubdir), rec.fileName).takeIf { it.isFile }?.delete() }
        }
        val remainingRecords = records.filterNot { it.dllBaseName.equals(normKey, ignoreCase = true) }
        writeImportedRecords(prefixDir, remainingRecords)

        removeSingleDllOverrideFromUserRegIfReady(prefixDir, normKey)
        val updatedOverrides = LinkedHashMap(config.customDllOverrides)
        updatedOverrides.remove(normKey)
        updatedOverrides.remove(dllBaseName)
        val updatedConfig = config.copy(customDllOverrides = updatedOverrides)
        if (filesDir != null) {
            runCatching { WineContainerConfigStore.save(filesDir, updatedConfig) }
        }
        return updatedConfig
    }

    private fun saveImportedRecord(prefixDir: File, record: ImportedCustomDllRecord) {
        val updated = listImportedCustomDlls(prefixDir)
            .filterNot { it.dllBaseName.equals(record.dllBaseName, ignoreCase = true) && it.targetSubdir == record.targetSubdir }
            .toMutableList()
        updated.add(0, record)
        writeImportedRecords(prefixDir, updated)
    }

    private fun writeImportedRecords(prefixDir: File, records: List<ImportedCustomDllRecord>) {
        runCatching {
            prefixDir.mkdirs()
            val arr = JSONArray()
            records.forEach { rec ->
                arr.put(JSONObject().apply {
                    put("dllBaseName", rec.dllBaseName)
                    put("fileName", rec.fileName)
                    put("arch", rec.arch.name)
                    put("targetSubdir", rec.targetSubdir)
                    put("importedAtMs", rec.importedAtMs)
                })
            }
            File(prefixDir, IMPORTED_DLLS_MANIFEST).writeText(arr.toString(2), StandardCharsets.UTF_8)
        }
    }

    private fun writeSingleDllOverrideToUserRegIfReady(
        prefixDir: File,
        dllBaseName: String,
        overrideValue: String
    ): Boolean {
        if (!WineContainerConfigStore.hasValid64BitSystemReg(
                prefixDir,
                minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
            )
        ) {
            return false
        }
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return false
        return runCatching {
            val sectionHeader = "Software\\\\Wine\\\\DllOverrides"
            val lines = userReg.readLines(StandardCharsets.UTF_8).toMutableList()
            var secStartIdx = -1
            var secEndIdx = lines.size
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val name = trimmed.substringAfter("[").substringBefore("]").trim()
                    if (secStartIdx < 0 && name.equals(sectionHeader, ignoreCase = true)) {
                        secStartIdx = i
                    } else if (secStartIdx >= 0) {
                        secEndIdx = i
                        break
                    }
                }
            }
            val keyPrefix = "\"$dllBaseName\"="
            val entryLine = "\"$dllBaseName\"=\"$overrideValue\""
            if (secStartIdx < 0) {
                val epochSec = System.currentTimeMillis() / 1000L
                val appendBlock = "\n[$sectionHeader] $epochSec\n$entryLine\n"
                userReg.appendText(appendBlock, StandardCharsets.UTF_8)
            } else {
                var replaced = false
                for (i in (secStartIdx + 1) until secEndIdx) {
                    if (lines[i].trim().startsWith(keyPrefix, ignoreCase = true)) {
                        lines[i] = entryLine
                        replaced = true
                        break
                    }
                }
                if (!replaced) {
                    lines.add(secStartIdx + 1, entryLine)
                }
                userReg.writeText(lines.joinToString("\n") + "\n", StandardCharsets.UTF_8)
            }
            true
        }.getOrDefault(false)
    }

    private fun removeSingleDllOverrideFromUserRegIfReady(prefixDir: File, dllBaseName: String) {
        if (!WineContainerConfigStore.hasValid64BitSystemReg(
                prefixDir,
                minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
            )
        ) return
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return
        runCatching {
            val sectionHeader = "Software\\\\Wine\\\\DllOverrides"
            val keyPrefix = "\"$dllBaseName\"="
            val lines = userReg.readLines(StandardCharsets.UTF_8)
            var inDllSec = false
            val filtered = lines.filterNot { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    inDllSec = trimmed.substringAfter("[").substringBefore("]").trim()
                        .equals(sectionHeader, ignoreCase = true)
                    false
                } else {
                    inDllSec && trimmed.startsWith(keyPrefix, ignoreCase = true)
                }
            }
            userReg.writeText(filtered.joinToString("\n") + "\n", StandardCharsets.UTF_8)
        }
    }
}
