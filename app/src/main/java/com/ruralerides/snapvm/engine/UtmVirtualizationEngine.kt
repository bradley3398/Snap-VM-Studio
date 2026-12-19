package com.ruralerides.snapvm.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.ruralerides.snapvm.data.VirtualMachineEntity
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

data class UtmDriveSpec(
    val imageName: String,
    val imageType: String,
    val iface: String,
    val readOnly: Boolean
)

data class UtmPortForwardRule(
    val protocol: String = "TCP",
    val guestPort: Int,
    val hostPort: Int,
    val hostAddress: String = "127.0.0.1"
) {
    fun toQemuHostFwdRule(): String {
        val proto = if (protocol.equals("udp", ignoreCase = true)) "udp" else "tcp"
        val hostAddr = hostAddress.trim()
        return "$proto:$hostAddr:$hostPort-:$guestPort"
    }
}

data class UtmParsedConfig(
    val name: String,
    val notes: String,
    val architecture: String,
    val targetMachine: String,
    val cpuCores: Int,
    val ramLimitMb: Int,
    val uefiBoot: Boolean,
    val hypervisor: Boolean,
    val tpm2Enabled: Boolean,
    val rngEnabled: Boolean,
    val tcgTbSizeMb: Int,
    val vgaHardware: String,
    val soundHardware: String,
    val nicHardware: String,
    val ethernetEnabled: Boolean,
    val directoryShareMode: String,
    val drives: List<UtmDriveSpec>,
    val customCliFlags: String,
    val iconName: String = "",
    val portForwardRules: List<UtmPortForwardRule> = emptyList(),
    val tsoEnabled: Boolean = false,
    val clipboardSharing: Boolean = true,
    val directoryShareReadOnly: Boolean = false
)

data class UtmUpstreamStatus(
    val checking: Boolean = false,
    val checkedAtEpochMs: Long = 0L,
    val latestVersionTag: String? = null,
    val releaseTitle: String? = null,
    val publishedAtIso: String? = null,
    val releaseNotesSummary: String? = null,
    val releasePageUrl: String = "https://github.com/utmapp/UTM/releases/latest",
    val dmgOrZipDownloadUrl: String? = null,
    val dmgOrZipAssetName: String? = null,
    val virtioWddmLatestTag: String? = null,
    val virtioWddmDownloadUrl: String? = null,
    val statusMessage: String = "Ready to check latest utmapp/UTM upstream release",
    val errorMessage: String? = null
)

data class UtmImportResult(
    val vm: VirtualMachineEntity,
    val parsedConfig: UtmParsedConfig?,
    val extractedFiles: List<File>,
    val totalExtractedBytes: Long,
    val summary: String
)

data class UtmExportResult(
    val success: Boolean,
    val fileName: String,
    val displayPath: String,
    val includedDisk: Boolean = false,
    val mediaStoreUri: Uri? = null,
    val error: String? = null
)

/**
 * Parses and serializes real Apple PropertyList XML `config.plist` and `.utm` / `.utm.zip`
 * virtual machine bundles from UTM (`https://github.com/utmapp/UTM`).
 */
object UtmBundleCodec {

    private val DISK_EXTENSIONS = setOf("qcow2", "img", "raw", "vmdk", "vhdx", "vdi")
    private val BIOS_EXTENSIONS = setOf("fd", "bin", "rom")

    fun sanitizeBundleBaseName(vmName: String): String {
        return vmName
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "SnapVM_UTM" }
    }

    fun sanitizeExportZipFileName(vmName: String): String {
        return "${sanitizeBundleBaseName(vmName)}.utm.zip"
    }

    fun parseConfigPlist(
        plistXml: String,
        fallbackName: String = "Imported UTM VM"
    ): UtmParsedConfig {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val builder = factory.newDocumentBuilder()
        // Ignore remote Apple DTD resolution offline
        builder.setEntityResolver { _, _ ->
            org.xml.sax.InputSource(ByteArrayInputStream(ByteArray(0)))
        }
        val cleanedXml = plistXml.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val doc = builder.parse(ByteArrayInputStream(cleanedXml.toByteArray(StandardCharsets.UTF_8)))
        val rootElement = doc.documentElement
        val topDictElement = childElements(rootElement).firstOrNull { it.tagName == "dict" }
            ?: throw IllegalArgumentException("Invalid UTM config.plist: missing top-level <dict>.")

        val root = parseDict(topDictElement)
        val info = asDict(root["Information"])
        val system = asDict(root["System"])
        val qemu = asDict(root["QEMU"])
        val sharing = asDict(root["Sharing"])
        val displays = asList(root["Displays"]).mapNotNull { asDictOrNull(it) }
        val soundList = asList(root["Sound"]).mapNotNull { asDictOrNull(it) }
        val networkList = asList(root["Network"]).mapNotNull { asDictOrNull(it) }
        val drivesList = asList(root["Drives"]).mapNotNull { asDictOrNull(it) }

        val rawName = asString(info["Name"]).ifBlank { fallbackName }
        val notes = asString(info["Notes"])
        val iconName = asString(info["Icon"])

        val rawArch = asString(system["Architecture"]).lowercase(Locale.US)
        val arch = when (rawArch) {
            "arm64", "aarch64" -> QemuCommandBuilder.ARCH_AARCH64
            "x86_64", "amd64" -> QemuCommandBuilder.ARCH_X86_64
            "i386", "x86" -> QemuCommandBuilder.ARCH_I386
            "ppc", "ppc64" -> "ppc"
            "riscv64" -> "riscv64"
            else -> QemuCommandBuilder.ARCH_AARCH64
        }
        val rawTarget = asString(system["Target"]).ifBlank {
            when (arch) {
                QemuCommandBuilder.ARCH_AARCH64 -> "virt"
                QemuCommandBuilder.ARCH_X86_64 -> "q35"
                QemuCommandBuilder.ARCH_I386 -> "pc"
                "ppc" -> "mac99"
                else -> "virt"
            }
        }
        val cpuCountRaw = asInt(system["CPUCount"], defaultVal = 4)
        val cpuCores = if (cpuCountRaw <= 0) 4 else cpuCountRaw.coerceIn(1, 8)
        val ramMb = asInt(system["MemorySize"], defaultVal = 2048).coerceIn(256, 16384)
        val jitCacheMb = asInt(system["JITCacheSize"], defaultVal = 512).let {
            if (it <= 0) 512 else it.coerceIn(128, 2048)
        }

        val uefiBoot = asBool(qemu["UEFIBoot"], defaultVal = arch == QemuCommandBuilder.ARCH_AARCH64)
        val hypervisor = asBool(qemu["Hypervisor"], defaultVal = true)
        val tpm2 = asBool(qemu["TPMDevice"], defaultVal = false)
        val rng = asBool(qemu["RNGDevice"], defaultVal = true)
        val tso = asBool(qemu["TSO"], defaultVal = false)

        val extraArgs = asList(qemu["AdditionalArguments"]).mapNotNull { item ->
            when (item) {
                is String -> item.trim().takeIf { it.isNotBlank() }
                is Map<*, *> -> (item["String"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                else -> null
            }
        }.joinToString(" ")

        val rawDisplayHw = displays.firstOrNull()?.let { asString(it["Hardware"]) }.orEmpty()
        val vgaHardware = normalizeUtmVgaCard(rawDisplayHw, arch)

        val firstNet = networkList.firstOrNull()
        val netMode = firstNet?.let { asString(it["Mode"]) }.orEmpty()
        val ethernetEnabled = !netMode.equals("None", ignoreCase = true)
        val nicHardware = firstNet?.let { asString(it["Hardware"]) }?.takeIf { it.isNotBlank() }
            ?: "virtio-net-pci"
        val portForwardRules = asList(firstNet?.get("PortForward")).mapNotNull { entry ->
            val pf = asDictOrNull(entry) ?: return@mapNotNull null
            val guestPort = asInt(pf["GuestPort"], defaultVal = 0)
            val hostPort = asInt(pf["HostPort"], defaultVal = 0)
            if (guestPort !in 1..65535 || hostPort !in 1..65535) return@mapNotNull null
            UtmPortForwardRule(
                protocol = asString(pf["Protocol"]).ifBlank { "TCP" },
                guestPort = guestPort,
                hostPort = hostPort,
                hostAddress = asString(pf["HostAddress"]).ifBlank { "127.0.0.1" }
            )
        }

        val firstSound = soundList.firstOrNull()
        val soundHardware = if (soundList.isEmpty()) {
            "none"
        } else {
            firstSound?.let { asString(it["Hardware"]) }?.takeIf { it.isNotBlank() } ?: "intel-hda"
        }

        val shareModeRaw = asString(sharing["DirectoryShareMode"])
        val shareMode = when {
            shareModeRaw.equals("WebDAV", ignoreCase = true) -> "smb"
            shareModeRaw.equals("VirtFS", ignoreCase = true) -> "virtio-9p"
            else -> "virtio-9p"
        }
        val clipboardSharing = asBool(sharing["ClipboardSharing"], defaultVal = true)
        val directoryShareReadOnly = asBool(sharing["DirectoryShareReadOnly"], defaultVal = false)

        val drives = drivesList.map { d ->
            UtmDriveSpec(
                imageName = asString(d["ImageName"]),
                imageType = asString(d["ImageType"]).ifBlank { "Disk" },
                iface = asString(d["Interface"]).ifBlank { "VirtIO" },
                readOnly = asBool(d["ReadOnly"], defaultVal = false)
            )
        }

        return UtmParsedConfig(
            name = rawName,
            notes = notes,
            architecture = arch,
            targetMachine = rawTarget,
            cpuCores = cpuCores,
            ramLimitMb = ramMb,
            uefiBoot = uefiBoot,
            hypervisor = hypervisor,
            tpm2Enabled = tpm2,
            rngEnabled = rng,
            tcgTbSizeMb = jitCacheMb,
            vgaHardware = vgaHardware,
            soundHardware = soundHardware,
            nicHardware = nicHardware,
            ethernetEnabled = ethernetEnabled,
            directoryShareMode = shareMode,
            drives = drives,
            customCliFlags = extraArgs,
            iconName = iconName,
            portForwardRules = portForwardRules,
            tsoEnabled = tso,
            clipboardSharing = clipboardSharing,
            directoryShareReadOnly = directoryShareReadOnly
        )
    }

    fun buildVmEntityFromUtm(
        config: UtmParsedConfig?,
        fallbackName: String,
        extractedFiles: List<File>
    ): VirtualMachineEntity {
        val cfg = config ?: UtmParsedConfig(
            name = fallbackName,
            notes = "",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            targetMachine = "virt",
            cpuCores = 4,
            ramLimitMb = 2048,
            uefiBoot = true,
            hypervisor = true,
            tpm2Enabled = false,
            rngEnabled = true,
            tcgTbSizeMb = 512,
            vgaHardware = "virtio-gpu-pci",
            soundHardware = "virtio-sound-pci",
            nicHardware = "virtio-net-pci",
            ethernetEnabled = true,
            directoryShareMode = "AUTO",
            drives = emptyList(),
            customCliFlags = ""
        )

        fun findExtractedByImageName(imageName: String): File? {
            if (imageName.isBlank()) return null
            val targetLeaf = imageName.substringAfterLast('/').lowercase(Locale.US)
            return extractedFiles.firstOrNull { f ->
                f.name.equals(targetLeaf, ignoreCase = true) ||
                    f.name.lowercase(Locale.US).endsWith("_$targetLeaf")
            }
        }

        val driveDiskFile = cfg.drives
            .filter {
                it.imageType.equals("Disk", ignoreCase = true) ||
                    it.imageType.equals("None", ignoreCase = true)
            }
            .mapNotNull { findExtractedByImageName(it.imageName) }
            .firstOrNull()
            ?: extractedFiles
                .filter { it.extension.lowercase(Locale.US) in DISK_EXTENSIONS }
                .maxByOrNull { it.length() }

        val driveIsoFile = cfg.drives
            .filter { it.imageType.equals("CD", ignoreCase = true) }
            .mapNotNull { findExtractedByImageName(it.imageName) }
            .firstOrNull()
            ?: extractedFiles
                .filter { it.extension.equals("iso", ignoreCase = true) && it != driveDiskFile }
                .maxByOrNull { it.length() }

        val primaryFile = driveDiskFile ?: driveIsoFile
        val driverIsoFile = if (primaryFile == driveIsoFile) null else driveIsoFile

        val uefiFile = cfg.drives
            .filter { it.imageType.equals("BIOS", ignoreCase = true) }
            .mapNotNull { findExtractedByImageName(it.imageName) }
            .firstOrNull()
            ?: extractedFiles.firstOrNull { f ->
                f.extension.lowercase(Locale.US) in BIOS_EXTENSIONS &&
                    (f.name.contains("efi", ignoreCase = true) ||
                        f.name.contains("edk2", ignoreCase = true) ||
                        f.name.contains("bios", ignoreCase = true))
            }

        val kernelFile = cfg.drives
            .filter { it.imageType.equals("LinuxKernel", ignoreCase = true) }
            .mapNotNull { findExtractedByImageName(it.imageName) }
            .firstOrNull()
        val initrdFile = cfg.drives
            .filter { it.imageType.equals("LinuxInitrd", ignoreCase = true) }
            .mapNotNull { findExtractedByImageName(it.imageName) }
            .firstOrNull()

        val primaryDriveSpec = cfg.drives.firstOrNull {
            it.imageType.equals("Disk", ignoreCase = true)
        }
        val storageController = when (primaryDriveSpec?.iface?.lowercase(Locale.US)) {
            "nvme" -> "nvme"
            "ide" -> "ide"
            "scsi" -> "virtio-scsi"
            "usb" -> "usb-storage"
            "virtio" -> "virtio-blk"
            else -> if (cfg.architecture == QemuCommandBuilder.ARCH_I386) "ide" else "virtio-blk"
        }

        val inferredOsFamily = inferOsFamily(cfg.name, cfg.notes, primaryFile?.name.orEmpty(), cfg.architecture)
        val primaryFmt = when (primaryFile?.extension?.lowercase(Locale.US)) {
            "qcow2" -> "QCOW2"
            "iso" -> "ISO"
            "vmdk" -> "VMDK"
            "vhdx" -> "VHDX"
            "vdi" -> "VDI"
            "raw" -> "RAW"
            "img" -> "IMG"
            else -> "QCOW2"
        }
        val use3d = cfg.vgaHardware.contains("-gl") ||
            cfg.vgaHardware.contains("venus") ||
            cfg.vgaHardware.contains("rutabaga") ||
            cfg.vgaHardware.contains("svga-3d")
        val useSpiceDisplay = cfg.vgaHardware.startsWith("qxl", ignoreCase = true)
        val fallbackDiskName = cfg.drives.firstOrNull { it.imageName.isNotBlank() }?.imageName ?: "utm_disk.qcow2"

        return VirtualMachineEntity(
            name = cfg.name,
            osFamily = inferredOsFamily,
            engineType = VirtualizationEngineType.UTM,
            architecture = cfg.architecture,
            cpuCores = cfg.cpuCores,
            ramLimitMb = cfg.ramLimitMb,
            primaryImageUri = primaryFile?.absolutePath ?: "",
            primaryImageName = primaryFile?.name ?: fallbackDiskName,
            primaryImageFormat = primaryFmt,
            primaryImageSizeBytes = primaryFile?.length() ?: 0L,
            driverIsoUri = driverIsoFile?.absolutePath,
            driverIsoName = driverIsoFile?.name,
            uefiBiosUri = uefiFile?.absolutePath,
            uefiBiosName = uefiFile?.name,
            useKvmIfAvailable = cfg.hypervisor,
            displayBackend = if (useSpiceDisplay) QemuCommandBuilder.DISPLAY_SPICE else QemuCommandBuilder.DISPLAY_VNC,
            displayPort = 5900,
            virglOpenGlEs = use3d,
            vGpuEnabled = true,
            gpuAccelMode = if (use3d) "VIRGL_OPENGL_ES" else "VIRTIO_2D",
            audioBackend = if (cfg.soundHardware == "none") "none" else "android_live",
            audioDevice = cfg.soundHardware,
            ethernetEnabled = cfg.ethernetEnabled,
            portForwardRules = cfg.portForwardRules.joinToString(",") { it.toQemuHostFwdRule() },
            sharedFolderMode = cfg.directoryShareMode.ifBlank { "virtio-9p" },
            bootloaderMode = if (cfg.uefiBoot) "UEFI_EDK2" else "SEABIOS_LEGACY",
            bootOrder = if (primaryFmt == "ISO") "dc" else "cd",
            bootMenuEnabled = true,
            kernelUri = kernelFile?.absolutePath,
            kernelName = kernelFile?.name,
            initrdUri = initrdFile?.absolutePath,
            initrdName = initrdFile?.name,
            tcgTbSizeMb = cfg.tcgTbSizeMb,
            virtioRngEnabled = cfg.rngEnabled,
            vgaCard = cfg.vgaHardware,
            enable3dAcceleration = use3d,
            nicModel = cfg.nicHardware,
            storageController = storageController,
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = "AUTO_FAST",
            nativeSpeedMode = true,
            fexTsoMode = if (cfg.tsoEnabled) "STRICT" else "FAST",
            tpm2Enabled = cfg.tpm2Enabled,
            customCliFlags = cfg.customCliFlags,
            wineEnvironmentType = "",
            vmFolderTag = "UTM"
        )
    }

    fun generateConfigPlist(
        vm: VirtualMachineEntity,
        exportedDiskFileName: String? = vm.primaryImageName.takeIf { it.isNotBlank() },
        exportedCdIsoName: String? = vm.driverIsoName?.takeIf { it.isNotBlank() }
    ): String {
        val arch = when (vm.architecture.lowercase(Locale.US)) {
            QemuCommandBuilder.ARCH_AARCH64 -> "aarch64"
            QemuCommandBuilder.ARCH_X86_64 -> "x86_64"
            QemuCommandBuilder.ARCH_I386 -> "i386"
            "ppc" -> "ppc"
            else -> vm.architecture
        }
        val target = when (arch) {
            "aarch64" -> "virt"
            "x86_64" -> "q35"
            "i386" -> "pc"
            "ppc" -> "mac99"
            else -> "virt"
        }
        val uefiBoot = SnapRealFirmwareEngine.isUefiMode(vm.bootloaderMode, vm.architecture)
        val utmIface = when (vm.storageController.lowercase(Locale.US)) {
            "nvme" -> "NVMe"
            "ide", "ahci" -> "IDE"
            "virtio-scsi", "lsi-scsi", "pvscsi" -> "SCSI"
            "usb-storage" -> "USB"
            else -> "VirtIO"
        }
        val soundEntriesXml = if (vm.audioDevice.equals("none", ignoreCase = true) || vm.audioDevice.isBlank()) {
            "\t<array/>"
        } else {
            """
            	<array>
            		<dict>
            			<key>Hardware</key>
            			<string>${escapeXml(vm.audioDevice)}</string>
            		</dict>
            	</array>
            """.trimIndent()
        }
        val parsedPortForwards = QemuCommandBuilder.parseHostForwardRules(vm.portForwardRules).mapNotNull { rule ->
            // Format: proto:hostAddr:hostPort-:guestPort
            val sides = rule.split("-:")
            if (sides.size != 2) return@mapNotNull null
            val guestPort = sides[1].toIntOrNull() ?: return@mapNotNull null
            val left = sides[0].split(':')
            if (left.size != 3) return@mapNotNull null
            val proto = if (left[0].equals("udp", ignoreCase = true)) "UDP" else "TCP"
            val hostAddr = left[1].ifBlank { "127.0.0.1" }
            val hostPort = left[2].toIntOrNull() ?: return@mapNotNull null
            UtmPortForwardRule(
                protocol = proto,
                guestPort = guestPort,
                hostPort = hostPort,
                hostAddress = hostAddr
            )
        }
        val portForwardXml = if (parsedPortForwards.isEmpty()) {
            "\t\t\t<array/>"
        } else {
            val items = parsedPortForwards.joinToString("\n") { pf ->
                """
                			<dict>
                				<key>GuestPort</key>
                				<integer>${pf.guestPort}</integer>
                				<key>HostAddress</key>
                				<string>${escapeXml(pf.hostAddress)}</string>
                				<key>HostPort</key>
                				<integer>${pf.hostPort}</integer>
                				<key>Protocol</key>
                				<string>${escapeXml(pf.protocol)}</string>
                			</dict>
                """.trimIndent()
            }
            "\t\t\t<array>\n$items\n\t\t\t</array>"
        }
        val netEntriesXml = if (!vm.ethernetEnabled) {
            "\t<array/>"
        } else {
            """
            	<array>
            		<dict>
            			<key>Hardware</key>
            			<string>${escapeXml(vm.nicModel.ifBlank { "virtio-net-pci" })}</string>
            			<key>IsolateFromHost</key>
            			<false/>
            			<key>Mode</key>
            			<string>Emulated</string>
            			<key>PortForward</key>
            $portForwardXml
            		</dict>
            	</array>
            """.trimIndent()
        }
        val drivesBuilder = StringBuilder()
        if (!exportedDiskFileName.isNullOrBlank()) {
            val isIso = exportedDiskFileName.endsWith(".iso", ignoreCase = true) ||
                vm.primaryImageFormat.equals("ISO", ignoreCase = true)
            drivesBuilder.append(
                """
                		<dict>
                			<key>Identifier</key>
                			<string>${UUID.randomUUID()}</string>
                			<key>ImageName</key>
                			<string>${escapeXml(exportedDiskFileName)}</string>
                			<key>ImageType</key>
                			<string>${if (isIso) "CD" else "Disk"}</string>
                			<key>Interface</key>
                			<string>${if (isIso) "USB" else utmIface}</string>
                			<key>ReadOnly</key>
                			<${if (isIso) "true" else "false"}/>
                		</dict>
                """.trimIndent()
            )
            drivesBuilder.append('\n')
        }
        if (!exportedCdIsoName.isNullOrBlank()) {
            drivesBuilder.append(
                """
                		<dict>
                			<key>Identifier</key>
                			<string>${UUID.randomUUID()}</string>
                			<key>ImageName</key>
                			<string>${escapeXml(exportedCdIsoName)}</string>
                			<key>ImageType</key>
                			<string>CD</string>
                			<key>Interface</key>
                			<string>USB</string>
                			<key>ReadOnly</key>
                			<true/>
                		</dict>
                """.trimIndent()
            )
            drivesBuilder.append('\n')
        }
        val drivesXml = if (drivesBuilder.isEmpty()) {
            "\t<array/>"
        } else {
            "\t<array>\n$drivesBuilder\t</array>"
        }
        val tokenizedFlags = QemuCommandBuilder.tokenizeCustomFlags(vm.customCliFlags)
        val extraArgsXml = if (tokenizedFlags.isEmpty()) {
            "\t\t<array/>"
        } else {
            val items = tokenizedFlags.joinToString("\n") {
                "\t\t\t<dict>\n\t\t\t\t<key>String</key>\n\t\t\t\t<string>${escapeXml(it)}</string>\n\t\t\t</dict>"
            }
            "\t\t<array>\n$items\n\t\t</array>"
        }
        val utmDisplayHw = vm.vgaCard.ifBlank {
            if (arch == "aarch64") "virtio-gpu-pci" else "qxl-vga"
        }

        return """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            |<plist version="1.0">
            |<dict>
            |	<key>Backend</key>
            |	<string>QEMU</string>
            |	<key>ConfigurationVersion</key>
            |	<integer>4</integer>
            |	<key>Displays</key>
            |	<array>
            |		<dict>
            |			<key>DownscalingFilter</key>
            |			<string>Linear</string>
            |			<key>DynamicResolution</key>
            |			<true/>
            |			<key>Hardware</key>
            |			<string>${escapeXml(utmDisplayHw)}</string>
            |			<key>NativeResolution</key>
            |			<false/>
            |			<key>UpscalingFilter</key>
            |			<string>Nearest</string>
            |		</dict>
            |	</array>
            |	<key>Drives</key>
            |$drivesXml
            |	<key>Information</key>
            |	<dict>
            |		<key>Icon</key>
            |		<string>${escapeXml(vm.osFamily.lowercase(Locale.US))}</string>
            |		<key>Name</key>
            |		<string>${escapeXml(vm.name)}</string>
            |		<key>Notes</key>
            |		<string>Exported by SnapVM Studio (${escapeXml(vm.engineType)} / ${escapeXml(arch)})</string>
            |		<key>UUID</key>
            |		<string>${UUID.randomUUID()}</string>
            |	</dict>
            |	<key>Input</key>
            |	<dict>
            |		<key>MaximumUsbShare</key>
            |		<integer>3</integer>
            |		<key>UsbBusSupport</key>
            |		<string>3.0</string>
            |		<key>UsbSharing</key>
            |		<false/>
            |	</dict>
            |	<key>Network</key>
            |$netEntriesXml
            |	<key>QEMU</key>
            |	<dict>
            |		<key>AdditionalArguments</key>
            |$extraArgsXml
            |		<key>BalloonDevice</key>
            |		<${vm.virtioBalloonEnabled}/>
            |		<key>DebugLog</key>
            |		<false/>
            |		<key>Hypervisor</key>
            |		<${vm.useKvmIfAvailable}/>
            |		<key>PS2Controller</key>
            |		<false/>
            |		<key>RNGDevice</key>
            |		<${vm.virtioRngEnabled}/>
            |		<key>RTCLocalTime</key>
            |		<${vm.rtcHostClock}/>
            |		<key>TPMDevice</key>
            |		<${vm.tpm2Enabled}/>
            |		<key>TSO</key>
            |		<${vm.fexTsoMode.equals("STRICT", ignoreCase = true)}/>
            |		<key>UEFIBoot</key>
            |		<${uefiBoot}/>
            |	</dict>
            |	<key>Sharing</key>
            |	<dict>
            |		<key>ClipboardSharing</key>
            |		<true/>
            |		<key>DirectoryShareMode</key>
            |		<string>${if (vm.sharedFolderMode.equals("smb", ignoreCase = true) || vm.sharedFolderMode.equals("WebDAV", ignoreCase = true)) "WebDAV" else "VirtFS"}</string>
            |		<key>DirectoryShareReadOnly</key>
            |		<false/>
            |	</dict>
            |	<key>Sound</key>
            |$soundEntriesXml
            |	<key>System</key>
            |	<dict>
            |		<key>Architecture</key>
            |		<string>${escapeXml(arch)}</string>
            |		<key>CPU</key>
            |		<string>default</string>
            |		<key>CPUCount</key>
            |		<integer>${vm.cpuCores}</integer>
            |		<key>ForceMulticore</key>
            |		<true/>
            |		<key>JITCacheSize</key>
            |		<integer>${vm.tcgTbSizeMb}</integer>
            |		<key>MemorySize</key>
            |		<integer>${vm.ramLimitMb}</integer>
            |		<key>Target</key>
            |		<string>${escapeXml(target)}</string>
            |	</dict>
            |</dict>
            |</plist>
        """.trimMargin() + "\n"
    }

    fun importFromUri(
        context: Context,
        uri: Uri,
        onProgress: (entryName: String, bytesExtracted: Long, filesExtracted: Int) -> Unit = { _, _, _ -> }
    ): UtmImportResult {
        val displayName = queryDisplayName(context, uri) ?: "imported_vm.utm.zip"
        val baseSlug = sanitizeBundleBaseName(
            displayName.removeSuffix(".zip").removeSuffix(".utm")
        )
        val destDir = File(context.filesDir, "utm_imports/${baseSlug}_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open '$displayName' from Storage Access Framework.")
        return inputStream.use { raw ->
            importFromStream(
                inputStream = raw,
                archiveDisplayName = displayName,
                targetDir = destDir,
                onProgress = onProgress
            )
        }
    }

    fun importFromStream(
        inputStream: InputStream,
        archiveDisplayName: String,
        targetDir: File,
        onProgress: (entryName: String, bytesExtracted: Long, filesExtracted: Int) -> Unit = { _, _, _ -> }
    ): UtmImportResult {
        if (!targetDir.exists()) targetDir.mkdirs()

        val buffered = BufferedInputStream(inputStream, 64 * 1024)
        buffered.mark(64)
        val header = ByteArray(64)
        val readHeader = buffered.read(header)
        buffered.reset()

        val isZip = readHeader >= 4 &&
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            (header[2] == 0x03.toByte() || header[2] == 0x05.toByte() || header[2] == 0x07.toByte())
        val headerText = if (readHeader > 0) String(header, 0, readHeader, StandardCharsets.UTF_8) else ""
        val isRawPlist = headerText.contains("<?xml") || headerText.contains("<plist")

        val extractedFiles = mutableListOf<File>()
        var totalBytes = 0L
        var plistXml: String? = null

        when {
            isZip -> {
                val canonicalDest = targetDir.canonicalPath
                val buffer = ByteArray(64 * 1024)
                ZipInputStream(buffered).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val entryName = entry.name
                        if (!entry.isDirectory && entryName.isNotBlank() && !entryName.startsWith("__MACOSX/")) {
                            val outFile = resolveSafeChildFile(targetDir, canonicalDest, entryName)
                            if (outFile != null) {
                                outFile.parentFile?.mkdirs()
                                ContainerLockManager.unlinkBeforeWrite(outFile)
                                if (outFile.name.equals("config.plist", ignoreCase = true)) {
                                    val baos = ByteArrayOutputStream()
                                    var r: Int
                                    while (zis.read(buffer).also { r = it } != -1) {
                                        baos.write(buffer, 0, r)
                                        totalBytes += r
                                    }
                                    val xml = baos.toString(StandardCharsets.UTF_8.name())
                                    plistXml = xml
                                    outFile.writeText(xml, StandardCharsets.UTF_8)
                                } else {
                                    FileOutputStream(outFile).use { fos ->
                                        var r: Int
                                        var lastReportBytes = totalBytes
                                        while (zis.read(buffer).also { r = it } != -1) {
                                            fos.write(buffer, 0, r)
                                            totalBytes += r
                                            if (totalBytes - lastReportBytes >= 2L * 1024L * 1024L) {
                                                lastReportBytes = totalBytes
                                                onProgress(outFile.name, totalBytes, extractedFiles.size)
                                            }
                                        }
                                        fos.flush()
                                    }
                                }
                                extractedFiles.add(outFile)
                                onProgress(outFile.name, totalBytes, extractedFiles.size)
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            isRawPlist -> {
                val bytes = buffered.readBytes()
                totalBytes = bytes.size.toLong()
                val rawXml = String(bytes, StandardCharsets.UTF_8)
                plistXml = rawXml
                val outPlist = File(targetDir, "config.plist")
                ContainerLockManager.unlinkBeforeWrite(outPlist)
                outPlist.writeText(rawXml, StandardCharsets.UTF_8)
                extractedFiles.add(outPlist)
            }
            else -> {
                WineContainerConfigStore.deleteDirectorySymlinkSafe(targetDir)
                throw IllegalArgumentException(
                    "'$archiveDisplayName' is not a valid UTM bundle (.utm.zip / .zip / config.plist)."
                )
            }
        }

        if (extractedFiles.isEmpty()) {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(targetDir)
            throw IllegalStateException("No files found inside UTM bundle '$archiveDisplayName'.")
        }

        val fallbackName = archiveDisplayName
            .removeSuffix(".zip")
            .removeSuffix(".utm")
            .replace('_', ' ')
            .trim()
            .ifBlank { "Imported UTM VM" }

        val parsed = plistXml?.let { xml ->
            runCatching { parseConfigPlist(xml, fallbackName) }.getOrNull()
        }
        val vm = buildVmEntityFromUtm(
            config = parsed,
            fallbackName = fallbackName,
            extractedFiles = extractedFiles
        )
        val mediaSummary = if (vm.primaryImageUri.isNotBlank()) vm.primaryImageName else "${vm.primaryImageName} (config only)"
        return UtmImportResult(
            vm = vm,
            parsedConfig = parsed,
            extractedFiles = extractedFiles,
            totalExtractedBytes = totalBytes,
            summary = "Imported UTM '${vm.name}' (${vm.architecture.uppercase(Locale.US)}, ${vm.ramLimitMb} MB RAM, $mediaSummary)"
        )
    }

    fun writeUtmZip(
        outputStream: OutputStream,
        vm: VirtualMachineEntity,
        diskInputStream: InputStream? = null,
        diskFileName: String? = vm.primaryImageName.takeIf { it.isNotBlank() },
        diskTotalBytes: Long = 0L,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ) {
        val bundleFolder = "${sanitizeBundleBaseName(vm.name)}.utm"
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            onProgress?.invoke(5, "Generating UTM config.plist...")
            val plistBytes = generateConfigPlist(
                vm = vm,
                exportedDiskFileName = diskFileName
            ).toByteArray(StandardCharsets.UTF_8)
            zos.putNextEntry(ZipEntry("$bundleFolder/config.plist"))
            zos.write(plistBytes)
            zos.closeEntry()

            if (diskInputStream != null && !diskFileName.isNullOrBlank()) {
                zos.putNextEntry(ZipEntry("$bundleFolder/Data/$diskFileName"))
                val buf = ByteArray(128 * 1024)
                var copied = 0L
                var lastPct = 10
                var read: Int
                while (diskInputStream.read(buf).also { read = it } != -1) {
                    if (cancelFlag?.get() == true) {
                        throw InterruptedException("Export cancelled by user")
                    }
                    if (read > 0) {
                        zos.write(buf, 0, read)
                        copied += read
                        val pct = if (diskTotalBytes > 0L) {
                            (10 + (copied * 85L / diskTotalBytes)).toInt().coerceIn(10, 95)
                        } else {
                            ((10 + (copied / (4L * 1024L * 1024L))).toInt()).coerceIn(10, 95)
                        }
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress?.invoke(pct, "Archiving UTM Data ($pct%)")
                        }
                    }
                }
                zos.closeEntry()
            }
            zos.finish()
            onProgress?.invoke(100, "UTM bundle ready")
        }
    }

    fun exportVmAsUtmPackage(
        context: Context,
        vm: VirtualMachineEntity,
        includeDiskImage: Boolean = false,
        safDestinationUri: Uri? = null,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ): UtmExportResult {
        val fileName = sanitizeExportZipFileName(vm.name)
        val localDir = File(context.filesDir, "exports").apply { mkdirs() }
        val localZip = File(localDir, fileName)
        return try {
            var includedDisk = false
            var diskTotalBytes = vm.primaryImageSizeBytes
            val diskStream: InputStream? = if (includeDiskImage && vm.primaryImageUri.isNotBlank()) {
                try {
                    val uri = Uri.parse(vm.primaryImageUri)
                    if (uri.scheme == "file" || vm.primaryImageUri.startsWith("/")) {
                        val f = File(uri.path ?: vm.primaryImageUri)
                        if (f.exists() && f.isFile) {
                            diskTotalBytes = f.length()
                            FileInputStream(f)
                        } else null
                    } else {
                        context.contentResolver.openInputStream(uri)
                    }
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (diskStream != null) includedDisk = true
            val diskEntryName = vm.primaryImageName.takeIf { it.isNotBlank() } ?: "disk.qcow2"

            if (safDestinationUri != null) {
                diskStream.use { dStream ->
                    context.contentResolver.openOutputStream(safDestinationUri)?.use { out ->
                        writeUtmZip(
                            outputStream = out,
                            vm = vm,
                            diskInputStream = dStream,
                            diskFileName = diskEntryName,
                            diskTotalBytes = diskTotalBytes,
                            onProgress = onProgress,
                            cancelFlag = cancelFlag
                        )
                    }
                }
                return UtmExportResult(
                    success = true,
                    fileName = fileName,
                    displayPath = safDestinationUri.toString(),
                    includedDisk = includedDisk,
                    mediaStoreUri = safDestinationUri
                )
            }

            diskStream.use { dStream ->
                FileOutputStream(localZip).use { fos ->
                    writeUtmZip(
                        outputStream = fos,
                        vm = vm,
                        diskInputStream = dStream,
                        diskFileName = diskEntryName,
                        diskTotalBytes = diskTotalBytes,
                        onProgress = onProgress,
                        cancelFlag = cancelFlag
                    )
                }
            }

            var exportedUri: Uri? = null
            var displayPath = "Download/${SnapVmPackageManager.EXPORTS_SUBDIR}/$fileName"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            "${Environment.DIRECTORY_DOWNLOADS}/${SnapVmPackageManager.EXPORTS_SUBDIR}"
                        )
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri)?.use { out ->
                            FileInputStream(localZip).use { it.copyTo(out, 64 * 1024) }
                        }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        exportedUri = uri
                    } else {
                        displayPath = localZip.absolutePath
                    }
                }.onFailure {
                    displayPath = localZip.absolutePath
                }
            } else {
                displayPath = localZip.absolutePath
            }

            UtmExportResult(
                success = true,
                fileName = fileName,
                displayPath = displayPath,
                includedDisk = includedDisk,
                mediaStoreUri = exportedUri
            )
        } catch (e: Exception) {
            UtmExportResult(
                success = false,
                fileName = fileName,
                displayPath = "",
                error = "UTM export failed: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    private fun normalizeUtmVgaCard(rawDisplayHw: String, arch: String): String {
        val low = rawDisplayHw.trim().lowercase(Locale.US)
        return when {
            low.isBlank() -> if (arch == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-pci" else "qxl-vga"
            low.contains("virtio-ramfb-gl") -> "virtio-vga-gl"
            low.contains("virtio-ramfb") -> "virtio-gpu-pci"
            low.contains("virtio-gpu-gl-pci") -> "virtio-gpu-gl-pci"
            low.contains("virtio-gpu-pci") || low == "virtio-gpu" -> "virtio-gpu-pci"
            low.contains("virtio-vga-gl") -> "virtio-vga-gl"
            low.contains("virtio-vga") -> "virtio-vga"
            low.contains("qxl-vga") || low == "qxl" -> "qxl-vga"
            low.contains("vmware-svga") -> "vmware-svga"
            low.contains("ramfb") -> "ramfb"
            low == "vga" || low == "std" -> "std"
            low.contains("cirrus") -> "cirrus-vga"
            else -> rawDisplayHw
        }
    }

    private fun inferOsFamily(name: String, notes: String, diskName: String, arch: String): String {
        val combined = "$name $notes $diskName".lowercase(Locale.US)
        return when {
            combined.contains("win") -> "Windows"
            combined.contains("mac") || combined.contains("osx") || combined.contains("darwin") || arch == "ppc" -> "macOS"
            combined.contains("ubuntu") || combined.contains("debian") || combined.contains("fedora") ||
                combined.contains("arch") || combined.contains("kali") || combined.contains("alpine") ||
                combined.contains("linux") -> "Linux"
            else -> "Linux"
        }
    }

    private fun resolveSafeChildFile(destDir: File, canonicalDest: String, entryName: String): File? {
        val normalized = entryName.replace('\\', '/').trimStart('/')
        if (normalized.isBlank() ||
            normalized.contains('\u0000') ||
            normalized.split('/').any { it == ".." || it.contains(':') }
        ) {
            return null
        }
        val out = File(destDir, normalized)
        return try {
            val canonicalOut = out.canonicalPath
            if (canonicalOut.startsWith("$canonicalDest${File.separator}") || canonicalOut == canonicalDest) {
                out
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun childElements(parent: Node): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element) out.add(node)
        }
        return out
    }

    private fun parseDict(dictElem: Element): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        val elements = childElements(dictElem)
        var i = 0
        while (i < elements.size) {
            val keyEl = elements[i]
            if (keyEl.tagName == "key" && i + 1 < elements.size) {
                val keyName = keyEl.textContent.trim()
                val valEl = elements[i + 1]
                map[keyName] = parsePlistValue(valEl)
                i += 2
            } else {
                i++
            }
        }
        return map
    }

    private fun parseArray(arrayElem: Element): List<Any?> {
        return childElements(arrayElem).map { parsePlistValue(it) }
    }

    private fun parsePlistValue(el: Element): Any? {
        return when (el.tagName) {
            "dict" -> parseDict(el)
            "array" -> parseArray(el)
            "string", "date" -> el.textContent
            "integer" -> el.textContent.trim().toLongOrNull() ?: 0L
            "real" -> el.textContent.trim().toDoubleOrNull() ?: 0.0
            "true" -> true
            "false" -> false
            "data" -> el.textContent.trim()
            else -> el.textContent
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun asDict(v: Any?): Map<String, Any?> = (v as? Map<String, Any?>) ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun asDictOrNull(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun asList(v: Any?): List<Any?> = (v as? List<Any?>) ?: emptyList()

    private fun asString(v: Any?): String = when (v) {
        is String -> v
        is Number -> v.toString()
        else -> ""
    }

    private fun asInt(v: Any?, defaultVal: Int): Int = when (v) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull() ?: defaultVal
        else -> defaultVal
    }

    private fun asBool(v: Any?, defaultVal: Boolean): Boolean = when (v) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().equals("true", ignoreCase = true) || v.trim() == "1"
        else -> defaultVal
    }

    private fun escapeXml(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}

/**
 * UTM (`https://github.com/utmapp/UTM`) engine adapter for SnapVM Studio.
 * Executes `.utm` bundles and SPICE / VirtIO-GPU VMs natively through SnapVM's bundled
 * 16 KB-aligned QEMU 11.1.4 runtime with full `config.plist` import/export parity.
 */
class UtmVirtualizationEngine : VirtualizationEngine {
    override val engineId: String = VirtualizationEngineType.UTM
    override val displayName: String = "UTM (QEMU + SPICE / .utm)"
    override val upstreamRepoUrl: String = "https://github.com/utmapp/UTM"
    override val licenseSpdx: String = "Apache-2.0"
    override val supportedArchitectures: List<String> = listOf(
        QemuCommandBuilder.ARCH_AARCH64,
        QemuCommandBuilder.ARCH_X86_64,
        QemuCommandBuilder.ARCH_I386
    )

    override fun probeAvailability(
        context: Context,
        nativeLibraryDir: String,
        kvmAccessible: Boolean
    ): EngineAvailabilityReport {
        val aarch64 = File(nativeLibraryDir, "libqemu-system-aarch64.so")
        val x64 = File(nativeLibraryDir, "libqemu-system-x86_64.so")
        val i386 = File(nativeLibraryDir, "libqemu-system-i386.so")
        val spice = File(nativeLibraryDir, "libspice-server.so")
        val found = buildList {
            if (QemuVirtualizationEngine.isValidElfBinary(aarch64)) add("libqemu-system-aarch64.so")
            if (QemuVirtualizationEngine.isValidElfBinary(x64)) add("libqemu-system-x86_64.so")
            if (QemuVirtualizationEngine.isValidElfBinary(i386)) add("libqemu-system-i386.so")
            if (QemuVirtualizationEngine.isValidElfBinary(spice)) add("libspice-server.so")
        }
        val missing = buildList {
            if (!QemuVirtualizationEngine.isValidElfBinary(aarch64)) add("libqemu-system-aarch64.so")
            if (!QemuVirtualizationEngine.isValidElfBinary(x64)) add("libqemu-system-x86_64.so")
        }
        val primaryBin = if (QemuVirtualizationEngine.isValidElfBinary(aarch64)) aarch64 else x64
        val ready = found.any { it.startsWith("libqemu-system-") }
        return EngineAvailabilityReport(
            engineId = engineId,
            displayName = displayName,
            upstreamRepoUrl = upstreamRepoUrl,
            licenseSpdx = licenseSpdx,
            supportedArchitectures = supportedArchitectures,
            primaryBinaryName = primaryBin.name,
            primaryBinaryPath = primaryBin.absolutePath,
            isInstalled = ready,
            isHardwareAccelerated = kvmAccessible,
            foundDependencies = found,
            missingDependencies = missing,
            statusSummary = if (ready) {
                "Ready (${found.joinToString(", ")}; .utm config.plist + SPICE/VirtIO-GPU runtime)"
            } else {
                "Bundled QEMU binaries missing in $nativeLibraryDir"
            }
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
        val shareDirPath = QemuFirmwareManager.ensureFirmwareExtracted(context).absolutePath
        val tunedVm = vm.copy(
            vgaCard = vm.vgaCard.ifBlank {
                if (vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)) {
                    "virtio-gpu-pci"
                } else {
                    "qxl-vga"
                }
            },
            usbController = if (vm.usbController == "none") "qemu-xhci" else vm.usbController,
            hidDeviceMode = if (vm.hidDeviceMode == "PS2_LEGACY") "VIRTIO_AND_USB" else vm.hidDeviceMode
        )

        val resolvedBiosPath = uefiBiosPath?.takeIf { it.isNotBlank() && File(it).exists() }
            ?: QemuFirmwareManager.resolveFirmwarePath(
                context = context,
                architecture = tunedVm.architecture,
                bootloaderMode = tunedVm.bootloaderMode,
                biosFirmwareOption = tunedVm.biosFirmwareOption,
                explicitBiosPath = tunedVm.uefiBiosUri
            )
        val resolvedNvramVarsPath = QemuFirmwareManager.resolvePerVmNvramVarsPath(
            context = context,
            vmId = tunedVm.id,
            architecture = tunedVm.architecture,
            bootloaderMode = tunedVm.bootloaderMode,
            isWindows = tunedVm.osFamily.equals("Windows", ignoreCase = true)
        )

        val cmd = QemuCommandBuilder.buildCommand(
            vm = tunedVm,
            nativeLibraryDir = nativeLibraryDir,
            kvmAccessible = kvmAccessible,
            primaryImagePath = primaryImagePath,
            driverIsoPath = driverIsoPath,
            uefiBiosPath = resolvedBiosPath,
            uefiVarsPath = resolvedNvramVarsPath,
            qmpSocketPath = qmpSocketPath,
            qemuShareDirPath = shareDirPath,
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
        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir
        )
        NativeProcessEnvironment.applyGpuAndVulkanEnv(
            env = env,
            vm = tunedVm,
            nativeLibraryDir = nativeLibraryDir,
            cacheDir = context.cacheDir,
            context = context
        )
        val utmDir = File(context.filesDir, "utm_configs").apply { mkdirs() }
        val utmPlistFile = File(utmDir, "vm_${vm.id}_config.plist")
        runCatching {
            utmPlistFile.writeText(
                UtmBundleCodec.generateConfigPlist(
                    vm = tunedVm,
                    exportedDiskFileName = File(primaryImagePath).name.ifBlank { tunedVm.primaryImageName },
                    exportedCdIsoName = driverIsoPath?.let { File(it).name }
                ),
                StandardCharsets.UTF_8
            )
        }
        return EngineLaunchPlan(
            engineId = engineId,
            binaryPath = cmd.first(),
            commandArgs = cmd,
            environmentVars = env,
            generatedConfigFile = utmPlistFile.takeIf { it.exists() },
            qmpSocketPath = qmpSocketPath
        )
    }
}

/**
 * Live upstream GitHub release probe for `utmapp/UTM` and `utmapp/virtio-gpu-wddm-dod`.
 * Always queries real GitHub REST endpoints (zero mock releases).
 */
object UtmUpstreamReleaseFetcher {
    const val API_UTM_LATEST_RELEASE = "https://api.github.com/repos/utmapp/UTM/releases/latest"
    const val API_VIRTIO_WDDM_LATEST = "https://api.github.com/repos/utmapp/virtio-gpu-wddm-dod/releases/latest"

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun checkLatestRelease(): UtmUpstreamStatus {
        val now = System.currentTimeMillis()
        return try {
            val utmRaw = fetchUrlText(API_UTM_LATEST_RELEASE)
            val virtioRaw = runCatching { fetchUrlText(API_VIRTIO_WDDM_LATEST) }.getOrNull()
            if (utmRaw.isNullOrBlank()) {
                UtmUpstreamStatus(
                    checking = false,
                    checkedAtEpochMs = now,
                    statusMessage = "GitHub UTM release endpoint returned empty payload",
                    errorMessage = "Empty GitHub response"
                )
            } else {
                parseReleaseJson(utmRaw, virtioRaw, now)
            }
        } catch (e: Exception) {
            UtmUpstreamStatus(
                checking = false,
                checkedAtEpochMs = now,
                statusMessage = "Could not query utmapp/UTM latest release",
                errorMessage = e.message ?: "Network error"
            )
        }
    }

    fun parseReleaseJson(
        utmJsonRaw: String,
        virtioWddmJsonRaw: String? = null,
        checkedAtEpochMs: Long = System.currentTimeMillis()
    ): UtmUpstreamStatus {
        val root = JSONObject(utmJsonRaw)
        val tag = root.optString("tag_name").trim().ifBlank { null }
        val name = root.optString("name").trim().ifBlank { tag }
        val htmlUrl = root.optString("html_url").trim().ifBlank {
            "https://github.com/utmapp/UTM/releases/latest"
        }
        val publishedAt = root.optString("published_at").trim().ifBlank { null }
        val rawBody = root.optString("body").trim()
        val summary = rawBody.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(3)
            .joinToString(" • ")
            .take(220)
            .ifBlank { null }

        var assetName: String? = null
        var assetUrl: String? = null
        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val n = item.optString("name")
                val u = item.optString("browser_download_url")
                if (u.isNotBlank() && (n.endsWith(".dmg", true) || n.endsWith(".zip", true) || n.endsWith(".ipa", true))) {
                    assetName = n
                    assetUrl = u
                    if (n.contains("UTM", ignoreCase = true)) break
                }
            }
        }

        var virtioTag: String? = null
        var virtioUrl: String? = null
        if (!virtioWddmJsonRaw.isNullOrBlank()) {
            runCatching {
                val vObj = JSONObject(virtioWddmJsonRaw)
                virtioTag = vObj.optString("tag_name").trim().ifBlank { null }
                val vAssets = vObj.optJSONArray("assets")
                if (vAssets != null) {
                    for (i in 0 until vAssets.length()) {
                        val a = vAssets.optJSONObject(i) ?: continue
                        val u = a.optString("browser_download_url")
                        val n = a.optString("name")
                        if (u.isNotBlank() && n.endsWith(".zip", true)) {
                            virtioUrl = u
                            break
                        }
                    }
                }
            }
        }

        return UtmUpstreamStatus(
            checking = false,
            checkedAtEpochMs = checkedAtEpochMs,
            latestVersionTag = tag,
            releaseTitle = name,
            publishedAtIso = publishedAt,
            releaseNotesSummary = summary,
            releasePageUrl = htmlUrl,
            dmgOrZipDownloadUrl = assetUrl,
            dmgOrZipAssetName = assetName,
            virtioWddmLatestTag = virtioTag,
            virtioWddmDownloadUrl = virtioUrl,
            statusMessage = buildString {
                append("Latest utmapp/UTM: ${tag ?: "unknown"}")
                if (!virtioTag.isNullOrBlank()) append(" • virtio-gpu-wddm-dod: $virtioTag")
            },
            errorMessage = null
        )
    }

    private fun fetchUrlText(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SnapVM-Studio (Android)")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub API HTTP ${resp.code}")
            }
            return resp.body?.string()
        }
    }
}
