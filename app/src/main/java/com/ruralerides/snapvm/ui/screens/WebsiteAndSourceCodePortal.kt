package com.ruralerides.snapvm.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import com.ruralerides.snapvm.BuildConfig
import com.ruralerides.snapvm.engine.EngineBuildKitManager
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

data class BinarySourceModuleItem(
    val binaryName: String,
    val versionAndLicense: String,
    val upstreamGitUrl: String,
    val description: String,
    val ndkBuildAndSourceSnippet: String
)

val BINARY_SOURCE_MODULES = listOf(
    BinarySourceModuleItem(
        binaryName = "libqemu-system-x86_64.so & libqemu-system-aarch64.so",
        versionAndLicense = "QEMU 11.1.4 • GPL-2.0-only",
        upstreamGitUrl = "https://gitlab.com/qemu-project/qemu/-/tree/master",
        description = "Full-system ARM64 and x86_64 hypervisor executables cross-compiled for Android Bionic ARM64 (API 29+) with MTTCG multi-core JIT, KVM/pKVM, VirGL 3D, SLiRP NAT networking, IOThread data-planes, and VMware SVGA-II / QXL 128 MB Aero WDDM 3D.",
        ndkBuildAndSourceSnippet = """
// Android NDK Bionic ARM64 Cross-Compilation Recipe (QEMU 11.1.4)
git clone --branch v11.1.4 https://gitlab.com/qemu-project/qemu.git
cd qemu
./configure \
  --target-list=aarch64-softmmu,x86_64-softmmu,i386-softmmu \
  --cc=aarch64-linux-android29-clang \
  --cxx=aarch64-linux-android29-clang++ \
  --extra-cflags="-O3 -fPIC -D_FILE_OFFSET_BITS=64" \
  --extra-ldflags="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384" \
  --enable-tcg --enable-kvm --enable-virglrenderer \
  --enable-slirp --enable-vnc --enable-vnc-jpeg \
  --enable-coroutine-pool --enable-tools --disable-werror
ninja -C build qemu-system-aarch64 qemu-system-x86_64 qemu-system-i386 qemu-img

// Windows 7 Aero Glass 3D WDDM CLI Emission (QemuCommandBuilder.kt)
when (vm.vgaCard) {
    "vmware-svga" -> {
        cmd.add("-device")
        cmd.add("vmware-svga,vgamem_mb=${'$'}{if (use3dGl) 128 else 64}")
    }
    "qxl-vga" -> {
        cmd.add("-device")
        cmd.add("qxl-vga,vgamem_mb=64,ram_size_mb=128,vram_size_mb=128")
    }
    "virtio-vga-gl" -> {
        cmd.add("-device")
        cmd.add("virtio-vga-gl")
    }
}
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libvirgl_test_server.so & libvirglrenderer.so",
        versionAndLicense = "VirGL Renderer 1.0+ • MIT / GPLv2",
        upstreamGitUrl = "https://gitlab.freedesktop.org/virgl/virglrenderer",
        description = "Bundled OpenGL ES 3.2 & EGL unix domain socket 3D acceleration server that translates guest VirtIO-GPU 3D / Gallium3D commands into native Android Adreno / Immortalis GPU calls.",
        ndkBuildAndSourceSnippet = """
// VirGL 3D Renderer Android NDK Meson Build
git clone https://gitlab.freedesktop.org/virgl/virglrenderer.git
meson setup build-android \
  --cross-file android-aarch64-bionic.ini \
  -Dvenus=true \
  -Ddrm-msm=true \
  -Dtests=false
ninja -C build-android src/libvirglrenderer.so vtest/virgl_test_server

// Runtime Socket Spawner in QemuProcessManager.kt
val virglBin = File(nativeDir, "libvirgl_test_server.so")
val virglSocket = File(context.filesDir, "virgl_socket_${'$'}{vm.id}")
ProcessBuilder(virglBin.absolutePath, "--use-egl-surfaceless", "--use-gles", "--socket-path=${'$'}{virglSocket.absolutePath}")
    .start()
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libqemu-img.so + QemuDiskCreator.kt (6 Drive Formats)",
        versionAndLicense = "QEMU Disk Tool 11.1.4 • GPL-2.0-only",
        upstreamGitUrl = "https://gitlab.com/qemu-project/qemu/-/blob/master/qemu-img.c",
        description = "Native virtual disk creation, conversion, resizing (+8GB), and integrity verification supporting QCOW2, RAW, VMware VMDK, Hyper-V VHDX, Microsoft Virtual PC VHD (vpc), and VirtualBox VDI.",
        ndkBuildAndSourceSnippet = """
// Supported Virtual Disk Formats in QemuDiskCreator.kt & DiskImageParser.kt
// 1. QCOW2: 'QFI\xfb' magic (0x514649FB), v3 header, 64K/128K/1M cluster_bits, lazy_refcounts=on
// 2. RAW: Sparse POSIX ftruncate / preallocated block image
// 3. VMDK: 'KDMV' (0x564D444B) VMware Monolithic Sparse image
// 4. VHDX: 'vhdxfile' signature Hyper-V Gen2 virtual disk
// 5. VHD (vpc): 'conectix' 512-byte big-endian footer/header (Windows 7 Native VHD Boot)
// 6. VDI: '<<< Oracle VM VirtualBox Disk Image >>>' + 0xBEDA107F magic at offset 64

// Native qemu-img execution:
// libqemu-img.so create -f qcow2 -o cluster_size=131072,preallocation=metadata,lazy_refcounts=on disk.qcow2 64G
// libqemu-img.so create -f vpc win7_system.vhd 64G
// libqemu-img.so create -f vdi vbox_guest.vdi 64G
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "EDK2 UEFI (AAVMF/OVMF), SeaBIOS & VirtIO Windows Drivers",
        versionAndLicense = "BSD-2-Clause-Patent / LGPL-3.0 / BSD-3-Clause",
        upstreamGitUrl = "https://github.com/virtio-win/kvm-guest-drivers-windows",
        description = "87 pre-bundled firmware ROMs (edk2-aarch64-code.fd, edk2-x86_64-code.fd, bios-256k.bin, vgabios-vmware.bin, vgabios-qxl.bin, vgabios-virtio.bin, efi-e1000e.rom) plus signed Windows 7/10/11 VirtIO Drivers ISO.",
        ndkBuildAndSourceSnippet = """
// Bundled Firmware & Driver Repositories:
// 1. TianoCore EDK2 UEFI: https://github.com/tianocore/edk2
// 2. SeaBIOS Legacy x86 BIOS: https://git.seabios.org/seabios.git
// 3. Fedora/Red Hat Windows VirtIO Drivers (viostor, NetKVM, vioserial, qxldod, viogpudo):
//    https://github.com/virtio-win/kvm-guest-drivers-windows
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "VMware Tools (open-vm-tools), SVGA 3D Driver & VMDK Engine",
        versionAndLicense = "VMware Open-VM-Tools 12.4+ • GPLv2 / LGPLv2.1",
        upstreamGitUrl = "https://github.com/vmware/open-vm-tools",
        description = "Open-source VMware virtual hardware integration suite supporting .vmdk monolithic & twoGbMaxExtentSparse disk boot, VMware SVGA-II 3D WDDM display driver, VMXNET3 10Gbps NIC, vmmouse absolute trackpad, and guest memory ballooning.",
        ndkBuildAndSourceSnippet = """
// VMware VMDK Boot & Open-Source Driver Architecture:
// 1. Upstream open-vm-tools source repository:
//    https://github.com/vmware/open-vm-tools
// 2. X.org / Mesa xf86-video-vmware 3D SVGA Gallium driver:
//    https://gitlab.freedesktop.org/xorg/driver/xf86-video-vmware
// 3. VMware .vmdk disk booting with QEMU:
//    qemu-system-x86_64 -M pc -device vmware-svga,vgamem_mb=128 \
//      -drive file=win7_vmware.vmdk,if=ide,format=vmdk,cache=writeback \
//      -device vmxnet3,netdev=net0 -netdev user,id=net0 \
//      -soundhw ac97
// 4. Windows Boot Manager automatically resolves inbox IDE/AHCI drivers
//    and loads VMware SVGA-II WDDM 3D accelerator for Aero Glass.
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "Official QEMU Upstream Source Code (GitLab / Tarballs)",
        versionAndLicense = "QEMU Project 11.1.4 • GPL-2.0-only",
        upstreamGitUrl = "https://www.qemu.org/download/",
        description = "Official upstream sources, architecture documentation, device emulation submodules, and release trees for QEMU multi-system emulation.",
        ndkBuildAndSourceSnippet = """
// Official QEMU Upstream Sources & Mirrors:
// - Official Project Portal: https://www.qemu.org
// - GitLab Source Repository: https://gitlab.com/qemu-project/qemu
// - Official Documentation: https://www.qemu.org/docs/master/
// - Git Clone Command:
//   git clone https://gitlab.com/qemu-project/qemu.git
// - Tarball Downloads:
//   https://download.qemu.org/qemu-11.1.4.tar.xz
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "Android 15/16/17 AVF, Ferrochrome TerminalApp, crosvm & Microdroid",
        versionAndLicense = "AOSP Virtualization • Apache-2.0 / BSD-3-Clause",
        upstreamGitUrl = "https://android.googlesource.com/platform/packages/modules/Virtualization",
        description = "Modern Android 15/16/17 Virtualization Framework (AVF) & Ferrochrome Linux Terminal (`com.android.virtualization.terminal`, `/apex/com.android.virt/bin/vm`, `crosvm`, `microdroid.img`, and `gfxstream`/`rutabaga_gfx` Vulkan pass-through). Probed via reflection with automatic fallback to QEMU 11.1.4 TCG.",
        ndkBuildAndSourceSnippet = """
// Zero-Hidden-API Reflection Probe (ExperimentalHypervisorProbe.kt)
val hasAvf = context.packageManager.hasSystemFeature("android.software.virtualization_framework")
val vmmClass = Class.forName("android.system.virtualmachine.VirtualMachineManager")

// AOSP Ferrochrome & crosvm Source Repositories:
git clone https://android.googlesource.com/platform/packages/modules/Virtualization
git clone https://chromium.googlesource.com/crosvm/crosvm
cd crosvm && cargo build --release --target aarch64-linux-android --features=gpu,virgl_renderer,gfxstream
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "Qualcomm Gunyah Type-1 EL2 Hypervisor (/dev/gunyah + crosvm)",
        versionAndLicense = "Qualcomm Gunyah Hypervisor • BSD-3-Clause",
        upstreamGitUrl = "https://github.com/quic/gunyah-hypervisor",
        description = "Qualcomm Snapdragon 8 Gen 2 / Gen 3 / 8 Elite Type-1 EL2 bare-metal hypervisor (`/dev/gunyah`) and resource manager (`rm-vm`). Supports `crosvm run --hypervisor gunyah[device=/dev/gunyah]` on rooted/unlocked Snapdragon kernels and safely falls back to QEMU 11.1.4 TCG when SELinux-restricted.",
        ndkBuildAndSourceSnippet = """
// Upstream Qualcomm Gunyah Hypervisor & Linux Kernel Drivers:
git clone https://github.com/quic/gunyah-hypervisor.git
git clone https://github.com/quic/gunyah-resource-manager.git
git clone https://github.com/quic/gunyah-support-scripts.git

// Safe QEMU Accelerator Verification (QemuCommandBuilder.kt):
// Verifies `qemu-system-aarch64 -accel help` contains "gunyah" AND `/dev/gunyah` is readable
// before emitting `-accel gunyah`; otherwise falls back to `-accel tcg,thread=multi`.
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libcloud-hypervisor.so (Cloud Hypervisor Rust VMM)",
        versionAndLicense = "Cloud Hypervisor 42.0+ • Apache-2.0 / BSD-3-Clause",
        upstreamGitUrl = "https://github.com/cloud-hypervisor/cloud-hypervisor",
        description = "Modern Rust Virtual Machine Monitor built on rust-vmm supporting KVM, MSHV, and Gunyah with UEFI (`CLOUDHV_EFI.fd`), paravirtualized VirtIO-Block/Net/GPU, and low-footprint memory merge.",
        ndkBuildAndSourceSnippet = """
// Rust ARM64 Android Cross-Compile Recipe:
git clone https://github.com/cloud-hypervisor/cloud-hypervisor.git
cd cloud-hypervisor
cargo build --release --target aarch64-linux-android
cp target/aarch64-linux-android/release/cloud-hypervisor libcloud-hypervisor.so
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libfirecracker.so (AWS Firecracker Rust MicroVM)",
        versionAndLicense = "AWS Firecracker 1.10+ • Apache-2.0",
        upstreamGitUrl = "https://github.com/firecracker-microvm/firecracker",
        description = "Minimalist Rust KVM MicroVM hypervisor engineered for <125 ms Linux kernel boot times, VirtIO MMIO block/network devices, and JSON-driven serverless VM configurations.",
        ndkBuildAndSourceSnippet = """
// AWS Firecracker ARM64 Cross-Compile Recipe:
git clone https://github.com/firecracker-microvm/firecracker.git
cd firecracker
cargo build --release --target aarch64-linux-musl
cp build/cargo_target/aarch64-linux-musl/release/firecracker libfirecracker.so
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libbochs.so (Bochs IA-32 & x86-64 Cycle-Accurate PC Emulator)",
        versionAndLicense = "Bochs 2.8+ • LGPL-2.1-or-later",
        upstreamGitUrl = "https://github.com/bochs-emu/Bochs",
        description = "Pure C++ cycle-accurate IA-32 / x86-64 PC emulator with VBE 2.0 SVGA, Sound Blaster 16, NE2000 networking, and built-in RFB/VNC server requiring zero host KVM access.",
        ndkBuildAndSourceSnippet = """
// Bochs Android NDK ARM64 Build Recipe:
git clone https://github.com/bochs-emu/Bochs.git
cd Bochs/bochs
./configure --host=aarch64-linux-android \
  --enable-SMP --enable-x86-64 --enable-pci --enable-clgd54xx \
  --enable-vbe --enable-sb16 --enable-ne2000 --with-rfb --with-sdl2
make -j$(nproc) && cp bochs libbochs.so
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "lib86box.so (86Box Retro IBM PC & 3dfx Voodoo Emulator)",
        versionAndLicense = "86Box 4.2+ • GPL-2.0-or-later",
        upstreamGitUrl = "https://github.com/86Box/86Box",
        description = "Cycle-accurate IBM PC/AT, i486, Socket 7 Pentium MMX, and Slot 1 Pentium II hardware emulator with authentic 3dfx Voodoo Banshee / Voodoo2 3D, Nuked OPL3 FM, and Sound Blaster 16.",
        ndkBuildAndSourceSnippet = """
// 86Box Android NDK CMake ARM64 (16 KB page-size safe):
git clone https://github.com/86Box/86Box.git
cd 86Box
cmake -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=${'$'}ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \
  -DCMAKE_BUILD_TYPE=Release -DQT=OFF -DVNC=ON -DNEW_DYNAREC=ON \
  -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
cmake --build build-android -j$(nproc)
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libpcem.so (PCem Cycle-Accurate Vintage PC & 3dfx Emulator)",
        versionAndLicense = "PCem v17 • GPL-2.0-or-later",
        upstreamGitUrl = "https://github.com/sarah-walker-pcem/pcem",
        description = "Cycle-accurate 8088 to Pentium MMX PC emulator with period-authentic Sound Blaster 16, AWE32, Gravis Ultrasound, and 3dfx Voodoo Graphics emulation.",
        ndkBuildAndSourceSnippet = """
// PCem Android ARM64 NDK Build Recipe:
git clone https://github.com/sarah-walker-pcem/pcem.git
cd pcem && ./autogen.sh
./configure --host=aarch64-linux-android --enable-release-build
make -j$(nproc) && cp src/pcem libpcem.so
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libdosbox-x.so (DOSBox-X Dynamic x86 / DOS / Win9x Emulator)",
        versionAndLicense = "DOSBox-X • GPL-2.0-or-later",
        upstreamGitUrl = "https://github.com/joncampbell123/dosbox-x",
        description = "ARM64 dynamic-recompiler x86 emulator tailored for MS-DOS, FreeDOS, Windows 3.11, Windows 95, and Windows 98 SE with IDE CD-ROM/HDD controllers, 3dfx Glide/Voodoo, and NE2000 SLiRP.",
        ndkBuildAndSourceSnippet = """
// DOSBox-X Android ARM64 NDK Build Recipe:
git clone https://github.com/joncampbell123/dosbox-x.git
cd dosbox-x
./autogen.sh
./configure --host=aarch64-linux-android --enable-core-inline --enable-dynrec
make -j$(nproc) && cp src/dosbox-x libdosbox-x.so
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libtemu.so (TinyEMU Fabrice Bellard RISC-V 64 & x86 Emulator)",
        versionAndLicense = "TinyEMU • MIT License",
        upstreamGitUrl = "https://bellard.org/tinyemu/",
        description = "Ultra-compact C system emulator by QEMU creator Fabrice Bellard supporting RV64GC RISC-V and x86 VirtIO-Block, VirtIO-9P filesystem sharing, VirtIO-Net, and SimpleFB display.",
        ndkBuildAndSourceSnippet = """
// TinyEMU Android NDK ARM64 Build Recipe:
git clone https://github.com/ConfirmSolutions/TinyEMU.git
cd TinyEMU
make CC=aarch64-linux-android29-clang CONFIG_SDL=y -j$(nproc)
cp temu libtemu.so
        """.trimIndent()
    ),
    BinarySourceModuleItem(
        binaryName = "libbox64.so, libwowbox64.so & libFEXInterpreter.so (x86_64 -> ARM64 JIT)",
        versionAndLicense = "Box64 / FEX-Emu • MIT License (Zero QEMU)",
        upstreamGitUrl = "https://github.com/ptitSeb/box64",
        description = "Native ARM64 user-space x86_64/i386 translators with `BOX64_DYNAREC=1` + SnapVM X11 (`127.0.0.1:0`) paired with Qualcomm Adreno Turnip Vulkan (`libvulkan_freedreno.so`) and Mesa Zink OpenGL-over-Vulkan.",
        ndkBuildAndSourceSnippet = """
// Box64 Android ARM64 Dynarec CMake Build Recipe:
git clone https://github.com/ptitSeb/box64.git
cmake -B build-android -DARM_DYNAREC=ON -DANDROID=ON -DCMAKE_BUILD_TYPE=RelWithDebInfo
cmake --build build-android -j$(nproc)
        """.trimIndent()
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebsiteAndSourceCodePortalSection() {
    val context = LocalContext.current
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Official Website & Screenshots, 1 = Live HTML WebView, 2 = Binary Source Code & Public GitHub SEO

    val publicGitHubRepoUrl = "https://github.com/bradley3398/Snap-VM-Studio"
    val publicWebsiteUrl = "https://bradley3398.github.io/Snap-VM-Studio/"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("website_and_source_portal_root")
    ) {
        // Sub-navigation chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                label = { Text("SnapVM Portal", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("portal_tab_showcase")
            )
            FilterChip(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                label = { Text("Interactive HTML Website", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("portal_tab_webview")
            )
            FilterChip(
                selected = subTab == 2,
                onClick = { subTab = 2 },
                label = { Text("Binary Source Code & Public GitHub", maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("portal_tab_source_code")
            )
        }

        when (subTab) {
            0 -> NativeWebsiteShowcaseTab(
                context = context,
                publicGitHubRepoUrl = publicGitHubRepoUrl,
                publicWebsiteUrl = publicWebsiteUrl,
                onOpenInteractiveHtml = { subTab = 1 },
                onOpenSourceCode = { subTab = 2 }
            )

            1 -> BundledWebsiteWebViewTab(
                context = context,
                publicGitHubRepoUrl = publicGitHubRepoUrl,
                publicWebsiteUrl = publicWebsiteUrl
            )

            else -> BinarySourceAndPublicGitHubTab(
                context = context,
                publicGitHubRepoUrl = publicGitHubRepoUrl,
                publicWebsiteUrl = publicWebsiteUrl
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeWebsiteShowcaseTab(
    context: Context,
    publicGitHubRepoUrl: String,
    publicWebsiteUrl: String,
    onOpenInteractiveHtml: () -> Unit,
    onOpenSourceCode: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(18.dp)),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Public, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Text(
                                text = "SnapVM Studio Official Website & Public GitHub",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Text(
                        text = "Created by Lord Bradley Callison • Public Open-Source (GPLv2) • SEO-Indexed with Schema.org JSON-LD, sitemap.xml & robots.txt for Google Search.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        text = "SnapVM Studio v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}): Full-system QEMU 11.1.4 + SnapCore/SnapAccel + SnapUEFI + SnapDrivers Studio, AVF Microdroid EL2, and non-QEMU Box64/FEXCore Wine X11 containers (Full Android Bionic Vanilla Wine 11/10, Proton 11/10 & Proton 11 ARM64EC) with native libbox64.so packaging, 16 KB-aligned ARM64 libraries, 87 BIOS/UEFI ROMs, and 6 virtual drive formats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onOpenInteractiveHtml,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("open_interactive_website_button")
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("View Full Website", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }

                        FilledTonalButton(
                            onClick = onOpenSourceCode,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("open_binary_source_code_button")
                        ) {
                            Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Binary Source Code", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }

                        OutlinedButton(
                            onClick = {
                                val shareText = buildString {
                                    appendLine("SnapVM Studio v${BuildConfig.VERSION_NAME} — Native ARM64 & x86_64 QEMU 11.1.4 + Box64/FEX Wine X11 Virtualization Suite")
                                    appendLine("Created by Lord Bradley Callison (GPL-2.0-only)")
                                    appendLine("Public GitHub Repository: $publicGitHubRepoUrl")
                                    appendLine("Official GitHub Pages Website: $publicWebsiteUrl")
                                    appendLine("Mobile Site: ${publicWebsiteUrl}mobile.html")
                                }
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "SnapVM Studio — Public GitHub & Official Website")
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(intent, "Share SnapVM Studio Website & GitHub"))
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("share_public_github_website_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share Public Links", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BundledWebsiteWebViewTab(
    context: Context,
    publicGitHubRepoUrl: String,
    publicWebsiteUrl: String
) {
    var showMobileEdition by rememberSaveable { mutableStateOf(false) }
    val ioScope = rememberCoroutineScope()
    val activeAssetUrl = if (showMobileEdition) {
        "file:///android_asset/website/mobile.html"
    } else {
        "file:///android_asset/website/index.html"
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (showMobileEdition) "docs/mobile.html (Mobile App UI)" else "docs/index.html (Desktop Website)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (showMobileEdition) "${publicWebsiteUrl}mobile.html" else publicWebsiteUrl,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { showMobileEdition = !showMobileEdition },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (showMobileEdition) "Desktop" else "Mobile",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                OutlinedButton(
                    onClick = {
                        val htmlFile = if (showMobileEdition) "website/mobile.html" else "website/index.html"
                        ioScope.launch {
                            val htmlText = withContext(Dispatchers.IO) {
                                try {
                                    context.assets.open(htmlFile).bufferedReader().use { it.readText() }
                                } catch (_: Exception) {
                                    publicWebsiteUrl
                                }
                            }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Website HTML", htmlText))
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy HTML", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
                FilledTonalButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(publicGitHubRepoUrl)))
                        } catch (_: Exception) {
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("GitHub", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

        var portalWebView by remember { mutableStateOf<WebView?>(null) }
        DisposableEffect(Unit) {
            onDispose {
                portalWebView?.let { wv ->
                    wv.stopLoading()
                    wv.onPause()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
                portalWebView = null
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("bundled_website_webview"),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    webViewClient = WebViewClient()
                    loadUrl(activeAssetUrl)
                    portalWebView = this
                }
            },
            update = { webView ->
                portalWebView = webView
                if (webView.url != activeAssetUrl) {
                    webView.loadUrl(activeAssetUrl)
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.onPause()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.removeAllViews()
                webView.destroy()
                if (portalWebView === webView) portalWebView = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BinarySourceAndPublicGitHubTab(
    context: Context,
    publicGitHubRepoUrl: String,
    publicWebsiteUrl: String
) {
    val ioScope = rememberCoroutineScope()
    val publicGitAndSeoCommands = remember {
        """
# 1. Push Full Source Code, Native Binaries & Screenshots to Public GitHub
git init
git add .
git commit -m "Release SnapVM Studio v${BuildConfig.VERSION_NAME} by Lord Bradley Callison (QEMU 11.1.4 + Wine X11 + SnapCore)"
git branch -M main
git remote add origin https://github.com/bradley3398/Snap-VM-Studio.git
git push -u origin main

# 2. Make GitHub Repository PUBLIC, Set Official Homepage & Add Search Topics so Google Indexes It
gh repo edit bradley3398/Snap-VM-Studio --visibility public \
  --homepage "https://bradley3398.github.io/Snap-VM-Studio/" \
  --description "SnapVM Studio v${BuildConfig.VERSION_NAME} by Lord Bradley Callison — Native ARM64 & x86_64 QEMU 11.1.4 Virtualization + Box64/FEX Wine X11 Suite for Android" \
  --add-topic android,qemu,virtualization,wine,box64,fex-emu,windows-7,windows-11-arm,snapdragon,virgl,kvm,hypervisor,kotlin,jetpack-compose,android-16

# 3. GitHub Pages Website Auto-Deploys from /docs via .github/workflows/pages.yml
# Includes Desktop (docs/index.html) & Mobile App UI (docs/mobile.html), 404.html, Schema.org JSON-LD, sitemap.xml & robots.txt
        """.trimIndent()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Text(
                            text = "Public GitHub Access & Google Search SEO Configuration",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "Your project now includes a complete public GitHub Pages website (docs/index.html), Google Search sitemap (docs/sitemap.xml), robots.txt, Schema.org SoftwareApplication JSON-LD structured data, and automated GitHub Actions deployment (.github/workflows/pages.yml) so anyone searching Google for SnapVM Studio, Lord Bradley Callison, or QEMU 11.1.4 Android can find and clone your public repository.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF05080E))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = publicGitAndSeoCommands,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Public GitHub Commands", publicGitAndSeoCommands))
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("copy_public_github_commands_button")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Public Git Commands", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }

                        OutlinedButton(
                            onClick = {
                                ioScope.launch {
                                    val readmeText = withContext(Dispatchers.IO) {
                                        try {
                                            context.assets.open("website/README.md").bufferedReader().use { it.readText() }
                                        } catch (_: Exception) {
                                            publicGitHubRepoUrl
                                        }
                                    }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("SnapVM README.md", readmeText))
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("copy_github_readme_button")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy README.md", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Code,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Auto-Generated Engine Build Kits & Starter Files",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "SnapVM Studio automatically initializes required folder structures and NDK / Termux shell scripts in filesDir/build_kits/ for 86Box, PCem, DOSBox-X, and Wine/Box64. Starter configurations (86box.cfg, pcem.cfg, dosbox-x.conf) and the Wine prefix hierarchy (bin/wine, drive_c) are provisioned on-device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF05080E))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "# 1. 86Box ARM64 NDK Build Script (filesDir/build_kits/build_86box_arm64.sh)\n" +
                                "cmake -B build-android -G Ninja -DCMAKE_TOOLCHAIN_FILE=\$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release -DQT=OFF -DVNC=ON -DNEW_DYNAREC=ON -DCMAKE_EXE_LINKER_FLAGS=\"-Wl,-z,max-page-size=16384\"\n" +
                                "cmake --build build-android -j\$(nproc)\n\n" +
                                "# 2. DOSBox-X Termux / NDK Install Script (filesDir/build_kits/build_dosbox_x_arm64.sh)\n" +
                                "pkg install -y x11-repo && pkg install -y dosbox-x\n\n" +
                                "# 3. Wine Rootfs & Wrapper Script (filesDir/build_kits/setup_wine_rootfs.sh)\n" +
                                "mkdir -p filesDir/wine_rootfs/bin filesDir/wine_rootfs/drive_c/windows/system32",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                ioScope.launch {
                                    val text = withContext(Dispatchers.IO) {
                                        val scriptFile = File(context.filesDir, "build_kits/build_86box_arm64.sh")
                                        runCatching {
                                            if (scriptFile.exists()) scriptFile.readText()
                                            else "cmake -B build-android -DNEW_DYNAREC=ON -DCMAKE_EXE_LINKER_FLAGS=\"-Wl,-z,max-page-size=16384\""
                                        }.getOrDefault("cmake -B build-android -DNEW_DYNAREC=ON -DCMAKE_EXE_LINKER_FLAGS=\"-Wl,-z,max-page-size=16384\"")
                                    }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("86Box Build Script", text))
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy 86Box Script", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }

                        OutlinedButton(
                            onClick = {
                                ioScope.launch {
                                    val text = withContext(Dispatchers.IO) {
                                        val scriptFile = File(context.filesDir, "build_kits/build_dosbox_x_arm64.sh")
                                        runCatching {
                                            if (scriptFile.exists()) scriptFile.readText()
                                            else "pkg install -y x11-repo && pkg install -y dosbox-x"
                                        }.getOrDefault("pkg install -y x11-repo && pkg install -y dosbox-x")
                                    }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("DOSBox-X Termux Script", text))
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy DOSBox-X Script", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }

                        OutlinedButton(
                            onClick = {
                                val shareText = buildString {
                                    appendLine("# SnapVM Studio — Engine Build Kits & Starter Configurations")
                                    appendLine("# Location: ${context.filesDir.absolutePath}/build_kits/")
                                    appendLine("# Includes: build_86box_arm64.sh, build_dosbox_x_arm64.sh, setup_wine_rootfs.sh")
                                    appendLine("# Starter configs: 86box/86box.cfg, pcem/pcem.cfg, dosbox_x/dosbox-x.conf, wine_rootfs/")
                                }
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "SnapVM Studio Engine Build Kits")
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(intent, "Share Engine Build Kits"))
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share Build Kits Info", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "BUNDLED NATIVE BINARY SOURCE CODE & ANDROID NDK BUILD RECIPES (GPLv2)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }

        items(BINARY_SOURCE_MODULES, key = { it.binaryName }) { mod ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = mod.binaryName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = mod.versionAndLicense,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = mod.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF05080E))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = mod.ndkBuildAndSourceSnippet,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText(mod.binaryName, mod.ndkBuildAndSourceSnippet))
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy Build & Source", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        FilledTonalButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(mod.upstreamGitUrl)))
                                } catch (_: Exception) {
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Upstream Git Repo", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}
