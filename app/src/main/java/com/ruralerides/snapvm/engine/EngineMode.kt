package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.File

/**
 * Explicit runtime discriminator guaranteeing zero shared process pipeline,
 * environment variables, storage paths, or UI error banners between
 * QEMU Virtual Machines and Wine/Proton Containers.
 */
enum class EngineMode {
    QEMU_VM,
    WINE_CONTAINER
}

object EngineModeRouter {

    private val FORBIDDEN_QEMU_ENV_PREFIXES = listOf(
        "WINE",
        "BOX64",
        "FEX",
        "PROTON_",
        "DXVK_",
        "VKD3D_",
        "VK_ICD",
        "VK_DRIVER",
        "MESA_VK",
        "PULSE_",
        "GALLIUM_",
        "MESA_LOADER_",
        "MESA_GL_",
        "MESA_GLES_",
        "LIBGL_",
        "ZINK_",
        "TU_DEBUG",
        "SDL_",
        "FONTCONFIG_",
        "XDG_",
        "HODLL",
        "STEAM_",
        "MOZ_",
        "SNAPVM_WINE"
    )

    private val FORBIDDEN_QEMU_ENV_KEYS = setOf(
        "DISPLAY",
        "WAYLAND_DISPLAY",
        "XAUTHORITY",
        "LIBASOUND_PLUGIN_DIR",
        "ALSA_CONFIG_PATH",
        "GST_PLUGIN_PATH",
        "GST_PLUGIN_SYSTEM_PATH",
        "GST_PLUGIN_SCANNER"
    )

    private val FORBIDDEN_QEMU_PATH_TOKENS = listOf(
        "wine_rootfs",
        "bionic_arm64_sysroot",
        "bionic_vanilla_wine",
        "bionic_proton",
        "vulkan_khronos",
        "wine_prefix",
        "wine_prefixes",
        "winlator_sysroot"
    )

    private val DISK_IMAGE_FORMATS = setOf("QCOW2", "ISO", "IMG", "RAW", "VMDK", "VHDX")
    private val DISK_IMAGE_EXTENSIONS = listOf(".qcow2", ".iso", ".img", ".raw", ".vmdk", ".vhdx")
    private val QEMU_FIRMWARE_BOOTLOADERS = setOf(
        "SNAPBIOS_LEGACY_REAL",
        "SNAPUEFI_REAL",
        "SNAPUEFI_SECURE_WIN11",
        "SEABIOS_LEGACY",
        "OPENCORE_EFI",
        "SEABIOS",
        "BIOS",
        "EFI"
    )

    fun isQemuDiskOrFirmwareTarget(vm: VirtualMachineEntity): Boolean {
        if (vm.primaryImageFormat.uppercase() in DISK_IMAGE_FORMATS) return true
        val uriLow = vm.primaryImageUri.lowercase()
        val nameLow = vm.primaryImageName.lowercase()
        if (DISK_IMAGE_EXTENSIONS.any { uriLow.endsWith(it) || nameLow.endsWith(it) }) return true
        if (vm.bootloaderMode.uppercase() in QEMU_FIRMWARE_BOOTLOADERS) return true
        if (vm.engineType == VirtualizationEngineType.QEMU ||
            vm.engineType == VirtualizationEngineType.UTM ||
            vm.engineType == VirtualizationEngineType.SNAPCORE ||
            vm.engineType == VirtualizationEngineType.SNAPCORE_X86
        ) {
            return true
        }
        return false
    }

    fun isMisclassifiedLegacyQemuVm(vm: VirtualMachineEntity): Boolean {
        val hasQemuSignature = vm.primaryImageFormat.uppercase() in DISK_IMAGE_FORMATS ||
            vm.primaryImageUri.lowercase().let { p -> DISK_IMAGE_EXTENSIONS.any { p.endsWith(it) } } ||
            vm.primaryImageName.lowercase().let { p -> DISK_IMAGE_EXTENSIONS.any { p.endsWith(it) } } ||
            vm.bootloaderMode.uppercase() in QEMU_FIRMWARE_BOOTLOADERS ||
            vm.engineType.equals(VirtualizationEngineType.SNAPCORE_X86, ignoreCase = true)
        if (!hasQemuSignature) return false
        return vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
            vm.engineType == VirtualizationEngineType.BOX64_FEX ||
            vm.engineType.equals(VirtualizationEngineType.SNAPCORE_X86, ignoreCase = true) ||
            vm.wineEnvironmentType.isNotBlank() ||
            vm.bootloaderMode.equals("WINE_USER_SPACE", ignoreCase = true)
    }

    fun repairLegacyVmEntity(vm: VirtualMachineEntity): VirtualMachineEntity {
        if (vm.engineType.equals(VirtualizationEngineType.SNAPCORE_X86, ignoreCase = true)) {
            val defaultLoader = if (vm.architecture == QemuCommandBuilder.ARCH_I386) {
                "SNAPBIOS_LEGACY_REAL"
            } else {
                "SNAPUEFI_REAL"
            }
            return vm.copy(
                engineType = VirtualizationEngineType.QEMU,
                wineEnvironmentType = "",
                bootloaderMode = if (vm.bootloaderMode.equals("WINE_USER_SPACE", ignoreCase = true) || vm.bootloaderMode.isBlank()) {
                    defaultLoader
                } else {
                    vm.bootloaderMode
                }
            )
        }
        if (isMisclassifiedLegacyQemuVm(vm)) {
            val uriOrName = (vm.primaryImageUri.ifBlank { vm.primaryImageName }).lowercase()
            val fixedFormat = when {
                vm.primaryImageFormat.uppercase() in DISK_IMAGE_FORMATS -> vm.primaryImageFormat
                uriOrName.endsWith(".iso") -> "ISO"
                else -> "QCOW2"
            }
            val fixedBootloader = if (vm.bootloaderMode.equals("WINE_USER_SPACE", ignoreCase = true) || vm.bootloaderMode.isBlank()) {
                if (vm.architecture == QemuCommandBuilder.ARCH_I386) "SNAPBIOS_LEGACY_REAL" else "SNAPUEFI_REAL"
            } else {
                vm.bootloaderMode
            }
            return vm.copy(
                engineType = VirtualizationEngineType.QEMU,
                wineEnvironmentType = "",
                bootloaderMode = fixedBootloader,
                primaryImageFormat = fixedFormat
            )
        }
        return vm
    }

    /**
     * Deterministically resolves whether an entity belongs to the isolated
     * [EngineMode.WINE_CONTAINER] pipeline or the isolated [EngineMode.QEMU_VM] pipeline.
     */
    fun resolve(vm: VirtualMachineEntity): EngineMode {
        // Hard lock: QEMU disks, ISOs, SnapBIOS/SnapUEFI, or QEMU engines ALWAYS route to QEMU_VM
        if (isQemuDiskOrFirmwareTarget(vm)) {
            return EngineMode.QEMU_VM
        }
        if (WineContainerConfigStore.isWineEnvironment(vm)) {
            return EngineMode.WINE_CONTAINER
        }
        if (vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
            vm.engineType == VirtualizationEngineType.BOX64_FEX ||
            vm.wineEnvironmentType.isNotBlank()
        ) {
            return EngineMode.WINE_CONTAINER
        }
        if (vm.primaryImageFormat.equals("ROOTFS", ignoreCase = true) &&
            vm.engineType != VirtualizationEngineType.PROOT_LINUX &&
            vm.engineType != VirtualizationEngineType.AVF_MICRODROID_EL2 &&
            vm.engineType != VirtualizationEngineType.AVF_CROSVM &&
            vm.engineType != VirtualizationEngineType.AVF_FERROCHROME
        ) {
            return EngineMode.WINE_CONTAINER
        }
        return EngineMode.QEMU_VM
    }

    fun isWineContainer(vm: VirtualMachineEntity): Boolean =
        resolve(vm) == EngineMode.WINE_CONTAINER

    fun isQemuVm(vm: VirtualMachineEntity): Boolean =
        resolve(vm) == EngineMode.QEMU_VM

    /**
     * Storage root for QEMU VMs ONLY (`files/vms/vm_<id>/`).
     * Never creates or touches any `wine_prefix*` or `wine_prefixes/` folder.
     */
    fun qemuVmDir(filesDir: File, vmId: Int): File =
        File(File(filesDir, "vms"), "vm_$vmId")

    /**
     * Storage root for QEMU virtual disks (`files/disks/`).
     */
    fun qemuDisksDir(filesDir: File): File =
        File(filesDir, "disks")

    /**
     * Storage root for Wine/Proton container prefixes (`files/wine_prefixes/container_<id>/`).
     * Preserves read/write compatibility with legacy `files/wine_prefix_vm_<id>/` prefixes
     * if they already exist on disk, while keeping all Wine state strictly outside `files/vms/`.
     */
    fun winePrefixDir(filesDir: File, containerId: Int): File {
        val legacyDir = File(filesDir, "wine_prefix_vm_$containerId")
        if (legacyDir.isDirectory) {
            return legacyDir
        }
        return File(File(filesDir, "wine_prefixes"), "container_$containerId")
    }

    /**
     * Strict QEMU-only `LD_LIBRARY_PATH`: ONLY `<nativeLibraryDir>`.
     * Never includes `/vendor/lib64`, `wine_rootfs/`, `bionic_arm64_sysroot/`, or `vulkan_khronos/`.
     */
    fun qemuCleanLdLibraryPath(nativeLibraryDir: String): String =
        nativeLibraryDir.trim()

    /**
     * Builds a sanitized, strictly QEMU-only process environment map.
     * Any Wine, Box64, FEXCore, X11 DISPLAY, PulseAudio, or Vulkan ICD entries in [extraEnv]
     * are stripped so Wine/SnapLinux/VirGL state never leaks into QEMU.
     *
     * Optional [vmvgaTurnipIcdJsonPath] is NEVER set on Attempt 1 (Android's native
     * `/system/lib64/libvulkan.so` is always tried first with `VK_ICD_FILENAMES` unset). It is
     * ONLY wired on Attempt 2 Turnip fallback after verifying the staged `freedreno_icd.json`
     * target library exposes `VK_KHR_surface`, without touching VirGL or SnapLinux isolation.
     */
    fun buildCleanQemuEnvironment(
        nativeLibraryDir: String,
        cacheDir: File,
        filesDir: File,
        extraEnv: Map<String, String> = emptyMap(),
        vmvgaTurnipIcdJsonPath: String? = null
    ): MutableMap<String, String> {
        val clean = linkedMapOf<String, String>()
        for ((k, v) in extraEnv) {
            if (isAllowedQemuEnvEntry(k, v)) {
                clean[k] = v
            }
        }
        clean["LD_LIBRARY_PATH"] = qemuCleanLdLibraryPath(nativeLibraryDir)
        clean["TMPDIR"] = cacheDir.absolutePath
        clean["HOME"] = filesDir.absolutePath
        clean["PATH"] = listOf(nativeLibraryDir.trim(), "/system/bin", "/vendor/bin")
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(":")
        clean["TERM"] = "xterm-256color"
        if (!vmvgaTurnipIcdJsonPath.isNullOrBlank()) {
            val lowerIcd = vmvgaTurnipIcdJsonPath.lowercase()
            val icdFile = File(vmvgaTurnipIcdJsonPath)
            val hasForbiddenToken = FORBIDDEN_QEMU_PATH_TOKENS.any { lowerIcd.contains(it) }
            if (!hasForbiddenToken && icdFile.isFile) {
                clean["VK_ICD_FILENAMES"] = icdFile.absolutePath
                clean["VK_DRIVER_FILES"] = icdFile.absolutePath
            }
        }
        return clean
    }

    fun isAllowedQemuEnvEntry(key: String, value: String): Boolean {
        val upperKey = key.uppercase()
        if (upperKey in FORBIDDEN_QEMU_ENV_KEYS) return false
        if (FORBIDDEN_QEMU_ENV_PREFIXES.any { upperKey.startsWith(it) }) return false
        val lowerVal = value.lowercase()
        if (FORBIDDEN_QEMU_PATH_TOKENS.any { lowerVal.contains(it) }) return false
        return true
    }

    /**
     * Proactively creates & verifies all canonical QEMU, Linux PRoot, and Wine/Proton
     * workspace directories under [filesDir] while keeping QEMU and Wine storage isolated.
     */
    fun ensureWorkspaceDirectories(filesDir: File): List<String> {
        val requiredRelativeDirs = listOf(
            // QEMU VM workspace
            "vms",
            "disks",
            "isos",
            "firmware",
            "shared_folders",
            // Linux PRoot workspace
            "snaplinux_rootfs",
            "snaplinux_containers",
            "snaplinux_rootfs_cache",
            "snaplinux_bin",
            "proot_tmp",
            "proot_shm",
            "SnapShared",
            "SnapShared/SnapVM_Apps",
            // Wine/Proton Bionic sysroot, JIT/shader caches & bridges
            "bionic_arm64_sysroot/usr/lib",
            "bionic_arm64_sysroot/etc/ssl/certs",
            "bionic_arm64_sysroot/etc/fonts",
            "wine_rootfs",
            "wine_prefixes",
            "wine_drives_bridge",
            "wine_prefixes_bridge",
            "custom_gpu_drivers",
            "dxvk_state_cache",
            "mesa_shader_cache",
            "box64_jit_cache",
            "fex_disk_cache",
            "tmp/.X11-unix"
        )
        return requiredRelativeDirs.mapNotNull { rel ->
            val dir = File(filesDir, rel)
            val ok = runCatching { dir.isDirectory || dir.mkdirs() }.getOrDefault(false)
            if (ok) rel else null
        }
    }
}
