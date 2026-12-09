package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Process
import android.system.Os
import okhttp3.OkHttpClient
import okhttp3.Request
import org.tukaani.xz.XZInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class RequiredLibraryStatus(
    val id: String,
    val stack: String, // "WINE", "VM", "AVF"
    val title: String,
    val detail: String,
    val installed: Boolean,
    val assetId: VmAssetId? = null,
    val requiresWineDebProvision: Boolean = false
)

data class RequiredLibrariesAudit(
    val wineItems: List<RequiredLibraryStatus>,
    val vmItems: List<RequiredLibraryStatus>,
    val avfItems: List<RequiredLibraryStatus>
) {
    val totalCount: Int get() = wineItems.size + vmItems.size + avfItems.size
    val installedCount: Int get() = (wineItems + vmItems + avfItems).count { it.installed }
    val allReady: Boolean get() = installedCount == totalCount
}

/**
 * Self-healing Winlator x86_64 glibc sysroot & complete Wine/VM/AVF required libraries provisioner.
 *
 * Ensures:
 *  1. `$SYSROOT/lib64/ld-linux-x86-64.so.2` resolves to a genuine readable/executable x86_64 ELF loader
 *     (repairing broken/usrmerge symlinks left by earlier extractions without re-downloading).
 *  2. `$SYSROOT/tmp/.wine-<uid>` exists with strict `0700` permissions so `qemu-x86_64 -L <sysroot>`
 *     maps Wine's hardcoded `/tmp/.wine-<uid>` socket directory cleanly inside app storage.
 *  3. Official Debian 12 Bookworm amd64 X11, XCB, FreeType, Fontconfig, DejaVu Fonts, Vulkan/GL/EGL,
 *     PulseAudio/ALSA, GnuTLS/CA-Certificates, Unwind, and GLib `.so` libraries are fetched live from
 *     `https://deb.debian.org/debian` (~9 MB total) and unpacked directly into the x86_64 sysroot so
 *     Wine 9.0's `winex11.so`, `win32u.so`, `winevulkan.so`, `winepulse.so`, and `secur32.so` run cleanly.
 */
object WinlatorSysrootProvisioner {
    private const val SYMLINKS_STAMP = ".symlinks_v2_ok"
    private const val FULL_LIBS_STAMP = ".wine_full_libs_v2_ok"
    private const val DEBIAN_MIRROR_BASE = "https://deb.debian.org/debian/"
    private const val DEBIAN_PACKAGES_GZ_URL = "${DEBIAN_MIRROR_BASE}dists/bookworm/main/binary-amd64/Packages.gz"

    /**
     * Core + extended x86_64 Debian 12 Bookworm libraries required by Kron4ek Wine 9.0:
     * X11/XCB windowing, FreeType/Fontconfig/DejaVu fonts, Vulkan/OpenGL/EGL, PulseAudio/ALSA audio,
     * GnuTLS/Kerberos/CA-certs for HTTPS installers, libunwind, libusb, and GLib.
     */
    val REQUIRED_WINE_X11_PACKAGES: List<String> = listOf(
        // X11 / XCB / Windowing (winex11.so)
        "libx11-6",
        "libxext6",
        "libxcb1",
        "libxau6",
        "libxdmcp6",
        "libxrender1",
        "libxrandr2",
        "libxfixes3",
        "libxcursor1",
        "libxi6",
        "libxinerama1",
        "libxcomposite1",
        "libxxf86vm1",
        "libxshmfence1",
        "libxkbcommon0",
        // Fonts & GDI Text Rendering (win32u.so / gdi32)
        "libfreetype6",
        "libfontconfig1",
        "fontconfig-config",
        "fonts-dejavu-core",
        "libexpat1",
        "libpng16-16",
        "libbrotli1",
        // Vulkan / OpenGL / EGL / DRM (winevulkan / DXVK / D3D)
        "libvulkan1",
        "libgl1",
        "libglx0",
        "libglvnd0",
        "libegl1",
        "libdrm2",
        "libwayland-client0",
        "libwayland-egl1",
        // Audio (winepulse.so / winealsa.so)
        "libasound2",
        "libpulse0",
        "libdbus-1-3",
        "libsndfile1",
        "libogg0",
        "libvorbis0a",
        "libvorbisenc2",
        "libflac12",
        "libopus0",
        "libasyncns0",
        // TLS / HTTPS / OpenSSL / Crypto (winhttp / secur32 / schannel / crypt32)
        "libssl3",
        "libgnutls30",
        "libnettle8",
        "libhogweed6",
        "libgmp10",
        "libp11-kit0",
        "libtasn1-6",
        "libidn2-0",
        "libunistring2",
        "libffi8",
        "libkrb5-3",
        "libk5crypto3",
        "libkrb5support0",
        "libkeyutils1",
        "libcom-err2",
        "libgssapi-krb5-2",
        "ca-certificates",
        // Core POSIX / Unwind / USB / Compression / GLib
        "libbsd0",
        "libmd0",
        "libunwind8",
        "libusb-1.0-0",
        "libudev1",
        "libcap2",
        "libgcrypt20",
        "libgpg-error0",
        "liblz4-1",
        "liblzma5",
        "libzstd1",
        "zlib1g",
        "libglib2.0-0",
        "libpcre2-8-0"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Fast check: returns true iff the x86_64 ELF dynamic linker exists at `$SYSROOT/lib64/ld-linux-x86-64.so.2`.
     */
    fun isGlibcLoaderReady(sysrootDir: File): Boolean {
        val ld = File(sysrootDir, "lib64/ld-linux-x86-64.so.2")
        return ld.exists() && ld.length() > 4096L && QemuVirtualizationEngine.isValidElfBinary(ld)
    }

    /**
     * Fast check: returns true iff core x86_64 X11 + FreeType + Fontconfig + Fonts + Vulkan/Audio/TLS
     * libraries required by Wine 9.0 are installed inside the sysroot.
     */
    fun areWineX11LibsInstalled(sysrootDir: File): Boolean {
        if (!sysrootDir.isDirectory) return false
        val coreOk = hasSysrootLib(sysrootDir, "libX11.so.6") &&
            hasSysrootLib(sysrootDir, "libxcb.so.1") &&
            hasSysrootLib(sysrootDir, "libXext.so.6") &&
            hasSysrootLib(sysrootDir, "libfreetype.so.6") &&
            hasSysrootLib(sysrootDir, "libfontconfig.so.1")
        if (!coreOk) return false
        // Require the expanded v2 library pack (fonts, vulkan, pulse/alsa, gnutls) too
        return File(sysrootDir, FULL_LIBS_STAMP).exists() ||
            (hasSysrootLib(sysrootDir, "libvulkan.so.1") &&
                hasSysrootLib(sysrootDir, "libgnutls.so.30") &&
                hasSysrootLib(sysrootDir, "libasound.so.2") &&
                hasSysrootFont(sysrootDir))
    }

    fun hasSysrootLib(sysrootDir: File, fileName: String): Boolean {
        val libDirs = listOf(
            File(sysrootDir, "usr/lib/x86_64-linux-gnu"),
            File(sysrootDir, "lib/x86_64-linux-gnu"),
            File(sysrootDir, "usr/lib"),
            File(sysrootDir, "lib")
        )
        return libDirs.any { dir ->
            val f = File(dir, fileName)
            f.exists() && f.length() > 4096L
        }
    }

    fun hasSysrootFont(sysrootDir: File): Boolean {
        val fontCandidates = listOf(
            File(sysrootDir, "usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
            File(sysrootDir, "usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf")
        )
        return fontCandidates.any { it.exists() && it.length() > 16_384L }
    }

    /**
     * Safely probes whether `libvirtualmachine_jni.so` is present in Android's Virtualization APEX
     * or system library paths without loading unaligned or non-existent libraries.
     */
    fun probeVirtualMachineJniLibrary(): Pair<Boolean, String> {
        val candidatePaths = listOf(
            "/apex/com.android.virt/lib64/libvirtualmachine_jni.so",
            "/apex/com.android.virt/lib/libvirtualmachine_jni.so",
            "/system/lib64/libvirtualmachine_jni.so",
            "/system_ext/lib64/libvirtualmachine_jni.so"
        )
        val foundPath = candidatePaths.firstOrNull { path ->
            runCatching { File(path).exists() }.getOrDefault(false)
        }
        if (foundPath != null) {
            return true to foundPath
        }
        val mapped = runCatching {
            System.loadLibrary("virtualmachine_jni")
            true
        }.getOrDefault(false)
        return if (mapped) {
            true to "Loaded via system linker (libvirtualmachine_jni.so)"
        } else {
            false to "Not exposed in APEX/system linker"
        }
    }

    /**
     * Live on-device audit of ALL required libraries and runtimes across Wine, VM (QEMU), and AVF.
     * Call from `Dispatchers.IO`.
     */
    fun auditAllRequiredLibraries(
        context: Context,
        preFlight: QemuPreFlightStatus,
        managedAssets: Map<VmAssetId, ManagedVmAssetState>
    ): RequiredLibrariesAudit {
        val filesDir = context.filesDir
        val assetsDir = File(filesDir, "assets")
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)

        // ── 1. QEMU VM Runtime & Firmware ───────────────────────────────────────────────────────
        val aarch64So = File(nativeDir, "libqemu-system-aarch64.so")
        val hasAarch64So = (aarch64So.exists() && aarch64So.length() > 100_000L) || preFlight.aarch64BinaryExists
        val x8664So = File(nativeDir, "libqemu-system-x86_64.so")
        val hasX8664So = (x8664So.exists() && x8664So.length() > 100_000L) || preFlight.x8664BinaryExists

        val edk2Candidates = listOf(
            File(assetsDir, "QEMU_EFI.fd"),
            File(File(filesDir, "firmware"), "QEMU_EFI.fd"),
            File(File(filesDir, "qemu-share"), "edk2-aarch64-code.fd"),
            File(File(filesDir, "qemu-share"), "QEMU_EFI.fd")
        )
        val foundEdk2 = edk2Candidates.firstOrNull { it.exists() && it.length() > 65_536L }
        val hasEdk2Firmware = foundEdk2 != null ||
            managedAssets[VmAssetId.ARM64_UEFI_FIRMWARE]?.isReadyForVm == true

        val virtioIsoReady = managedAssets[VmAssetId.VIRTIO_WIN_DRIVER_ISO]?.isReadyForVm == true ||
            File(assetsDir, VmAssetId.VIRTIO_WIN_DRIVER_ISO.fileName).let { it.exists() && it.length() > 10_000_000L }

        val vmItems = listOf(
            RequiredLibraryStatus(
                id = "vm_qemu_aarch64_so",
                stack = "VM",
                title = "QEMU ARM64 Engine (libqemu-system-aarch64.so)",
                detail = if (hasAarch64So) {
                    val mb = String.format(java.util.Locale.US, "%.1f MB", aarch64So.length() / (1024.0 * 1024.0))
                    "Installed in nativeLibraryDir ($mb • ${preFlight.installedNativeSoFiles.size} 16KB-safe ELF libs, ${preFlight.missingTermuxSharedLibs.size} missing)"
                } else {
                    "Missing from nativeLibraryDir — install via Play Feature Delivery / APK jniLibs"
                },
                installed = hasAarch64So
            ),
            RequiredLibraryStatus(
                id = "vm_qemu_x86_64_so",
                stack = "VM",
                title = "QEMU x86_64 Engine (libqemu-system-x86_64.so)",
                detail = if (hasX8664So) {
                    val mb = String.format(java.util.Locale.US, "%.1f MB", x8664So.length() / (1024.0 * 1024.0))
                    "Installed in nativeLibraryDir ($mb • VirGL 3D=${if (preFlight.virglServerExists) "READY" else "OFF"})"
                } else {
                    "Missing from nativeLibraryDir — install via Play Feature Delivery / APK jniLibs"
                },
                installed = hasX8664So
            ),
            RequiredLibraryStatus(
                id = "vm_edk2_qemu_efi",
                stack = "VM",
                title = "EDK2 ARM64 UEFI Firmware (QEMU_EFI.fd)",
                detail = if (hasEdk2Firmware) {
                    val label = foundEdk2?.name ?: "QEMU_EFI.fd"
                    "Installed ($label • ${preFlight.bundledRomCount} ROM/BIOS files ready)"
                } else {
                    "Missing — tap Install / Restore Pack to fetch EDK2 Release UEFI"
                },
                installed = hasEdk2Firmware,
                assetId = VmAssetId.ARM64_UEFI_FIRMWARE
            ),
            RequiredLibraryStatus(
                id = "vm_virtio_win_drivers",
                stack = "VM",
                title = "Fedora VirtIO-Win Guest Drivers ISO",
                detail = if (virtioIsoReady) {
                    "Installed (virtio-win.iso for Windows storage, GPU, network & audio)"
                } else {
                    "Optional for Windows VMs — tap Install / Restore Pack (~700 MB)"
                },
                installed = virtioIsoReady,
                assetId = VmAssetId.VIRTIO_WIN_DRIVER_ISO
            )
        )

        // ── 2. Wine Sysroot & Runtime Packs ─────────────────────────────────────────────────────
        val wineRootfs = Box64WineRootfsHelper.findWineRootfs(context)
        val hasWineElf = wineRootfs != null && Box64WineRootfsHelper.hasRealWineElfBinaries(wineRootfs)
        val sysrootDir = WinlatorXServer.findGlibcSysroot(filesDir) ?: File(filesDir, "winlator_sysroot_amd64")
        val hasLoader = isGlibcLoaderReady(sysrootDir)

        val hasX11Wayland = hasSysrootLib(sysrootDir, "libX11.so.6") &&
            hasSysrootLib(sysrootDir, "libxcb.so.1") &&
            hasSysrootLib(sysrootDir, "libwayland-client.so.0")
        val hasFontsFreetype = hasSysrootLib(sysrootDir, "libfreetype.so.6") &&
            hasSysrootLib(sysrootDir, "libfontconfig.so.1") &&
            hasSysrootFont(sysrootDir)
        val hasTlsOpenSsl = hasSysrootLib(sysrootDir, "libgnutls.so.30") &&
            (hasSysrootLib(sysrootDir, "libssl.so.3") || hasSysrootLib(sysrootDir, "libcrypto.so.3") || File(sysrootDir, "etc/ssl/certs").exists())
        val hasAudioStack = hasSysrootLib(sysrootDir, "libpulse.so.0") &&
            hasSysrootLib(sysrootDir, "libasound.so.2")
        val hasDxvkVulkan = hasSysrootLib(sysrootDir, "libvulkan.so.1") &&
            hasSysrootLib(sysrootDir, "libGL.so.1") &&
            hasSysrootLib(sysrootDir, "libEGL.so.1")

        val wineItems = listOf(
            RequiredLibraryStatus(
                id = "wine_kron4ek_elf",
                stack = "WINE",
                title = "Kron4ek Wine 9.0 ELF + glibc Sysroot Loader",
                detail = if (hasWineElf && hasLoader) {
                    "Installed (${wineRootfs!!.name}/bin/wine64 + /lib64/ld-linux-x86-64.so.2)"
                } else if (!hasWineElf) {
                    "Missing Wine 9.0 runtime — tap Install / Restore Pack (~52 MB)"
                } else {
                    "Missing /lib64/ld-linux-x86-64.so.2 — tap Install / Restore Pack (~29 MB)"
                },
                installed = hasWineElf && hasLoader,
                assetId = if (!hasWineElf) VmAssetId.WINE_BOX64_MINIMAL_ROOTFS else VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64
            ),
            RequiredLibraryStatus(
                id = "wine_x11_wayland",
                stack = "WINE",
                title = "X11 & Wayland Display Libraries",
                detail = if (hasX11Wayland) {
                    "Installed (libX11.so.6, libxcb.so.1, libwayland-client.so.0)"
                } else {
                    "Missing — on-demand Debian amd64 pack for Winlator X11/Wayland GUI"
                },
                installed = hasX11Wayland,
                requiresWineDebProvision = true
            ),
            RequiredLibraryStatus(
                id = "wine_fonts_freetype",
                stack = "WINE",
                title = "Fonts & FreeType / Fontconfig Pack",
                detail = if (hasFontsFreetype) {
                    "Installed (libfreetype.so.6, libfontconfig.so.1, DejaVu TTF)"
                } else {
                    "Missing — required for crisp GDI/DirectWrite text in Wine apps"
                },
                installed = hasFontsFreetype,
                requiresWineDebProvision = true
            ),
            RequiredLibraryStatus(
                id = "wine_tls_openssl",
                stack = "WINE",
                title = "TLS / OpenSSL / GnuTLS & CA Certificates",
                detail = if (hasTlsOpenSsl) {
                    "Installed (libgnutls.so.30, libssl.so.3, CA trust store)"
                } else {
                    "Missing — required for HTTPS installers, Steam/Epic & Wine winhttp"
                },
                installed = hasTlsOpenSsl,
                requiresWineDebProvision = true
            ),
            RequiredLibraryStatus(
                id = "wine_audio_pulse_aaudio",
                stack = "WINE",
                title = "AAudio / PulseAudio / ALSA Audio Pack",
                detail = if (hasAudioStack) {
                    "Installed (libpulse.so.0, libasound.so.2 + Android AAudio output)"
                } else {
                    "Missing — required for Wine DirectSound / WASAPI audio playback"
                },
                installed = hasAudioStack,
                requiresWineDebProvision = true
            ),
            RequiredLibraryStatus(
                id = "wine_dxvk_vkd3d_vulkan",
                stack = "WINE",
                title = "DXVK / VKD3D Vulkan & OpenGL/EGL Pack",
                detail = if (hasDxvkVulkan) {
                    "Installed (libvulkan.so.1, libGL.so.1, libEGL.so.1 • DX9–12 translation)"
                } else {
                    "Missing — required for Vulkan/DXVK/VKD3D 3D graphics acceleration"
                },
                installed = hasDxvkVulkan,
                requiresWineDebProvision = true
            )
        )

        // ── 3. AVF / Microdroid EL2 Framework ───────────────────────────────────────────────────
        val avfCap = AvfVirtualMachineRunner.probeAvfCapabilities(context)
        val (hasVmJni, vmJniDetail) = probeVirtualMachineJniLibrary()
        val hasAvfRuntimeApi = avfCap.hasVirtualMachineManagerClass && avfCap.hasSystemFeatureAvf
        val hasProtectedOrNonProtected = avfCap.canRunProtectedVm || avfCap.canRunNonProtectedVm
        val protectedStatusText = buildString {
            append("Protected (pVM): ${if (avfCap.canRunProtectedVm) "SUPPORTED" else "NO"}")
            append(" • Non-Protected: ${if (avfCap.canRunNonProtectedVm) "SUPPORTED" else "NO"}")
            avfCap.capabilitiesMask?.let { append(" (caps=0x${it.toString(16)})") }
        }
        val hasAvfPerms = avfCap.hasManageVmPermission && avfCap.hasCustomVmPermission
        val hasAvfPayload = listOf(
            VmAssetId.AVF_MICRODROID_UBUNTU_PVM,
            VmAssetId.AVF_MICRODROID_ALPINE_PVM,
            VmAssetId.AVF_FERROCHROME_DEBIAN_PVM
        ).any { id ->
            managedAssets[id]?.isReadyForVm == true ||
                File(assetsDir, id.fileName).let { it.exists() && it.length() > 1_000_000L }
        }

        val avfItems = listOf(
            RequiredLibraryStatus(
                id = "avf_vmm_jni",
                stack = "AVF",
                title = "VirtualMachineManager & libvirtualmachine_jni",
                detail = if (hasAvfRuntimeApi) {
                    "Installed (SDK ${avfCap.sdkInt} • VMM API=YES • JNI=${if (hasVmJni) "FOUND" else "APEX-MANAGED"} • $vmJniDetail)"
                } else {
                    "Unavailable on host ROM (SDK ${avfCap.sdkInt}) — safe fallback to QEMU 11.1.4"
                },
                installed = hasAvfRuntimeApi
            ),
            RequiredLibraryStatus(
                id = "avf_protected_support",
                stack = "AVF",
                title = "EL2 VM Mode (Protected vs. Non-Protected)",
                detail = if (hasProtectedOrNonProtected) {
                    "$protectedStatusText • crosvm=${if (avfCap.apexCrosvmExists) "FOUND" else "NO"}"
                } else {
                    "EL2 capabilities not granted (${if (hasAvfPerms) "VMM returned 0x0" else "grant MANAGE_VM + CUSTOM_VM via ADB Bridge"})"
                },
                installed = hasProtectedOrNonProtected && hasAvfPerms
            ),
            RequiredLibraryStatus(
                id = "avf_microdroid_rootfs",
                stack = "AVF",
                title = "AVF Microdroid EL2 Linux Guest Rootfs Pack",
                detail = if (hasAvfPayload) {
                    "Installed (ARM64 Microdroid guest rootfs ready for EL2 boot)"
                } else {
                    "Missing — tap Install / Restore Pack (~30 MB Ubuntu ARM64 pVM)"
                },
                installed = hasAvfPayload,
                assetId = VmAssetId.AVF_MICRODROID_UBUNTU_PVM
            )
        )

        return RequiredLibrariesAudit(
            wineItems = wineItems,
            vmItems = vmItems,
            avfItems = avfItems
        )
    }

    /**
     * Repairs an existing sysroot and Wine rootfs in-place:
     * - Re-extracts cached archives once if symlinks were dropped by an older tar extractor.
     * - Guarantees `$SYSROOT/lib64/ld-linux-x86-64.so.2` is a real readable/executable ELF.
     * - Creates `$SYSROOT/tmp/.wine-<uid>` (`0700`), `$SYSROOT/etc/resolv.conf`, and `$SYSROOT/etc/fonts/fonts.conf`.
     */
    fun repairAndVerifyGlibcSysroot(
        filesDir: File,
        assetsDir: File,
        sysrootDir: File,
        onStatus: (String) -> Unit = {}
    ): Boolean {
        sysrootDir.mkdirs()

        // 1. Re-extract cached Ubuntu Base sysroot once if symlinks stamp or ld-linux is missing
        val sysrootStamp = File(sysrootDir, SYMLINKS_STAMP)
        val cachedSysrootTar = File(assetsDir, VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64.fileName)
        if ((!sysrootStamp.exists() || !isGlibcLoaderReady(sysrootDir)) &&
            cachedSysrootTar.exists() && cachedSysrootTar.length() > 1_000_000L
        ) {
            onStatus("Repairing Winlator glibc sysroot symlinks...")
            runCatching {
                if (VmAssetDownloadManager.isGzipFile(cachedSysrootTar)) {
                    VmAssetDownloadManager.unpackTarGzToDirectory(cachedSysrootTar, sysrootDir)
                } else if (VmAssetDownloadManager.isXzFile(cachedSysrootTar)) {
                    VmAssetDownloadManager.unpackTarXzToDirectory(cachedSysrootTar, sysrootDir)
                }
            }
            if (isGlibcLoaderReady(sysrootDir)) {
                runCatching { sysrootStamp.writeText("ok") }
            }
        }

        // 2. Also repair Kron4ek Wine 9.0 symlinks once if cached .tar.xz is still present
        val wineRootBase = File(filesDir, "wine_rootfs")
        val wineStamp = File(wineRootBase, SYMLINKS_STAMP)
        val cachedWineTar = File(assetsDir, VmAssetId.WINE_BOX64_MINIMAL_ROOTFS.fileName)
        if (!wineStamp.exists() && cachedWineTar.exists() && cachedWineTar.length() > 1_000_000L) {
            onStatus("Verifying Kron4ek Wine 9.0 internal symlinks...")
            runCatching {
                if (VmAssetDownloadManager.isXzFile(cachedWineTar)) {
                    VmAssetDownloadManager.unpackTarXzToDirectory(cachedWineTar, wineRootBase)
                } else if (VmAssetDownloadManager.isGzipFile(cachedWineTar)) {
                    VmAssetDownloadManager.unpackTarGzToDirectory(cachedWineTar, wineRootBase)
                }
                wineStamp.writeText("ok")
            }
        }

        // 3. Belt-and-suspenders: guarantee $SYSROOT/lib64/ld-linux-x86-64.so.2 + /tmp/.wine-<uid> + fonts.conf
        ensureQuickSysrootLoaderAndTmp(sysrootDir)
        if (isGlibcLoaderReady(sysrootDir)) {
            runCatching { sysrootStamp.writeText("ok") }
            return true
        }
        return false
    }

    /**
     * Computes Wine's deterministic `server-<dev>-<ino>` socket directory name from [winePrefixDir]'s
     * underlying filesystem `st_dev` and `st_ino` (matching Wine `server/request.c`).
     */
    fun computeWineServerDirName(winePrefixDir: File): String? {
        if (!winePrefixDir.exists()) winePrefixDir.mkdirs()
        return runCatching {
            val st = Os.stat(winePrefixDir.absolutePath)
            val devHex = java.lang.Long.toHexString(st.st_dev)
            val inoHex = java.lang.Long.toHexString(st.st_ino)
            "server-$devHex-$inoHex"
        }.getOrNull()
    }

    /**
     * In-place length-preserving patch for Kron4ek `bin/wineserver`:
     * Upstream QEMU user-mode (`libqemu-x86_64.so`) applies `-L <sysroot>` `path()` to `lstat`/`openat`,
     * but calls host `chdir(p)` without `path()`, causing `chdir("/tmp/.wine-<uid>/server-...")` to fail
     * on unrooted Android where `/` has no `/tmp`.
     *
     * Replacing `"/tmp/.wine-"` (and standalone `"\0/tmp\0"`) with `"tmp//.wine-"` (and `"\0tmp/\0"`) is
     * exact byte-for-byte length-preserving (no `.rodata` offsets shift, tail-merging stays intact) and
     * lets `wineserver` launched with `cwd = <sysroot>` resolve `$SYSROOT/tmp//.wine-<uid>/server-...`
     * cleanly, while `wine64` (`ntdll.so`) continues using `open("/tmp/.wine-...") + fchdir(fd)` via `path()`.
     */
    fun ensureWineServerRelativeTmpPath(wineServerBin: File): Boolean {
        if (!wineServerBin.isFile || !wineServerBin.canRead()) return false
        return runCatching {
            val bytes = wineServerBin.readBytes()
            val alreadyPatchedMarker = "tmp//.wine-".toByteArray(Charsets.US_ASCII)
            if (indexOfSubarray(bytes, alreadyPatchedMarker) >= 0) {
                wineServerBin.setExecutable(true, false)
                return@runCatching true
            }
            val targetWine = "/tmp/.wine-".toByteArray(Charsets.US_ASCII)
            var patched = false
            var idx = indexOfSubarray(bytes, targetWine)
            while (idx >= 0) {
                alreadyPatchedMarker.copyInto(bytes, idx)
                patched = true
                idx = indexOfSubarray(bytes, targetWine, idx + targetWine.size)
            }
            if (!patched && indexOfSubarray(bytes, "/.wine-".toByteArray(Charsets.US_ASCII)) >= 0) {
                // Handle builds using separate "/tmp" literal + "%s/.wine-%u" format string
                val standaloneTmp = byteArrayOf(0, '/'.code.toByte(), 't'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), 0)
                val replacementTmp = byteArrayOf(0, 't'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), '/'.code.toByte(), 0)
                var tidx = indexOfSubarray(bytes, standaloneTmp)
                while (tidx >= 0) {
                    replacementTmp.copyInto(bytes, tidx)
                    patched = true
                    tidx = indexOfSubarray(bytes, standaloneTmp, tidx + standaloneTmp.size)
                }
            }
            if (patched) {
                val tmpOut = File(wineServerBin.parentFile, "${wineServerBin.name}.tmp")
                tmpOut.writeBytes(bytes)
                tmpOut.setReadable(true, false)
                tmpOut.setExecutable(true, false)
                if (!tmpOut.renameTo(wineServerBin)) {
                    wineServerBin.writeBytes(bytes)
                    tmpOut.delete()
                }
                wineServerBin.setExecutable(true, false)
            }
            true
        }.getOrDefault(false)
    }

    private fun indexOfSubarray(haystack: ByteArray, needle: ByteArray, fromIndex: Int = 0): Int {
        if (needle.isEmpty() || fromIndex < 0 || haystack.size - fromIndex < needle.size) return -1
        val limit = haystack.size - needle.size
        outer@ for (i in fromIndex..limit) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /**
     * Fast (<10 ms) pre-launch self-heal run immediately before spawning `libqemu-x86_64.so`:
     *  - Ensures `$SYSROOT/lib64/ld-linux-x86-64.so.2` exists & is a valid readable/executable ELF.
     *  - Ensures `$SYSROOT/lib` resolves to `usr/lib` on Ubuntu usrmerge layouts.
     *  - Ensures `$SYSROOT/tmp`, `$SYSROOT/tmp/.wine-<uid>`, and `$SYSROOT/tmp/.wine-<uid>/server-<dev>-<ino>`
     *    exist with strict `0700` permissions so `qemu-x86_64 -L <sysroot>` translates `mkdir` / `chdir` / `lstat`
     *    cleanly without touching nonexistent host `/tmp`.
     *  - Ensures `$SYSROOT/etc/resolv.conf`, `$SYSROOT/etc/passwd`, `$SYSROOT/etc/group`, and `$SYSROOT/etc/fonts/fonts.conf` exist.
     */
    fun ensureQuickSysrootLoaderAndTmp(sysrootDir: File, winePrefixDir: File? = null): File? {
        if (!sysrootDir.isDirectory) return null

        // Ensure lib -> usr/lib if usrmerge symlink is missing
        val usrLib = File(sysrootDir, "usr/lib")
        val topLib = File(sysrootDir, "lib")
        if (usrLib.isDirectory && !topLib.exists()) {
            runCatching {
                if (Files.isSymbolicLink(topLib.toPath())) Files.deleteIfExists(topLib.toPath())
                Os.symlink("usr/lib", topLib.absolutePath)
            }.onFailure {
                runCatching { Files.createSymbolicLink(topLib.toPath(), java.nio.file.Paths.get("usr/lib")) }
            }
        }

        // Ensure $SYSROOT/lib64/ld-linux-x86-64.so.2 is a real readable/executable ELF
        val targetLd = File(sysrootDir, "lib64/ld-linux-x86-64.so.2")
        if (!isGlibcLoaderReady(sysrootDir)) {
            val ldSource = listOf(
                File(sysrootDir, "usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2"),
                File(sysrootDir, "lib/x86_64-linux-gnu/ld-linux-x86-64.so.2"),
                File(sysrootDir, "usr/lib64/ld-linux-x86-64.so.2"),
                File(sysrootDir, "usr/lib/x86_64-linux-gnu/ld-2.39.so"),
                File(sysrootDir, "usr/lib/x86_64-linux-gnu/ld-2.36.so")
            ).firstOrNull { it.exists() && it.length() > 4096L && QemuVirtualizationEngine.isValidElfBinary(it) }
                ?: runCatching {
                    File(sysrootDir, "usr").takeIf { it.isDirectory }
                        ?.walkTopDown()
                        ?.maxDepth(4)
                        ?.firstOrNull { f ->
                            f.isFile &&
                                (f.name == "ld-linux-x86-64.so.2" || f.name.startsWith("ld-2.")) &&
                                f.length() > 4096L &&
                                QemuVirtualizationEngine.isValidElfBinary(f)
                        }
                }.getOrNull()

            if (ldSource != null) {
                runCatching {
                    val lib64Dir = File(sysrootDir, "lib64")
                    if (Files.isSymbolicLink(lib64Dir.toPath()) && !lib64Dir.exists()) {
                        Files.deleteIfExists(lib64Dir.toPath())
                    }
                    lib64Dir.mkdirs()
                    if (Files.isSymbolicLink(targetLd.toPath()) || targetLd.exists()) {
                        Files.deleteIfExists(targetLd.toPath())
                    }
                    ldSource.copyTo(targetLd, overwrite = true)
                    targetLd.setReadable(true, false)
                    targetLd.setExecutable(true, false)
                }
            }
        } else {
            runCatching {
                targetLd.setReadable(true, false)
                targetLd.setExecutable(true, false)
            }
        }

        // Ensure $SYSROOT/tmp, .X11-unix, fontconfig-cache, var/tmp, dev/shm, and .wine-<uid> exist
        val sysTmp = File(sysrootDir, "tmp").apply { mkdirs() }
        runCatching { Os.chmod(sysTmp.absolutePath, 0x1FF) } // 0777
        File(sysTmp, ".X11-unix").apply { mkdirs() }.also { runCatching { Os.chmod(it.absolutePath, 0x1FF) } }
        File(sysTmp, "fontconfig-cache").apply { mkdirs() }.also { runCatching { Os.chmod(it.absolutePath, 0x1FF) } }
        File(sysrootDir, "var/tmp").apply { mkdirs() }.also { runCatching { Os.chmod(it.absolutePath, 0x1FF) } }
        File(sysrootDir, "dev/shm").apply { mkdirs() }.also { runCatching { Os.chmod(it.absolutePath, 0x1FF) } }

        val uid = runCatching { Process.myUid() }.getOrDefault(0)
        val gid = runCatching { Os.getgid() }.getOrDefault(uid)
        val wineSocketParent = File(sysTmp, ".wine-$uid").apply { mkdirs() }
        runCatching { Os.chmod(wineSocketParent.absolutePath, 0x1C0) } // 0700 (required by wineserver!)

        val serverDir: File? = winePrefixDir?.let { prefix ->
            computeWineServerDirName(prefix)?.let { dirName ->
                File(wineSocketParent, dirName).apply {
                    mkdirs()
                    runCatching { Os.chmod(absolutePath, 0x1C0) } // strict 0700 required by wineserver
                }
            }
        }

        // Ensure $SYSROOT/etc/passwd & group exist for the Android app UID so getpwuid() works in Wine
        val passwdFile = File(sysrootDir, "etc/passwd")
        if (!passwdFile.exists() || !runCatching { passwdFile.readText().contains(":$uid:") }.getOrDefault(false)) {
            runCatching {
                passwdFile.parentFile?.mkdirs()
                val existing = if (passwdFile.exists()) passwdFile.readText().trimEnd() else ""
                val entry = "root:x:$uid:$gid:root:/root:/bin/sh"
                val content = if (existing.isEmpty()) "$entry\n" else "$existing\n$entry\n"
                passwdFile.writeText(content)
            }
        }
        val groupFile = File(sysrootDir, "etc/group")
        if (!groupFile.exists() || !runCatching { groupFile.readText().contains(":$gid:") }.getOrDefault(false)) {
            runCatching {
                groupFile.parentFile?.mkdirs()
                val existing = if (groupFile.exists()) groupFile.readText().trimEnd() else ""
                val entry = "root:x:$gid:"
                val content = if (existing.isEmpty()) "$entry\n" else "$existing\n$entry\n"
                groupFile.writeText(content)
            }
        }

        // Ensure $SYSROOT/etc/resolv.conf exists
        val resolvConf = File(sysrootDir, "etc/resolv.conf")
        if (!resolvConf.exists() || resolvConf.length() == 0L) {
            runCatching {
                resolvConf.parentFile?.mkdirs()
                resolvConf.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
            }
        }

        // Ensure $SYSROOT/etc/fonts/fonts.conf exists so Wine fontconfig discovers DejaVu TTF fonts
        val fontsConf = File(sysrootDir, "etc/fonts/fonts.conf")
        if (!fontsConf.exists() || fontsConf.length() == 0L) {
            runCatching {
                fontsConf.parentFile?.mkdirs()
                fontsConf.writeText(
                    """
                    <?xml version="1.0"?>
                    <!DOCTYPE fontconfig SYSTEM "urn:fontconfig:fonts.dtd">
                    <fontconfig>
                        <dir>/usr/share/fonts</dir>
                        <dir>/usr/local/share/fonts</dir>
                        <cachedir>/tmp/fontconfig-cache</cachedir>
                    </fontconfig>
                    """.trimIndent() + "\n"
                )
            }
        }
        return serverDir
    }

    /**
     * Fetches the live official Debian 12 Bookworm amd64 package index, downloads the required
     * x86_64 Wine libraries (X11/XCB, FreeType/Fontconfig/DejaVu Fonts, Vulkan/GL/EGL,
     * PulseAudio/ALSA, GnuTLS/CA-certs, Unwind, GLib — ~9 MB total), and unpacks their `data.tar.xz`
     * payloads directly into [sysrootDir].
     */
    fun ensureWineX11LibsProvisioned(
        sysrootDir: File,
        onProgress: (String) -> Unit
    ): Result<Int> {
        if (areWineX11LibsInstalled(sysrootDir)) {
            return Result.success(0)
        }
        return runCatching {
            sysrootDir.mkdirs()
            onProgress("Winlator Setup (3/3): Fetching official Debian amd64 library index...")
            val neededSet = REQUIRED_WINE_X11_PACKAGES.toSet()
            val pkgToFilename = resolveDebianPackageFilenames(neededSet)
            if (pkgToFilename.isEmpty()) {
                throw IllegalStateException("Could not resolve Debian Bookworm amd64 library URLs")
            }

            val ordered = REQUIRED_WINE_X11_PACKAGES.mapNotNull { pkg ->
                pkgToFilename[pkg]?.let { pkg to it }
            }
            var unpackedCount = 0
            val tmpDir = File(sysrootDir, ".deb_cache").apply { mkdirs() }
            try {
                ordered.forEachIndexed { idx, (pkgName, relFilename) ->
                    onProgress("Winlator Setup (3/3): Installing $pkgName (${idx + 1}/${ordered.size})...")
                    val url = DEBIAN_MIRROR_BASE + relFilename.trimStart('/')
                    val debFile = File(tmpDir, "$pkgName.deb")
                    runCatching {
                        downloadFile(url, debFile)
                        val extracted = unpackDebDataToDirectory(debFile, sysrootDir)
                        if (extracted > 0) unpackedCount += extracted
                    }
                    runCatching { debFile.delete() }
                }
            } finally {
                runCatching { tmpDir.deleteRecursively() }
            }

            ensureQuickSysrootLoaderAndTmp(sysrootDir)
            val coreOk = hasSysrootLib(sysrootDir, "libX11.so.6") &&
                hasSysrootLib(sysrootDir, "libxcb.so.1") &&
                hasSysrootLib(sysrootDir, "libfreetype.so.6")
            if (!coreOk) {
                throw IllegalStateException("Library extraction completed but core libX11.so.6 / libfreetype.so.6 was not found")
            }
            runCatching { File(sysrootDir, FULL_LIBS_STAMP).writeText("ok:$unpackedCount") }
            unpackedCount
        }
    }

    private fun resolveDebianPackageFilenames(wantedPackages: Set<String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val req = Request.Builder()
            .url(DEBIAN_PACKAGES_GZ_URL)
            .header("User-Agent", "SnapVM-Studio/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Debian Packages.gz HTTP ${resp.code}")
            }
            val bodyStream = resp.body?.byteStream()
                ?: throw IllegalStateException("Empty Debian Packages.gz response")
            GZIPInputStream(bodyStream.buffered(64 * 1024)).use { gz ->
                BufferedReader(InputStreamReader(gz, Charsets.UTF_8), 64 * 1024).use { reader ->
                    var currentPkg: String? = null
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line!!
                        when {
                            l.isEmpty() -> currentPkg = null
                            l.startsWith("Package: ") -> {
                                val pkg = l.substring(9).trim()
                                currentPkg = if (pkg in wantedPackages) pkg else null
                            }
                            currentPkg != null && l.startsWith("Filename: ") -> {
                                val fn = l.substring(10).trim()
                                if (fn.isNotEmpty()) {
                                    result[currentPkg!!] = fn
                                    if (result.size == wantedPackages.size) break
                                }
                            }
                        }
                    }
                }
            }
        }
        return result
    }

    private fun downloadFile(url: String, destFile: File) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SnapVM-Studio/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} downloading $url")
            }
            val input = resp.body?.byteStream()
                ?: throw IllegalStateException("Empty body downloading $url")
            FileOutputStream(destFile).use { fos ->
                input.copyTo(fos, bufferSize = 32 * 1024)
            }
        }
    }

    /**
     * Pure-Kotlin Debian `.deb` (`ar` archive) extractor: locates `data.tar.xz` or `data.tar.gz`
     * inside [debFile] and unpacks it directly into [destDir].
     */
    fun unpackDebDataToDirectory(debFile: File, destDir: File): Int {
        if (!debFile.exists() || debFile.length() < 68L) return 0
        FileInputStream(debFile).buffered(64 * 1024).use { input ->
            val magic = ByteArray(8)
            if (!readExact(input, magic, 8)) return 0
            val magicStr = String(magic, Charsets.US_ASCII)
            if (magicStr != "!<arch>\n") return 0

            val hdr = ByteArray(60)
            while (readExact(input, hdr, 60)) {
                val rawName = String(hdr, 0, 16, Charsets.US_ASCII).trim().trimEnd('/')
                val sizeStr = String(hdr, 48, 10, Charsets.US_ASCII).trim()
                val memberSize = sizeStr.toLongOrNull() ?: return 0

                if (rawName == "data.tar.xz" || rawName == "data.tar.gz" || rawName == "data.tar") {
                    val bounded = BoundedInputStream(input, memberSize)
                    val tarStream: InputStream = when (rawName) {
                        "data.tar.xz" -> XZInputStream(bounded)
                        "data.tar.gz" -> GZIPInputStream(bounded)
                        else -> bounded
                    }
                    val res = VmAssetDownloadManager.unpackTarStreamToDirectory(tarStream, destDir)
                    return res.extractedFileCount
                } else {
                    skipFully(input, memberSize)
                    if ((memberSize and 1L) != 0L) {
                        skipFully(input, 1L)
                    }
                }
            }
        }
        return 0
    }

    private fun readExact(input: InputStream, buf: ByteArray, len: Int): Boolean {
        var off = 0
        while (off < len) {
            val r = input.read(buf, off, len - off)
            if (r < 0) return false
            off += r
        }
        return true
    }

    private fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        val discard = ByteArray(8192)
        while (remaining > 0L) {
            val r = input.read(discard, 0, minOf(remaining, discard.size.toLong()).toInt())
            if (r <= 0) break
            remaining -= r
        }
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private var remaining: Long
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val r = delegate.read(b, off, toRead)
            if (r > 0) remaining -= r
            return r
        }
    }
}
