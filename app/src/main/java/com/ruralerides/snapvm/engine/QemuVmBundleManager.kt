package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.data.VirtualMachineEntity
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Self-Contained QEMU VM Container Bundle Manager (`filesDir/vms/vm_<id>/`).
 *
 * Keeps every QEMU virtual machine isolated in its own directory bundle:
 *  - `manifest.json` (+ atomic `.tmp` write & `.bak` automatic recovery on corruption)
 *  - `firmware/ovmf_vars.fd` (per-VM writable UEFI NVRAM with automatic legacy migration)
 *  - `disks/` (local qcow2/raw images)
 *  - `run/` (`qmp.sock`, `qga.sock`, `vnc.sock` — scrubbed before boot and on exit)
 *  - `logs/qemu-session.log` (bounded session log with rotation)
 *  - `snapshots/` (QMP snapshot metadata)
 */
object QemuVmBundleManager {

    const val BUNDLES_ROOT_NAME = "vms"
    const val MANIFEST_FILE_NAME = "manifest.json"
    const val MANIFEST_BACKUP_NAME = "manifest.json.bak"
    const val NVRAM_VARS_FILE_NAME = "ovmf_vars.fd"
    const val SANDBOX_OVERLAY_FILE_NAME = "sandbox_overlay.qcow2"
    const val SESSION_LOG_FILE_NAME = "qemu-session.log"
    const val MAX_SESSION_LOG_BYTES = 2L * 1024L * 1024L // 2 MB rotation cap

    enum class BundleOsPreset(
        val id: String,
        val label: String,
        val shortChipLabel: String,
        val arch: String,
        val defaultRamMb: Int,
        val defaultCpuCores: Int,
        val defaultDiskGb: Int,
        val uefiBoot: Boolean,
        val machineType: String,
        val description: String
    ) {
        WINDOWS_11_ARM64(
            id = "win11_arm64_uefi",
            label = "Windows 11 ARM64 (UEFI + VirtIO)",
            shortChipLabel = "Win11 ARM64",
            arch = "aarch64",
            defaultRamMb = 4096,
            defaultCpuCores = 4,
            defaultDiskGb = 40,
            uefiBoot = true,
            machineType = "virt",
            description = "Hardened ARM64 UEFI bundle with isolated ovmf_vars.fd, VirtIO GPU/disk/net, and TPM-ready flags."
        ),
        WINDOWS_10_X86_64(
            id = "win10_x64_q35",
            label = "Windows 10 x86_64 (Q35 + UEFI)",
            shortChipLabel = "Win10 x64",
            arch = "x86_64",
            defaultRamMb = 4096,
            defaultCpuCores = 4,
            defaultDiskGb = 40,
            uefiBoot = true,
            machineType = "q35",
            description = "Self-contained Q35 x86_64 bundle with isolated OVMF NVRAM, SATA/VirtIO storage, and USB tablet."
        ),
        DEBIAN_12_ARM64(
            id = "debian12_arm64_virt",
            label = "Debian 12 ARM64 Workstation (UEFI)",
            shortChipLabel = "Debian ARM64",
            arch = "aarch64",
            defaultRamMb = 3072,
            defaultCpuCores = 4,
            defaultDiskGb = 24,
            uefiBoot = true,
            machineType = "virt",
            description = "Fast ARM64 VirtIO Linux VM bundle with persistent EFI NVRAM and serial + VNC graphics."
        ),
        ALPINE_ULTRA_FAST_ARM64(
            id = "alpine_arm64_fast",
            label = "Alpine Linux ARM64 Ultra-Fast",
            shortChipLabel = "Alpine Fast",
            arch = "aarch64",
            defaultRamMb = 1024,
            defaultCpuCores = 2,
            defaultDiskGb = 8,
            uefiBoot = true,
            machineType = "virt",
            description = "Lightweight low-RAM ARM64 Linux VM bundle for instant boot and server labs."
        )
    }

    data class BundleLayout(
        val vmId: Int,
        val bundleDir: File,
        val manifestFile: File,
        val manifestBackupFile: File,
        val firmwareDir: File,
        val nvramVarsFile: File,
        val disksDir: File,
        val runDir: File,
        val logsDir: File,
        val sessionLogFile: File,
        val snapshotsDir: File
    )

    data class BundleManifest(
        val schemaVersion: Int = 2,
        val vmId: Int,
        val name: String,
        val arch: String,
        val ramMb: Int,
        val cpuCores: Int,
        val diskPath: String,
        val isoPath: String,
        val uefiFirmwarePath: String,
        val nvramVarsPath: String,
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    data class BundleHealthFinding(
        val code: String,
        val severity: String, // "OK", "WARN", "ERROR"
        val message: String
    )

    data class BundleHealthReport(
        val vmId: Int,
        val bundleDirPath: String,
        val scorePercent: Int,
        val manifestHealthy: Boolean,
        val recoveredFromBackup: Boolean,
        val nvramPresent: Boolean,
        val nvramBytes: Long,
        val staleSocketCount: Int,
        val sessionLogBytes: Long,
        val findings: List<BundleHealthFinding>
    )

    fun bundleDirFor(filesDir: File, vmId: Int): File =
        File(File(filesDir, BUNDLES_ROOT_NAME), "vm_$vmId")

    fun resolveLayout(filesDir: File, vmId: Int): BundleLayout {
        val dir = bundleDirFor(filesDir, vmId)
        val fwDir = File(dir, "firmware")
        val disksDir = File(dir, "disks")
        val runDir = File(dir, "run")
        val logsDir = File(dir, "logs")
        val snapsDir = File(dir, "snapshots")
        return BundleLayout(
            vmId = vmId,
            bundleDir = dir,
            manifestFile = File(dir, MANIFEST_FILE_NAME),
            manifestBackupFile = File(dir, MANIFEST_BACKUP_NAME),
            firmwareDir = fwDir,
            nvramVarsFile = File(fwDir, NVRAM_VARS_FILE_NAME),
            disksDir = disksDir,
            runDir = runDir,
            logsDir = logsDir,
            sessionLogFile = File(logsDir, SESSION_LOG_FILE_NAME),
            snapshotsDir = snapsDir
        )
    }

    fun ensureBundleDirectories(filesDir: File, vmId: Int): BundleLayout {
        val layout = resolveLayout(filesDir, vmId)
        layout.bundleDir.mkdirs()
        layout.firmwareDir.mkdirs()
        layout.disksDir.mkdirs()
        layout.runDir.mkdirs()
        layout.logsDir.mkdirs()
        layout.snapshotsDir.mkdirs()
        return layout
    }

    /**
     * Migrates any legacy `filesDir/firmware/nvram_vm_<id>*.fd` into the self-contained
     * `filesDir/vms/vm_<id>/firmware/ovmf_vars.fd` location without losing existing UEFI boot entries.
     */
    fun migrateLegacyNvramIfPresent(filesDir: File, vmId: Int): File {
        val layout = ensureBundleDirectories(filesDir, vmId)
        if (layout.nvramVarsFile.isFile && layout.nvramVarsFile.length() > 0L) {
            return layout.nvramVarsFile
        }
        val legacyNvramDir = File(filesDir, "nvram")
        val legacyFirmwareDir = File(filesDir, "firmware")
        val legacyCandidates = listOf(
            File(legacyNvramDir, "vm_${vmId}_aarch64_vars.fd"),
            File(legacyNvramDir, "vm_${vmId}_x86_64_vars.fd"),
            File(legacyNvramDir, "vm_${vmId}_i386_vars.fd"),
            File(legacyFirmwareDir, "nvram_vm_${vmId}.fd"),
            File(legacyFirmwareDir, "ovmf_vars_vm_${vmId}.fd")
        ) + (legacyNvramDir.listFiles()?.filter {
            it.isFile && it.name.startsWith("vm_${vmId}_") && it.name.endsWith("_vars.fd")
        }.orEmpty())

        val source = legacyCandidates.firstOrNull { it.isFile && it.length() > 0L }
        if (source != null) {
            runCatching {
                source.copyTo(layout.nvramVarsFile, overwrite = true)
            }
        }
        return layout.nvramVarsFile
    }

    /**
     * Atomically writes `manifest.json` (staging to `.tmp`, rotating previous valid manifest to `.bak`).
     */
    fun writeManifestAtomic(filesDir: File, vm: VirtualMachineEntity): BundleLayout {
        val layout = ensureBundleDirectories(filesDir, vm.id)
        val manifest = BundleManifest(
            vmId = vm.id,
            name = vm.name,
            arch = vm.architecture,
            ramMb = vm.ramLimitMb,
            cpuCores = vm.cpuCores,
            diskPath = vm.primaryImageUri,
            isoPath = vm.driverIsoUri.orEmpty(),
            uefiFirmwarePath = vm.uefiBiosUri.orEmpty(),
            nvramVarsPath = layout.nvramVarsFile.absolutePath,
            updatedAtMs = System.currentTimeMillis()
        )
        writeManifestObjectAtomic(layout, manifest)
        return layout
    }

    fun writeManifestObjectAtomic(layout: BundleLayout, manifest: BundleManifest) {
        layout.bundleDir.mkdirs()
        val json = JSONObject().apply {
            put("schemaVersion", manifest.schemaVersion)
            put("vmId", manifest.vmId)
            put("name", manifest.name)
            put("arch", manifest.arch)
            put("ramMb", manifest.ramMb)
            put("cpuCores", manifest.cpuCores)
            put("diskPath", manifest.diskPath)
            put("isoPath", manifest.isoPath)
            put("uefiFirmwarePath", manifest.uefiFirmwarePath)
            put("nvramVarsPath", manifest.nvramVarsPath)
            put("updatedAtMs", manifest.updatedAtMs)
        }.toString(2)

        if (layout.manifestFile.isFile && layout.manifestFile.length() > 16L) {
            runCatching {
                val existing = layout.manifestFile.readText(Charsets.UTF_8)
                JSONObject(existing) // only rotate to .bak if currently valid JSON
                layout.manifestFile.copyTo(layout.manifestBackupFile, overwrite = true)
            }
        }
        val tmp = File(layout.bundleDir, "$MANIFEST_FILE_NAME.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(layout.manifestFile)) {
            layout.manifestFile.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /**
     * Reads `manifest.json` with automatic `.bak` self-healing recovery if the primary manifest
     * was truncated or corrupted by a sudden power loss.
     */
    fun readManifestWithRecovery(filesDir: File, vmId: Int): Pair<BundleManifest?, Boolean> {
        val layout = resolveLayout(filesDir, vmId)
        parseManifestFile(layout.manifestFile)?.let { return it to false }
        parseManifestFile(layout.manifestBackupFile)?.let { recovered ->
            runCatching { writeManifestObjectAtomic(layout, recovered) }
            return recovered to true
        }
        return null to false
    }

    private fun parseManifestFile(file: File): BundleManifest? {
        if (!file.isFile || file.length() < 8L) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            BundleManifest(
                schemaVersion = obj.optInt("schemaVersion", 2),
                vmId = obj.getInt("vmId"),
                name = obj.optString("name", ""),
                arch = obj.optString("arch", "aarch64"),
                ramMb = obj.optInt("ramMb", 2048),
                cpuCores = obj.optInt("cpuCores", 2),
                diskPath = obj.optString("diskPath", ""),
                isoPath = obj.optString("isoPath", ""),
                uefiFirmwarePath = obj.optString("uefiFirmwarePath", ""),
                nvramVarsPath = obj.optString("nvramVarsPath", ""),
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }.getOrNull()
    }

    fun cleanBundleRuntimeSockets(filesDir: File, vmId: Int): Int {
        val layout = resolveLayout(filesDir, vmId)
        if (!layout.runDir.isDirectory) return 0
        var removed = 0
        layout.runDir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".sock") || f.name.endsWith(".pid") || f.name.endsWith(".lock")) {
                if (f.delete()) removed++
            }
        }
        return removed
    }

    private val sessionLogLock = Any()

    /**
     * Appends a timestamped line to `vms/vm_<id>/logs/qemu-session.log` with automatic 2 MB rotation.
     * Thread-safe across concurrent stdout/stderr/QMP/VNC loggers and sanitized against raw NUL bytes.
     */
    fun appendSessionLogLine(filesDir: File, vmId: Int, line: String) {
        synchronized(sessionLogLock) {
            runCatching {
                val layout = ensureBundleDirectories(filesDir, vmId)
                val logFile = layout.sessionLogFile
                if (logFile.isFile && logFile.length() >= MAX_SESSION_LOG_BYTES) {
                    val prev = File(layout.logsDir, "$SESSION_LOG_FILE_NAME.prev")
                    prev.delete()
                    logFile.renameTo(prev)
                }
                val cleanLine = line.replace('\u0000', ' ').replace("\r\n", "\n").replace('\r', '\n')
                val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                logFile.appendText("[$ts] $cleanLine\n", Charsets.UTF_8)
            }
        }
    }

    fun readRecentSessionLog(filesDir: File, vmId: Int, maxChars: Int = 24_000): String {
        val file = resolveLayout(filesDir, vmId).sessionLogFile
        if (!file.isFile) return ""
        return runCatching {
            val text = file.readText(Charsets.UTF_8)
            if (text.length <= maxChars) text else text.takeLast(maxChars)
        }.getOrDefault("")
    }

    /**
     * Clones per-VM isolated artifacts (`ovmf_vars.fd` NVRAM) into the destination VM bundle
     * so cloned VMs never share UEFI variable state.
     */
    fun cloneBundleArtifacts(filesDir: File, sourceVmId: Int, destVm: VirtualMachineEntity): BundleLayout {
        val srcLayout = resolveLayout(filesDir, sourceVmId)
        val dstLayout = ensureBundleDirectories(filesDir, destVm.id)
        if (srcLayout.nvramVarsFile.isFile && srcLayout.nvramVarsFile.length() > 0L) {
            runCatching { srcLayout.nvramVarsFile.copyTo(dstLayout.nvramVarsFile, overwrite = true) }
        }
        writeManifestAtomic(filesDir, destVm)
        return dstLayout
    }

    fun resetBundleNvram(filesDir: File, vmId: Int): Boolean {
        val layout = resolveLayout(filesDir, vmId)
        var deleted = false
        if (layout.nvramVarsFile.exists()) {
            deleted = layout.nvramVarsFile.delete() || deleted
        }
        return deleted
    }

    fun deleteBundle(filesDir: File, vmId: Int): Boolean {
        val dir = bundleDirFor(filesDir, vmId)
        return if (dir.exists()) dir.deleteRecursively() else true
    }

    /**
     * Builds exact `qemu-img check` arguments (`-r leaks` for safe leak-only repair,
     * or `-r all` for full cluster/refcount recovery).
     */
    fun buildQemuImgCheckCommandArgs(
        qemuImgBinaryPath: String,
        diskPath: String,
        repair: Boolean = true,
        leaksOnly: Boolean = true
    ): List<String> {
        val args = mutableListOf(qemuImgBinaryPath, "check")
        if (repair) {
            args.add("-r")
            args.add(if (leaksOnly) "leaks" else "all")
        }
        args.add(diskPath)
        return args
    }

    /**
     * Resolves the per-VM Copy-on-Write (CoW) sandbox overlay path inside `vms/vm_<id>/disks/`.
     */
    fun sandboxOverlayFile(filesDir: File, vmId: Int): File =
        File(resolveLayout(filesDir, vmId).disksDir, SANDBOX_OVERLAY_FILE_NAME)

    fun hasSandboxOverlay(filesDir: File, vmId: Int): Boolean {
        val f = sandboxOverlayFile(filesDir, vmId)
        return f.isFile && f.length() > 0L
    }

    fun sandboxOverlaySizeBytes(filesDir: File, vmId: Int): Long {
        val f = sandboxOverlayFile(filesDir, vmId)
        return if (f.isFile) f.length() else 0L
    }

    /**
     * Builds exact `qemu-img create -f qcow2 -F <backingFormat> -b <baseDiskPath> <overlayPath>`
     * arguments for One-Tap CoW Sandbox Mode so guest writes never touch the primary image until committed.
     */
    fun buildCreateCowOverlayArgs(
        qemuImgBinaryPath: String,
        baseDiskPath: String,
        overlayPath: String,
        backingFormat: String = "qcow2"
    ): List<String> {
        val safeFmt = backingFormat.trim().lowercase().ifBlank { "qcow2" }
        return listOf(
            qemuImgBinaryPath,
            "create",
            "-f", "qcow2",
            "-F", safeFmt,
            "-b", baseDiskPath,
            overlayPath
        )
    }

    /**
     * Builds exact `qemu-img commit <overlayPath>` arguments to merge sandbox overlay changes
     * permanently back into its base backing image.
     */
    fun buildCommitCowOverlayArgs(
        qemuImgBinaryPath: String,
        overlayPath: String
    ): List<String> = listOf(qemuImgBinaryPath, "commit", overlayPath)

    /**
     * Discards a VM's CoW sandbox overlay file cleanly without modifying the base disk.
     */
    fun discardSandboxOverlay(filesDir: File, vmId: Int): Boolean {
        val overlay = sandboxOverlayFile(filesDir, vmId)
        return if (overlay.exists()) overlay.delete() else true
    }

    /**
     * Runs pre-boot bundle preflight: ensures directory structure, migrates legacy NVRAM,
     * scrubs stale sockets/locks, validates/heals `manifest.json`, and returns a live health report.
     */
    fun runPreBootBundlePreflight(filesDir: File, vm: VirtualMachineEntity): BundleHealthReport {
        ensureBundleDirectories(filesDir, vm.id)
        migrateLegacyNvramIfPresent(filesDir, vm.id)
        cleanBundleRuntimeSockets(filesDir, vm.id)
        val (existingManifest, recovered) = readManifestWithRecovery(filesDir, vm.id)
        if (existingManifest == null || existingManifest.name != vm.name || existingManifest.diskPath != vm.primaryImageUri) {
            writeManifestAtomic(filesDir, vm)
        }
        return inspectBundleHealth(filesDir, vm, recoveredFlag = recovered)
    }

    fun inspectBundleHealth(
        filesDir: File,
        vm: VirtualMachineEntity,
        recoveredFlag: Boolean = false
    ): BundleHealthReport {
        val layout = resolveLayout(filesDir, vm.id)
        val (manifest, recoveredNow) = readManifestWithRecovery(filesDir, vm.id)
        val recovered = recoveredFlag || recoveredNow
        val findings = mutableListOf<BundleHealthFinding>()
        var score = 100

        if (manifest != null) {
            findings += BundleHealthFinding(
                code = "MANIFEST_OK",
                severity = "OK",
                message = if (recovered) "manifest.json recovered automatically from .bak" else "manifest.json valid (schema v${manifest.schemaVersion})"
            )
        } else {
            score -= 25
            findings += BundleHealthFinding(
                code = "MANIFEST_MISSING",
                severity = "WARN",
                message = "manifest.json missing — tap Heal Bundle to initialize"
            )
        }

        val nvramOk = layout.nvramVarsFile.isFile && layout.nvramVarsFile.length() > 0L
        val nvramBytes = if (nvramOk) layout.nvramVarsFile.length() else 0L
        if (nvramOk) {
            findings += BundleHealthFinding(
                code = "NVRAM_ISOLATED",
                severity = "OK",
                message = "Isolated per-VM UEFI NVRAM (${nvramBytes / 1024} KB)"
            )
        } else {
            findings += BundleHealthFinding(
                code = "NVRAM_FRESH",
                severity = "OK",
                message = "Fresh per-VM ovmf_vars.fd will be provisioned on first UEFI boot"
            )
        }

        val staleSockets = layout.runDir.listFiles()
            ?.count { it.name.endsWith(".sock") || it.name.endsWith(".lock") } ?: 0
        if (staleSockets > 0) {
            score -= 10
            findings += BundleHealthFinding(
                code = "STALE_SOCKETS",
                severity = "WARN",
                message = "$staleSockets stale socket/lock file(s) in run/ (auto-cleaned on boot)"
            )
        }

        val diskPath = vm.primaryImageUri.trim()
        if (diskPath.startsWith("/")) {
            val diskFile = File(diskPath)
            if (diskFile.isFile && diskFile.length() > 0L) {
                findings += BundleHealthFinding(
                    code = "DISK_OK",
                    severity = "OK",
                    message = "Disk ready (${diskFile.name}, ${diskFile.length() / (1024 * 1024)} MB)"
                )
            } else {
                score -= 35
                findings += BundleHealthFinding(
                    code = "DISK_MISSING",
                    severity = "ERROR",
                    message = "Attached disk file not found on storage: ${diskFile.name}"
                )
            }
        }

        if (hasSandboxOverlay(filesDir, vm.id)) {
            val ovMb = (sandboxOverlaySizeBytes(filesDir, vm.id) / (1024L * 1024L)).coerceAtLeast(1L)
            findings += BundleHealthFinding(
                code = "COW_SANDBOX_OVERLAY_ACTIVE",
                severity = "WARN",
                message = "CoW Sandbox overlay present (${SANDBOX_OVERLAY_FILE_NAME}, ${ovMb} MB) — Commit or Discard when ready"
            )
        }

        val logBytes = if (layout.sessionLogFile.isFile) layout.sessionLogFile.length() else 0L
        return BundleHealthReport(
            vmId = vm.id,
            bundleDirPath = layout.bundleDir.absolutePath,
            scorePercent = score.coerceIn(0, 100),
            manifestHealthy = manifest != null,
            recoveredFromBackup = recovered,
            nvramPresent = nvramOk,
            nvramBytes = nvramBytes,
            staleSocketCount = staleSockets,
            sessionLogBytes = logBytes,
            findings = findings
        )
    }
}
