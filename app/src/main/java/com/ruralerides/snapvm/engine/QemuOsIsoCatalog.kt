package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Section 3: QEMU Full-System Overhaul, Verified Open-Source OS ISO Catalog,
 * EDID Viewport Matching, Smart Display Adapter Auto-Selection, VirtIO-Net
 * Port-Forwarding Builder, VirtIO-9p `~/SnapShared` Auto-Mount, Live QMP/HMP
 * Monitor Bridge, and LAN VNC/SPICE One-Time PIN Sharing.
 */
object QemuOsIsoCatalog {

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    enum class GuestArch(val qemuArch: String, val label: String) {
        AARCH64("aarch64", "ARM64 (aarch64)"),
        X86_64("x86_64", "x86_64 (amd64)"),
        I386("i386", "x86 32-bit (i386)")
    }

    enum class QemuDisplayAdapter(val qemuDeviceArg: String, val label: String) {
        VIRTIO_GPU_GL("virtio-gpu-gl-pci", "VirtIO-GPU 3D (VirGL / Venus)"),
        QXL_VGA("qxl-vga", "QXL SPICE VGA"),
        VMWARE_SVGA("vmware-svga", "VMware SVGA-II"),
        VIRTIO_GPU_2D("virtio-gpu-pci", "VirtIO-GPU 2D"),
        STD_VGA("std", "Standard Bochs/VGA (Safe)")
    }

    data class OsIsoEntry(
        val id: String,
        val name: String,
        val version: String,
        val arch: GuestArch,
        val category: String,
        val downloadUrl: String,
        val fileName: String,
        val approxSizeMb: Int,
        val recommendedRamMb: Int,
        val recommendedCpuCores: Int,
        val description: String,
        val license: String
    )

    data class PortForwardRule(
        val protocol: String = "tcp",
        val hostPort: Int,
        val guestPort: Int,
        val label: String = ""
    ) {
        fun toQemuHostFwdArg(): String {
            val proto = if (protocol.equals("udp", ignoreCase = true)) "udp" else "tcp"
            val safeHost = hostPort.coerceIn(1024, 65535)
            val safeGuest = guestPort.coerceIn(1, 65535)
            return "hostfwd=$proto::$safeHost-:$safeGuest"
        }
    }

    data class LanVncShareSession(
        val hostIp: String,
        val port: Int,
        val oneTimePin: String,
        val protocol: String,
        val qrPayload: String
    )

    val VERIFIED_OPEN_SOURCE_ISOS: List<OsIsoEntry> = listOf(
        OsIsoEntry(
            id = "alpine_aarch64",
            name = "Alpine Linux Standard",
            version = "3.21.3",
            arch = GuestArch.AARCH64,
            category = "Linux Minimal",
            downloadUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-standard-3.21.3-aarch64.iso",
            fileName = "alpine-standard-3.21.3-aarch64.iso",
            approxSizeMb = 188,
            recommendedRamMb = 1024,
            recommendedCpuCores = 2,
            description = "Ultra-fast musl/BusyBox ARM64 Linux ISO with instant EFI boot & VirtIO-9p support.",
            license = "MIT / GPL"
        ),
        OsIsoEntry(
            id = "alpine_x86_64",
            name = "Alpine Linux Standard",
            version = "3.21.3",
            arch = GuestArch.X86_64,
            category = "Linux Minimal",
            downloadUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/x86_64/alpine-standard-3.21.3-x86_64.iso",
            fileName = "alpine-standard-3.21.3-x86_64.iso",
            approxSizeMb = 212,
            recommendedRamMb = 1024,
            recommendedCpuCores = 2,
            description = "Lightweight x86_64 Linux server & desktop installer with low memory overhead.",
            license = "MIT / GPL"
        ),
        OsIsoEntry(
            id = "debian_13_arm64",
            name = "Debian 13 (Trixie) Netinst",
            version = "13-testing",
            arch = GuestArch.AARCH64,
            category = "Linux Desktop / Server",
            downloadUrl = "https://cdimage.debian.org/cdimage/weekly-builds/arm64/iso-cd/debian-testing-arm64-netinst.iso",
            fileName = "debian-13-trixie-arm64-netinst.iso",
            approxSizeMb = 640,
            recommendedRamMb = 2048,
            recommendedCpuCores = 4,
            description = "Official Debian 13 Trixie ARM64 network installer with full APT & desktop environments.",
            license = "DFSG / GPL"
        ),
        OsIsoEntry(
            id = "debian_13_amd64",
            name = "Debian 13 (Trixie) Netinst",
            version = "13-testing",
            arch = GuestArch.X86_64,
            category = "Linux Desktop / Server",
            downloadUrl = "https://cdimage.debian.org/cdimage/weekly-builds/amd64/iso-cd/debian-testing-amd64-netinst.iso",
            fileName = "debian-13-trixie-amd64-netinst.iso",
            approxSizeMb = 680,
            recommendedRamMb = 2048,
            recommendedCpuCores = 4,
            description = "Official Debian 13 Trixie x86_64 network installer for full PC emulation.",
            license = "DFSG / GPL"
        ),
        OsIsoEntry(
            id = "freedos_1_3",
            name = "FreeDOS LiveCD",
            version = "1.3",
            arch = GuestArch.I386,
            category = "Classic / Retro OS",
            downloadUrl = "https://www.ibiblio.org/pub/micro/pc-stuff/freedos/files/distributions/1.3/official/FD13-LiveCD.zip",
            fileName = "FD13-LiveCD.zip",
            approxSizeMb = 408,
            recommendedRamMb = 64,
            recommendedCpuCores = 1,
            description = "Open-source DOS-compatible OS for classic utilities, retro games, and BIOS tooling.",
            license = "GPLv2"
        ),
        OsIsoEntry(
            id = "reactos_live",
            name = "ReactOS Boot/Live CD",
            version = "0.4.15",
            arch = GuestArch.I386,
            category = "Windows-Compatible OS",
            downloadUrl = "https://github.com/reactos/reactos/releases/download/0.4.15-release/ReactOS-0.4.15-release-1-gdbb43bbaeb2-x86-iso.zip",
            fileName = "ReactOS-0.4.15-x86-iso.zip",
            approxSizeMb = 145,
            recommendedRamMb = 1024,
            recommendedCpuCores = 2,
            description = "Clean-room open-source NT-compatible operating system built for x86 PCs.",
            license = "GPLv2 / LGPL"
        ),
        OsIsoEntry(
            id = "haiku_r1_x86_64",
            name = "Haiku R1/beta5",
            version = "R1/beta5",
            arch = GuestArch.X86_64,
            category = "Alternative Desktop OS",
            downloadUrl = "https://s3.wasabisys.com/haiku-release/r1beta5/haiku-r1beta5-x86_64-anyboot.iso",
            fileName = "haiku-r1beta5-x86_64-anyboot.iso",
            approxSizeMb = 1480,
            recommendedRamMb = 2048,
            recommendedCpuCores = 2,
            description = "BeOS-inspired ultra-responsive open-source desktop OS with native POSIX & GUI stack.",
            license = "MIT"
        ),
        OsIsoEntry(
            id = "tinycore_x86",
            name = "TinyCore Linux CorePlus",
            version = "15.0",
            arch = GuestArch.I386,
            category = "Micro Linux",
            downloadUrl = "https://distro.ibiblio.org/tinycorelinux/15.x/x86/release/TinyCore-current.iso",
            fileName = "TinyCore-15.0.iso",
            approxSizeMb = 23,
            recommendedRamMb = 256,
            recommendedCpuCores = 1,
            description = "23 MB RAM-bootable desktop Linux ideal for instant smoke testing and low-RAM devices.",
            license = "GPLv2"
        )
    )

    /**
     * Matches the Android viewport aspect ratio to a crisp standard or ultrawide EDID resolution,
     * falling back safely to 1280x720 when viewport dimensions are invalid.
     */
    fun resolveEdidResolutionForViewport(viewportWidthPx: Int, viewportHeightPx: Int): Pair<Int, Int> {
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return 1280 to 720
        val w = maxOf(viewportWidthPx, viewportHeightPx)
        val h = minOf(viewportWidthPx, viewportHeightPx)
        val ratio = w.toDouble() / h.toDouble()
        return when {
            ratio >= 2.28 && w >= 3200 -> 3440 to 1440
            ratio >= 2.28 && w >= 2400 -> 2560 to 1080
            ratio >= 2.28 -> 1680 to 720
            ratio >= 2.05 && w >= 1500 -> 1560 to 720
            ratio >= 2.05 -> 1280 to 592
            ratio >= 1.68 -> 1280 to 720
            ratio >= 1.48 -> 1280 to 800
            else -> 1024 to 768
        }
    }

    /**
     * Smart Display Adapter auto-selection based on guest architecture, guest OS family,
     * and the host [UniversalDeviceProfiler.UniversalDeviceProfile] (respecting Safe Mode).
     */
    fun selectSmartDisplayAdapter(
        arch: GuestArch,
        guestOsHint: String,
        deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile?,
        safeMode: Boolean = false
    ): QemuDisplayAdapter {
        if (safeMode) return QemuDisplayAdapter.STD_VGA
        val lowOs = guestOsHint.lowercase(Locale.ROOT)
        val isLinuxGuest = lowOs.contains("linux") || lowOs.contains("ubuntu") ||
            lowOs.contains("debian") || lowOs.contains("alpine") || lowOs.contains("arch")
        val isWindowsOrReactOs = lowOs.contains("windows") || lowOs.contains("reactos")
        val isDosOrRetro = lowOs.contains("dos") || lowOs.contains("tinycore")
        val has3dGpu = deviceProfile != null &&
            deviceProfile.recommendedGpuPath != UniversalDeviceProfiler.RecommendedGpuDriverPath.LLVMPIPE_SAFE

        return when {
            isDosOrRetro -> QemuDisplayAdapter.STD_VGA
            arch == GuestArch.AARCH64 -> {
                if (isLinuxGuest && has3dGpu) QemuDisplayAdapter.VIRTIO_GPU_GL else QemuDisplayAdapter.VIRTIO_GPU_2D
            }
            isLinuxGuest && has3dGpu -> QemuDisplayAdapter.VIRTIO_GPU_GL
            isWindowsOrReactOs && arch == GuestArch.X86_64 -> QemuDisplayAdapter.QXL_VGA
            isWindowsOrReactOs && arch == GuestArch.I386 -> QemuDisplayAdapter.VMWARE_SVGA
            else -> QemuDisplayAdapter.STD_VGA
        }
    }

    /**
     * Builds QEMU `-netdev user,...` argument combining user-defined TCP/UDP port-forwarding rules.
     */
    fun buildVirtioNetArgs(rules: List<PortForwardRule>, netId: String = "net0"): List<String> {
        val fwdParts = rules.map { it.toQemuHostFwdArg() }
        val netdevVal = if (fwdParts.isEmpty()) {
            "user,id=$netId"
        } else {
            "user,id=$netId,${fwdParts.joinToString(",")}"
        }
        return listOf("-netdev", netdevVal, "-device", "virtio-net-pci,netdev=$netId")
    }

    /**
     * Builds QEMU VirtIO-9p arguments mounting `filesDir/SnapShared` into Linux guests
     * (`mount -t 9p -o trans=virtio snapshared /mnt/snapshared`).
     */
    fun buildVirtio9pSharedArgs(filesDir: File): List<String> {
        val sharedDir = File(filesDir, AppBrandConfig.SHARED_DIR_NAME).apply { mkdirs() }
        return listOf(
            "-fsdev",
            "local,id=snapshared,path=${sharedDir.absolutePath},security_model=mapped-xattr",
            "-device",
            "virtio-9p-pci,fsdev=snapshared,mount_tag=snapshared"
        )
    }

    /**
     * Generates a LAN VNC/SPICE sharing session with a cryptographically random 6-digit one-time PIN
     * and standard `vnc://` or `spice://` QR payload.
     */
    fun createLanVncShareSession(
        hostIp: String,
        port: Int = 5900,
        useSpice: Boolean = false
    ): LanVncShareSession {
        val pin = (100000 + SecureRandom().nextInt(900000)).toString()
        val proto = if (useSpice) "spice" else "vnc"
        val cleanIp = hostIp.ifBlank { "127.0.0.1" }
        val payload = "$proto://:$pin@$cleanIp:$port"
        return LanVncShareSession(
            hostIp = cleanIp,
            port = port,
            oneTimePin = pin,
            protocol = proto.uppercase(Locale.ROOT),
            qrPayload = payload
        )
    }

    fun isoStorageDir(context: Context): File =
        File(context.filesDir, "isos").apply { mkdirs() }

    fun installedIsoFile(context: Context, entry: OsIsoEntry): File? {
        val f = File(isoStorageDir(context), entry.fileName)
        return f.takeIf { it.isFile && it.length() > 1024L }
    }

    /**
     * Downloads an open-source OS ISO from [entry.downloadUrl] strictly on `Dispatchers.IO`,
     * enforcing [SnapStorageManager] 3x preflight, single-flight locking, and partial deletion on failure.
     */
    suspend fun downloadIso(
        context: Context,
        entry: OsIsoEntry,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = isoStorageDir(context)
        val outFile = File(dir, entry.fileName)
        val partFile = File(dir, "${entry.fileName}.part")
        val estBytes = entry.approxSizeMb.toLong() * 1024L * 1024L
        val preflight = SnapStorageManager.checkDownloadAndExtractPreflight(
            targetDir = dir,
            compressedBytes = estBytes,
            unpackedEstimateBytes = estBytes / 2L
        )
        if (!preflight.allowed) {
            return@withContext Result.failure(IllegalStateException(preflight.message))
        }

        runCatching {
            SnapStorageManager.withSingleFlightAssetLock(
                slotKey = "iso_${entry.id}",
                partialArchiveFile = partFile
            ) {
                val req = Request.Builder()
                    .url(entry.downloadUrl)
                    .header("User-Agent", "${AppBrandConfig.APP_NAME}/${AppBrandConfig.VERSION_TAG}")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code} downloading ${entry.name}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty HTTP response downloading ${entry.name}")
                    val total = body.contentLength().takeIf { it > 0L } ?: estBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var copied = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                digest.update(buf, 0, read)
                                copied += read
                                onProgress(copied, total)
                            }
                            output.flush()
                        }
                    }
                    if (copied < 1024L) {
                        throw IllegalStateException("Downloaded ISO for ${entry.name} was empty ($copied bytes)")
                    }
                    if (outFile.exists()) outFile.delete()
                    if (!partFile.renameTo(outFile)) {
                        partFile.copyTo(outFile, overwrite = true)
                        partFile.delete()
                    }
                    // Write SHA-256 sidecar for auditability
                    val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
                    File(dir, "${entry.fileName}.sha256").writeText("$shaHex  ${entry.fileName}\n")
                    outFile
                }
            }
        }
    }
}
