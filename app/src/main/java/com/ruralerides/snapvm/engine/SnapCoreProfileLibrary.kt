package com.ruralerides.snapvm.engine

import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Isolated Workstation VM Profile (VirtualBox-style) owning dedicated NVRAM, snapshots, and media storage.
 */
data class SnapCoreVmProfile(
    val id: String,
    val name: String,
    val description: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val defaultPreset: SnapUefiBootDeviceId = SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL,
    val ramMb: Int = 64
) {
    fun toJson(): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return "{\"id\":\"${esc(id)}\",\"name\":\"${esc(name)}\",\"description\":\"${esc(description)}\",\"createdAtMs\":$createdAtMs,\"defaultPreset\":\"${defaultPreset.id}\",\"ramMb\":$ramMb}"
    }

    companion object {
        fun fromJson(json: String): SnapCoreVmProfile? {
            val map = mutableMapOf<String, String>()
            val regex = Regex("\"([A-Za-z0-9_]+)\"\\s*:\\s*(?:\"([^\"]*)\"|([0-9-]+))")
            for (m in regex.findAll(json)) {
                map[m.groupValues[1]] = m.groupValues[2].ifEmpty { m.groupValues[3] }
            }
            val id = map["id"] ?: return null
            val name = map["name"] ?: return null
            return SnapCoreVmProfile(
                id = id,
                name = name,
                description = map["description"] ?: "",
                createdAtMs = map["createdAtMs"]?.toLongOrNull() ?: System.currentTimeMillis(),
                defaultPreset = SnapUefiBootDeviceId.fromId(map["defaultPreset"]) ?: SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL,
                ramMb = map["ramMb"]?.toIntOrNull()?.coerceIn(1, 16384) ?: 64
            )
        }
    }
}

/**
 * Portable `.snapvm` bundle combining a VM profile's metadata and its isolated SnapUEFI NVRAM config.
 */
data class SnapCoreVmProfileBundle(
    val profile: SnapCoreVmProfile,
    val nvramConfig: SnapUefiNvramConfig
) {
    fun toBundleJson(): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return buildString {
            append("{")
            append("\"format\":\"SNAPVM_PROFILE_BUNDLE_V1\",")
            append("\"profileId\":\"${esc(profile.id)}\",")
            append("\"name\":\"${esc(profile.name)}\",")
            append("\"description\":\"${esc(profile.description)}\",")
            append("\"defaultPreset\":\"${profile.defaultPreset.id}\",")
            append("\"nvramJson\":\"${esc(nvramConfig.serialize())}\"")
            append("}")
        }
    }

    companion object {
        fun fromBundleJson(raw: String): SnapCoreVmProfileBundle? {
            if (!raw.contains("SNAPVM_PROFILE_BUNDLE_V1")) return null
            val fields = parseBundleFields(raw)
            val name = fields["name"]?.takeIf { it.isNotBlank() } ?: return null
            val nvram = SnapUefiNvramConfig.deserialize(fields["nvramJson"])
            val profile = SnapCoreVmProfile(
                id = UUID.randomUUID().toString().take(10),
                name = name,
                description = fields["description"] ?: "Imported .snapvm profile",
                defaultPreset = SnapUefiBootDeviceId.fromId(fields["defaultPreset"]) ?: SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL,
                ramMb = nvram.ramMb
            )
            return SnapCoreVmProfileBundle(profile = profile, nvramConfig = nvram)
        }

        private fun parseBundleFields(json: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            var i = 0
            val n = json.length
            fun skip() { while (i < n && (json[i].isWhitespace() || json[i] == ',' || json[i] == '{' || json[i] == '}')) i++ }
            fun readStr(): String {
                if (i >= n || json[i] != '"') return ""
                i++
                val sb = StringBuilder()
                while (i < n) {
                    val c = json[i++]
                    if (c == '\\' && i < n) {
                        val e = json[i++]
                        sb.append(when (e) { '"' -> '"'; '\\' -> '\\'; 'n' -> '\n'; else -> e })
                    } else if (c == '"') break else sb.append(c)
                }
                return sb.toString()
            }
            while (i < n) {
                skip()
                if (i >= n || json[i] != '"') break
                val k = readStr()
                while (i < n && (json[i].isWhitespace() || json[i] == ':')) i++
                if (i >= n) break
                val v = if (json[i] == '"') readStr() else {
                    val s = i
                    while (i < n && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) i++
                    json.substring(s, i)
                }
                map[k] = v
            }
            return map
        }
    }
}

/**
 * Multi-VM Profile Library isolating NVRAM, snapshots, and mounted media directories per VM profile.
 */
class SnapCoreProfileLibrary(private val rootDir: File) {
    private val indexFile = File(rootDir, "profiles_index.txt")

    private val _profiles = MutableStateFlow<List<SnapCoreVmProfile>>(emptyList())
    val profiles: StateFlow<List<SnapCoreVmProfile>> = _profiles.asStateFlow()

    private val _activeProfileId = MutableStateFlow("boot_sector_lab")
    val activeProfileId: StateFlow<String> = _activeProfileId.asStateFlow()

    init {
        rootDir.mkdirs()
        loadOrSeedDefaultProfiles()
    }

    fun activeProfile(): SnapCoreVmProfile =
        _profiles.value.firstOrNull { it.id == _activeProfileId.value } ?: _profiles.value.first()

    fun profileDir(profileId: String): File = File(rootDir, "vm_$profileId").apply { mkdirs() }
    fun nvramFile(profileId: String): File = File(profileDir(profileId), "snapuefi_nvram.json")
    fun snapshotsDir(profileId: String): File = File(profileDir(profileId), "snapshots").apply { mkdirs() }
    fun mediaDir(profileId: String): File = File(profileDir(profileId), "media").apply { mkdirs() }

    fun nvramStoreFor(profileId: String): SnapUefiNvramStore =
        SnapUefiNvramStore(FileSnapUefiNvramStorage(nvramFile(profileId)))

    fun switchActiveProfile(profileId: String): SnapCoreVmProfile? {
        val found = _profiles.value.firstOrNull { it.id == profileId } ?: return null
        _activeProfileId.value = found.id
        saveIndex()
        return found
    }

    fun createProfile(
        name: String,
        description: String = "Custom SnapCore x86 Workstation",
        ramMb: Int = 64,
        defaultPreset: SnapUefiBootDeviceId = SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL
    ): SnapCoreVmProfile {
        val id = "vm_" + UUID.randomUUID().toString().take(8).lowercase(Locale.US)
        val cleanName = name.trim().ifEmpty { "New SnapCore VM" }
        val profile = SnapCoreVmProfile(
            id = id,
            name = cleanName,
            description = description.trim(),
            defaultPreset = defaultPreset,
            ramMb = ramMb.coerceIn(1, 16384)
        )
        val bootOrder = listOf(defaultPreset) + SnapUefiBootDeviceId.DEFAULT_ORDER.filterNot { it == defaultPreset }
        nvramStoreFor(id).save(SnapUefiNvramConfig(ramMb = profile.ramMb, bootOrder = bootOrder))
        _profiles.value = _profiles.value + profile
        _activeProfileId.value = profile.id
        saveIndex()
        return profile
    }

    fun renameProfile(profileId: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        var changed = false
        _profiles.value = _profiles.value.map {
            if (it.id == profileId) {
                changed = true
                it.copy(name = trimmed)
            } else it
        }
        if (changed) saveIndex()
        return changed
    }

    fun cloneProfile(profileId: String): SnapCoreVmProfile? {
        val src = _profiles.value.firstOrNull { it.id == profileId } ?: return null
        val clonedId = "vm_" + UUID.randomUUID().toString().take(8).lowercase(Locale.US)
        val cloned = src.copy(
            id = clonedId,
            name = "${src.name} (Clone)",
            createdAtMs = System.currentTimeMillis()
        )
        val srcNvram = nvramStoreFor(src.id).load()
        nvramStoreFor(clonedId).save(srcNvram)
        // Copy snapshots folder
        val srcSnaps = snapshotsDir(src.id)
        val dstSnaps = snapshotsDir(clonedId)
        srcSnaps.listFiles()?.forEach { f ->
            if (f.isFile) runCatching { f.copyTo(File(dstSnaps, f.name), overwrite = true) }
        }
        _profiles.value = _profiles.value + cloned
        saveIndex()
        return cloned
    }

    fun deleteProfile(profileId: String): Boolean {
        if (_profiles.value.size <= 1) return false
        val remaining = _profiles.value.filterNot { it.id == profileId }
        if (remaining.size == _profiles.value.size) return false
        runCatching { profileDir(profileId).deleteRecursively() }
        _profiles.value = remaining
        if (_activeProfileId.value == profileId) {
            _activeProfileId.value = remaining.first().id
        }
        saveIndex()
        return true
    }

    fun exportProfileBundleJson(profileId: String): String? {
        val profile = _profiles.value.firstOrNull { it.id == profileId } ?: return null
        val nvram = nvramStoreFor(profileId).load()
        return SnapCoreVmProfileBundle(profile, nvram).toBundleJson()
    }

    fun importProfileBundleJson(rawJson: String): SnapCoreVmProfile? {
        val bundle = SnapCoreVmProfileBundle.fromBundleJson(rawJson) ?: return null
        val profile = bundle.profile
        nvramStoreFor(profile.id).save(bundle.nvramConfig)
        _profiles.value = _profiles.value + profile
        _activeProfileId.value = profile.id
        saveIndex()
        return profile
    }

    private fun loadOrSeedDefaultProfiles() {
        if (indexFile.exists()) {
            val lines = runCatching { indexFile.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
            val activeLine = lines.firstOrNull { it.startsWith("ACTIVE=") }?.removePrefix("ACTIVE=")?.trim()
            val parsed = lines.filter { it.startsWith("{") }.mapNotNull { SnapCoreVmProfile.fromJson(it) }
            if (parsed.isNotEmpty()) {
                _profiles.value = parsed
                _activeProfileId.value = parsed.firstOrNull { it.id == activeLine }?.id ?: parsed.first().id
                return
            }
        }
        val defaults = listOf(
            SnapCoreVmProfile(
                id = "boot_sector_lab",
                name = "Boot Sector Lab",
                description = "16-bit Real Mode + Boot Sector Sandbox & Micro-Assembler",
                defaultPreset = SnapUefiBootDeviceId.BUILTIN_BOOT_SANDBOX,
                ramMb = 64
            ),
            SnapCoreVmProfile(
                id = "os_dev_rig",
                name = "OS Dev Rig",
                description = "32-bit Protected Mode + SnapUEFI GOP 1024x768 + 128 MB RAM",
                defaultPreset = SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL,
                ramMb = 128
            ),
            SnapCoreVmProfile(
                id = "retro_sandbox",
                name = "Retro Sandbox",
                description = "Classic Legacy BIOS CSM + VGA Mode 13h Graphics & PC Speaker",
                defaultPreset = SnapUefiBootDeviceId.BUILTIN_VGA_PLASMA,
                ramMb = 16
            )
        )
        defaults.forEach { p ->
            val store = nvramStoreFor(p.id)
            if (!nvramFile(p.id).exists()) {
                val gop = when (p.id) {
                    "os_dev_rig" -> SnapUefiGopResolution.RES_1024x768
                    "retro_sandbox" -> SnapUefiGopResolution.RES_640x400
                    else -> SnapUefiGopResolution.RES_800x600
                }
                val fwMode = if (p.id == "retro_sandbox") SnapUefiFirmwareMode.LEGACY_BIOS else SnapUefiFirmwareMode.UEFI_GOP_CSM
                val bootOrder = listOf(
                    SnapUefiBootDeviceId.VIRTUAL_HDD,
                    SnapUefiBootDeviceId.FLOPPY_FD0,
                    SnapUefiBootDeviceId.MOUNTED_IMG,
                    p.defaultPreset
                ) + SnapUefiBootDeviceId.DEFAULT_ORDER.filterNot {
                    it in setOf(SnapUefiBootDeviceId.VIRTUAL_HDD, SnapUefiBootDeviceId.FLOPPY_FD0, SnapUefiBootDeviceId.MOUNTED_IMG, p.defaultPreset)
                }
                store.save(
                    SnapUefiNvramConfig(
                        firmwareMode = fwMode,
                        ramMb = p.ramMb,
                        gopResolution = gop,
                        bootOrder = bootOrder
                    )
                )
            }
        }
        _profiles.value = defaults
        _activeProfileId.value = defaults.first().id
        saveIndex()
    }

    private fun saveIndex() {
        rootDir.mkdirs()
        val body = buildString {
            appendLine("ACTIVE=${_activeProfileId.value}")
            for (p in _profiles.value) appendLine(p.toJson())
        }
        runCatching { indexFile.writeText(body, Charsets.UTF_8) }
    }
}
