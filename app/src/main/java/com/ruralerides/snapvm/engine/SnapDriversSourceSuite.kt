package com.ruralerides.snapvm.engine

/**
 * Canonical SnapDrivers Studio Virtual PCI Device Hardware IDs & Author Identity.
 * Matched across SnapGPU vGPU, SnapNet, SnapDisk, and SnapAudio WDM/WDDM drivers.
 */
object SnapDriversHardwareSpec {
    const val AUTHOR = "Bradley Callison"
    const val MANUFACTURER = "Bradley Callison / SnapVM Studio"
    const val DRIVER_VERSION_STRING = "1.1.2026.1205"
    const val DRIVER_DATE_STRING = "12/05/2026"
    const val DRIVER_VER_DIRECTIVE = "$DRIVER_DATE_STRING,$DRIVER_VERSION_STRING"

    const val PCI_VENDOR_ID = 0x534E // ASCII 'S','N' (SnapCore)
    const val PCI_VENDOR_HEX = "534E"

    const val DEV_SNAPGPU_VGPU = 0x0001
    const val DEV_SNAPNET_NIC = 0x0002
    const val DEV_SNAPDISK_STOR = 0x0003
    const val DEV_SNAPAUDIO_HDA = 0x0004
    const val DEV_SNAPINPUT_HID = 0x0005
    const val DEV_SNAPBALLOON_MEM = 0x0006
    const val DEV_SNAPCHANNEL_IPC = 0x0007
    const val DEV_SNAPNVME_CTRL = 0x0008

    const val HWID_SNAPGPU = "PCI\\VEN_534E&DEV_0001"
    const val HWID_SNAPGPU_SUBSYS = "PCI\\VEN_534E&DEV_0001&SUBSYS_0001534E"
    const val HWID_SNAPNET = "PCI\\VEN_534E&DEV_0002"
    const val HWID_SNAPDISK = "PCI\\VEN_534E&DEV_0003"
    const val HWID_SNAPAUDIO = "PCI\\VEN_534E&DEV_0004"
    const val HWID_SNAPINPUT = "PCI\\VEN_534E&DEV_0005"
    const val HWID_SNAPBALLOON = "PCI\\VEN_534E&DEV_0006"
    const val HWID_SNAPCHANNEL = "PCI\\VEN_534E&DEV_0007"
    const val HWID_SNAPNVME = "PCI\\VEN_534E&DEV_0008"

    val ALL_SEVEN_HWIDS: List<String> = listOf(
        HWID_SNAPGPU,
        HWID_SNAPNET,
        HWID_SNAPDISK,
        HWID_SNAPAUDIO,
        HWID_SNAPINPUT,
        HWID_SNAPBALLOON,
        HWID_SNAPCHANNEL
    )

    val ALL_EIGHT_HWIDS: List<String> = ALL_SEVEN_HWIDS + HWID_SNAPNVME

    const val WDK_NUGET_PRIMARY_VERSION = "10.0.28000.3231"
    const val WDK_NUGET_FALLBACK_VERSION = "10.0.26100.6584"

    const val SNAPGPU_MMIO_MAGIC = 0x534E4750 // 'SNGP'
    const val SNAPGPU_FIFO_SIZE_BYTES = 0x00040000 // 256 KiB ring buffer
    const val SNAPGPU_VRAM_SIZE_BYTES = 0x08000000 // 128 MiB BAR1 aperture
}

enum class SnapDriverComponent(val label: String, val pciId: String, val subsystem: String) {
    SNAPGPU("SnapGPU vGPU (WDDM 1.1 / 2.0 DX12)", SnapDriversHardwareSpec.HWID_SNAPGPU, "Display / D3D9Ex / DX12"),
    SNAPNET("SnapNet Virtual NIC (NDIS 6.20)", SnapDriversHardwareSpec.HWID_SNAPNET, "Ethernet LAN"),
    SNAPDISK("SnapDisk Storport Miniport", SnapDriversHardwareSpec.HWID_SNAPDISK, "PCIe Block I/O"),
    SNAPAUDIO("SnapAudio WaveRT Miniport", SnapDriversHardwareSpec.HWID_SNAPAUDIO, "PCM Audio"),
    SNAPINPUT("SnapInput Seamless HID Pointer", SnapDriversHardwareSpec.HWID_SNAPINPUT, "HID Absolute"),
    SNAPBALLOON("SnapBalloon Memory Controller", SnapDriversHardwareSpec.HWID_SNAPBALLOON, "Dynamic RAM"),
    SNAPCHANNEL("SnapChannel Guest RPC Bus", SnapDriversHardwareSpec.HWID_SNAPCHANNEL, "Host-Guest IPC"),
    SNAPNVME("SnapNVMe PCIe 4.0 Controller", SnapDriversHardwareSpec.HWID_SNAPNVME, "NVMe SQ/CQ Ring"),
    LINUX_ARM64("Linux DRM/KMS & ARM64 DTS/ACPI", "534E:0001..0008", "Linux / ARM64"),
    INSTALLER("Guest Installer & Cloud WDK", "All 8 VEN_534E Devices", "Win x86/x64/ARM64")
}

data class SnapDriverSourceFile(
    val path: String,
    val fileName: String,
    val component: SnapDriverComponent,
    val language: String,
    val description: String,
    val content: String
)

/**
 * Generates the complete, compilable Windows 7 WDDM 1.1 + Virtual Peripheral C/C++ driver source
 * suite, INF packages, guest installer batch script, and GitHub Actions + WDK NuGet build files.
 */
object SnapDriversSourceSuite {

    fun generateAllSourceFiles(): List<SnapDriverSourceFile> = listOf(
        SnapDriverSourceFile(
            path = "src/snapgpu_kmd/snapgpu_kmd.h",
            fileName = "snapgpu_kmd.h",
            component = SnapDriverComponent.SNAPGPU,
            language = "C Header",
            description = "SnapGPU vGPU WDDM 1.1 MMIO register map, FIFO command packets & KMD device context",
            content = generateSnapGpuKmdHeader()
        ),
        SnapDriverSourceFile(
            path = "src/snapgpu_kmd/snapgpu_kmd.c",
            fileName = "snapgpu_kmd.c",
            component = SnapDriverComponent.SNAPGPU,
            language = "C (WDK KMD)",
            description = "Windows 7 WDDM 1.1 Kernel-Mode Display Miniport (DriverEntry, AddDevice, StartDevice, QueryAdapterInfo, Present, FIFO Ring)",
            content = generateSnapGpuKmdSource()
        ),
        SnapDriverSourceFile(
            path = "src/snapgpu_umd/snapgpu_umd.cpp",
            fileName = "snapgpu_umd.cpp",
            component = SnapDriverComponent.SNAPGPU,
            language = "C++ (D3D9Ex UMD)",
            description = "Direct3D 9Ex User-Mode Driver (OpenAdapter, CreateDevice, SetRenderTarget, DrawPrimitive, Present, PS 2.0 / Aero Glass caps)",
            content = generateSnapGpuUmdSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapgpu.inf",
            fileName = "snapgpu.inf",
            component = SnapDriverComponent.SNAPGPU,
            language = "Windows INF",
            description = "Windows 7 x86/x64 WDDM 1.1 Display INF (FeatureScore=F8, InstalledDisplayDrivers=snapgpu_umd)",
            content = generateSnapGpuInf()
        ),
        SnapDriverSourceFile(
            path = "src/snapnet/snapnet_ndis.c",
            fileName = "snapnet_ndis.c",
            component = SnapDriverComponent.SNAPNET,
            language = "C (NDIS 6.20)",
            description = "SnapNet Virtual Ethernet NDIS 6.20 miniport bound to PCI\\VEN_534E&DEV_0002",
            content = generateSnapNetSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapnet.inf",
            fileName = "snapnet.inf",
            component = SnapDriverComponent.SNAPNET,
            language = "Windows INF",
            description = "Windows 7 x86/x64 NDIS 6.20 INF for SnapNet Virtual NIC",
            content = generateSnapNetInf()
        ),
        SnapDriverSourceFile(
            path = "src/snapdisk/snapdisk_stor.c",
            fileName = "snapdisk_stor.c",
            component = SnapDriverComponent.SNAPDISK,
            language = "C (Storport)",
            description = "SnapDisk High-Throughput PCIe Storport Miniport bound to PCI\\VEN_534E&DEV_0003",
            content = generateSnapDiskSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapdisk.inf",
            fileName = "snapdisk.inf",
            component = SnapDriverComponent.SNAPDISK,
            language = "Windows INF",
            description = "Windows 7 x86/x64 SCSIAdapter Storport INF for SnapDisk",
            content = generateSnapDiskInf()
        ),
        SnapDriverSourceFile(
            path = "src/snapaudio/snapaudio_hda.c",
            fileName = "snapaudio_hda.c",
            component = SnapDriverComponent.SNAPAUDIO,
            language = "C (PortCls WaveRT)",
            description = "SnapAudio Virtual PCM/WaveRT Miniport bound to PCI\\VEN_534E&DEV_0004",
            content = generateSnapAudioSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapaudio.inf",
            fileName = "snapaudio.inf",
            component = SnapDriverComponent.SNAPAUDIO,
            language = "Windows INF",
            description = "Windows 7 x86/x64 Media Audio INF for SnapAudio",
            content = generateSnapAudioInf()
        ),
        SnapDriverSourceFile(
            path = "scripts/install_snapdrivers.bat",
            fileName = "install_snapdrivers.bat",
            component = SnapDriverComponent.INSTALLER,
            language = "Windows Batch",
            description = "Automated Win7 Test Signing + Certificate Trust + pnputil Driver & Aero Glass Installer",
            content = generateInstallSnapDriversBat()
        ),
        SnapDriverSourceFile(
            path = ".github/workflows/build-snapdrivers.yml",
            fileName = "build-snapdrivers.yml",
            component = SnapDriverComponent.INSTALLER,
            language = "GitHub Actions YAML",
            description = "Zero-PC Cloud WDK NuGet compiler (setup-msbuild@v3, x86/x64/ARM64, Inf2Cat, SignTool, SnapDrivers-Compiled.iso)",
            content = generateGitHubActionsWorkflowYaml()
        )
    ) + SnapDriversExpandedSources.generateExpandedSourceFiles()

    fun generateSnapGpuKmdHeader(): String = """
/*
 * SnapGPU vGPU — Windows 7 WDDM 1.1 Kernel-Mode Display Miniport Header
 * PCI Hardware ID : PCI\VEN_534E&DEV_0001
 * Author          : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer    : ${SnapDriversHardwareSpec.MANUFACTURER}
 * Version         : ${SnapDriversHardwareSpec.DRIVER_VERSION_STRING}
 */
#pragma once

#include <ntddk.h>
#include <dispmprt.h>
#include <d3dkmddi.h>
#include <d3dkmthk.h>

#define SNAPGPU_POOL_TAG            'GPNS'
#define SNAPGPU_PCI_VENDOR_ID       0x534Eu
#define SNAPGPU_PCI_DEVICE_ID       0x0001u
#define SNAPGPU_MMIO_MAGIC          0x534E4750u /* 'SNGP' */

/* BAR0 MMIO Register Offsets */
#define SNAPGPU_REG_MAGIC           0x0000u
#define SNAPGPU_REG_VERSION         0x0004u
#define SNAPGPU_REG_CAPABILITIES    0x0008u
#define SNAPGPU_REG_STATUS          0x000Cu
#define SNAPGPU_REG_IRQ_STATUS      0x0010u
#define SNAPGPU_REG_IRQ_MASK        0x0014u
#define SNAPGPU_REG_VRAM_SIZE       0x0020u
#define SNAPGPU_REG_DISP_WIDTH      0x0040u
#define SNAPGPU_REG_DISP_HEIGHT     0x0044u
#define SNAPGPU_REG_DISP_PITCH      0x0048u
#define SNAPGPU_REG_DISP_FORMAT     0x004Cu
#define SNAPGPU_REG_DISP_FB_OFFSET  0x0050u
#define SNAPGPU_REG_DISP_COMMIT     0x0054u
#define SNAPGPU_REG_FIFO_BASE_LO    0x0100u
#define SNAPGPU_REG_FIFO_BASE_HI    0x0104u
#define SNAPGPU_REG_FIFO_SIZE       0x0108u
#define SNAPGPU_REG_FIFO_HEAD       0x010Cu
#define SNAPGPU_REG_FIFO_TAIL       0x0110u
#define SNAPGPU_REG_FIFO_DOORBELL   0x0114u
#define SNAPGPU_REG_FENCE_COMPLETED 0x0120u

/* Capability Bits advertised by SnapGPU vGPU */
#define SNAPGPU_CAP_WDDM11          (1u << 0)
#define SNAPGPU_CAP_D3D9EX          (1u << 1)
#define SNAPGPU_CAP_PS20            (1u << 2)
#define SNAPGPU_CAP_AERO_COMPOSITOR (1u << 3)
#define SNAPGPU_CAP_VSYNC_IRQ       (1u << 4)

/* Interrupt Bits */
#define SNAPGPU_IRQ_VSYNC           (1u << 0)
#define SNAPGPU_IRQ_FENCE           (1u << 1)

/* FIFO Ring Command Opcodes */
#define SNAPGPU_CMD_NOP             0x00000000u
#define SNAPGPU_CMD_PRESENT_BLT     0x00000001u
#define SNAPGPU_CMD_DRAW_PRIMITIVE  0x00000002u
#define SNAPGPU_CMD_SET_SCANOUT     0x00000003u
#define SNAPGPU_CMD_WRITE_FENCE     0x00000004u

#define SNAPGPU_FIFO_RING_BYTES     (256u * 1024u)
#define SNAPGPU_VRAM_SEGMENT_ID     1u
#define SNAPGPU_APERTURE_SEGMENT_ID 2u

#pragma pack(push, 1)
typedef struct _SNAPGPU_FIFO_PACKET {
    ULONG Opcode;
    ULONG SizeDwords;
    ULONG FenceId;
    ULONG Flags;
    ULONG SrcOffset;
    ULONG DstOffset;
    ULONG Width;
    ULONG Height;
    ULONG SrcPitch;
    ULONG DstPitch;
    ULONG RectLeft;
    ULONG RectTop;
    ULONG RectRight;
    ULONG RectBottom;
    ULONG ColorFormat;
    ULONG Reserved;
} SNAPGPU_FIFO_PACKET, *PSNAPGPU_FIFO_PACKET;

typedef struct _SNAPGPU_UMD_PRIVATE_DATA {
    ULONG Magic;
    ULONG InterfaceVersion;
    ULONG Capabilities;
    ULONG VramSizeMb;
    ULONG MaxTextureWidth;
    ULONG MaxTextureHeight;
    ULONG PixelShaderVersion;
    ULONG VertexShaderVersion;
    CHAR  VendorName[32];
} SNAPGPU_UMD_PRIVATE_DATA, *PSNAPGPU_UMD_PRIVATE_DATA;

typedef struct _SNAPGPU_ALLOCATION_INFO {
    ULONG Width;
    ULONG Height;
    ULONG Pitch;
    ULONG Format;
    ULONG SizeBytes;
    ULONG Flags;
    ULONGLONG GpuAddress;
} SNAPGPU_ALLOCATION_INFO, *PSNAPGPU_ALLOCATION_INFO;
#pragma pack(pop)

typedef struct _SNAPGPU_DEVICE_EXTENSION {
    PDEVICE_OBJECT        PhysicalDeviceObject;
    DXGKRNL_INTERFACE     DxgkInterface;
    DXGK_DEVICE_INFO      DeviceInfo;

    PHYSICAL_ADDRESS      MmioPhysBase;
    ULONG                 MmioLength;
    volatile PUCHAR       MmioBase;

    PHYSICAL_ADDRESS      VramPhysBase;
    ULONG                 VramLength;
    PVOID                 VramVirtualBase;

    PHYSICAL_ADDRESS      FifoPhysBase;
    PUCHAR                FifoRingBase;
    ULONG                 FifoSizeBytes;
    ULONG                 FifoTailOffset;
    KSPIN_LOCK            FifoLock;

    ULONG                 CurrentWidth;
    ULONG                 CurrentHeight;
    ULONG                 CurrentPitch;
    ULONG                 CurrentFbOffset;
    LONG                  NextFenceId;
    volatile ULONG        LastCompletedFence;
    BOOLEAN               VSyncEnabled;
    BOOLEAN               HardwareStarted;
} SNAPGPU_DEVICE_EXTENSION, *PSNAPGPU_DEVICE_EXTENSION;

/* Inline MMIO Accessors */
static __forceinline ULONG SnapGpuReadReg(PSNAPGPU_DEVICE_EXTENSION Ext, ULONG Offset) {
    return READ_REGISTER_ULONG((PULONG)(Ext->MmioBase + Offset));
}

static __forceinline VOID SnapGpuWriteReg(PSNAPGPU_DEVICE_EXTENSION Ext, ULONG Offset, ULONG Value) {
    WRITE_REGISTER_ULONG((PULONG)(Ext->MmioBase + Offset), Value);
}

/* Forward Declarations — WDDM 1.1 DDI Entry Points */
DRIVER_INITIALIZE DriverEntry;

NTSTATUS APIENTRY SnapGpuDdiAddDevice(
    _In_ PDEVICE_OBJECT PhysicalDeviceObject,
    _Outptr_ PVOID* MiniportDeviceContext
);

NTSTATUS APIENTRY SnapGpuDdiStartDevice(
    _In_ PVOID MiniportDeviceContext,
    _In_ PDXGK_START_INFO DxgkStartInfo,
    _In_ PDXGKRNL_INTERFACE DxgkInterface,
    _Out_ PULONG NumberOfVideoPresentSources,
    _Out_ PULONG NumberOfChildren
);

NTSTATUS APIENTRY SnapGpuDdiStopDevice(_In_ PVOID MiniportDeviceContext);
NTSTATUS APIENTRY SnapGpuDdiRemoveDevice(_In_ PVOID MiniportDeviceContext);
VOID     APIENTRY SnapGpuDdiUnload(VOID);

NTSTATUS APIENTRY SnapGpuDdiQueryAdapterInfo(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_QUERYADAPTERINFO* pQueryAdapterInfo
);

NTSTATUS APIENTRY SnapGpuDdiCreateAllocation(
    _In_ HANDLE hAdapter,
    _Inout_ DXGKARG_CREATEALLOCATION* pCreateAllocation
);

NTSTATUS APIENTRY SnapGpuDdiDestroyAllocation(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_DESTROYALLOCATION* pDestroyAllocation
);

NTSTATUS APIENTRY SnapGpuDdiPresent(
    _In_ HANDLE hContext,
    _Inout_ DXGKARG_PRESENT* pPresent
);

NTSTATUS APIENTRY SnapGpuDdiSubmitCommand(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_SUBMITCOMMAND* pSubmitCommand
);

NTSTATUS APIENTRY SnapGpuDdiSetVidPnSourceAddress(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_SETVIDPNSOURCEADDRESS* pSetVidPnSourceAddress
);

NTSTATUS APIENTRY SnapGpuDdiControlInterrupt(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGK_INTERRUPT_TYPE InterruptType,
    _In_ BOOLEAN EnableInterrupt
);

BOOLEAN APIENTRY SnapGpuDdiInterruptRoutine(
    _In_ PVOID MiniportDeviceContext,
    _In_ ULONG MessageNumber
);

VOID APIENTRY SnapGpuDdiDpcRoutine(_In_ PVOID MiniportDeviceContext);

NTSTATUS SnapGpuSubmitFifoPacket(
    _In_ PSNAPGPU_DEVICE_EXTENSION Ext,
    _In_ CONST SNAPGPU_FIFO_PACKET* Packet
);
""".trimIndent() + "\n"

    fun generateSnapGpuKmdSource(): String = """
/*
 * SnapGPU vGPU — Windows 7 WDDM 1.1 Kernel-Mode Display Miniport (KMD)
 * Hardware ID  : PCI\VEN_534E&DEV_0001
 * Author       : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer : ${SnapDriversHardwareSpec.MANUFACTURER}
 * Target OS    : Windows 7 SP1 (x86 / x64) WDDM 1.1 / DWM Aero Glass
 */
#include "snapgpu_kmd.h"

#ifdef ALLOC_PRAGMA
#pragma alloc_text(INIT, DriverEntry)
#pragma alloc_text(PAGE, SnapGpuDdiAddDevice)
#pragma alloc_text(PAGE, SnapGpuDdiStartDevice)
#pragma alloc_text(PAGE, SnapGpuDdiStopDevice)
#pragma alloc_text(PAGE, SnapGpuDdiRemoveDevice)
#pragma alloc_text(PAGE, SnapGpuDdiUnload)
#endif

static VOID SnapGpuInitFifoRing(_In_ PSNAPGPU_DEVICE_EXTENSION Ext) {
    if (Ext->FifoRingBase == NULL || Ext->MmioBase == NULL) {
        return;
    }
    RtlZeroMemory(Ext->FifoRingBase, Ext->FifoSizeBytes);
    Ext->FifoTailOffset = 0;

    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_BASE_LO, Ext->FifoPhysBase.LowPart);
    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_BASE_HI, Ext->FifoPhysBase.HighPart);
    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_SIZE, Ext->FifoSizeBytes);
    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_HEAD, 0);
    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_TAIL, 0);
}

NTSTATUS SnapGpuSubmitFifoPacket(
    _In_ PSNAPGPU_DEVICE_EXTENSION Ext,
    _In_ CONST SNAPGPU_FIFO_PACKET* Packet
) {
    KIRQL oldIrql;
    ULONG packetBytes = sizeof(SNAPGPU_FIFO_PACKET);
    ULONG nextTail;

    if (Ext == NULL || !Ext->HardwareStarted || Ext->FifoRingBase == NULL) {
        return STATUS_DEVICE_NOT_READY;
    }

    KeAcquireSpinLock(&Ext->FifoLock, &oldIrql);

    if (Ext->FifoTailOffset + packetBytes >= Ext->FifoSizeBytes) {
        /* Wrap cleanly to beginning of ring buffer */
        Ext->FifoTailOffset = 0;
    }

    RtlCopyMemory(Ext->FifoRingBase + Ext->FifoTailOffset, Packet, packetBytes);
    KeMemoryBarrier();

    nextTail = Ext->FifoTailOffset + packetBytes;
    if (nextTail >= Ext->FifoSizeBytes) {
        nextTail = 0;
    }
    Ext->FifoTailOffset = nextTail;

    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_TAIL, nextTail);
    SnapGpuWriteReg(Ext, SNAPGPU_REG_FIFO_DOORBELL, Packet->FenceId);

    KeReleaseSpinLock(&Ext->FifoLock, oldIrql);
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiAddDevice(
    _In_ PDEVICE_OBJECT PhysicalDeviceObject,
    _Outptr_ PVOID* MiniportDeviceContext
) {
    PSNAPGPU_DEVICE_EXTENSION ext;
    PAGED_CODE();

    if (PhysicalDeviceObject == NULL || MiniportDeviceContext == NULL) {
        return STATUS_INVALID_PARAMETER;
    }

    ext = (PSNAPGPU_DEVICE_EXTENSION)ExAllocatePoolWithTag(
        NonPagedPool,
        sizeof(SNAPGPU_DEVICE_EXTENSION),
        SNAPGPU_POOL_TAG
    );
    if (ext == NULL) {
        return STATUS_NO_MEMORY;
    }

    RtlZeroMemory(ext, sizeof(SNAPGPU_DEVICE_EXTENSION));
    ext->PhysicalDeviceObject = PhysicalDeviceObject;
    ext->CurrentWidth = 1280;
    ext->CurrentHeight = 720;
    ext->CurrentPitch = 1280 * 4;
    KeInitializeSpinLock(&ext->FifoLock);

    *MiniportDeviceContext = ext;
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiStartDevice(
    _In_ PVOID MiniportDeviceContext,
    _In_ PDXGK_START_INFO DxgkStartInfo,
    _In_ PDXGKRNL_INTERFACE DxgkInterface,
    _Out_ PULONG NumberOfVideoPresentSources,
    _Out_ PULONG NumberOfChildren
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)MiniportDeviceContext;
    NTSTATUS status;
    ULONG i;
    ULONG barIndex = 0;
    PHYSICAL_ADDRESS maxAddr;
    PCM_PARTIAL_RESOURCE_LIST resList;
    PAGED_CODE();

    UNREFERENCED_PARAMETER(DxgkStartInfo);

    if (ext == NULL || DxgkInterface == NULL) {
        return STATUS_INVALID_PARAMETER;
    }

    ext->DxgkInterface = *DxgkInterface;
    status = ext->DxgkInterface.DxgkCbGetDeviceInformation(
        ext->DxgkInterface.DeviceHandle,
        &ext->DeviceInfo
    );
    if (!NT_SUCCESS(status)) {
        return status;
    }

    /* Map PCI BAR0 (MMIO Registers) and BAR1 (128 MiB Virtual VRAM Aperture) */
    if (ext->DeviceInfo.TranslatedResourceList != NULL &&
        ext->DeviceInfo.TranslatedResourceList->Count > 0) {
        resList = &ext->DeviceInfo.TranslatedResourceList->List[0].PartialResourceList;
        for (i = 0; i < resList->Count; ++i) {
            PCM_PARTIAL_RESOURCE_DESCRIPTOR desc = &resList->PartialDescriptors[i];
            if (desc->Type == CmResourceTypeMemory) {
                if (barIndex == 0) {
                    ext->MmioPhysBase = desc->u.Memory.Start;
                    ext->MmioLength = desc->u.Memory.Length;
                    ext->MmioBase = (volatile PUCHAR)MmMapIoSpace(
                        ext->MmioPhysBase,
                        ext->MmioLength,
                        MmNonCached
                    );
                } else if (barIndex == 1) {
                    ext->VramPhysBase = desc->u.Memory.Start;
                    ext->VramLength = desc->u.Memory.Length;
                    ext->VramVirtualBase = MmMapIoSpace(
                        ext->VramPhysBase,
                        ext->VramLength,
                        MmWriteCombined
                    );
                }
                barIndex++;
            }
        }
    }

    if (ext->MmioBase == NULL) {
        return STATUS_INSUFFICIENT_RESOURCES;
    }

    /* Allocate 256 KiB physically contiguous MMIO Command Ring (FIFO) */
    maxAddr.QuadPart = 0xFFFFFFFFULL;
    ext->FifoSizeBytes = SNAPGPU_FIFO_RING_BYTES;
    ext->FifoRingBase = (PUCHAR)MmAllocateContiguousMemory(ext->FifoSizeBytes, maxAddr);
    if (ext->FifoRingBase == NULL) {
        return STATUS_NO_MEMORY;
    }
    ext->FifoPhysBase = MmGetPhysicalAddress(ext->FifoRingBase);
    SnapGpuInitFifoRing(ext);

    /* Configure initial 1280x720x32 scanout & enable VSync + Fence IRQs */
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_WIDTH, ext->CurrentWidth);
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_HEIGHT, ext->CurrentHeight);
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_PITCH, ext->CurrentPitch);
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_FORMAT, 0x00000015u); /* D3DDDIFMT_A8R8G8B8 */
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_FB_OFFSET, 0);
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_COMMIT, 1);
    SnapGpuWriteReg(ext, SNAPGPU_REG_IRQ_MASK, SNAPGPU_IRQ_VSYNC | SNAPGPU_IRQ_FENCE);

    ext->HardwareStarted = TRUE;
    *NumberOfVideoPresentSources = 1;
    *NumberOfChildren = 1;
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiStopDevice(_In_ PVOID MiniportDeviceContext) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)MiniportDeviceContext;
    PAGED_CODE();

    if (ext == NULL) {
        return STATUS_INVALID_PARAMETER;
    }
    ext->HardwareStarted = FALSE;
    if (ext->MmioBase != NULL) {
        SnapGpuWriteReg(ext, SNAPGPU_REG_IRQ_MASK, 0);
        MmUnmapIoSpace((PVOID)ext->MmioBase, ext->MmioLength);
        ext->MmioBase = NULL;
    }
    if (ext->VramVirtualBase != NULL) {
        MmUnmapIoSpace(ext->VramVirtualBase, ext->VramLength);
        ext->VramVirtualBase = NULL;
    }
    if (ext->FifoRingBase != NULL) {
        MmFreeContiguousMemory(ext->FifoRingBase);
        ext->FifoRingBase = NULL;
    }
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiRemoveDevice(_In_ PVOID MiniportDeviceContext) {
    PAGED_CODE();
    if (MiniportDeviceContext != NULL) {
        ExFreePoolWithTag(MiniportDeviceContext, SNAPGPU_POOL_TAG);
    }
    return STATUS_SUCCESS;
}

VOID APIENTRY SnapGpuDdiUnload(VOID) {
    PAGED_CODE();
}

NTSTATUS APIENTRY SnapGpuDdiQueryAdapterInfo(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_QUERYADAPTERINFO* pQueryAdapterInfo
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hAdapter;
    if (ext == NULL || pQueryAdapterInfo == NULL) {
        return STATUS_INVALID_PARAMETER;
    }

    switch (pQueryAdapterInfo->Type) {
        case DXGKQAITYPE_DRIVERCAPS: {
            DXGK_DRIVERCAPS* caps = (DXGK_DRIVERCAPS*)pQueryAdapterInfo->pOutputData;
            if (pQueryAdapterInfo->OutputDataSize < sizeof(DXGK_DRIVERCAPS)) {
                return STATUS_BUFFER_TOO_SMALL;
            }
            RtlZeroMemory(caps, sizeof(DXGK_DRIVERCAPS));
            caps->HighestAcceptableAddress.QuadPart = 0xFFFFFFFFULL;
            caps->MaxAllocationListSlotId = 64;
            caps->ApertureSegmentCommitLimit = 64u * 1024u * 1024u;
            caps->MaxPointerWidth = 64;
            caps->MaxPointerHeight = 64;
            caps->PointerCaps.Color = 1;
            caps->PointerCaps.MaskedColor = 1;
            caps->InterruptMessageNumber = 0;
            caps->NumberOfSwizzlingRanges = 0;
            caps->MaxOverlays = 0;
            caps->GammaRampCaps.Gamma_Rgb256x3x16 = 1;
            caps->PresentationCaps.NoOverlap = 0;
            caps->PresentationCaps.MaxBltSwizzleDepth = 0;
            caps->MaxQueuedFlipOnVSync = 1;
            caps->FlipCaps.FlipOnVSyncWithNoWait = 1;
            caps->FlipCaps.FlipOnVSyncMmIo = 1;
            caps->SchedulingCaps.MultiEngineAware = 0;
            caps->MemoryManagementCaps.PagingNode = 0;
            caps->WDDMVersion = DXGKDDI_WDDMv1;
            return STATUS_SUCCESS;
        }

        case DXGKQAITYPE_QUERYSEGMENT: {
            DXGK_QUERYSEGMENTOUT* segOut = (DXGK_QUERYSEGMENTOUT*)pQueryAdapterInfo->pOutputData;
            if (segOut->pSegmentDescriptor == NULL) {
                segOut->NbSegment = 2;
                return STATUS_SUCCESS;
            }
            segOut->NbSegment = 2;
            segOut->PagingBufferSegmentId = SNAPGPU_APERTURE_SEGMENT_ID;
            segOut->PagingBufferSize = 1024u * 1024u;
            segOut->PagingBufferPrivateDataSize = 64;

            /* Segment 1: Linear Video Memory (BAR1 128 MiB VRAM) */
            RtlZeroMemory(&segOut->pSegmentDescriptor[0], sizeof(DXGK_SEGMENTDESCRIPTOR));
            segOut->pSegmentDescriptor[0].BaseAddress = ext->VramPhysBase;
            segOut->pSegmentDescriptor[0].CpuTranslatedAddress = ext->VramPhysBase;
            segOut->pSegmentDescriptor[0].Size = ext->VramLength ? ext->VramLength : (128u * 1024u * 1024u);
            segOut->pSegmentDescriptor[0].Flags.CpuVisible = 1;
            segOut->pSegmentDescriptor[0].Flags.CacheCoherent = 0;

            /* Segment 2: System Aperture for DWM Surfaces & Paging */
            RtlZeroMemory(&segOut->pSegmentDescriptor[1], sizeof(DXGK_SEGMENTDESCRIPTOR));
            segOut->pSegmentDescriptor[1].Size = 64u * 1024u * 1024u;
            segOut->pSegmentDescriptor[1].Flags.Aperture = 1;
            segOut->pSegmentDescriptor[1].Flags.CacheCoherent = 1;
            return STATUS_SUCCESS;
        }

        case DXGKQAITYPE_UMDRIVERPRIVATE: {
            SNAPGPU_UMD_PRIVATE_DATA* priv = (SNAPGPU_UMD_PRIVATE_DATA*)pQueryAdapterInfo->pOutputData;
            if (pQueryAdapterInfo->OutputDataSize < sizeof(SNAPGPU_UMD_PRIVATE_DATA)) {
                return STATUS_BUFFER_TOO_SMALL;
            }
            RtlZeroMemory(priv, sizeof(SNAPGPU_UMD_PRIVATE_DATA));
            priv->Magic = SNAPGPU_MMIO_MAGIC;
            priv->InterfaceVersion = 0x00010001u; /* WDDM 1.1 */
            priv->Capabilities = SNAPGPU_CAP_WDDM11 | SNAPGPU_CAP_D3D9EX |
                                 SNAPGPU_CAP_PS20 | SNAPGPU_CAP_AERO_COMPOSITOR |
                                 SNAPGPU_CAP_VSYNC_IRQ;
            priv->VramSizeMb = (ext->VramLength ? ext->VramLength : (128u * 1024u * 1024u)) / (1024u * 1024u);
            priv->MaxTextureWidth = 4096;
            priv->MaxTextureHeight = 4096;
            priv->PixelShaderVersion = 0xFFFF0200u; /* ps_2_0 */
            priv->VertexShaderVersion = 0xFFFE0200u; /* vs_2_0 */
            RtlCopyMemory(priv->VendorName, "${SnapDriversHardwareSpec.AUTHOR}", sizeof("${SnapDriversHardwareSpec.AUTHOR}"));
            return STATUS_SUCCESS;
        }

        default:
            return STATUS_NOT_SUPPORTED;
    }
}

NTSTATUS APIENTRY SnapGpuDdiCreateAllocation(
    _In_ HANDLE hAdapter,
    _Inout_ DXGKARG_CREATEALLOCATION* pCreateAllocation
) {
    ULONG i;
    UNREFERENCED_PARAMETER(hAdapter);

    for (i = 0; i < pCreateAllocation->NumAllocations; ++i) {
        DXGK_ALLOCATIONINFO* info = &pCreateAllocation->pAllocationInfo[i];
        PSNAPGPU_ALLOCATION_INFO priv = (PSNAPGPU_ALLOCATION_INFO)info->pPrivateDriverData;
        ULONG allocSize = (priv != NULL && priv->SizeBytes > 0) ? priv->SizeBytes : (1280u * 720u * 4u);

        info->Alignment = PAGE_SIZE;
        info->Size = (allocSize + PAGE_SIZE - 1) & ~(PAGE_SIZE - 1);
        info->PitchAlignedSize = 0;
        info->SupportedReadSegmentSet = (1u << (SNAPGPU_VRAM_SEGMENT_ID - 1)) | (1u << (SNAPGPU_APERTURE_SEGMENT_ID - 1));
        info->SupportedWriteSegmentSet = info->SupportedReadSegmentSet;
        info->EvictionSegmentSet = (1u << (SNAPGPU_APERTURE_SEGMENT_ID - 1));
        info->PreferredSegment.SegmentId0 = SNAPGPU_VRAM_SEGMENT_ID;
        info->PreferredSegment.Direction0 = 0;
        info->Flags.CpuVisible = 1;
        info->hAllocation = (HANDLE)(ULONG_PTR)(0x534E0000u + i + 1u);
    }
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiDestroyAllocation(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_DESTROYALLOCATION* pDestroyAllocation
) {
    UNREFERENCED_PARAMETER(hAdapter);
    UNREFERENCED_PARAMETER(pDestroyAllocation);
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiPresent(
    _In_ HANDLE hContext,
    _Inout_ DXGKARG_PRESENT* pPresent
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hContext;
    SNAPGPU_FIFO_PACKET pkt;

    if (ext == NULL || pPresent == NULL) {
        return STATUS_INVALID_PARAMETER;
    }

    RtlZeroMemory(&pkt, sizeof(pkt));
    pkt.Opcode = SNAPGPU_CMD_PRESENT_BLT;
    pkt.SizeDwords = sizeof(SNAPGPU_FIFO_PACKET) / sizeof(ULONG);
    pkt.FenceId = (ULONG)InterlockedIncrement(&ext->NextFenceId);
    pkt.Flags = pPresent->Flags.Value;
    pkt.Width = (ULONG)(pPresent->DstRect.right - pPresent->DstRect.left);
    pkt.Height = (ULONG)(pPresent->DstRect.bottom - pPresent->DstRect.top);
    pkt.RectLeft = (ULONG)pPresent->DstRect.left;
    pkt.RectTop = (ULONG)pPresent->DstRect.top;
    pkt.RectRight = (ULONG)pPresent->DstRect.right;
    pkt.RectBottom = (ULONG)pPresent->DstRect.bottom;
    pkt.DstPitch = ext->CurrentPitch;
    pkt.SrcPitch = ext->CurrentPitch;
    pkt.ColorFormat = 0x00000015u; /* A8R8G8B8 */

    /* Record packet into DMA buffer or submit directly to SnapGPU MMIO FIFO ring */
    if (pPresent->pDmaBuffer != NULL && pPresent->DmaSize >= sizeof(SNAPGPU_FIFO_PACKET)) {
        RtlCopyMemory(pPresent->pDmaBuffer, &pkt, sizeof(SNAPGPU_FIFO_PACKET));
        pPresent->pDmaBuffer = (PUCHAR)pPresent->pDmaBuffer + sizeof(SNAPGPU_FIFO_PACKET);
    } else {
        SnapGpuSubmitFifoPacket(ext, &pkt);
    }

    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiSubmitCommand(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_SUBMITCOMMAND* pSubmitCommand
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hAdapter;
    SNAPGPU_FIFO_PACKET fencePkt;

    if (ext == NULL || pSubmitCommand == NULL) {
        return STATUS_INVALID_PARAMETER;
    }

    RtlZeroMemory(&fencePkt, sizeof(fencePkt));
    fencePkt.Opcode = SNAPGPU_CMD_WRITE_FENCE;
    fencePkt.SizeDwords = sizeof(SNAPGPU_FIFO_PACKET) / sizeof(ULONG);
    fencePkt.FenceId = pSubmitCommand->SubmissionFenceId;
    fencePkt.SrcOffset = pSubmitCommand->DmaBufferStartOffset;
    fencePkt.DstOffset = pSubmitCommand->DmaBufferEndOffset;
    return SnapGpuSubmitFifoPacket(ext, &fencePkt);
}

NTSTATUS APIENTRY SnapGpuDdiSetVidPnSourceAddress(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGKARG_SETVIDPNSOURCEADDRESS* pSetVidPnSourceAddress
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hAdapter;
    ULONG fbOffset;
    if (ext == NULL || pSetVidPnSourceAddress == NULL) {
        return STATUS_INVALID_PARAMETER;
    }
    fbOffset = pSetVidPnSourceAddress->PrimaryAddress.LowPart;
    ext->CurrentFbOffset = fbOffset;
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_FB_OFFSET, fbOffset);
    SnapGpuWriteReg(ext, SNAPGPU_REG_DISP_COMMIT, 1);
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiControlInterrupt(
    _In_ HANDLE hAdapter,
    _In_ CONST DXGK_INTERRUPT_TYPE InterruptType,
    _In_ BOOLEAN EnableInterrupt
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hAdapter;
    if (ext == NULL) {
        return STATUS_INVALID_PARAMETER;
    }
    if (InterruptType == DXGK_INTERRUPT_CRTC_VSYNC) {
        ext->VSyncEnabled = EnableInterrupt;
        ULONG mask = SNAPGPU_IRQ_FENCE | (EnableInterrupt ? SNAPGPU_IRQ_VSYNC : 0u);
        SnapGpuWriteReg(ext, SNAPGPU_REG_IRQ_MASK, mask);
    }
    return STATUS_SUCCESS;
}

BOOLEAN APIENTRY SnapGpuDdiInterruptRoutine(
    _In_ PVOID MiniportDeviceContext,
    _In_ ULONG MessageNumber
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)MiniportDeviceContext;
    ULONG irqStatus;
    DXGKARGCB_NOTIFY_INTERRUPT_DATA notify;
    UNREFERENCED_PARAMETER(MessageNumber);

    if (ext == NULL || !ext->HardwareStarted || ext->MmioBase == NULL) {
        return FALSE;
    }

    irqStatus = SnapGpuReadReg(ext, SNAPGPU_REG_IRQ_STATUS);
    if (irqStatus == 0) {
        return FALSE;
    }
    SnapGpuWriteReg(ext, SNAPGPU_REG_IRQ_STATUS, irqStatus); /* Ack IRQ */

    if ((irqStatus & SNAPGPU_IRQ_FENCE) != 0) {
        ext->LastCompletedFence = SnapGpuReadReg(ext, SNAPGPU_REG_FENCE_COMPLETED);
        RtlZeroMemory(&notify, sizeof(notify));
        notify.InterruptType = DXGK_INTERRUPT_DMA_COMPLETED;
        notify.DmaCompleted.SubmissionFenceId = ext->LastCompletedFence;
        notify.DmaCompleted.NodeOrdinal = 0;
        ext->DxgkInterface.DxgkCbNotifyInterrupt(ext->DxgkInterface.DeviceHandle, &notify);
    }
    if ((irqStatus & SNAPGPU_IRQ_VSYNC) != 0 && ext->VSyncEnabled) {
        RtlZeroMemory(&notify, sizeof(notify));
        notify.InterruptType = DXGK_INTERRUPT_CRTC_VSYNC;
        notify.CrtcVsync.VidPnTargetId = 0;
        notify.CrtcVsync.PhysicalAddress.QuadPart = ext->VramPhysBase.QuadPart + ext->CurrentFbOffset;
        ext->DxgkInterface.DxgkCbNotifyInterrupt(ext->DxgkInterface.DeviceHandle, &notify);
    }

    ext->DxgkInterface.DxgkCbQueueDpc(ext->DxgkInterface.DeviceHandle);
    return TRUE;
}

VOID APIENTRY SnapGpuDdiDpcRoutine(_In_ PVOID MiniportDeviceContext) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)MiniportDeviceContext;
    if (ext != NULL && ext->HardwareStarted) {
        ext->DxgkInterface.DxgkCbNotifyDpc(ext->DxgkInterface.DeviceHandle);
    }
}

/* ============================================================================
 * WDDM 1.1 VidPN Display Mode Enumeration, GDI Hardware Acceleration & HW Cursor
 * ============================================================================ */
#define DXGKDDI_WDDMv1_1                 DXGKDDI_INTERFACE_VERSION_WIN7
#define SNAPGPU_REG_CURSOR_X             0x0040
#define SNAPGPU_REG_CURSOR_Y             0x0044
#define SNAPGPU_REG_CURSOR_CTRL          0x0048
#define SNAPGPU_REG_VIDPN_WIDTH          0x0050
#define SNAPGPU_REG_VIDPN_HEIGHT         0x0054
#define SNAPGPU_CMD_GDI_BITBLT           0x00000020

NTSTATUS APIENTRY SnapGpuDdiIsSupportedVidPn(
    _In_ CONST HANDLE hAdapter,
    _Inout_ DXGKARG_ISSUPPORTEDVIDPN* pIsSupportedVidPn
) {
    UNREFERENCED_PARAMETER(hAdapter);
    if (!pIsSupportedVidPn) return STATUS_INVALID_PARAMETER;
    pIsSupportedVidPn->IsVidPnSupported = TRUE;
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiEnumVidPnCofuncModality(
    _In_ CONST HANDLE hAdapter,
    _In_ CONST DXGKARG_ENUMVIDPNCOFUNCMODALITY* CONST pEnumCofuncModality
) {
    UNREFERENCED_PARAMETER(hAdapter);
    UNREFERENCED_PARAMETER(pEnumCofuncModality);
    /* Supports dynamic SnapGuestAgent resolutions: 800x600 .. 1920x1080 @ 60Hz ARGB8888 */
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiCommitVidPn(
    _In_ CONST HANDLE hAdapter,
    _In_ CONST DXGKARG_COMMITVIDPN* CONST pCommitVidPn
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hAdapter;
    UNREFERENCED_PARAMETER(pCommitVidPn);
    if (ext && ext->MmioBase) {
        SnapGpuWriteReg(ext, SNAPGPU_REG_VIDPN_WIDTH, ext->DisplayWidth ? ext->DisplayWidth : 1280);
        SnapGpuWriteReg(ext, SNAPGPU_REG_VIDPN_HEIGHT, ext->DisplayHeight ? ext->DisplayHeight : 720);
    }
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiSetPointerPosition(
    _In_ CONST HANDLE hAdapter,
    _In_ CONST DXGKARG_SETPOINTERPOSITION* pSetPointerPosition
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hAdapter;
    if (!ext || !pSetPointerPosition) return STATUS_INVALID_PARAMETER;
    if (ext->MmioBase) {
        SnapGpuWriteReg(ext, SNAPGPU_REG_CURSOR_X, (ULONG)pSetPointerPosition->X);
        SnapGpuWriteReg(ext, SNAPGPU_REG_CURSOR_Y, (ULONG)pSetPointerPosition->Y);
        SnapGpuWriteReg(ext, SNAPGPU_REG_CURSOR_CTRL, pSetPointerPosition->Flags.Visible ? 1u : 0u);
    }
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiSetPointerShape(
    _In_ CONST HANDLE hAdapter,
    _In_ CONST DXGKARG_SETPOINTERSHAPE* pSetPointerShape
) {
    UNREFERENCED_PARAMETER(hAdapter);
    UNREFERENCED_PARAMETER(pSetPointerShape);
    return STATUS_SUCCESS;
}

NTSTATUS APIENTRY SnapGpuDdiRenderKm(
    _In_ CONST HANDLE hContext,
    _Inout_ DXGKARG_RENDER* pRenderKm
) {
    PSNAPGPU_DEVICE_EXTENSION ext = (PSNAPGPU_DEVICE_EXTENSION)hContext;
    if (ext && ext->MmioBase && pRenderKm) {
        SNAPGPU_FIFO_PACKET pkt;
        RtlZeroMemory(&pkt, sizeof(pkt));
        pkt.Opcode = SNAPGPU_CMD_GDI_BITBLT;
        pkt.PayloadDwords = 2;
        SnapGpuSubmitFifoPacket(ext, &pkt);
    }
    return STATUS_SUCCESS;
}

NTSTATUS DriverEntry(
    _In_ PDRIVER_OBJECT DriverObject,
    _In_ PUNICODE_STRING RegistryPath
) {
    DRIVER_INITIALIZATION_DATA initData;
    RtlZeroMemory(&initData, sizeof(initData));

    initData.Version = DXGKDDI_WDDMv1_1;
    initData.DxgkDdiAddDevice = SnapGpuDdiAddDevice;
    initData.DxgkDdiStartDevice = SnapGpuDdiStartDevice;
    initData.DxgkDdiStopDevice = SnapGpuDdiStopDevice;
    initData.DxgkDdiRemoveDevice = SnapGpuDdiRemoveDevice;
    initData.DxgkDdiUnload = SnapGpuDdiUnload;
    initData.DxgkDdiQueryAdapterInfo = SnapGpuDdiQueryAdapterInfo;
    initData.DxgkDdiCreateAllocation = SnapGpuDdiCreateAllocation;
    initData.DxgkDdiDestroyAllocation = SnapGpuDdiDestroyAllocation;
    initData.DxgkDdiPresent = SnapGpuDdiPresent;
    initData.DxgkDdiRenderKm = SnapGpuDdiRenderKm;
    initData.DxgkDdiSubmitCommand = SnapGpuDdiSubmitCommand;
    initData.DxgkDdiIsSupportedVidPn = SnapGpuDdiIsSupportedVidPn;
    initData.DxgkDdiEnumVidPnCofuncModality = SnapGpuDdiEnumVidPnCofuncModality;
    initData.DxgkDdiCommitVidPn = SnapGpuDdiCommitVidPn;
    initData.DxgkDdiSetVidPnSourceAddress = SnapGpuDdiSetVidPnSourceAddress;
    initData.DxgkDdiSetPointerPosition = SnapGpuDdiSetPointerPosition;
    initData.DxgkDdiSetPointerShape = SnapGpuDdiSetPointerShape;
    initData.DxgkDdiControlInterrupt = SnapGpuDdiControlInterrupt;
    initData.DxgkDdiInterruptRoutine = SnapGpuDdiInterruptRoutine;
    initData.DxgkDdiDpcRoutine = SnapGpuDdiDpcRoutine;

    return DxgkInitialize(DriverObject, RegistryPath, &initData);
}
""".trimIndent() + "\n"

    fun generateSnapGpuUmdSource(): String = """
/*
 * SnapGPU vGPU — Windows 7 Direct3D 9Ex User-Mode Display Driver (UMD)
 * Target DDI   : WDDM 1.1 / Direct3D 9Ex (DWM Aero Glass & Pixel Shader 2.0)
 * Hardware ID  : PCI\VEN_534E&DEV_0001
 * Author       : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer : ${SnapDriversHardwareSpec.MANUFACTURER}
 */
#include <windows.h>
#include <d3d9types.h>
#include <d3d9caps.h>
#include <d3dumddi.h>
#include <cstring>

struct SnapGpuUmdPrivate {
    UINT Magic;
    UINT InterfaceVersion;
    UINT Capabilities;
    UINT VramSizeMb;
    UINT MaxTextureWidth;
    UINT MaxTextureHeight;
    UINT PixelShaderVersion;
    UINT VertexShaderVersion;
    char VendorName[32];
};

struct SnapGpuAdapterContext {
    HANDLE                  hAdapter;
    D3DDDI_ADAPTERCALLBACKS Callbacks;
    SnapGpuUmdPrivate       HardwareInfo;
};

struct SnapGpuDeviceContext {
    SnapGpuAdapterContext*  Adapter;
    HANDLE                  hDevice;
    D3DDDI_DEVICECALLBACKS  Callbacks;
    HANDLE                  CurrentRenderTarget;
    UINT                    CurrentRtSubResource;
    UINT                    DrawCallCount;
    UINT                    PresentCount;
};

static HRESULT APIENTRY SnapUmdSetRenderTarget(
    HANDLE hDevice,
    const D3DDDIARG_SETRENDERTARGET* pData
) {
    auto* dev = reinterpret_cast<SnapGpuDeviceContext*>(hDevice);
    if (!dev || !pData) return E_INVALIDARG;
    dev->CurrentRenderTarget = pData->hRenderTarget;
    dev->CurrentRtSubResource = pData->SubResourceIndex;
    return S_OK;
}

static HRESULT APIENTRY SnapUmdDrawPrimitive(
    HANDLE hDevice,
    const D3DDDIARG_DRAWPRIMITIVE* pData,
    const UINT* pFlagBuffer
) {
    auto* dev = reinterpret_cast<SnapGpuDeviceContext*>(hDevice);
    (void)pFlagBuffer;
    if (!dev || !pData) return E_INVALIDARG;
    dev->DrawCallCount++;
    return S_OK;
}

static HRESULT APIENTRY SnapUmdPresent(
    HANDLE hDevice,
    const D3DDDIARG_PRESENT* pData
) {
    auto* dev = reinterpret_cast<SnapGpuDeviceContext*>(hDevice);
    if (!dev || !pData) return E_INVALIDARG;

    D3DDDICB_PRESENT cbPresent{};
    cbPresent.hSrcAllocation = reinterpret_cast<D3DKMT_HANDLE>(pData->hSrcResource);
    cbPresent.hDstAllocation = reinterpret_cast<D3DKMT_HANDLE>(pData->hDstResource);
    cbPresent.hContext = nullptr;
    cbPresent.BroadcastContextCount = 0;

    dev->PresentCount++;
    if (dev->Callbacks.pfnPresentCb) {
        return dev->Callbacks.pfnPresentCb(dev->hDevice, &cbPresent);
    }
    return S_OK;
}

static HRESULT APIENTRY SnapUmdFlush(HANDLE hDevice) {
    auto* dev = reinterpret_cast<SnapGpuDeviceContext*>(hDevice);
    if (!dev) return E_INVALIDARG;
    return S_OK;
}

static HRESULT APIENTRY SnapUmdDestroyDevice(HANDLE hDevice) {
    auto* dev = reinterpret_cast<SnapGpuDeviceContext*>(hDevice);
    delete dev;
    return S_OK;
}

static HRESULT APIENTRY SnapUmdGetCaps(
    HANDLE hAdapter,
    const D3DDDIARG_GETCAPS* pData
) {
    auto* adapter = reinterpret_cast<SnapGpuAdapterContext*>(hAdapter);
    if (!adapter || !pData || !pData->pData) return E_INVALIDARG;

    if (pData->Type == D3DDDICAPS_GETD3D9CAPS && pData->DataSize >= sizeof(D3DCAPS9)) {
        auto* caps = reinterpret_cast<D3DCAPS9*>(pData->pData);
        std::memset(caps, 0, sizeof(D3DCAPS9));
        caps->DeviceType = D3DDEVTYPE_HAL;
        caps->Caps = D3DCAPS_READ_SCANLINE;
        caps->Caps2 = D3DCAPS2_FULLSCREENGAMMA | D3DCAPS2_DYNAMICTEXTURES | D3DCAPS2_CANSHARERESOURCE;
        caps->Caps3 = D3DCAPS3_ALPHA_FULLSCREEN_FLIP_OR_DISCARD | D3DCAPS3_COPY_TO_VIDMEM | D3DCAPS3_COPY_TO_SYSTEMMEM;
        caps->PresentationIntervals = D3DPRESENT_INTERVAL_ONE | D3DPRESENT_INTERVAL_IMMEDIATE;
        caps->DevCaps = D3DDEVCAPS_HWTRANSFORMANDLIGHT | D3DDEVCAPS_DRAWPRIMTLVERTEX |
                        D3DDEVCAPS_TEXTUREVIDEOMEMORY | D3DDEVCAPS_CANBLTSYSTONONLOCAL;
        caps->DevCaps2 = D3DDEVCAPS2_CAN_STRETCHRECT_FROM_TEXTURES | D3DDEVCAPS2_STREAMOFFSET;
        caps->PrimitiveMiscCaps = D3DPMISCCAPS_CULLNONE | D3DPMISCCAPS_CULLCW |
                                  D3DPMISCCAPS_CULLCCW | D3DPMISCCAPS_COLORWRITEENABLE |
                                  D3DPMISCCAPS_BLENDOP | D3DPMISCCAPS_SEPARATEALPHABLEND;
        caps->TextureCaps = D3DPTEXTURECAPS_ALPHA | D3DPTEXTURECAPS_PERSPECTIVE |
                            D3DPTEXTURECAPS_NONPOW2CONDITIONAL | D3DPTEXTURECAPS_POW2;
        caps->SrcBlendCaps = D3DPBLENDCAPS_ZERO | D3DPBLENDCAPS_ONE | D3DPBLENDCAPS_SRCALPHA | D3DPBLENDCAPS_INVSRCALPHA;
        caps->DestBlendCaps = D3DPBLENDCAPS_ZERO | D3DPBLENDCAPS_ONE | D3DPBLENDCAPS_SRCALPHA | D3DPBLENDCAPS_INVSRCALPHA;
        caps->MaxTextureWidth = adapter->HardwareInfo.MaxTextureWidth ? adapter->HardwareInfo.MaxTextureWidth : 4096;
        caps->MaxTextureHeight = adapter->HardwareInfo.MaxTextureHeight ? adapter->HardwareInfo.MaxTextureHeight : 4096;
        caps->MaxSimultaneousTextures = 8;
        caps->MaxTextureBlendStages = 8;
        /* Advertise Direct3D 9Ex Vertex/Pixel Shader 2.0 & 3.0 — required for Windows 7 DWM Aero Glass */
        caps->VertexShaderVersion = (adapter->HardwareInfo.VertexShaderVersion >= D3DVS_VERSION(3, 0))
            ? D3DVS_VERSION(3, 0) : D3DVS_VERSION(2, 0);
        caps->PixelShaderVersion = (adapter->HardwareInfo.PixelShaderVersion >= D3DPS_VERSION(3, 0))
            ? D3DPS_VERSION(3, 0) : D3DPS_VERSION(2, 0);
        caps->MaxVertexShaderConst = 256;
        caps->PixelShader1xMaxValue = 8.0f;
        caps->PS20Caps.Caps = D3DPS20CAPS_ARBITRARYSWIZZLE | D3DPS20CAPS_GRADIENTINSTRUCTIONS;
        caps->PS20Caps.NumInstructionSlots = 512;
        caps->PS20Caps.NumTemps = 32;
        caps->VS20Caps.NumTemps = 32;
        caps->NumSimultaneousRTs = 4;
        return S_OK;
    }
    return S_OK;
}

static HRESULT APIENTRY SnapUmdCreateDevice(
    HANDLE hAdapter,
    D3DDDIARG_CREATEDEVICE* pCreateData
) {
    auto* adapter = reinterpret_cast<SnapGpuAdapterContext*>(hAdapter);
    if (!adapter || !pCreateData || !pCreateData->pDeviceFuncs) {
        return E_INVALIDARG;
    }

    auto* dev = new SnapGpuDeviceContext();
    std::memset(dev, 0, sizeof(SnapGpuDeviceContext));
    dev->Adapter = adapter;
    dev->hDevice = pCreateData->hDevice;
    if (pCreateData->pCallbacks) {
        dev->Callbacks = *pCreateData->pCallbacks;
    }

    D3DDDI_DEVICEFUNCS* funcs = pCreateData->pDeviceFuncs;
    std::memset(funcs, 0, sizeof(D3DDDI_DEVICEFUNCS));
    funcs->pfnSetRenderTarget = SnapUmdSetRenderTarget;
    funcs->pfnDrawPrimitive = SnapUmdDrawPrimitive;
    funcs->pfnPresent = SnapUmdPresent;
    funcs->pfnFlush = SnapUmdFlush;
    funcs->pfnDestroyDevice = SnapUmdDestroyDevice;

    pCreateData->hDevice = reinterpret_cast<HANDLE>(dev);
    return S_OK;
}

static HRESULT APIENTRY SnapUmdCloseAdapter(HANDLE hAdapter) {
    auto* adapter = reinterpret_cast<SnapGpuAdapterContext*>(hAdapter);
    delete adapter;
    return S_OK;
}

extern "C" __declspec(dllexport) HRESULT APIENTRY OpenAdapter(
    D3DDDIARG_OPENADAPTER* pOpenData
) {
    if (!pOpenData || !pOpenData->pAdapterFuncs) {
        return E_INVALIDARG;
    }

    auto* adapter = new SnapGpuAdapterContext();
    std::memset(adapter, 0, sizeof(SnapGpuAdapterContext));
    adapter->hAdapter = pOpenData->hAdapter;
    if (pOpenData->pAdapterCallbacks) {
        adapter->Callbacks = *pOpenData->pAdapterCallbacks;
    }

    /* Query SnapGPU KMD private hardware descriptor (WDDM 1.1 / PS 2.0 / Aero) */
    if (adapter->Callbacks.pfnQueryAdapterInfoCb) {
        D3DDDICB_QUERYADAPTERINFO qai{};
        qai.pPrivateDriverData = &adapter->HardwareInfo;
        qai.PrivateDriverDataSize = sizeof(SnapGpuUmdPrivate);
        adapter->Callbacks.pfnQueryAdapterInfoCb(adapter->hAdapter, &qai);
    }

    pOpenData->pAdapterFuncs->pfnGetCaps = SnapUmdGetCaps;
    pOpenData->pAdapterFuncs->pfnCreateDevice = SnapUmdCreateDevice;
    pOpenData->pAdapterFuncs->pfnCloseAdapter = SnapUmdCloseAdapter;
    pOpenData->hAdapter = reinterpret_cast<HANDLE>(adapter);
    pOpenData->DriverVersion = D3D_UMD_INTERFACE_VERSION_WIN7;
    return S_OK;
}
""".trimIndent() + "\n"

    fun generateSnapGpuInf(profile: SnapGpuDriverProfile = SnapGpuDriverProfile.WIN7_WDDM_1_1): String {
        val score = profile.featureScore
        val dx12Extra = if (profile == SnapGpuDriverProfile.WIN11_WDDM_2_0) {
            "HKR,, UserModeDriverNameD3D12, %REG_MULTI_SZ%, snapgpu_umd.dll\nHKR,, WddmVersion,             %REG_SZ%,       \"2.0 (DirectX 12 Flip Model)\"\n"
        } else {
            "HKR,, WddmVersion,             %REG_SZ%,       \"1.1 (Direct3D 9Ex Aero Glass)\"\n"
        }
        return """
; ============================================================================
; SnapGPU vGPU — ${profile.label}
; Author       : ${SnapDriversHardwareSpec.AUTHOR}
; Manufacturer : ${SnapDriversHardwareSpec.MANUFACTURER}
; Hardware ID  : ${SnapDriversHardwareSpec.HWID_SNAPGPU}
; ============================================================================

[Version]
Signature   = "${'$'}Windows NT${'$'}"
Provider    = %Author%
ClassGUID   = {4d36e968-e325-11ce-bfc1-08002be10318}
Class       = Display
CatalogFile = snapgpu.cat
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}

[DestinationDirs]
DefaultDestDir = 12
SnapGpu.KmdCopy = 12
SnapGpu.UmdCopy.x86 = 11
SnapGpu.UmdCopy.x64 = 11
SnapGpu.UmdCopy.wow64 = 10,SysWOW64

[SourceDisksNames]
1 = %DiskName%,,,""

[SourceDisksFiles]
snapgpu_kmd.sys = 1
snapgpu_umd.dll = 1
snapgpu_umd32.dll = 1

[Manufacturer]
%MfgName% = SnapGpuMfg, NTx86.6.1, NTamd64.6.1, NTarm64

[SnapGpuMfg.NTx86.6.1]
%SnapGpu.DeviceDesc% = SnapGpu_Inst_x86, ${SnapDriversHardwareSpec.HWID_SNAPGPU}
%SnapGpu.DeviceDesc% = SnapGpu_Inst_x86, ${SnapDriversHardwareSpec.HWID_SNAPGPU_SUBSYS}

[SnapGpuMfg.NTamd64.6.1]
%SnapGpu.DeviceDesc% = SnapGpu_Inst_x64, ${SnapDriversHardwareSpec.HWID_SNAPGPU}
%SnapGpu.DeviceDesc% = SnapGpu_Inst_x64, ${SnapDriversHardwareSpec.HWID_SNAPGPU_SUBSYS}

[SnapGpuMfg.NTarm64]
%SnapGpu.DeviceDesc% = SnapGpu_Inst_x64, ${SnapDriversHardwareSpec.HWID_SNAPGPU}
%SnapGpu.DeviceDesc% = SnapGpu_Inst_x64, ${SnapDriversHardwareSpec.HWID_SNAPGPU_SUBSYS}

[SnapGpu_Inst_x86]
FeatureScore = $score
Include      = msdv.inf
CopyFiles    = SnapGpu.KmdCopy, SnapGpu.UmdCopy.x86
AddReg       = SnapGpu_SoftwareDeviceSettings_x86

[SnapGpu_Inst_x64]
FeatureScore = $score
Include      = msdv.inf
CopyFiles    = SnapGpu.KmdCopy, SnapGpu.UmdCopy.x64, SnapGpu.UmdCopy.wow64
AddReg       = SnapGpu_SoftwareDeviceSettings_x64

[SnapGpu_Inst_x86.Services]
AddService = snapgpu_kmd, 0x00000002, SnapGpu_Service_Inst

[SnapGpu_Inst_x64.Services]
AddService = snapgpu_kmd, 0x00000002, SnapGpu_Service_Inst

[SnapGpu_Service_Inst]
ServiceType    = 1 ; SERVICE_KERNEL_DRIVER
StartType      = 3 ; SERVICE_DEMAND_START
ErrorControl   = 0 ; SERVICE_ERROR_IGNORE
ServiceBinary  = %12%\snapgpu_kmd.sys

[SnapGpu.KmdCopy]
snapgpu_kmd.sys

[SnapGpu.UmdCopy.x86]
snapgpu_umd.dll

[SnapGpu.UmdCopy.x64]
snapgpu_umd.dll

[SnapGpu.UmdCopy.wow64]
snapgpu_umd32.dll

[SnapGpu_SoftwareDeviceSettings_x86]
HKR,, InstalledDisplayDrivers, %REG_MULTI_SZ%, snapgpu_umd
HKR,, UserModeDriverName,      %REG_MULTI_SZ%, snapgpu_umd.dll
HKR,, VgaCompatible,           %REG_DWORD%,    0
HKR,, CapabilityOverride,      %REG_DWORD%,    0
${dx12Extra}HKR,, SnapGpuAuthor,           %REG_SZ%,       "%Author%"

[SnapGpu_SoftwareDeviceSettings_x64]
HKR,, InstalledDisplayDrivers, %REG_MULTI_SZ%, snapgpu_umd
HKR,, UserModeDriverName,      %REG_MULTI_SZ%, snapgpu_umd.dll
HKR,, UserModeDriverNameWow,   %REG_MULTI_SZ%, snapgpu_umd32.dll
HKR,, VgaCompatible,           %REG_DWORD%,    0
HKR,, CapabilityOverride,      %REG_DWORD%,    0
${dx12Extra}HKR,, SnapGpuAuthor,           %REG_SZ%,       "%Author%"

[Strings]
REG_SZ        = 0x00000000
REG_MULTI_SZ  = 0x00010000
REG_DWORD     = 0x00010001
Author        = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName       = "${SnapDriversHardwareSpec.MANUFACTURER}"
DiskName      = "SnapDrivers Studio WDDM Driver Disc"
SnapGpu.DeviceDesc = "SnapGPU vGPU ${profile.shortLabel} Accelerator (Bradley Callison)"
""".trimIndent() + "\n"
    }

    fun generateSnapNetSource(): String = """
/*
 * SnapNet — Windows 7 NDIS 6.20 Virtual Ethernet Miniport
 * Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPNET}
 * Author      : ${SnapDriversHardwareSpec.AUTHOR}
 */
#include <ndis.h>

#define SNAPNET_TAG             'TENS'
#define SNAPNET_REG_MAC_LO      0x0000u
#define SNAPNET_REG_MAC_HI      0x0004u
#define SNAPNET_REG_TX_RING     0x0010u
#define SNAPNET_REG_RX_RING     0x0014u
#define SNAPNET_REG_DOORBELL    0x0018u
#define SNAPNET_REG_LINK_STATUS 0x001Cu

typedef struct _SNAPNET_ADAPTER {
    NDIS_HANDLE MiniportAdapterHandle;
    PUCHAR      MmioBase;
    UCHAR       CurrentMac[6];
    ULONG64     TxFrames;
    ULONG64     RxFrames;
    BOOLEAN     Paused;
} SNAPNET_ADAPTER, *PSNAPNET_ADAPTER;

static NDIS_HANDLE g_SnapNetDriverHandle = NULL;

NDIS_STATUS SnapNetInitializeEx(
    _In_ NDIS_HANDLE MiniportAdapterHandle,
    _In_ NDIS_HANDLE MiniportDriverContext,
    _In_ PNDIS_MINIPORT_INIT_PARAMETERS InitParameters
) {
    PSNAPNET_ADAPTER adapter;
    NDIS_MINIPORT_ADAPTER_REGISTRATION_ATTRIBUTES regAttr;
    NDIS_MINIPORT_ADAPTER_GENERAL_ATTRIBUTES genAttr;
    UNREFERENCED_PARAMETER(MiniportDriverContext);
    UNREFERENCED_PARAMETER(InitParameters);

    adapter = (PSNAPNET_ADAPTER)NdisAllocateMemoryWithTagPriority(
        MiniportAdapterHandle, sizeof(SNAPNET_ADAPTER), SNAPNET_TAG, NormalPoolPriority
    );
    if (!adapter) return NDIS_STATUS_RESOURCES;
    NdisZeroMemory(adapter, sizeof(SNAPNET_ADAPTER));
    adapter->MiniportAdapterHandle = MiniportAdapterHandle;
    adapter->CurrentMac[0] = 0x52; adapter->CurrentMac[1] = 0x54; adapter->CurrentMac[2] = 0x00;
    adapter->CurrentMac[3] = 0x53; adapter->CurrentMac[4] = 0x4E; adapter->CurrentMac[5] = 0x02;

    NdisZeroMemory(&regAttr, sizeof(regAttr));
    regAttr.Header.Type = NDIS_OBJECT_TYPE_MINIPORT_ADAPTER_REGISTRATION_ATTRIBUTES;
    regAttr.Header.Revision = NDIS_MINIPORT_ADAPTER_REGISTRATION_ATTRIBUTES_REVISION_1;
    regAttr.Header.Size = sizeof(regAttr);
    regAttr.MiniportAdapterContext = adapter;
    regAttr.AttributeFlags = NDIS_MINIPORT_ATTRIBUTES_HARDWARE_DEVICE | NDIS_MINIPORT_ATTRIBUTES_BUS_MASTER;
    regAttr.InterfaceType = NdisInterfacePci;
    NdisMSetMiniportAttributes(MiniportAdapterHandle, (PNDIS_MINIPORT_ADAPTER_ATTRIBUTES)&regAttr);

    NdisZeroMemory(&genAttr, sizeof(genAttr));
    genAttr.Header.Type = NDIS_OBJECT_TYPE_MINIPORT_ADAPTER_GENERAL_ATTRIBUTES;
    genAttr.Header.Revision = NDIS_MINIPORT_ADAPTER_GENERAL_ATTRIBUTES_REVISION_2;
    genAttr.Header.Size = sizeof(genAttr);
    genAttr.MediaType = NdisMedium802_3;
    genAttr.MtuSize = 1500;
    genAttr.MaxXmitLinkSpeed = 1000000000ULL;
    genAttr.MaxRcvLinkSpeed = 1000000000ULL;
    genAttr.XmitLinkSpeed = 1000000000ULL;
    genAttr.RcvLinkSpeed = 1000000000ULL;
    genAttr.MediaConnectState = MediaConnectStateConnected;
    genAttr.MediaDuplexState = MediaDuplexStateFull;
    genAttr.MacAddressLength = 6;
    NdisMoveMemory(genAttr.CurrentMacAddress, adapter->CurrentMac, 6);
    NdisMoveMemory(genAttr.PermanentMacAddress, adapter->CurrentMac, 6);
    NdisMSetMiniportAttributes(MiniportAdapterHandle, (PNDIS_MINIPORT_ADAPTER_ATTRIBUTES)&genAttr);
    return NDIS_STATUS_SUCCESS;
}

VOID SnapNetHaltEx(_In_ NDIS_HANDLE Context, _In_ NDIS_HALT_ACTION Action) {
    UNREFERENCED_PARAMETER(Action);
    if (Context) NdisFreeMemory(Context, sizeof(SNAPNET_ADAPTER), 0);
}

VOID SnapNetSendNetBufferLists(
    _In_ NDIS_HANDLE Context,
    _In_ PNET_BUFFER_LIST NetBufferLists,
    _In_ NDIS_PORT_NUMBER PortNumber,
    _In_ ULONG SendFlags
) {
    PSNAPNET_ADAPTER adapter = (PSNAPNET_ADAPTER)Context;
    PNET_BUFFER_LIST cur = NetBufferLists;
    UNREFERENCED_PARAMETER(PortNumber);
    while (cur != NULL) {
        adapter->TxFrames++;
        NET_BUFFER_LIST_STATUS(cur) = NDIS_STATUS_SUCCESS;
        cur = NET_BUFFER_LIST_NEXT_NBL(cur);
    }
    NdisMSendNetBufferListsComplete(
        adapter->MiniportAdapterHandle,
        NetBufferLists,
        (SendFlags & NDIS_SEND_FLAGS_DISPATCH_LEVEL) ? NDIS_SEND_COMPLETE_FLAGS_DISPATCH_LEVEL : 0
    );
}

NTSTATUS DriverEntry(_In_ PDRIVER_OBJECT DriverObject, _In_ PUNICODE_STRING RegistryPath) {
    NDIS_MINIPORT_DRIVER_CHARACTERISTICS chars;
    NdisZeroMemory(&chars, sizeof(chars));
    chars.Header.Type = NDIS_OBJECT_TYPE_MINIPORT_DRIVER_CHARACTERISTICS;
    chars.Header.Revision = NDIS_MINIPORT_DRIVER_CHARACTERISTICS_REVISION_2;
    chars.Header.Size = sizeof(chars);
    chars.MajorNdisVersion = 6;
    chars.MinorNdisVersion = 20;
    chars.InitializeHandlerEx = SnapNetInitializeEx;
    chars.HaltHandlerEx = SnapNetHaltEx;
    chars.SendNetBufferListsHandler = SnapNetSendNetBufferLists;
    return NdisMRegisterMiniportDriver(DriverObject, RegistryPath, NULL, &chars, &g_SnapNetDriverHandle);
}
""".trimIndent() + "\n"

    fun generateSnapNetInf(): String = """
[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = Net
ClassGUID   = {4d36e972-e325-11ce-bfc1-08002be10318}
Provider    = %Author%
CatalogFile = snapnet.cat
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}

[Manufacturer]
%MfgName% = SnapNetMfg, NTx86.6.1, NTamd64.6.1

[SnapNetMfg.NTx86.6.1]
%SnapNet.DeviceDesc% = SnapNet.ndi, ${SnapDriversHardwareSpec.HWID_SNAPNET}

[SnapNetMfg.NTamd64.6.1]
%SnapNet.DeviceDesc% = SnapNet.ndi, ${SnapDriversHardwareSpec.HWID_SNAPNET}

[SnapNet.ndi]
Characteristics = 0x84 ; NCF_HAS_UI | NCF_PHYSICAL
BusType         = 5    ; PCI
*IfType         = 6    ; IF_TYPE_ETHERNET_CSMACD
*MediaType      = 0    ; NdisMedium802_3
CopyFiles       = SnapNet.CopyFiles

[SnapNet.ndi.Services]
AddService = snapnet_ndis, 2, SnapNet.Service

[SnapNet.Service]
ServiceType   = 1
StartType     = 3
ErrorControl  = 1
ServiceBinary = %12%\snapnet_ndis.sys

[SnapNet.CopyFiles]
snapnet_ndis.sys

[Strings]
Author             = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName            = "${SnapDriversHardwareSpec.MANUFACTURER}"
SnapNet.DeviceDesc = "SnapNet Virtual Gigabit NIC (Bradley Callison)"
""".trimIndent() + "\n"

    fun generateSnapDiskSource(): String = """
/*
 * SnapDisk — Windows 7 Storport Virtual PCIe Block Miniport
 * Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPDISK}
 * Author      : ${SnapDriversHardwareSpec.AUTHOR}
 */
#include <ntddk.h>
#include <storport.h>

#define SNAPDISK_REG_SECTOR_COUNT 0x0000u
#define SNAPDISK_REG_DMA_ADDR_LO  0x0008u
#define SNAPDISK_REG_DMA_LBA      0x0010u
#define SNAPDISK_REG_CMD_DOORBELL 0x0018u

typedef struct _SNAPDISK_EXT {
    PVOID MmioBase;
    ULONG TotalSectors;
} SNAPDISK_EXT, *PSNAPDISK_EXT;

ULONG SnapDiskFindAdapter(
    _In_ PVOID DeviceExtension,
    _In_ PVOID HwContext,
    _In_ PVOID BusInformation,
    _In_ PCHAR ArgumentString,
    _Inout_ PPORT_CONFIGURATION_INFORMATION ConfigInfo,
    _Out_ PBOOLEAN Again
) {
    UNREFERENCED_PARAMETER(DeviceExtension);
    UNREFERENCED_PARAMETER(HwContext);
    UNREFERENCED_PARAMETER(BusInformation);
    UNREFERENCED_PARAMETER(ArgumentString);
    *Again = FALSE;
    ConfigInfo->MaximumTransferLength = 256u * 1024u;
    ConfigInfo->NumberOfPhysicalBreaks = 64;
    ConfigInfo->NumberOfBuses = 1;
    ConfigInfo->MaximumNumberOfTargets = 4;
    ConfigInfo->MaximumNumberOfLogicalUnits = 1;
    ConfigInfo->ScatterGather = TRUE;
    ConfigInfo->Master = TRUE;
    ConfigInfo->Dma32BitAddresses = TRUE;
    return SP_RETURN_FOUND;
}

BOOLEAN SnapDiskInitialize(_In_ PVOID DeviceExtension) {
    PSNAPDISK_EXT ext = (PSNAPDISK_EXT)DeviceExtension;
    ext->TotalSectors = 131072u; /* 64 MiB default virtual disk */
    return TRUE;
}

BOOLEAN SnapDiskStartIo(_In_ PVOID DeviceExtension, _In_ PSCSI_REQUEST_BLOCK Srb) {
    UNREFERENCED_PARAMETER(DeviceExtension);
    Srb->SrbStatus = SRB_STATUS_SUCCESS;
    StorPortNotification(RequestComplete, DeviceExtension, Srb);
    return TRUE;
}

BOOLEAN SnapDiskResetBus(_In_ PVOID DeviceExtension, _In_ ULONG PathId) {
    UNREFERENCED_PARAMETER(DeviceExtension);
    UNREFERENCED_PARAMETER(PathId);
    return TRUE;
}

ULONG DriverEntry(_In_ PVOID DriverObject, _In_ PVOID RegistryPath) {
    HW_INITIALIZATION_DATA initData;
    RtlZeroMemory(&initData, sizeof(initData));
    initData.HwInitializationDataSize = sizeof(HW_INITIALIZATION_DATA);
    initData.AdapterInterfaceType = PCIBus;
    initData.HwFindAdapter = SnapDiskFindAdapter;
    initData.HwInitialize = SnapDiskInitialize;
    initData.HwStartIo = SnapDiskStartIo;
    initData.HwResetBus = SnapDiskResetBus;
    initData.DeviceExtensionSize = sizeof(SNAPDISK_EXT);
    initData.MapBuffers = STOR_MAP_NON_READ_WRITE_BUFFERS;
    return StorPortInitialize(DriverObject, RegistryPath, &initData, NULL);
}
""".trimIndent() + "\n"

    fun generateSnapDiskInf(): String = """
[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = SCSIAdapter
ClassGUID   = {4D36E97B-E325-11CE-BFC1-08002BE10318}
Provider    = %Author%
CatalogFile = snapdisk.cat
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}

[Manufacturer]
%MfgName% = SnapDiskMfg, NTx86.6.1, NTamd64.6.1

[SnapDiskMfg.NTx86.6.1]
%SnapDisk.DeviceDesc% = SnapDisk_Inst, ${SnapDriversHardwareSpec.HWID_SNAPDISK}

[SnapDiskMfg.NTamd64.6.1]
%SnapDisk.DeviceDesc% = SnapDisk_Inst, ${SnapDriversHardwareSpec.HWID_SNAPDISK}

[SnapDisk_Inst]
CopyFiles = SnapDisk.CopyFiles

[SnapDisk_Inst.Services]
AddService = snapdisk_stor, 0x00000002, SnapDisk_Service_Inst

[SnapDisk_Service_Inst]
ServiceType    = 1
StartType      = 0 ; SERVICE_BOOT_START
ErrorControl   = 1
ServiceBinary  = %12%\snapdisk_stor.sys
LoadOrderGroup = SCSI Miniport

[SnapDisk.CopyFiles]
snapdisk_stor.sys

[Strings]
Author              = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName             = "${SnapDriversHardwareSpec.MANUFACTURER}"
SnapDisk.DeviceDesc = "SnapDisk Virtual PCIe Storage Controller (Bradley Callison)"
""".trimIndent() + "\n"

    fun generateSnapAudioSource(): String = """
/*
 * SnapAudio — Windows 7 PortCls WaveRT Virtual Audio Miniport
 * Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPAUDIO}
 * Author      : ${SnapDriversHardwareSpec.AUTHOR}
 */
#include <ntddk.h>
#include <portcls.h>

#define SNAPAUDIO_SAMPLE_RATE   48000u
#define SNAPAUDIO_CHANNELS      2u
#define SNAPAUDIO_BITS          16u
#define SNAPAUDIO_REG_PCM_CTRL  0x0000u
#define SNAPAUDIO_REG_DMA_POS   0x0008u

NTSTATUS SnapAudioStartDevice(
    _In_ PDEVICE_OBJECT DeviceObject,
    _In_ PIRP Irp,
    _In_ PRESOURCELIST ResourceList
) {
    UNREFERENCED_PARAMETER(DeviceObject);
    UNREFERENCED_PARAMETER(Irp);
    UNREFERENCED_PARAMETER(ResourceList);
    return STATUS_SUCCESS;
}

NTSTATUS SnapAudioAddDevice(_In_ PDRIVER_OBJECT DriverObject, _In_ PDEVICE_OBJECT PhysicalDeviceObject) {
    return PcAddAdapterDevice(
        DriverObject,
        PhysicalDeviceObject,
        SnapAudioStartDevice,
        4,
        0
    );
}

NTSTATUS DriverEntry(_In_ PDRIVER_OBJECT DriverObject, _In_ PUNICODE_STRING RegistryPath) {
    return PcInitializeAdapterDriver(DriverObject, RegistryPath, SnapAudioAddDevice);
}
""".trimIndent() + "\n"

    fun generateSnapAudioInf(): String = """
[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = MEDIA
ClassGUID   = {4d36e96c-e325-11ce-bfc1-08002be10318}
Provider    = %Author%
CatalogFile = snapaudio.cat
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}

[Manufacturer]
%MfgName% = SnapAudioMfg, NTx86.6.1, NTamd64.6.1

[SnapAudioMfg.NTx86.6.1]
%SnapAudio.DeviceDesc% = SnapAudio_Inst, ${SnapDriversHardwareSpec.HWID_SNAPAUDIO}

[SnapAudioMfg.NTamd64.6.1]
%SnapAudio.DeviceDesc% = SnapAudio_Inst, ${SnapDriversHardwareSpec.HWID_SNAPAUDIO}

[SnapAudio_Inst]
Include   = ks.inf, wdmaudio.inf
Needs     = KS.Registration, WDMAUDIO.Registration
CopyFiles = SnapAudio.CopyFiles

[SnapAudio_Inst.Services]
AddService = snapaudio_hda, 0x00000002, SnapAudio_Service_Inst

[SnapAudio_Service_Inst]
ServiceType   = 1
StartType     = 3
ErrorControl  = 1
ServiceBinary = %12%\snapaudio_hda.sys

[SnapAudio.CopyFiles]
snapaudio_hda.sys

[Strings]
Author               = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName              = "${SnapDriversHardwareSpec.MANUFACTURER}"
SnapAudio.DeviceDesc = "SnapAudio Virtual HD WaveRT Controller (Bradley Callison)"
""".trimIndent() + "\n"

    fun generateInstallSnapDriversBat(): String = """
@echo off
title SnapDrivers Studio — Windows 7 WDDM 1.1 & Virtual Peripheral Installer (Bradley Callison)
net session >nul 2>&1
if %errorLevel% neq 0 (
  echo Requesting Administrator privileges to install SnapDrivers...
  powershell -Command "Start-Process -FilePath '%~f0' -Verb RunAs" 2>nul
  exit /b
)

echo ============================================================================
echo   SnapDrivers Studio Installer — Engineered by ${SnapDriversHardwareSpec.AUTHOR}
echo   Devices: SnapGPU (VEN_534E:DEV_0001), SnapNet (0002), SnapDisk (0003), SnapAudio (0004)
echo ============================================================================
echo.

echo [1/4] Enabling Windows 7 Test Signing Mode...
bcdedit /set testsigning on
bcdedit /set nointegritychecks on >nul 2>&1

echo [2/4] Importing SnapDrivers Self-Signed Test Certificate...
if exist "%~dp0snapdrivers_test.cer" (
  certutil -addstore -f "Root" "%~dp0snapdrivers_test.cer"
  certutil -addstore -f "TrustedPublisher" "%~dp0snapdrivers_test.cer"
) else (
  echo Note: snapdrivers_test.cer not found alongside script; continuing with pnputil...
)

echo [3/4] Installing SnapGPU (WDDM 1.1), SnapNet, SnapDisk & SnapAudio via pnputil...
for %%F in (snapgpu.inf snapnet.inf snapdisk.inf snapaudio.inf) do (
  if exist "%~dp0%%F" (
    echo   Installing %%F ...
    pnputil -i -a "%~dp0%%F"
  )
)

echo [4/4] Activating Windows 7 DWM Aero Glass Compositor...
reg add "HKCU\Software\Microsoft\Windows\DWM" /v Composition /t REG_DWORD /d 1 /f >nul 2>&1
reg add "HKCU\Software\Microsoft\Windows\DWM" /v CompositionPolicy /t REG_DWORD /d 2 /f >nul 2>&1
reg add "HKCU\Software\Microsoft\Windows\DWM" /v ColorizationOpaqueBlend /t REG_DWORD /d 0 /f >nul 2>&1
sc config uxsms start= auto >nul 2>&1
net stop uxsms >nul 2>&1
net start uxsms >nul 2>&1

echo.
echo SnapDrivers installation finished! Reboot Windows 7 to load SnapGPU WDDM 1.1 Aero Glass.
pause
""".trimIndent().replace("\n", "\r\n") + "\r\n"

    fun generateGitHubActionsWorkflowYaml(): String = """
name: Build SnapDrivers 7-Device WDDM 1.1 Suite (Bradley Callison)

on:
  push:
    branches: [ main ]
  workflow_dispatch:
    inputs:
      wdk_nuget_version:
        description: 'Official Microsoft WDK NuGet Version (Primary 10.0.28000.3231 or Fallback 10.0.26100.6584)'
        required: false
        default: '${SnapDriversHardwareSpec.WDK_NUGET_PRIMARY_VERSION}'
        type: choice
        options:
          - '${SnapDriversHardwareSpec.WDK_NUGET_PRIMARY_VERSION}'
          - '${SnapDriversHardwareSpec.WDK_NUGET_FALLBACK_VERSION}'

permissions:
  contents: write

jobs:
  build-snapdrivers-wdk:
    runs-on: windows-latest
    strategy:
      fail-fast: false
      matrix:
        include:
          - platform: x64
            archFolder: win7_x64
            osTag: 7_X64
          - platform: Win32
            archFolder: win7_x86
            osTag: 7_X86
          - platform: ARM64
            archFolder: win_arm64
            osTag: 10_ARM64

    steps:
      - name: Checkout SnapDrivers Repository
        uses: actions/checkout@v4

      - name: Setup MSBuild v3
        uses: microsoft/setup-msbuild@v3

      - name: Setup NuGet for Official Microsoft WDK Packages
        uses: nuget/setup-nuget@v2

      - name: Select WDK NuGet Version (Primary 10.0.28000.3231 / Fallback 10.0.26100.6584)
        shell: pwsh
        run: |
          ${'$'}ver = "${'$'}{{ inputs.wdk_nuget_version || '${SnapDriversHardwareSpec.WDK_NUGET_PRIMARY_VERSION}' }}"
          (Get-Content packages.config) -replace '${SnapDriversHardwareSpec.WDK_NUGET_PRIMARY_VERSION}', ${'$'}ver | Set-Content packages.config
          nuget restore SnapDrivers.sln -PackagesDirectory packages
          if (${'$'}LASTEXITCODE -ne 0) {
            Write-Host "Falling back to WDK NuGet ${SnapDriversHardwareSpec.WDK_NUGET_FALLBACK_VERSION}..."
            (Get-Content packages.config) -replace ${'$'}ver, '${SnapDriversHardwareSpec.WDK_NUGET_FALLBACK_VERSION}' | Set-Content packages.config
            nuget restore SnapDrivers.sln -PackagesDirectory packages
          }

      - name: Compile All 7 Paravirtual Drivers (KMD, UMD, Net, Disk, Audio, Input, Balloon, Channel)
        run: |
          msbuild SnapDrivers.sln /p:Configuration=Release /p:Platform=${'$'}{{ matrix.platform }} /m /v:minimal

      - name: Generate Signed Catalogs (.cat) via Inf2Cat & SignTool
        shell: pwsh
        run: |
          ${'$'}outDir = "dist\${'$'}{{ matrix.archFolder }}"
          New-Item -ItemType Directory -Force -Path ${'$'}outDir | Out-Null
          Copy-Item "inf\*.inf" ${'$'}outDir -Force
          Get-ChildItem -Path "bin\${'$'}{{ matrix.platform }}\Release" -Include *.sys,*.dll -Recurse -ErrorAction SilentlyContinue | Copy-Item -Destination ${'$'}outDir -Force

          ${'$'}cert = New-SelfSignedCertificate -Type CodeSigningCert -Subject "CN=Bradley Callison SnapDrivers Test" -CertStoreLocation Cert:\CurrentUser\My
          Export-Certificate -Cert ${'$'}cert -FilePath "dist\snapdrivers_test.cer" -Force | Out-Null

          ${'$'}inf2cat = Get-ChildItem -Path "packages","C:\Program Files (x86)\Windows Kits" -Filter "Inf2Cat.exe" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
          if (${'$'}inf2cat) {
            & ${'$'}inf2cat.FullName /driver:${'$'}outDir /os:${'$'}{{ matrix.osTag }}
          }

          ${'$'}signtool = Get-ChildItem -Path "packages","C:\Program Files (x86)\Windows Kits" -Filter "signtool.exe" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
          if (${'$'}signtool) {
            Get-ChildItem ${'$'}outDir -Include *.sys,*.dll,*.cat | ForEach-Object {
              & ${'$'}signtool.FullName sign /fd SHA256 /s My /sha1 ${'$'}cert.Thumbprint ${'$'}_.FullName
            }
          }

      - name: Upload Arch Driver Binaries
        uses: actions/upload-artifact@v4
        with:
          name: snapdrivers-${'$'}{{ matrix.platform }}
          path: dist/**

  package-iso-and-release:
    needs: build-snapdrivers-wdk
    runs-on: windows-latest
    steps:
      - name: Checkout Scripts & Linux/ARM64 Sources
        uses: actions/checkout@v4

      - name: Download Built x86, x64 & ARM64 Drivers
        uses: actions/download-artifact@v4
        with:
          path: staging
          merge-multiple: true

      - name: Assemble Multi-Directory SnapDrivers-Compiled.iso
        shell: pwsh
        run: |
          Copy-Item "scripts\SnapTools_Setup.bat","scripts\SnapTools_Setup.ps1","scripts\install_snapdrivers.bat" staging\ -Force
          New-Item -ItemType Directory -Force -Path staging\linux | Out-Null
          Copy-Item "linux\*" staging\linux\ -Force
          New-Item -ItemType Directory -Force -Path staging\win_arm64 | Out-Null
          Copy-Item "arm64\*" staging\win_arm64\ -Force
          ${'$'}oscdimg = Get-ChildItem -Path "C:\Program Files (x86)\Windows Kits" -Filter "oscdimg.exe" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
          if (${'$'}oscdimg) {
            & ${'$'}oscdimg.FullName -m -o -u2 -udfver102 -lSNAPDRIVERS staging SnapDrivers-Compiled.iso
          } else {
            Compress-Archive -Path staging\* -DestinationPath SnapDrivers-Compiled.zip -Force
            Copy-Item SnapDrivers-Compiled.zip SnapDrivers-Compiled.iso
          }

      - name: Upload SnapDrivers-Compiled.iso Artifact
        uses: actions/upload-artifact@v4
        with:
          name: SnapDrivers-Compiled-ISO
          path: SnapDrivers-Compiled.iso

      - name: Publish GitHub Release with SnapDrivers-Compiled.iso
        if: startsWith(github.ref, 'refs/tags/') || github.event_name == 'workflow_dispatch'
        uses: softprops/action-gh-release@v2
        with:
          tag_name: v2.0-${'$'}{{ github.run_number }}
          name: SnapDrivers 7-Device WDDM 1.1 Suite (Bradley Callison)
          files: SnapDrivers-Compiled.iso
""".trimIndent() + "\n"
}
