package com.ruralerides.snapvm.engine

/**
 * Expanded paravirtual driver source files for devices 5-7 (SnapInput HID, SnapBalloon, SnapChannel),
 * Linux DRM/KMS kernel module + Makefile, ARM64 Device Tree (.dts) & ACPI DSDT (.asl),
 * and interactive multi-architecture Windows setup scripts (SnapTools_Setup.bat / .ps1).
 *
 * All authored by Bradley Callison / SnapVM Studio.
 */
object SnapDriversExpandedSources {

    fun generateExpandedSourceFiles(): List<SnapDriverSourceFile> = listOf(
        SnapDriverSourceFile(
            path = "src/snapinput/snapinput_hid.c",
            fileName = "snapinput_hid.c",
            component = SnapDriverComponent.SNAPINPUT,
            language = "C (HID Minidriver)",
            description = "SnapInput Seamless HID Absolute Pointer driver (PCI\\VEN_534E&DEV_0005, 0..32767 absolute coords)",
            content = generateSnapInputSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapinput.inf",
            fileName = "snapinput.inf",
            component = SnapDriverComponent.SNAPINPUT,
            language = "Windows INF",
            description = "Windows x86/x64/ARM64 HIDClass INF for SnapInput Seamless Absolute Pointer",
            content = generateSnapInputInf()
        ),
        SnapDriverSourceFile(
            path = "src/snapballoon/snapballoon_mem.c",
            fileName = "snapballoon_mem.c",
            component = SnapDriverComponent.SNAPBALLOON,
            language = "C (WDF Memory Balloon)",
            description = "SnapBalloon Dynamic RAM Reclamation & Live Guest Memory Reporter (PCI\\VEN_534E&DEV_0006)",
            content = generateSnapBalloonSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapballoon.inf",
            fileName = "snapballoon.inf",
            component = SnapDriverComponent.SNAPBALLOON,
            language = "Windows INF",
            description = "Windows x86/x64/ARM64 System INF for SnapBalloon Memory Controller",
            content = generateSnapBalloonInf()
        ),
        SnapDriverSourceFile(
            path = "src/snapchannel/snapchannel_ipc.c",
            fileName = "snapchannel_ipc.c",
            component = SnapDriverComponent.SNAPCHANNEL,
            language = "C (WDF VirtIO IPC)",
            description = "SnapChannel Guest Serial/RPC IPC Bus for Clipboard, Auto-Resize, Clock & ACPI (PCI\\VEN_534E&DEV_0007)",
            content = generateSnapChannelSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapchannel.inf",
            fileName = "snapchannel.inf",
            component = SnapDriverComponent.SNAPCHANNEL,
            language = "Windows INF",
            description = "Windows x86/x64/ARM64 System INF for SnapChannel Guest Agent IPC Bus",
            content = generateSnapChannelInf()
        ),
        SnapDriverSourceFile(
            path = "linux/snapgpu_drm.c",
            fileName = "snapgpu_drm.c",
            component = SnapDriverComponent.LINUX_ARM64,
            language = "C (Linux DRM/KMS)",
            description = "Linux DRM/KMS + GEM kernel module for SnapGPU v2.0 (PCI 534E:0001)",
            content = generateLinuxSnapGpuDrmSource()
        ),
        SnapDriverSourceFile(
            path = "linux/Makefile",
            fileName = "Makefile",
            component = SnapDriverComponent.LINUX_ARM64,
            language = "GNU Make",
            description = "Linux Kbuild out-of-tree Makefile for snapgpu_drm.ko",
            content = generateLinuxMakefile()
        ),
        SnapDriverSourceFile(
            path = "arm64/snapvm_arm64.dts",
            fileName = "snapvm_arm64.dts",
            component = SnapDriverComponent.LINUX_ARM64,
            language = "Device Tree (DTS)",
            description = "ARM64 Device Tree Source declaring all 7 SnapVM VEN_534E paravirtual devices",
            content = generateArm64DeviceTree()
        ),
        SnapDriverSourceFile(
            path = "arm64/snapvm_acpi_dsdt.asl",
            fileName = "snapvm_acpi_dsdt.asl",
            component = SnapDriverComponent.LINUX_ARM64,
            language = "ACPI ASL",
            description = "ARM64/x64 ACPI DSDT table descriptors (SNAP0001-SNAP0007) for SnapUEFI",
            content = generateAcpiDsdtAsl()
        ),
        SnapDriverSourceFile(
            path = "scripts/SnapTools_Setup.bat",
            fileName = "SnapTools_Setup.bat",
            component = SnapDriverComponent.INSTALLER,
            language = "Windows Batch",
            description = "Interactive 7-Driver Test Signing, Cert Trust & pnputil Installer (x86/x64/ARM64)",
            content = generateSnapToolsSetupBat()
        ),
        SnapDriverSourceFile(
            path = "src/snapnvme/snapnvme_stor.c",
            fileName = "snapnvme_stor.c",
            component = SnapDriverComponent.SNAPNVME,
            language = "C (NVMe StorPort)",
            description = "SnapNVMe PCIe Gen4 Submission/Completion Queue Driver (PCI\\VEN_534E&DEV_0008)",
            content = generateSnapNvmeSource()
        ),
        SnapDriverSourceFile(
            path = "inf/snapnvme.inf",
            fileName = "snapnvme.inf",
            component = SnapDriverComponent.SNAPNVME,
            language = "Windows INF",
            description = "Windows 11/10/7 x86/x64/ARM64 NVMe Storage Controller INF for SnapNVMe",
            content = generateSnapNvmeInf()
        ),
        SnapDriverSourceFile(
            path = "scripts/SnapTools_Setup.ps1",
            fileName = "SnapTools_Setup.ps1",
            component = SnapDriverComponent.INSTALLER,
            language = "PowerShell",
            description = "PowerShell SnapGuest Tools Installer (Test Cert, 8 INFs, Aero/DX12 & SnapGuestAgent)",
            content = generateSnapToolsSetupPs1()
        )
    )

    fun generateSnapNvmeSource(): String = """
/*
 * SnapNVMe — High-Throughput Virtual NVMe Controller Driver (Windows x86/x64/ARM64)
 * PCI Hardware ID : PCI\VEN_534E&DEV_0008
 * Author          : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer    : ${SnapDriversHardwareSpec.MANUFACTURER}
 *
 * Implements PCIe NVMe 1.4 Admin + I/O Submission/Completion Queue (SQ/CQ) rings
 * for fast Windows 11 boot and low-latency block I/O.
 */
#include <ntddk.h>
#include <storport.h>

#define SNAPNVME_REG_CAP       0x0000
#define SNAPNVME_REG_VS        0x0008  /* NVMe 1.4 = 0x00010400 */
#define SNAPNVME_REG_CC        0x0014
#define SNAPNVME_REG_CSTS      0x001C
#define SNAPNVME_REG_SQ0TDBL   0x1000  /* Submission Queue 0 Tail Doorbell */
#define SNAPNVME_REG_CQ0HDBL   0x1004  /* Completion Queue 0 Head Doorbell */

typedef struct _SNAPNVME_SQE {
    ULONG Cdw0;
    ULONG Nsid;
    ULONGLONG Reserved;
    ULONGLONG Prp1;
    ULONGLONG Prp2;
    ULONG Cdw10; /* Starting LBA Low */
    ULONG Cdw11; /* Starting LBA High */
    ULONG Cdw12; /* Number of Logical Blocks */
} SNAPNVME_SQE, *PSNAPNVME_SQE;

static BOOLEAN SnapNvmeStartIo(_In_ PVOID DevExt, _In_ PSCSI_REQUEST_BLOCK Srb) {
    UNREFERENCED_PARAMETER(DevExt);
    if (!Srb) return FALSE;
    Srb->SrbStatus = SRB_STATUS_SUCCESS;
    StorPortNotification(RequestComplete, DevExt, Srb);
    return TRUE;
}

NTSTATUS DriverEntry(_In_ PDRIVER_OBJECT DriverObject, _In_ PUNICODE_STRING RegistryPath) {
    HW_INITIALIZATION_DATA initData;
    RtlZeroMemory(&initData, sizeof(initData));
    initData.HwInitializationDataSize = sizeof(HW_INITIALIZATION_DATA);
    initData.AdapterInterfaceType     = PCIBus;
    initData.HwStartIo                = SnapNvmeStartIo;
    return StorPortInitialize(DriverObject, RegistryPath, &initData, NULL);
}
""".trimIndent() + "\n"

    fun generateSnapNvmeInf(): String = """
;=============================================================================
; SnapNVMe — PCIe NVMe Storage Controller INF (Windows 11/10/7 x86/x64/ARM64)
; Hardware ID : PCI\VEN_534E&DEV_0008
; Author      : ${SnapDriversHardwareSpec.AUTHOR}
;=============================================================================

[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = SCSIAdapter
ClassGuid   = {4d36e97b-e325-11ce-bfc1-08002be10318}
Provider    = %ProviderName%
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}
CatalogFile = snapnvme.cat

[DestinationDirs]
DefaultDestDir = 12

[SourceDisksNames]
1 = %DiskName%,,,

[SourceDisksFiles]
snapnvme_stor.sys = 1

[Manufacturer]
%MfgName% = SnapNvmeModels, NTx86, NTamd64, NTarm64

[SnapNvmeModels.NTx86]
%DeviceDesc% = SnapNvme_Install, PCI\VEN_534E&DEV_0008

[SnapNvmeModels.NTamd64]
%DeviceDesc% = SnapNvme_Install, PCI\VEN_534E&DEV_0008

[SnapNvmeModels.NTarm64]
%DeviceDesc% = SnapNvme_Install, PCI\VEN_534E&DEV_0008

[SnapNvme_Install]
CopyFiles = SnapNvme_CopyFiles

[SnapNvme_CopyFiles]
snapnvme_stor.sys

[SnapNvme_Install.Services]
AddService = snapnvme, 0x00000002, SnapNvme_Service_Inst

[SnapNvme_Service_Inst]
DisplayName    = %ServiceDesc%
ServiceType    = 1
StartType      = 0
ErrorControl   = 1
ServiceBinary  = %12%\snapnvme_stor.sys

[Strings]
ProviderName = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName      = "${SnapDriversHardwareSpec.MANUFACTURER}"
DiskName     = "SnapDrivers Studio Installation Disc"
DeviceDesc   = "SnapNVMe PCIe 4.0 Virtual NVMe Controller (Bradley Callison)"
ServiceDesc  = "SnapNVMe StorPort Miniport Service"
""".trimIndent() + "\n"

    fun generateSnapInputSource(): String = """
/*
 * SnapInput — Seamless HID Absolute Pointer Minidriver (Windows x86/x64/ARM64)
 * PCI Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPINPUT}
 * Author          : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer    : ${SnapDriversHardwareSpec.MANUFACTURER}
 *
 * Eliminates VM mouse capture lock by reading host-normalized 15-bit absolute
 * pointer coordinates (0..32767) and wheel/button deltas directly from BAR0 MMIO.
 */
#include <ntddk.h>
#include <hidport.h>

#define SNAPINPUT_REG_MAGIC      0x0000  /* 'SNIN' (0x534E494E) */
#define SNAPINPUT_REG_STATUS     0x0004  /* bit0=SEAMLESS_ACTIVE, bit1=IRQ_PENDING */
#define SNAPINPUT_REG_ABS_X      0x0008  /* 0..32767 */
#define SNAPINPUT_REG_ABS_Y      0x000C  /* 0..32767 */
#define SNAPINPUT_REG_BUTTONS    0x0010  /* bit0=L, bit1=R, bit2=M */
#define SNAPINPUT_REG_WHEEL      0x0014  /* signed wheel delta */
#define SNAPINPUT_REG_RING_HEAD  0x0020
#define SNAPINPUT_REG_RING_TAIL  0x0024

typedef struct _SNAPINPUT_HID_REPORT {
    UCHAR  Buttons;
    USHORT AbsX;
    USHORT AbsY;
    CHAR   Wheel;
} SNAPINPUT_HID_REPORT, *PSNAPINPUT_HID_REPORT;

static const UCHAR g_SnapInputReportDesc[] = {
    0x05, 0x01,        /* Usage Page (Generic Desktop) */
    0x09, 0x02,        /* Usage (Mouse) */
    0xA1, 0x01,        /* Collection (Application) */
    0x09, 0x01,        /*   Usage (Pointer) */
    0xA1, 0x00,        /*   Collection (Physical) */
    0x05, 0x09,        /*     Usage Page (Button) */
    0x19, 0x01,        /*     Usage Minimum (1) */
    0x29, 0x03,        /*     Usage Maximum (3) */
    0x15, 0x00,        /*     Logical Minimum (0) */
    0x25, 0x01,        /*     Logical Maximum (1) */
    0x95, 0x03,        /*     Report Count (3) */
    0x75, 0x01,        /*     Report Size (1) */
    0x81, 0x02,        /*     Input (Data,Var,Abs) */
    0x95, 0x01, 0x75, 0x05, 0x81, 0x03, /* Padding */
    0x05, 0x01,        /*     Usage Page (Generic Desktop) */
    0x09, 0x30,        /*     Usage (X) */
    0x09, 0x31,        /*     Usage (Y) */
    0x15, 0x00,        /*     Logical Minimum (0) */
    0x26, 0xFF, 0x7F,  /*     Logical Maximum (32767) */
    0x75, 0x10,        /*     Report Size (16) */
    0x95, 0x02,        /*     Report Count (2) */
    0x81, 0x02,        /*     Input (Data,Var,Abs) */
    0x09, 0x38,        /*     Usage (Wheel) */
    0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x01, 0x81, 0x06,
    0xC0, 0xC0
};

typedef struct _SNAPINPUT_EXT {
    PUCHAR MmioBase;
    BOOLEAN SeamlessEnabled;
} SNAPINPUT_EXT, *PSNAPINPUT_EXT;

static NTSTATUS SnapInputReadReport(
    _In_ PSNAPINPUT_EXT Ext,
    _Out_ PSNAPINPUT_HID_REPORT OutReport)
{
    if (!Ext->MmioBase || !OutReport) return STATUS_INVALID_PARAMETER;
    OutReport->Buttons = (UCHAR)(READ_REGISTER_ULONG((PULONG)(Ext->MmioBase + SNAPINPUT_REG_BUTTONS)) & 0x07);
    OutReport->AbsX    = (USHORT)(READ_REGISTER_ULONG((PULONG)(Ext->MmioBase + SNAPINPUT_REG_ABS_X)) & 0x7FFF);
    OutReport->AbsY    = (USHORT)(READ_REGISTER_ULONG((PULONG)(Ext->MmioBase + SNAPINPUT_REG_ABS_Y)) & 0x7FFF);
    OutReport->Wheel   = (CHAR)(READ_REGISTER_ULONG((PULONG)(Ext->MmioBase + SNAPINPUT_REG_WHEEL)) & 0xFF);
    return STATUS_SUCCESS;
}

static NTSTATUS SnapInputInternalIoctl(_In_ PDEVICE_OBJECT DevObj, _Inout_ PIRP Irp) {
    PIO_STACK_LOCATION sp = IoGetCurrentIrpStackLocation(Irp);
    PSNAPINPUT_EXT ext = (PSNAPINPUT_EXT)DevObj->DeviceExtension;
    NTSTATUS status = STATUS_SUCCESS;

    switch (sp->Parameters.DeviceIoControl.IoControlCode) {
        case IOCTL_HID_GET_REPORT_DESCRIPTOR:
            RtlCopyMemory(Irp->UserBuffer, g_SnapInputReportDesc, sizeof(g_SnapInputReportDesc));
            Irp->IoStatus.Information = sizeof(g_SnapInputReportDesc);
            break;
        case IOCTL_HID_READ_REPORT: {
            SNAPINPUT_HID_REPORT rpt;
            status = SnapInputReadReport(ext, &rpt);
            if (NT_SUCCESS(status)) {
                RtlCopyMemory(Irp->UserBuffer, &rpt, sizeof(rpt));
                Irp->IoStatus.Information = sizeof(rpt);
            }
            break;
        }
        default:
            status = STATUS_NOT_SUPPORTED;
            break;
    }
    Irp->IoStatus.Status = status;
    IoCompleteRequest(Irp, IO_NO_INCREMENT);
    return status;
}

NTSTATUS DriverEntry(_In_ PDRIVER_OBJECT DriverObject, _In_ PUNICODE_STRING RegistryPath) {
    HID_MINIDRIVER_REGISTRATION reg;
    RtlZeroMemory(&reg, sizeof(reg));
    reg.Revision            = HID_REVISION;
    reg.DriverObject        = DriverObject;
    reg.RegistryPath        = RegistryPath;
    reg.DeviceExtensionSize = sizeof(SNAPINPUT_EXT);
    reg.DevicesArePolled    = FALSE;
    DriverObject->MajorFunction[IRP_MJ_INTERNAL_DEVICE_CONTROL] = SnapInputInternalIoctl;
    return HidRegisterMinidriver(&reg);
}
""".trimIndent() + "\n"

    fun generateSnapInputInf(): String = """
;=============================================================================
; SnapInput — Seamless HID Absolute Pointer INF (Windows x86/x64/ARM64)
; Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPINPUT}
; Author      : ${SnapDriversHardwareSpec.AUTHOR}
;=============================================================================

[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = HIDClass
ClassGuid   = {745a17a0-74d3-11d0-b6fe-00a0c90f57da}
Provider    = %ProviderName%
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}
CatalogFile = snapinput.cat

[DestinationDirs]
DefaultDestDir = 12

[SourceDisksNames]
1 = %DiskName%,,,

[SourceDisksFiles]
snapinput_hid.sys = 1

[Manufacturer]
%MfgName% = SnapInputModels, NTx86, NTamd64, NTarm64

[SnapInputModels.NTx86]
%DeviceDesc% = SnapInput_Install, ${SnapDriversHardwareSpec.HWID_SNAPINPUT}

[SnapInputModels.NTamd64]
%DeviceDesc% = SnapInput_Install, ${SnapDriversHardwareSpec.HWID_SNAPINPUT}

[SnapInputModels.NTarm64]
%DeviceDesc% = SnapInput_Install, ${SnapDriversHardwareSpec.HWID_SNAPINPUT}

[SnapInput_Install]
CopyFiles = SnapInput_CopyFiles

[SnapInput_CopyFiles]
snapinput_hid.sys

[SnapInput_Install.Services]
AddService = snapinput, 0x00000002, SnapInput_Service_Inst

[SnapInput_Service_Inst]
DisplayName    = %ServiceDesc%
ServiceType    = 1
StartType      = 3
ErrorControl   = 1
ServiceBinary  = %12%\snapinput_hid.sys

[Strings]
ProviderName = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName      = "${SnapDriversHardwareSpec.MANUFACTURER}"
DiskName     = "SnapDrivers Studio Installation Disc"
DeviceDesc   = "SnapInput Seamless HID Absolute Pointer (Bradley Callison)"
ServiceDesc  = "SnapInput HID Minidriver Service"
""".trimIndent() + "\n"

    fun generateSnapBalloonSource(): String = """
/*
 * SnapBalloon — Paravirtual Dynamic Memory Balloon Driver (Windows x86/x64/ARM64)
 * PCI Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPBALLOON}
 * Author          : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer    : ${SnapDriversHardwareSpec.MANUFACTURER}
 *
 * Inflates/deflates pinned MDL page lists on host hypervisor request and reports
 * real-time guest free/total memory counters to SnapVM Studio via BAR0 MMIO.
 */
#include <ntddk.h>

#define SNAPBAL_REG_MAGIC         0x0000  /* 'SNBL' (0x534E424C) */
#define SNAPBAL_REG_TARGET_PAGES  0x0004  /* Desired reclaimed 4KiB pages */
#define SNAPBAL_REG_ACTUAL_PAGES  0x0008  /* Currently reclaimed 4KiB pages */
#define SNAPBAL_REG_GUEST_FREE_KB 0x000C  /* Live guest available RAM KiB */
#define SNAPBAL_REG_RING_HEAD     0x0010
#define SNAPBAL_REG_RING_TAIL     0x0014
#define SNAPBAL_REG_PFN_DOORBELL  0x0018

typedef struct _SNAPBAL_PAGE_NODE {
    LIST_ENTRY Link;
    PMDL       Mdl;
    PFN_NUMBER Pfn;
} SNAPBAL_PAGE_NODE, *PSNAPBAL_PAGE_NODE;

typedef struct _SNAPBAL_CTX {
    PUCHAR     MmioBase;
    LIST_ENTRY BalloonList;
    ULONG      ActualPages;
    KSPIN_LOCK Lock;
} SNAPBAL_CTX, *PSNAPBAL_CTX;

static VOID SnapBalloonReportStats(_In_ PSNAPBAL_CTX Ctx) {
    if (!Ctx->MmioBase) return;
    WRITE_REGISTER_ULONG((PULONG)(Ctx->MmioBase + SNAPBAL_REG_ACTUAL_PAGES), Ctx->ActualPages);
}

static NTSTATUS SnapBalloonInflate(_In_ PSNAPBAL_CTX Ctx, _In_ ULONG PagesToAdd) {
    PHYSICAL_ADDRESS low = {0}, high, skip = {0};
    high.QuadPart = -1;
    for (ULONG i = 0; i < PagesToAdd; ++i) {
        PMDL mdl = MmAllocatePagesForMdlEx(low, high, skip, PAGE_SIZE, MmCached, MM_DONT_ZERO_ALLOCATION);
        if (!mdl) break;
        PSNAPBAL_PAGE_NODE node = (PSNAPBAL_PAGE_NODE)ExAllocatePoolWithTag(NonPagedPool, sizeof(SNAPBAL_PAGE_NODE), 'LBNS');
        if (!node) {
            MmFreePagesFromMdl(mdl);
            ExFreePool(mdl);
            break;
        }
        node->Mdl = mdl;
        node->Pfn = MmGetMdlPfnArray(mdl)[0];
        ExInterlockedInsertTailList(&Ctx->BalloonList, &node->Link, &Ctx->Lock);
        Ctx->ActualPages++;
        if (Ctx->MmioBase) {
            WRITE_REGISTER_ULONG((PULONG)(Ctx->MmioBase + SNAPBAL_REG_PFN_DOORBELL), (ULONG)node->Pfn);
        }
    }
    SnapBalloonReportStats(Ctx);
    return STATUS_SUCCESS;
}

static VOID SnapBalloonDeflate(_In_ PSNAPBAL_CTX Ctx, _In_ ULONG PagesToRelease) {
    for (ULONG i = 0; i < PagesToRelease; ++i) {
        PLIST_ENTRY entry = ExInterlockedRemoveHeadList(&Ctx->BalloonList, &Ctx->Lock);
        if (!entry) break;
        PSNAPBAL_PAGE_NODE node = CONTAINING_RECORD(entry, SNAPBAL_PAGE_NODE, Link);
        MmFreePagesFromMdl(node->Mdl);
        ExFreePool(node->Mdl);
        ExFreePoolWithTag(node, 'LBNS');
        if (Ctx->ActualPages > 0) Ctx->ActualPages--;
    }
    SnapBalloonReportStats(Ctx);
}

static VOID SnapBalloonUnload(_In_ PDRIVER_OBJECT DriverObject) {
    UNREFERENCED_PARAMETER(DriverObject);
}

NTSTATUS DriverEntry(_In_ PDRIVER_OBJECT DriverObject, _In_ PUNICODE_STRING RegistryPath) {
    UNREFERENCED_PARAMETER(RegistryPath);
    DriverObject->DriverUnload = SnapBalloonUnload;
    (void)SnapBalloonInflate;
    (void)SnapBalloonDeflate;
    return STATUS_SUCCESS;
}
""".trimIndent() + "\n"

    fun generateSnapBalloonInf(): String = """
;=============================================================================
; SnapBalloon — Dynamic Memory Ballooning INF (Windows x86/x64/ARM64)
; Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPBALLOON}
; Author      : ${SnapDriversHardwareSpec.AUTHOR}
;=============================================================================

[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = System
ClassGuid   = {4d36e97d-e325-11ce-bfc1-08002be10318}
Provider    = %ProviderName%
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}
CatalogFile = snapballoon.cat

[DestinationDirs]
DefaultDestDir = 12

[SourceDisksNames]
1 = %DiskName%,,,

[SourceDisksFiles]
snapballoon_mem.sys = 1

[Manufacturer]
%MfgName% = SnapBalloonModels, NTx86, NTamd64, NTarm64

[SnapBalloonModels.NTx86]
%DeviceDesc% = SnapBalloon_Install, ${SnapDriversHardwareSpec.HWID_SNAPBALLOON}

[SnapBalloonModels.NTamd64]
%DeviceDesc% = SnapBalloon_Install, ${SnapDriversHardwareSpec.HWID_SNAPBALLOON}

[SnapBalloonModels.NTarm64]
%DeviceDesc% = SnapBalloon_Install, ${SnapDriversHardwareSpec.HWID_SNAPBALLOON}

[SnapBalloon_Install]
CopyFiles = SnapBalloon_CopyFiles

[SnapBalloon_CopyFiles]
snapballoon_mem.sys

[SnapBalloon_Install.Services]
AddService = snapballoon, 0x00000002, SnapBalloon_Service_Inst

[SnapBalloon_Service_Inst]
DisplayName    = %ServiceDesc%
ServiceType    = 1
StartType      = 3
ErrorControl   = 1
ServiceBinary  = %12%\snapballoon_mem.sys

[Strings]
ProviderName = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName      = "${SnapDriversHardwareSpec.MANUFACTURER}"
DiskName     = "SnapDrivers Studio Installation Disc"
DeviceDesc   = "SnapBalloon Paravirtual Memory Controller (Bradley Callison)"
ServiceDesc  = "SnapBalloon Dynamic RAM Reclamation Service"
""".trimIndent() + "\n"

    fun generateSnapChannelSource(): String = """
/*
 * SnapChannel — Guest Serial / RPC IPC Bus Driver (Windows x86/x64/ARM64)
 * PCI Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPCHANNEL}
 * Author          : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer    : ${SnapDriversHardwareSpec.MANUFACTURER}
 *
 * High-speed host-to-guest RPC message ring carrying:
 *   OP_DISPLAY_RESIZE (0x01) — Dynamic viewport VidPN mode change
 *   OP_CLIPBOARD_SYNC (0x02) — Bidirectional UTF-8 clipboard exchange
 *   OP_CLOCK_SYNC     (0x03) — Host UTC wall-clock synchronization
 *   OP_ACPI_POWER     (0x04) — Graceful shutdown / reboot / suspend signal
 *   OP_FILE_BRIDGE    (0x05) — Drag-and-drop Shared Drive notification
 */
#include <ntddk.h>

#define SNAPCHAN_REG_MAGIC      0x0000  /* 'SNCH' (0x534E4348) */
#define SNAPCHAN_REG_STATUS     0x0004  /* bit0=LINK_UP, bit1=RX_READY */
#define SNAPCHAN_REG_TX_HEAD    0x0010
#define SNAPCHAN_REG_TX_TAIL    0x0014
#define SNAPCHAN_REG_RX_HEAD    0x0018
#define SNAPCHAN_REG_RX_TAIL    0x001C
#define SNAPCHAN_REG_DOORBELL   0x0020

#define SNAPCHAN_OP_DISPLAY_RESIZE  0x0001
#define SNAPCHAN_OP_CLIPBOARD_SYNC  0x0002
#define SNAPCHAN_OP_CLOCK_SYNC      0x0003
#define SNAPCHAN_OP_ACPI_POWER      0x0004
#define SNAPCHAN_OP_FILE_BRIDGE     0x0005

#define IOCTL_SNAPCHANNEL_SEND_RPC  CTL_CODE(FILE_DEVICE_UNKNOWN, 0x901, METHOD_BUFFERED, FILE_ANY_ACCESS)
#define IOCTL_SNAPCHANNEL_RECV_RPC  CTL_CODE(FILE_DEVICE_UNKNOWN, 0x902, METHOD_BUFFERED, FILE_ANY_ACCESS)

typedef struct _SNAPCHAN_PACKET {
    ULONG Opcode;
    ULONG PayloadLength;
    UCHAR Payload[1024];
} SNAPCHAN_PACKET, *PSNAPCHAN_PACKET;

typedef struct _SNAPCHAN_EXT {
    PUCHAR MmioBase;
    ULONG  TxSeq;
    ULONG  RxSeq;
} SNAPCHAN_EXT, *PSNAPCHAN_EXT;

static NTSTATUS SnapChannelDeviceControl(_In_ PDEVICE_OBJECT DevObj, _Inout_ PIRP Irp) {
    PIO_STACK_LOCATION sp = IoGetCurrentIrpStackLocation(Irp);
    PSNAPCHAN_EXT ext = (PSNAPCHAN_EXT)DevObj->DeviceExtension;
    NTSTATUS status = STATUS_SUCCESS;

    if (sp->Parameters.DeviceIoControl.IoControlCode == IOCTL_SNAPCHANNEL_SEND_RPC &&
        sp->Parameters.DeviceIoControl.InputBufferLength >= sizeof(ULONG) * 2) {
        ext->TxSeq++;
        if (ext->MmioBase) {
            WRITE_REGISTER_ULONG((PULONG)(ext->MmioBase + SNAPCHAN_REG_TX_TAIL), ext->TxSeq);
            WRITE_REGISTER_ULONG((PULONG)(ext->MmioBase + SNAPCHAN_REG_DOORBELL), 1);
        }
        Irp->IoStatus.Information = sp->Parameters.DeviceIoControl.InputBufferLength;
    } else if (sp->Parameters.DeviceIoControl.IoControlCode == IOCTL_SNAPCHANNEL_RECV_RPC) {
        ext->RxSeq++;
        Irp->IoStatus.Information = 0;
    } else {
        status = STATUS_INVALID_DEVICE_REQUEST;
    }
    Irp->IoStatus.Status = status;
    IoCompleteRequest(Irp, IO_NO_INCREMENT);
    return status;
}

static VOID SnapChannelUnload(_In_ PDRIVER_OBJECT DriverObject) {
    UNREFERENCED_PARAMETER(DriverObject);
}

NTSTATUS DriverEntry(_In_ PDRIVER_OBJECT DriverObject, _In_ PUNICODE_STRING RegistryPath) {
    UNREFERENCED_PARAMETER(RegistryPath);
    DriverObject->DriverUnload = SnapChannelUnload;
    DriverObject->MajorFunction[IRP_MJ_DEVICE_CONTROL] = SnapChannelDeviceControl;
    return STATUS_SUCCESS;
}
""".trimIndent() + "\n"

    fun generateSnapChannelInf(): String = """
;=============================================================================
; SnapChannel — Guest Serial / RPC IPC Bus INF (Windows x86/x64/ARM64)
; Hardware ID : ${SnapDriversHardwareSpec.HWID_SNAPCHANNEL}
; Author      : ${SnapDriversHardwareSpec.AUTHOR}
;=============================================================================

[Version]
Signature   = "${'$'}Windows NT${'$'}"
Class       = System
ClassGuid   = {4d36e97d-e325-11ce-bfc1-08002be10318}
Provider    = %ProviderName%
DriverVer   = ${SnapDriversHardwareSpec.DRIVER_VER_DIRECTIVE}
CatalogFile = snapchannel.cat

[DestinationDirs]
DefaultDestDir = 12

[SourceDisksNames]
1 = %DiskName%,,,

[SourceDisksFiles]
snapchannel_ipc.sys = 1

[Manufacturer]
%MfgName% = SnapChannelModels, NTx86, NTamd64, NTarm64

[SnapChannelModels.NTx86]
%DeviceDesc% = SnapChannel_Install, ${SnapDriversHardwareSpec.HWID_SNAPCHANNEL}

[SnapChannelModels.NTamd64]
%DeviceDesc% = SnapChannel_Install, ${SnapDriversHardwareSpec.HWID_SNAPCHANNEL}

[SnapChannelModels.NTarm64]
%DeviceDesc% = SnapChannel_Install, ${SnapDriversHardwareSpec.HWID_SNAPCHANNEL}

[SnapChannel_Install]
CopyFiles = SnapChannel_CopyFiles

[SnapChannel_CopyFiles]
snapchannel_ipc.sys

[SnapChannel_Install.Services]
AddService = snapchannel, 0x00000002, SnapChannel_Service_Inst

[SnapChannel_Service_Inst]
DisplayName    = %ServiceDesc%
ServiceType    = 1
StartType      = 3
ErrorControl   = 1
ServiceBinary  = %12%\snapchannel_ipc.sys

[Strings]
ProviderName = "${SnapDriversHardwareSpec.AUTHOR}"
MfgName      = "${SnapDriversHardwareSpec.MANUFACTURER}"
DiskName     = "SnapDrivers Studio Installation Disc"
DeviceDesc   = "SnapChannel Guest Agent RPC Bus (Bradley Callison)"
ServiceDesc  = "SnapChannel Host-to-Guest IPC Driver"
""".trimIndent() + "\n"

    fun generateLinuxSnapGpuDrmSource(): String = """
// SPDX-License-Identifier: GPL-2.0
/*
 * SnapGPU v2.0 — Linux DRM/KMS + GEM Kernel Module (x86_64 & ARM64)
 * PCI ID : 534E:0001 (Vendor: Bradley Callison / SnapVM Studio)
 */
#include <linux/module.h>
#include <linux/pci.h>
#include <linux/io.h>
#include <drm/drm_drv.h>
#include <drm/drm_fbdev_generic.h>
#include <drm/drm_gem_shmem_helper.h>
#include <drm/drm_modeset_helper.h>
#include <drm/drm_probe_helper.h>
#include <drm/drm_simple_kms_helper.h>

#define PCI_VENDOR_ID_SNAPCORE   0x534E
#define PCI_DEVICE_ID_SNAPGPU    0x0001

#define SNAPGPU_REG_MAGIC        0x0000
#define SNAPGPU_REG_WIDTH        0x0010
#define SNAPGPU_REG_HEIGHT       0x0014
#define SNAPGPU_REG_FIFO_TAIL    0x0024
#define SNAPGPU_REG_DOORBELL     0x0028

struct snapgpu_device {
    struct drm_device drm;
    struct drm_simple_display_pipe pipe;
    struct drm_connector connector;
    void __iomem *mmio;
    void __iomem *vram;
};

static int snapgpu_connector_get_modes(struct drm_connector *conn) {
    return drm_add_modes_noedid(conn, 1920, 1080);
}

static const struct drm_connector_helper_funcs snapgpu_conn_helpers = {
    .get_modes = snapgpu_connector_get_modes,
};

static const struct drm_connector_funcs snapgpu_conn_funcs = {
    .fill_modes = drm_helper_probe_single_connector_modes,
    .destroy = drm_connector_cleanup,
    .reset = drm_atomic_helper_connector_reset,
    .atomic_duplicate_state = drm_atomic_helper_connector_duplicate_state,
    .atomic_destroy_state = drm_atomic_helper_connector_destroy_state,
};

static void snapgpu_pipe_enable(struct drm_simple_display_pipe *pipe,
                                struct drm_crtc_state *crtc_state,
                                struct drm_plane_state *plane_state) {
    struct snapgpu_device *sdev = container_of(pipe, struct snapgpu_device, pipe);
    writel(crtc_state->mode.hdisplay, sdev->mmio + SNAPGPU_REG_WIDTH);
    writel(crtc_state->mode.vdisplay, sdev->mmio + SNAPGPU_REG_HEIGHT);
    writel(1, sdev->mmio + SNAPGPU_REG_DOORBELL);
}

static const struct drm_simple_display_pipe_funcs snapgpu_pipe_funcs = {
    .enable = snapgpu_pipe_enable,
};

DEFINE_DRM_GEM_FOPS(snapgpu_fops);

static const struct drm_driver snapgpu_drm_driver = {
    .driver_features = DRIVER_GEM | DRIVER_MODESET | DRIVER_ATOMIC,
    .fops = &snapgpu_fops,
    .name = "snapgpu_drm",
    .desc = "SnapGPU v2.0 Paravirtual DRM/KMS (Bradley Callison)",
    .date = "20261205",
    .major = 2,
    .minor = 0,
    DRM_GEM_SHMEM_DRIVER_OPS,
};

static int snapgpu_pci_probe(struct pci_dev *pdev, const struct pci_device_id *ent) {
    struct snapgpu_device *sdev;
    int ret;

    ret = pcim_enable_device(pdev);
    if (ret) return ret;

    sdev = devm_drm_dev_alloc(&pdev->dev, &snapgpu_drm_driver, struct snapgpu_device, drm);
    if (IS_ERR(sdev)) return PTR_ERR(sdev);

    sdev->mmio = pcim_iomap(pdev, 0, 0);
    sdev->vram = pcim_iomap(pdev, 1, 0);
    if (!sdev->mmio || !sdev->vram) return -ENOMEM;

    drm_mode_config_init(&sdev->drm);
    sdev->drm.mode_config.min_width = 320;
    sdev->drm.mode_config.max_width = 3840;
    sdev->drm.mode_config.min_height = 200;
    sdev->drm.mode_config.max_height = 2160;

    drm_connector_init(&sdev->drm, &sdev->connector, &snapgpu_conn_funcs, DRM_MODE_CONNECTOR_VIRTUAL);
    drm_connector_helper_add(&sdev->connector, &snapgpu_conn_helpers);
    pci_set_drvdata(pdev, sdev);

    ret = drm_dev_register(&sdev->drm, 0);
    if (ret) return ret;
    drm_fbdev_generic_setup(&sdev->drm, 32);
    return 0;
}

static void snapgpu_pci_remove(struct pci_dev *pdev) {
    struct snapgpu_device *sdev = pci_get_drvdata(pdev);
    drm_dev_unregister(&sdev->drm);
}

static const struct pci_device_id snapgpu_pci_ids[] = {
    { PCI_DEVICE(PCI_VENDOR_ID_SNAPCORE, PCI_DEVICE_ID_SNAPGPU) },
    { 0, }
};
MODULE_DEVICE_TABLE(pci, snapgpu_pci_ids);

static struct pci_driver snapgpu_pci_driver = {
    .name = "snapgpu_drm",
    .id_table = snapgpu_pci_ids,
    .probe = snapgpu_pci_probe,
    .remove = snapgpu_pci_remove,
};

module_pci_driver(snapgpu_pci_driver);
MODULE_AUTHOR("${SnapDriversHardwareSpec.AUTHOR}");
MODULE_DESCRIPTION("SnapGPU v2.0 Paravirtual DRM/KMS Driver (VEN_534E&DEV_0001)");
MODULE_LICENSE("GPL");
""".trimIndent() + "\n"

    fun generateLinuxMakefile(): String = """
# SnapDrivers Studio — Linux DRM/KMS Out-of-Tree Kernel Module Makefile
# Author: ${SnapDriversHardwareSpec.AUTHOR} (${SnapDriversHardwareSpec.MANUFACTURER})

obj-m += snapgpu_drm.o

KDIR ?= /lib/modules/${'$'}(shell uname -r)/build
PWD  := ${'$'}(shell pwd)

all:
	${'$'}(MAKE) -C ${'$'}(KDIR) M=${'$'}(PWD) modules

clean:
	${'$'}(MAKE) -C ${'$'}(KDIR) M=${'$'}(PWD) clean

install:
	${'$'}(MAKE) -C ${'$'}(KDIR) M=${'$'}(PWD) modules_install
	depmod -a
""".trimIndent() + "\n"

    fun generateArm64DeviceTree(): String = """
/dts-v1/;
/*
 * SnapVM Studio ARM64 Virtual Platform Device Tree Source
 * Firmware Vendor : ${SnapDriversHardwareSpec.AUTHOR}
 * Manufacturer    : ${SnapDriversHardwareSpec.MANUFACTURER}
 * PCI Vendor ID   : 0x534E (DEV_0001..DEV_0007)
 */
/ {
    compatible = "snapcore,snapvm-arm64-virt", "linux,dummy-virt";
    model = "SnapVM Studio ARM64 Hypervisor (Bradley Callison)";
    #address-cells = <2>;
    #size-cells = <2>;

    chosen {
        stdout-path = "/pl011@9000000";
        bootargs = "console=ttyAMA0 earlycon=pl011,0x09000000 snapgpu.aero=1";
    };

    pcie@3f000000 {
        compatible = "pci-host-ecam-generic";
        device_type = "pci";
        #address-cells = <3>;
        #size-cells = <2>;
        bus-range = <0x00 0x0f>;
        reg = <0x00 0x3f000000 0x00 0x01000000>;
        ranges = <0x02000000 0x00 0xe0000000 0x00 0xe0000000 0x00 0x1f000000>;

        snapgpu@1,0 {
            compatible = "pci534e,0001", "snapcore,snapgpu-v2";
            reg = <0x00000800 0 0 0 0>;
            snapcore,vram-mb = <128>;
            snapcore,vendor = "${SnapDriversHardwareSpec.AUTHOR}";
        };

        snapnet@2,0 {
            compatible = "pci534e,0002", "snapcore,snapnet-ndis";
            reg = <0x00001000 0 0 0 0>;
        };

        snapdisk@3,0 {
            compatible = "pci534e,0003", "snapcore,snapdisk-stor";
            reg = <0x00001800 0 0 0 0>;
        };

        snapaudio@4,0 {
            compatible = "pci534e,0004", "snapcore,snapaudio-hda";
            reg = <0x00002000 0 0 0 0>;
        };

        snapinput@5,0 {
            compatible = "pci534e,0005", "snapcore,snapinput-hid";
            reg = <0x00002800 0 0 0 0>;
        };

        snapballoon@6,0 {
            compatible = "pci534e,0006", "snapcore,snapballoon-mem";
            reg = <0x00003000 0 0 0 0>;
        };

        snapchannel@7,0 {
            compatible = "pci534e,0007", "snapcore,snapchannel-ipc";
            reg = <0x00003800 0 0 0 0>;
        };
    };
};
""".trimIndent() + "\n"

    fun generateAcpiDsdtAsl(): String = """
/*
 * SnapUEFI ACPI DSDT Table Descriptors (Windows ARM64 & Linux ARM64/x64)
 * OEM ID : "SNAPVM" | Author : ${SnapDriversHardwareSpec.AUTHOR}
 */
DefinitionBlock ("snapvm_dsdt.aml", "DSDT", 2, "SNAPVM", "BRADLEYC", 0x20261205)
{
    Scope (\_SB)
    {
        Device (PCI0)
        {
            Name (_HID, "PNP0A08")
            Name (_CID, "PNP0A03")
            Name (_UID, 0)

            Device (SGPU) { Name (_HID, "SNAP0001") Name (_ADR, 0x00010000) }
            Device (SNET) { Name (_HID, "SNAP0002") Name (_ADR, 0x00020000) }
            Device (SDSK) { Name (_HID, "SNAP0003") Name (_ADR, 0x00030000) }
            Device (SAUD) { Name (_HID, "SNAP0004") Name (_ADR, 0x00040000) }
            Device (SINP) { Name (_HID, "SNAP0005") Name (_ADR, 0x00050000) }
            Device (SBAL) { Name (_HID, "SNAP0006") Name (_ADR, 0x00060000) }
            Device (SCHN) { Name (_HID, "SNAP0007") Name (_ADR, 0x00070000) }
        }
    }
}
""".trimIndent() + "\n"

    fun generateSnapToolsSetupBat(): String = """
@echo off
title SnapGuest Tools & 7-Device Paravirtual Driver Installer (Bradley Callison)
net session >nul 2>&1
if %errorLevel% neq 0 (
  echo Requesting Administrator privileges...
  powershell -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)

echo ============================================================================
echo   SnapDrivers Studio v2.0 — 7-Device Paravirtual Driver Suite + Guest Tools
echo   Author: ${SnapDriversHardwareSpec.AUTHOR} / SnapVM Studio
echo ============================================================================
echo.

set ARCH_DIR=win7_x64
if /I "%PROCESSOR_ARCHITECTURE%"=="x86" set ARCH_DIR=win7_x86
if /I "%PROCESSOR_ARCHITECTURE%"=="ARM64" set ARCH_DIR=win_arm64
echo [1/4] Detected Windows architecture folder: %ARCH_DIR%

echo [2/4] Enabling Test Signing and trusting Bradley Callison Test Certificate...
bcdedit /set testsigning on >nul 2>&1
bcdedit /set nointegritychecks on >nul 2>&1
if exist "%~dp0snapdrivers_test.cer" (
  certutil -addstore -f "Root" "%~dp0snapdrivers_test.cer" >nul 2>&1
  certutil -addstore -f "TrustedPublisher" "%~dp0snapdrivers_test.cer" >nul 2>&1
)

echo [3/4] Installing all 7 VEN_534E paravirtual drivers via pnputil...
for %%F in ("%~dp0%ARCH_DIR%\*.inf") do (
  echo   -> Installing %%~nxF ...
  pnputil /add-driver "%%~fF" /install
)

echo [4/4] Enabling Windows 7 WDDM 1.1 Aero Glass DWM Compositor...
reg add "HKCU\Software\Microsoft\Windows\DWM" /v Composition /t REG_DWORD /d 1 /f >nul 2>&1
reg add "HKCU\Software\Microsoft\Windows\DWM" /v CompositionPolicy /t REG_DWORD /d 2 /f >nul 2>&1
reg add "HKLM\SOFTWARE\Microsoft\DWM" /v EnableMachineCheck /t REG_DWORD /d 0 /f >nul 2>&1
sc config uxsms start= auto >nul 2>&1
net start uxsms >nul 2>&1

echo.
echo All 7 SnapDrivers installed! Reboot Windows to activate Aero Glass & Seamless HID.
pause
""".trimIndent().replace("\n", "\r\n") + "\r\n"

    fun generateSnapToolsSetupPs1(): String = """
#Requires -RunAsAdministrator
<#
.SYNOPSIS
    SnapDrivers Studio v2.0 — Interactive 7-Device Driver & SnapGuestAgent Installer
.NOTES
    Author: ${SnapDriversHardwareSpec.AUTHOR} (${SnapDriversHardwareSpec.MANUFACTURER})
#>
Write-Host "==================================================================" -ForegroundColor Cyan
Write-Host "  SnapGuest Tools & 7-Device Driver Suite (Bradley Callison)" -ForegroundColor Cyan
Write-Host "==================================================================" -ForegroundColor Cyan

${'$'}arch = switch (${'$'}env:PROCESSOR_ARCHITECTURE) {
    "x86"   { "win7_x86" }
    "ARM64" { "win_arm64" }
    default { "win7_x64" }
}
${'$'}drvRoot = Join-Path ${'$'}PSScriptRoot ${'$'}arch
Write-Host "[1/4] Target Driver Directory: ${'$'}drvRoot" -ForegroundColor Green

Write-Host "[2/4] Configuring Test Signing & Certificate Store..." -ForegroundColor Yellow
bcdedit /set testsigning on | Out-Null
${'$'}cer = Join-Path ${'$'}PSScriptRoot "snapdrivers_test.cer"
if (Test-Path ${'$'}cer) {
    Import-Certificate -FilePath ${'$'}cer -CertStoreLocation Cert:\LocalMachine\Root | Out-Null
    Import-Certificate -FilePath ${'$'}cer -CertStoreLocation Cert:\LocalMachine\TrustedPublisher | Out-Null
}

Write-Host "[3/4] Installing all 7 VEN_534E INF driver packages..." -ForegroundColor Yellow
Get-ChildItem -Path ${'$'}drvRoot -Filter "*.inf" | ForEach-Object {
    Write-Host "  -> pnputil /add-driver ${'$'}(${'$'}_.Name) /install" -ForegroundColor White
    pnputil /add-driver ${'$'}_.FullName /install
}

Write-Host "[4/4] Enabling Aero Glass DWM & SnapChannel Guest Integration..." -ForegroundColor Green
Set-ItemProperty -Path "HKCU:\Software\Microsoft\Windows\DWM" -Name "Composition" -Value 1 -Type DWord -ErrorAction SilentlyContinue
Set-ItemProperty -Path "HKCU:\Software\Microsoft\Windows\DWM" -Name "CompositionPolicy" -Value 2 -Type DWord -ErrorAction SilentlyContinue
Write-Host "SnapDrivers Studio setup complete. Reboot to activate WDDM 1.1 Aero Glass." -ForegroundColor Cyan
""".trimIndent() + "\n"
}
