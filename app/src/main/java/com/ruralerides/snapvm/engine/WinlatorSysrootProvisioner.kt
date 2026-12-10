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
import java.io.IOException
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
    private const val SYMLINKS_STAMP = ".symlinks_v3_ok"
    private const val PREV_FULL_LIBS_STAMP = ".wine_full_libs_v3_ok"
    private const val FULL_LIBS_STAMP = ".wine_full_libs_v4_ok"
    const val CODECS_DRIVERS_STAMP = ".wine_codecs_drivers_v1_ok"
    const val VKD3D_LIBS_STAMP = ".wine_vkd3d_v1_ok"
    private const val DEBIAN_MIRROR_BASE = "https://deb.debian.org/debian/"
    private const val DEBIAN_PACKAGES_GZ_URL = "${DEBIAN_MIRROR_BASE}dists/bookworm/main/binary-amd64/Packages.gz"

    /**
     * Core + extended x86_64 Debian 12 Bookworm libraries required by Kron4ek Wine 9.21 WoW64:
     * X11/XCB windowing, FreeType/Fontconfig/DejaVu fonts, Vulkan/Mesa OpenGL/EGL/VKD3D,
     * PulseAudio/ALSA audio, GnuTLS/Kerberos/CA-certs for HTTPS installers, libunwind, libusb, and GLib.
     */
    val REQUIRED_WINE_X11_PACKAGES: List<String> = listOf(
        // X11 / XCB / Windowing (winex11.so + Mesa XCB bridge)
        "libx11-6",
        "libx11-data",
        "libx11-xcb1",
        "libxext6",
        "libxcb1",
        "libxcb-shm0",
        "libxcb-glx0",
        "libxcb-dri2-0",
        "libxcb-dri3-0",
        "libxcb-present0",
        "libxcb-sync1",
        "libxcb-xfixes0",
        "libxcb-randr0",
        "libxcb-render0",
        "libxau6",
        "libxdmcp6",
        "libxrender1",
        "libxrandr2",
        "libxfixes3",
        "libxcursor1",
        "libxi6",
        "libxinerama1",
        "libxcomposite1",
        "libxdamage1",
        "libxxf86vm1",
        "libxshmfence1",
        "libxkbcommon0",
        "libxkbregistry0",
        // Fonts & GDI Text Rendering (win32u.so / gdi32 / Arial-Times-Courier replacements)
        "libfreetype6",
        "libfontconfig1",
        "fontconfig-config",
        "fonts-dejavu-core",
        "fonts-liberation",
        "libexpat1",
        "libpng16-16",
        "libbrotli1",
        // Vulkan / Mesa OpenGL / EGL / DRM / VKD3D (winevulkan / DXVK / D3D / OpenGL)
        "libvulkan1",
        "libgl1",
        "libglx0",
        "libglvnd0",
        "libglx-mesa0",
        "libegl1",
        "libegl-mesa0",
        "libgbm1",
        "libglapi-mesa",
        "libdrm2",
        "libvkd3d1",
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
        "libpcre2-8-0",
        // GCC / C++ runtime required by Mesa GLX/EGL, Vulkan, and x86_64 native Wine modules
        "libstdc++6",
        "libgcc-s1"
    )

    private val V4_EXTRA_WINE_PACKAGES: List<String> = listOf(
        "libx11-data",
        "libx11-xcb1",
        "libxcb-shm0",
        "libxcb-glx0",
        "libxcb-dri2-0",
        "libxcb-dri3-0",
        "libxcb-present0",
        "libxcb-sync1",
        "libxcb-xfixes0",
        "libxcb-randr0",
        "libxcb-render0",
        "libstdc++6",
        "libgcc-s1",
        "fonts-liberation"
    )

    /**
     * Extended multimedia codecs, Mesa GLX/EGL/GBM 3D drivers, OpenAL/MP3 audio,
     * WIC imaging codecs, and WineHQ VKD3D DX12 libraries from Debian 12 Bookworm amd64.
     */
    val REQUIRED_WINE_CODECS_AND_DRIVERS_PACKAGES: List<String> = listOf(
        // GStreamer 1.0 multimedia / DirectShow / Media Foundation (winegstreamer.so)
        "libgstreamer1.0-0",
        "libgstreamer-plugins-base1.0-0",
        "gstreamer1.0-plugins-base",
        "gstreamer1.0-plugins-good",
        "liborc-0.4-0",
        // Audio & Codec Drivers (OpenAL, MP3, ALSA plugins)
        "libopenal1",
        "libmpg123-0",
        "libmp3lame0",
        "libasound2-plugins",
        // Mesa 3D / GLX / EGL / GBM / XDamage Graphics Drivers
        "libglx-mesa0",
        "libegl-mesa0",
        "libgbm1",
        "libglapi-mesa",
        "libxdamage1",
        // WineHQ VKD3D DirectX 12->Vulkan native libraries
        "libvkd3d1",
        "libvkd3d-shader1",
        // Imaging & WindowCodecs (GDI+, WIC)
        "libjpeg62-turbo",
        "libtiff6",
        "libwebp7",
        "liblcms2-2",
        "libopenjp2-7"
    )

    val REQUIRED_VKD3D_PACKAGES: List<String> = listOf(
        "libvkd3d1",
        "libvkd3d-shader1",
        "libvulkan1"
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
        // Require the expanded v4 library pack (XCB bridge, C++ runtime, fonts, vulkan, pulse/alsa, gnutls)
        val hasV4Core = hasSysrootLib(sysrootDir, "libX11-xcb.so.1") &&
            hasSysrootLib(sysrootDir, "libstdc++.so.6")
        if (!hasV4Core) return false
        return File(sysrootDir, FULL_LIBS_STAMP).exists() ||
            (hasSysrootLib(sysrootDir, "libvulkan.so.1") &&
                hasSysrootLib(sysrootDir, "libgnutls.so.30") &&
                hasSysrootLib(sysrootDir, "libasound.so.2") &&
                hasSysrootFont(sysrootDir))
    }

    fun areWineCodecsAndDriversInstalled(sysrootDir: File): Boolean {
        if (!sysrootDir.isDirectory) return false
        return File(sysrootDir, CODECS_DRIVERS_STAMP).exists() ||
            (hasSysrootLib(sysrootDir, "libgstreamer-1.0.so.0") &&
                hasSysrootLib(sysrootDir, "libopenal.so.1") &&
                hasSysrootLib(sysrootDir, "libGLX_mesa.so.0"))
    }

    fun areVkd3dLibsInstalled(sysrootDir: File): Boolean {
        if (!sysrootDir.isDirectory) return false
        val vkd3dDir = File(sysrootDir, "vkd3d")
        return File(sysrootDir, VKD3D_LIBS_STAMP).exists() ||
            hasSysrootLib(sysrootDir, "libvkd3d.so.1") ||
            (vkd3dDir.isDirectory && (vkd3dDir.listFiles()?.isNotEmpty() == true))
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
                title = "Kron4ek Wine 9.21 WoW64 ELF + glibc Sysroot Loader",
                detail = if (hasWineElf && hasLoader) {
                    "Installed (${wineRootfs?.name ?: "wine"}/bin/wine64 + /lib64/ld-linux-x86-64.so.2)"
                } else if (!hasWineElf) {
                    "Missing Wine 9.21 WoW64 runtime — tap Install / Restore Pack (~55 MB)"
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
     * In-place length-preserving patch for Kron4ek `bin/wineserver` AND `ntdll.so` (`x86_64-unix/ntdll.so`
     * + `i386-unix/ntdll.so`):
     * Upstream QEMU user-mode (`libqemu-x86_64.so`) applies `-L <sysroot>` `path()` to `lstat`/`openat`,
     * but calls host `chdir(p)` without `path()`, causing `chdir("/tmp/.wine-<uid>/server-...")` to fail
     * with `ENOENT` on unrooted Android where `/` has no `/tmp`.
     *
     * In Wine 9.21, BOTH `server/request.c` (`wineserver`) and `dlls/ntdll/unix/server.c` (`ntdll.so`
     * `setup_config_dir` -> `server_connect`) call `chdir(config_dir)` immediately before `chdir(server_dir)`.
     * Replacing `"/tmp/.wine-"` (11 bytes) with `"tmp//.wine-"` (11 bytes) in both `wineserver` and `ntdll.so`
     * is exact byte-for-byte length-preserving and resolves `WINEPREFIX/tmp/.wine-<uid>/server-...`
     * (symlinked to `$SYSROOT/tmp`) directly in both the server and client without calling `start_server()`!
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

    /**
     * Applies [ensureWineServerRelativeTmpPath] (`"/tmp/.wine-"` -> `"tmp//.wine-"`) to `bin/wineserver`
     * (and `bin/wineserver.elf`) AS WELL AS `x86_64-unix/ntdll.so` and `i386-unix/ntdll.so` inside [wineRootfs].
     *
     * Without patching `ntdll.so`, `server_connect()` in `dlls/ntdll/unix/server.c` calls
     * `chdir("/tmp/.wine-<uid>/server-<dev>-<ino>")` which fails with `ENOENT` under `libqemu-x86_64.so`,
     * triggering `start_server()` -> `posix_spawn("bin/wineserver")` -> `_exit(127)`!
     */
    fun ensureWineRootfsRelativeTmpPaths(wineRootfs: File): Boolean {
        if (!wineRootfs.isDirectory) return false
        val targets = listOf(
            File(wineRootfs, "bin/wineserver.elf"),
            File(wineRootfs, "bin/wineserver"),
            File(wineRootfs, "lib/wine/x86_64-unix/ntdll.so"),
            File(wineRootfs, "lib64/wine/x86_64-unix/ntdll.so"),
            File(wineRootfs, "lib/wine/i386-unix/ntdll.so"),
            File(wineRootfs, "lib32/wine/i386-unix/ntdll.so")
        )
        val visitedCanonical = mutableSetOf<String>()
        var anyOk = false
        for (target in targets) {
            if (!target.exists() || !target.isFile || !QemuVirtualizationEngine.isValidElfBinary(target)) continue
            val canon = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
            if (!visitedCanonical.add(canon)) continue
            if (ensureWineServerRelativeTmpPath(target)) {
                anyOk = true
            }
            if (target.name == "ntdll.so" && target.parentFile?.name == "x86_64-unix") {
                ensureNtdllSegvTrapPatch(target)
            }
        }
        val win32uTargets = listOf(
            File(wineRootfs, "lib/wine/x86_64-unix/win32u.so"),
            File(wineRootfs, "lib64/wine/x86_64-unix/win32u.so")
        )
        for (win32u in win32uTargets) {
            if (!win32u.exists() || !win32u.isFile || !QemuVirtualizationEngine.isValidElfBinary(win32u)) continue
            val canon = runCatching { win32u.canonicalPath }.getOrDefault(win32u.absolutePath)
            if (!visitedCanonical.add(canon)) continue
            if (ensureWin32uFontconfigNullGuardPatch(win32u)) {
                anyOk = true
            }
        }
        return anyOk
    }

    /**
     * Exact length-preserving binary fix for upstream Wine 9.21's `x86_64-unix/win32u.so`
     * `fontconfig_enum_family_fallbacks`:
     *
     * When `dlopen("libfontconfig.so.1", RTLD_NOW)` fails in `freetype_init`, Wine leaves
     * `fontconfig_enabled = 0` (`[0x373eb8] = 0`) and `pFcPatternCreate = NULL` (`[0x373f58] = 0`).
     * While `freetype_load_fonts` checks `if (!fontconfig_enabled) return;`, upstream Wine 9.21's
     * `fontconfig_enum_family_fallbacks` (`0x98e90`) omitted the `if (!fontconfig_enabled) return FALSE;`
     * guard and calls `create_family_pattern.part.0` (`0x98db0`), which calls `[pFcPatternCreate]` (`NULL`),
     * triggering a silent `SIGSEGV` at `RIP = 0x0` inside `handle_syscall_fault`. That aborts `init_user()`
     * before `winstation_init` creates `WinSta0\Default`, causing `Cannot get server thread queue`,
     * `failed to create desktop window`, and `wineserver` crashing on `set_queue_fd`.
     *
     * This patch deduplicates the identical 12-byte epilogue at `0x98e7c` (`jmp 0x98e5d`, freeing an
     * 18-byte cave at `0x98e7e..0x98e90` right before `fontconfig_enum_family_fallbacks`) and adds
     * `if (!fontconfig_enabled) return FALSE;` (`cmp dword [fontconfig_enabled], 0; je ret_false`)
     * at the entry of `fontconfig_enum_family_fallbacks`.
     */
    fun ensureWin32uFontconfigNullGuardPatch(win32uFile: File): Boolean {
        if (!win32uFile.isFile || !win32uFile.canRead()) return false
        return runCatching {
            val bytes = win32uFile.readBytes()
            if (isWin32uFontconfigNullGuardPatchedBytes(bytes)) {
                win32uFile.setExecutable(true, false)
                return@runCatching true
            }
            val epilogueSeq = byteArrayOf(
                0x48, 0x83.toByte(), 0xc4.toByte(), 0x10,
                0x4c, 0x89.toByte(), 0xe0.toByte(),
                0x5b, 0x5d, 0x41, 0x5c, 0xc3.toByte()
            )
            val secondEpilogueAndNop = epilogueSeq + byteArrayOf(
                0x0f, 0x1f, 0x84.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00
            )
            val funcPrologueAndTest = byteArrayOf(
                0x41, 0x54, 0x41, 0x89.toByte(), 0xf4.toByte(),
                0x53, 0x48, 0x89.toByte(), 0xd3.toByte(),
                0x48, 0x83.toByte(), 0xec.toByte(), 0x18,
                0x40, 0xf6.toByte(), 0xc7.toByte(), 0x01,
                0x75, 0x55
            )
            val retFalseSeq = byteArrayOf(
                0x48, 0x83.toByte(), 0xc4.toByte(), 0x18,
                0x31, 0xc0.toByte(), 0x5b, 0x41, 0x5c, 0xc3.toByte()
            )
            val needle = secondEpilogueAndNop + funcPrologueAndTest
            val idx = indexOfSubarray(bytes, needle)
            if (idx < 0x1f || idx + 0x80 > bytes.size) return@runCatching false
            // Verify first epilogue at idx - 0x1f (0x98e5d when idx == 0x98e7c) and ret_false at idx + 0x6d (0x98ee9)
            if (!matchesAt(bytes, idx - 0x1f, epilogueSeq)) return@runCatching false
            if (!matchesAt(bytes, idx + 0x6d, retFalseSeq)) return@runCatching false

            // 1. At idx (0x98e7c): jmp idx - 0x1f (eb df)
            bytes[idx] = 0xeb.toByte()
            bytes[idx + 1] = 0xdf.toByte()

            // 2. 18-byte cave at idx + 2 (0x98e7e..0x98e90):
            // cmp dword ptr [rip + 0x2db033], 0 ; je ret_false (+0x62) ; test dil, 1 ; jne +0x6b ; jmp +0x14 ; nop
            val caveBytes = byteArrayOf(
                0x83.toByte(), 0x3d, 0x33, 0xb0.toByte(), 0x2d, 0x00, 0x00,
                0x74, 0x62,
                0x40, 0xf6.toByte(), 0xc7.toByte(), 0x01,
                0x75, 0x6b,
                0xeb.toByte(), 0x14,
                0x90.toByte()
            )
            caveBytes.copyInto(bytes, idx + 2)

            // 3. At idx + 0x21 (0x98e9d..0x98ea3): jmp cave (eb df) + 4-byte NOP (0f 1f 40 00)
            val redirectBytes = byteArrayOf(
                0xeb.toByte(), 0xdf.toByte(), 0x0f, 0x1f, 0x40, 0x00
            )
            redirectBytes.copyInto(bytes, idx + 0x21)

            val tmpOut = File(win32uFile.parentFile, "${win32uFile.name}.fcguard.tmp")
            tmpOut.writeBytes(bytes)
            tmpOut.setReadable(true, false)
            tmpOut.setExecutable(true, false)
            if (!tmpOut.renameTo(win32uFile)) {
                win32uFile.writeBytes(bytes)
                tmpOut.delete()
            }
            win32uFile.setExecutable(true, false)
            true
        }.getOrDefault(false)
    }

    fun isWin32uFontconfigNullGuardPatched(win32uFile: File): Boolean {
        if (!win32uFile.isFile || !win32uFile.canRead()) return false
        return runCatching { isWin32uFontconfigNullGuardPatchedBytes(win32uFile.readBytes()) }.getOrDefault(false)
    }

    private fun isWin32uFontconfigNullGuardPatchedBytes(bytes: ByteArray): Boolean {
        val patchedMarker = byteArrayOf(
            0xeb.toByte(), 0xdf.toByte(),
            0x83.toByte(), 0x3d, 0x33, 0xb0.toByte(), 0x2d, 0x00, 0x00,
            0x74, 0x62,
            0x40, 0xf6.toByte(), 0xc7.toByte(), 0x01,
            0x75, 0x6b,
            0xeb.toByte(), 0x14,
            0x90.toByte()
        )
        return indexOfSubarray(bytes, patchedMarker) >= 0
    }

    /**
     * Repairs `GLIBC_2.36` symbol version requirements in Debian 12 Bookworm shared libraries
     * (`libexpat.so.1*` and `libstdc++.so.6*`) unpacked into an Ubuntu 22.04 (`GLIBC_2.35`) base sysroot:
     *
     * - `libexpat.so.1` (required by `libfontconfig.so.1`) imports `arc4random_buf@GLIBC_2.36` (`vna_hash = 0x069691b6`).
     *   On Ubuntu 22.04's `libc.so.6` (`GLIBC_2.35`), `dlopen("libfontconfig.so.1", RTLD_NOW)` fails because
     *   `GLIBC_2.36` and `arc4random_buf` are missing. Rewriting `arc4random_buf\0` -> `getentropy\0\0\0\0\0`
     *   (same `(void *buf, size_t len)` ABI for `<= 256` bytes), `GLIBC_2.36\0` -> `GLIBC_2.25\0`, and updating
     *   `vna_hash` `0x069691b6` -> `0x06969185` (`elfSysvHash("GLIBC_2.25")`) allows `libexpat.so.1` and
     *   `libfontconfig.so.1` to load and initialize cleanly on both glibc 2.35 and glibc 2.36.
     * - `libstdc++.so.6` imports `arc4random@GLIBC_2.36`. Rewriting `arc4random\0` -> `random\0\0\0\0\0` and
     *   pointing its `GLIBC_2.36` `Elf64_Vernaux` entry at the existing `GLIBC_2.2.5` (`vna_hash = 0x09691a75`)
     *   version entry in the same binary allows `libstdc++.so.6` to load cleanly on glibc 2.35.
     */
    fun repairGlibc236SymbolsInSysroot(sysrootDir: File): Int {
        if (!sysrootDir.isDirectory) return 0
        val candidateDirs = listOf(
            File(sysrootDir, "usr/lib/x86_64-linux-gnu"),
            File(sysrootDir, "lib/x86_64-linux-gnu"),
            File(sysrootDir, "usr/lib"),
            File(sysrootDir, "lib")
        )
        val visitedCanonical = mutableSetOf<String>()
        var patchedCount = 0
        for (dir in candidateDirs) {
            if (!dir.isDirectory) continue
            val files = dir.listFiles() ?: continue
            for (f in files) {
                if (!f.isFile || Files.isSymbolicLink(f.toPath())) continue
                if (!f.name.startsWith("libexpat.so.1") && !f.name.startsWith("libstdc++.so.6")) continue
                val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                if (!visitedCanonical.add(canon)) continue
                if (patchSingleElfGlibc236Compat(f)) {
                    patchedCount++
                }
            }
        }
        return patchedCount
    }

    fun patchSingleElfGlibc236Compat(elfFile: File): Boolean {
        if (!elfFile.isFile || !elfFile.canRead()) return false
        return runCatching {
            val bytes = elfFile.readBytes()
            val glibc236Str = "GLIBC_2.36\u0000".toByteArray(Charsets.US_ASCII)
            val glibc225Str = "GLIBC_2.25\u0000".toByteArray(Charsets.US_ASCII)
            val arc4BufStr = "arc4random_buf\u0000".toByteArray(Charsets.US_ASCII)
            val getentropyStr = "getentropy\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
            val arc4Str = "\u0000arc4random\u0000".toByteArray(Charsets.US_ASCII)
            val randomStr = "\u0000random\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
            // Elf64_Vernaux prefix: vna_hash (4B LE) + vna_flags (2B LE = 0x0000)
            val vernaux236Prefix = byteArrayOf(0xb6.toByte(), 0x91.toByte(), 0x96.toByte(), 0x06, 0x00, 0x00)
            val vernaux225Prefix = byteArrayOf(0x85.toByte(), 0x91.toByte(), 0x96.toByte(), 0x06, 0x00, 0x00)
            val vernaux22_5Prefix = byteArrayOf(0x75, 0x1a, 0x69, 0x09, 0x00, 0x00)

            var modified = false

            // 1. Replace arc4random_buf -> getentropy (same 15 bytes incl. NUL)
            var idx = indexOfSubarray(bytes, arc4BufStr)
            val hadArc4Buf = idx >= 0
            while (idx >= 0) {
                getentropyStr.copyInto(bytes, idx)
                modified = true
                idx = indexOfSubarray(bytes, arc4BufStr, idx + arc4BufStr.size)
            }

            // 2. Replace standalone arc4random -> random (same 12 bytes incl. leading & trailing NUL)
            var aIdx = indexOfSubarray(bytes, arc4Str)
            val hadArc4Single = aIdx >= 0
            while (aIdx >= 0) {
                randomStr.copyInto(bytes, aIdx)
                modified = true
                aIdx = indexOfSubarray(bytes, arc4Str, aIdx + arc4Str.size)
            }

            // 3. Update Elf64_Vernaux for GLIBC_2.36
            val v236Idx = indexOfSubarray(bytes, vernaux236Prefix)
            if (v236Idx >= 0 && v236Idx + 16 <= bytes.size) {
                val v22_5Idx = indexOfSubarray(bytes, vernaux22_5Prefix)
                if (hadArc4Single && !hadArc4Buf && v22_5Idx >= 0 && v22_5Idx + 16 <= bytes.size) {
                    // Point the Vernaux entry directly at the existing GLIBC_2.2.5 string & hash
                    vernaux22_5Prefix.copyInto(bytes, v236Idx)
                    val glibc22_5NameOff = readIntLe(bytes, v22_5Idx + 8)
                    writeIntLe(bytes, v236Idx + 8, glibc22_5NameOff)
                    modified = true
                } else {
                    // Convert GLIBC_2.36 -> GLIBC_2.25 (for getentropy@GLIBC_2.25)
                    vernaux225Prefix.copyInto(bytes, v236Idx)
                    modified = true
                }
            }

            // 4. Replace GLIBC_2.36\0 -> GLIBC_2.25\0 in .dynstr
            var gIdx = indexOfSubarray(bytes, glibc236Str)
            while (gIdx >= 0) {
                glibc225Str.copyInto(bytes, gIdx)
                modified = true
                gIdx = indexOfSubarray(bytes, glibc236Str, gIdx + glibc236Str.size)
            }

            if (modified) {
                val tmpOut = File(elfFile.parentFile, "${elfFile.name}.glibc235.tmp")
                tmpOut.writeBytes(bytes)
                tmpOut.setReadable(true, false)
                tmpOut.setExecutable(true, false)
                if (!tmpOut.renameTo(elfFile)) {
                    elfFile.writeBytes(bytes)
                    tmpOut.delete()
                }
                elfFile.setExecutable(true, false)
            }
            modified
        }.getOrDefault(false)
    }

    fun isNtdllRelativeTmpPatched(ntdllFile: File): Boolean {
        if (!ntdllFile.isFile || !ntdllFile.canRead()) return false
        return runCatching {
            val bytes = ntdllFile.readBytes()
            val marker = "tmp//.wine-".toByteArray(Charsets.US_ASCII)
            indexOfSubarray(bytes, marker) >= 0
        }.getOrDefault(false)
    }

    /**
     * Exact length-preserving binary fix for QEMU linux-user (`libqemu-x86_64.so` v11.1.4) `sigcontext.trapno == -1`
     * in Wine 9.21's `x86_64-unix/ntdll.so` `segv_handler`:
     *
     * Upstream QEMU `linux-user/i386/signal.c` clears `CPUState::exception_index` to `-1` before building
     * the x86_64 `ucontext_t` frame on host `SIGSEGV`, causing Wine's `segv_handler`:
     *   `switch (TRAP_sig(ucontext))` -> `cmp r8, 0x13; ja default`
     * to log `err:seh:segv_handler Got unexpected trap -1` and throw `EXCEPTION_ILLEGAL_INSTRUCTION`
     * instead of entering `case TRAP_x86_PAGEFLT (14)` (`virtual_handle_fault`). That aborts Windows
     * `PAGE_GUARD` stack-growth / virtual memory faults inside `win32u` `NtUserCreateWindowStation()`,
     * causing `create_desktop() = INVALID_HANDLE`, `Cannot get server thread queue`, and `wineserver`
     * crashing on `set_queue_fd(NULL->fd)`.
     *
     * This patch redirects `ja` into the adjacent 9-byte alignment NOP cave right before `default:`,
     * checks `inc r8; jz case_TRAP_x86_PAGEFLT` (exact 9 bytes: `49 ff c0 0f 84 <rel32>`), and also
     * maps `table[0]` (unused on `SIGSEGV`) to `table[14]` so both `trap == -1` and `trap == 0` invoke
     * `virtual_handle_fault()` cleanly while preserving every other trap vector and every byte offset.
     *
     * In addition, under QEMU user-mode (`libqemu-x86_64.so`), guest `ucontext uc_mcontext.gregs[REG_ERR]`
     * is left as 0 on host SIGSEGV, making `(REG_ERR >> 1) & 0x09` evaluate to 0 (`EXCEPTION_READ_FAULT`).
     * `virtual_handle_fault()` normally tests `if (rec->ExceptionInformation[0] & EXCEPTION_WRITE_FAULT)`
     * (`41 83 e7 01 0f 84 <disp32>`, 10 bytes at two sites) before checking `vprot & VPROT_WRITEWATCH` and
     * `get_unix_prot(vprot) & PROT_WRITE`. Because `REG_ERR == 0`, Wine falsely treats write-watch and
     * on-demand writable page faults as illegal reads, returning `0xc0000005` (`STATUS_ACCESS_VIOLATION`)
     * during `comctl32.dll!DllMain` control registrations. NOPping both 10-byte checks allows
     * `virtual_handle_fault` to unprotect write-watched and writable pages cleanly while preserving genuine
     * unmapped/read-only access violations.
     */
    private val ntdllWriteFaultCheckPat1 = byteArrayOf(
        0x41, 0x83.toByte(), 0xe7.toByte(), 0x01,
        0x0f, 0x84.toByte(), 0xe8.toByte(), 0x01, 0x00, 0x00
    )
    private val ntdllWriteFaultCheckPat2 = byteArrayOf(
        0x41, 0x83.toByte(), 0xe7.toByte(), 0x01,
        0x0f, 0x84.toByte(), 0xa3.toByte(), 0x00, 0x00, 0x00
    )

    fun ensureNtdllSegvTrapPatch(ntdllFile: File): Boolean {
        if (!ntdllFile.isFile || !ntdllFile.canRead()) return false
        return runCatching {
            val bytes = ntdllFile.readBytes()
            var modified = false

            // 1. Trap vector & ja redirect patch for QEMU trap -1 and 0
            if (!isNtdllSegvTrapPatchedBytes(bytes)) {
                val segments = parseElf64LoadSegments(bytes)
                if (segments != null) {
                    val sitePrefix = byteArrayOf(
                        0x4c, 0x8b.toByte(), 0x85.toByte(), 0xc8.toByte(), 0x00, 0x00, 0x00, // mov r8, [rbp+0xc8] (REG_TRAPNO)
                        0x49, 0x83.toByte(), 0xf8.toByte(), 0x13,                           // cmp r8, 0x13
                        0x77, 0x19,                                                         // ja +0x19 (default:)
                        0x48, 0x8d.toByte(), 0x15                                           // lea rdx, [rip+disp32]
                    )
                    val dispatchTail = byteArrayOf(
                        0x4a, 0x63, 0x04, 0x82.toByte(),                                    // movsxd rax, [rdx+r8*4]
                        0x48, 0x01, 0xd0.toByte(),                                          // add rax, rdx
                        0xff.toByte(), 0xe0.toByte(),                                       // jmp rax
                        0x66, 0x0f, 0x1f, 0x84.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00      // 9-byte NOP cave
                    )
                    val pageFltPrologue = byteArrayOf(
                        0x48, 0x8b.toByte(), 0x85.toByte(), 0xc0.toByte(), 0x00, 0x00, 0x00 // mov rax, [rbp+0xc0] (REG_ERR)
                    )

                    var searchFrom = 0
                    while (true) {
                        val idx = indexOfSubarray(bytes, sitePrefix, searchFrom)
                        if (idx < 0 || idx + 38 > bytes.size) break
                        searchFrom = idx + 1

                        if (!matchesAt(bytes, idx + 20, dispatchTail)) continue
                        val siteVaddr = fileOffsetToElf64Vaddr(segments, idx.toLong()) ?: continue
                        val leaNextVaddr = siteVaddr + 20L
                        val disp32 = readIntLe(bytes, idx + 16)
                        val tableVaddr = leaNextVaddr + disp32.toLong()
                        val tableFileOff = vaddrToElf64FileOffset(segments, tableVaddr)?.toInt() ?: continue
                        if (tableFileOff < 0 || tableFileOff + 20 * 4 > bytes.size) continue

                        val entry14 = readIntLe(bytes, tableFileOff + 14 * 4)
                        val case14Vaddr = tableVaddr + entry14.toLong()
                        val case14FileOff = vaddrToElf64FileOffset(segments, case14Vaddr)?.toInt() ?: continue
                        if (case14FileOff < 0 || case14FileOff + pageFltPrologue.size > bytes.size) continue
                        if (!matchesAt(bytes, case14FileOff, pageFltPrologue)) continue

                        val caveNextVaddr = siteVaddr + 38L
                        val relDiff = case14Vaddr - caveNextVaddr
                        if (relDiff < Int.MIN_VALUE.toLong() || relDiff > Int.MAX_VALUE.toLong()) continue

                        // 1. Redirect `ja +0x19` -> `ja +0x10` into the 9-byte NOP cave at idx + 29
                        bytes[idx + 12] = 0x10
                        // 2. In the 9-byte cave: `inc r8` (49 ff c0) + `jz case14` (0f 84 rel32)
                        bytes[idx + 29] = 0x49
                        bytes[idx + 30] = 0xff.toByte()
                        bytes[idx + 31] = 0xc0.toByte()
                        bytes[idx + 32] = 0x0f
                        bytes[idx + 33] = 0x84.toByte()
                        writeIntLe(bytes, idx + 34, relDiff.toInt())

                        // 3. Also route jump-table entry 0 (default on SIGSEGV) to case 14 (TRAP_x86_PAGEFLT)
                        val entry0 = readIntLe(bytes, tableFileOff)
                        val entry1 = readIntLe(bytes, tableFileOff + 4)
                        if (entry0 == entry1) {
                            writeIntLe(bytes, tableFileOff, entry14)
                        }
                        modified = true
                        break
                    }
                }
            }

            // 2. virtual_handle_fault write-fault check NOP patch for QEMU REG_ERR=0
            val p1Idx = indexOfSubarray(bytes, ntdllWriteFaultCheckPat1, 0)
            if (p1Idx >= 0) {
                for (i in 0 until 10) bytes[p1Idx + i] = 0x90.toByte()
                modified = true
            }
            val p2Idx = indexOfSubarray(bytes, ntdllWriteFaultCheckPat2, 0)
            if (p2Idx >= 0) {
                for (i in 0 until 10) bytes[p2Idx + i] = 0x90.toByte()
                modified = true
            }
            if (p1Idx < 0 && p2Idx < 0) {
                val genericPrefix = byteArrayOf(0x41, 0x83.toByte(), 0xe7.toByte(), 0x01, 0x0f, 0x84.toByte())
                var search = 0
                while (true) {
                    val gIdx = indexOfSubarray(bytes, genericPrefix, search)
                    if (gIdx < 0 || gIdx + 10 > bytes.size) break
                    search = gIdx + 10
                    for (i in 0 until 10) bytes[gIdx + i] = 0x90.toByte()
                    modified = true
                }
            }

            if (modified) {
                val tmpOut = File(ntdllFile.parentFile, "${ntdllFile.name}.trap.tmp")
                tmpOut.writeBytes(bytes)
                tmpOut.setReadable(true, false)
                tmpOut.setExecutable(true, false)
                if (!tmpOut.renameTo(ntdllFile)) {
                    ntdllFile.writeBytes(bytes)
                    tmpOut.delete()
                }
                ntdllFile.setExecutable(true, false)
                return@runCatching true
            }
            ntdllFile.setExecutable(true, false)
            return@runCatching true
        }.getOrDefault(false)
    }

    fun isNtdllSegvTrapPatched(ntdllFile: File): Boolean {
        if (!ntdllFile.isFile || !ntdllFile.canRead()) return false
        return runCatching {
            val bytes = ntdllFile.readBytes()
            isNtdllSegvTrapPatchedBytes(bytes) && isNtdllVirtualFaultPatchedBytes(bytes)
        }.getOrDefault(false)
    }

    private fun isNtdllVirtualFaultPatchedBytes(bytes: ByteArray): Boolean {
        return indexOfSubarray(bytes, ntdllWriteFaultCheckPat1, 0) < 0 &&
            indexOfSubarray(bytes, ntdllWriteFaultCheckPat2, 0) < 0
    }

    private fun isNtdllSegvTrapPatchedBytes(bytes: ByteArray): Boolean {
        val patchedPrefix = byteArrayOf(
            0x4c, 0x8b.toByte(), 0x85.toByte(), 0xc8.toByte(), 0x00, 0x00, 0x00,
            0x49, 0x83.toByte(), 0xf8.toByte(), 0x13,
            0x77, 0x10,
            0x48, 0x8d.toByte(), 0x15
        )
        val cavePrefix = byteArrayOf(0x49, 0xff.toByte(), 0xc0.toByte(), 0x0f, 0x84.toByte())
        var searchFrom = 0
        while (true) {
            val idx = indexOfSubarray(bytes, patchedPrefix, searchFrom)
            if (idx < 0 || idx + 38 > bytes.size) return false
            if (matchesAt(bytes, idx + 29, cavePrefix)) return true
            searchFrom = idx + 1
        }
    }

    private data class Elf64LoadSegment(val pOffset: Long, val pVaddr: Long, val pFilesz: Long)

    private fun parseElf64LoadSegments(bytes: ByteArray): List<Elf64LoadSegment>? {
        if (bytes.size < 64) return null
        if (bytes[0] != 0x7f.toByte() || bytes[1] != 'E'.code.toByte() ||
            bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null
        if (bytes[4] != 2.toByte() || bytes[5] != 1.toByte()) return null // ELF64, little-endian
        val machine = readUShortLe(bytes, 18)
        if (machine != 62) return null // EM_X86_64
        val phOff = readLongLe(bytes, 32)
        val phEntSize = readUShortLe(bytes, 54)
        val phNum = readUShortLe(bytes, 56)
        if (phOff <= 0L || phEntSize < 56 || phNum <= 0 || phOff + phEntSize.toLong() * phNum > bytes.size) {
            return null
        }
        val out = mutableListOf<Elf64LoadSegment>()
        for (i in 0 until phNum) {
            val off = (phOff + i.toLong() * phEntSize).toInt()
            val pType = readIntLe(bytes, off)
            if (pType == 1) { // PT_LOAD
                val pOffset = readLongLe(bytes, off + 8)
                val pVaddr = readLongLe(bytes, off + 16)
                val pFilesz = readLongLe(bytes, off + 32)
                if (pFilesz > 0L) {
                    out.add(Elf64LoadSegment(pOffset, pVaddr, pFilesz))
                }
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun fileOffsetToElf64Vaddr(segments: List<Elf64LoadSegment>, fileOff: Long): Long? {
        for (seg in segments) {
            if (fileOff >= seg.pOffset && fileOff < seg.pOffset + seg.pFilesz) {
                return seg.pVaddr + (fileOff - seg.pOffset)
            }
        }
        return null
    }

    private fun vaddrToElf64FileOffset(segments: List<Elf64LoadSegment>, vaddr: Long): Long? {
        for (seg in segments) {
            if (vaddr >= seg.pVaddr && vaddr < seg.pVaddr + seg.pFilesz) {
                return seg.pOffset + (vaddr - seg.pVaddr)
            }
        }
        return null
    }

    private fun matchesAt(haystack: ByteArray, offset: Int, needle: ByteArray): Boolean {
        if (offset < 0 || offset + needle.size > haystack.size) return false
        for (i in needle.indices) {
            if (haystack[offset + i] != needle[i]) return false
        }
        return true
    }

    private fun readUShortLe(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readIntLe(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun writeIntLe(b: ByteArray, off: Int, value: Int) {
        b[off] = (value and 0xFF).toByte()
        b[off + 1] = ((value ushr 8) and 0xFF).toByte()
        b[off + 2] = ((value ushr 16) and 0xFF).toByte()
        b[off + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun readLongLe(b: ByteArray, off: Int): Long {
        var r = 0L
        for (i in 0 until 8) {
            r = r or ((b[off + i].toLong() and 0xFFL) shl (i * 8))
        }
        return r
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
        val usrBin = File(sysrootDir, "usr/bin")
        val topBin = File(sysrootDir, "bin")
        if (usrBin.isDirectory && !topBin.exists()) {
            runCatching {
                if (Files.isSymbolicLink(topBin.toPath())) Files.deleteIfExists(topBin.toPath())
                Os.symlink("usr/bin", topBin.absolutePath)
            }.onFailure {
                runCatching { Files.createSymbolicLink(topBin.toPath(), java.nio.file.Paths.get("usr/bin")) }
            }
        }

        // Repair any missing SONAME symlinks (e.g. libX11.so.6 -> libX11.so.6.4.0, libfreetype.so.6 -> libfreetype.so.6.18.3)
        repairVersionedSonameSymlinks(sysrootDir)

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

        // Never keep a $SYSROOT/data mirror symlink inside sysrootDir: when $SYSROOT/data does not exist,
        // QEMU's path("/data/user/0/...") falls straight through to the real host /data/user/0/... directory
        // so lstat(), stat(), openat(), and chdir() all see the exact same real directory and st_dev/st_ino!
        val staleSysrootData = File(sysrootDir, "data")
        if (staleSysrootData.exists() || Files.isSymbolicLink(staleSysrootData.toPath())) {
            runCatching { staleSysrootData.deleteRecursively() }
        }

        val serverDir: File? = winePrefixDir?.let { prefix ->
            prefix.mkdirs()
            // Critical for libqemu-x86_64.so: both wineserver and ntdll.so chdir into WINEPREFIX before
            // accessing "tmp//.wine-<uid>/server-<dev>-<ino>".
            // Symlinking WINEPREFIX/tmp -> $SYSROOT/tmp makes both resolve to the exact same Unix socket!
            val prefixTmp = File(prefix, "tmp")
            runCatching {
                val targetPath = sysTmp.absolutePath
                val alreadyPointsToSysTmp = Files.isSymbolicLink(prefixTmp.toPath()) &&
                    runCatching { Files.readSymbolicLink(prefixTmp.toPath()).toString() == targetPath }.getOrDefault(false)
                if (!alreadyPointsToSysTmp) {
                    if (Files.isSymbolicLink(prefixTmp.toPath())) {
                        Files.deleteIfExists(prefixTmp.toPath())
                    } else if (prefixTmp.exists()) {
                        prefixTmp.deleteRecursively()
                    }
                    try {
                        Os.symlink(targetPath, prefixTmp.absolutePath)
                    } catch (_: Throwable) {
                        Files.createSymbolicLink(prefixTmp.toPath(), java.nio.file.Paths.get(targetPath))
                    }
                }
            }
            val sysRootDotWine = File(sysrootDir, "root/.wine")
            runCatching {
                sysRootDotWine.parentFile?.mkdirs()
                val alreadyLinked = Files.isSymbolicLink(sysRootDotWine.toPath()) &&
                    runCatching { Files.readSymbolicLink(sysRootDotWine.toPath()).toString() == prefix.absolutePath }.getOrDefault(false)
                if (!alreadyLinked) {
                    if (Files.isSymbolicLink(sysRootDotWine.toPath())) {
                        Files.deleteIfExists(sysRootDotWine.toPath())
                    } else if (sysRootDotWine.exists()) {
                        sysRootDotWine.deleteRecursively()
                    }
                    try {
                        Os.symlink(prefix.absolutePath, sysRootDotWine.absolutePath)
                    } catch (_: Throwable) {
                        Files.createSymbolicLink(sysRootDotWine.toPath(), java.nio.file.Paths.get(prefix.absolutePath))
                    }
                }
            }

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

        // Ensure $SYSROOT/etc/resolv.conf and $SYSROOT/etc/hosts exist so Wine winsock getaddrinfo() resolves cleanly
        val resolvConf = File(sysrootDir, "etc/resolv.conf")
        if (!resolvConf.exists() || resolvConf.length() == 0L) {
            runCatching {
                resolvConf.parentFile?.mkdirs()
                resolvConf.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
            }
        }
        val hostsFile = File(sysrootDir, "etc/hosts")
        runCatching {
            val hostName = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("localhost")
                .trim()
                .ifBlank { "localhost" }
            val needsHosts = !hostsFile.exists() || hostsFile.length() == 0L ||
                !runCatching { hostsFile.readText().contains(hostName) }.getOrDefault(false)
            if (needsHosts) {
                hostsFile.parentFile?.mkdirs()
                val hostTokens = listOf("localhost", hostName).distinct().joinToString(" ")
                hostsFile.writeText("127.0.0.1 $hostTokens\n::1 $hostTokens\n")
            }
        }

        // Ensure $SYSROOT/etc/fonts/fonts.conf exists with both sysroot and absolute paths so Fontconfig discovers DejaVu TTF fonts cleanly
        val fontsConf = File(sysrootDir, "etc/fonts/fonts.conf")
        val absFontsDir = File(sysrootDir, "usr/share/fonts").absolutePath
        val absCacheDir = File(sysTmp, "fontconfig-cache").absolutePath
        val needsFontsConfRefresh = !fontsConf.exists() || fontsConf.length() == 0L ||
            !runCatching { fontsConf.readText().contains(absCacheDir) }.getOrDefault(false)
        if (needsFontsConfRefresh) {
            runCatching {
                fontsConf.parentFile?.mkdirs()
                fontsConf.writeText(
                    """
                    <?xml version="1.0"?>
                    <!DOCTYPE fontconfig SYSTEM "urn:fontconfig:fonts.dtd">
                    <fontconfig>
                        <dir>/usr/share/fonts</dir>
                        <dir>$absFontsDir</dir>
                        <dir>/usr/local/share/fonts</dir>
                        <cachedir>$absCacheDir</cachedir>
                    </fontconfig>
                    """.trimIndent() + "\n"
                )
            }
        }
        return serverDir
    }

    /**
     * Mirrors a real Android host path inside [sysrootDir] as a symlink when needed for non-existing host paths.
     */
    fun mirrorHostDirectoryInSysroot(sysrootDir: File, hostTarget: File) {
        val abs = hostTarget.absolutePath.trimStart('/')
        if (abs.isBlank() || abs.startsWith("data/")) return
        val mirrored = File(sysrootDir, abs)
        // Guard against creating a link inside itself if hostTarget is a parent of sysrootDir
        if (sysrootDir.absolutePath.startsWith(hostTarget.absolutePath + "/")) return
        runCatching {
            mirrored.parentFile?.mkdirs()
            val alreadyLinked = Files.isSymbolicLink(mirrored.toPath()) &&
                runCatching { Files.readSymbolicLink(mirrored.toPath()).toString() == hostTarget.absolutePath }.getOrDefault(false)
            if (!alreadyLinked && !mirrored.exists()) {
                if (Files.isSymbolicLink(mirrored.toPath())) {
                    Files.deleteIfExists(mirrored.toPath())
                }
                try {
                    Os.symlink(hostTarget.absolutePath, mirrored.absolutePath)
                } catch (_: Throwable) {
                    Files.createSymbolicLink(mirrored.toPath(), java.nio.file.Paths.get(hostTarget.absolutePath))
                }
            }
        }
    }

    /**
     * Populates `prefixDir/drive_c/windows/system32` (and `syswow64` + `fonts`) from Kron4ek Wine 9.21's
     * `lib/wine/x86_64-windows` and `lib/wine/i386-windows` directories, and seeds `system.reg` / `userdef.reg`
     * if missing.
     *
     * Why this is critical on Android:
     * Wine's `NtCreateUserProcess` -> `get_pe_file_info` opens `\??\C:\windows\system32\wineboot.exe`,
     * `explorer.exe`, `services.exe`, `rpcss.exe`, `start.exe`, and `cmd.exe` directly from the prefix's
     * `drive_c/windows/system32` directory BEFORE `wineboot --init` has had a chance to copy fake DLLs.
     * By symlinking (with copy fallback for core `.exe` binaries) all bundled Wine PE files into `system32`
     * and `syswow64` upfront, `load_main_exe` and `NtCreateUserProcess` find every built-in `.exe` and `.dll`
     * immediately on first boot!
     */
    fun populatePrefixSystem32FromWineRootfs(wineRootfs: File, prefixDir: File): Int {
        if (!wineRootfs.isDirectory) return 0
        // Always ensure relative tmp//.wine- patch is applied to both wineserver and ntdll.so
        ensureWineRootfsRelativeTmpPaths(wineRootfs)

        val driveC = File(prefixDir, "drive_c").apply { mkdirs() }
        val winDir = File(driveC, "windows").apply { mkdirs() }
        val sys32Dir = File(winDir, "system32").apply { mkdirs() }
        val syswow64Dir = File(winDir, "syswow64").apply { mkdirs() }
        val fontsDir = File(winDir, "Fonts").apply { mkdirs() }

        // Write "disable" to .update-timestamp (supported directly by Wine's update_timestamp() in wineboot.c:134)
        // so wineboot.exe --init never blocks for 90s running rundll32.exe setupapi,InstallHinfSection on wine.inf!
        val updateTimestampFile = File(prefixDir, ".update-timestamp")
        if (!updateTimestampFile.exists() || !runCatching { updateTimestampFile.readText().startsWith("disable") }.getOrDefault(false)) {
            runCatching { updateTimestampFile.writeText("disable\n") }
        }

        val stampFile = File(prefixDir, ".snapvm_pe_links_v5_ok")
        val explorerInSys32 = File(sys32Dir, "explorer.exe")
        val winebootInSys32 = File(sys32Dir, "wineboot.exe")
        val ntdllInSys32 = File(sys32Dir, "ntdll.dll")
        val vulkanInSys32 = File(sys32Dir, "vulkan-1.dll")
        val wineVulkanInSys32 = File(sys32Dir, "winevulkan.dll")
        val wineX11InSys32 = File(sys32Dir, "winex11.drv")

        val x64WinSrc = listOf(
            File(wineRootfs, "lib/wine/x86_64-windows"),
            File(wineRootfs, "lib64/wine/x86_64-windows")
        ).firstOrNull { it.isDirectory }
        val i386WinSrc = listOf(
            File(wineRootfs, "lib/wine/i386-windows"),
            File(wineRootfs, "lib64/wine/i386-windows"),
            File(wineRootfs, "lib/i386-windows")
        ).firstOrNull { it.isDirectory } ?: x64WinSrc

        // Fast-path ONLY if stamp exists AND all critical EXEs and DLLs are present, real regular files (> 0 bytes, not symlinks)
        val allCriticalOk = stampFile.exists() &&
            explorerInSys32.isFile && explorerInSys32.length() > 0L && !Files.isSymbolicLink(explorerInSys32.toPath()) &&
            winebootInSys32.isFile && winebootInSys32.length() > 0L && !Files.isSymbolicLink(winebootInSys32.toPath()) &&
            ntdllInSys32.isFile && ntdllInSys32.length() > 0L && !Files.isSymbolicLink(ntdllInSys32.toPath()) &&
            vulkanInSys32.isFile && vulkanInSys32.length() > 0L && !Files.isSymbolicLink(vulkanInSys32.toPath()) &&
            wineVulkanInSys32.isFile && wineVulkanInSys32.length() > 0L && !Files.isSymbolicLink(wineVulkanInSys32.toPath()) &&
            wineX11InSys32.isFile && wineX11InSys32.length() > 0L && !Files.isSymbolicLink(wineX11InSys32.toPath()) &&
            File(sys32Dir, "services.exe").isFile &&
            File(sys32Dir, "d3d11.dll").isFile &&
            File(sys32Dir, "dxgi.dll").isFile

        if (allCriticalOk) {
            return 0
        }

        // Critical system & graphics DLLs that MUST be copied as real regular files (not symlinks)
        // so QEMU user-mode (which can struggle with cross-directory symlink traversal) reads them natively!
        val criticalDllsToCopyBytes = setOf(
            "vulkan-1.dll", "winevulkan.dll", "opengl32.dll", "glu32.dll",
            "d3d11.dll", "d3d10core.dll", "d3d10.dll", "d3d10_1.dll", "d3d9.dll", "d3d8.dll", "dxgi.dll", "ddraw.dll", "dsound.dll",
            "ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll", "gdi32.dll", "win32u.dll", "advapi32.dll", "shell32.dll",
            "shlwapi.dll", "ole32.dll", "oleaut32.dll", "rpcrt4.dll", "ws2_32.dll", "wsock32.dll", "comctl32.dll", "comdlg32.dll",
            "msvcrt.dll", "ucrtbase.dll", "vcruntime140.dll", "vcruntime140_1.dll", "msvcp140.dll", "imm32.dll", "version.dll",
            "uxtheme.dll", "setupapi.dll", "xinput1_3.dll", "xinput1_4.dll", "xinput9_1_0.dll", "winex11.drv", "msacm32.dll",
            "winmm.dll", "winspool.drv", "mpr.dll", "crypt32.dll", "bcrypt.dll", "secur32.dll", "netapi32.dll", "dnsapi.dll", "iphlpapi.dll"
        )

        var linkedOrCopied = 0
        fun populateDir(srcDir: File, dstDir: File, is64Bit: Boolean) {
            val files = srcDir.listFiles() ?: return
            for (src in files) {
                if (!src.isFile) continue
                val dst = File(dstDir, src.name)

                // Purge broken symlinks, zero-length files, or old symlinks
                val isSymlink = Files.isSymbolicLink(dst.toPath())
                val isZeroLength = dst.exists() && dst.length() == 0L
                if (isSymlink || isZeroLength) {
                    runCatching {
                        if (Files.isSymbolicLink(dst.toPath())) Files.deleteIfExists(dst.toPath())
                        else dst.delete()
                    }
                }

                // If already a valid regular file with matching length (not a placeholder or truncated copy), skip
                if (dst.isFile && dst.length() == src.length() && !Files.isSymbolicLink(dst.toPath())) {
                    continue
                }

                runCatching {
                    if (Files.isSymbolicLink(dst.toPath())) {
                        Files.deleteIfExists(dst.toPath())
                    }
                    // ALWAYS copy as a real regular file so QEMU user-mode and Wine PE loaders never hit symlink errors!
                    src.copyTo(dst, overwrite = true)
                    linkedOrCopied++
                }
            }

            // CRITICAL: Ensure vulkan-1.dll exists!
            // Wine provides winevulkan.dll in x86_64-windows / i386-windows, but Windows apps and DXVK
            // explicitly link to and dynamically load vulkan-1.dll!
            val dstWineVulkan = File(dstDir, "winevulkan.dll")
            val dstVulkan1 = File(dstDir, "vulkan-1.dll")
            if (dstWineVulkan.exists() && (!dstVulkan1.exists() || dstVulkan1.length() == 0L || Files.isSymbolicLink(dstVulkan1.toPath()))) {
                runCatching {
                    if (Files.isSymbolicLink(dstVulkan1.toPath())) Files.deleteIfExists(dstVulkan1.toPath())
                    dstWineVulkan.copyTo(dstVulkan1, overwrite = true)
                    linkedOrCopied++
                }
            }
        }

        if (x64WinSrc != null) {
            populateDir(x64WinSrc, sys32Dir, is64Bit = true)
            // Also place core tools in C:\windows root directory
            for (topExe in listOf("explorer.exe", "regedit.exe", "notepad.exe", "hh.exe", "winhlp32.exe", "wineboot.exe", "cmd.exe", "taskmgr.exe")) {
                val src = File(x64WinSrc, topExe)
                val dst = File(winDir, topExe)
                if (src.isFile && (!dst.exists() || dst.length() == 0L || Files.isSymbolicLink(dst.toPath()))) {
                    runCatching {
                        if (Files.isSymbolicLink(dst.toPath())) Files.deleteIfExists(dst.toPath())
                        src.copyTo(dst, overwrite = true)
                    }
                }
            }
            // Also ensure vulkan-1.dll and winevulkan.dll exist in C:\windows
            val sys32Vulkan = File(sys32Dir, "vulkan-1.dll")
            val winVulkan = File(winDir, "vulkan-1.dll")
            if (sys32Vulkan.exists() && (!winVulkan.exists() || winVulkan.length() == 0L || Files.isSymbolicLink(winVulkan.toPath()))) {
                runCatching {
                    if (Files.isSymbolicLink(winVulkan.toPath())) Files.deleteIfExists(winVulkan.toPath())
                    sys32Vulkan.copyTo(winVulkan, overwrite = true)
                }
            }
            // Also ensure winex11.drv exists in C:\windows as well as system32
            val sys32X11 = File(sys32Dir, "winex11.drv")
            val winX11 = File(winDir, "winex11.drv")
            if (sys32X11.exists() && (!winX11.exists() || winX11.length() == 0L || Files.isSymbolicLink(winX11.toPath()))) {
                runCatching {
                    if (Files.isSymbolicLink(winX11.toPath())) Files.deleteIfExists(winX11.toPath())
                    sys32X11.copyTo(winX11, overwrite = true)
                }
            }
        }
        if (i386WinSrc != null) {
            populateDir(i386WinSrc, syswow64Dir, is64Bit = false)
        }

        // Apply any installed DXVK DirectX 8/9/10/11->Vulkan DLLs into this Wine prefix automatically
        val dxvkBaseDir = prefixDir.parentFile?.let { File(it, "winlator_sysroot_amd64/dxvk") }
        if (dxvkBaseDir != null && dxvkBaseDir.isDirectory) {
            val dxvkX64 = File(dxvkBaseDir, "x64")
            if (dxvkX64.isDirectory) {
                dxvkX64.listFiles()?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }?.forEach { dll ->
                    runCatching { dll.copyTo(File(sys32Dir, dll.name), overwrite = true) }
                }
            }
            val dxvkX32 = File(dxvkBaseDir, "x32")
            if (dxvkX32.isDirectory) {
                dxvkX32.listFiles()?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }?.forEach { dll ->
                    runCatching { dll.copyTo(File(syswow64Dir, dll.name), overwrite = true) }
                }
            }
        }

        // Link Wine's share/wine/fonts into C:\windows\Fonts so GDI/win32u always has fallback fonts
        val wineShareFonts = File(wineRootfs, "share/wine/fonts")
        if (wineShareFonts.isDirectory) {
            wineShareFonts.listFiles()?.forEach { fontFile ->
                if (fontFile.isFile) {
                    val dst = File(fontsDir, fontFile.name)
                    if (!dst.exists()) {
                        runCatching { Os.symlink(fontFile.absolutePath, dst.absolutePath) }
                    }
                }
            }
        }

        // Seed baseline system.reg & userdef.reg if missing so Wine registry queries work immediately
        val systemReg = File(prefixDir, "system.reg")
        if (!systemReg.exists() || systemReg.length() == 0L) {
            val epochSec = System.currentTimeMillis() / 1000L
            runCatching {
                systemReg.writeText(
                    buildString {
                        appendLine("WINE REGISTRY Version 2")
                        appendLine(";; SnapVM Studio Pre-Seeded Wine 9.21 WoW64 System Registry")
                        appendLine()
                        appendLine("#arch=win64")
                        appendLine()
                        appendLine("[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion] $epochSec")
                        appendLine("\"CurrentBuild\"=\"19045\"")
                        appendLine("\"CurrentBuildNumber\"=\"19045\"")
                        appendLine("\"CurrentMajorVersionNumber\"=dword:0000000a")
                        appendLine("\"CurrentMinorVersionNumber\"=dword:00000000")
                        appendLine("\"CurrentVersion\"=\"6.3\"")
                        appendLine("\"ProductName\"=\"Windows 10 Pro\"")
                        appendLine("\"SystemRoot\"=\"C:\\\\windows\"")
                        appendLine()
                        appendLine("[System\\\\CurrentControlSet\\\\Control\\\\Session Manager\\\\Environment] $epochSec")
                        appendLine("\"ComSpec\"=\"C:\\\\windows\\\\system32\\\\cmd.exe\"")
                        appendLine("\"NUMBER_OF_PROCESSORS\"=\"8\"")
                        appendLine("\"OS\"=\"Windows_NT\"")
                        appendLine("\"PATH\"=str(2):\"C:\\\\windows\\\\system32;C:\\\\windows;C:\\\\windows\\\\system32\\\\wbem\"")
                        appendLine("\"PATHEXT\"=\".COM;.EXE;.BAT;.CMD;.VBS;.VBE;.JS;.JSE;.WSF;.WSH\"")
                        appendLine("\"PROCESSOR_ARCHITECTURE\"=\"AMD64\"")
                        appendLine("\"SystemDrive\"=\"C:\"")
                        appendLine("\"SystemRoot\"=\"C:\\\\windows\"")
                        appendLine("\"TEMP\"=\"C:\\\\users\\\\root\\\\Temp\"")
                        appendLine("\"TMP\"=\"C:\\\\users\\\\root\\\\Temp\"")
                        appendLine("\"windir\"=\"C:\\\\windows\"")
                        appendLine()
                    }
                )
            }
        }
        val userDefReg = File(prefixDir, "userdef.reg")
        if (!userDefReg.exists() || userDefReg.length() == 0L) {
            runCatching {
                userDefReg.writeText("WINE REGISTRY Version 2\n#arch=win64\n\n")
            }
        }
        File(driveC, "users/root/Temp").mkdirs()

        if (explorerInSys32.exists() && winebootInSys32.exists() && vulkanInSys32.exists()) {
            runCatching { stampFile.writeText("ok:$linkedOrCopied") }
        }
        return linkedOrCopied
    }

    /**
     * Self-healing SONAME symlink pass: for every real versioned shared library inside the sysroot
     * (e.g., `libX11.so.6.4.0`, `libfreetype.so.6.18.3`, `libxcb.so.1.1.0`, `libz.so.1.2.11`),
     * guarantees the matching `libFoo.so.<major>` SONAME symlink exists so `ld-linux-x86-64.so.2`
     * and Wine's `dlopen()` always resolve them — even if an older extraction omitted symlinks.
     */
    fun repairVersionedSonameSymlinks(sysrootDir: File): Int {
        if (!sysrootDir.isDirectory) return 0
        val versionedRegex = Regex("^(.+\\.so\\.\\d+)\\.\\d+.*$")
        val candidateDirs = listOf(
            File(sysrootDir, "usr/lib/x86_64-linux-gnu"),
            File(sysrootDir, "lib/x86_64-linux-gnu"),
            File(sysrootDir, "usr/lib"),
            File(sysrootDir, "lib")
        )
        val visitedCanonical = mutableSetOf<String>()
        var repaired = 0
        for (dir in candidateDirs) {
            if (!dir.isDirectory) continue
            val canon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visitedCanonical.add(canon)) continue
            val files = dir.listFiles() ?: continue
            // Pick the largest regular file per SONAME (avoids symlinks or empty stubs)
            val bestTargetBySoname = linkedMapOf<String, File>()
            for (f in files) {
                if (!f.isFile || Files.isSymbolicLink(f.toPath()) || f.length() < 1024L) continue
                val match = versionedRegex.matchEntire(f.name) ?: continue
                val soname = match.groupValues[1]
                val prev = bestTargetBySoname[soname]
                if (prev == null || f.length() > prev.length()) {
                    bestTargetBySoname[soname] = f
                }
            }
            for ((soname, targetFile) in bestTargetBySoname) {
                val linkFile = File(dir, soname)
                val alreadyValid = linkFile.exists() && linkFile.length() > 1024L
                if (!alreadyValid) {
                    runCatching {
                        if (Files.isSymbolicLink(linkFile.toPath()) || linkFile.exists()) {
                            Files.deleteIfExists(linkFile.toPath())
                        }
                        val created = runCatching {
                            Os.symlink(targetFile.name, linkFile.absolutePath)
                            true
                        }.getOrDefault(false)
                        if (!created) {
                            runCatching {
                                Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Paths.get(targetFile.name))
                            }.onFailure {
                                targetFile.copyTo(linkFile, overwrite = true)
                            }
                        }
                        repaired++
                    }
                }
            }
        }
        repairGlibc236SymbolsInSysroot(sysrootDir)
        return repaired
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
        // First repair any versioned SONAME symlinks from an earlier extraction (<5ms)
        repairVersionedSonameSymlinks(sysrootDir)
        if (areWineX11LibsInstalled(sysrootDir)) {
            return Result.success(0)
        }
        return runCatching {
            sysrootDir.mkdirs()
            val isDeltaUpgradeFromV3 = File(sysrootDir, PREV_FULL_LIBS_STAMP).exists() &&
                hasSysrootLib(sysrootDir, "libX11.so.6") &&
                hasSysrootLib(sysrootDir, "libxcb.so.1") &&
                hasSysrootLib(sysrootDir, "libfreetype.so.6") &&
                hasSysrootLib(sysrootDir, "libvulkan.so.1")
            val targetPackages = if (isDeltaUpgradeFromV3) V4_EXTRA_WINE_PACKAGES else REQUIRED_WINE_X11_PACKAGES
            onProgress(
                if (isDeltaUpgradeFromV3) {
                    "Winlator Setup (3/3): Installing ${targetPackages.size} missing XCB/C++/font libraries..."
                } else {
                    "Winlator Setup (3/3): Fetching official Debian amd64 library index..."
                }
            )
            val neededSet = targetPackages.toSet()
            val pkgToFilename = resolveDebianPackageFilenames(neededSet)
            if (pkgToFilename.isEmpty()) {
                throw IllegalStateException("Could not resolve Debian Bookworm amd64 library URLs")
            }

            val ordered = targetPackages.mapNotNull { pkg ->
                pkgToFilename[pkg]?.let { pkg to it }
            }
            var unpackedCount = 0
            var failedPackages = 0
            var firstFailureMsg: String? = null
            val tmpDir = File(sysrootDir, ".deb_cache").apply { mkdirs() }
            try {
                ordered.forEachIndexed { idx, (pkgName, relFilename) ->
                    onProgress("Winlator Setup (3/3): Installing $pkgName (${idx + 1}/${ordered.size})...")
                    val url = DEBIAN_MIRROR_BASE + relFilename.trimStart('/')
                    val debFile = File(tmpDir, "$pkgName.deb")
                    runCatching {
                        downloadFile(url, debFile)
                        val extracted = unpackDebDataToDirectory(debFile, sysrootDir)
                        if (extracted > 0) {
                            unpackedCount += extracted
                        } else {
                            failedPackages++
                            if (firstFailureMsg == null) {
                                firstFailureMsg = "$pkgName extracted 0 files (${debFile.length()} B)"
                            }
                        }
                    }.onFailure { err ->
                        failedPackages++
                        if (firstFailureMsg == null) {
                            firstFailureMsg = "$pkgName: ${err.message ?: err.javaClass.simpleName}"
                        }
                    }
                    runCatching { debFile.delete() }
                }
            } finally {
                runCatching { tmpDir.deleteRecursively() }
            }

            val repairedLinks = repairVersionedSonameSymlinks(sysrootDir)
            ensureQuickSysrootLoaderAndTmp(sysrootDir)
            val hasX11 = hasSysrootLib(sysrootDir, "libX11.so.6")
            val hasXcb = hasSysrootLib(sysrootDir, "libxcb.so.1")
            val hasFreetype = hasSysrootLib(sysrootDir, "libfreetype.so.6")
            if (!hasX11 || !hasXcb || !hasFreetype) {
                val missing = buildList {
                    if (!hasX11) add("libX11.so.6")
                    if (!hasXcb) add("libxcb.so.1")
                    if (!hasFreetype) add("libfreetype.so.6")
                }.joinToString(", ")
                val failNote = firstFailureMsg?.let { " | firstError=$it" }.orEmpty()
                throw IllegalStateException(
                    "Library extraction finished (files=$unpackedCount, links=$repairedLinks, failed=$failedPackages) but missing: $missing$failNote"
                )
            }
            runCatching { File(sysrootDir, FULL_LIBS_STAMP).writeText("ok:$unpackedCount:$repairedLinks") }
            unpackedCount
        }
    }

    /**
     * Downloads and unpacks live Debian 12 Bookworm amd64 GStreamer 1.0 multimedia codecs,
     * Mesa GLX/EGL/GBM 3D drivers, OpenAL/MP3 audio plugins, WIC imaging libraries, and
     * WineHQ VKD3D DirectX 12 libraries directly into [sysrootDir].
     */
    fun ensureWineCodecsAndDriversProvisioned(
        sysrootDir: File,
        onProgress: (String) -> Unit = {}
    ): Result<Int> {
        repairVersionedSonameSymlinks(sysrootDir)
        return runCatching {
            sysrootDir.mkdirs()
            onProgress("Fetching official Debian 12 Bookworm amd64 codecs & drivers index...")
            val wanted = REQUIRED_WINE_CODECS_AND_DRIVERS_PACKAGES.toSet()
            val pkgToFilename = resolveDebianPackageFilenames(wanted)
            if (pkgToFilename.isEmpty()) {
                throw IllegalStateException("Could not resolve Debian Bookworm amd64 codecs & driver package URLs")
            }
            val ordered = REQUIRED_WINE_CODECS_AND_DRIVERS_PACKAGES.mapNotNull { pkg ->
                pkgToFilename[pkg]?.let { pkg to it }
            }
            var unpackedCount = 0
            var firstFailureMsg: String? = null
            val tmpDir = File(sysrootDir, ".deb_codecs_cache").apply { mkdirs() }
            try {
                ordered.forEachIndexed { idx, (pkgName, relFilename) ->
                    onProgress("Installing $pkgName (${idx + 1}/${ordered.size})...")
                    val url = DEBIAN_MIRROR_BASE + relFilename.trimStart('/')
                    val debFile = File(tmpDir, "$pkgName.deb")
                    runCatching {
                        downloadFile(url, debFile)
                        unpackedCount += unpackDebDataToDirectory(debFile, sysrootDir)
                    }.onFailure { err ->
                        if (firstFailureMsg == null) {
                            firstFailureMsg = "$pkgName: ${err.message ?: err.javaClass.simpleName}"
                        }
                    }
                    runCatching { debFile.delete() }
                }
            } finally {
                runCatching { tmpDir.deleteRecursively() }
            }
            val repairedLinks = repairVersionedSonameSymlinks(sysrootDir)
            ensureQuickSysrootLoaderAndTmp(sysrootDir)
            if (unpackedCount <= 0) {
                throw IllegalStateException("No codec/driver files unpacked (${firstFailureMsg ?: "network error"})")
            }
            runCatching { File(sysrootDir, CODECS_DRIVERS_STAMP).writeText("ok:$unpackedCount:$repairedLinks") }
            unpackedCount
        }
    }

    /**
     * Provisions live Debian 12 Bookworm amd64 WineHQ VKD3D DirectX 12->Vulkan libraries
     * (`libvkd3d1`, `libvkd3d-shader1`, `libvulkan1`) into [sysrootDir] and mirrors them into
     * `$SYSROOT/vkd3d` for Wine `d3d12.dll` / `vkd3d` acceleration.
     */
    fun ensureVkd3dDriversProvisioned(
        sysrootDir: File,
        onProgress: (String) -> Unit = {}
    ): Result<Int> {
        return runCatching {
            sysrootDir.mkdirs()
            onProgress("Fetching live Debian amd64 VKD3D DirectX 12 drivers...")
            val wanted = REQUIRED_VKD3D_PACKAGES.toSet()
            val pkgToFilename = resolveDebianPackageFilenames(wanted)
            if (pkgToFilename.isEmpty()) {
                throw IllegalStateException("Could not resolve Debian Bookworm amd64 VKD3D package URLs")
            }
            val ordered = REQUIRED_VKD3D_PACKAGES.mapNotNull { pkg ->
                pkgToFilename[pkg]?.let { pkg to it }
            }
            var unpackedCount = 0
            val tmpDir = File(sysrootDir, ".deb_vkd3d_cache").apply { mkdirs() }
            try {
                ordered.forEachIndexed { idx, (pkgName, relFilename) ->
                    onProgress("Installing $pkgName (${idx + 1}/${ordered.size})...")
                    val url = DEBIAN_MIRROR_BASE + relFilename.trimStart('/')
                    val debFile = File(tmpDir, "$pkgName.deb")
                    runCatching {
                        downloadFile(url, debFile)
                        unpackedCount += unpackDebDataToDirectory(debFile, sysrootDir)
                    }
                    runCatching { debFile.delete() }
                }
            } finally {
                runCatching { tmpDir.deleteRecursively() }
            }
            val repairedLinks = repairVersionedSonameSymlinks(sysrootDir)
            val vkd3dDir = File(sysrootDir, "vkd3d").apply { mkdirs() }
            val gnuLibDir = File(sysrootDir, "usr/lib/x86_64-linux-gnu")
            if (gnuLibDir.isDirectory) {
                gnuLibDir.listFiles()?.filter { it.name.startsWith("libvkd3d") && it.isFile }?.forEach { lib ->
                    runCatching { lib.copyTo(File(vkd3dDir, lib.name), overwrite = true) }
                }
            }
            runCatching { File(sysrootDir, VKD3D_LIBS_STAMP).writeText("ok:$unpackedCount:$repairedLinks") }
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
                    while (true) {
                        val l = reader.readLine() ?: break
                        val activePkg = currentPkg
                        when {
                            l.isEmpty() -> currentPkg = null
                            l.startsWith("Package: ") -> {
                                val pkg = l.substring(9).trim()
                                currentPkg = if (pkg in wantedPackages) pkg else null
                            }
                            activePkg != null && l.startsWith("Filename: ") -> {
                                val fn = l.substring(10).trim()
                                if (fn.isNotEmpty()) {
                                    result[activePkg] = fn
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

                if (rawName.startsWith("data.tar")) {
                    val bounded = BoundedInputStream(input, memberSize)
                    val tarStream: InputStream = when {
                        rawName.contains("xz") -> XZInputStream(bounded)
                        rawName.contains("gz") -> GZIPInputStream(bounded)
                        rawName.contains("zst") || rawName.contains("zstd") -> {
                            try {
                                com.github.luben.zstd.ZstdInputStream(bounded)
                            } catch (_: Throwable) {
                                bounded
                            }
                        }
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

    val BIONIC_ARM64_SYSROOT_PACKAGES = listOf(
        "libx11", "libxext", "libxrender", "libxrandr", "libxcursor",
        "libxi", "libxfixes", "libxcb", "libxau", "libxdmcp",
        "freetype", "fontconfig", "libpng", "libexpat", "zlib", "libbz2", "brotli",
        "libuuid", "libandroid-support", "libiconv", "harfbuzz", "glib", "pcre2", "libffi"
    )

    fun ensureBionicArm64SysrootProvisioned(
        filesDir: File,
        onProgress: (String) -> Unit = {}
    ): Result<Int> = runCatching {
        // Delete leftover glibc sysroot directory so Box64 never falls back to glibc
        runCatching { File(filesDir, "winlator_sysroot_amd64").deleteRecursively() }
        runCatching {
            val wineRootBase = File(filesDir, "wine_rootfs")
            wineRootBase.walkTopDown().filter { it.isDirectory && it.name == "x86_64-linux-gnu" }.forEach { it.deleteRecursively() }
        }

        val sysrootDir = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        onProgress("Fetching Termux aarch64 packages index...")
        val pkgToFilename = resolveTermuxPackageFilenames(BIONIC_ARM64_SYSROOT_PACKAGES.toSet(), onProgress)
        val tmpDir = File(filesDir, "bionic_arm64_sysroot/.deb_cache").apply { mkdirs() }
        var unpackedCount = 0
        try {
            BIONIC_ARM64_SYSROOT_PACKAGES.forEachIndexed { idx, pkgName ->
                val relFilename = pkgToFilename[pkgName]
                if (relFilename == null) {
                    onProgress("Skipping $pkgName (not found in index)")
                    return@forEachIndexed
                }
                val stepNum = idx + 1
                val totalCount = BIONIC_ARM64_SYSROOT_PACKAGES.size
                onProgress("Downloading $pkgName ($stepNum/$totalCount)...")
                val url = "https://packages.termux.dev/apt/termux-main/" + relFilename.trimStart('/')
                val debFile = File(tmpDir, "$pkgName.deb")
                try {
                    val client = OkHttpClient.Builder()
                        .connectTimeout(15, TimeUnit.SECONDS)
                        .readTimeout(30, TimeUnit.SECONDS)
                        .followRedirects(true)
                        .build()
                    val req = Request.Builder().url(url).header("User-Agent", "SnapVM-Studio/1.0").build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $pkgName")
                        val body = resp.body ?: throw IOException("Empty body for $pkgName")
                        FileOutputStream(debFile).use { fos ->
                            body.byteStream().copyTo(fos, bufferSize = 32 * 1024)
                        }
                    }

                    onProgress("Extracting $pkgName ($stepNum/$totalCount)...")
                    val stageDir = File(tmpDir, "stage_$pkgName").apply { mkdirs() }
                    unpackDebDataToDirectory(debFile, stageDir)
                    val usrLib = File(stageDir, "usr/lib")
                    if (usrLib.isDirectory) {
                        usrLib.walkTopDown().filter { it.isFile && (it.name.contains(".so") || it.name.contains(".a")) }.forEach { soFile ->
                            val dest = File(sysrootDir, soFile.name)
                            soFile.copyTo(dest, overwrite = true)
                            if (soFile.name.endsWith(".so")) dest.setExecutable(true, false)
                            unpackedCount++
                        }
                    }
                    stageDir.deleteRecursively()
                } catch (e: Exception) {
                    onProgress("Error installing $pkgName: ${e.message}")
                    throw e
                } finally {
                    runCatching { debFile.delete() }
                }
            }
        } finally {
            runCatching { tmpDir.deleteRecursively() }
        }

        // Generate minimal fonts.conf pointing to /system/fonts
        runCatching {
            val fontsConf = File(filesDir, "bionic_arm64_sysroot/etc/fonts/fonts.conf")
            fontsConf.parentFile?.mkdirs()
            fontsConf.writeText("""<?xml version="1.0"?>
<!DOCTYPE fontconfig SYSTEM "fonts.dtd">
<fontconfig>
    <dir>/system/fonts</dir>
    <cachedir>/tmp/fontconfig_cache</cachedir>
</fontconfig>
""")
        }

        // Create standard versioned soname symlinks where Termux provides unversioned .so files
        val symlinks = mapOf(
            "libpng16.so.16" to "libpng16.so",
            "libfontconfig.so.1" to "libfontconfig.so",
            "libfreetype.so.6" to "libfreetype.so",
            "libX11.so.6" to "libX11.so",
            "libXext.so.6" to "libXext.so",
            "libXrender.so.1" to "libXrender.so",
            "libXrandr.so.2" to "libXrandr.so",
            "libXcursor.so.1" to "libXcursor.so",
            "libXi.so.6" to "libXi.so",
            "libXfixes.so.3" to "libXfixes.so",
            "libuuid.so.1" to "libuuid.so",
            "libz.so.1" to "libz.so",
            "libbz2.so.1.0" to "libbz2.so",
            "libexpat.so.1" to "libexpat.so",
            "libbrotlidec.so.1" to "libbrotlidec.so",
            "libbrotlicommon.so.1" to "libbrotlicommon.so",
            "libglib-2.0.so.0" to "libglib-2.0.so",
            "libiconv.so.2" to "libiconv.so",
            "libharfbuzz.so.0" to "libharfbuzz.so",
            "libffi.so.8" to "libffi.so"
        )
        symlinks.forEach { (sym, target) ->
            val targetFile = File(sysrootDir, target)
            val symFile = File(sysrootDir, sym)
            if (targetFile.exists() && !symFile.exists()) {
                runCatching {
                    java.nio.file.Files.createSymbolicLink(symFile.toPath(), java.nio.file.Paths.get(target))
                }
            }
        }

        if (unpackedCount <= 0) {
            throw IllegalStateException("No Bionic ARM64 sysroot libraries extracted")
        }
        unpackedCount
    }

    private fun resolveTermuxPackageFilenames(wantedPackages: Set<String>, onProgress: (String) -> Unit): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        val suffixes = listOf("Packages", "Packages.gz", "Packages.xz", "Packages.zst")
        var found = false
        for (suffix in suffixes) {
            val url = "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/$suffix"
            onProgress("Querying $suffix...")
            val req = Request.Builder().url(url).header("User-Agent", "SnapVM-Studio/1.0").build()
            try {
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.byteStream()
                        if (body != null) {
                            val buffered = body.buffered(64 * 1024)
                            val decoded: InputStream = when {
                                suffix.endsWith(".gz") -> GZIPInputStream(buffered)
                                suffix.endsWith(".xz") -> XZInputStream(buffered)
                                suffix.endsWith(".zst") -> {
                                    try {
                                        com.github.luben.zstd.ZstdInputStream(buffered)
                                    } catch (_: Throwable) {
                                        buffered
                                    }
                                }
                                else -> buffered
                            }
                            BufferedReader(InputStreamReader(decoded, Charsets.UTF_8), 64 * 1024).use { reader ->
                                var currentPkg: String? = null
                                while (true) {
                                    val l = reader.readLine() ?: break
                                    val activePkg = currentPkg
                                    when {
                                        l.isEmpty() -> currentPkg = null
                                        l.startsWith("Package: ") -> {
                                            val pkg = l.substring(9).trim()
                                            currentPkg = if (pkg in wantedPackages) pkg else null
                                        }
                                        activePkg != null && l.startsWith("Filename: ") -> {
                                            val fn = l.substring(10).trim()
                                            if (fn.isNotEmpty()) {
                                                result[activePkg] = fn
                                            }
                                        }
                                    }
                                }
                            }
                            if (result.isNotEmpty()) {
                                found = true
                                break
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (!found || result.isEmpty()) {
            throw IOException("Failed to resolve Termux packages index from packages.termux.dev")
        }
        return result
    }
}
