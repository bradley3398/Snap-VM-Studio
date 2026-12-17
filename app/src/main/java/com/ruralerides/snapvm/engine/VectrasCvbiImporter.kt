package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

data class CvbiImportProgress(
    val isImporting: Boolean = false,
    val archiveName: String = "",
    val currentEntry: String = "",
    val bytesExtracted: Long = 0L,
    val filesExtracted: Int = 0,
    val statusMessage: String? = null,
    val error: String? = null
)

data class CvbiImportResult(
    val vm: VirtualMachineEntity,
    val importDir: File,
    val extractedFileCount: Int,
    val totalExtractedBytes: Long,
    val hasRomDataJson: Boolean,
    val summary: String
)

/**
 * Real Vectras VM `.cvbi` (Customized Vectras VM Image) archive importer.
 * Supports both ZIP-packaged `.cvbi` files and GZIP/TAR `.cvbi` archives,
 * extracts all disk/ISO/BIOS/icon files safely with Zip-Slip protection into
 * `filesDir/cvbi_imports/<slug>_<timestamp>/`, parses `rom-data.json` (both
 * modern and legacy Vectras keys plus raw QEMU parameter extraction), and
 * returns a boot-ready [VirtualMachineEntity].
 */
object VectrasCvbiImporter {

    private val DISK_EXTENSIONS = setOf("qcow2", "img", "raw", "vmdk", "vhdx", "vdi")
    private val BIOS_EXTENSIONS = setOf("fd", "bin", "rom")

    fun importFromUri(
        context: Context,
        uri: Uri,
        onProgress: (entryName: String, bytesExtracted: Long, filesExtracted: Int) -> Unit = { _, _, _ -> }
    ): CvbiImportResult {
        val displayName = queryDisplayName(context, uri) ?: "vectras_import.cvbi"
        val baseSlug = displayName
            .substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifBlank { "vectras_vm" }
            .take(48)

        val importsRoot = File(context.filesDir, "cvbi_imports").apply { mkdirs() }
        val targetDir = File(importsRoot, "${baseSlug}_${System.currentTimeMillis()}").apply { mkdirs() }

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open '$displayName' from Storage Access Framework.")

        return inputStream.use { rawStream ->
            importFromStream(
                inputStream = rawStream,
                archiveDisplayName = displayName,
                targetDir = targetDir,
                onProgress = onProgress
            )
        }
    }

    fun importFromStream(
        inputStream: InputStream,
        archiveDisplayName: String,
        targetDir: File,
        onProgress: (entryName: String, bytesExtracted: Long, filesExtracted: Int) -> Unit = { _, _, _ -> }
    ): CvbiImportResult {
        if (!targetDir.exists()) targetDir.mkdirs()

        val buffered = BufferedInputStream(inputStream, 64 * 1024)
        buffered.mark(512)
        val header = ByteArray(512)
        val headerRead = buffered.read(header)
        buffered.reset()

        val extractedFiles = mutableListOf<File>()
        var totalBytes = 0L

        val isZip = headerRead >= 4 &&
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            (header[2] == 0x03.toByte() || header[2] == 0x05.toByte() || header[2] == 0x07.toByte())

        val isGzip = headerRead >= 2 &&
            header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte()

        val isPlainTar = headerRead >= 265 &&
            String(header, 257, 5, StandardCharsets.US_ASCII) == "ustar"

        when {
            isZip -> {
                totalBytes = extractZipArchive(buffered, targetDir, extractedFiles, onProgress)
            }
            isGzip -> {
                GZIPInputStream(buffered, 64 * 1024).use { gz ->
                    totalBytes = extractTarArchive(gz, targetDir, extractedFiles, onProgress)
                }
            }
            isPlainTar -> {
                totalBytes = extractTarArchive(buffered, targetDir, extractedFiles, onProgress)
            }
            else -> {
                WineContainerConfigStore.deleteDirectorySymlinkSafe(targetDir)
                throw IllegalArgumentException(
                    "'$archiveDisplayName' is not a valid Vectras .cvbi archive (expected ZIP or TAR.GZ container)."
                )
            }
        }

        if (extractedFiles.isEmpty()) {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(targetDir)
            throw IllegalStateException("No files found inside '$archiveDisplayName'.")
        }

        val romDataFile = extractedFiles.firstOrNull {
            it.name.equals("rom-data.json", ignoreCase = true) ||
                it.name.equals("vm-data.json", ignoreCase = true) ||
                it.name.equals("config.json", ignoreCase = true)
        }
        val romJson = romDataFile?.let { parseRomDataJson(it) }

        val vm = buildVmEntityFromExtractedFiles(
            archiveDisplayName = archiveDisplayName,
            extractedFiles = extractedFiles,
            romJson = romJson
        )

        val mediaSummary = buildString {
            append(vm.primaryImageName)
            if (!vm.driverIsoName.isNullOrBlank()) {
                append(" + ISO: ${vm.driverIsoName}")
            }
        }

        return CvbiImportResult(
            vm = vm,
            importDir = targetDir,
            extractedFileCount = extractedFiles.size,
            totalExtractedBytes = totalBytes,
            hasRomDataJson = romJson != null,
            summary = "Imported '${vm.name}' (${vm.architecture.uppercase(Locale.US)}, ${vm.ramLimitMb} MB RAM, $mediaSummary)"
        )
    }

    private fun extractZipArchive(
        input: InputStream,
        destDir: File,
        extractedFiles: MutableList<File>,
        onProgress: (String, Long, Int) -> Unit
    ): Long {
        val canonicalDest = destDir.canonicalPath
        var totalBytes = 0L
        val buffer = ByteArray(64 * 1024)

        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name
                if (!entry.isDirectory && entryName.isNotBlank() && !entryName.startsWith("__MACOSX/")) {
                    val outFile = resolveSafeChildFile(destDir, canonicalDest, entryName)
                    if (outFile != null) {
                        outFile.parentFile?.mkdirs()
                        ContainerLockManager.unlinkBeforeWrite(outFile)
                        FileOutputStream(outFile).use { fos ->
                            var read: Int
                            var lastReportBytes = totalBytes
                            while (zis.read(buffer).also { read = it } != -1) {
                                fos.write(buffer, 0, read)
                                totalBytes += read
                                if (totalBytes - lastReportBytes >= 2L * 1024L * 1024L) {
                                    lastReportBytes = totalBytes
                                    onProgress(outFile.name, totalBytes, extractedFiles.size)
                                }
                            }
                            fos.flush()
                        }
                        extractedFiles.add(outFile)
                        onProgress(outFile.name, totalBytes, extractedFiles.size)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return totalBytes
    }

    private fun extractTarArchive(
        input: InputStream,
        destDir: File,
        extractedFiles: MutableList<File>,
        onProgress: (String, Long, Int) -> Unit
    ): Long {
        val canonicalDest = destDir.canonicalPath
        val header = ByteArray(512)
        val buffer = ByteArray(64 * 1024)
        var totalBytes = 0L

        while (true) {
            val readHeader = readFully(input, header, 512)
            if (readHeader < 512) break
            if (header.all { it == 0.toByte() }) break

            val name = extractTarString(header, 0, 100)
            val prefix = extractTarString(header, 345, 155)
            val fullName = if (prefix.isNotBlank()) "$prefix/$name" else name
            val sizeOctal = extractTarString(header, 124, 12).trim()
            val fileSize = sizeOctal.toLongOrNull(8) ?: 0L
            val typeFlag = header[156].toInt().toChar()

            val isRegularFile = typeFlag == '0' || typeFlag == '\u0000'
            var remaining = fileSize

            if (isRegularFile && fullName.isNotBlank() && !fullName.startsWith("__MACOSX/")) {
                val outFile = resolveSafeChildFile(destDir, canonicalDest, fullName)
                if (outFile != null) {
                    outFile.parentFile?.mkdirs()
                    ContainerLockManager.unlinkBeforeWrite(outFile)
                    FileOutputStream(outFile).use { fos ->
                        var lastReportBytes = totalBytes
                        while (remaining > 0L) {
                            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                            val r = input.read(buffer, 0, toRead)
                            if (r <= 0) break
                            fos.write(buffer, 0, r)
                            remaining -= r
                            totalBytes += r
                            if (totalBytes - lastReportBytes >= 2L * 1024L * 1024L) {
                                lastReportBytes = totalBytes
                                onProgress(outFile.name, totalBytes, extractedFiles.size)
                            }
                        }
                        fos.flush()
                    }
                    extractedFiles.add(outFile)
                    onProgress(outFile.name, totalBytes, extractedFiles.size)
                }
            }

            // Skip any unread payload bytes
            while (remaining > 0L) {
                val skipped = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (skipped <= 0) break
                remaining -= skipped
            }

            // Skip 512-byte TAR block padding
            val pad = ((512L - (fileSize % 512L)) % 512L).toInt()
            if (pad > 0) {
                readFully(input, header, pad)
            }
        }
        return totalBytes
    }

    private fun readFully(input: InputStream, dest: ByteArray, length: Int): Int {
        var offset = 0
        while (offset < length) {
            val r = input.read(dest, offset, length - offset)
            if (r <= 0) break
            offset += r
        }
        return offset
    }

    private fun extractTarString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = minOf(offset + maxLen, buf.size)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, StandardCharsets.UTF_8).trim()
    }

    private fun resolveSafeChildFile(destDir: File, canonicalDest: String, rawEntryName: String): File? {
        val normalized = rawEntryName.replace('\\', '/').trimStart('/')
        if (normalized.isBlank() ||
            normalized.contains('\u0000') ||
            normalized.split('/').any { it == ".." || it.contains(':') }
        ) {
            return null
        }
        val candidate = File(destDir, normalized)
        val canonicalCandidate = candidate.canonicalPath
        if (!canonicalCandidate.startsWith(canonicalDest + File.separator) && canonicalCandidate != canonicalDest) {
            return null
        }
        return candidate
    }

    private fun parseRomDataJson(file: File): Map<String, String>? {
        return try {
            val text = file.readText(StandardCharsets.UTF_8).trim()
            parseJsonObjectFields(text)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Pure-Kotlin RFC-8259 key/value parser for Vectras `rom-data.json` (handles single JSON
     * objects or 1-element JSON arrays, escaped characters, numbers, booleans, and nulls).
     */
    private fun parseJsonObjectFields(raw: String): Map<String, String>? {
        val startObj = raw.indexOf('{')
        if (startObj < 0) return null
        val result = LinkedHashMap<String, String>()
        var i = startObj + 1
        val n = raw.length

        fun skipWs() {
            while (i < n && raw[i].isWhitespace()) i++
        }

        fun readQuotedString(): String? {
            if (i >= n || raw[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = raw[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' && i < n -> {
                        val esc = raw[i++]
                        when (esc) {
                            '"', '\\', '/' -> sb.append(esc)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 <= n) {
                                    val hex = raw.substring(i, i + 4)
                                    hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                    i += 4
                                }
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        fun skipComposite(open: Char, close: Char) {
            var depth = 0
            var inStr = false
            while (i < n) {
                val c = raw[i++]
                if (inStr) {
                    if (c == '\\') i++
                    else if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        open -> depth++
                        close -> {
                            depth--
                            if (depth <= 0) return
                        }
                    }
                }
            }
        }

        while (i < n) {
            skipWs()
            if (i >= n || raw[i] == '}') break
            if (raw[i] == ',') {
                i++
                continue
            }
            val key = readQuotedString() ?: break
            skipWs()
            if (i >= n || raw[i] != ':') break
            i++ // skip ':'
            skipWs()
            if (i >= n) break
            when (raw[i]) {
                '"' -> {
                    val value = readQuotedString() ?: ""
                    result[key] = value
                }
                '{' -> skipComposite('{', '}')
                '[' -> skipComposite('[', ']')
                else -> {
                    val startVal = i
                    while (i < n && raw[i] != ',' && raw[i] != '}' && !raw[i].isWhitespace()) i++
                    val literal = raw.substring(startVal, i).trim()
                    if (!literal.equals("null", ignoreCase = true)) {
                        result[key] = literal
                    }
                }
            }
        }
        return if (result.isNotEmpty()) result else null
    }

    internal fun buildVmEntityFromExtractedFiles(
        archiveDisplayName: String,
        extractedFiles: List<File>,
        romJson: Map<String, String>?
    ): VirtualMachineEntity {
        val fallbackName = archiveDisplayName
            .substringBeforeLast('.')
            .replace('_', ' ')
            .trim()
            .ifBlank { "Vectras Imported VM" }

        val title = romJson?.firstNonBlank("title", "rom_name", "name") ?: fallbackName
        val desc = romJson?.firstNonBlank("desc", "description") ?: ""
        val romKernel = romJson?.firstNonBlank("rom_kernel", "kernel", "os") ?: ""
        val qemuParams = romJson?.firstNonBlank("qemu", "params", "extra", "qemu_params") ?: ""
        val rawArch = romJson?.firstNonBlank("arch", "rom_arch", "architecture") ?: ""
        val declaredDrive = romJson?.firstNonBlank("drive", "rom_path", "hda", "disk")
        val declaredCdrom = romJson?.firstNonBlank("cdrom", "iso")
        val declaredBios = romJson?.firstNonBlank("bios", "uefi", "firmware")

        // Match primary disk & optional ISO/BIOS among extracted files
        val diskCandidates = extractedFiles.filter { f ->
            f.extension.lowercase(Locale.US) in DISK_EXTENSIONS
        }
        val isoCandidates = extractedFiles.filter { f ->
            f.extension.lowercase(Locale.US) == "iso"
        }
        val biosCandidates = extractedFiles.filter { f ->
            f.extension.lowercase(Locale.US) in BIOS_EXTENSIONS && f.length() >= 64 * 1024L
        }

        val matchedDisk = findDeclaredFile(declaredDrive, diskCandidates + isoCandidates)
            ?: diskCandidates.maxByOrNull { it.length() }
            ?: isoCandidates.maxByOrNull { it.length() }
            ?: throw IllegalStateException(
                "No bootable disk image (.qcow2/.img/.raw/.vmdk/.vhdx) or .iso found inside '$archiveDisplayName'."
            )

        val matchedIso = findDeclaredFile(declaredCdrom, isoCandidates)
            ?: isoCandidates.firstOrNull { it.absolutePath != matchedDisk.absolutePath }

        val matchedBios = findDeclaredFile(declaredBios, biosCandidates)
            ?: biosCandidates.firstOrNull()

        val primaryFormat = detectDiskFormat(matchedDisk)
        val combinedHints = "$title $desc $romKernel $qemuParams ${matchedDisk.name} ${matchedIso?.name ?: ""}"
            .lowercase(Locale.US)

        val architecture = resolveArchitecture(rawArch, qemuParams, combinedHints)
        val osFamily = detectOsFamily(combinedHints)
        val isArm64 = architecture == QemuCommandBuilder.ARCH_AARCH64
        val isWindows = osFamily.equals("Windows", ignoreCase = true)

        val parsedRamMb = romJson?.firstPositiveInt("memory", "ram", "ram_mb", "mem")
            ?: parseQemuRamMb(qemuParams)
            ?: when {
                isWindows -> 3072
                isArm64 -> 2048
                architecture == QemuCommandBuilder.ARCH_I386 -> 1024
                else -> 2048
            }

        val parsedCores = romJson?.firstPositiveInt("cpus", "cores", "smp")
            ?: parseQemuSmpCores(qemuParams)
            ?: if (architecture == QemuCommandBuilder.ARCH_I386) 2 else 4

        val parsedVga = parseVgaCard(romJson, qemuParams, isArm64, isWindows)
        val bootloaderMode = resolveBootloaderMode(architecture, isWindows, qemuParams, matchedBios)
        val storageController = when {
            isArm64 && isWindows -> "nvme"
            isArm64 -> "virtio-blk"
            architecture == QemuCommandBuilder.ARCH_I386 -> "ide"
            isWindows -> "ahci"
            else -> "virtio-blk"
        }
        val nicModel = when {
            isWindows -> "e1000e"
            architecture == QemuCommandBuilder.ARCH_I386 -> "rtl8139"
            else -> "virtio-net-pci"
        }

        val audioDevice = when {
            qemuParams.contains("ac97", ignoreCase = true) -> "AC97"
            qemuParams.contains("sb16", ignoreCase = true) && !isArm64 -> "sb16"
            qemuParams.contains("virtio-sound", ignoreCase = true) -> "virtio-sound-pci"
            else -> "intel-hda"
        }

        val bootOrder = if (matchedIso != null || primaryFormat == "ISO") "dc" else "cd"
        val safeCustomFlags = extractSafeCustomFlags(qemuParams)
        val explicit3dRequested = !isWindows && (
            parsedVga.contains("-gl", ignoreCase = true) ||
                parsedVga.contains("venus", ignoreCase = true) ||
                qemuParams.contains("virgl", ignoreCase = true) ||
                qemuParams.contains("venus", ignoreCase = true)
            )

        return VirtualMachineEntity(
            name = title,
            osFamily = osFamily,
            engineType = VirtualizationEngineType.QEMU,
            architecture = architecture,
            cpuCores = parsedCores.coerceIn(1, 8),
            ramLimitMb = parsedRamMb.coerceIn(256, 8192),
            primaryImageUri = matchedDisk.absolutePath,
            primaryImageName = matchedDisk.name,
            primaryImageFormat = primaryFormat,
            primaryImageSizeBytes = matchedDisk.length(),
            driverIsoUri = matchedIso?.absolutePath,
            driverIsoName = matchedIso?.name,
            uefiBiosUri = matchedBios?.absolutePath,
            uefiBiosName = matchedBios?.name,
            useKvmIfAvailable = true,
            displayBackend = QemuCommandBuilder.DISPLAY_VNC,
            displayPort = 5900,
            vGpuEnabled = true,
            virglOpenGlEs = explicit3dRequested,
            gpuAccelMode = if (explicit3dRequested) "VIRGL_OPENGL_ES" else "VIRTIO_2D",
            displayResolution = "1280x720",
            audioBackend = "android_live",
            audioDevice = audioDevice,
            ethernetEnabled = true,
            bootloaderMode = bootloaderMode,
            bootOrder = bootOrder,
            bootMenuEnabled = true,
            biosFirmwareOption = if (matchedBios != null) "CUSTOM_SAF" else "AUTO_DOWNLOAD",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 512,
            diskCacheMode = "unsafe",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            vgaCard = parsedVga,
            enable3dAcceleration = explicit3dRequested,
            nicModel = nicModel,
            storageController = storageController,
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            cpuModel = if (isArm64 && isWindows) "SNAPDRAGON_X2_ELITE" else "AUTO_FAST",
            nativeSpeedMode = true,
            wineEnvironmentType = "",
            customCliFlags = safeCustomFlags
        )
    }

    private fun findDeclaredFile(declaredPath: String?, candidates: List<File>): File? {
        if (declaredPath.isNullOrBlank()) return null
        val targetName = declaredPath.replace('\\', '/').substringAfterLast('/').trim()
        if (targetName.isBlank()) return null
        return candidates.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
    }

    private fun detectDiskFormat(file: File): String {
        // Peek magic bytes for QCOW2 (`QFI\xfb`)
        try {
            FileInputStream(file).use { fis ->
                val magic = ByteArray(4)
                if (fis.read(magic) == 4 &&
                    magic[0] == 'Q'.code.toByte() &&
                    magic[1] == 'F'.code.toByte() &&
                    magic[2] == 'I'.code.toByte() &&
                    magic[3] == 0xFB.toByte()
                ) {
                    return "QCOW2"
                }
            }
        } catch (_: Exception) {
        }
        return when (file.extension.lowercase(Locale.US)) {
            "qcow2" -> "QCOW2"
            "iso" -> "ISO"
            "vmdk" -> "VMDK"
            "vhdx" -> "VHDX"
            "img" -> "IMG"
            else -> "RAW"
        }
    }

    private fun resolveArchitecture(rawArch: String, qemuParams: String, hints: String): String {
        val archLower = rawArch.trim().lowercase(Locale.US)
        return when {
            archLower.contains("arm64") || archLower.contains("aarch64") -> QemuCommandBuilder.ARCH_AARCH64
            archLower.contains("x86_64") || archLower.contains("amd64") || archLower == "x64" -> QemuCommandBuilder.ARCH_X86_64
            archLower.contains("i386") || archLower.contains("x86") || archLower == "32" -> QemuCommandBuilder.ARCH_I386
            qemuParams.contains("aarch64", ignoreCase = true) || qemuParams.contains("-M virt", ignoreCase = true) || qemuParams.contains("-machine virt", ignoreCase = true) -> QemuCommandBuilder.ARCH_AARCH64
            qemuParams.contains("q35", ignoreCase = true) || hints.contains("x86_64") || hints.contains("amd64") || hints.contains("x64") -> QemuCommandBuilder.ARCH_X86_64
            hints.contains("arm64") || hints.contains("aarch64") -> QemuCommandBuilder.ARCH_AARCH64
            hints.contains("i386") || hints.contains("win95") || hints.contains("win98") || hints.contains("winxp") || hints.contains("freedos") || hints.contains("kolibri") -> QemuCommandBuilder.ARCH_I386
            else -> QemuCommandBuilder.ARCH_X86_64
        }
    }

    private fun detectOsFamily(hints: String): String {
        return when {
            hints.contains("windows") || hints.contains("win11") || hints.contains("win10") ||
                hints.contains("win7") || hints.contains("winxp") || hints.contains("win98") ||
                hints.contains("win95") || hints.contains("reactos") -> "Windows"
            hints.contains("macos") || hints.contains("darwin") || hints.contains("osx") || hints.contains("opencore") -> "macOS"
            hints.contains("android") || hints.contains("lineage") || hints.contains("bliss") -> "Android"
            hints.contains("ubuntu") || hints.contains("debian") || hints.contains("linux") ||
                hints.contains("alpine") || hints.contains("kali") || hints.contains("arch") ||
                hints.contains("fedora") || hints.contains("mint") || hints.contains("dsl") -> "Linux"
            else -> "Other"
        }
    }

    private fun parseQemuRamMb(qemuParams: String): Int? {
        val match = Regex("""(?:^|\s)-m\s+(\d+)\s*([GgMm])?""").find(qemuParams) ?: return null
        val value = match.groupValues[1].toIntOrNull() ?: return null
        val unit = match.groupValues[2].uppercase(Locale.US)
        return when (unit) {
            "G" -> value * 1024
            else -> value
        }
    }

    private fun parseQemuSmpCores(qemuParams: String): Int? {
        val match = Regex("""(?:^|\s)-smp\s+(?:cpus=)?(\d+)""").find(qemuParams) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun parseVgaCard(
        romJson: Map<String, String>?,
        qemuParams: String,
        isArm64: Boolean,
        isWindows: Boolean
    ): String {
        if (isArm64 && isWindows) return "ramfb"
        val declaredVga = romJson?.firstNonBlank("vga", "gpu", "display_card")?.lowercase(Locale.US)
        val flagMatch = Regex("""(?:^|\s)-vga\s+([A-Za-z0-9_-]+)""").find(qemuParams)?.groupValues?.get(1)?.lowercase(Locale.US)
        val raw = declaredVga ?: flagMatch ?: ""
        return when {
            raw.contains("ramfb") -> "ramfb"
            raw.contains("virtio") -> if (isArm64) "virtio-gpu-pci" else "virtio-vga"
            raw.contains("vmware") -> if (isArm64) "virtio-gpu-pci" else "vmware-svga"
            raw.contains("qxl") -> if (isArm64) "virtio-gpu-pci" else "qxl-vga"
            raw.contains("cirrus") -> if (isArm64) "virtio-gpu-pci" else "cirrus-vga"
            raw.contains("std") -> if (isArm64) "ramfb" else "std"
            isArm64 -> "virtio-gpu-pci"
            else -> "std"
        }
    }

    private fun resolveBootloaderMode(
        architecture: String,
        isWindows: Boolean,
        qemuParams: String,
        matchedBios: File?
    ): String {
        if (architecture == QemuCommandBuilder.ARCH_AARCH64) return "UEFI_EDK2"
        if (qemuParams.contains("ovmf", ignoreCase = true) ||
            qemuParams.contains("edk2", ignoreCase = true) ||
            qemuParams.contains("uefi", ignoreCase = true) ||
            matchedBios?.name?.contains("edk2", ignoreCase = true) == true ||
            matchedBios?.name?.contains("ovmf", ignoreCase = true) == true
        ) {
            return "UEFI_EDK2"
        }
        return if (architecture == QemuCommandBuilder.ARCH_I386) {
            "SEABIOS_CLASSIC_128K"
        } else if (isWindows && qemuParams.contains("q35", ignoreCase = true)) {
            "UEFI_EDK2"
        } else {
            "SEABIOS_LEGACY"
        }
    }

    /**
     * Keeps only safe extra QEMU flags from Vectras `rom-data.json` while stripping flags
     * that SnapVM Studio builds cleanly (storage, display, monitor, memory, cpu, bios, network).
     */
    private fun extractSafeCustomFlags(qemuParams: String): String {
        if (qemuParams.isBlank()) return ""
        val tokens = QemuCommandBuilder.tokenizeCustomFlags(qemuParams)
        val skipWithArg = setOf(
            "-m", "-smp", "-cpu", "-M", "-machine", "-accel", "-vga", "-display", "-vnc", "-spice",
            "-drive", "-hda", "-hdb", "-hdc", "-hdd", "-cdrom", "-fda", "-fdb",
            "-bios", "-L", "-boot", "-device", "-netdev", "-net", "-nic",
            "-audiodev", "-soundhw", "-qmp", "-monitor", "-serial", "-parallel",
            "-chardev", "-object", "-fsdev", "-virtfs", "-kernel", "-initrd", "-dtb", "-append"
        )
        val skipSolo = setOf("-nographic", "-nodefaults", "-no-user-config", "-enable-kvm", "-full-screen")
        val kept = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            when {
                t in skipWithArg -> i += 2
                t in skipSolo -> i += 1
                t.startsWith("-") && t in setOf("-no-reboot", "-no-shutdown", "-snapshot", "-S") -> {
                    kept.add(t)
                    i += 1
                }
                else -> i += 1
            }
        }
        return kept.joinToString(" ")
    }

    private fun Map<String, String>.firstNonBlank(vararg keys: String): String? {
        for (k in keys) {
            val v = this[k]?.trim().orEmpty()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
        }
        return null
    }

    private fun Map<String, String>.firstPositiveInt(vararg keys: String): Int? {
        for (k in keys) {
            val str = this[k]?.trim().orEmpty()
            val direct = str.toIntOrNull()
            if (direct != null && direct > 0) return direct
            val parsed = Regex("""\d+""").find(str)?.value?.toIntOrNull()
            if (parsed != null && parsed > 0) return parsed
        }
        return null
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }
}
