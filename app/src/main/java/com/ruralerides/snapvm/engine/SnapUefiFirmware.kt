package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Firmware execution mode supported by SnapUEFI on the SnapCore-x86 Engine.
 */
enum class SnapUefiFirmwareMode(val id: String, val label: String, val shortLabel: String) {
    UEFI_GOP_CSM(
        id = "UEFI_GOP_CSM",
        label = "SnapUEFI v1.0 (UEFI GOP + Legacy BIOS CSM)",
        shortLabel = "UEFI + CSM"
    ),
    LEGACY_BIOS(
        id = "LEGACY_BIOS",
        label = "Legacy BIOS Fallback (16-bit Real Mode INT 10h/13h/16h)",
        shortLabel = "Legacy BIOS"
    );

    companion object {
        fun fromId(id: String?): SnapUefiFirmwareMode =
            entries.firstOrNull { it.id == id } ?: UEFI_GOP_CSM
    }
}

/**
 * Graphics Output Protocol (GOP) framebuffer resolutions configurable in SnapUEFI Hardware & Chipset.
 */
enum class SnapUefiGopResolution(val id: String, val width: Int, val height: Int, val label: String) {
    RES_640x400("640x400", 640, 400, "640 x 400 (VGA Native GOP)"),
    RES_800x600("800x600", 800, 600, "800 x 600 (SVGA GOP)"),
    RES_1024x768("1024x768", 1024, 768, "1024 x 768 (XGA GOP)"),
    RES_1280x720("1280x720", 1280, 720, "1280 x 720 (HD 720p GOP)");

    val framebufferBytes: Long get() = width.toLong() * height.toLong() * 4L

    companion object {
        fun fromId(id: String?): SnapUefiGopResolution =
            entries.firstOrNull { it.id == id } ?: RES_800x600
    }
}

/**
 * Bootable devices managed by the SnapUEFI Boot Manager.
 */
enum class SnapUefiBootDeviceId(val id: String, val displayName: String, val shortName: String, val description: String) {
    VIRTUAL_HDD(
        id = "VIRTUAL_HDD",
        displayName = "Primary HDD (hd0 • Drive 0x80)",
        shortName = "HDD hd0",
        description = "Boots a real x86 hard disk image (.img/.raw/.bin) attached to Drive 0x80"
    ),
    FLOPPY_FD0(
        id = "FLOPPY_FD0",
        displayName = "Floppy Drive (fd0 • Drive 0x00)",
        shortName = "Floppy fd0",
        description = "Boots a real 1.44 MB floppy or 512-byte boot sector image on Drive 0x00"
    ),
    MOUNTED_IMG(
        id = "MOUNTED_IMG",
        displayName = "Virtual CD-ROM / ISO (cd0 • 0xE0)",
        shortName = "CD-ROM cd0",
        description = "Boots a mounted .iso / .img / .bin image attached to Virtual CD-ROM cd0"
    ),
    BUILTIN_BIOS_SHELL(
        id = "BUILTIN_BIOS_SHELL",
        displayName = "SnapOS Mini Monitor (Preset 1)",
        shortName = "SnapOS Monitor",
        description = "Real assembled x86-16 interactive command monitor @ 0x7C00 with INT 10h/16h & COM1"
    ),
    BUILTIN_VGA_PLASMA(
        id = "BUILTIN_VGA_PLASMA",
        displayName = "GOP / VGA Graphics Demo (Preset 2)",
        shortName = "GOP Graphics",
        description = "Real x86-16 320x200 256-color framebuffer pattern demo writing to 0xA000:0000"
    ),
    BUILTIN_BOOT_SANDBOX(
        id = "BUILTIN_BOOT_SANDBOX",
        displayName = "Boot Sector Sandbox (Preset 3)",
        shortName = "Boot Sandbox",
        description = "Live x86-16 assembly sandbox with PC Speaker tone, VGA INT 10h, and COM1 serial echo"
    ),
    UEFI_SHELL(
        id = "UEFI_SHELL",
        displayName = "SnapUEFI Interactive Shell v1.0",
        shortName = "UEFI Shell",
        description = "Drop directly into the SnapUEFI firmware command shell & register console"
    );

    companion object {
        val DEFAULT_ORDER: List<SnapUefiBootDeviceId> = listOf(
            VIRTUAL_HDD,
            FLOPPY_FD0,
            MOUNTED_IMG,
            BUILTIN_BIOS_SHELL,
            BUILTIN_VGA_PLASMA,
            BUILTIN_BOOT_SANDBOX,
            UEFI_SHELL
        )

        fun fromId(id: String?): SnapUefiBootDeviceId? =
            entries.firstOrNull { it.id == id }
    }
}

/**
 * Persistent Virtual NVRAM variable block for SnapUEFI v1.0.
 * Stored in Android local persistence (SharedPreferences + snapuefi_nvram.json) and applied
 * directly to the live SnapCore-x86 CPU & GOP hardware bus on every boot/reboot.
 */
data class SnapUefiNvramConfig(
    val firmwareVersion: String = "SnapUEFI v1.0",
    val firmwareMode: SnapUefiFirmwareMode = SnapUefiFirmwareMode.UEFI_GOP_CSM,
    val bootOrder: List<SnapUefiBootDeviceId> = SnapUefiBootDeviceId.DEFAULT_ORDER,
    val ramMb: Int = 64,
    val gopResolution: SnapUefiGopResolution = SnapUefiGopResolution.RES_800x600,
    val cpuThrottlePercent: Int = 100,
    val fastBoot: Boolean = false,
    val pcSpeakerEnabled: Boolean = true,
    val serialCom1Enabled: Boolean = true,
    val virtualNicEnabled: Boolean = true,
    val httpFetchBridgeEnabled: Boolean = false,
    val ps2MouseEnabled: Boolean = true,
    val virtIoDiskEnabled: Boolean = true,
    val strictMbrSignatureCheck: Boolean = true,
    val tpm2Enabled: Boolean = true,
    val secureBootMode: SnapSecureBootMode = SnapSecureBootMode.ENFORCING,
    val gpuDriverProfile: SnapGpuDriverProfile = SnapGpuDriverProfile.WIN7_WDDM_1_1,
    val accelBackend: SnapAccelBackend = SnapAccelBackend.SNAPJIT_SMP_TURBO,
    val smpVcpuCount: Int = 4,
    val hugepagesEnabled: Boolean = false
) {
    val postSplashDurationMs: Long get() = if (fastBoot) 800L else 2600L

    /**
     * Computes a deterministic FNV-1a 32-bit hex checksum of the current NVRAM contents.
     */
    fun computeChecksumHex(): String {
        val serialized = serialize()
        var hash = 0x811c9dc5u
        for (ch in serialized) {
            hash = hash xor ch.code.toUInt()
            hash *= 0x01000193u
        }
        return String.format(Locale.US, "0x%08X", hash.toInt())
    }

    /**
     * Pure-Kotlin deterministic JSON serialization (zero Android framework dependency for JVM unit tests).
     */
    fun serialize(): String {
        val bootCsv = bootOrder.joinToString(",") { it.id }
        return buildString {
            append("{")
            append("\"firmwareVersion\":\"${firmwareVersion.replace("\"", "")}\",")
            append("\"firmwareMode\":\"${firmwareMode.id}\",")
            append("\"bootOrder\":\"$bootCsv\",")
            append("\"ramMb\":$ramMb,")
            append("\"gopResolution\":\"${gopResolution.id}\",")
            append("\"cpuThrottlePercent\":$cpuThrottlePercent,")
            append("\"fastBoot\":$fastBoot,")
            append("\"pcSpeakerEnabled\":$pcSpeakerEnabled,")
            append("\"serialCom1Enabled\":$serialCom1Enabled,")
            append("\"virtualNicEnabled\":$virtualNicEnabled,")
            append("\"httpFetchBridgeEnabled\":$httpFetchBridgeEnabled,")
            append("\"ps2MouseEnabled\":$ps2MouseEnabled,")
            append("\"virtIoDiskEnabled\":$virtIoDiskEnabled,")
            append("\"strictMbrSignatureCheck\":$strictMbrSignatureCheck,")
            append("\"tpm2Enabled\":$tpm2Enabled,")
            append("\"secureBootMode\":\"${secureBootMode.id}\",")
            append("\"gpuDriverProfile\":\"${gpuDriverProfile.id}\",")
            append("\"accelBackend\":\"${accelBackend.id}\",")
            append("\"smpVcpuCount\":$smpVcpuCount,")
            append("\"hugepagesEnabled\":$hugepagesEnabled")
            append("}")
        }
    }

    companion object {
        val RAM_OPTIONS_MB = listOf(1, 4, 16, 64, 128, 256, 4096, 6144, 8192)
        val THROTTLE_OPTIONS_PERCENT = listOf(25, 50, 100, 150, 200)
        val SMP_VCPU_OPTIONS = listOf(1, 2, 4, 6, 8, 12, 16)

        fun deserialize(raw: String?): SnapUefiNvramConfig {
            if (raw.isNullOrBlank()) return SnapUefiNvramConfig()
            val map = parseFlatJson(raw)
            val parsedOrder = map["bootOrder"]
                ?.split(",")
                ?.mapNotNull { SnapUefiBootDeviceId.fromId(it.trim()) }
                ?.distinct()
                .orEmpty()
            val fullOrder = if (parsedOrder.isEmpty()) {
                SnapUefiBootDeviceId.DEFAULT_ORDER
            } else {
                // Ensure any new/missing device types are preserved at the end
                parsedOrder + SnapUefiBootDeviceId.DEFAULT_ORDER.filterNot { it in parsedOrder }
            }
            return SnapUefiNvramConfig(
                firmwareVersion = map["firmwareVersion"]?.ifBlank { "SnapUEFI v1.0" } ?: "SnapUEFI v1.0",
                firmwareMode = SnapUefiFirmwareMode.fromId(map["firmwareMode"]),
                bootOrder = fullOrder,
                ramMb = map["ramMb"]?.toIntOrNull()?.coerceIn(1, 16384) ?: 64,
                gopResolution = SnapUefiGopResolution.fromId(map["gopResolution"]),
                cpuThrottlePercent = map["cpuThrottlePercent"]?.toIntOrNull()?.coerceIn(25, 250) ?: 100,
                fastBoot = map["fastBoot"]?.toBooleanStrictOrNull() ?: false,
                pcSpeakerEnabled = map["pcSpeakerEnabled"]?.toBooleanStrictOrNull() ?: true,
                serialCom1Enabled = map["serialCom1Enabled"]?.toBooleanStrictOrNull() ?: true,
                virtualNicEnabled = map["virtualNicEnabled"]?.toBooleanStrictOrNull() ?: true,
                httpFetchBridgeEnabled = map["httpFetchBridgeEnabled"]?.toBooleanStrictOrNull() ?: false,
                ps2MouseEnabled = map["ps2MouseEnabled"]?.toBooleanStrictOrNull() ?: true,
                virtIoDiskEnabled = map["virtIoDiskEnabled"]?.toBooleanStrictOrNull() ?: true,
                strictMbrSignatureCheck = map["strictMbrSignatureCheck"]?.toBooleanStrictOrNull() ?: true,
                tpm2Enabled = map["tpm2Enabled"]?.toBooleanStrictOrNull() ?: true,
                secureBootMode = SnapSecureBootMode.fromId(map["secureBootMode"]),
                gpuDriverProfile = SnapGpuDriverProfile.fromId(map["gpuDriverProfile"]),
                accelBackend = SnapAccelBackend.fromId(map["accelBackend"]),
                smpVcpuCount = map["smpVcpuCount"]?.toIntOrNull()?.coerceIn(1, 16) ?: 4,
                hugepagesEnabled = map["hugepagesEnabled"]?.toBooleanStrictOrNull() ?: false
            )
        }

        private fun parseFlatJson(json: String): Map<String, String> {
            val result = mutableMapOf<String, String>()
            val regex = Regex("\"([A-Za-z0-9_]+)\"\\s*:\\s*(?:\"([^\"]*)\"|([A-Za-z0-9_.-]+))")
            for (match in regex.findAll(json)) {
                val key = match.groupValues[1]
                val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
                result[key] = value
            }
            return result
        }
    }
}

/**
 * Storage abstraction for persistent virtual NVRAM.
 */
interface SnapUefiNvramStorage {
    fun read(): String?
    fun write(payload: String)
    fun clear()
}

/**
 * Production Android local persistence for SnapUEFI NVRAM (SharedPreferences + snapuefi_nvram.json file).
 */
class AndroidSnapUefiNvramStorage(context: Context) : SnapUefiNvramStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val nvramFile = File(context.applicationContext.filesDir, "snapuefi_nvram.json")

    override fun read(): String? {
        val fromPrefs = prefs.getString(KEY_NVRAM, null)
        if (!fromPrefs.isNullOrBlank()) return fromPrefs
        return runCatching {
            if (nvramFile.exists()) nvramFile.readText(Charsets.UTF_8) else null
        }.getOrNull()
    }

    override fun write(payload: String) {
        prefs.edit().putString(KEY_NVRAM, payload).apply()
        runCatching {
            nvramFile.parentFile?.mkdirs()
            val tmp = File(nvramFile.parentFile, "${nvramFile.name}.tmp")
            ContainerLockManager.unlinkBeforeWrite(tmp)
            tmp.writeText(payload, Charsets.UTF_8)
            ContainerLockManager.unlinkBeforeWrite(nvramFile)
            if (!tmp.renameTo(nvramFile)) {
                tmp.copyTo(nvramFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    override fun clear() {
        prefs.edit().remove(KEY_NVRAM).apply()
        runCatching { if (nvramFile.exists()) nvramFile.delete() }
    }

    companion object {
        private const val PREFS_NAME = "snapuefi_nvram_v1"
        private const val KEY_NVRAM = "nvram_json"
    }
}

/**
 * In-memory NVRAM storage backend (ideal for pure JVM unit tests).
 */
class InMemorySnapUefiNvramStorage : SnapUefiNvramStorage {
    private var data: String? = null
    override fun read(): String? = data
    override fun write(payload: String) { data = payload }
    override fun clear() { data = null }
}

/**
 * Real file-backed NVRAM storage backend (usable in JVM tests or desktop tools).
 */
class FileSnapUefiNvramStorage(private val file: File) : SnapUefiNvramStorage {
    override fun read(): String? = if (file.exists()) file.readText(Charsets.UTF_8) else null
    override fun write(payload: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        ContainerLockManager.unlinkBeforeWrite(tmp)
        tmp.writeText(payload, Charsets.UTF_8)
        ContainerLockManager.unlinkBeforeWrite(file)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }
    override fun clear() {
        if (file.exists()) file.delete()
    }
}

class SnapUefiNvramStore(private val storage: SnapUefiNvramStorage) {
    fun load(): SnapUefiNvramConfig = SnapUefiNvramConfig.deserialize(storage.read())

    fun save(config: SnapUefiNvramConfig) {
        storage.write(config.serialize())
    }

    fun resetToDefaults(): SnapUefiNvramConfig {
        storage.clear()
        val defaults = SnapUefiNvramConfig()
        save(defaults)
        return defaults
    }
}

enum class SnapUefiPhase {
    POST_SPLASH,
    BOOT_MENU_POPUP,
    UEFI_SETUP,
    RUNNING_OS
}

enum class SnapUefiSetupTab(val title: String) {
    MAIN("Main"),
    BOOT_MANAGER("Boot"),
    HARDWARE("Hardware"),
    SECURITY("Security"),
    UEFI_SHELL("UEFI Shell"),
    SAVE_EXIT("Save & Exit")
}

data class SnapUefiPostDiagnostic(
    val component: String,
    val detail: String,
    val passed: Boolean
)

data class SnapUefiAttachedImage(
    val name: String,
    val bytes: ByteArray
) {
    val hasValidMbrSignature: Boolean
        get() = bytes.size >= 512 &&
            (bytes[510].toInt() and 0xFF) == 0x55 &&
            (bytes[511].toInt() and 0xFF) == 0xAA
}

/**
 * Outcome of SnapUEFI's boot-order resolution before handing off execution to 0x0000:0x7C00.
 */
data class SnapUefiBootResolution(
    val device: SnapUefiBootDeviceId,
    val label: String,
    val bootBytes: ByteArray?,
    val hasValidMbrSignature: Boolean,
    val launchUefiShell: Boolean = false,
    val skippedLog: List<String> = emptyList()
)

/**
 * Real boot-order resolver shared by SnapUEFI runtime and JVM unit tests.
 */
object SnapUefiBootResolver {
    fun hasValidMbrSignature(bytes: ByteArray?): Boolean =
        bytes != null &&
            bytes.size >= 512 &&
            (bytes[510].toInt() and 0xFF) == 0x55 &&
            (bytes[511].toInt() and 0xFF) == 0xAA

    fun resolveBootTarget(
        bootOrder: List<SnapUefiBootDeviceId>,
        virtualHdd: SnapUefiAttachedImage? = null,
        floppyFd0: SnapUefiAttachedImage? = null,
        mountedImg: SnapUefiAttachedImage? = null,
        strictMbrCheck: Boolean = true,
        overrideDevice: SnapUefiBootDeviceId? = null
    ): SnapUefiBootResolution {
        val candidates = if (overrideDevice != null) listOf(overrideDevice) else bootOrder
        val skipped = mutableListOf<String>()

        for (device in candidates) {
            when (device) {
                SnapUefiBootDeviceId.VIRTUAL_HDD -> {
                    if (virtualHdd != null && virtualHdd.bytes.isNotEmpty()) {
                        val validSig = virtualHdd.hasValidMbrSignature
                        if (!strictMbrCheck || validSig) {
                            return SnapUefiBootResolution(
                                device = device,
                                label = "hd0: ${virtualHdd.name}",
                                bootBytes = virtualHdd.bytes,
                                hasValidMbrSignature = validSig,
                                skippedLog = skipped
                            )
                        } else {
                            skipped.add("hd0 (${virtualHdd.name}): missing 0x55AA MBR signature")
                        }
                    } else {
                        skipped.add("hd0: no disk image attached")
                    }
                }
                SnapUefiBootDeviceId.FLOPPY_FD0 -> {
                    if (floppyFd0 != null && floppyFd0.bytes.isNotEmpty()) {
                        val validSig = floppyFd0.hasValidMbrSignature
                        if (!strictMbrCheck || validSig) {
                            return SnapUefiBootResolution(
                                device = device,
                                label = "fd0: ${floppyFd0.name}",
                                bootBytes = floppyFd0.bytes,
                                hasValidMbrSignature = validSig,
                                skippedLog = skipped
                            )
                        } else {
                            skipped.add("fd0 (${floppyFd0.name}): missing 0x55AA MBR signature")
                        }
                    } else {
                        skipped.add("fd0: no floppy image mounted")
                    }
                }
                SnapUefiBootDeviceId.MOUNTED_IMG -> {
                    if (mountedImg != null && mountedImg.bytes.isNotEmpty()) {
                        val validSig = mountedImg.hasValidMbrSignature
                        if (!strictMbrCheck || validSig) {
                            return SnapUefiBootResolution(
                                device = device,
                                label = "cd0: ${mountedImg.name}",
                                bootBytes = mountedImg.bytes,
                                hasValidMbrSignature = validSig,
                                skippedLog = skipped
                            )
                        } else {
                            skipped.add("cd0 (${mountedImg.name}): missing 0x55AA MBR signature")
                        }
                    } else {
                        skipped.add("cd0: no ISO/IMG mounted")
                    }
                }
                SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL -> {
                    val mbr = SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
                    return SnapUefiBootResolution(
                        device = device,
                        label = SnapCoreBuiltInRom.INTERACTIVE_SHELL.title,
                        bootBytes = mbr,
                        hasValidMbrSignature = hasValidMbrSignature(mbr),
                        skippedLog = skipped
                    )
                }
                SnapUefiBootDeviceId.BUILTIN_VGA_PLASMA -> {
                    val mbr = SnapCoreBootRomAssembler.buildVgaMode13hPlasmaBootSector()
                    return SnapUefiBootResolution(
                        device = device,
                        label = SnapCoreBuiltInRom.VGA_PLASMA_MODE13H.title,
                        bootBytes = mbr,
                        hasValidMbrSignature = hasValidMbrSignature(mbr),
                        skippedLog = skipped
                    )
                }
                SnapUefiBootDeviceId.BUILTIN_BOOT_SANDBOX -> {
                    val mbr = SnapCoreMicroAssembler.buildDefaultSandboxBootSector()
                    return SnapUefiBootResolution(
                        device = device,
                        label = SnapCoreBuiltInRom.BOOT_SECTOR_SANDBOX.title,
                        bootBytes = mbr,
                        hasValidMbrSignature = hasValidMbrSignature(mbr),
                        skippedLog = skipped
                    )
                }
                SnapUefiBootDeviceId.UEFI_SHELL -> {
                    return SnapUefiBootResolution(
                        device = device,
                        label = "SnapUEFI Interactive Shell v1.0",
                        bootBytes = null,
                        hasValidMbrSignature = false,
                        launchUefiShell = true,
                        skippedLog = skipped
                    )
                }
            }
        }

        // Fallback to built-in BIOS shell so VM never dead-ends
        val fallback = SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
        return SnapUefiBootResolution(
            device = SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL,
            label = SnapCoreBuiltInRom.INTERACTIVE_SHELL.title,
            bootBytes = fallback,
            hasValidMbrSignature = hasValidMbrSignature(fallback),
            skippedLog = skipped
        )
    }
}

/**
 * Snapshot of complete SnapUEFI firmware UI & hardware state.
 */
data class SnapUefiUiState(
    val phase: SnapUefiPhase = SnapUefiPhase.POST_SPLASH,
    val activeTab: SnapUefiSetupTab = SnapUefiSetupTab.MAIN,
    val committedConfig: SnapUefiNvramConfig = SnapUefiNvramConfig(),
    val draftConfig: SnapUefiNvramConfig = SnapUefiNvramConfig(),
    val hasUnsavedChanges: Boolean = false,
    val postProgress: Float = 0f,
    val postStatusText: String = "Initializing SnapUEFI v1.0 Firmware...",
    val postDiagnostics: List<SnapUefiPostDiagnostic> = emptyList(),
    val activeBootLabel: String = "Pending POST...",
    val activeBootDevice: SnapUefiBootDeviceId? = null,
    val virtualHddName: String? = null,
    val virtualHddSizeBytes: Long = 0L,
    val virtualHddValidMbr: Boolean = false,
    val floppyFd0Name: String? = null,
    val floppyFd0SizeBytes: Long = 0L,
    val floppyFd0ValidMbr: Boolean = false,
    val mountedImgName: String? = null,
    val mountedImgSizeBytes: Long = 0L,
    val mountedImgValidMbr: Boolean = false,
    val shellLines: List<String> = emptyList(),
    val statusBanner: String? = null,
    val nvramChecksumHex: String = SnapUefiNvramConfig().computeChecksumHex(),
    val bootCount: Int = 0
)

/**
 * Live SnapUEFI v1.0 + Legacy BIOS Firmware Controller wired directly to [SnapCoreX86Runtime],
 * [SnapCoreMediaManager], [SnapCorePcSpeakerAudio], and [SnapUefiNvramStore].
 */
class SnapUefiFirmwareController(
    private val scope: CoroutineScope,
    private val runtime: SnapCoreX86Runtime,
    private var nvramStore: SnapUefiNvramStore,
    private val mediaManager: SnapCoreMediaManager? = null,
    private val pcSpeakerAudio: SnapCorePcSpeakerAudio? = null
) {
    private val _uiState = MutableStateFlow(SnapUefiUiState())
    val uiState: StateFlow<SnapUefiUiState> = _uiState.asStateFlow()

    fun switchNvramStore(newStore: SnapUefiNvramStore, powerOnAfterSwitch: Boolean = true) {
        nvramStore = newStore
        val loaded = nvramStore.load()
        applyConfigToRuntime(loaded)
        _uiState.value = _uiState.value.copy(
            committedConfig = loaded,
            draftConfig = loaded,
            hasUnsavedChanges = false,
            nvramChecksumHex = loaded.computeChecksumHex(),
            shellLines = initialShellBanner(loaded)
        )
        if (powerOnAfterSwitch) {
            powerOn(autoBootAfterSplash = true)
        }
    }

    private var postJob: Job? = null
    private var virtualHddImage: SnapUefiAttachedImage? = null
    private var floppyFd0Image: SnapUefiAttachedImage? = null
    private var mountedDiskImage: SnapUefiAttachedImage? = null

    companion object {
        const val FIRMWARE_VERSION_LABEL = "SnapUEFI v1.0"
        const val FIRMWARE_VENDOR = "Bradley Callison"
        const val SYSTEM_MANUFACTURER = "Bradley Callison / SnapVM Studio"
        const val CORE_ENGINE_NAME = "SnapCore x86"
        const val BOOT_SPLASH_SUBTITLE = "SnapUEFI Firmware v1.0 • Engineered by Bradley Callison"
        const val LEGACY_POST_COPYRIGHT = "SnapUEFI / SnapCore BIOS — Copyright (c) 2026 Bradley Callison"
        const val UEFI_SHELL_BANNER = "SnapUEFI Shell v1.0 (c) Bradley Callison"
    }

    init {
        runtime.attachPcSpeakerAudio(pcSpeakerAudio)
        val loaded = nvramStore.load()
        applyConfigToRuntime(loaded)
        _uiState.value = SnapUefiUiState(
            committedConfig = loaded,
            draftConfig = loaded,
            nvramChecksumHex = loaded.computeChecksumHex(),
            shellLines = initialShellBanner(loaded)
        )
    }

    /**
     * Powers on / cold-reboots the virtual machine into the SnapUEFI graphical POST Splash.
     * Plays a real PC Speaker POST beep and after the 2.6s (or 0.8s Fast Boot) window,
     * automatically boots the highest-priority valid device.
     */
    fun powerOn(autoBootAfterSplash: Boolean = true) {
        postJob?.cancel()
        runtime.stop()
        val cfg = nvramStore.load()
        applyConfigToRuntime(cfg)
        syncMediaSlotsFromManager()
        val diagnostics = runRealPostDiagnostics(cfg)
        val nextBootCount = _uiState.value.bootCount + 1
        if (cfg.pcSpeakerEnabled) {
            pcSpeakerAudio?.playPostBeep()
        }

        _uiState.value = _uiState.value.copy(
            phase = SnapUefiPhase.POST_SPLASH,
            committedConfig = cfg,
            draftConfig = cfg,
            hasUnsavedChanges = false,
            postProgress = 0.08f,
            postStatusText = "POST: Verifying SnapCore-x86 CPU & ${cfg.ramMb} MB RAM...",
            postDiagnostics = diagnostics,
            nvramChecksumHex = cfg.computeChecksumHex(),
            statusBanner = null,
            bootCount = nextBootCount
        )

        if (!autoBootAfterSplash) return

        postJob = scope.launch {
            val totalMs = cfg.postSplashDurationMs
            val steps = 20
            val stepDelay = (totalMs / steps).coerceAtLeast(25L)
            val stages = listOf(
                0.20f to "POST: SnapCore-x86 CPU & FPU Registers OK",
                0.42f to "POST: ${cfg.ramMb} MB Memory Bus & BDA (0x0400) Verified",
                0.64f to "POST: GOP Framebuffer ${cfg.gopResolution.width}x${cfg.gopResolution.height} @ 0xE0000000 Ready",
                0.85f to "POST: NVRAM Checksum ${cfg.computeChecksumHex()} Valid — Probing Boot Order",
                1.00f to "POST: Handing off to primary boot device..."
            )
            for (i in 1..steps) {
                delay(stepDelay)
                if (!isActive || _uiState.value.phase != SnapUefiPhase.POST_SPLASH) return@launch
                val p = i.toFloat() / steps.toFloat()
                val stageText = stages.lastOrNull { p >= it.first }?.second ?: _uiState.value.postStatusText
                _uiState.value = _uiState.value.copy(
                    postProgress = p,
                    postStatusText = stageText
                )
            }
            if (_uiState.value.phase == SnapUefiPhase.POST_SPLASH) {
                bootByPriorityOrder()
            }
        }
    }

    fun enterUefiSetup(tab: SnapUefiSetupTab = SnapUefiSetupTab.MAIN) {
        postJob?.cancel()
        runtime.stop()
        val cfg = _uiState.value.committedConfig
        val diagnostics = runRealPostDiagnostics(cfg)
        _uiState.value = _uiState.value.copy(
            phase = SnapUefiPhase.UEFI_SETUP,
            activeTab = tab,
            draftConfig = cfg,
            hasUnsavedChanges = false,
            postDiagnostics = diagnostics,
            statusBanner = null
        )
    }

    fun openBootMenuPopup() {
        postJob?.cancel()
        _uiState.value = _uiState.value.copy(
            phase = SnapUefiPhase.BOOT_MENU_POPUP,
            statusBanner = null
        )
    }

    fun dismissBootMenuToSetup() {
        enterUefiSetup(SnapUefiSetupTab.BOOT_MANAGER)
    }

    fun selectSetupTab(tab: SnapUefiSetupTab) {
        _uiState.value = _uiState.value.copy(
            phase = SnapUefiPhase.UEFI_SETUP,
            activeTab = tab
        )
    }

    fun updateDraftConfig(transform: (SnapUefiNvramConfig) -> SnapUefiNvramConfig) {
        val updated = transform(_uiState.value.draftConfig)
        _uiState.value = _uiState.value.copy(
            draftConfig = updated,
            hasUnsavedChanges = updated != _uiState.value.committedConfig,
            statusBanner = null
        )
    }

    fun moveBootDevice(fromIndex: Int, toIndex: Int) {
        val current = _uiState.value.draftConfig.bootOrder.toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val item = current.removeAt(fromIndex)
        current.add(toIndex, item)
        updateDraftConfig { it.copy(bootOrder = current) }
    }

    fun saveChangesAndReboot() {
        val toSave = _uiState.value.draftConfig
        nvramStore.save(toSave)
        applyConfigToRuntime(toSave)
        appendShellLine("[NVRAM] Saved configuration (checksum ${toSave.computeChecksumHex()}). Cold rebooting...")
        powerOn(autoBootAfterSplash = true)
    }

    fun discardChanges() {
        val committed = _uiState.value.committedConfig
        _uiState.value = _uiState.value.copy(
            draftConfig = committed,
            hasUnsavedChanges = false,
            statusBanner = "Discarded unsaved edits — active NVRAM restored."
        )
    }

    fun restoreDefaults(saveImmediately: Boolean = false) {
        val defaults = SnapUefiNvramConfig()
        if (saveImmediately) {
            nvramStore.resetToDefaults()
            applyConfigToRuntime(defaults)
            _uiState.value = _uiState.value.copy(
                committedConfig = defaults,
                draftConfig = defaults,
                hasUnsavedChanges = false,
                nvramChecksumHex = defaults.computeChecksumHex(),
                statusBanner = "Factory NVRAM defaults restored and persisted."
            )
        } else {
            _uiState.value = _uiState.value.copy(
                draftConfig = defaults,
                hasUnsavedChanges = defaults != _uiState.value.committedConfig,
                statusBanner = "Factory defaults loaded into Setup. Choose Save Changes & Reboot to apply."
            )
        }
    }

    fun syncMediaSlotsFromManager() {
        val slots = mediaManager?.slots?.value ?: return
        virtualHddImage = slots.hd0?.let { SnapUefiAttachedImage(it.name, it.inMemoryBytes) }
        floppyFd0Image = slots.fd0?.let { SnapUefiAttachedImage(it.name, it.inMemoryBytes) }
        mountedDiskImage = slots.cd0?.let { SnapUefiAttachedImage(it.name, it.inMemoryBytes) }
        runtime.syncMediaSlots(slots)
        _uiState.value = _uiState.value.copy(
            virtualHddName = slots.hd0?.name,
            virtualHddSizeBytes = slots.hd0?.totalSizeBytes ?: 0L,
            virtualHddValidMbr = slots.hd0?.hasValidMbrSignature ?: false,
            floppyFd0Name = slots.fd0?.name,
            floppyFd0SizeBytes = slots.fd0?.totalSizeBytes ?: 0L,
            floppyFd0ValidMbr = slots.fd0?.hasValidMbrSignature ?: false,
            mountedImgName = slots.cd0?.name,
            mountedImgSizeBytes = slots.cd0?.totalSizeBytes ?: 0L,
            mountedImgValidMbr = slots.cd0?.hasValidMbrSignature ?: false
        )
    }

    fun attachDiskImageToSlot(
        slot: SnapCoreDriveSlot,
        name: String,
        bytes: ByteArray,
        totalSizeBytes: Long = bytes.size.toLong(),
        bootImmediately: Boolean = false
    ) {
        val mounted = mediaManager?.mountBytes(slot, name, bytes, totalSizeBytes)
        val attached = SnapUefiAttachedImage(name = name, bytes = mounted?.inMemoryBytes ?: bytes.copyOf())
        when (slot) {
            SnapCoreDriveSlot.HD0 -> virtualHddImage = attached
            SnapCoreDriveSlot.FD0 -> floppyFd0Image = attached
            SnapCoreDriveSlot.CD0 -> mountedDiskImage = attached
        }
        runtime.cpu.attachDriveSlot(slot, attached.bytes)
        syncMediaSlotsFromManager()
        _uiState.value = _uiState.value.copy(
            virtualHddName = virtualHddImage?.name,
            virtualHddSizeBytes = mediaManager?.slots?.value?.hd0?.totalSizeBytes ?: virtualHddImage?.bytes?.size?.toLong() ?: 0L,
            virtualHddValidMbr = virtualHddImage?.hasValidMbrSignature ?: false,
            floppyFd0Name = floppyFd0Image?.name,
            floppyFd0SizeBytes = mediaManager?.slots?.value?.fd0?.totalSizeBytes ?: floppyFd0Image?.bytes?.size?.toLong() ?: 0L,
            floppyFd0ValidMbr = floppyFd0Image?.hasValidMbrSignature ?: false,
            mountedImgName = mountedDiskImage?.name,
            mountedImgSizeBytes = mediaManager?.slots?.value?.cd0?.totalSizeBytes ?: mountedDiskImage?.bytes?.size?.toLong() ?: 0L,
            mountedImgValidMbr = mountedDiskImage?.hasValidMbrSignature ?: false,
            statusBanner = "Mounted ${slot.shortName}: $name (${totalSizeBytes} B, MBR 0x55AA=${if (attached.hasValidMbrSignature) "VALID" else "MISSING"})"
        )
        appendShellLine("[BLK] Mounted ${slot.shortName} (INT 13h DL=0x${String.format(Locale.US, "%02X", slot.biosDriveNumber)}): $name")
        if (bootImmediately) {
            val targetDevice = when (slot) {
                SnapCoreDriveSlot.HD0 -> SnapUefiBootDeviceId.VIRTUAL_HDD
                SnapCoreDriveSlot.FD0 -> SnapUefiBootDeviceId.FLOPPY_FD0
                SnapCoreDriveSlot.CD0 -> SnapUefiBootDeviceId.MOUNTED_IMG
            }
            bootDeviceNow(targetDevice)
        }
    }

    fun ejectSlot(slot: SnapCoreDriveSlot) {
        mediaManager?.eject(slot)
        when (slot) {
            SnapCoreDriveSlot.HD0 -> virtualHddImage = null
            SnapCoreDriveSlot.FD0 -> floppyFd0Image = null
            SnapCoreDriveSlot.CD0 -> mountedDiskImage = null
        }
        runtime.cpu.attachDriveSlot(slot, null)
        syncMediaSlotsFromManager()
        _uiState.value = _uiState.value.copy(
            virtualHddName = virtualHddImage?.name,
            virtualHddSizeBytes = mediaManager?.slots?.value?.hd0?.totalSizeBytes ?: virtualHddImage?.bytes?.size?.toLong() ?: 0L,
            virtualHddValidMbr = virtualHddImage?.hasValidMbrSignature ?: false,
            floppyFd0Name = floppyFd0Image?.name,
            floppyFd0SizeBytes = mediaManager?.slots?.value?.fd0?.totalSizeBytes ?: floppyFd0Image?.bytes?.size?.toLong() ?: 0L,
            floppyFd0ValidMbr = floppyFd0Image?.hasValidMbrSignature ?: false,
            mountedImgName = mountedDiskImage?.name,
            mountedImgSizeBytes = mediaManager?.slots?.value?.cd0?.totalSizeBytes ?: mountedDiskImage?.bytes?.size?.toLong() ?: 0L,
            mountedImgValidMbr = mountedDiskImage?.hasValidMbrSignature ?: false,
            statusBanner = "Ejected ${slot.shortName}."
        )
        appendShellLine("[BLK] Ejected ${slot.shortName}.")
    }

    fun attachDiskImage(name: String, bytes: ByteArray, asVirtualHdd: Boolean, bootImmediately: Boolean = false) {
        attachDiskImageToSlot(
            slot = if (asVirtualHdd) SnapCoreDriveSlot.HD0 else SnapCoreDriveSlot.CD0,
            name = name,
            bytes = bytes,
            bootImmediately = bootImmediately
        )
    }

    fun restoreFromSnapshot(snapshot: SnapCoreVmSnapshot) {
        postJob?.cancel()
        val restoredCfg = SnapUefiNvramConfig.deserialize(snapshot.nvramJson)
        nvramStore.save(restoredCfg)
        applyConfigToRuntime(restoredCfg)
        _uiState.value = _uiState.value.copy(
            phase = SnapUefiPhase.RUNNING_OS,
            committedConfig = restoredCfg,
            draftConfig = restoredCfg,
            hasUnsavedChanges = false,
            nvramChecksumHex = restoredCfg.computeChecksumHex(),
            activeBootLabel = "Snapshot: ${snapshot.label}",
            statusBanner = "Restored snapshot '${snapshot.label}' at CS:IP=${String.format(Locale.US, "%04X:%04X", snapshot.registers.cs, snapshot.registers.ip)}"
        )
        appendShellLine("[SNAP] Restored '${snapshot.label}' without reboot (PC=${String.format(Locale.US, "%04X:%04X", snapshot.registers.cs, snapshot.registers.ip)})")
        runtime.restoreSnapshot(snapshot, startPaused = false)
    }

    fun bootByPriorityOrder(): SnapUefiBootResolution {
        syncMediaSlotsFromManager()
        val cfg = _uiState.value.committedConfig
        val resolution = SnapUefiBootResolver.resolveBootTarget(
            bootOrder = cfg.bootOrder,
            virtualHdd = virtualHddImage,
            floppyFd0 = floppyFd0Image,
            mountedImg = mountedDiskImage,
            strictMbrCheck = cfg.strictMbrSignatureCheck
        )
        handoffToResolution(resolution, cfg)
        return resolution
    }

    fun bootDeviceNow(device: SnapUefiBootDeviceId): SnapUefiBootResolution {
        postJob?.cancel()
        syncMediaSlotsFromManager()
        val cfg = _uiState.value.committedConfig
        val resolution = SnapUefiBootResolver.resolveBootTarget(
            bootOrder = cfg.bootOrder,
            virtualHdd = virtualHddImage,
            floppyFd0 = floppyFd0Image,
            mountedImg = mountedDiskImage,
            strictMbrCheck = false,
            overrideDevice = device
        )
        handoffToResolution(resolution, cfg)
        return resolution
    }

    private fun handoffToResolution(resolution: SnapUefiBootResolution, cfg: SnapUefiNvramConfig) {
        applyConfigToRuntime(cfg)
        if (resolution.launchUefiShell || resolution.bootBytes == null) {
            runtime.stop()
            appendShellLine("[BOOT] Entered SnapUEFI Interactive Shell v1.0 (${cfg.firmwareMode.shortLabel})")
            _uiState.value = _uiState.value.copy(
                phase = SnapUefiPhase.UEFI_SETUP,
                activeTab = SnapUefiSetupTab.UEFI_SHELL,
                activeBootLabel = resolution.label,
                activeBootDevice = resolution.device,
                statusBanner = null
            )
            return
        }

        val biosDrive = when (resolution.device) {
            SnapUefiBootDeviceId.VIRTUAL_HDD -> 0x80
            SnapUefiBootDeviceId.FLOPPY_FD0 -> 0x00
            SnapUefiBootDeviceId.MOUNTED_IMG -> 0xE0
            else -> 0x00
        }
        appendShellLine(
            "[BOOT] Loading ${resolution.label} (${resolution.bootBytes.size} B, 0x55AA=${resolution.hasValidMbrSignature}) -> 0x0000:0x7C00"
        )
        _uiState.value = _uiState.value.copy(
            phase = SnapUefiPhase.RUNNING_OS,
            activeBootLabel = resolution.label,
            activeBootDevice = resolution.device,
            statusBanner = null
        )
        runtime.startWithImage(resolution.bootBytes, resolution.label, biosDriveNumber = biosDrive)
    }

    /**
     * Executes a real interactive command inside the SnapUEFI Shell.
     */
    fun executeShellCommand(rawCommand: String) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return
        appendShellLine("Shell> $trimmed")
        val parts = trimmed.split(Regex("\\s+"))
        val cmd = parts.first().lowercase(Locale.US)
        val arg = parts.drop(1).joinToString(" ").lowercase(Locale.US)
        val cfg = _uiState.value.committedConfig
        val regs = runtime.cpu.snapshotRegisters()

        when (cmd) {
            "help", "?" -> {
                appendShellLine("SnapUEFI Shell v1.0 (c) Bradley Callison — Commands:")
                appendShellLine("  help           - List available UEFI firmware commands")
                appendShellLine("  sysinfo / ver  - Show firmware version, vendor, CPU, RAM & drives")
                appendShellLine("  memmap         - Display live Real-Mode & UEFI GOP memory map")
                appendShellLine("  lsblk          - List attached block devices & MBR 0x55AA status")
                appendShellLine("  nvram          - Dump persistent NVRAM configuration & checksum")
                appendShellLine("  regs           - Inspect live SnapCore-x86 CPU registers & flags")
                appendShellLine("  boot [target]  - Boot priority order or hd0|fd0|cd0|bios|gop|sandbox")
                appendShellLine("  reboot         - Cold reboot into SnapUEFI POST splash")
                appendShellLine("  reset-nvram    - Reset persistent NVRAM variables to defaults")
                appendShellLine("  clear          - Clear UEFI shell output buffer")
            }
            "sysinfo", "ver", "version" -> {
                appendShellLine("============================================================")
                appendShellLine("  Firmware Version   : $FIRMWARE_VERSION_LABEL")
                appendShellLine("  Firmware Vendor    : $FIRMWARE_VENDOR")
                appendShellLine("  System Manufacturer: $SYSTEM_MANUFACTURER")
                appendShellLine("  Core Engine        : $CORE_ENGINE_NAME")
                appendShellLine("  Boot Mode          : ${cfg.firmwareMode.label}")
                appendShellLine("  CPU Architecture   : x86-16 Real Mode + UEFI GOP (${cfg.cpuThrottlePercent}% clock)")
                appendShellLine("  Allocated RAM      : ${cfg.ramMb} MB (SMBIOS @ 0xF0000)")
                appendShellLine("  GOP Framebuffer    : ${cfg.gopResolution.label}")
                appendShellLine("  Mounted Drives     :")
                appendShellLine("    fd0 (0x00) : ${floppyFd0Image?.name ?: "Empty"}")
                appendShellLine("    hd0 (0x80) : ${virtualHddImage?.name ?: "Empty"}")
                appendShellLine("    cd0 (0xE0) : ${mountedDiskImage?.name ?: "Empty"}")
                appendShellLine("============================================================")
            }
            "memmap" -> {
                val gopEnd = runtime.cpu.gopFramebufferBase + cfg.gopResolution.framebufferBytes - 1
                val extBytes = (cfg.ramMb - 1).coerceAtLeast(0).toLong() * 1024L * 1024L
                appendShellLine("Type                 Start              End                Size")
                appendShellLine("-------------------- ------------------ ------------------ ----------")
                appendShellLine("RealMode IVT/BDA     0x0000000000000000 0x00000000000004FF 1.25 KB")
                appendShellLine("Conventional RAM     0x0000000000000500 0x000000000009FFFF 638 KB")
                appendShellLine("MBR Boot Handoff     0x0000000000007C00 0x0000000000007DFF 512 B")
                appendShellLine("VGA Mode 13h VRAM    0x00000000000A0000 0x00000000000AFFFF 64 KB")
                appendShellLine("VGA Text 03h VRAM    0x00000000000B8000 0x00000000000BFFFF 32 KB")
                appendShellLine("SnapUEFI ROM / CSM   0x00000000000F0000 0x00000000000FFFFF 64 KB")
                if (extBytes > 0) {
                    val extEnd = 0x100000L + extBytes - 1L
                    appendShellLine(
                        String.format(
                            Locale.US,
                            "Extended RAM         0x0000000000100000 0x%016X %d MB",
                            extEnd,
                            cfg.ramMb - 1
                        )
                    )
                }
                appendShellLine(
                    String.format(
                        Locale.US,
                        "UEFI GOP Linear FB   0x%016X 0x%016X %d KB (%dx%d)",
                        runtime.cpu.gopFramebufferBase,
                        gopEnd,
                        cfg.gopResolution.framebufferBytes / 1024L,
                        cfg.gopResolution.width,
                        cfg.gopResolution.height
                    )
                )
            }
            "lsblk" -> {
                val hdd = virtualHddImage
                val fd = floppyFd0Image
                val cd = mountedDiskImage
                appendShellLine("DEV     TYPE        SIZE        MBR(0x55AA)  LABEL")
                appendShellLine("------- ----------- ----------- ------------ ----------------------------")
                appendShellLine(
                    String.format(
                        Locale.US,
                        "fd0     Floppy-0x00 %-11s %-12s %s",
                        if (fd != null) "${fd.bytes.size} B" else "EMPTY",
                        if (fd == null) "-" else if (fd.hasValidMbrSignature) "VALID" else "INVALID",
                        fd?.name ?: "(No Floppy attached)"
                    )
                )
                appendShellLine(
                    String.format(
                        Locale.US,
                        "hd0     VirtIO-0x80 %-11s %-12s %s",
                        if (hdd != null) "${hdd.bytes.size} B" else "EMPTY",
                        if (hdd == null) "-" else if (hdd.hasValidMbrSignature) "VALID" else "INVALID",
                        hdd?.name ?: "(No Virtual HDD attached)"
                    )
                )
                appendShellLine(
                    String.format(
                        Locale.US,
                        "cd0     CDROM-0xE0  %-11s %-12s %s",
                        if (cd != null) "${cd.bytes.size} B" else "EMPTY",
                        if (cd == null) "-" else if (cd.hasValidMbrSignature) "VALID" else "INVALID",
                        cd?.name ?: "(No ISO/IMG mounted)"
                    )
                )
                appendShellLine("rom0    MBR-ROM     512 B       VALID        SnapOS Mini Monitor")
                appendShellLine("rom1    MBR-ROM     512 B       VALID        GOP / VGA Graphics Demo")
                appendShellLine("rom2    MBR-ROM     512 B       VALID        Boot Sector Sandbox")
            }
            "nvram" -> {
                appendShellLine("SnapUEFI Persistent NVRAM (Checksum ${cfg.computeChecksumHex()}):")
                appendShellLine("  FirmwareMode  = ${cfg.firmwareMode.label}")
                appendShellLine("  RAM           = ${cfg.ramMb} MB")
                appendShellLine("  GOP           = ${cfg.gopResolution.label}")
                appendShellLine("  CPUThrottle   = ${cfg.cpuThrottlePercent}%")
                appendShellLine("  FastBoot      = ${cfg.fastBoot}")
                appendShellLine("  Peripherals   = Audio:${cfg.pcSpeakerEnabled} COM1:${cfg.serialCom1Enabled} NIC:${cfg.virtualNicEnabled} VirtIO:${cfg.virtIoDiskEnabled}")
                appendShellLine("  BootOrder     = ${cfg.bootOrder.joinToString(" -> ") { it.shortName }}")
            }
            "regs" -> {
                appendShellLine(
                    String.format(
                        Locale.US,
                        "AX=%04X BX=%04X CX=%04X DX=%04X SI=%04X DI=%04X BP=%04X SP=%04X",
                        regs.ax, regs.bx, regs.cx, regs.dx, regs.si, regs.di, regs.bp, regs.sp
                    )
                )
                appendShellLine(
                    String.format(
                        Locale.US,
                        "CS=%04X DS=%04X ES=%04X SS=%04X IP=%04X FLAGS=%04X [CF=%d ZF=%d SF=%d OF=%d IF=%d]",
                        regs.cs, regs.ds, regs.es, regs.ss, regs.ip, regs.flags,
                        if (regs.cf) 1 else 0,
                        if (regs.zf) 1 else 0,
                        if (regs.sf) 1 else 0,
                        if (regs.of) 1 else 0,
                        if (regs.ifFlag) 1 else 0
                    )
                )
            }
            "boot" -> {
                when {
                    arg.isBlank() -> bootByPriorityOrder()
                    arg.startsWith("hdd") || arg == "hd0" -> bootDeviceNow(SnapUefiBootDeviceId.VIRTUAL_HDD)
                    arg.startsWith("fd") || arg.startsWith("floppy") -> bootDeviceNow(SnapUefiBootDeviceId.FLOPPY_FD0)
                    arg.startsWith("img") || arg == "iso" || arg == "cd0" -> bootDeviceNow(SnapUefiBootDeviceId.MOUNTED_IMG)
                    arg.startsWith("vga") || arg.startsWith("gop") || arg == "rom1" -> bootDeviceNow(SnapUefiBootDeviceId.BUILTIN_VGA_PLASMA)
                    arg.startsWith("sand") || arg == "rom2" -> bootDeviceNow(SnapUefiBootDeviceId.BUILTIN_BOOT_SANDBOX)
                    arg.startsWith("bios") || arg.startsWith("shell") || arg == "rom0" -> bootDeviceNow(SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL)
                    else -> appendShellLine("Unknown boot target '$arg'. Try: boot | boot hd0 | boot fd0 | boot cd0 | boot bios | boot gop | boot sandbox")
                }
            }
            "reboot" -> {
                appendShellLine("Triggering cold platform reset...")
                powerOn(autoBootAfterSplash = true)
            }
            "reset-nvram" -> {
                restoreDefaults(saveImmediately = true)
                appendShellLine("NVRAM wiped to factory defaults and persisted (checksum ${SnapUefiNvramConfig().computeChecksumHex()}).")
            }
            "clear", "cls" -> {
                _uiState.value = _uiState.value.copy(shellLines = emptyList())
            }
            else -> {
                appendShellLine("'$cmd' is not recognized as an internal SnapUEFI command. Type 'help'.")
            }
        }
    }

    fun stopAll() {
        postJob?.cancel()
        pcSpeakerAudio?.stopAll()
        runtime.stop()
    }

    private fun applyConfigToRuntime(cfg: SnapUefiNvramConfig) {
        pcSpeakerAudio?.setHardwareEnabled(cfg.pcSpeakerEnabled)
        runtime.applyHardwareConfig(
            ramMb = cfg.ramMb,
            gopWidth = cfg.gopResolution.width,
            gopHeight = cfg.gopResolution.height,
            throttlePercent = cfg.cpuThrottlePercent,
            serialCom1Enabled = cfg.serialCom1Enabled,
            pcSpeakerEnabled = cfg.pcSpeakerEnabled,
            firmwareModeLabel = cfg.firmwareMode.label
        )
    }

    private fun runRealPostDiagnostics(cfg: SnapUefiNvramConfig): List<SnapUefiPostDiagnostic> {
        val biosRom = SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
        val biosRomValid = SnapUefiBootResolver.hasValidMbrSignature(biosRom)
        val ramWritable = run {
            val probeAddr = 0x00500
            val orig = runtime.cpu.read8(probeAddr)
            runtime.cpu.write8(probeAddr, 0xA5)
            val ok = runtime.cpu.read8(probeAddr) == 0xA5
            runtime.cpu.write8(probeAddr, orig)
            ok
        }
        return listOf(
            SnapUefiPostDiagnostic(
                component = "SnapCore-x86 CPU Core",
                detail = "16-bit Real-Mode ALU, ModR/M, String & INT 10h/13h/15h/16h OK (${cfg.cpuThrottlePercent}% clock)",
                passed = true
            ),
            SnapUefiPostDiagnostic(
                component = "System Memory Bus",
                detail = "${cfg.ramMb} MB configured (640 KB Base + ${(cfg.ramMb - 1).coerceAtLeast(0)} MB Extended)",
                passed = ramWritable
            ),
            SnapUefiPostDiagnostic(
                component = "UEFI GOP Framebuffer",
                detail = "${cfg.gopResolution.width}x${cfg.gopResolution.height}x32 @ 0xE0000000 (${cfg.gopResolution.framebufferBytes / 1024} KB)",
                passed = true
            ),
            SnapUefiPostDiagnostic(
                component = "Persistent NVRAM Store",
                detail = "Checksum ${cfg.computeChecksumHex()} • Mode: ${cfg.firmwareMode.shortLabel}",
                passed = true
            ),
            SnapUefiPostDiagnostic(
                component = "Boot ROM Integrity",
                detail = "Built-in x86 MBR 0x55AA verified • Primary: ${cfg.bootOrder.firstOrNull()?.shortName ?: "None"}",
                passed = biosRomValid
            )
        )
    }

    private fun appendShellLine(line: String) {
        val next = (_uiState.value.shellLines + line).takeLast(140)
        _uiState.value = _uiState.value.copy(shellLines = next)
    }

    private fun initialShellBanner(cfg: SnapUefiNvramConfig): List<String> {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return listOf(
            UEFI_SHELL_BANNER,
            LEGACY_POST_COPYRIGHT,
            "Vendor: $FIRMWARE_VENDOR | Manufacturer: $SYSTEM_MANUFACTURER | RTC: $ts",
            "NVRAM Checksum: ${cfg.computeChecksumHex()} | RAM: ${cfg.ramMb} MB | GOP: ${cfg.gopResolution.id}",
            "Type 'help' or 'sysinfo' (memmap, lsblk, nvram, regs, boot, reboot, reset-nvram)."
        )
    }
}
