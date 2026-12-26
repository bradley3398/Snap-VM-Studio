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
    internal val QUARANTINED_SYSROOT_SHADOW_SOS = setOf("libc++.so", "liblzma.so")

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
        SnapNetworkDnsResolver.newClientBuilder()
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
        val nativeDirPath = context.applicationInfo?.nativeLibraryDir.orEmpty()
        val nativeDir = if (nativeDirPath.isNotBlank()) File(nativeDirPath) else null

        // ── 1. QEMU VM Runtime & Firmware ───────────────────────────────────────────────────────
        val aarch64So = nativeDir?.let { File(it, "libqemu-system-aarch64.so") }
        val hasAarch64So = (aarch64So != null && aarch64So.exists() && aarch64So.length() > 100_000L) || preFlight.aarch64BinaryExists
        val x8664So = nativeDir?.let { File(it, "libqemu-system-x86_64.so") }
        val hasX8664So = (x8664So != null && x8664So.exists() && x8664So.length() > 100_000L) || preFlight.x8664BinaryExists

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
                    val mb = String.format(java.util.Locale.US, "%.1f MB", (aarch64So?.length() ?: 0L) / (1024.0 * 1024.0))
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
                    val mb = String.format(java.util.Locale.US, "%.1f MB", (x8664So?.length() ?: 0L) / (1024.0 * 1024.0))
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

        // ── 2. Wine Runtime, Box64 Dynarec & Android Bionic ARM64 Sysroot ───────────────────────
        val wineRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context)
        val hasWineElf = wineRootfs != null && Box64WineRootfsHelper.hasRealWineElfBinaries(wineRootfs)
        val box64File = File(File(filesDir, "engines"), "libbox64.so")
        val hasBox64 = box64File.exists() && box64File.length() > 64_000L && QemuVirtualizationEngine.isValidElfBinary(box64File)
        val bionicSysrootDir = File(filesDir, "bionic_arm64_sysroot")
        val bionicLibDir = File(bionicSysrootDir, "usr/lib")
        val bionicFontsConf = File(bionicSysrootDir, "etc/fonts/fonts.conf")

        fun hasBionicLib(name: String): Boolean {
            val f = File(bionicLibDir, name)
            return f.exists() || Files.isSymbolicLink(f.toPath())
        }

        val hasBionicX11 = hasBionicLib("libX11.so.6") &&
            hasBionicLib("libXext.so.6") &&
            hasBionicLib("libXrender.so.1") &&
            hasBionicLib("libxcb.so.1")
        val hasBionicFonts = hasBionicLib("libfreetype.so.6") &&
            hasBionicLib("libfontconfig.so.1") &&
            hasBionicLib("libpng16.so.16") &&
            hasBionicLib("libexpat.so.1") &&
            bionicFontsConf.exists()
        val hasMonoGecko = File(filesDir, "wine_rootfs/share/wine/mono").let { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) } ||
            File(filesDir, "wine_rootfs/share/wine/gecko").let { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }
        val hasDxvkVkd3d = File(filesDir, "wine_extras/dxvk").let { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) } ||
            File(filesDir, "wine_extras/vkd3d").let { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }

        val wineItems = listOf(
            RequiredLibraryStatus(
                id = "wine_bionic_proton",
                stack = "WINE",
                title = "Android Bionic Proton 11 / 10 (x86_64)",
                detail = if (hasWineElf) {
                    "Installed (${wineRootfs.name}/bin/wine + x86_64-unix/winex11.so)"
                } else {
                    "Missing Android Bionic Proton 11 / 10 — install in Wine → Binaries"
                },
                installed = hasWineElf,
                assetId = VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
            ),
            RequiredLibraryStatus(
                id = "wine_box64_arm64",
                stack = "WINE",
                title = "Box64 ARM64 Dynarec Translator (libbox64.so)",
                detail = if (hasBox64) {
                    val mb = String.format(java.util.Locale.US, "%.1f MB", box64File.length() / (1024.0 * 1024.0))
                    "Installed ($mb native Bionic ARM64 ELF with Dynarec)"
                } else {
                    "Missing libbox64.so — install in Wine → Binaries for full-speed x86_64 translation"
                },
                installed = hasBox64,
                assetId = VmAssetId.BOX64_ARM64_BINARY
            ),
            RequiredLibraryStatus(
                id = "wine_x11_wayland",
                stack = "WINE",
                title = "Android Bionic ARM64 X11 Display Libraries",
                detail = if (hasBionicX11) {
                    "Installed in bionic_arm64_sysroot/usr/lib (libX11.so.6, libXext.so.6, libXrender.so.1, libxcb.so.1)"
                } else {
                    "Missing — tap Install / Verify Wine Sysroot to fetch native Bionic ARM64 X11 libraries"
                },
                installed = hasBionicX11,
                requiresWineDebProvision = true
            ),
            RequiredLibraryStatus(
                id = "wine_fonts_freetype",
                stack = "WINE",
                title = "Android Bionic FreeType, Fontconfig & libexpat",
                detail = if (hasBionicFonts) {
                    "Installed (libfreetype.so.6, libfontconfig.so.1, libpng16.so.16, libexpat.so.1 + fonts.conf)"
                } else {
                    "Missing — required for crisp Windows GDI/DirectWrite text & window creation"
                },
                installed = hasBionicFonts,
                requiresWineDebProvision = true
            ),
            RequiredLibraryStatus(
                id = "wine_mono_gecko",
                stack = "WINE",
                title = "Wine Mono (.NET) & Gecko (HTML) Packs",
                detail = if (hasMonoGecko) {
                    "Installed in wine_rootfs/share/wine/ (optional .NET & browser runtimes)"
                } else {
                    "Optional — install in Wine → Binaries for .NET and embedded HTML apps"
                },
                installed = hasMonoGecko,
                assetId = VmAssetId.WINE_MONO_PACKAGE
            ),
            RequiredLibraryStatus(
                id = "wine_dxvk_vkd3d_vulkan",
                stack = "WINE",
                title = "DXVK / VKD3D DirectX 9–12 Vulkan Wrappers",
                detail = if (hasDxvkVkd3d) {
                    "Installed in wine_extras/ (DirectX 8–12 -> Vulkan translation)"
                } else {
                    "Optional — install DXVK / VKD3D in Wine → Binaries for 3D DirectX games"
                },
                installed = hasDxvkVkd3d,
                assetId = VmAssetId.DXVK_VULKAN_D3D_PACK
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
        ensureBionicX11Aliases(filesDir, null)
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
     * Applies [ensureWineServerRelativeTmpPath] (`"/tmp/.wine-"` -> `"tmp//.wine-"`) to the resolved
     * `wineserver` ELF AS WELL AS `x86_64-unix/ntdll.so` and `i386-unix/ntdll.so` inside [wineRootfs].
     *
     * Without patching `ntdll.so`, `server_connect()` in `dlls/ntdll/unix/server.c` calls
     * `chdir("/tmp/.wine-<uid>/server-<dev>-<ino>")` which fails with `ENOENT` under `libqemu-x86_64.so`,
     * triggering `start_server()` -> `posix_spawn("bin/wineserver")` -> `_exit(127)`!
     */
    fun ensureWineRootfsRelativeTmpPaths(wineRootfs: File): Boolean {
        if (!wineRootfs.isDirectory) return false
        // Android Bionic Wine/Proton natively honors TMPDIR and does not use Kron4ek glibc/QEMU binary patches
        if (wineRootfs.name.contains("bionic", ignoreCase = true) ||
            wineRootfs.absolutePath.lowercase().contains("bionic_")
        ) {
            return true
        }
        val targets = buildList {
            WineEngineFutureGuard.resolveWineserverBinary(wineRootfs)?.let { add(it) }
            add(File(wineRootfs, "bin/wineserver"))
            add(File(wineRootfs, "lib/wine/x86_64-unix/ntdll.so"))
            add(File(wineRootfs, "lib64/wine/x86_64-unix/ntdll.so"))
            add(File(wineRootfs, "lib/wine/i386-unix/ntdll.so"))
            add(File(wineRootfs, "lib32/wine/i386-unix/ntdll.so"))
        }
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
            // Strictly restrict glibc 2.36 symbol patching to x86_64 (EM_X86_64 = 62) ELFs;
            // NEVER patch Android Bionic ARM64 (EM_AARCH64 = 183) libraries!
            if (bytes.size < 20 || bytes[0] != 0x7F.toByte() || bytes[1] != 'E'.code.toByte() ||
                bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
            ) {
                return@runCatching false
            }
            val eMachine = (bytes[18].toInt() and 0xFF) or ((bytes[19].toInt() and 0xFF) shl 8)
            if (eMachine == 183 || eMachine == 40 || (eMachine != 62 && eMachine != 3 && eMachine != 0)) {
                return@runCatching false
            }
            val glibc236Str = "GLIBC_2.36\u0000".toByteArray(Charsets.US_ASCII)
            if (indexOfSubarray(bytes, glibc236Str) < 0) return@runCatching false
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
                val liveOrFallbackDns = WineNetworkBridgeManager.resolveEffectiveDnsServers(
                    filesDir = sysrootDir.parentFile
                )
                resolvConf.writeText(
                    liveOrFallbackDns.joinToString("\n") { "nameserver $it" } + "\n",
                    Charsets.UTF_8
                )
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
        val isBionicProton = wineRootfs.name.contains("bionic_proton", ignoreCase = true)
        if (!isBionicProton) {
            // Only apply Kron4ek QEMU-user relative tmp//.wine- patch to non-Bionic Wine builds
            ensureWineRootfsRelativeTmpPaths(wineRootfs)
        }

        val driveC = File(prefixDir, "drive_c").apply { mkdirs() }
        val winDir = File(driveC, "windows").apply { mkdirs() }
        val sys32Dir = File(winDir, "system32").apply { mkdirs() }
        val syswow64Dir = File(winDir, "syswow64").apply { mkdirs() }
        val fontsDir = File(winDir, "Fonts").apply { mkdirs() }

        val legacyStampV5 = File(prefixDir, ".snapvm_pe_links_v5_ok")
        val legacyStampV6 = File(prefixDir, ".snapvm_pe_links_v6_${wineRootfs.name.replace(Regex("[^A-Za-z0-9_.-]"), "_")}_ok")
        val safeRootfsKey = wineRootfs.name.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val stampFile = File(prefixDir, ".snapvm_pe_links_v7_${safeRootfsKey}_ok")
        val explorerInSys32 = File(sys32Dir, "explorer.exe")
        val winebootInSys32 = File(sys32Dir, "wineboot.exe")
        val ntdllInSys32 = File(sys32Dir, "ntdll.dll")
        val vulkanInSys32 = File(sys32Dir, "vulkan-1.dll")
        val wineVulkanInSys32 = File(sys32Dir, "winevulkan.dll")
        val wineX11InSys32 = File(sys32Dir, "winex11.drv")

        val updateTimestampFile = File(prefixDir, ".update-timestamp")
        val systemRegFile = File(prefixDir, "system.reg")
        if (isBionicProton) {
            // For Bionic Proton 9.0, NEVER block wineboot --init with a fake 20-line stub system.reg!
            // If system.reg is a tiny stub (< 32 KB) or left over from Kron4ek Wine 9.21, remove it
            // and clear forced "disable" timestamp so Proton initializes a complete Windows 10 registry once.
            val isTinyStubReg = systemRegFile.exists() && systemRegFile.length() < 32_768L
            val isForcedDisable = updateTimestampFile.exists() &&
                runCatching { updateTimestampFile.readText().trim() == "disable" }.getOrDefault(false)
            if (isTinyStubReg || (!stampFile.exists() && legacyStampV5.exists())) {
                runCatching { systemRegFile.delete() }
                runCatching { File(prefixDir, "userdef.reg").delete() }
                runCatching { updateTimestampFile.delete() }
            } else if (isForcedDisable && (!systemRegFile.exists() || systemRegFile.length() < 32_768L)) {
                runCatching { updateTimestampFile.delete() }
            }
        } else {
            // Non-Bionic QEMU-user fallback keeps fast-boot disable timestamp
            if (!updateTimestampFile.exists() || !runCatching { updateTimestampFile.readText().startsWith("disable") }.getOrDefault(false)) {
                runCatching { updateTimestampFile.writeText("disable\n") }
            }
        }

        val activeWineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
        val isArm64WineRuntime = activeWineBin != null &&
            WineEngineFutureGuard.getElfMachine(activeWineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64

        val x64WinSrc = listOf(
            File(wineRootfs, "lib/wine/x86_64-windows"),
            File(wineRootfs, "lib64/wine/x86_64-windows"),
            File(wineRootfs, "lib/wine/x86_64-pe"),
            File(wineRootfs, "lib64/wine/x86_64-pe"),
            File(wineRootfs, "lib/x86_64-windows"),
            File(wineRootfs, "lib64/x86_64-windows"),
            File(wineRootfs, "x86_64-windows")
        ).firstOrNull { it.isDirectory }
        val arm64EcWinSrc = listOf(
            File(wineRootfs, "lib/wine/aarch64-windows"),
            File(wineRootfs, "lib64/wine/aarch64-windows"),
            File(wineRootfs, "lib/wine/arm64ec-windows"),
            File(wineRootfs, "aarch64-windows")
        ).firstOrNull { it.isDirectory }
        val i386WinSrc = listOf(
            File(wineRootfs, "lib/wine/i386-windows"),
            File(wineRootfs, "lib64/wine/i386-windows"),
            File(wineRootfs, "lib/wine/i386-pe"),
            File(wineRootfs, "lib/i386-windows"),
            File(wineRootfs, "i386-windows")
        ).firstOrNull { it.isDirectory } ?: x64WinSrc

        val primarySys32Src = if (isArm64WineRuntime) {
            arm64EcWinSrc ?: x64WinSrc ?: i386WinSrc
        } else {
            x64WinSrc ?: i386WinSrc ?: arm64EcWinSrc
        }
        val expectedKernel32Machine = primarySys32Src?.let { src ->
            WineEngineFutureGuard.inspectPeMachine(File(src, "kernel32.dll"))
                ?: WineEngineFutureGuard.inspectPeMachine(File(src, "wineboot.exe"))
        }
        val existingKernel32Machine = WineEngineFutureGuard.inspectPeMachine(File(sys32Dir, "kernel32.dll"))
        val existingWinebootMachine = WineEngineFutureGuard.inspectPeMachine(winebootInSys32)
        val existingWinefileMachine = WineEngineFutureGuard.inspectPeMachine(File(sys32Dir, "winefile.exe"))
        val hasCrossArchPoison = if (!isArm64WineRuntime) {
            existingKernel32Machine == WineEngineFutureGuard.PE_MACHINE_ARM64 ||
                existingWinebootMachine == WineEngineFutureGuard.PE_MACHINE_ARM64 ||
                existingWinefileMachine == WineEngineFutureGuard.PE_MACHINE_ARM64
        } else {
            expectedKernel32Machine != null && (
                existingKernel32Machine != expectedKernel32Machine ||
                    (winebootInSys32.exists() && existingWinebootMachine != expectedKernel32Machine)
                )
        }

        val kernel32InSys32 = File(sys32Dir, "kernel32.dll")
        // Fast-path ONLY if version-matched stamp exists, all critical EXEs/DLLs match this exact Wine build, and PE arch matches
        val allCriticalOk = !hasCrossArchPoison &&
            stampFile.exists() &&
            explorerInSys32.isFile && explorerInSys32.length() > 0L && !Files.isSymbolicLink(explorerInSys32.toPath()) &&
            winebootInSys32.isFile && winebootInSys32.length() > 0L && !Files.isSymbolicLink(winebootInSys32.toPath()) &&
            WineEngineFutureGuard.inspectPeMachine(winebootInSys32) != null &&
            ntdllInSys32.isFile && ntdllInSys32.length() > 0L && !Files.isSymbolicLink(ntdllInSys32.toPath()) &&
            WineEngineFutureGuard.inspectPeMachine(ntdllInSys32) != null &&
            kernel32InSys32.isFile && kernel32InSys32.length() > 0L && !Files.isSymbolicLink(kernel32InSys32.toPath()) &&
            WineEngineFutureGuard.inspectPeMachine(kernel32InSys32) != null &&
            vulkanInSys32.isFile && vulkanInSys32.length() > 0L && !Files.isSymbolicLink(vulkanInSys32.toPath()) &&
            wineVulkanInSys32.isFile && wineVulkanInSys32.length() > 0L && !Files.isSymbolicLink(wineVulkanInSys32.toPath()) &&
            wineX11InSys32.isFile && wineX11InSys32.length() > 0L && !Files.isSymbolicLink(wineX11InSys32.toPath()) &&
            File(sys32Dir, "services.exe").isFile &&
            File(sys32Dir, "d3d11.dll").isFile &&
            File(sys32Dir, "dxgi.dll").isFile

        if (allCriticalOk) {
            return 0
        }
        runCatching { legacyStampV5.delete() }
        runCatching { legacyStampV6.delete() }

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

                // Only skip if regular file has matching length AND valid matching PE machine header
                val lowName = src.name.lowercase(java.util.Locale.ROOT)
                val isPeFile = lowName.endsWith(".dll") || lowName.endsWith(".exe") || lowName.endsWith(".drv")
                val sameLength = dst.isFile && dst.length() == src.length() && !Files.isSymbolicLink(dst.toPath())
                val dstPeMachine = if (isPeFile && sameLength) WineEngineFutureGuard.inspectPeMachine(dst) else null
                val srcPeMachine = if (isPeFile && sameLength) WineEngineFutureGuard.inspectPeMachine(src) else null
                val sameArch = !isPeFile || !sameLength || (dstPeMachine != null && (srcPeMachine == null || dstPeMachine == srcPeMachine))
                if (sameLength && sameArch) {
                    continue
                }

                runCatching {
                    ContainerLockManager.unlinkBeforeWrite(dst)
                    // ALWAYS copy as a real regular file so Wine PE loaders never hit cross-arch symlink/poison errors!
                    if (ContainerLockManager.atomicCopy(src, dst)) {
                        linkedOrCopied++
                    }
                }
            }

            // CRITICAL: Ensure vulkan-1.dll exists and matches winevulkan.dll arch!
            val dstWineVulkan = File(dstDir, "winevulkan.dll")
            val dstVulkan1 = File(dstDir, "vulkan-1.dll")
            val needsVulkan1 = !dstVulkan1.exists() || dstVulkan1.length() == 0L ||
                Files.isSymbolicLink(dstVulkan1.toPath()) ||
                WineEngineFutureGuard.inspectPeMachine(dstVulkan1) != WineEngineFutureGuard.inspectPeMachine(dstWineVulkan)
            if (dstWineVulkan.exists() && needsVulkan1) {
                runCatching {
                    ContainerLockManager.unlinkBeforeWrite(dstVulkan1)
                    if (ContainerLockManager.atomicCopy(dstWineVulkan, dstVulkan1)) {
                        linkedOrCopied++
                    }
                }
            }
        }

        if (isArm64WineRuntime && arm64EcWinSrc != null) {
            listOf("libarm64ecfex.dll", "libwow64fex.dll", "box64cpu.dll").forEach { fexDll ->
                val src = File(arm64EcWinSrc, fexDll)
                val dst = File(sys32Dir, fexDll)
                if (src.isFile && src.length() > 0L && (!dst.isFile || dst.length() != src.length() || Files.isSymbolicLink(dst.toPath()))) {
                    ContainerLockManager.unlinkBeforeWrite(dst)
                    if (ContainerLockManager.atomicCopy(src, dst)) {
                        linkedOrCopied++
                    }
                }
            }
        }
        if (primarySys32Src != null) {
            val is64Bit = (primarySys32Src == x64WinSrc || primarySys32Src == arm64EcWinSrc)
            populateDir(primarySys32Src, sys32Dir, is64Bit = is64Bit)
            // Also place core tools in C:\windows root directory (always matching active PE arch)
            for (topExe in listOf(
                "explorer.exe", "regedit.exe", "notepad.exe", "write.exe", "wordpad.exe", "hh.exe",
                "winhlp32.exe", "wineboot.exe", "cmd.exe", "taskmgr.exe", "taskkill.exe",
                "control.exe", "winecfg.exe", "winefile.exe", "reg.exe", "dxdiag.exe",
                "winver.exe", "msiexec.exe", "wscript.exe", "cscript.exe", "mshta.exe",
                "powershell.exe", "conhost.exe", "expand.exe", "regsvr32.exe", "rundll32.exe", "iexplore.exe"
            )) {
                val src = File(primarySys32Src, topExe)
                val dst = File(winDir, topExe)
                val dstMismatch = src.isFile && (
                    !dst.exists() || dst.length() == 0L || Files.isSymbolicLink(dst.toPath()) ||
                        WineEngineFutureGuard.inspectPeMachine(dst) != WineEngineFutureGuard.inspectPeMachine(src)
                    )
                if (dstMismatch) {
                    ContainerLockManager.unlinkBeforeWrite(dst)
                    ContainerLockManager.atomicCopy(src, dst)
                }
            }
            // Also ensure vulkan-1.dll and winevulkan.dll exist in C:\windows
            val sys32Vulkan = File(sys32Dir, "vulkan-1.dll")
            val winVulkan = File(winDir, "vulkan-1.dll")
            if (sys32Vulkan.exists() && (!winVulkan.exists() || winVulkan.length() == 0L || Files.isSymbolicLink(winVulkan.toPath()))) {
                ContainerLockManager.unlinkBeforeWrite(winVulkan)
                ContainerLockManager.atomicCopy(sys32Vulkan, winVulkan)
            }
            // Also ensure winex11.drv exists in C:\windows as well as system32
            val sys32X11 = File(sys32Dir, "winex11.drv")
            val winX11 = File(winDir, "winex11.drv")
            if (sys32X11.exists() && (!winX11.exists() || winX11.length() == 0L || Files.isSymbolicLink(winX11.toPath()))) {
                ContainerLockManager.unlinkBeforeWrite(winX11)
                ContainerLockManager.atomicCopy(sys32X11, winX11)
            }
        }
        if (i386WinSrc != null) {
            populateDir(i386WinSrc, syswow64Dir, is64Bit = false)
        }

        // Copy ALL Wine NLS tables (share/wine/nls/*.nls), Wine built-in fonts (share/wine/fonts/*),
        // and wine.inf so every locale codepage, system font, and registry template is present in C:\windows.
        val wineNlsDir = File(wineRootfs, "share/wine/nls")
        if (wineNlsDir.isDirectory) {
            wineNlsDir.listFiles()?.filter { it.isFile }?.forEach { nls ->
                for (dstDir in listOf(sys32Dir, syswow64Dir)) {
                    val dst = File(dstDir, nls.name)
                    if (!dst.isFile || dst.length() != nls.length()) {
                        runCatching {
                            if (Files.isSymbolicLink(dst.toPath())) Files.deleteIfExists(dst.toPath())
                            nls.copyTo(dst, overwrite = true)
                            linkedOrCopied++
                        }
                    }
                }
            }
        }
        val wineFontsDir = File(wineRootfs, "share/wine/fonts")
        if (wineFontsDir.isDirectory) {
            wineFontsDir.listFiles()?.filter { it.isFile }?.forEach { font ->
                val dst = File(fontsDir, font.name)
                if (!dst.isFile || dst.length() != font.length()) {
                    runCatching {
                        if (Files.isSymbolicLink(dst.toPath())) Files.deleteIfExists(dst.toPath())
                        font.copyTo(dst, overwrite = true)
                        linkedOrCopied++
                    }
                }
            }
        }
        val wineInfFile = File(wineRootfs, "share/wine/wine.inf")
        if (wineInfFile.isFile) {
            val infDir = File(winDir, "inf").apply { mkdirs() }
            val dstInf = File(infDir, "wine.inf")
            if (!dstInf.isFile || dstInf.length() != wineInfFile.length()) {
                runCatching {
                    wineInfFile.copyTo(dstInf, overwrite = true)
                    linkedOrCopied++
                }
            }
        }

        // Apply any installed DXVK DirectX 8/9/10/11->Vulkan DLLs into this Wine prefix automatically
        val dxvkBaseDir = prefixDir.parentFile?.let { base ->
            File(base, "wine_extras/dxvk").takeIf { it.isDirectory }
                ?: File(base, "winlator_sysroot_amd64/dxvk").takeIf { it.isDirectory }
        }
        if (dxvkBaseDir != null && dxvkBaseDir.isDirectory) {
            val dxvkX64 = dxvkBaseDir.walkTopDown().maxDepth(3).firstOrNull { it.isDirectory && it.name == "x64" }
            if (dxvkX64 != null) {
                dxvkX64.listFiles()?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }?.forEach { dll ->
                    runCatching { dll.copyTo(File(sys32Dir, dll.name), overwrite = true) }
                }
            }
            val dxvkX32 = dxvkBaseDir.walkTopDown().maxDepth(3).firstOrNull { it.isDirectory && it.name == "x32" }
            if (dxvkX32 != null) {
                dxvkX32.listFiles()?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }?.forEach { dll ->
                    runCatching { dll.copyTo(File(syswow64Dir, dll.name), overwrite = true) }
                }
            }
        }

        // Apply any installed VKD3D DirectX 12->Vulkan DLLs into this Wine prefix automatically
        val vkd3dBaseDir = prefixDir.parentFile?.let { base ->
            File(base, "wine_extras/vkd3d").takeIf { it.isDirectory }
        }
        if (vkd3dBaseDir != null && vkd3dBaseDir.isDirectory) {
            val vkd3dX64 = vkd3dBaseDir.walkTopDown().maxDepth(3).firstOrNull { it.isDirectory && it.name == "x64" }
            if (vkd3dX64 != null) {
                vkd3dX64.listFiles()?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }?.forEach { dll ->
                    runCatching { dll.copyTo(File(sys32Dir, dll.name), overwrite = true) }
                }
            }
            val vkd3dX86 = vkd3dBaseDir.walkTopDown().maxDepth(3).firstOrNull { it.isDirectory && (it.name == "x86" || it.name == "x32") }
            if (vkd3dX86 != null) {
                vkd3dX86.listFiles()?.filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }?.forEach { dll ->
                    runCatching { dll.copyTo(File(syswow64Dir, dll.name), overwrite = true) }
                }
            }
        }

        // Ensure Wine dosdevices drive links (c: -> ../drive_c, z: -> /) exist before first boot
        val dosDevicesDir = File(prefixDir, "dosdevices").apply { mkdirs() }
        val driveCLink = File(dosDevicesDir, "c:")
        if (!driveCLink.exists() && !Files.isSymbolicLink(driveCLink.toPath())) {
            runCatching { Os.symlink("../drive_c", driveCLink.absolutePath) }
        }
        val driveZLink = File(dosDevicesDir, "z:")
        if (!driveZLink.exists() && !Files.isSymbolicLink(driveZLink.toPath())) {
            runCatching { Os.symlink("/", driveZLink.absolutePath) }
        }

        // Link Wine's share/wine/fonts AND Android TrueType system fonts into C:\windows\Fonts
        val wineShareFonts = File(wineRootfs, "share/wine/fonts")
        if (wineShareFonts.isDirectory) {
            wineShareFonts.listFiles()?.forEach { fontFile ->
                if (fontFile.isFile) {
                    val dst = File(fontsDir, fontFile.name)
                    if (!dst.exists() && !Files.isSymbolicLink(dst.toPath())) {
                        runCatching { Os.symlink(fontFile.absolutePath, dst.absolutePath) }
                    }
                }
            }
        }
        val androidSystemFontsDir = File("/system/fonts")
        if (androidSystemFontsDir.isDirectory) {
            for (ttfName in listOf(
                "Roboto-Regular.ttf", "Roboto-Bold.ttf", "DroidSans.ttf",
                "DroidSansMono.ttf", "NotoSans-Regular.ttf", "NotoSerif-Regular.ttf"
            )) {
                val srcFont = File(androidSystemFontsDir, ttfName)
                if (srcFont.isFile && srcFont.length() > 1024L) {
                    val dstFont = File(fontsDir, ttfName)
                    if (!dstFont.exists() && !Files.isSymbolicLink(dstFont.toPath())) {
                        runCatching { Os.symlink(srcFont.absolutePath, dstFont.absolutePath) }
                    }
                }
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
            WineRuntimeDoctor.quarantineGstGlInDirectory(sysrootDir)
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
            WineRuntimeDoctor.quarantineGstGlInDirectory(sysrootDir)
            sysrootDir.parentFile?.let { parentFilesDir ->
                if (parentFilesDir.name == "files") {
                    WineRuntimeDoctor.quarantineGstGlIfNoLibGl(parentFilesDir)
                }
            }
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
            WineRuntimeDoctor.quarantineGstGlInDirectory(sysrootDir)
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

    data class DebUnpackDiagnostics(
        val extractedFileCount: Int,
        val arMembers: List<String>,
        val sampleTarPaths: List<String>
    )

    /**
     * Pure-Kotlin Debian `.deb` (`ar` archive) extractor: locates `data.tar.xz`, `data.tar.zst`,
     * `data.tar.gz`, or `data.tar` inside [debFile] and unpacks it directly into [destDir].
     */
    fun unpackDebDataToDirectory(debFile: File, destDir: File): Int =
        unpackDebDataWithDiagnostics(debFile, destDir).extractedFileCount

    fun unpackDebDataWithDiagnostics(debFile: File, destDir: File): DebUnpackDiagnostics {
        if (!debFile.exists() || debFile.length() < 68L) {
            return DebUnpackDiagnostics(0, emptyList(), emptyList())
        }
        val arMembers = mutableListOf<String>()
        val sampleTarPaths = mutableListOf<String>()
        FileInputStream(debFile).buffered(64 * 1024).use { input ->
            val magic = ByteArray(8)
            if (!readExact(input, magic, 8)) {
                return DebUnpackDiagnostics(0, arMembers, sampleTarPaths)
            }
            val magicStr = String(magic, Charsets.US_ASCII)
            if (magicStr != "!<arch>\n") {
                return DebUnpackDiagnostics(0, listOf("bad_magic:$magicStr"), sampleTarPaths)
            }

            val hdr = ByteArray(60)
            while (readExact(input, hdr, 60)) {
                // Handle any stray 2-byte alignment newline if an archive padded before the header
                if (hdr[0] == '\n'.code.toByte() && hdr[59] != '\n'.code.toByte()) {
                    val nextByte = input.read()
                    if (nextByte < 0) break
                    System.arraycopy(hdr, 1, hdr, 0, 59)
                    hdr[59] = nextByte.toByte()
                }
                var rawName = String(hdr, 0, 16, Charsets.US_ASCII).trim().trimEnd('/')
                val sizeStr = String(hdr, 48, 10, Charsets.US_ASCII).trim()
                var memberSize = sizeStr.toLongOrNull() ?: return DebUnpackDiagnostics(0, arMembers, sampleTarPaths)

                // Support BSD ar extended filenames (`#1/<len>`) if present
                if (rawName.startsWith("#1/")) {
                    val extLen = rawName.removePrefix("#1/").toIntOrNull() ?: 0
                    if (extLen in 1..4096 && extLen <= memberSize) {
                        val nameBytes = ByteArray(extLen)
                        if (!readExact(input, nameBytes, extLen)) break
                        rawName = String(nameBytes, Charsets.US_ASCII).trimEnd('\u0000', ' ', '/')
                        memberSize -= extLen
                    }
                }
                arMembers += rawName

                if (rawName.startsWith("data.tar")) {
                    val bounded = BoundedInputStream(input, memberSize)
                    val tarStream: InputStream = when {
                        rawName.endsWith(".xz") || rawName.contains(".xz") -> XZInputStream(bounded)
                        rawName.endsWith(".gz") || rawName.contains(".gz") -> GZIPInputStream(bounded)
                        rawName.endsWith(".zst") || rawName.contains("zst") -> {
                            VmAssetDownloadManager.decompressZstdStreamToInputStream(bounded)
                        }
                        else -> bounded
                    }
                    val count = tarStream.use { ts ->
                        val res = VmAssetDownloadManager.unpackTarStreamToDirectory(ts, destDir)
                        res.extractedFileCount
                    }
                    val baseUri = destDir.toPath().toAbsolutePath().normalize()
                    destDir.walkTopDown().forEach { f ->
                        if (sampleTarPaths.size < 5 && f != destDir && (f.isFile || Files.isSymbolicLink(f.toPath()))) {
                            val rel = runCatching {
                                baseUri.relativize(f.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/')
                            }.getOrDefault(f.name)
                            sampleTarPaths += rel
                        }
                    }
                    return DebUnpackDiagnostics(count, arMembers, sampleTarPaths)
                } else {
                    skipFully(input, memberSize)
                    // Debian ar members are strictly 2-byte aligned (odd sizes have 1 trailing '\n' pad byte)
                    if ((memberSize and 1L) != 0L) {
                        skipFully(input, 1L)
                    }
                }
            }
        }
        return DebUnpackDiagnostics(0, arMembers, sampleTarPaths)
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

    private val termuxHttpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val BIONIC_ARM64_SYSROOT_PACKAGES = listOf(
        "libx11", "libxext", "libxrender", "libxrandr", "libxcursor",
        "libxi", "libxfixes", "libxcomposite", "libxinerama", "libxdamage",
        "libxxf86vm", "libxshmfence", "libxmu", "libxss", "libxkbcommon",
        "libxft", "libxtst", "libxv", "libxcb", "libxau", "libxdmcp",
        "libxcb-util", "libxcb-render-util", "libxcb-image", "libxcb-keysyms",
        "libsm", "libice", "libxt", "libandroid-shmem", "libandroid-sysv-semaphore",
        "freetype", "fontconfig", "libpng", "libjpeg-turbo", "libwebp", "libtiff",
        "libexpat", "zlib", "libbz2", "brotli", "zstd", "liblz4", "xz-utils",
        "libuuid", "libandroid-support", "libiconv", "harfbuzz", "glib", "pcre2", "libffi",
        "libgmp", "nettle", "libtasn1", "libidn2", "libunistring", "p11-kit", "ca-certificates",
        "libandroid-glob", "krb5", "libgcrypt", "libgpg-error", "libgnutls", "openssl", "libxml2", "libxslt",
        "libcurl", "libsqlite", "libarchive", "libunwind", "libpcap",
        "vulkan-loader-generic", "libdrm", "libepoxy", "libwayland", "shaderc", "ocl-icd",
        "libglvnd", "mesa",
        "pulseaudio", "alsa-lib", "openal-soft", "sdl2", "libusb", "libmpg123", "libv4l",
        "ffmpeg", "libplacebo", "libass", "libvpx", "libdav1d",
        "gstreamer", "gst-plugins-base", "gst-plugins-good", "gst-plugins-bad", "gst-libav"
    )

    fun isBionicArm64SysrootInstalled(filesDir: File): Boolean {
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        val fontsConf = File(filesDir, "bionic_arm64_sysroot/etc/fonts/fonts.conf")
        if (!sysLib.isDirectory || !fontsConf.exists()) return false
        val required = listOf("libX11.so.6", "libfreetype.so.6", "libfontconfig.so.1", "libpng16.so.16")
        return required.all { name ->
            val f = File(sysLib, name)
            f.exists() || Files.isSymbolicLink(f.toPath())
        } && (sysLib.listFiles()?.size ?: 0) >= 5
    }

    fun ensureBionicArm64SysrootProvisioned(
        filesDir: File,
        onProgress: (String) -> Unit = {}
    ): Result<Int> = runCatching {
        // Delete leftover glibc sysroot directory so Box64 never falls back to glibc
        runCatching { File(filesDir, "winlator_sysroot_amd64").deleteRecursively() }
        runCatching {
            val wineRootBase = File(filesDir, "wine_rootfs")
            if (wineRootBase.isDirectory) {
                wineRootBase.walkTopDown()
                    .filter { it.isDirectory && it.name == "x86_64-linux-gnu" }
                    .toList()
                    .forEach { it.deleteRecursively() }
            }
        }

        val sysrootBase = File(filesDir, "bionic_arm64_sysroot").apply { mkdirs() }
        val sysrootDir = File(sysrootBase, "usr/lib").apply { mkdirs() }
        val cacheDir = File(filesDir.parentFile ?: filesDir, "cache").apply { mkdirs() }
        onProgress("Fetching Termux aarch64 Packages index...")
        val pkgToFilename = resolveTermuxPackageFilenames(BIONIC_ARM64_SYSROOT_PACKAGES.toSet(), onProgress, cacheDir)
        val ordered = BIONIC_ARM64_SYSROOT_PACKAGES.mapNotNull { pkg ->
            pkgToFilename[pkg]?.let { pkg to it }
        }
        if (ordered.isEmpty()) {
            throw IOException("No matching aarch64 X11/Font packages found in Termux repository index")
        }

        val tmpDir = File(sysrootBase, ".deb_cache").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        var unpackedCount = 0
        val sampleArMembers = mutableListOf<String>()
        val sampleTarPaths = mutableListOf<String>()
        try {
            val totalCount = ordered.size
            ordered.forEachIndexed { idx, (pkgName, relFilename) ->
                val stepNum = idx + 1
                onProgress("Downloading $pkgName ($stepNum/$totalCount)...")
                val url = "https://packages-cf.termux.dev/apt/termux-main/" + relFilename.trimStart('/')
                val debFile = File(tmpDir, "$pkgName.deb")
                val stageDir = File(tmpDir, "stage_$pkgName")
                try {
                    ResumableHttpDownloader.download(
                        url = url,
                        targetFile = debFile,
                        notificationTitle = "SnapVM Sysroot: $pkgName",
                        resumeIfPossible = true
                    ).getOrThrow()

                    onProgress("Extracting $pkgName ($stepNum/$totalCount)...")
                    if (stageDir.exists()) stageDir.deleteRecursively()
                    stageDir.mkdirs()
                    val diag = unpackDebDataWithDiagnostics(debFile, stageDir)
                    if (sampleArMembers.size < 8 && diag.arMembers.isNotEmpty()) {
                        sampleArMembers.addAll(diag.arMembers.take(8 - sampleArMembers.size))
                    }
                    if (sampleTarPaths.size < 5 && diag.sampleTarPaths.isNotEmpty()) {
                        sampleTarPaths.addAll(diag.sampleTarPaths.take(5 - sampleTarPaths.size))
                    }
                    if (diag.extractedFileCount <= 0) {
                        throw IOException(
                            "Failed to unpack $pkgName.deb (arMembers=${diag.arMembers}, sampleTarPaths=${diag.sampleTarPaths})"
                        )
                    }

                    // Match ANY tar entry whose path contains `/usr/lib/` (e.g. `data/data/com.termux/files/usr/lib/...`
                    // or `usr/lib/...`) and extract regular `.so`/`.so.*` files FIRST, then non-self symlinks
                    // flat into `usr/lib/` so subdir targets like `usr/lib/libv4l/v4l2convert.so` aren't clobbered
                    // by top-level symlinks (`v4l2convert.so -> libv4l/v4l2convert.so`).
                    val stageRootPath = stageDir.toPath().toAbsolutePath().normalize()
                    val libEntries = mutableListOf<Triple<File, Boolean, String>>()
                    stageDir.walkTopDown().forEach { entry ->
                        val entryPath = entry.toPath()
                        val isSymlink = Files.isSymbolicLink(entryPath)
                        if (!isSymlink && !entry.isFile) return@forEach
                        val relNormalized = runCatching {
                            "/" + stageRootPath.relativize(entryPath.toAbsolutePath().normalize()).toString().replace('\\', '/').trimStart('/')
                        }.getOrDefault("/" + entry.name)
                        if (!relNormalized.contains("/usr/lib/")) return@forEach
                        val name = entry.name
                        if (name in QUARANTINED_SYSROOT_SHADOW_SOS) return@forEach
                        val isSo = name.endsWith(".so") || name.contains(".so.")
                        if (!isSo) return@forEach
                        libEntries.add(Triple(entry, isSymlink, name))
                    }
                    // 1. Copy regular .so files first
                    libEntries.asSequence().filter { !it.second && it.first.length() > 0L }.forEach { (entry, _, name) ->
                        val dest = File(sysrootDir, name)
                        if (dest.exists() || Files.isSymbolicLink(dest.toPath())) {
                            runCatching { Files.deleteIfExists(dest.toPath()) }
                        }
                        entry.copyTo(dest, overwrite = true)
                        runCatching { dest.setReadable(true, false) }
                        runCatching { dest.setExecutable(true, false) }
                        unpackedCount++
                    }
                    // 2. Materialize symlinks only if they don't overwrite a real file with a self-loop
                    libEntries.asSequence().filter { it.second }.forEach { (entry, _, name) ->
                        val dest = File(sysrootDir, name)
                        val rawTarget = runCatching { Files.readSymbolicLink(entry.toPath()).toString() }.getOrNull()
                        if (!rawTarget.isNullOrBlank()) {
                            val cleanTarget = File(rawTarget).name
                            val destIsRealFile = !Files.isSymbolicLink(dest.toPath()) && dest.isFile && dest.length() > 0L
                            if (cleanTarget.isNotBlank() && cleanTarget != name && !destIsRealFile) {
                                if (dest.exists() || Files.isSymbolicLink(dest.toPath())) {
                                    runCatching { Files.deleteIfExists(dest.toPath()) }
                                }
                                createRelativeSymlinkOrCopy(dest, cleanTarget, sysrootDir)
                                unpackedCount++
                            }
                        }
                    }
                } finally {
                    runCatching { debFile.delete() }
                    runCatching { stageDir.deleteRecursively() }
                }
            }
        } finally {
            runCatching { tmpDir.deleteRecursively() }
        }

        // Generate fonts.conf pointing to Android's /system/fonts
        val fontCacheDir = File(sysrootBase, "var/cache/fontconfig").apply { mkdirs() }
        val fontsConf = File(sysrootBase, "etc/fonts/fonts.conf")
        fontsConf.parentFile?.mkdirs()
        fontsConf.writeText(
            """<?xml version="1.0"?>
<!DOCTYPE fontconfig SYSTEM "fonts.dtd">
<fontconfig>
    <dir>/system/fonts</dir>
    <dir>${File(filesDir, "wine_core_fonts").absolutePath}</dir>
    <dir>${File(sysrootBase, "usr/share/fonts").absolutePath}</dir>
    <cachedir>${fontCacheDir.absolutePath}</cachedir>
</fontconfig>
"""
        )

        // Ensure all required versioned soname symlinks exist inside bionic_arm64_sysroot/usr/lib/
        ensureBionicVersionedSymlinks(sysrootDir)
        WineRuntimeDoctor.quarantineGstGlIfNoLibGl(filesDir)
        WineRuntimeDoctor.ensureMachineId(filesDir)

        if (unpackedCount <= 0) {
            throw IOException(
                "No Bionic ARM64 sysroot libraries extracted from Termux packages " +
                    "(arMembers=$sampleArMembers, firstTarPaths=${sampleTarPaths.take(5)})"
            )
        }
        unpackedCount
    }

    private fun ensureBionicVersionedSymlinks(sysrootDir: File) {
        val symlinks = linkedMapOf(
            "libX11.so.6" to "libX11.so",
            "libX11-xcb.so.1" to "libX11-xcb.so",
            "libXext.so.6" to "libXext.so",
            "libXrender.so.1" to "libXrender.so",
            "libXrandr.so.2" to "libXrandr.so",
            "libXcursor.so.1" to "libXcursor.so",
            "libXi.so.6" to "libXi.so",
            "libXfixes.so.3" to "libXfixes.so",
            "libXcomposite.so.1" to "libXcomposite.so",
            "libXdamage.so.1" to "libXdamage.so",
            "libXinerama.so.1" to "libXinerama.so",
            "libXxf86vm.so.1" to "libXxf86vm.so",
            "libxshmfence.so.1" to "libxshmfence.so",
            "libSM.so.6" to "libSM.so",
            "libICE.so.6" to "libICE.so",
            "libXt.so.6" to "libXt.so",
            "libxcb.so.1" to "libxcb.so",
            "libXau.so.6" to "libXau.so",
            "libXdmcp.so.6" to "libXdmcp.so",
            "libfreetype.so.6" to "libfreetype.so",
            "libfontconfig.so.1" to "libfontconfig.so",
            "libpng16.so.16" to "libpng16.so",
            "libz.so.1" to "libz.so",
            "libzstd.so.1" to "libzstd.so",
            "libgnutls.so.30" to "libgnutls.so",
            "libnettle.so.8" to "libnettle.so",
            "libhogweed.so.6" to "libhogweed.so",
            "libgmp.so.10" to "libgmp.so",
            "libuuid.so.1" to "libuuid.so",
            "libbz2.so.1.0" to "libbz2.so",
            "libexpat.so.1" to "libexpat.so",
            "libbrotlidec.so.1" to "libbrotlidec.so",
            "libbrotlicommon.so.1" to "libbrotlicommon.so",
            "libglib-2.0.so.0" to "libglib-2.0.so",
            "libiconv.so.2" to "libiconv.so",
            "libharfbuzz.so.0" to "libharfbuzz.so",
            "libffi.so.8" to "libffi.so",
            "libpcre2-8.so.0" to "libpcre2-8.so",
            "libgcrypt.so.20" to "libgcrypt.so",
            "libgpg-error.so.0" to "libgpg-error.so",
            "libxml2.so.2" to "libxml2.so",
            "libxslt.so.1" to "libxslt.so",
            "libXmu.so.6" to "libXmu.so",
            "libXss.so.1" to "libXss.so",
            "libxkbcommon.so.0" to "libxkbcommon.so",
            "libopenal.so.1" to "libopenal.so",
            "libgstaudio-1.0.so.0" to "libgstaudio-1.0.so",
            "libgsttag-1.0.so.0" to "libgsttag-1.0.so",
            "libgstpbutils-1.0.so.0" to "libgstpbutils-1.0.so",
            "libgstriff-1.0.so.0" to "libgstriff-1.0.so",
            "libgstfft-1.0.so.0" to "libgstfft-1.0.so",
            "libandroid-sysvshm.so" to "libandroid-shmem.so",
            "libandroid-sysv-semaphore.so" to "libandroid-sysv-semaphore.so",
            "libXtst.so.6" to "libXtst.so",
            "libXv.so.1" to "libXv.so",
            "libXft.so.2" to "libXft.so",
            "libfluidsynth.so.3" to "libfluidsynth.so",
            "libportaudio.so.2" to "libportaudio.so",
            "libjack.so.0" to "libjack.so",
            "libass.so.9" to "libass.so",
            "libvpx.so.9" to "libvpx.so",
            "libshaderc_shared.so.1" to "libshaderc_shared.so",
            "libOpenCL.so.1" to "libOpenCL.so",
            "libdecor-0.so.0" to "libdecor-0.so",
            "libelf.so.1" to "libelf.so",
            "libdw.so.1" to "libdw.so",
            "liblzo2.so.2" to "liblzo2.so",
            "libgraphite2.so.3" to "libgraphite2.so",
            "libusbredirparser.so.1" to "libusbredirparser.so",
            "libslirp.so.0" to "libslirp.so",
            "libspice-server.so.1" to "libspice-server.so",
            "libavif.so.16" to "libavif.so",
            "libwavpack.so.1" to "libwavpack.so",
            "libtheora.so.0" to "libtheora.so",
            "libmodplug.so.1" to "libmodplug.so",
            "libbrotlienc.so.1" to "libbrotlienc.so",
            "libnghttp3.so.9" to "libnghttp3.so",
            "libtasn1.so.6" to "libtasn1.so",
            "libidn2.so.0" to "libidn2.so",
            "libunistring.so.5" to "libunistring.so",
            "libp11-kit.so.0" to "libp11-kit.so",
            "libkrb5.so.3" to "libkrb5.so",
            "libgssapi_krb5.so.2" to "libgssapi_krb5.so",
            "libpcap.so.1" to "libpcap.so",
            "libmpg123.so.0" to "libmpg123.so",
            "libv4l2.so.0" to "libv4l2.so",
            "libGL.so.1" to "libGL.so",
            "libEGL.so.1" to "libEGL.so",
            "libGLESv2.so.2" to "libGLESv2.so",
            "libvulkan.so.1" to "libvulkan.so",
            "libxcb-util.so.1" to "libxcb-util.so",
            "libxcb-image.so.0" to "libxcb-image.so",
            "libxcb-keysyms.so.1" to "libxcb-keysyms.so",
            "libxcb-render-util.so.0" to "libxcb-render-util.so",
            "libgstreamer-1.0.so.0" to "libgstreamer-1.0.so",
            "libgstbase-1.0.so.0" to "libgstbase-1.0.so",
            "libgstvideo-1.0.so.0" to "libgstvideo-1.0.so",
            "libgstapp-1.0.so.0" to "libgstapp-1.0.so",
            "libSDL2-2.0.so.0" to "libSDL2-2.0.so",
            "libusb-1.0.so.0" to "libusb-1.0.so",
            "libpulse.so.0" to "libpulse.so",
            "libasound.so.2" to "libasound.so",
            "libdrm.so.2" to "libdrm.so",
            "libepoxy.so.0" to "libepoxy.so",
            "libngtcp2.so.16" to "libngtcp2.so",
            "libxcb-shm.so.0" to "libxcb-shm.so",
            "libxcb-render.so.0" to "libxcb-render.so",
            "libsqlite3.so.0" to "libsqlite3.so",
            "libavcodec.so.61" to "libavcodec.so",
            "libavformat.so.61" to "libavformat.so",
            "libavutil.so.59" to "libavutil.so",
            "libswscale.so.8" to "libswscale.so",
            "libswresample.so.5" to "libswresample.so",
            "libavfilter.so.10" to "libavfilter.so",
            "libplacebo.so.349" to "libplacebo.so",
            "libvulkan.so.1" to "libvulkan.so",
            "libdrm.so.2" to "libdrm.so",
            "libepoxy.so.0" to "libepoxy.so",
            "libwayland-client.so.0" to "libwayland-client.so",
            "libjpeg.so.8" to "libjpeg.so",
            "libwebp.so.7" to "libwebp.so",
            "libtiff.so.6" to "libtiff.so",
            "libcurl.so.4" to "libcurl.so",
            "libdav1d.so.7" to "libdav1d.so",
            "libunwind.so.1" to "libunwind.so",
            "libvorbisfile.so.3" to "libvorbisfile.so",
            "libFLAC.so.14" to "libFLAC.so",
            "libFLAC.so.12" to "libFLAC.so",
            "libudev.so.1" to "libudev.so",
            "libudev.so.0" to "libudev.so",
            "libldap.so.2" to "libldap.so",
            "liblber.so.2" to "liblber.so",
            "libssl.so.4" to "libssl_4.so",
            "libopenal.so.1" to "libopenal.so",
            "libxkbcommon.so.0" to "libxkbcommon.so",
            "libxkbcommon-x11.so.0" to "libxkbcommon-x11.so",
            "libxshmfence.so.1" to "libxshmfence.so",
            "libdrm_freedreno.so.1" to "libdrm_freedreno.so",
            "libxcb-dri3.so.0" to "libxcb-dri3.so",
            "libxcb-present.so.0" to "libxcb-present.so",
            "libxcb-sync.so.1" to "libxcb-sync.so",
            "libxcb-randr.so.0" to "libxcb-randr.so",
            "libxcb-xfixes.so.0" to "libxcb-xfixes.so",
            "libxcb-glx.so.0" to "libxcb-glx.so",
            "libxcb-icccm.so.4" to "libxcb-icccm.so",
            "libxcb-ewmh.so.2" to "libxcb-ewmh.so",
            "libxcb-xkb.so.1" to "libxcb-xkb.so",
            "libxcb-cursor.so.0" to "libxcb-cursor.so",
            "libxcb-shape.so.0" to "libxcb-shape.so",
            "libxcb-xinerama.so.0" to "libxcb-xinerama.so",
            "libxcb-xinput.so.0" to "libxcb-xinput.so",
            "libxcb-damage.so.0" to "libxcb-damage.so",
            "libxcb-composite.so.0" to "libxcb-composite.so",
            "libxcb-dri2.so.0" to "libxcb-dri2.so",
            "libxcb-xf86dri.so.0" to "libxcb-xf86dri.so",
            "libxcb-dbe.so.0" to "libxcb-dbe.so",
            "libxcb-dpms.so.0" to "libxcb-dpms.so",
            "libxcb-res.so.0" to "libxcb-res.so",
            "libxcb-record.so.0" to "libxcb-record.so",
            "libxcb-screensaver.so.0" to "libxcb-screensaver.so",
            "libxcb-xtest.so.0" to "libxcb-xtest.so",
            "libxcb-xv.so.0" to "libxcb-xv.so",
            "libxcb-xvmc.so.0" to "libxcb-xvmc.so"
            // NEVER alias "libc++.so" -> "libc++_shared.so" in sysroot!
            // On Android 14+ (SDK 34+), /system/lib64/liblog.so links against platform /system/lib64/libc++.so;
            // shadowing libc++.so with NDK libc++_shared.so breaks winex11.so & GStreamer with missing std::__1::basic_string::assign.
        )
        // Proactively remove legacy libc++.so / liblzma.so unversioned shadows inside sysrootDir.
        // Android /system/lib64/{libc++.so,liblzma.so} must never be shadowed; liblzma.so.5 remains intact.
        QUARANTINED_SYSROOT_SHADOW_SOS.forEach { shadowName ->
            runCatching {
                val shadowFile = File(sysrootDir, shadowName)
                if (shadowFile.exists() || Files.isSymbolicLink(shadowFile.toPath())) {
                    Files.deleteIfExists(shadowFile.toPath())
                }
            }
        }
        val hasLibGl = File(sysrootDir, "libGL.so.1").let { it.exists() && it.length() > 0L }
        if (!hasLibGl) {
            sysrootDir.listFiles()?.forEach { entry ->
                if (entry.name.startsWith("libgstgl-1.0.so", ignoreCase = true)) {
                    runCatching { Files.deleteIfExists(entry.toPath()) }
                }
            }
        }
        val installedLibFiles = sysrootDir.listFiles()?.toList().orEmpty()
        symlinks.forEach { (symName, baseSoName) ->
            val symFile = File(sysrootDir, symName)
            val baseFile = File(sysrootDir, baseSoName)
            val symValid = symFile.exists() && symFile.length() > 0L
            if (!symValid) {
                val resolvedTarget = when {
                    baseFile.let { it.exists() && it.length() > 0L } -> baseSoName
                    else -> installedLibFiles.firstOrNull {
                        it.isFile && it.length() > 0L && (it.name.startsWith("$symName.") || it.name.startsWith("$baseSoName."))
                    }?.name
                }
                if (resolvedTarget != null) {
                    if (symFile.exists() || Files.isSymbolicLink(symFile.toPath())) {
                        runCatching { symFile.delete() }
                    }
                    createRelativeSymlinkOrCopy(symFile, resolvedTarget, sysrootDir)
                }
            }
            // Ensure unversioned base name (e.g. libgcrypt.so) also exists when versioned .so.N is present
            val baseValid = baseFile.exists() && baseFile.length() > 0L
            if (!baseValid) {
                val versionedTarget = when {
                    symFile.let { it.exists() && it.length() > 0L } -> symName
                    else -> installedLibFiles.firstOrNull {
                        it.isFile && it.length() > 0L && it.name.startsWith("$baseSoName.")
                    }?.name
                }
                if (versionedTarget != null) {
                    if (baseFile.exists() || Files.isSymbolicLink(baseFile.toPath())) {
                        runCatching { baseFile.delete() }
                    }
                    createRelativeSymlinkOrCopy(baseFile, versionedTarget, sysrootDir)
                }
            }
        }
    }

    /**
     * Fetches ONLY specific missing Termux `aarch64` packages (e.g., `libgcrypt`, `libgpg-error`,
     * `libxxf86vm`, `libxshmfence`, `libxml2`) into an existing `bionic_arm64_sysroot/usr/lib/`.
     */
    fun ensureSpecificTermuxBionicPackages(
        filesDir: File,
        packages: List<String>,
        onProgress: (String) -> Unit = {}
    ): Result<Int> = runCatching {
        if (packages.isEmpty()) return@runCatching 0
        val sysrootBase = File(filesDir, "bionic_arm64_sysroot").apply { mkdirs() }
        val sysrootDir = File(sysrootBase, "usr/lib").apply { mkdirs() }
        val cacheDir = File(filesDir.parentFile ?: filesDir, "cache").apply { mkdirs() }
        val pkgToFilename = resolveTermuxPackageFilenames(packages.toSet(), onProgress, cacheDir)
        val ordered = packages.mapNotNull { pkg -> pkgToFilename[pkg]?.let { pkg to it } }
        if (ordered.isEmpty()) return@runCatching 0

        val tmpDir = File(sysrootBase, ".deb_patch_cache").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        var extracted = 0
        try {
            ordered.forEachIndexed { idx, (pkgName, relFilename) ->
                onProgress("Installing missing Bionic package $pkgName (${idx + 1}/${ordered.size})...")
                val url = "https://packages-cf.termux.dev/apt/termux-main/" + relFilename.trimStart('/')
                val debFile = File(tmpDir, "$pkgName.deb")
                val stageDir = File(tmpDir, "stage_$pkgName")
                try {
                    ResumableHttpDownloader.download(
                        url = url,
                        targetFile = debFile,
                        notificationTitle = "SnapVM Bionic: $pkgName",
                        resumeIfPossible = true
                    ).getOrThrow()
                    stageDir.mkdirs()
                    val diag = unpackDebDataWithDiagnostics(debFile, stageDir)
                    if (diag.extractedFileCount > 0) {
                        val stageRootPath = stageDir.toPath().toAbsolutePath().normalize()
                        val libEntries = mutableListOf<Triple<File, Boolean, String>>()
                        stageDir.walkTopDown().forEach { entry ->
                            val entryPath = entry.toPath()
                            val isSymlink = Files.isSymbolicLink(entryPath)
                            if (!isSymlink && !entry.isFile) return@forEach
                            val relNormalized = runCatching {
                                "/" + stageRootPath.relativize(entryPath.toAbsolutePath().normalize()).toString().replace('\\', '/').trimStart('/')
                            }.getOrDefault("/" + entry.name)
                            if (!relNormalized.contains("/usr/lib/")) return@forEach
                            val name = entry.name
                            if (name in QUARANTINED_SYSROOT_SHADOW_SOS) return@forEach
                            if (!name.endsWith(".so") && !name.contains(".so.")) return@forEach
                            libEntries.add(Triple(entry, isSymlink, name))
                        }
                        libEntries.asSequence().filter { !it.second && it.first.length() > 0L }.forEach { (entry, _, name) ->
                            val dest = File(sysrootDir, name)
                            runCatching { Files.deleteIfExists(dest.toPath()) }
                            entry.copyTo(dest, overwrite = true)
                            runCatching { dest.setReadable(true, false); dest.setExecutable(true, false) }
                            extracted++
                        }
                        libEntries.asSequence().filter { it.second }.forEach { (entry, _, name) ->
                            val dest = File(sysrootDir, name)
                            val rawTarget = runCatching { Files.readSymbolicLink(entry.toPath()).toString() }.getOrNull()
                            if (!rawTarget.isNullOrBlank()) {
                                val cleanTarget = File(rawTarget).name
                                val destIsRealFile = !Files.isSymbolicLink(dest.toPath()) && dest.isFile && dest.length() > 0L
                                if (cleanTarget.isNotBlank() && cleanTarget != name && !destIsRealFile) {
                                    runCatching { Files.deleteIfExists(dest.toPath()) }
                                    createRelativeSymlinkOrCopy(dest, cleanTarget, sysrootDir)
                                    extracted++
                                }
                            }
                        }
                    }
                } finally {
                    runCatching { debFile.delete() }
                    runCatching { stageDir.deleteRecursively() }
                }
            }
        } finally {
            runCatching { tmpDir.deleteRecursively() }
        }
        ensureBionicVersionedSymlinks(sysrootDir)
        WineRuntimeDoctor.quarantineGstGlIfNoLibGl(filesDir)
        WineRuntimeDoctor.ensureMachineId(filesDir)
        extracted
    }

    /**
     * Repairs `libexpat.so.1` and `libfontconfig.so.1` inside `bionic_arm64_sysroot/usr/lib/`
     * AND symlinks versioned SONAME aliases for all pre-bundled 16KB-aligned Bionic `.so` libraries
     * in `nativeLibraryDir` (X11 extensions, GnuTLS, OpenSSL, PulseAudio, ALSA, DRM, DBus, GStreamer,
     * SDL2, Android shmem, zlib/zstd/lzma/bz2, libjpeg/libtiff/libwebp, glib) without touching `jniLibs/`.
     */
    fun repairBionicExpatAndFontconfigLinks(filesDir: File, nativeLibraryDir: String): Boolean {
        val sysLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        if (nativeLibraryDir.isBlank()) return false
        val nativeDir = File(nativeLibraryDir)
        if (!nativeDir.isDirectory) return false

        var repaired = false
        // 1. Force-replace Termux's broken libexpat (getentropy) and libfontconfig with our bundled 16KB Bionic builds
        //    only when missing or pointing at a different target (avoid deleting valid symlinks on repeat launches).
        val nativeExpat = File(nativeDir, "libexpat_1.so")
        if (nativeExpat.isFile && nativeExpat.length() > 4096L) {
            val expatAliases = listOf("libexpat.so.1", "libexpat.so")
            val expatAlreadyValid = expatAliases.all { alias ->
                val p = File(sysLibDir, alias).toPath()
                runCatching { Files.isSymbolicLink(p) && Files.readSymbolicLink(p).toString() == nativeExpat.absolutePath }.getOrDefault(false)
            }
            if (!expatAlreadyValid) {
                sysLibDir.listFiles()?.forEach { f ->
                    if (f.name == "libexpat.so" || f.name.startsWith("libexpat.so.")) {
                        val isAlreadyCurrent = runCatching {
                            Files.isSymbolicLink(f.toPath()) && Files.readSymbolicLink(f.toPath()).toString() == nativeExpat.absolutePath
                        }.getOrDefault(false)
                        if (!isAlreadyCurrent) {
                            runCatching { Files.deleteIfExists(f.toPath()) }
                        }
                    }
                }
                for (alias in expatAliases) {
                    val linkFile = File(sysLibDir, alias)
                    val isAlreadyCurrent = runCatching {
                        Files.isSymbolicLink(linkFile.toPath()) && Files.readSymbolicLink(linkFile.toPath()).toString() == nativeExpat.absolutePath
                    }.getOrDefault(false)
                    if (!isAlreadyCurrent && createAbsoluteSymlinkOrCopy(linkFile, nativeExpat)) {
                        repaired = true
                    }
                }
            }
        }

        val nativeFontconfig = File(nativeDir, "libfontconfig.so")
        val nativeFreetype = File(nativeDir, "libfreetype.so")
        if (nativeFontconfig.isFile && nativeFontconfig.length() > 4096L &&
            nativeFreetype.isFile && nativeFreetype.length() > 4096L
        ) {
            val fcAliases = listOf("libfontconfig.so.1", "libfontconfig.so")
            val fcAlreadyValid = fcAliases.all { alias ->
                val p = File(sysLibDir, alias).toPath()
                runCatching { Files.isSymbolicLink(p) && Files.readSymbolicLink(p).toString() == nativeFontconfig.absolutePath }.getOrDefault(false)
            }
            if (!fcAlreadyValid) {
                sysLibDir.listFiles()?.forEach { f ->
                    if (f.name == "libfontconfig.so" || f.name.startsWith("libfontconfig.so.")) {
                        val isAlreadyCurrent = runCatching {
                            Files.isSymbolicLink(f.toPath()) && Files.readSymbolicLink(f.toPath()).toString() == nativeFontconfig.absolutePath
                        }.getOrDefault(false)
                        if (!isAlreadyCurrent) {
                            runCatching { Files.deleteIfExists(f.toPath()) }
                        }
                    }
                }
                for (alias in fcAliases) {
                    val linkFile = File(sysLibDir, alias)
                    val isAlreadyCurrent = runCatching {
                        Files.isSymbolicLink(linkFile.toPath()) && Files.readSymbolicLink(linkFile.toPath()).toString() == nativeFontconfig.absolutePath
                    }.getOrDefault(false)
                    if (!isAlreadyCurrent && createAbsoluteSymlinkOrCopy(linkFile, nativeFontconfig)) {
                        repaired = true
                    }
                }
            }
        }

        // 2. Expose versioned SONAME aliases for all bundled 16KB-aligned nativeLibraryDir libraries
        //    so Box64 & Bionic Proton find X11 extensions, GnuTLS, OpenSSL, Pulse/ALSA, DRM, DBus, etc. immediately!
        val bundledAliasMap = listOf(
            "libX11.so" to listOf("libX11.so.6", "libX11.so"),
            "libX11-xcb.so" to listOf("libX11-xcb.so.1", "libX11-xcb.so"),
            "libXext.so" to listOf("libXext.so.6", "libXext.so"),
            "libXrender.so" to listOf("libXrender.so.1", "libXrender.so"),
            "libXrandr.so" to listOf("libXrandr.so.2", "libXrandr.so"),
            "libXcursor.so" to listOf("libXcursor.so.1", "libXcursor.so"),
            "libXi.so" to listOf("libXi.so.6", "libXi.so"),
            "libXfixes.so" to listOf("libXfixes.so.3", "libXfixes.so"),
            "libXcomposite.so" to listOf("libXcomposite.so.1", "libXcomposite.so"),
            "libXdamage.so" to listOf("libXdamage.so.1", "libXdamage.so"),
            "libXinerama.so" to listOf("libXinerama.so.1", "libXinerama.so"),
            "libXss.so" to listOf("libXss.so.1", "libXss.so"),
            "libXau.so" to listOf("libXau.so.6", "libXau.so"),
            "libXdmcp.so" to listOf("libXdmcp.so.6", "libXdmcp.so"),
            "libxcb.so" to listOf("libxcb.so.1", "libxcb.so"),
            "libxcb-shm.so" to listOf("libxcb-shm.so.0", "libxcb-shm.so"),
            "libxcb-render.so" to listOf("libxcb-render.so.0", "libxcb-render.so"),
            "libxkbcommon.so" to listOf("libxkbcommon.so.0", "libxkbcommon.so"),
            "libfreetype.so" to listOf("libfreetype.so.6", "libfreetype.so"),
            "libpng16.so" to listOf("libpng16.so.16", "libpng16.so"),
            "libharfbuzz.so" to listOf("libharfbuzz.so.0", "libharfbuzz.so"),
            "libjpeg_8.so" to listOf("libjpeg.so.8", "libjpeg.so.62", "libjpeg.so"),
            "libtiff.so" to listOf("libtiff.so.6", "libtiff.so.5", "libtiff.so"),
            "libwebp.so" to listOf("libwebp.so.7", "libwebp.so"),
            "libz_termux.so" to listOf("libz.so.1", "libz.so"),
            "libzstd_1.so" to listOf("libzstd.so.1", "libzstd.so"),
            "libbz2_1_0.so" to listOf("libbz2.so.1.0", "libbz2.so.1", "libbz2.so"),
            "liblzma_5.so" to listOf("liblzma.so.5"),
            "libbrotlidec.so" to listOf("libbrotlidec.so.1", "libbrotlidec.so"),
            "libbrotlicommon.so" to listOf("libbrotlicommon.so.1", "libbrotlicommon.so"),
            "libgnutls.so" to listOf("libgnutls.so.30", "libgnutls.so"),
            "libgmp.so" to listOf("libgmp.so.10", "libgmp.so"),
            "libnettle_8.so" to listOf("libnettle.so.8", "libnettle.so"),
            "libhogweed_6.so" to listOf("libhogweed.so.6", "libhogweed.so"),
            "libtasn1.so" to listOf("libtasn1.so.6", "libtasn1.so"),
            "libp11-kit.so" to listOf("libp11-kit.so.0", "libp11-kit.so"),
            "libidn2.so" to listOf("libidn2.so.0", "libidn2.so"),
            "libunistring.so" to listOf("libunistring.so.5", "libunistring.so"),
            "libcrypto_3.so" to listOf("libcrypto.so.3", "libcrypto.so"),
            "libssl_3.so" to listOf("libssl.so.3", "libssl.so"),
            "libpulse.so" to listOf("libpulse.so.0", "libpulse.so"),
            "libpulse-simple.so" to listOf("libpulse-simple.so.0", "libpulse-simple.so"),
            "libasound.so" to listOf("libasound.so.2", "libasound.so"),
            "libsndfile.so" to listOf("libsndfile.so.1", "libsndfile.so"),
            "libFLAC.so" to listOf("libFLAC.so.12", "libFLAC.so"),
            "libogg.so" to listOf("libogg.so.0", "libogg.so"),
            "libvorbis.so" to listOf("libvorbis.so.0", "libvorbis.so"),
            "libopus.so" to listOf("libopus.so.0", "libopus.so"),
            "libdbus-1.so" to listOf("libdbus-1.so.3", "libdbus-1.so"),
            "libdrm.so" to listOf("libdrm.so.2", "libdrm.so"),
            "libgbm.so" to listOf("libgbm.so.1", "libgbm.so"),
            "libusb-1.0.so" to listOf("libusb-1.0.so.0", "libusb-1.0.so"),
            "libcurl.so" to listOf("libcurl.so.4", "libcurl.so"),
            "libglib-2.0_0.so" to listOf("libglib-2.0.so.0", "libglib-2.0.so"),
            "libgobject-2.0_0.so" to listOf("libgobject-2.0.so.0", "libgobject-2.0.so"),
            "libgio-2.0_0.so" to listOf("libgio-2.0.so.0", "libgio-2.0.so"),
            "libgmodule-2.0_0.so" to listOf("libgmodule-2.0.so.0", "libgmodule-2.0.so"),
            "libffi.so" to listOf("libffi.so.8", "libffi.so"),
            "libpcre2-8.so" to listOf("libpcre2-8.so.0", "libpcre2-8.so"),
            "libiconv.so" to listOf("libiconv.so.2", "libiconv.so"),
            "libSDL2-2.0.so" to listOf("libSDL2-2.0.so.0", "libSDL2.so"),
            "libgstreamer-1.0.so" to listOf("libgstreamer-1.0.so.0", "libgstreamer-1.0.so"),
            "libgstbase-1.0.so" to listOf("libgstbase-1.0.so.0", "libgstbase-1.0.so"),
            "libgstapp-1.0.so" to listOf("libgstapp-1.0.so.0", "libgstapp-1.0.so"),
            "libgstvideo-1.0.so" to listOf("libgstvideo-1.0.so.0", "libgstvideo-1.0.so"),
            "libgstallocators-1.0.so" to listOf("libgstallocators-1.0.so.0", "libgstallocators-1.0.so"),
            "libexpat_1.so" to listOf("libexpat.so.1", "libexpat.so"),
            "libandroid-shmem.so" to listOf("libandroid-shmem.so", "libandroid-sysvshm.so"),
            "libandroid-sysv-semaphore.so" to listOf("libandroid-sysv-semaphore.so"),
            "libandroid-execinfo.so" to listOf("libandroid-execinfo.so"),
            "libandroid-support.so" to listOf("libandroid-support.so"),
            "libepoxy.so" to listOf("libepoxy.so.0", "libepoxy.so"),
            "libelf_1.so" to listOf("libelf.so.1", "libelf.so"),
            "libdw_1.so" to listOf("libdw.so.1", "libdw.so"),
            "libwayland-client.so" to listOf("libwayland-client.so.0", "libwayland-client.so"),
            "libwayland-cursor.so" to listOf("libwayland-cursor.so.0", "libwayland-cursor.so"),
            "libwayland-egl.so" to listOf("libwayland-egl.so.1", "libwayland-egl.so"),
            "libdecor-0.so" to listOf("libdecor-0.so.0", "libdecor-0.so"),
            "liborc-0.4.so" to listOf("liborc-0.4.so.0", "liborc-0.4.so"),
            "libmpg123.so" to listOf("libmpg123.so.0", "libmpg123.so"),
            "libmp3lame.so" to listOf("libmp3lame.so.0", "libmp3lame.so"),
            "libvorbisenc.so" to listOf("libvorbisenc.so.2", "libvorbisenc.so"),
            "libsamplerate.so" to listOf("libsamplerate.so.0", "libsamplerate.so"),
            "libpulsecommon-17.0.so" to listOf("libpulsecommon-17.0.so"),
            "libpixman-1.so" to listOf("libpixman-1.so.0", "libpixman-1.so"),
            "libcairo_2.so" to listOf("libcairo.so.2", "libcairo.so"),
            "libfribidi.so" to listOf("libfribidi.so.0", "libfribidi.so"),
            "libgraphite2.so" to listOf("libgraphite2.so.3", "libgraphite2.so"),
            "liblz4.so" to listOf("liblz4.so.1", "liblz4.so"),
            "liblzo2.so" to listOf("liblzo2.so.2", "liblzo2.so"),
            "libnghttp2.so" to listOf("libnghttp2.so.14", "libnghttp2.so"),
            "libssh2.so" to listOf("libssh2.so.1", "libssh2.so"),
            "libssh.so" to listOf("libssh.so.4", "libssh.so"),
            "libncursesw_6.so" to listOf("libncursesw.so.6", "libncursesw.so"),
            "libdav1d.so" to listOf("libdav1d.so.7", "libdav1d.so"),
            "libaom.so" to listOf("libaom.so.3", "libaom.so"),
            "libavif.so" to listOf("libavif.so.16", "libavif.so"),
            "libSDL2_image-2.0_0.so" to listOf("libSDL2_image-2.0.so.0", "libSDL2_image.so"),
            "libc++_shared.so" to listOf("libc++_shared.so"),
            "libSvtAv1Enc.so" to listOf("libSvtAv1Enc.so.2", "libSvtAv1Enc.so.3", "libSvtAv1Enc.so"),
            "librav1e.so" to listOf("librav1e.so.0", "librav1e.so"),
            "libjxl.so" to listOf("libjxl.so.0.11", "libjxl.so.0", "libjxl.so"),
            "libjxl_cms.so" to listOf("libjxl_cms.so.0.11", "libjxl_cms.so.0", "libjxl_cms.so"),
            "libhwy.so" to listOf("libhwy.so.1", "libhwy.so"),
            "libwebpdemux.so" to listOf("libwebpdemux.so.2", "libwebpdemux.so"),
            "libsharpyuv.so" to listOf("libsharpyuv.so.0", "libsharpyuv.so"),
            "libbrotlienc.so" to listOf("libbrotlienc.so.1", "libbrotlienc.so"),
            "libnghttp3.so" to listOf("libnghttp3.so.9", "libnghttp3.so"),
            "libngtcp2.so" to listOf("libngtcp2.so.16", "libngtcp2.so"),
            "libngtcp2_crypto_ossl.so" to listOf("libngtcp2_crypto_ossl.so.0", "libngtcp2_crypto_ossl.so"),
            "libsasl2.so" to listOf("libsasl2.so.3", "libsasl2.so"),
            "libjack_0.so" to listOf("libjack.so.0", "libjack.so"),
            "libatk-1.0_0.so" to listOf("libatk-1.0.so.0", "libatk-1.0.so"),
            "libcairo-gobject_2.so" to listOf("libcairo-gobject.so.2", "libcairo-gobject.so"),
            "libgdk-3_0.so" to listOf("libgdk-3.so.0", "libgdk-3.so"),
            "libgdk_pixbuf-2.0_0.so" to listOf("libgdk_pixbuf-2.0.so.0", "libgdk_pixbuf-2.0.so"),
            "libgtk-3_0.so" to listOf("libgtk-3.so.0", "libgtk-3.so"),
            "libpango-1.0_0.so" to listOf("libpango-1.0.so.0", "libpango-1.0.so"),
            "libpangocairo-1.0_0.so" to listOf("libpangocairo-1.0.so.0", "libpangocairo-1.0.so"),
            "libpangoft2-1.0_0.so" to listOf("libpangoft2-1.0.so.0", "libpangoft2-1.0.so"),
            "libdb-18.1.so" to listOf("libdb-18.1.so", "libdb.so"),
            "libargp.so" to listOf("libargp.so"),
            "libfdt.so" to listOf("libfdt.so.1", "libfdt.so"),
            "libslirp.so" to listOf("libslirp.so.0", "libslirp.so"),
            "libspice-server.so" to listOf("libspice-server.so.1", "libspice-server.so"),
            "libusbredirparser.so" to listOf("libusbredirparser.so.1", "libusbredirparser.so"),
            "libvirglrenderer.so" to listOf("libvirglrenderer.so.1", "libvirglrenderer.so"),
            // Keep libc++_shared.so for Termux/Bionic .so deps; NEVER create a libc++.so shadow of /system/lib64/libc++.so.
            "libc++_shared.so" to listOf("libc++_shared.so"),
            "libtalloc.so" to listOf("libtalloc.so.2", "libtalloc.so"),
            "libcom_err.so" to listOf("libcom_err.so.3", "libcom_err.so"),
            "libkrb5support.so" to listOf("libkrb5support.so.0", "libkrb5support.so"),
            "libk5crypto.so" to listOf("libk5crypto.so.3", "libk5crypto.so"),
            "libkrb5.so" to listOf("libkrb5.so.3", "libkrb5.so"),
            "libgssapi_krb5.so" to listOf("libgssapi_krb5.so.2", "libgssapi_krb5.so"),
            "libverto.so" to listOf("libverto.so.0", "libverto.so"),
            "libXxf86vm.so" to listOf("libXxf86vm.so.1", "libXxf86vm.so"),
            "libandroid-glob.so" to listOf("libandroid-glob.so"),
            "libandroid-posix-semaphore.so" to listOf("libandroid-posix-semaphore.so"),
            "libandroid-selinux.so" to listOf("libandroid-selinux.so"),
            "libresolv_wrapper.so" to listOf("libresolv_wrapper.so"),
            "libopenal.so" to listOf("libopenal.so.1", "libopenal.so"),
            "libFLAC.so" to listOf("libFLAC.so.14", "libFLAC.so.12", "libFLAC.so"),
            "libvorbisfile.so" to listOf("libvorbisfile.so.3", "libvorbisfile.so"),
            "libudev.so" to listOf("libudev.so.1", "libudev.so.0", "libudev.so"),
            "libpcap.so" to listOf("libpcap.so.1", "libpcap.so"),
            "libOpenCL.so" to listOf("libOpenCL.so.1", "libOpenCL.so"),
            "libldap.so" to listOf("libldap.so.2", "libldap.so"),
            "liblber.so" to listOf("liblber.so.2", "liblber.so"),
            "libssl_4.so" to listOf("libssl.so.4"),
            "libbusybox.so" to listOf("libbusybox.so.1.38.0"),
            "libcrypto_4.so" to listOf("libcrypto.so.4"),
            "libEGL_angle.so" to listOf("libEGL_angle.so"),
            "libGLESv1_CM_angle.so" to listOf("libGLESv1_CM_angle.so"),
            "libGLESv2_angle.so" to listOf("libGLESv2_angle.so"),
            "libfeature_support_angle.so" to listOf("libfeature_support_angle.so"),
            "libvulkan_loader_generic.so" to listOf("libvulkan.so.1"),
            "libvulkan_wrapper.so" to listOf("libvulkan_wrapper.so"),
            "libadrenotools.so" to listOf("libadrenotools.so"),
            "libhook_impl.so" to listOf("libhook_impl.so"),
            "libfile_redirect_hook.so" to listOf("libfile_redirect_hook.so"),
            "libgsl_alloc_hook.so" to listOf("libgsl_alloc_hook.so"),
            "libmain_hook.so" to listOf("libmain_hook.so"),
            "libdrm_freedreno.so" to listOf("libdrm_freedreno.so.1", "libdrm_freedreno.so"),
            "libxkbcommon.so" to listOf("libxkbcommon.so.0", "libxkbcommon.so"),
            "libxkbcommon-x11.so" to listOf("libxkbcommon-x11.so.0", "libxkbcommon-x11.so"),
            "libxshmfence.so" to listOf("libxshmfence.so.1", "libxshmfence.so"),
            "libXtst.so" to listOf("libXtst.so.6", "libXtst.so"),
            "libxcb-dri3.so" to listOf("libxcb-dri3.so.0", "libxcb-dri3.so"),
            "libxcb-present.so" to listOf("libxcb-present.so.0", "libxcb-present.so"),
            "libxcb-sync.so" to listOf("libxcb-sync.so.1", "libxcb-sync.so"),
            "libxcb-randr.so" to listOf("libxcb-randr.so.0", "libxcb-randr.so"),
            "libxcb-xfixes.so" to listOf("libxcb-xfixes.so.0", "libxcb-xfixes.so"),
            "libxcb-glx.so" to listOf("libxcb-glx.so.0", "libxcb-glx.so"),
            "libxcb-icccm.so" to listOf("libxcb-icccm.so.4", "libxcb-icccm.so"),
            "libxcb-ewmh.so" to listOf("libxcb-ewmh.so.2", "libxcb-ewmh.so"),
            "libxcb-image.so" to listOf("libxcb-image.so.0", "libxcb-image.so"),
            "libxcb-keysyms.so" to listOf("libxcb-keysyms.so.1", "libxcb-keysyms.so"),
            "libxcb-render-util.so" to listOf("libxcb-render-util.so.0", "libxcb-render-util.so"),
            "libxcb-util.so" to listOf("libxcb-util.so.1", "libxcb-util.so"),
            "libxcb-cursor.so" to listOf("libxcb-cursor.so.0", "libxcb-cursor.so"),
            "libxcb-xkb.so" to listOf("libxcb-xkb.so.1", "libxcb-xkb.so"),
            "libxcb-shape.so" to listOf("libxcb-shape.so.0", "libxcb-shape.so"),
            "libxcb-xinerama.so" to listOf("libxcb-xinerama.so.0", "libxcb-xinerama.so"),
            "libxcb-xinput.so" to listOf("libxcb-xinput.so.0", "libxcb-xinput.so"),
            "libxcb-damage.so" to listOf("libxcb-damage.so.0", "libxcb-damage.so"),
            "libxcb-composite.so" to listOf("libxcb-composite.so.0", "libxcb-composite.so"),
            "libxcb-dri2.so" to listOf("libxcb-dri2.so.0", "libxcb-dri2.so"),
            "libxcb-xf86dri.so" to listOf("libxcb-xf86dri.so.0", "libxcb-xf86dri.so"),
            "libxcb-dbe.so" to listOf("libxcb-dbe.so.0", "libxcb-dbe.so"),
            "libxcb-dpms.so" to listOf("libxcb-dpms.so.0", "libxcb-dpms.so"),
            "libxcb-res.so" to listOf("libxcb-res.so.0", "libxcb-res.so"),
            "libxcb-record.so" to listOf("libxcb-record.so.0", "libxcb-record.so"),
            "libxcb-screensaver.so" to listOf("libxcb-screensaver.so.0", "libxcb-screensaver.so"),
            "libxcb-xtest.so" to listOf("libxcb-xtest.so.0", "libxcb-xtest.so"),
            "libxcb-xv.so" to listOf("libxcb-xv.so.0", "libxcb-xv.so"),
            "libxcb-xvmc.so" to listOf("libxcb-xvmc.so.0", "libxcb-xvmc.so"),
            "libjson-glib-1.0.so" to listOf("libjson-glib-1.0.so"),
            "libseccomp.so" to listOf("libseccomp.so"),
            "libtpms.so" to listOf("libtpms.so"),
            "libswtpm_libtpms.so" to listOf("libswtpm_libtpms.so"),
            "libcapstone.so" to listOf("libcapstone.so")
        )
        QUARANTINED_SYSROOT_SHADOW_SOS.forEach { shadowName ->
            runCatching {
                val shadowFile = File(sysLibDir, shadowName)
                if (shadowFile.exists() || Files.isSymbolicLink(shadowFile.toPath())) {
                    Files.deleteIfExists(shadowFile.toPath())
                }
            }
        }
        for ((nativeName, aliases) in bundledAliasMap) {
            val nativeFile = File(nativeDir, nativeName)
            if (!nativeFile.isFile || nativeFile.length() < 1024L) continue
            for (alias in aliases) {
                val linkFile = File(sysLibDir, alias)
                val linkPath = linkFile.toPath()
                val isSym = runCatching { Files.isSymbolicLink(linkPath) }.getOrDefault(false)
                val symTarget = if (isSym) runCatching { Files.readSymbolicLink(linkPath).toString() }.getOrNull() else null
                val staleDataAppSym = isSym && symTarget != null &&
                    symTarget.startsWith("/data/app/") && symTarget != nativeFile.absolutePath
                val forceRefreshPngZlib = (nativeName == "libpng16.so" || nativeName == "libz_termux.so") &&
                    (!isSym || symTarget != nativeFile.absolutePath)
                val existingValidElf = !staleDataAppSym && !forceRefreshPngZlib &&
                    linkFile.isFile && linkFile.length() >= 1024L && WineEngineFutureGuard.isValidElfMagic(linkFile)
                if (!existingValidElf) {
                    if (forceRefreshPngZlib || staleDataAppSym) {
                        runCatching { Files.deleteIfExists(linkPath) }
                    }
                    if (createAbsoluteSymlinkOrCopy(linkFile, nativeFile)) {
                        repaired = true
                    }
                }
            }
        }
        val sysvX11Report = ensureAndroidSysvShmAndX11Aliases(filesDir, nativeLibraryDir, wineRootfs = null)
        if (sysvX11Report.createdAliases.isNotEmpty() || sysvX11Report.sysvShmProvisioned) {
            repaired = true
        }
        ensureBionicVersionedSymlinks(sysLibDir)
        if (WineRuntimeDoctor.quarantineGstGlIfNoLibGl(filesDir).isNotEmpty()) {
            repaired = true
        }
        WineRuntimeDoctor.ensureMachineId(filesDir)
        return repaired
    }

    data class SysvShmAndX11AliasReport(
        val sysvShmSourcePath: String?,
        val sysvShmValidated: Boolean,
        val sysvShmProvisioned: Boolean,
        val sysvShmValidationNote: String,
        val createdAliases: List<String>,
        val logLine: String
    )

    private val X11_BIDIRECTIONAL_SONAME_PAIRS: List<Pair<String, String>> = listOf(
        "libX11.so.6" to "libX11.so",
        "libX11-xcb.so.1" to "libX11-xcb.so",
        "libXext.so.6" to "libXext.so",
        "libXrandr.so.2" to "libXrandr.so",
        "libXfixes.so.3" to "libXfixes.so",
        "libXcursor.so.1" to "libXcursor.so",
        "libXi.so.6" to "libXi.so",
        "libxcb.so.1" to "libxcb.so",
        "libxcb-shm.so.0" to "libxcb-shm.so",
        "libxcb-render.so.0" to "libxcb-render.so",
        "libXrender.so.1" to "libXrender.so",
        "libXau.so.6" to "libXau.so",
        "libXdmcp.so.6" to "libXdmcp.so"
    )

    /**
     * Provisions `libandroid-sysvshm.so` (verified ARM64 16 KB + `shmget/shmat/shmdt/shmctl` exports)
     * in `bionic_arm64_sysroot/usr/lib` from existing sysroot, active Wine runtime `lib/`, or
     * read-only `nativeLibraryDir` (never modifying `jniLibs/`), and ensures bidirectional X11
     * versioned/unversioned SONAME aliases exist across sysroot and active runtime `lib/`.
     */
    fun ensureAndroidSysvShmAndX11Aliases(
        filesDir: File,
        nativeLibraryDir: String,
        wineRootfs: File? = null
    ): SysvShmAndX11AliasReport {
        val sysLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        val createdAliases = mutableListOf<String>()

        val shmCandidates = buildList {
            // 1. Existing sysroot libraries
            add(File(sysLibDir, "libandroid-sysvshm.so"))
            add(File(sysLibDir, "libandroid-shmem.so"))
            // 2. Active Wine runtime lib/ and lib64/
            if (wineRootfs != null && wineRootfs.isDirectory) {
                add(File(wineRootfs, "lib/libandroid-sysvshm.so"))
                add(File(wineRootfs, "lib/libandroid-shmem.so"))
                add(File(wineRootfs, "lib64/libandroid-sysvshm.so"))
                add(File(wineRootfs, "lib64/libandroid-shmem.so"))
            }
            // 3. Read-only nativeLibraryDir (APK jniLibs)
            if (nativeLibraryDir.isNotBlank()) {
                val nativeDir = File(nativeLibraryDir)
                add(File(nativeDir, "libandroid-sysvshm.so"))
                add(File(nativeDir, "libandroid-shmem.so"))
            }
        }.filter { it.exists() && it.length() > 0L }

        var chosenSource: File? = null
        var chosenValidation: ElfSoInspector.SysvShmValidationResult? = null
        for (cand in shmCandidates) {
            val validation = ElfSoInspector.verifySysvShmLibrary(cand)
            if (validation.isValid) {
                chosenSource = cand
                chosenValidation = validation
                break
            } else if (chosenSource == null && validation.isArm64Bionic && validation.is16KbAligned) {
                chosenSource = cand
                chosenValidation = validation
            }
        }

        var sysvProvisioned = false
        val targetSysv = File(sysLibDir, "libandroid-sysvshm.so")
        val targetShmem = File(sysLibDir, "libandroid-shmem.so")
        if (chosenSource != null) {
            val sourceCanon = runCatching { chosenSource.canonicalPath }.getOrDefault(chosenSource.absolutePath)
            val sourceInsideSysLib = chosenSource.parentFile?.let {
                runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) ==
                    runCatching { sysLibDir.canonicalPath }.getOrDefault(sysLibDir.absolutePath)
            } == true

            fun provisionTarget(dest: File) {
                val destCanon = if (dest.exists()) runCatching { dest.canonicalPath }.getOrDefault(dest.absolutePath) else ""
                if (dest.exists() && dest.length() > 0L && destCanon == sourceCanon) return
                if (!dest.exists() || dest.length() == 0L) {
                    val ok = if (sourceInsideSysLib) {
                        runCatching { Files.deleteIfExists(dest.toPath()) }
                        createRelativeSymlinkOrCopy(dest, chosenSource.name, sysLibDir)
                        dest.exists() && dest.length() > 0L
                    } else {
                        createAbsoluteSymlinkOrCopy(dest, chosenSource)
                    }
                    if (ok) {
                        sysvProvisioned = true
                        createdAliases.add("${sysLibDir.name}/${dest.name}->${chosenSource.name}")
                    }
                }
            }

            provisionTarget(targetShmem)
            provisionTarget(targetSysv)
        }

        // Bidirectional X11 SONAME aliasing in sysroot AND active Wine runtime lib/
        val aliasDirs = buildList {
            add(sysLibDir)
            if (wineRootfs != null && wineRootfs.isDirectory) {
                File(wineRootfs, "lib").takeIf { it.isDirectory }?.let { add(it) }
                File(wineRootfs, "lib64").takeIf { it.isDirectory }?.let { add(it) }
                File(wineRootfs, "usr/lib").takeIf { it.isDirectory }?.let { add(it) }
                File(wineRootfs, "lib/wine/bionic_proton_11_arm64ec/lib").takeIf { it.isDirectory }?.let { add(it) }
            }
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        for (dir in aliasDirs) {
            for ((versioned, unversioned) in X11_BIDIRECTIONAL_SONAME_PAIRS) {
                val verFile = File(dir, versioned)
                val unvFile = File(dir, unversioned)
                val verValid = verFile.exists() && verFile.length() > 0L
                val unvValid = unvFile.exists() && unvFile.length() > 0L
                if (verValid && !unvValid) {
                    if (unvFile.exists() || Files.isSymbolicLink(unvFile.toPath())) {
                        runCatching { Files.deleteIfExists(unvFile.toPath()) }
                    }
                    createRelativeSymlinkOrCopy(unvFile, versioned, dir)
                    if (unvFile.exists() && unvFile.length() > 0L) {
                        createdAliases.add("${dir.name}/$unversioned->$versioned")
                    }
                } else if (unvValid && !verValid) {
                    if (verFile.exists() || Files.isSymbolicLink(verFile.toPath())) {
                        runCatching { Files.deleteIfExists(verFile.toPath()) }
                    }
                    createRelativeSymlinkOrCopy(verFile, unversioned, dir)
                    if (verFile.exists() && verFile.length() > 0L) {
                        createdAliases.add("${dir.name}/$versioned->$unversioned")
                    }
                }
            }
        }

        val note = chosenValidation?.note ?: "No libandroid-shmem/sysvshm candidate found in sysroot, runtime, or nativeLibraryDir"
        val logLine = "[WINE-BIONIC-SHM] sysvshm=${targetSysv.exists()} (validated=${chosenValidation?.isValid == true}, source=${chosenSource?.name ?: "none"}, note=$note) | x11AliasesCreated=${createdAliases.size}"
        return SysvShmAndX11AliasReport(
            sysvShmSourcePath = chosenSource?.absolutePath,
            sysvShmValidated = chosenValidation?.isValid == true,
            sysvShmProvisioned = sysvProvisioned,
            sysvShmValidationNote = note,
            createdAliases = createdAliases,
            logLine = logLine
        )
    }

    data class WineRuntimeFileAudit(
        val bionicSoCount: Int,
        val wineUnixSoCount: Int,
        val sys32DllCount: Int,
        val syswow64DllCount: Int,
        val sys32ExeCount: Int,
        val missingSo: List<String>,
        val missingDll: List<String>,
        val missingExe: List<String>,
        val missingTermuxPackages: List<String>
    ) {
        val totalMissing: Int get() = missingSo.size + missingDll.size + missingExe.size
    }

    /**
     * Audits every critical `.so` (Bionic ARM64 + Wine x86_64-unix), `.dll`/`.drv` (system32 & syswow64),
     * and `.exe` required for a full interactive Wine desktop on Android Bionic Proton 9.0.
     */
    fun auditWineRuntimeFiles(
        filesDir: File,
        wineRootfs: File?,
        prefixDir: File
    ): WineRuntimeFileAudit {
        val sysLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        val bionicSoCount = sysLibDir.listFiles()?.count { it.name.contains(".so") } ?: 0
        val unixDirs = wineRootfs?.let { root ->
            listOf(
                File(root, "lib/wine/aarch64-unix"),
                File(root, "lib64/wine/aarch64-unix"),
                File(root, "lib/wine/x86_64-unix"),
                File(root, "lib64/wine/x86_64-unix")
            ).filter { it.isDirectory }
        }.orEmpty()
        val wineUnixSoCount = unixDirs
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.name.endsWith(".so") }
            .distinctBy { it.name }
            .size
        val sys32Dir = File(prefixDir, "drive_c/windows/system32")
        val syswow64Dir = File(prefixDir, "drive_c/windows/syswow64")
        val sys32Files = sys32Dir.listFiles()?.toList().orEmpty()
        val syswow64Files = syswow64Dir.listFiles()?.toList().orEmpty()
        val sys32DllCount = sys32Files.count {
            it.name.endsWith(".dll", ignoreCase = true) || it.name.endsWith(".drv", ignoreCase = true)
        }
        val syswow64DllCount = syswow64Files.count {
            it.name.endsWith(".dll", ignoreCase = true) || it.name.endsWith(".drv", ignoreCase = true)
        }
        val sys32ExeCount = sys32Files.count { it.name.endsWith(".exe", ignoreCase = true) }

        val missingSo = mutableListOf<String>()
        val missingTermuxPkgs = linkedSetOf<String>()
        fun hasLib(name: String): Boolean {
            val f = File(sysLibDir, name)
            return f.exists() && f.length() > 0L
        }
        val requiredBionicLibs = listOf(
            "libX11.so.6" to "libx11",
            "libXext.so.6" to "libxext",
            "libXrender.so.1" to "libxrender",
            "libXrandr.so.2" to "libxrandr",
            "libXcursor.so.1" to "libxcursor",
            "libXi.so.6" to "libxi",
            "libXfixes.so.3" to "libxfixes",
            "libXcomposite.so.1" to "libxcomposite",
            "libXinerama.so.1" to "libxinerama",
            "libXxf86vm.so.1" to "libxxf86vm",
            "libxshmfence.so.1" to "libxshmfence",
            "libfreetype.so.6" to "freetype",
            "libfontconfig.so.1" to "fontconfig",
            "libexpat.so.1" to "libexpat",
            "libpng16.so.16" to "libpng",
            "libgnutls.so.30" to null,
            "libgcrypt.so" to "libgcrypt",
            "libgpg-error.so" to "libgpg-error",
            "libuuid.so.1" to "libuuid",
            "libxml2.so.2" to "libxml2",
            "libandroid-shmem.so" to "libandroid-shmem",
            "libandroid-sysvshm.so" to "libandroid-shmem"
        )
        for ((soName, termuxPkg) in requiredBionicLibs) {
            if (!hasLib(soName)) {
                missingSo += "bionic/$soName"
                if (termuxPkg != null) missingTermuxPkgs += termuxPkg
            }
        }
        // libkrb5.so.3 links against Termux libandroid-glob.so; auto-repair it whenever krb5 is present.
        if ((hasLib("libkrb5.so.3") || hasLib("libkrb5.so")) && !hasLib("libandroid-glob.so")) {
            missingSo += "bionic/libandroid-glob.so"
            missingTermuxPkgs += "libandroid-glob"
        }
        for (wineSo in listOf(
            "ntdll.so", "win32u.so", "bcrypt.so", "secur32.so",
            "ws2_32.so", "crypt32.so", "dnsapi.so", "nsiproxy.so",
            "winevulkan.so", "opengl32.so"
        )) {
            val found = unixDirs.any { d ->
                val f = File(d, wineSo)
                f.isFile && f.length() > 0L
            }
            if (!found) {
                missingSo += "unix/$wineSo"
            }
        }
        val hasWinex11 = unixDirs.any { d ->
            listOf("winex11.so", "winex11.drv.so").any { name ->
                val f = File(d, name)
                f.isFile && f.length() > 0L
            }
        }
        if (!hasWinex11) {
            missingSo += "unix/winex11.so"
        }
        val hasHid = unixDirs.any { d ->
            val b = File(d, "winebus.so")
            val h = File(d, "winehid.so")
            (b.isFile && b.length() > 0L) || (h.isFile && h.length() > 0L)
        }
        if (!hasHid) {
            missingSo += "unix/winebus.so"
        }

        val missingDll = mutableListOf<String>()
        for (reqDll in listOf(
            "ntdll.dll", "kernel32.dll", "kernelbase.dll", "user32.dll", "gdi32.dll",
            "win32u.dll", "winex11.drv", "advapi32.dll", "shell32.dll", "shlwapi.dll",
            "ole32.dll", "oleaut32.dll", "rpcrt4.dll", "comctl32.dll", "comdlg32.dll",
            "msvcrt.dll", "ucrtbase.dll", "d3d11.dll", "d3d9.dll", "dxgi.dll",
            "opengl32.dll", "vulkan-1.dll", "winevulkan.dll", "ws2_32.dll", "bcrypt.dll", "crypt32.dll"
        )) {
            val f = File(sys32Dir, reqDll)
            if (!f.isFile || f.length() == 0L) {
                missingDll += reqDll
            }
        }

        val missingExe = mutableListOf<String>()
        if (wineRootfs == null || (WineEngineFutureGuard.resolveWineBinary(wineRootfs) == null && !File(wineRootfs, "bin/wine").exists() && !File(wineRootfs, "bin/wine64").exists())) {
            missingExe += "bin/wine"
        }
        if (wineRootfs == null || (WineEngineFutureGuard.resolveWineserverBinary(wineRootfs) == null && !File(wineRootfs, "bin/wineserver").exists())) {
            missingExe += "bin/wineserver"
        }
        for (reqExe in listOf(
            "explorer.exe", "winefile.exe", "wineboot.exe", "services.exe",
            "rundll32.exe", "cmd.exe", "notepad.exe", "regedit.exe", "taskmgr.exe", "control.exe"
        )) {
            val f = File(sys32Dir, reqExe)
            if (!f.isFile || f.length() == 0L) {
                missingExe += reqExe
            }
        }

        return WineRuntimeFileAudit(
            bionicSoCount = bionicSoCount,
            wineUnixSoCount = wineUnixSoCount,
            sys32DllCount = sys32DllCount,
            syswow64DllCount = syswow64DllCount,
            sys32ExeCount = sys32ExeCount,
            missingSo = missingSo,
            missingDll = missingDll,
            missingExe = missingExe,
            missingTermuxPackages = missingTermuxPkgs.toList()
        )
    }

    data class WineX11DriverAuditResult(
        val targetArch: String,
        val hasWindowsDrv: Boolean,
        val hasUnixSo: Boolean,
        val winex11DrvPaths: List<String>,
        val winex11SoPaths: List<String>,
        val brokenOrZeroPaths: List<String>,
        val repairedActions: List<String>,
        val missingCritical: List<String>,
        val logLine: String
    )

    /**
     * Audits `winex11.drv` (`x86_64-windows`, `aarch64-windows`, `system32`) and `winex11.so` /
     * `winex11.drv.so` (`x86_64-unix`, `aarch64-unix`, `bionic_arm64_sysroot/usr/lib`),
     * removing broken symlinks/0-byte stubs and arch-safely repairing missing driver slots from
     * compatible installed runtimes/sysroot when present.
     */
    fun auditAndRepairWineX11Driver(
        filesDir: File,
        wineRootfs: File,
        prefixDir: File? = null
    ): WineX11DriverAuditResult {
        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
        val wineMachine = wineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
        val isArm64 = wineMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64 ||
            (wineMachine == 0 && wineRootfs.name.contains("arm64", ignoreCase = true))
        val targetArch = if (isArm64) "aarch64" else "x86_64"
        val expectedElfMachine = if (isArm64) WineEngineFutureGuard.ELF_MACHINE_AARCH64 else WineEngineFutureGuard.ELF_MACHINE_X86_64

        val brokenOrZero = mutableListOf<String>()
        val repaired = mutableListOf<String>()

        fun cleanBrokenOrZero(file: File): Boolean {
            val path = file.toPath()
            val isSymlink = runCatching { Files.isSymbolicLink(path) }.getOrDefault(false)
            val brokenLink = isSymlink && !file.exists()
            val zeroFile = file.exists() && file.isFile && file.length() == 0L
            if (brokenLink || zeroFile) {
                brokenOrZero += file.absolutePath
                runCatching { Files.deleteIfExists(path) }
                return true
            }
            return false
        }

        val winRelDirs = if (isArm64) {
            listOf(
                "lib/wine/aarch64-windows",
                "lib/wine/arm64ec-windows",
                "aarch64-windows",
                "lib64/wine/aarch64-windows",
                "lib64/wine/arm64ec-windows",
                "lib/wine/x86_64-windows",
                "lib64/wine/x86_64-windows"
            )
        } else {
            listOf("lib/wine/x86_64-windows", "lib64/wine/x86_64-windows")
        }
        val unixRelDirs = if (isArm64) {
            listOf(
                "lib/wine/aarch64-unix",
                "lib/wine/arm64ec-unix",
                "lib64/wine/aarch64-unix",
                "lib64/wine/arm64ec-unix"
            )
        } else {
            listOf("lib/wine/x86_64-unix", "lib64/wine/x86_64-unix")
        }

        val sys32Drv = prefixDir?.let { File(it, "drive_c/windows/system32/winex11.drv") }
        sys32Drv?.let { cleanBrokenOrZero(it) }
        for (rel in winRelDirs) {
            cleanBrokenOrZero(File(wineRootfs, "$rel/winex11.drv"))
        }
        for (rel in unixRelDirs) {
            cleanBrokenOrZero(File(wineRootfs, "$rel/winex11.so"))
            cleanBrokenOrZero(File(wineRootfs, "$rel/winex11.drv.so"))
        }

        val sysrootLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        listOf("winex11.so", "winex11.drv.so").forEach { name ->
            cleanBrokenOrZero(File(sysrootLibDir, name))
        }

        val allWineRoots = buildList {
            add(wineRootfs)
            File(filesDir, "wine_rootfs").listFiles()
                ?.filter { it.isDirectory && it.absolutePath != wineRootfs.absolutePath }
                ?.forEach { root ->
                    val otherBin = WineEngineFutureGuard.resolveWineBinary(root)
                    val otherMachine = otherBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
                    if (otherMachine == expectedElfMachine || expectedElfMachine == 0) {
                        add(root)
                    }
                }
        }

        fun formatPeMachineTag(f: File): String = when (val pe = WineEngineFutureGuard.inspectPeMachine(f)) {
            WineEngineFutureGuard.PE_MACHINE_AMD64 -> "AMD64"
            WineEngineFutureGuard.PE_MACHINE_ARM64 -> "ARM64"
            0xA641 -> "ARM64EC"
            0x014C -> "I386"
            null -> "non-PE"
            else -> "0x${pe.toString(16)}"
        }

        val sys32ExpectedPe = prefixDir?.let { pDir ->
            val s32 = File(pDir, "drive_c/windows/system32")
            WineEngineFutureGuard.inspectPeMachine(File(s32, "user32.dll"))
                ?: WineEngineFutureGuard.inspectPeMachine(File(s32, "win32u.dll"))
                ?: WineEngineFutureGuard.inspectPeMachine(File(s32, "kernel32.dll"))
        }
        val expectedPeMachine = if (isArm64) sys32ExpectedPe else WineEngineFutureGuard.PE_MACHINE_AMD64
        fun isUsableWinDrv(f: File): Boolean {
            if (!f.isFile || f.length() <= 1024L) return false
            if (expectedPeMachine == null) return true
            val pe = WineEngineFutureGuard.inspectPeMachine(f)
            return pe == expectedPeMachine || pe == 0
        }

        val bestWinDrvSource: File? = allWineRoots.asSequence()
            .flatMap { r -> winRelDirs.asSequence().map { rel -> File(r, "$rel/winex11.drv") } }
            .firstOrNull { isUsableWinDrv(it) }
            ?: allWineRoots.asSequence()
                .flatMap { r -> winRelDirs.asSequence().map { rel -> File(r, "$rel/winex11.drv") } }
                .firstOrNull { it.isFile && it.length() > 1024L }
            ?: sys32Drv?.takeIf { isUsableWinDrv(it) }

        if (bestWinDrvSource != null) {
            val primaryWinRel = if (isArm64) {
                listOf("lib/wine/aarch64-windows", "lib/wine/arm64ec-windows", "lib/wine/x86_64-windows")
                    .firstOrNull { File(wineRootfs, it).isDirectory } ?: "lib/wine/aarch64-windows"
            } else {
                "lib/wine/x86_64-windows"
            }
            val runtimeWinDir = File(wineRootfs, primaryWinRel)
            if (runtimeWinDir.isDirectory) {
                val targetRuntimeDrv = File(runtimeWinDir, "winex11.drv")
                if (!targetRuntimeDrv.isFile || targetRuntimeDrv.length() == 0L) {
                    if (runCatching { bestWinDrvSource.copyTo(targetRuntimeDrv, overwrite = true); targetRuntimeDrv.setReadable(true, false); true }.getOrDefault(false)) {
                        repaired += "$primaryWinRel/winex11.drv<-${bestWinDrvSource.parentFile?.name}"
                    }
                }
            }
            if (sys32Drv != null && sys32Drv.parentFile?.isDirectory == true) {
                val srcPe = WineEngineFutureGuard.inspectPeMachine(bestWinDrvSource)
                val sys32Pe = WineEngineFutureGuard.inspectPeMachine(sys32Drv)
                val sys32MissingOrMismatch = !sys32Drv.isFile ||
                    sys32Drv.length() == 0L ||
                    (srcPe != null && sys32Pe != srcPe) ||
                    (bestWinDrvSource.absolutePath != sys32Drv.absolutePath && sys32Drv.length() != bestWinDrvSource.length())
                if (sys32MissingOrMismatch) {
                    ContainerLockManager.unlinkBeforeWrite(sys32Drv)
                    if (ContainerLockManager.atomicCopy(bestWinDrvSource, sys32Drv)) {
                        runCatching { sys32Drv.setReadable(true, false) }
                        repaired += "system32/winex11.drv<-${bestWinDrvSource.parentFile?.name}(${formatPeMachineTag(bestWinDrvSource)})"
                    }
                }
                val winRootDrv = File(prefixDir, "drive_c/windows/winex11.drv")
                val winDrvMismatch = !winRootDrv.isFile ||
                    winRootDrv.length() == 0L ||
                    Files.isSymbolicLink(winRootDrv.toPath()) ||
                    (srcPe != null && WineEngineFutureGuard.inspectPeMachine(winRootDrv) != srcPe) ||
                    winRootDrv.length() != bestWinDrvSource.length()
                if (winDrvMismatch && winRootDrv.parentFile?.isDirectory == true) {
                    ContainerLockManager.unlinkBeforeWrite(winRootDrv)
                    if (ContainerLockManager.atomicCopy(bestWinDrvSource, winRootDrv)) {
                        runCatching { winRootDrv.setReadable(true, false) }
                        repaired += "windows/winex11.drv<-${bestWinDrvSource.parentFile?.name}(${formatPeMachineTag(bestWinDrvSource)})"
                    }
                }
            }
        }

        // Find best matching winex11.so / winex11.drv.so (ELF)
        fun isMatchingUnixElf(f: File): Boolean {
            if (!f.isFile || f.length() <= 1024L) return false
            val m = WineEngineFutureGuard.getElfMachine(f)
            return m == expectedElfMachine || m == 0
        }

        val activeUnixDir = unixRelDirs
            .map { File(wineRootfs, it) }
            .firstOrNull { it.isDirectory }
            ?: File(wineRootfs, unixRelDirs.first()).apply { mkdirs() }

        val bestUnixSource: File? = allWineRoots.asSequence()
            .flatMap { r ->
                unixRelDirs.asSequence().flatMap { rel ->
                    sequenceOf(File(r, "$rel/winex11.so"), File(r, "$rel/winex11.drv.so"))
                }
            }
            .firstOrNull { isMatchingUnixElf(it) }
            ?: if (isArm64) {
                sequenceOf(File(sysrootLibDir, "winex11.so"), File(sysrootLibDir, "winex11.drv.so"))
                    .firstOrNull { isMatchingUnixElf(it) }
            } else {
                null
            }

        if (bestUnixSource != null) {
            val targetSo = File(activeUnixDir, "winex11.so")
            val targetDrvSo = File(activeUnixDir, "winex11.drv.so")
            if (!isMatchingUnixElf(targetSo) && !isMatchingUnixElf(targetDrvSo)) {
                val dst = File(activeUnixDir, bestUnixSource.name)
                if (runCatching { bestUnixSource.copyTo(dst, overwrite = true); dst.setReadable(true, false); dst.setExecutable(true, false); true }.getOrDefault(false)) {
                    repaired += "${activeUnixDir.name}/${dst.name}<-${bestUnixSource.parentFile?.parentFile?.name}/${bestUnixSource.name}"
                }
            }
            if (isMatchingUnixElf(targetSo) && !isMatchingUnixElf(targetDrvSo)) {
                VulkanLoaderManager.createRelativeSymlinkOrCopy(targetDrvSo, "winex11.so", activeUnixDir)
                if (isMatchingUnixElf(targetDrvSo)) {
                    repaired += "${activeUnixDir.name}/winex11.drv.so->winex11.so"
                }
            } else if (isMatchingUnixElf(targetDrvSo) && !isMatchingUnixElf(targetSo)) {
                VulkanLoaderManager.createRelativeSymlinkOrCopy(targetSo, "winex11.drv.so", activeUnixDir)
                if (isMatchingUnixElf(targetSo)) {
                    repaired += "${activeUnixDir.name}/winex11.so->winex11.drv.so"
                }
            }
        }

        val foundDrvPaths = buildList {
            winRelDirs.forEach { rel ->
                val f = File(wineRootfs, "$rel/winex11.drv")
                if (f.isFile && f.length() > 0L) add("$rel/winex11.drv(${f.length()}B:${formatPeMachineTag(f)})")
            }
            if (sys32Drv != null && sys32Drv.isFile && sys32Drv.length() > 0L) {
                add("system32/winex11.drv(${sys32Drv.length()}B:${formatPeMachineTag(sys32Drv)})")
            }
        }
        val foundSoPaths = buildList {
            unixRelDirs.forEach { rel ->
                listOf("winex11.so", "winex11.drv.so").forEach { n ->
                    val f = File(wineRootfs, "$rel/$n")
                    if (isMatchingUnixElf(f)) add("$rel/$n(${f.length()}B)")
                }
            }
            if (isArm64) {
                listOf("winex11.so", "winex11.drv.so").forEach { n ->
                    val f = File(sysrootLibDir, n)
                    if (isMatchingUnixElf(f)) add("sysroot/$n(${f.length()}B)")
                }
            }
        }

        val missingCritical = buildList {
            if (foundDrvPaths.isEmpty()) add("winex11.drv")
            if (foundSoPaths.isEmpty()) add("winex11.so/winex11.drv.so")
        }
        val logLine = "[WINE-X11-DRV-AUDIT] arch=$targetArch drv=${if (foundDrvPaths.isNotEmpty()) "OK[${foundDrvPaths.joinToString(",")}]" else "MISSING"} | unix=${if (foundSoPaths.isNotEmpty()) "OK[${foundSoPaths.joinToString(",")}]" else "MISSING"} | brokenCleaned=${brokenOrZero.size} | repaired=${repaired.size}${if (repaired.isNotEmpty()) "(${repaired.joinToString(",")})" else ""}"
        return WineX11DriverAuditResult(
            targetArch = targetArch,
            hasWindowsDrv = foundDrvPaths.isNotEmpty(),
            hasUnixSo = foundSoPaths.isNotEmpty(),
            winex11DrvPaths = foundDrvPaths,
            winex11SoPaths = foundSoPaths,
            brokenOrZeroPaths = brokenOrZero,
            repairedActions = repaired,
            missingCritical = missingCritical,
            logLine = logLine
        )
    }

    /**
     * Emits a concise 1-line `[WINE-X11-DEBUG]` diagnostic when `nodrv_CreateWindow` or
     * `The explorer process failed to start` occurs, listing on-disk existence and byte sizes of
     * `winex11.drv`, `winex11.so` / `winex11.drv.so`, and `libX11.so.6`.
     */
    fun buildWineX11DebugDiagnostic(
        wineRootfs: File?,
        prefixDir: File?,
        sysrootDir: File?,
        triggerLine: String = ""
    ): String {
        val sys32Drv = prefixDir?.let { File(it, "drive_c/windows/system32/winex11.drv") }
        val sys32Explorer = prefixDir?.let { File(it, "drive_c/windows/system32/explorer.exe") }
        val rtWinDrv = wineRootfs?.let { root ->
            listOf(
                File(root, "lib/wine/aarch64-windows/winex11.drv"),
                File(root, "lib/wine/arm64ec-windows/winex11.drv"),
                File(root, "aarch64-windows/winex11.drv"),
                File(root, "lib/wine/x86_64-windows/winex11.drv"),
                File(root, "lib64/wine/x86_64-windows/winex11.drv")
            ).firstOrNull { it.isFile }
        }
        val rtUnixSo = wineRootfs?.let { root ->
            listOf(
                File(root, "lib/wine/aarch64-unix/winex11.so"),
                File(root, "lib/wine/aarch64-unix/winex11.drv.so"),
                File(root, "lib/wine/x86_64-unix/winex11.so"),
                File(root, "lib/wine/x86_64-unix/winex11.drv.so"),
                File(root, "lib64/wine/x86_64-unix/winex11.so"),
                File(root, "lib64/wine/x86_64-unix/winex11.drv.so")
            ).firstOrNull { it.isFile }
        }
        val sysLibX11 = sysrootDir?.let { File(it, "usr/lib/libX11.so.6") }
        fun peArch(f: File): String = when (val m = WineEngineFutureGuard.inspectPeMachine(f)) {
            WineEngineFutureGuard.PE_MACHINE_AMD64 -> ":AMD64"
            WineEngineFutureGuard.PE_MACHINE_ARM64 -> ":ARM64"
            0xA641 -> ":ARM64EC"
            0x014C -> ":I386"
            null -> ""
            else -> ":0x${m.toString(16)}"
        }
        fun elfArch(f: File): String = when (WineEngineFutureGuard.getElfMachine(f)) {
            WineEngineFutureGuard.ELF_MACHINE_AARCH64 -> ":ARM64"
            WineEngineFutureGuard.ELF_MACHINE_X86_64 -> ":x86_64"
            else -> ""
        }
        fun fmt(label: String, f: File?, isPe: Boolean = false, isElf: Boolean = false): String = when {
            f == null -> "$label=n/a"
            f.isFile -> {
                val arch = when {
                    isPe -> peArch(f)
                    isElf -> elfArch(f)
                    else -> ""
                }
                "$label=exists(${f.length()}B:${f.parentFile?.name}/${f.name}$arch)"
            }
            else -> "$label=MISSING"
        }
        val cleanTrigger = triggerLine.replace("\n", " ").trim().take(72)
        return "[WINE-X11-DEBUG] trigger=\"$cleanTrigger\" | ${fmt("sys32_winex11.drv", sys32Drv, isPe = true)} | ${fmt("sys32_explorer.exe", sys32Explorer, isPe = true)} | ${fmt("rt_winex11.drv", rtWinDrv, isPe = true)} | ${fmt("rt_winex11.so", rtUnixSo, isElf = true)} | ${fmt("libX11.so.6", sysLibX11, isElf = true)}"
    }

    fun ensureBionicX11Aliases(filesDir: File, wineRootfs: File?): Int {
        val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        sysrootLib.mkdirs()
        val aliases = listOf(
            "libX11.so.6", "libXext.so.6", "libXrandr.so.2", "libXrender.so.1",
            "libXfixes.so.3", "libXcursor.so.1", "libXi.so.6", "libXcomposite.so.1",
            "libXinerama.so.1", "libX11-xcb.so.1", "libxcb.so.1", "libXau.so.6", "libXdmcp.so.6"
        )
        var synced = 0
        val searchDirs = buildList {
            if (wineRootfs != null) {
                add(File(wineRootfs, "lib"))
                add(File(wineRootfs, "lib/wine/aarch64-unix"))
                add(File(wineRootfs, "lib64/wine/aarch64-unix"))
            }
            add(sysrootLib)
        }
        for (alias in aliases) {
            val target = File(sysrootLib, alias)
            if (target.exists() && target.length() > 0L) continue
            val src = searchDirs.asSequence().map { File(it, alias) }.firstOrNull { it.isFile && it.length() > 0L }
            if (src != null) {
                runCatching {
                    ContainerLockManager.unlinkBeforeWrite(target)
                    ContainerLockManager.atomicCopy(src, target)
                    target.setReadable(true, false)
                    target.setExecutable(true, false)
                    synced++
                }
            }
        }
        return synced
    }

    fun auditWineX11DtNeededAndAlignment(filesDir: File, wineRootfs: File?): List<String> {
        val issues = mutableListOf<String>()
        val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        ensureBionicX11Aliases(filesDir, wineRootfs)

        val ldDirs = buildList {
            add(sysrootLib)
            if (wineRootfs != null) {
                val protonLib = File(wineRootfs, "lib/wine/bionic_proton_11_arm64ec/lib")
                if (protonLib.isDirectory) add(protonLib)
                add(File(wineRootfs, "lib"))
                add(File(wineRootfs, "lib/wine/aarch64-unix"))
                add(File(wineRootfs, "lib64/wine/aarch64-unix"))
            }
        }

        fun findSoFile(name: String): File? {
            for (dir in ldDirs) {
                val f = File(dir, name)
                if (f.isFile && f.length() > 0L) return f
            }
            return null
        }

        val targetSOs = listOf("winex11.so", "winex11.drv.so", "libX11.so.6", "libxcb.so.1")
        for (soName in targetSOs) {
            val f = findSoFile(soName)
            if (f == null) {
                issues += "Missing $soName in LD_LIBRARY_PATH"
                android.util.Log.w("SnapVM-X11", "[WINE-X11-AUDIT] Missing $soName in LD_LIBRARY_PATH")
                continue
            }
            val alignment = QemuElf16KbInspector.inspectElfLoadAlignment(f)
            if (!alignment.is16KbAligned) {
                issues += "Non-16KB aligned $soName (${f.absolutePath}: ${alignment.diagnosticSummary})"
                android.util.Log.w("SnapVM-X11", "[WINE-X11-AUDIT] NON-16KB ALIGNED: $soName (${f.absolutePath}: ${alignment.diagnosticSummary})")
            } else {
                android.util.Log.i("SnapVM-X11", "[WINE-X11-AUDIT] Verified 16KB-aligned: $soName (${f.absolutePath})")
            }

            val inspection = ElfSoInspector.inspect(f)
            for (needed in inspection.neededLibs) {
                val neededFile = findSoFile(needed)
                if (neededFile == null) {
                    val missMsg = "Missing DT_NEEDED dependency '$needed' for $soName in LD_LIBRARY_PATH"
                    issues += missMsg
                    android.util.Log.w("SnapVM-X11", "[WINE-X11-AUDIT] $missMsg")
                } else {
                    val neededAlign = QemuElf16KbInspector.inspectElfLoadAlignment(neededFile)
                    if (!neededAlign.is16KbAligned) {
                        val alignMsg = "Non-16KB aligned DT_NEEDED dependency '$needed' (${neededFile.absolutePath}) for $soName"
                        issues += alignMsg
                        android.util.Log.w("SnapVM-X11", "[WINE-X11-AUDIT] $alignMsg")
                    } else {
                        android.util.Log.i("SnapVM-X11", "[WINE-X11-AUDIT] Verified 16KB-aligned DT_NEEDED '$needed' (${neededFile.absolutePath}) for $soName")
                    }
                }
            }
        }
        return issues
    }

    private fun createAbsoluteSymlinkOrCopy(linkFile: File, targetFile: File): Boolean {
        runCatching { Files.deleteIfExists(linkFile.toPath()) }
        val symlinked = runCatching {
            Os.symlink(targetFile.absolutePath, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false) || runCatching {
            Files.createSymbolicLink(linkFile.toPath(), targetFile.toPath())
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
        if (symlinked) return true
        return runCatching {
            targetFile.copyTo(linkFile, overwrite = true)
            linkFile.setReadable(true, false)
            linkFile.setExecutable(true, false)
            true
        }.getOrDefault(false)
    }

    private fun createRelativeSymlinkOrCopy(linkFile: File, targetFileName: String, libDir: File) {
        if (targetFileName == linkFile.name) return
        val created = runCatching {
            Os.symlink(targetFileName, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false) || runCatching {
            Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Paths.get(targetFileName))
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
        if (!created) {
            val target = File(libDir, targetFileName)
            if (target.exists() && target.isFile) {
                runCatching { target.copyTo(linkFile, overwrite = true) }
            }
        }
    }

    private fun resolveTermuxPackageFilenames(
        wantedPackages: Set<String>,
        onProgress: (String) -> Unit,
        cacheDir: File? = null
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()
        if (cacheDir != null) {
            val cachedIndexUrls = listOf(
                "https://packages-cf.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages",
                "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages"
            )
            for (indexUrl in cachedIndexUrls) {
                onProgress("Querying cached Termux Packages index...")
                val cachedRes = UpstreamRepoCacheManager.fetchText(cacheDir, indexUrl)
                val body = cachedRes.getOrNull()?.bodyText
                if (!body.isNullOrBlank()) {
                    var currentPkg: String? = null
                    body.lineSequence().forEach { l ->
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
                    if (result.isNotEmpty()) return result
                }
            }
        }

        val suffixes = listOf("Packages.gz", "Packages.xz", "Packages", "Packages.zst")
        var lastError: String? = null
        for (suffix in suffixes) {
            val url = "https://packages-cf.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/$suffix"
            onProgress("Querying Termux $suffix...")
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                .build()
            try {
                termuxHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code} on $suffix"
                        return@use
                    }
                    val body = resp.body?.byteStream() ?: run {
                        lastError = "Empty body on $suffix"
                        return@use
                    }
                    val buffered = body.buffered(64 * 1024)
                    val decoded: InputStream = when {
                        suffix.endsWith(".gz") -> GZIPInputStream(buffered)
                        suffix.endsWith(".xz") -> XZInputStream(buffered)
                        suffix.endsWith(".zst") -> VmAssetDownloadManager.decompressZstdStreamToInputStream(buffered)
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
                                        if (result.size == wantedPackages.size) break
                                    }
                                }
                            }
                        }
                    }
                }
                if (result.isNotEmpty()) {
                    return result
                }
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        throw IOException("Failed to fetch Termux aarch64 Packages index (${lastError ?: "network error"})")
    }
}
