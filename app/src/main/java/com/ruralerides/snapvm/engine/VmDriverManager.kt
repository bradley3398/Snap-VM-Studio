package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.data.VirtualMachineEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

enum class VmDriverCategory(val label: String) {
    GRAPHICS_AERO("Graphics & Aero"),
    INTEL_HD("Intel HD Graphics"),
    VIRTIO_CORE("VirtIO & Storage"),
    AUDIO_NET("Audio & Network"),
    GUEST_TOOLS("Guest Agents & VMware")
}

enum class VmDriverPackageId(
    val title: String,
    val subtitle: String,
    val fileName: String,
    val category: VmDriverCategory,
    val primaryUrl: String,
    val fallbackUrl: String? = null,
    val githubLatestApiRepo: String? = null,
    val githubAssetPattern: String? = null,
    val approxSizeLabel: String,
    val targetOsHint: String,
    val supportedArchs: Set<String> = setOf("x86_64", "i386", "aarch64")
) {
    QXL_WIN7_SIGNED_INF_X64(
        title = "Red Hat QXL Windows 7 x64 Signed Driver (Instant INF Zip)",
        subtitle = "Official spice-space.org qxl_w7_x64.zip (qxl.inf, qxl.sys, qxldd.dll, qxl.cat). Auto-extracted onto CD root and installed via pnputil in Install_Drivers.bat to replace Standard VGA and unlock 1280x720 / 1080p 32-bit TrueColor.",
        fileName = "qxl_w7_x64.zip",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://www.spice-space.org/download/windows/qxl/qxl-0.1-24/qxl_w7_x64.zip",
        fallbackUrl = "https://www.spice-space.org/download/windows/qxl/qxl-0.1-21/qxl_w7_x64.zip",
        approxSizeLabel = "~150 KB",
        targetOsHint = "QXL Display • Windows 7 / Server 2008 R2 x64",
        supportedArchs = setOf("x86_64")
    ),
    QXL_WIN7_SIGNED_INF_X86(
        title = "Red Hat QXL Windows 7 / XP 32-bit Signed Driver (Instant INF Zip)",
        subtitle = "Official spice-space.org qxl_w7_x86.zip (32-bit qxl.inf, qxl.sys, qxldd.dll, qxl.cat). Auto-extracted onto CD root for instant pnputil / Device Manager installation.",
        fileName = "qxl_w7_x86.zip",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://www.spice-space.org/download/windows/qxl/qxl-0.1-24/qxl_w7_x86.zip",
        fallbackUrl = "https://www.spice-space.org/download/windows/qxl/qxl-0.1-21/qxl_w7_x86.zip",
        approxSizeLabel = "~140 KB",
        targetOsHint = "QXL Display • Windows 7 / XP 32-bit",
        supportedArchs = setOf("i386")
    ),
    SPICE_QXL_AERO_TOOLS(
        title = "QXL Display + SPICE Guest Tools (Win7 XDDM / Win8-11 WDDM)",
        subtitle = "Official SPICE tools for qxl-vga: installs QXL XDDM (high-res 2D, zero Code 43) on Windows 7, QXL-WDDM-DOD on Windows 8/10/11, plus SPICE vdagent & seamless mouse.",
        fileName = "spice-guest-tools-latest.exe",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe",
        approxSizeLabel = "~6 MB",
        targetOsHint = "QXL • Windows 7 (XDDM 2D) / 8-11 (WDDM-DOD)",
        supportedArchs = setOf("x86_64", "i386")
    ),
    QXL_WDDM_DOD_STANDALONE(
        title = "QXL-WDDM-DOD 0.21 Standalone Display Driver (Win8/10/11)",
        subtitle = "Direct standalone QXL WDDM Display-Only Driver MSI (for qxl-vga 128MB) — requires Windows 8 / 8.1 / 10 / 11 (Windows 7 uses QXL_WIN7_SIGNED_INF_X64 & SPICE Guest Tools).",
        fileName = "QxlWddmDod_0.21.0.0_x64.msi",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://www.spice-space.org/download/windows/qxl-wddm-dod/qxl-wddm-dod-0.21/QxlWddmDod_0.21.0.0_x64.msi",
        fallbackUrl = "https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe",
        approxSizeLabel = "~2 MB",
        targetOsHint = "QXL WDDM-DOD • Windows 8 / 10 / 11 (x64 & x86)",
        supportedArchs = setOf("x86_64", "i386")
    ),
    VIRTIO_WIN7_SP1_SIGNED_MSI(
        title = "VirtIO-Win 0.1.173-9 Windows 7 SP1 Signed MSI (QXL + NetKVM + Storage)",
        subtitle = "Final official Fedora VirtIO MSI signed with SHA-1 WHQL for unpatched Windows 7 SP1 x64 (installs QXL display, e1000/NetKVM, viostor/vioscsi, Balloon & serial drivers with zero Code 52 signature errors).",
        fileName = "virtio-win-gt-x64-0.1.173.msi",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/archive-virtio/virtio-win-0.1.173-9/virtio-win-gt-x64.msi",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win-gt-x64.msi",
        approxSizeLabel = "~12 MB",
        targetOsHint = "QXL + VirtIO • Windows 7 SP1 / Server 2008 R2 x64",
        supportedArchs = setOf("x86_64")
    ),
    VIRTIO_GPU_3D_VIRGL_WDDM(
        title = "VirtIO-GPU / VGA-GL 3D VirGL WDDM Driver (viogpudo / viogpu3d)",
        subtitle = "Exact Windows WDDM driver for VirtIO-GPU PCI, VirtIO VGA, VirtIO VGA-GL 3D & VirtIO-GPU-GL PCI 3D (live GitHub release + Fedora VirtIO-Win fallback).",
        fileName = "virtio-gpu-wddm-dod.zip",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://github.com/utmapp/virtio-gpu-wddm-dod/releases",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win-guest-tools.exe",
        githubLatestApiRepo = "utmapp/virtio-gpu-wddm-dod",
        githubAssetPattern = ".zip",
        approxSizeLabel = "~8 MB",
        targetOsHint = "VirtIO-GPU / VGA-GL 3D • Windows 8 / 10 / 11",
        supportedArchs = setOf("x86_64", "i386", "aarch64")
    ),
    MESA3D_AERO_DIRECTX_OPENGL(
        title = "Mesa3D DirectX 9-12 & OpenGL 4.6 (Auto-Extracted via 7zr.exe)",
        subtitle = "Live GitHub release of Mesa3D for Windows (MSVC). Auto-bundles official 7zr.exe so Install_Drivers.bat extracts & deploys OpenGL 4.6 / D3D9-11 for 3D apps and games on Win7/10/11.",
        fileName = "mesa3d-win-latest.7z",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://github.com/pal1000/mesa-dist-win/releases",
        githubLatestApiRepo = "pal1000/mesa-dist-win",
        githubAssetPattern = "release-msvc",
        approxSizeLabel = "~60 MB",
        targetOsHint = "All GPUs • Windows 7 / 10 / 11 (x64 & x86)",
        supportedArchs = setOf("x86_64", "i386")
    ),
    INTEL_HD_GRAPHICS_WIN7_10_X64(
        title = "Intel HD Graphics 4000 / 4600 / 530 Driver (Win7/10 x64)",
        subtitle = "Official Intel HD Graphics 15.40 / 15.33 x64 driver package (with automatic fallback to Mesa3D WDDM/DirectX layer) for Intel HD Graphics display profiles.",
        fileName = "Intel_HD_Graphics_Win64.exe",
        category = VmDriverCategory.INTEL_HD,
        primaryUrl = "https://downloadmirror.intel.com/30196/a08/win64_15.40.5171.exe",
        fallbackUrl = "https://downloadmirror.intel.com/29969/a08/win64_15.33.53.5161.exe",
        githubLatestApiRepo = "pal1000/mesa-dist-win",
        githubAssetPattern = "release-msvc",
        approxSizeLabel = "~180 MB",
        targetOsHint = "Windows 7 / 8.1 / 10 x64",
        supportedArchs = setOf("x86_64")
    ),
    INTEL_HD_GRAPHICS_WIN7_X86(
        title = "Intel HD Graphics 32-bit Driver (Win7/Vista x86)",
        subtitle = "Intel HD Graphics 15.33 32-bit package for 32-bit Windows 7 / Vista VMs using Intel HD Graphics display profiles.",
        fileName = "Intel_HD_Graphics_Win32.exe",
        category = VmDriverCategory.INTEL_HD,
        primaryUrl = "https://downloadmirror.intel.com/29969/a08/win32_15.33.53.5161.exe",
        fallbackUrl = "https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe",
        approxSizeLabel = "~95 MB",
        targetOsHint = "Windows 7 / Vista 32-bit",
        supportedArchs = setOf("i386")
    ),
    VIRTIO_WIN_GUEST_TOOLS_EXE(
        title = "VirtIO-Win All-in-One Installer (GPU, Audio, Net, NVMe/SCSI)",
        subtitle = "Official Fedora single-click installer for VirtIO-GPU, VirtIO-Sound, NetKVM Gigabit Ethernet, viostor/vioscsi, Balloon & Guest Agent.",
        fileName = "virtio-win-guest-tools.exe",
        category = VmDriverCategory.VIRTIO_CORE,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win-guest-tools.exe",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win-guest-tools.exe",
        approxSizeLabel = "~30 MB",
        targetOsHint = "Windows 7 / 10 / 11 (x64, x86, ARM64)"
    ),
    VIRTIO_WIN_GT_X64_MSI(
        title = "VirtIO-Win x64 Core Drivers MSI (NetKVM, viostor, viogpudo)",
        subtitle = "Lightweight signed x64 MSI package installing VirtIO display, Gigabit NIC, audio, and storage drivers without downloading the 700 MB full ISO.",
        fileName = "virtio-win-gt-x64.msi",
        category = VmDriverCategory.VIRTIO_CORE,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win-gt-x64.msi",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win-gt-x64.msi",
        approxSizeLabel = "~25 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedArchs = setOf("x86_64")
    ),
    VIRTIO_WIN_GT_X86_MSI(
        title = "VirtIO-Win 32-bit Core Drivers MSI (Win7/XP x86)",
        subtitle = "Signed 32-bit MSI package for VirtIO display, network, audio, and disk drivers on 32-bit Windows VMs.",
        fileName = "virtio-win-gt-x86.msi",
        category = VmDriverCategory.VIRTIO_CORE,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win-gt-x86.msi",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win-gt-x86.msi",
        approxSizeLabel = "~20 MB",
        targetOsHint = "Windows 7 / Vista / XP 32-bit",
        supportedArchs = setOf("i386")
    ),
    VIRTIO_WIN_COMPLETE_ISO(
        title = "Fedora VirtIO-Win Complete Driver Suite (Full ISO)",
        subtitle = "Complete Red Hat / Fedora VirtIO CD-ROM including ARM64, x64, and x86 signed INF folders (viostor, NetKVM, qxldod, viogpudo, viosnd).",
        fileName = "virtio-win.iso",
        category = VmDriverCategory.VIRTIO_CORE,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/stable-virtio/virtio-win.iso",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win.iso",
        approxSizeLabel = "~700 MB",
        targetOsHint = "Windows 7 / 10 / 11 / ARM64"
    ),
    SOFTGPU_DIRECTX_AERO(
        title = "SoftGPU DirectX / OpenGL / 3D Display Pack",
        subtitle = "Live GitHub release of JHRobotics SoftGPU (Mesa3D + WineD3D + DirectDraw/Direct3D 9 acceleration for legacy Windows VMs).",
        fileName = "softgpu-latest.iso",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://github.com/JHRobotics/softgpu/releases",
        githubLatestApiRepo = "JHRobotics/softgpu",
        githubAssetPattern = ".iso",
        approxSizeLabel = "~140 MB",
        targetOsHint = "Legacy Windows / 3D Acceleration",
        supportedArchs = setOf("i386", "x86_64")
    ),
    QEMU_GUEST_AGENT_X64(
        title = "QEMU Guest Agent x64 (ACPI Shutdown, Snapshots & Audio/Net Sync)",
        subtitle = "Official signed `qemu-ga-x86_64.msi` enabling clean QMP ACPI shutdown, live QCOW2 freeze/thaw snapshots, and guest telemetry.",
        fileName = "qemu-ga-x86_64.msi",
        category = VmDriverCategory.AUDIO_NET,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-qemu-ga/qemu-ga-x86_64.msi",
        approxSizeLabel = "~5 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedArchs = setOf("x86_64")
    ),
    QEMU_GUEST_AGENT_X86(
        title = "QEMU Guest Agent 32-bit (Win7/XP x86)",
        subtitle = "Official signed `qemu-ga-i386.msi` for 32-bit Windows guests.",
        fileName = "qemu-ga-i386.msi",
        category = VmDriverCategory.AUDIO_NET,
        primaryUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-qemu-ga/qemu-ga-i386.msi",
        approxSizeLabel = "~4 MB",
        targetOsHint = "Windows 7 / XP 32-bit",
        supportedArchs = setOf("i386")
    ),
    SPICE_VDAGENT_X64(
        title = "SPICE Display & Clipboard Agent (Dynamic Resolution)",
        subtitle = "Installs `spice-vdagent` service for automatic resolution matching, clipboard sharing, and smooth pointer integration.",
        fileName = "spice-vdagent-x64-0.10.0.msi",
        category = VmDriverCategory.GUEST_TOOLS,
        primaryUrl = "https://www.spice-space.org/download/windows/vdagent/vdagent-win-0.10.0/spice-vdagent-x64-0.10.0.msi",
        fallbackUrl = "https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe",
        approxSizeLabel = "~1.5 MB",
        targetOsHint = "Windows 7 / 10 / 11 x64",
        supportedArchs = setOf("x86_64")
    ),
    VMWARE_TOOLS_WIN7_XPDM(
        title = "VMware Tools 11.0.6 for Windows 7 (XPDM SVGA + VMXNET3)",
        subtitle = "Official VMware Tools 11.0.6 Windows 7 ISO (includes VMXNET3 10GbE NIC, vmmouse & SVGA-II XPDM). Note: skip WDDM SVGA 3D in QEMU to avoid Code 43.",
        fileName = "VMware-tools-windows-11.0.6.iso",
        category = VmDriverCategory.GUEST_TOOLS,
        primaryUrl = "https://packages-prod.broadcom.com/tools/releases/11.0.6/windows/VMware-tools-windows-11.0.6-15940789.iso",
        fallbackUrl = "https://packages.vmware.com/tools/releases/11.0.6/windows/VMware-tools-windows-11.0.6-15940789.iso",
        approxSizeLabel = "~140 MB",
        targetOsHint = "Windows 7 / 8.1 (x64 & x86)",
        supportedArchs = setOf("x86_64", "i386")
    ),
    WIN7_AERO_VMWARE_WDDM_TOOLS(
        title = "VMware SVGA 3D WDDM 8.17.03 (VMVGA+DXVK Aero Glass / Tools 11.3.5)",
        subtitle = "For `vmvga-aero-dxvk` (QEMU 11.2.0 VMVGA): extract & install ONLY the standalone display INF 8.17.03 via Device Manager or AERO\\INSTALL_STANDALONE_INF.CMD for Windows 7/8 Aero Glass. NOTE: On stock 2D `vmware-svga` (15AD:0405 without VMVGA), vm3d fails with Code 43.",
        fileName = "VMware-tools-windows-11.3.5.iso",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://packages-prod.broadcom.com/tools/releases/11.3.5/windows/VMware-tools-windows-11.3.5-18557794.iso",
        fallbackUrl = "https://packages.vmware.com/tools/releases/11.3.5/windows/VMware-tools-windows-11.3.5-18557794.iso",
        approxSizeLabel = "~145 MB",
        targetOsHint = "Win7/Vista Aero on `vmvga-aero-dxvk` (Standalone INF Only — Skip Full Installer)",
        supportedArchs = setOf("x86_64", "i386")
    ),
    WIN7_AERO_VIRGL_WDDM(
        title = "Windows Real 3D GPU Driver — VirGL WDDM (viogpu3d + OpenGL/D3D)",
        subtitle = "Real hardware 3D WDDM driver for QEMU `virtio-vga-gl` (`win7-aero-virgl` / `virtio-vga-gl`). Replaces broken VMware WDDM Code 43 with genuine Adreno-accelerated VirGL 3D!",
        fileName = "windows-virgl-driver.zip",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://github.com/jazzyjamesgames/windows-virgl-driver/releases",
        fallbackUrl = "https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/latest-virtio/virtio-win-guest-tools.exe",
        githubLatestApiRepo = "jazzyjamesgames/windows-virgl-driver",
        githubAssetPattern = ".zip",
        approxSizeLabel = "~6 MB",
        targetOsHint = "Win7 / Win10 / Win11 Real 3D (`win7-aero-virgl` / `virtio-vga-gl`)",
        supportedArchs = setOf("x86_64", "i386")
    ),
    VMWARE_TOOLS_WIN10_11(
        title = "VMware Tools 12.4.0 (Win10/11 VMXNET3 & PVSCSI)",
        subtitle = "Official VMware Tools 12.4.0 Windows ISO for VMXNET3 10Gbps network, PVSCSI storage, and mouse drivers.",
        fileName = "VMware-tools-windows-12.4.0.iso",
        category = VmDriverCategory.GUEST_TOOLS,
        primaryUrl = "https://packages-prod.broadcom.com/tools/releases/12.4.0/windows/VMware-tools-windows-12.4.0-23259341.iso",
        fallbackUrl = "https://packages.vmware.com/tools/releases/12.4.0/windows/VMware-tools-windows-12.4.0-23259341.iso",
        approxSizeLabel = "~150 MB",
        targetOsHint = "Windows 10 / 11 x64",
        supportedArchs = setOf("x86_64")
    ),
    VIRTUALBOX_GUEST_ADDITIONS_WIN7(
        title = "Oracle VirtualBox 6.1.50 Guest Additions ISO (Win7 VBoxSVGA/WDDM)",
        subtitle = "Official Oracle VirtualBox 6.1.50 LTS ISO with signed Windows 7 VBoxSVGA/VMSVGA drivers (matches PCI 15AD:0405 with vmware-svga).",
        fileName = "VBoxGuestAdditions_6.1.50.iso",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://download.virtualbox.org/virtualbox/6.1.50/VBoxGuestAdditions_6.1.50.iso",
        approxSizeLabel = "~62 MB",
        targetOsHint = "Windows 7 / Vista (x64 & x86) • vmware-svga",
        supportedArchs = setOf("x86_64", "i386")
    ),
    VIRTUALBOX_GUEST_ADDITIONS_7(
        title = "Oracle VirtualBox 7.0.26 Guest Additions ISO (Win10/11 VBoxSVGA)",
        subtitle = "Official Oracle VirtualBox 7.0.26 ISO with Windows 10/11 VMSVGA/VBoxSVGA graphics & guest drivers.",
        fileName = "VBoxGuestAdditions_7.0.26.iso",
        category = VmDriverCategory.GUEST_TOOLS,
        primaryUrl = "https://download.virtualbox.org/virtualbox/7.0.26/VBoxGuestAdditions_7.0.26.iso",
        approxSizeLabel = "~58 MB",
        targetOsHint = "Windows 10 / 11 x64 • vmware-svga",
        supportedArchs = setOf("x86_64")
    ),
    DXVK_DIRECTX_VULKAN(
        title = "DXVK DirectX 9/10/11 -> Vulkan Layer (for Venus/Turnip)",
        subtitle = "Official doitsujin/dxvk GitHub release translating Direct3D 8/9/10/11 calls to Vulkan for VirtIO-VGA Venus and Zink 3D acceleration.",
        fileName = "dxvk-latest.tar.gz",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://github.com/doitsujin/dxvk/releases",
        githubLatestApiRepo = "doitsujin/dxvk",
        githubAssetPattern = ".tar.gz",
        approxSizeLabel = "~10 MB",
        targetOsHint = "VirtIO Venus / Zink • Windows 10 / 11",
        supportedArchs = setOf("x86_64", "i386")
    ),
    WINFSP_VIRTIOFS_WIN(
        title = "WinFsp (Required for VirtIO-FS Shared Folder Drive)",
        subtitle = "Official winfsp/winfsp MSI installer enabling native VirtIO-FS host-to-Windows shared folder drive mapping alongside VirtIO-Win.",
        fileName = "winfsp-latest.msi",
        category = VmDriverCategory.VIRTIO_CORE,
        primaryUrl = "https://github.com/winfsp/winfsp/releases",
        githubLatestApiRepo = "winfsp/winfsp",
        githubAssetPattern = ".msi",
        approxSizeLabel = "~3 MB",
        targetOsHint = "VirtIO-FS Shared Drive • Windows 7 / 10 / 11",
        supportedArchs = setOf("x86_64", "i386", "aarch64")
    ),
    VIGEMBUS_GAMEPAD_WIN(
        title = "ViGEmBus Virtual Xbox 360 / DualShock 4 Gamepad Driver",
        subtitle = "Official nefarius/ViGEmBus signed Windows kernel bus driver for USB/Bluetooth controller passthrough & Windows PC gaming.",
        fileName = "ViGEmBus_Setup.exe",
        category = VmDriverCategory.GUEST_TOOLS,
        primaryUrl = "https://github.com/nefarius/ViGEmBus/releases",
        githubLatestApiRepo = "nefarius/ViGEmBus",
        githubAssetPattern = ".exe",
        approxSizeLabel = "~4 MB",
        targetOsHint = "Controllers & Games • Windows 10 / 11",
        supportedArchs = setOf("x86_64", "i386")
    ),
    VIRTUAL_DISPLAY_120HZ_HDR(
        title = "Virtual Display Driver 120/144Hz HDR (High-Refresh WDDM)",
        subtitle = "Official VirtualDrivers/Virtual-Display-Driver enabling custom 90/120/144 Hz refresh rates, ultra-wide modes & HDR on Windows.",
        fileName = "VirtualDisplayDriver.zip",
        category = VmDriverCategory.GRAPHICS_AERO,
        primaryUrl = "https://github.com/VirtualDrivers/Virtual-Display-Driver/releases",
        githubLatestApiRepo = "VirtualDrivers/Virtual-Display-Driver",
        githubAssetPattern = ".zip",
        approxSizeLabel = "~5 MB",
        targetOsHint = "120/144 Hz Display Modes • Windows 10 / 11",
        supportedArchs = setOf("x86_64", "aarch64")
    )
}

data class VmDriverDownloadState(
    val driverId: VmDriverPackageId,
    val isDownloading: Boolean = false,
    val isPackagingIso: Boolean = false,
    val isDownloaded: Boolean = false,
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val localFilePath: String? = null,
    val statusMessage: String = "Ready to download"
)

data class VmPackagedDriverIsoInfo(
    val vmId: Int,
    val isoPath: String,
    val isoFileName: String,
    val isoSizeBytes: Long,
    val includedFiles: List<String>
)

/**
 * Per-VM real HTTPS driver download & automatic ISO-9660/Joliet packaging manager.
 * Downloads real driver binaries into `filesDir/vm_drivers/vm_<id>/` and automatically
 * packages them into a mountable `.iso` CD-ROM image at `filesDir/driver_isos/vm_<id>_drivers.iso`.
 */
class VmDriverManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val httpClient = SnapNetworkDnsResolver.newClientBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    // Keyed by "${vmId}_${driverId.name}" so each VM tracks its own downloaded drivers cleanly
    private val _driverStates = MutableStateFlow<Map<String, VmDriverDownloadState>>(emptyMap())
    val driverStates: StateFlow<Map<String, VmDriverDownloadState>> = _driverStates.asStateFlow()

    private val _packagedIsos = MutableStateFlow<Map<Int, VmPackagedDriverIsoInfo>>(emptyMap())
    val packagedIsos: StateFlow<Map<Int, VmPackagedDriverIsoInfo>> = _packagedIsos.asStateFlow()

    private val _isPackagingForVm = MutableStateFlow<Map<Int, Boolean>>(emptyMap())
    val isPackagingForVm: StateFlow<Map<Int, Boolean>> = _isPackagingForVm.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()

    private fun vmDriversDir(vmId: Int): File =
        File(File(context.filesDir, "vm_drivers"), "vm_$vmId").apply { mkdirs() }

    private fun packagedIsoFile(vmId: Int): File =
        File(File(context.filesDir, "driver_isos").apply { mkdirs() }, "vm_${vmId}_drivers.iso")

    fun stateKey(vmId: Int, driverId: VmDriverPackageId): String = "${vmId}_${driverId.name}"

    fun refreshStateForVm(vmId: Int) {
        val dir = vmDriversDir(vmId)
        val updated = _driverStates.value.toMutableMap()
        for (drv in VmDriverPackageId.entries) {
            val key = stateKey(vmId, drv)
            if (activeJobs[key]?.isActive == true) continue
            val existing = findDownloadedFileForDriver(dir, drv)
            updated[key] = if (existing != null && existing.length() > 1024L) {
                VmDriverDownloadState(
                    driverId = drv,
                    isDownloaded = true,
                    progressPercent = 100,
                    bytesDownloaded = existing.length(),
                    totalBytes = existing.length(),
                    localFilePath = existing.absolutePath,
                    statusMessage = "Downloaded (${DiskImageParser.formatSize(existing.length())})"
                )
            } else {
                VmDriverDownloadState(
                    driverId = drv,
                    isDownloaded = false,
                    statusMessage = "Ready (${drv.approxSizeLabel})"
                )
            }
        }
        _driverStates.value = updated

        val iso = packagedIsoFile(vmId)
        if (iso.exists() && iso.length() > 32768L) {
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.map { it.name } ?: emptyList()
            _packagedIsos.update {
                it + (vmId to VmPackagedDriverIsoInfo(
                    vmId = vmId,
                    isoPath = iso.absolutePath,
                    isoFileName = iso.name,
                    isoSizeBytes = iso.length(),
                    includedFiles = files
                ))
            }
        }
    }

    fun recommendedDriverIdsForVm(vm: VirtualMachineEntity): Set<VmDriverPackageId> =
        Companion.recommendedDriverIdsForVm(vm)

    /**
     * Picks the best instant QXL display driver package for 1-tap hot-mounting onto a Windows VM:
     * - 32-bit Windows (`i386`): `QXL_WIN7_SIGNED_INF_X86` (`qxl_w7_x86.zip`, ~140 KB)
     * - Windows 7 / Vista / Aero 3D x64: `QXL_WIN7_SIGNED_INF_X64` (`qxl_w7_x64.zip`, ~150 KB)
     * - Windows 8 / 10 / 11 x64: `QXL_WDDM_DOD_STANDALONE` (`QxlWddmDod_0.21.0.0_x64.msi`, ~2 MB)
     */
    fun quickQxlDriverPackageForVm(vm: VirtualMachineEntity): VmDriverPackageId {
        if (vm.architecture == QemuCommandBuilder.ARCH_I386) {
            return VmDriverPackageId.QXL_WIN7_SIGNED_INF_X86
        }
        val nameLow = "${vm.name} ${vm.primaryImageName} ${vm.driverIsoName.orEmpty()}".lowercase()
        val isWin8OrNewer = nameLow.contains("win10") || nameLow.contains("windows 10") ||
            nameLow.contains("win11") || nameLow.contains("windows 11") ||
            nameLow.contains("win8") || nameLow.contains("windows 8") ||
            nameLow.contains("2016") || nameLow.contains("2019") || nameLow.contains("2022")
        return if (isWin8OrNewer && vm.gpuAccelMode != "AERO_WDDM_3D") {
            VmDriverPackageId.QXL_WDDM_DOD_STANDALONE
        } else {
            VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64
        }
    }

    fun downloadAndAutoPackageDriver(
        vm: VirtualMachineEntity,
        driverId: VmDriverPackageId,
        onPackagedIsoReady: (isoFile: File, summaryMessage: String) -> Unit
    ) {
        val key = stateKey(vm.id, driverId)
        activeJobs[key]?.cancel()

        activeJobs[key] = scope.launch(Dispatchers.IO) {
            updateDriverState(key, driverId) {
                it.copy(
                    isDownloading = true,
                    isPackagingIso = false,
                    progressPercent = 0,
                    statusMessage = "Resolving live download URL..."
                )
            }

            val dir = vmDriversDir(vm.id)
            val candidateUrls = mutableListOf<Pair<String, String>>() // url to targetFileName

            // 1. If GitHub API repo is configured, resolve the live latest release asset first
            if (driverId.githubLatestApiRepo != null && driverId.primaryUrl.contains("github.com")) {
                val resolved = resolveGitHubLatestReleaseAsset(driverId.githubLatestApiRepo, driverId.githubAssetPattern)
                if (resolved != null) {
                    candidateUrls.add(resolved)
                }
            } else {
                candidateUrls.add(driverId.primaryUrl to driverId.fileName)
            }

            if (!driverId.fallbackUrl.isNullOrBlank()) {
                val fbName = driverId.fallbackUrl.substringAfterLast('/').substringBefore('?').ifBlank { driverId.fileName }
                candidateUrls.add(driverId.fallbackUrl to fbName)
            }
            if (driverId.githubLatestApiRepo != null && !driverId.primaryUrl.contains("github.com")) {
                val resolved = resolveGitHubLatestReleaseAsset(driverId.githubLatestApiRepo, driverId.githubAssetPattern)
                if (resolved != null) {
                    candidateUrls.add(resolved)
                }
            }

            var downloadedFile: File? = null
            var lastError = "No reachable mirror"

            for ((url, fileName) in candidateUrls) {
                if (!isActive) throw CancellationException()
                val outFile = File(dir, sanitizeFileName(fileName))
                val partFile = File(dir, "${outFile.name}.part")
                try {
                    updateDriverState(key, driverId) {
                        it.copy(statusMessage = "Connecting to ${url.substringAfter("://").substringBefore('/')}...")
                    }
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "SnapVM-Studio/11.2.0 (Android; OkHttp)")
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            lastError = "HTTP ${resp.code} from ${url.substringAfter("://").substringBefore('/')}"
                            return@use
                        }
                        val body = resp.body ?: run {
                            lastError = "Empty response body"
                            return@use
                        }
                        val contentType = resp.header("Content-Type").orEmpty().lowercase()
                        if (contentType.contains("text/html")) {
                            lastError = "Mirror returned HTML redirect page"
                            return@use
                        }
                        val total = body.contentLength()
                        var downloaded = 0L
                        var lastUiUpdate = 0L
                        FileOutputStream(partFile).use { fos ->
                            val buf = ByteArray(32768)
                            val stream = body.byteStream()
                            while (isActive) {
                                val read = stream.read(buf)
                                if (read == -1) break
                                fos.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdate >= 220L) {
                                    lastUiUpdate = now
                                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 0
                                    updateDriverState(key, driverId) {
                                        it.copy(
                                            isDownloading = true,
                                            progressPercent = pct,
                                            bytesDownloaded = downloaded,
                                            totalBytes = total,
                                            statusMessage = if (total > 0L) {
                                                "Downloading $pct% (${DiskImageParser.formatSize(downloaded)} / ${DiskImageParser.formatSize(total)})"
                                            } else {
                                                "Downloading ${DiskImageParser.formatSize(downloaded)}..."
                                            }
                                        )
                                    }
                                }
                            }
                            fos.flush()
                        }
                        if (!isActive) {
                            partFile.delete()
                            throw CancellationException()
                        }
                        val complete = total <= 0L || downloaded >= total
                        if (complete && partFile.exists() && partFile.length() > 1024L) {
                            ContainerLockManager.unlinkBeforeWrite(outFile)
                            if (!partFile.renameTo(outFile)) {
                                partFile.copyTo(outFile, overwrite = true)
                                partFile.delete()
                            }
                            downloadedFile = outFile
                        } else {
                            partFile.delete()
                            if (!complete) {
                                lastError = "Incomplete download ($downloaded / $total bytes)"
                            }
                        }
                    }
                    if (downloadedFile != null) break
                } catch (e: CancellationException) {
                    partFile.delete()
                    updateDriverState(key, driverId) {
                        it.copy(isDownloading = false, isPackagingIso = false, statusMessage = "Download cancelled")
                    }
                    throw e
                } catch (e: Exception) {
                    partFile.delete()
                    lastError = e.message ?: e.javaClass.simpleName
                }
            }

            val finalFile = downloadedFile
            if (finalFile == null) {
                updateDriverState(key, driverId) {
                    it.copy(
                        isDownloading = false,
                        isPackagingIso = false,
                        statusMessage = "Download failed: $lastError"
                    )
                }
                return@launch
            }

            updateDriverState(key, driverId) {
                it.copy(
                    isDownloading = false,
                    isPackagingIso = true,
                    isDownloaded = true,
                    progressPercent = 100,
                    bytesDownloaded = finalFile.length(),
                    totalBytes = finalFile.length(),
                    localFilePath = finalFile.absolutePath,
                    statusMessage = "Packaging into ISO-9660 CD-ROM..."
                )
            }

            // If the user downloaded a full standalone .iso AND it is the only file for this VM,
            // mount it directly without re-wrapping a 700MB ISO inside an ISO; otherwise package all
            // downloaded driver binaries/installers for this VM into vm_<id>_drivers.iso!
            val allVmDriverFiles = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0L }
                ?: listOf(finalFile)

            val nonIsoFiles = allVmDriverFiles.filter { !it.name.endsWith(".iso", ignoreCase = true) }

            if (finalFile.name.endsWith(".iso", ignoreCase = true)) {
                _packagedIsos.update {
                    it + (vm.id to VmPackagedDriverIsoInfo(
                        vmId = vm.id,
                        isoPath = finalFile.absolutePath,
                        isoFileName = finalFile.name,
                        isoSizeBytes = finalFile.length(),
                        includedFiles = listOf(finalFile.name)
                    ))
                }
                updateDriverState(key, driverId) {
                    it.copy(
                        isPackagingIso = false,
                        statusMessage = "Mounted ISO (${DiskImageParser.formatSize(finalFile.length())})"
                    )
                }
                onPackagedIsoReady(finalFile, "Downloaded & mounted '${finalFile.name}' on '${vm.name}'")
            } else {
                val packaged = packageAllDownloadedForVmSync(vm, filesOverride = nonIsoFiles.ifEmpty { allVmDriverFiles })
                updateDriverState(key, driverId) {
                    it.copy(
                        isPackagingIso = false,
                        statusMessage = "Packaged into ${packaged.isoFile.name} (${packaged.includedFileCount} files)"
                    )
                }
                onPackagedIsoReady(
                    packaged.isoFile,
                    "Downloaded '${finalFile.name}' & auto-packaged ${packaged.includedFileCount} file(s) into '${packaged.isoFile.name}' (${DiskImageParser.formatSize(packaged.isoSizeBytes)})"
                )
            }
        }
    }

    fun downloadCustomUrlAndPackage(
        vm: VirtualMachineEntity,
        rawUrl: String,
        onResult: (isoFile: File?, message: String) -> Unit
    ) {
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            onResult(null, "Please enter a valid http:// or https:// driver download URL")
            return
        }
        scope.launch(Dispatchers.IO) {
            _isPackagingForVm.update { it + (vm.id to true) }
            val dir = vmDriversDir(vm.id)
            val guessName = sanitizeFileName(
                cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { "custom_driver_${System.currentTimeMillis()}.exe" }
            )
            val outFile = File(dir, guessName)
            val partFile = File(dir, "$guessName.part")
            try {
                val req = Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", "SnapVM-Studio/11.2.0 (Android; OkHttp)")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        onResult(null, "Custom driver download failed: HTTP ${resp.code}")
                        return@launch
                    }
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html")) {
                        onResult(null, "URL returned an HTML webpage instead of a direct driver binary")
                        return@launch
                    }
                    val body = resp.body ?: run {
                        onResult(null, "Empty response from URL")
                        return@launch
                    }
                    FileOutputStream(partFile).use { fos ->
                        body.byteStream().copyTo(fos, 32768)
                    }
                }
                if (outFile.exists()) outFile.delete()
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                if (outFile.name.endsWith(".iso", ignoreCase = true)) {
                    onResult(outFile, "Downloaded & mounted custom ISO '${outFile.name}'")
                } else {
                    val allNonIso = dir.listFiles()
                        ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".iso", ignoreCase = true) }
                        ?: listOf(outFile)
                    val res = packageAllDownloadedForVmSync(vm, filesOverride = allNonIso)
                    onResult(
                        res.isoFile,
                        "Downloaded '${outFile.name}' & auto-packaged into '${res.isoFile.name}' (${DiskImageParser.formatSize(res.isoSizeBytes)})"
                    )
                }
            } catch (e: Exception) {
                partFile.delete()
                onResult(null, "Custom driver download failed: ${e.message}")
            } finally {
                _isPackagingForVm.update { it + (vm.id to false) }
                refreshStateForVm(vm.id)
            }
        }
    }

    fun repackageAllForVm(
        vm: VirtualMachineEntity,
        onComplete: (isoFile: File?, message: String) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            _isPackagingForVm.update { it + (vm.id to true) }
            try {
                val dir = vmDriversDir(vm.id)
                val files = dir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".iso", ignoreCase = true) && it.length() > 0L }
                    ?: emptyList()
                if (files.isEmpty()) {
                    val existingIso = dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".iso", ignoreCase = true) }
                    if (existingIso != null) {
                        onComplete(existingIso, "Mounted downloaded ISO '${existingIso.name}' on '${vm.name}'")
                        return@launch
                    }
                    // Still allow building the Display WDDM/LDDM Diagnostics helper ISO immediately
                    val helperResult = packageAllDownloadedForVmSync(vm, filesOverride = emptyList())
                    onComplete(
                        helperResult.isoFile,
                        "Built & mounted Driver Helper ISO '${helperResult.isoFile.name}' — download SPICE QXL + Mesa3D and tap Build & Mount ISO to bundle auto-extracted 3D/display drivers."
                    )
                    return@launch
                }
                val result = packageAllDownloadedForVmSync(vm, filesOverride = files)
                onComplete(
                    result.isoFile,
                    "Packaged ${result.includedFileCount} file(s) into '${result.isoFile.name}' (${DiskImageParser.formatSize(result.isoSizeBytes)})"
                )
            } catch (e: Exception) {
                onComplete(null, "Failed to build driver ISO: ${e.message}")
            } finally {
                _isPackagingForVm.update { it + (vm.id to false) }
                refreshStateForVm(vm.id)
            }
        }
    }

    fun cancelDownload(vmId: Int, driverId: VmDriverPackageId) {
        val key = stateKey(vmId, driverId)
        activeJobs[key]?.cancel()
        activeJobs.remove(key)
    }

    private fun packageAllDownloadedForVmSync(
        vm: VirtualMachineEntity,
        filesOverride: List<File>
    ): IsoImagePackager.PackagedIsoResult {
        _isPackagingForVm.update { it + (vm.id to true) }
        return try {
            val outIso = packagedIsoFile(vm.id)
            val safeVol = "SNAPVM_DRV_${vm.id}"
            val stagedInputs = filesOverride.toMutableList()
            val needs7zExtractor = stagedInputs.any { it.name.endsWith(".7z", ignoreCase = true) } &&
                stagedInputs.none { it.name.equals("7zr.exe", ignoreCase = true) }
            if (needs7zExtractor) {
                ensureSevenZipExtractorSync()?.let { sevenZr ->
                    stagedInputs.add(sevenZr)
                }
            }
            val result = IsoImagePackager.packageFilesToIso(
                sourceFiles = stagedInputs,
                outputIsoFile = outIso,
                volumeLabel = safeVol,
                extractZipArchives = true
            )
            _packagedIsos.update {
                it + (vm.id to VmPackagedDriverIsoInfo(
                    vmId = vm.id,
                    isoPath = result.isoFile.absolutePath,
                    isoFileName = result.isoFile.name,
                    isoSizeBytes = result.isoSizeBytes,
                    includedFiles = stagedInputs.map { f -> f.name }
                ))
            }
            result
        } finally {
            _isPackagingForVm.update { it + (vm.id to false) }
        }
    }

    /**
     * Downloads and caches the official standalone 7-Zip console extractor (`7zr.exe`, ~600 KB)
     * from 7-zip.org so Windows 7/8/10/11 guests can automatically extract `.7z` driver archives
     * (such as Mesa3D) directly from `Install_Drivers.bat` without needing pre-installed 7-Zip.
     */
    private fun ensureSevenZipExtractorSync(): File? {
        val toolsDir = File(File(context.filesDir, "vm_drivers"), "tools").apply { mkdirs() }
        val target = File(toolsDir, "7zr.exe")
        if (target.exists() && target.length() > 100_000L && isValidPeExecutable(target)) {
            return target
        }
        val part = File(toolsDir, "7zr.exe.part")
        return try {
            val req = Request.Builder()
                .url("https://www.7-zip.org/a/7zr.exe")
                .header("User-Agent", "SnapVM-Studio/11.2.0 (Android; OkHttp)")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                FileOutputStream(part).use { fos ->
                    body.byteStream().copyTo(fos, 32768)
                }
            }
            if (part.exists() && part.length() > 100_000L && isValidPeExecutable(part)) {
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                target
            } else {
                part.delete()
                null
            }
        } catch (_: Exception) {
            part.delete()
            null
        }
    }

    private fun isValidPeExecutable(file: File): Boolean {
        return try {
            val header = ByteArray(2)
            file.inputStream().use { it.read(header) }
            header[0] == 'M'.code.toByte() && header[1] == 'Z'.code.toByte()
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveGitHubLatestReleaseAsset(repo: String, pattern: String?): Pair<String, String>? {
        fun matchFromRelease(root: JSONObject): Pair<String, String>? {
            val assets = root.optJSONArray("assets") ?: return null
            var fallbackPair: Pair<String, String>? = null
            for (i in 0 until assets.length()) {
                val item = assets.getJSONObject(i)
                val name = item.optString("name", "")
                val url = item.optString("browser_download_url", "")
                if (url.isBlank() || name.isBlank()) continue
                if (fallbackPair == null) fallbackPair = url to name
                if (pattern == null || name.contains(pattern, ignoreCase = true)) {
                    return url to name
                }
            }
            return fallbackPair
        }

        // 1. Try /releases/latest first via UpstreamRepoCacheManager (ETag + 60m TTL + rate-limit fallback)
        runCatching {
            val cached = UpstreamRepoCacheManager.fetchText(
                cacheDir = context.cacheDir,
                url = "https://api.github.com/repos/$repo/releases/latest",
                acceptHeader = "application/vnd.github+json",
                client = httpClient
            ).getOrNull()
            val jsonText = cached?.bodyText
            if (!jsonText.isNullOrBlank()) {
                matchFromRelease(JSONObject(jsonText))?.let { return it }
            }
        }

        // 2. Fallback to /releases?per_page=5 via UpstreamRepoCacheManager (covers prereleases/non-latest tags)
        return runCatching {
            val cached = UpstreamRepoCacheManager.fetchText(
                cacheDir = context.cacheDir,
                url = "https://api.github.com/repos/$repo/releases?per_page=5",
                acceptHeader = "application/vnd.github+json",
                client = httpClient
            ).getOrNull() ?: return null
            val jsonText = cached.bodyText.trim()
            if (!jsonText.startsWith("[")) return null
            val arr = JSONArray(jsonText)
            for (r in 0 until arr.length()) {
                val rel = arr.optJSONObject(r) ?: continue
                matchFromRelease(rel)?.let { return it }
            }
            null
        }.getOrNull()
    }

    private fun findDownloadedFileForDriver(dir: File, driver: VmDriverPackageId): File? {
        val exact = File(dir, driver.fileName)
        if (exact.exists() && exact.length() > 1024L) return exact
        // Match GitHub-resolved or fallback filenames
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 1024L } ?: return null
        return when (driver) {
            VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64 ->
                files.firstOrNull { it.name.contains("qxl_w7_x64", ignoreCase = true) }
            VmDriverPackageId.QXL_WIN7_SIGNED_INF_X86 ->
                files.firstOrNull { it.name.contains("qxl_w7_x86", ignoreCase = true) }
            VmDriverPackageId.VIRTIO_WIN7_SP1_SIGNED_MSI ->
                files.firstOrNull { it.name.contains("0.1.173", ignoreCase = true) }
            VmDriverPackageId.VIRTIO_GPU_3D_VIRGL_WDDM ->
                files.firstOrNull { it.name.contains("virtio-gpu", ignoreCase = true) || it.name.contains("viogpu", ignoreCase = true) }
            VmDriverPackageId.QXL_WDDM_DOD_STANDALONE ->
                files.firstOrNull { it.name.contains("qxlwddmdod", ignoreCase = true) || it.name.contains("qxl-wddm-dod", ignoreCase = true) }
            VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL ->
                files.firstOrNull { it.name.contains("mesa", ignoreCase = true) }
            VmDriverPackageId.SOFTGPU_DIRECTX_AERO ->
                files.firstOrNull { it.name.contains("softgpu", ignoreCase = true) }
            VmDriverPackageId.INTEL_HD_GRAPHICS_WIN7_10_X64 ->
                files.firstOrNull { it.name.contains("win64_15", ignoreCase = true) || it.name.contains("Intel_HD_Graphics_Win64", ignoreCase = true) }
            VmDriverPackageId.INTEL_HD_GRAPHICS_WIN7_X86 ->
                files.firstOrNull { it.name.contains("win32_15", ignoreCase = true) || it.name.contains("Intel_HD_Graphics_Win32", ignoreCase = true) }
            VmDriverPackageId.VMWARE_TOOLS_WIN7_XPDM ->
                files.firstOrNull { it.name.contains("11.0.6", ignoreCase = true) }
            VmDriverPackageId.WIN7_AERO_VMWARE_WDDM_TOOLS ->
                files.firstOrNull { it.name.contains("11.3.5", ignoreCase = true) }
            VmDriverPackageId.WIN7_AERO_VIRGL_WDDM ->
                files.firstOrNull { it.name.contains("virgl", ignoreCase = true) || it.name.contains("viogpu3d", ignoreCase = true) }
            VmDriverPackageId.VMWARE_TOOLS_WIN10_11 ->
                files.firstOrNull { it.name.contains("12.4.0", ignoreCase = true) }
            VmDriverPackageId.VIRTUALBOX_GUEST_ADDITIONS_WIN7 ->
                files.firstOrNull { it.name.contains("VBoxGuestAdditions_6.1", ignoreCase = true) }
            VmDriverPackageId.VIRTUALBOX_GUEST_ADDITIONS_7 ->
                files.firstOrNull { it.name.contains("VBoxGuestAdditions_7.0", ignoreCase = true) }
            VmDriverPackageId.DXVK_DIRECTX_VULKAN ->
                files.firstOrNull { it.name.contains("dxvk", ignoreCase = true) }
            VmDriverPackageId.WINFSP_VIRTIOFS_WIN ->
                files.firstOrNull { it.name.contains("winfsp", ignoreCase = true) }
            VmDriverPackageId.VIGEMBUS_GAMEPAD_WIN ->
                files.firstOrNull { it.name.contains("vigembus", ignoreCase = true) }
            VmDriverPackageId.VIRTUAL_DISPLAY_120HZ_HDR ->
                files.firstOrNull { it.name.contains("virtualdisplay", ignoreCase = true) || it.name.contains("vdd", ignoreCase = true) }
            else -> null
        }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80).ifBlank { "driver.bin" }

    private fun updateDriverState(
        key: String,
        driverId: VmDriverPackageId,
        transform: (VmDriverDownloadState) -> VmDriverDownloadState
    ) {
        _driverStates.update { current ->
            val prev = current[key] ?: VmDriverDownloadState(driverId = driverId)
            current + (key to transform(prev))
        }
    }

    companion object {
        private const val GLOBAL_CUSTOM_DRIVER_ISO_POINTER = "default_custom_driver_iso.txt"

        fun customDriverIsosDir(context: Context): File =
            File(context.filesDir, "driver_isos").apply { mkdirs() }

        private fun defaultCustomDriverIsoPointerFile(context: Context): File =
            File(customDriverIsosDir(context), GLOBAL_CUSTOM_DRIVER_ISO_POINTER)

        /**
         * Returns the remembered global custom extracted driver ISO for `vmvga-aero-dxvk` VMs,
         * or null if none is saved or the cached file no longer exists.
         */
        fun getGlobalDefaultCustomDriverIso(context: Context): File? {
            val pointer = defaultCustomDriverIsoPointerFile(context)
            if (!pointer.isFile) return null
            val path = runCatching { pointer.readText().trim() }.getOrNull().orEmpty()
            if (path.isBlank()) return null
            return File(path).takeIf { it.isFile && it.length() > 0L }
        }

        /**
         * Sets or clears the global default custom extracted driver ISO remembered for `vmvga-aero-dxvk` VMs.
         */
        fun setGlobalDefaultCustomDriverIso(context: Context, isoFile: File?) {
            val pointer = defaultCustomDriverIsoPointerFile(context)
            runCatching {
                if (isoFile != null && isoFile.isFile && isoFile.length() > 0L) {
                    pointer.writeText(isoFile.absolutePath)
                } else if (pointer.exists()) {
                    pointer.delete()
                }
            }
        }

        /**
         * Lists cached custom extracted driver `.iso` files stored in `files/driver_isos/`.
         */
        fun listCachedCustomDriverIsos(context: Context): List<File> =
            customDriverIsosDir(context)
                .listFiles { f -> f.isFile && f.name.endsWith(".iso", ignoreCase = true) && f.length() > 0L }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()

        /**
         * Copies a user-supplied extracted driver ISO picked via SAF into persistent `files/driver_isos/`
         * storage so it survives across VMs and app restarts without losing temporary SAF grants.
         */
        fun importCustomDriverIso(
            context: Context,
            safUri: android.net.Uri,
            displayName: String,
            setAsVmvgaDefault: Boolean = true
        ): File? = runCatching {
            val safeBase = displayName
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .trim('_')
                .ifBlank { "custom_drivers.iso" }
            val fileName = when {
                safeBase.startsWith("custom_", ignoreCase = true) && safeBase.endsWith(".iso", ignoreCase = true) -> safeBase
                safeBase.endsWith(".iso", ignoreCase = true) -> "custom_$safeBase"
                else -> "custom_${safeBase}.iso"
            }
            val dest = File(customDriverIsosDir(context), fileName)
            val tmp = File(customDriverIsosDir(context), "${fileName}.part")
            val input = context.contentResolver.openInputStream(safUri) ?: return@runCatching null
            input.use { src ->
                FileOutputStream(tmp).use { out ->
                    src.copyTo(out, bufferSize = 64 * 1024)
                    out.flush()
                }
            }
            if (!tmp.exists() || tmp.length() == 0L) {
                tmp.delete()
                return@runCatching null
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            if (setAsVmvgaDefault) {
                setGlobalDefaultCustomDriverIso(context, dest)
            }
            dest
        }.getOrNull()

        fun recommendedDriverIdsForVm(vm: VirtualMachineEntity): Set<VmDriverPackageId> {
            val rec = mutableSetOf<VmDriverPackageId>()
            val isArm64 = vm.architecture == QemuCommandBuilder.ARCH_AARCH64
            val is32Bit = vm.architecture == QemuCommandBuilder.ARCH_I386
            val nameLow = "${vm.name} ${vm.primaryImageName} ${vm.driverIsoName.orEmpty()}".lowercase()
            val isWinXp = nameLow.contains("winxp") || nameLow.contains("win xp") || nameLow.contains("windows xp") ||
                nameLow.contains("xp x64") || nameLow.contains("xpx64") || nameLow.contains("server 2003") || nameLow.contains("win2003")
            val isWin7 = nameLow.contains("win7") || nameLow.contains("win 7") || nameLow.contains("windows 7") || nameLow.contains("vista")
            val isWin = vm.osFamily.equals("Windows", ignoreCase = true) || nameLow.contains("win")

            if (isArm64) {
                rec.add(VmDriverPackageId.VIRTIO_GPU_3D_VIRGL_WDDM)
                rec.add(VmDriverPackageId.VIRTIO_WIN_GUEST_TOOLS_EXE)
                rec.add(VmDriverPackageId.VIRTIO_WIN_COMPLETE_ISO)
                rec.add(VmDriverPackageId.WINFSP_VIRTIOFS_WIN)
                rec.add(VmDriverPackageId.VIRTUAL_DISPLAY_120HZ_HDR)
                return rec
            }

            if (isWin && isWinXp) {
                rec.add(VmDriverPackageId.SOFTGPU_DIRECTX_AERO)
                rec.add(VmDriverPackageId.VIRTIO_WIN_COMPLETE_ISO)
                if (vm.vgaCard == "vmware-svga") {
                    rec.add(VmDriverPackageId.VMWARE_TOOLS_WIN7_XPDM)
                }
                rec.add(if (is32Bit) VmDriverPackageId.QEMU_GUEST_AGENT_X86 else VmDriverPackageId.QEMU_GUEST_AGENT_X64)
                return rec
            }

            if (isWin) {
                when (vm.vgaCard) {
                    "virtio-vga", "virtio-vga-gl", "virtio-vga-venus", "virtio-gpu-pci", "virtio-gpu-gl-pci", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga" -> {
                        if (!isWin7) {
                            rec.add(VmDriverPackageId.VIRTIO_GPU_3D_VIRGL_WDDM)
                            rec.add(VmDriverPackageId.VIRTIO_WIN_GUEST_TOOLS_EXE)
                        }
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                        if (!isWin7 && (vm.gpuAccelMode == "VULKAN_VENUS" || vm.vgaCard.contains("venus") || vm.vgaCard.contains("rutabaga"))) {
                            rec.add(VmDriverPackageId.DXVK_DIRECTX_VULKAN)
                        }
                    }
                    "qxl-vga", "qxl" -> {
                        if (is32Bit) {
                            rec.add(VmDriverPackageId.QXL_WIN7_SIGNED_INF_X86)
                        } else if (isWin7 || vm.gpuAccelMode == "AERO_WDDM_3D") {
                            rec.add(VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64)
                        } else {
                            rec.add(VmDriverPackageId.QXL_WDDM_DOD_STANDALONE)
                        }
                        rec.add(VmDriverPackageId.SPICE_QXL_AERO_TOOLS)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                    }
                    "vmware-svga", "vmware-svga-3d", "win7-aero-svga3d" -> {
                        if (vm.vgaCard == "win7-aero-svga3d" || vm.vgaCard == "vmware-svga-3d") {
                            rec.add(VmDriverPackageId.WIN7_AERO_VMWARE_WDDM_TOOLS)
                        }
                        rec.add(if (isWin7) VmDriverPackageId.VIRTUALBOX_GUEST_ADDITIONS_WIN7 else VmDriverPackageId.VIRTUALBOX_GUEST_ADDITIONS_7)
                        rec.add(if (isWin7) VmDriverPackageId.VMWARE_TOOLS_WIN7_XPDM else VmDriverPackageId.VMWARE_TOOLS_WIN10_11)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                        rec.add(VmDriverPackageId.SOFTGPU_DIRECTX_AERO)
                    }
                    "vmvga-aero-dxvk" -> {
                        rec.add(VmDriverPackageId.WIN7_AERO_VMWARE_WDDM_TOOLS)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                        if (isWin7) {
                            rec.add(if (is32Bit) VmDriverPackageId.QXL_WIN7_SIGNED_INF_X86 else VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64)
                        }
                    }
                    "retro-3dfx-softgpu" -> {
                        rec.add(VmDriverPackageId.SOFTGPU_DIRECTX_AERO)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                    }
                    "win7-aero-virgl" -> {
                        rec.add(VmDriverPackageId.WIN7_AERO_VIRGL_WDDM)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                        rec.add(if (is32Bit) VmDriverPackageId.QXL_WIN7_SIGNED_INF_X86 else VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64)
                    }
                    "intel-hd-graphics", "intel-gvt-vgpu" -> {
                        rec.add(if (is32Bit) VmDriverPackageId.INTEL_HD_GRAPHICS_WIN7_X86 else VmDriverPackageId.INTEL_HD_GRAPHICS_WIN7_10_X64)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                    }
                    "bochs-display", "secondary-vga", "std", "cirrus-vga", "ati-vga", "ati-rage128", "ati-rv100" -> {
                        rec.add(VmDriverPackageId.SOFTGPU_DIRECTX_AERO)
                        rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                    }
                    else -> {
                        rec.add(VmDriverPackageId.SPICE_QXL_AERO_TOOLS)
                        if (!isWin7) {
                            rec.add(VmDriverPackageId.VIRTIO_GPU_3D_VIRGL_WDDM)
                        }
                    }
                }
                if (isWin7 || vm.gpuAccelMode == "AERO_WDDM_3D") {
                    rec.add(if (is32Bit) VmDriverPackageId.QXL_WIN7_SIGNED_INF_X86 else VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64)
                    rec.add(VmDriverPackageId.SPICE_QXL_AERO_TOOLS)
                    rec.add(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL)
                }
                if (!is32Bit && !isWin7) {
                    rec.add(VmDriverPackageId.VIRTUAL_DISPLAY_120HZ_HDR)
                }
                rec.add(VmDriverPackageId.WINFSP_VIRTIOFS_WIN)
                if (VmDriverPackageId.VIRTIO_WIN_GUEST_TOOLS_EXE !in rec) {
                    rec.add(
                        when {
                            is32Bit -> VmDriverPackageId.VIRTIO_WIN_GT_X86_MSI
                            isWin7 -> VmDriverPackageId.VIRTIO_WIN7_SP1_SIGNED_MSI
                            else -> VmDriverPackageId.VIRTIO_WIN_GT_X64_MSI
                        }
                    )
                }
                rec.add(if (is32Bit) VmDriverPackageId.QEMU_GUEST_AGENT_X86 else VmDriverPackageId.QEMU_GUEST_AGENT_X64)
            } else {
                rec.add(VmDriverPackageId.QEMU_GUEST_AGENT_X64)
            }
            return rec
        }
    }
}
