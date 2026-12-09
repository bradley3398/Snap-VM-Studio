package com.ruralerides.snapvm.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.EngineAvailabilityReport
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.OnDemandEngineModuleStatus
import com.ruralerides.snapvm.engine.OnDemandModuleInstallState
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.ui.components.RequiredLibrariesHub

data class UpstreamOpenSourceProject(
    val name: String,
    val spdxLicense: String,
    val repositoryUrl: String,
    val roleInSnapVm: String,
    val copyrightNotice: String
)

private val UPSTREAM_OPEN_SOURCE_PROJECTS = listOf(
    UpstreamOpenSourceProject(
        name = "QEMU (qemu-system-aarch64 / x86_64 / i386 / qemu-img)",
        spdxLicense = "GPL-2.0-only",
        repositoryUrl = "https://gitlab.com/qemu-project/qemu",
        roleInSnapVm = "Primary full-system hardware virtualizer and TCG JIT translator with QMP, SDL2, SPICE, VNC, VirtIO-GPU-GL, and VirtIO-9P.",
        copyrightNotice = "Copyright (c) 2003-2026 Fabrice Bellard and the QEMU Project contributors."
    ),
    UpstreamOpenSourceProject(
        name = "Termux Packages (ARM64 Android QEMU & Shared Libraries)",
        spdxLicense = "GPL-2.0-only / Apache-2.0",
        repositoryUrl = "https://github.com/termux/termux-packages",
        roleInSnapVm = "Pre-built open-source ARM64 Android ELF binaries and runtime shared libraries (glib, pixman, libslirp, zstd) packaged into jniLibs/arm64-v8a/ by GitHub Actions.",
        copyrightNotice = "Copyright (c) Termux Contributors."
    ),
    UpstreamOpenSourceProject(
        name = "Android Virtualization Framework (AVF / AOSP crosvm / pKVM)",
        spdxLicense = "Apache-2.0 / BSD-3-Clause",
        repositoryUrl = "https://android.googlesource.com/platform/packages/modules/Virtualization",
        roleInSnapVm = "Hardware-accelerated ARM64 hypervisor integration via android.system.virtualmachine and /apex/com.android.virt/bin/crosvm on Android 14/15/16+.",
        copyrightNotice = "Copyright (c) The Android Open Source Project & The Chromium OS Authors."
    ),
    UpstreamOpenSourceProject(
        name = "Box64 & FEX-Emu + Mesa Turnip/Zink Adreno Pipeline",
        spdxLicense = "MIT",
        repositoryUrl = "https://github.com/ptitSeb/box64",
        roleInSnapVm = "High-speed user-space x86_64-to-ARM64 dynamic binary translation paired with Qualcomm Snapdragon Adreno Turnip Vulkan & Zink OpenGL-over-Vulkan.",
        copyrightNotice = "Copyright (c) ptitSeb (Box64), FEX-Emu Contributors, and Mesa 3D Contributors."
    ),
    UpstreamOpenSourceProject(
        name = "EDK2 UEFI Firmware (QEMU_EFI.fd & OVMF.fd) & Fedora VirtIO-Win",
        spdxLicense = "BSD-2-Clause-Patent / Apache-2.0",
        repositoryUrl = "https://github.com/tianocore/edk2",
        roleInSnapVm = "Non-executable ARM64 and x86_64 UEFI boot firmware and signed Fedora VirtIO Windows guest driver ISO bundled offline and downloadable into filesDir/assets/.",
        copyrightNotice = "Copyright (c) TianoCore EDK2 Contributors & Red Hat / Fedora Project."
    ),
    UpstreamOpenSourceProject(
        name = "Vectras VM Android (Reference Architecture)",
        spdxLicense = "GPL-2.0-only",
        repositoryUrl = "https://github.com/AnBui2004/Vectras-VM-Android",
        roleInSnapVm = "Virtual hardware device topology inspiration (VGA/3D cards, Sound cards, NIC models, USB controllers, HID modes, Storage I/O controllers, and QEMU ROM/BIOS loading).",
        copyrightNotice = "Copyright (c) AnBui2004 and Vectras VM Contributors."
    ),
    UpstreamOpenSourceProject(
        name = "Project Renegade (edk2-sdm845 & WOA-Drivers)",
        spdxLicense = "BSD-2-Clause-Patent / MIT",
        repositoryUrl = "https://github.com/edk2-porting/edk2-sdm845",
        roleInSnapVm = "Windows-on-ARM Snapdragon ACPI/UEFI EDK2 + SimpleFB boot methodology inspiring SnapVM's Snapdragon X2/X Elite, 8cx, and Renegade SDM845/865 WoA VM profiles.",
        copyrightNotice = "Copyright (c) Project Renegade & edk2-porting Contributors."
    ),
    UpstreamOpenSourceProject(
        name = "VirGLRenderer & GL4ES (Android 3D Acceleration Server)",
        spdxLicense = "MIT",
        repositoryUrl = "https://gitlab.freedesktop.org/virgl/virglrenderer",
        roleInSnapVm = "Bundled libvirglrenderer.so, libvirgl_test_server.so, and libvirgl_render_server.so for hardware-accelerated OpenGL ES / VirGL 3D rendering on Android.",
        copyrightNotice = "Copyright (c) VirGLRenderer & GL4ES Contributors."
    ),
    UpstreamOpenSourceProject(
        name = "QubeVM (QEMU 11.1.3 Android Virtualizer Reference & ROMs)",
        spdxLicense = "GPL-3.0-only",
        repositoryUrl = "https://github.com/rhn-1k/QubeVM",
        roleInSnapVm = "X11 KeySym / Unicode keyboard lookup tables, sub-pixel PointerAcceleration, QEMU 11.1.3 hardware profiles, pflash NVRAM & QUBE_ARM_EFI / QUBE_x86_EFI firmware assets.",
        copyrightNotice = "Copyright (C) Max Kastanas 2012, Copyright (C) Rhn 2026."
    ),
    UpstreamOpenSourceProject(
        name = "Android 15/16/17 Ferrochrome Linux Terminal (TerminalApp & gfxstream)",
        spdxLicense = "Apache-2.0",
        repositoryUrl = "https://android.googlesource.com/platform/packages/modules/Virtualization/+/refs/heads/main/android/TerminalApp",
        roleInSnapVm = "Optional experimental Android 15/16/17 Linux Terminal (`vm` + `microdroid.img` + Rutabaga GFXStream Vulkan) config generator and reflection capability probe with automatic QEMU 11.1.4 TCG fallback.",
        copyrightNotice = "Copyright (c) The Android Open Source Project."
    ),
    UpstreamOpenSourceProject(
        name = "Qualcomm Gunyah Type-1 Hypervisor (/dev/gunyah)",
        spdxLicense = "BSD-3-Clause",
        repositoryUrl = "https://github.com/quic/gunyah-hypervisor",
        roleInSnapVm = "Optional experimental Snapdragon 8 Gen 2 / Gen 3 / 8 Elite EL2 Type-1 hypervisor probe and `crosvm --hypervisor gunyah` manifest generator with safe `-accel help` verification.",
        copyrightNotice = "Copyright (c) Qualcomm Innovation Center, Inc. All rights reserved."
    ),
    UpstreamOpenSourceProject(
        name = "Cloud Hypervisor (Rust VMM) & AWS Firecracker MicroVM",
        spdxLicense = "Apache-2.0 / BSD-3-Clause",
        repositoryUrl = "https://github.com/cloud-hypervisor/cloud-hypervisor",
        roleInSnapVm = "Non-QEMU Rust VMM launch adapters (`libcloud-hypervisor.so`, `libfirecracker.so`) and JSON VM payload generators.",
        copyrightNotice = "Copyright (c) Cloud Hypervisor Authors & Amazon.com, Inc. or its affiliates."
    ),
    UpstreamOpenSourceProject(
        name = "Bochs, 86Box, DOSBox-X & TinyEMU (Fabrice Bellard)",
        spdxLicense = "LGPL-2.1 / GPL-2.0 / MIT",
        repositoryUrl = "https://github.com/86Box/86Box",
        roleInSnapVm = "Cycle-accurate x86/Pentium II/3dfx Voodoo (`libbochs.so`, `lib86box.so`, `libdosbox-x.so`) and RISC-V 64 (`libtemu.so`) non-QEMU open-source emulator adapters.",
        copyrightNotice = "Copyright (c) Bochs Contributors, 86Box Project, Jonathan Campbell, and Fabrice Bellard."
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupAndAssetsScreen(
    preFlightStatus: QemuPreFlightStatus,
    onDemandModules: List<OnDemandEngineModuleStatus>,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onRefreshCheck: () -> Unit,
    onRequestOnDemandModule: (String) -> Unit,
    onUpdateAssetUrlOrHash: (VmAssetId, String, String) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onPauseAssetDownload: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onCreateVmFromAsset: (VmAssetId, Boolean) -> Unit = { _, _ -> },
    onCreateBuiltInMicrodroidVm: ((Boolean) -> Unit)? = null,
    onCreateVmClick: () -> Unit = {},
    initialSection: Int = 0,
    showCreateVmButton: Boolean = true
) {
    val context = LocalContext.current
    var activeSection by rememberSaveable(initialSection) { mutableIntStateOf(initialSection) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("setup_assets_licenses_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Verified,
                                contentDescription = "Open Source Setup",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Setup, Assets, Licenses & About App",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Created by Lord Bradley Callison • Native Multi-Engine Hypervisor",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        IconButton(
                            onClick = onRefreshCheck,
                            modifier = Modifier.testTag("refresh_setup_status_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Re-scan nativeLibraryDir and assets"
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = activeSection == 0,
                            onClick = { activeSection = 0 },
                            label = { Text("1. Download VMs") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier.testTag("section_vm_store_chip")
                        )
                        FilterChip(
                            selected = activeSection == 1,
                            onClick = { activeSection = 1 },
                            label = { Text("2. Libraries & Drivers") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.DeveloperBoard,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier.testTag("section_assets_chip")
                        )
                        FilterChip(
                            selected = activeSection == 2,
                            onClick = { activeSection = 2 },
                            label = { Text("3. Native Engines") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Extension,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier.testTag("section_engines_chip")
                        )
                        FilterChip(
                            selected = activeSection == 3,
                            onClick = { activeSection = 3 },
                            label = { Text("4. Licenses & About") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Gavel,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier.testTag("section_licenses_chip")
                        )
                    }

                    if (showCreateVmButton) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = onCreateVmClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("setup_create_vm_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddCircleOutline,
                                contentDescription = "Create Virtual Machine",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Create Virtual Machine",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        if (activeSection == 0) {
            item {
                PreBuiltVmCatalogContent(
                    managedAssets = managedAssets,
                    onUpdateUrlOrHash = onUpdateAssetUrlOrHash,
                    onDownloadAsset = onDownloadAsset,
                    onCancelAssetDownload = onCancelAssetDownload,
                    onDeleteAsset = onDeleteAsset,
                    onCreateVmFromAsset = { id, launch -> onCreateVmFromAsset(id, launch) },
                    onCreateBuiltInMicrodroidVm = onCreateBuiltInMicrodroidVm
                )
            }
        } else if (activeSection == 1) {
            item(key = "setup_required_libraries_hub") {
                RequiredLibrariesHub(
                    preFlightStatus = preFlightStatus,
                    managedAssets = managedAssets,
                    onDownloadAsset = onDownloadAsset,
                    onRequestOnDemandModule = onRequestOnDemandModule,
                    onRefreshParent = onRefreshCheck
                )
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Android W^X Compliance & Auto-Linked VM Assets",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Bundled Offline QEMU 11.1.4 ROM / BIOS / UEFI Pack: ${preFlightStatus.bundledRomCount} files extracted to ${preFlightStatus.qemuShareDir.ifBlank { "filesDir/qemu-share" }} (efi-virtio.rom, efi-e1000e.rom, bios-256k.bin, qboot.rom, edk2-aarch64-code.fd, edk2-x86_64-code.fd, vgabios-*.bin, keymaps). VirGL 3D Server: ${if (preFlightStatus.virglServerExists) "READY (libvirgl_test_server.so + GL4ES)" else "NOT BUNDLED"}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Android SELinux blocks executing downloaded binaries from filesDir. Executable engines (.so) are extracted exclusively into nativeLibraryDir with useLegacyPackaging = true, while non-executable UEFI firmware (QEMU_EFI.fd, OVMF.fd), SeaBIOS, and Fedora VirtIO Driver ISO (virtio-win.iso) are seeded offline or downloaded into filesDir/assets/ with SHA-256 verification.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.DeveloperBoard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Best Open-Source ARM64 BIOS & High-Speed VM Stack",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "• Fastest ARM64 BIOS/Firmware: TianoCore EDK2 Release (zero-debug RELEASEAARCH64_QEMU_EFI.fd + 64 MiB pflash NVRAM), Direct ARM64 Linux Kernel (-kernel/-initrd, skips UEFI POST completely), and Das U-Boot (qemu_arm64).\n• Fastest ARM64 Virtual Machines: Bundled QEMU 11.1.4 MTTCG (pauth-impdef=on, sve=off, sme=off, Big/Prime core pinning), plus Linux/Android KVM hypervisors (AVF / crosvm pKVM, Cloud Hypervisor, Firecracker) when kernel KVM is available.\n• Ready-to-Boot ARM64 OS Images below: Download Alpine Virt ARM64 (~55 MB) or Debian 12 ARM64 QCOW2 (~350 MB) and tap 'Create ARM64 VM' to launch immediately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(VmAssetId.firmwareAndDriverEntries, key = { it.name }) { assetId ->
                val state = managedAssets[assetId] ?: ManagedVmAssetState(
                    assetId = assetId,
                    localFilePath = "",
                    downloadUrl = assetId.defaultUrl,
                    expectedSha256 = assetId.expectedSha256
                )
                AssetDownloaderCard(
                    context = context,
                    state = state,
                    onUpdateUrlOrHash = { url, sha -> onUpdateAssetUrlOrHash(assetId, url, sha) },
                    onDownload = { onDownloadAsset(assetId) },
                    onPause = { onPauseAssetDownload(assetId) },
                    onCancel = { onCancelAssetDownload(assetId) },
                    onDelete = { onDeleteAsset(assetId) },
                    onCreateVmFromAsset = null
                )
            }
        } else if (activeSection == 2) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Google Play Feature Delivery (SplitInstallManager) & On-Demand Engine Modules",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Optional dynamic feature modules (:engine_arm64, :engine_x86_64) deliver native engines via Play Store SplitInstallManager into nativeLibraryDir without violating Android W^X policies.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        onDemandModules.forEach { mod ->
                            OnDemandModuleRow(
                                module = mod,
                                onRequestInstall = { onRequestOnDemandModule(mod.moduleName) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Modular Multi-Engine Virtualization Backends (VirtualizationEngine)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            items(preFlightStatus.engineReports, key = { it.engineId }) { report ->
                EngineAvailabilityCard(report = report)
            }

            item {
                NativeLibraryDirDiagnosticCard(preFlightStatus = preFlightStatus)
            }
        } else {
            item {
                AboutAuthorBannerCard()
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "GNU General Public License v2.0 (GPL-2.0-only)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "SnapVM Studio is 100% free and open-source software licensed under GPLv2, architected and maintained by Lord Bradley Callison. It bundles native ARM64 QEMU 11.1.4 (aarch64, x86_64, i386, qemu-img), QEMU-User translators, and the VirGL/GL4ES 3D server directly into app/src/main/jniLibs/arm64-v8a/.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            items(UPSTREAM_OPEN_SOURCE_PROJECTS, key = { it.name }) { project ->
                UpstreamLicenseCard(context = context, project = project)
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "SnapVM Studio Architecture & Turbo Engine Highlights",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "• Multi-Engine Native Execution: Bundled Termux ARM64 QEMU 11.1.4 (libqemu-system-aarch64.so, libqemu-system-x86_64.so, libqemu-system-i386.so), VirGL 3D server (libvirgl_test_server.so), QEMU-User x86->ARM64 translators, and Android Virtualization Framework (AVF / pKVM) probing.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "• Super-Fast Turbo Acceleration: Dedicated Asynchronous IOThread (-object iothread,id=iothread0), Multi-Queue VirtIO-Block/SCSI data-planes, configurable MTTCG JIT Translation Block Cache up to 2048 MB (tb-size=2048), RAM-buffered unsafe/writeback disk caching, VirtIO-RNG entropy acceleration, and ARM64 pmu=off trap elimination.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "• Snapdragon ARM PC & Project Renegade WoA Profiles: Select Qualcomm Snapdragon X2 Elite, X Elite (X1E-84-100 / X1E-80-100 / X1E-78-100), X Plus, 8cx Gen 3/2, Snapdragon 8 Elite, or Project Renegade SDM845/SM8250 profiles with authentic ACPI/SMBIOS identity, bundled EDK2 UEFI firmware, PCIe NVMe, Intel e1000e, and ARM64 pauth-impdef=on acceleration for Windows 11 on ARM.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "• Full Virtual Hardware Suite + Windows 7 Aero Glass 3D Acceleration: Selectable Graphics Cards (VirtIO-GPU, VirtIO-VGA-GL 3D, VMware SVGA-II 128MB WDDM Aero, QXL-VGA WDDM, Bochs, Cirrus, ATI, RamFB) with bundled VirGL/GL4ES 3D Acceleration server, Sound Cards (Intel HDA, VirtIO-Sound, AC97, ES1370, SB16, AdLib OPL2, CS4231A, USB-Audio), NICs (VirtIO-Net, e1000e, e1000, e1000-82545em, RTL8139, VMXNET3, PCnet, DEC Tulip, USB-Net, NE2000), Storage I/O (VirtIO-Blk, VirtIO-SCSI, NVMe, AHCI, MegaRAID SAS, Tekram DC-390 SCSI, SDHCI, IDE, USB), USB Controllers (xHCI, NEC-xHCI, EHCI, Intel/VIA UHCI, Apple OHCI), and HID Modes.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "• Built-In Disk Creation & qemu-img Utilities: Create, resize (+8GB), convert (QCOW2/RAW/VMDK/VHDX/VHD/VDI), and check integrity of .qcow2, .raw, .vmdk, .vhdx, .vhd (Microsoft Virtual PC/Hyper-V), and .vdi (VirtualBox) images directly in any SAF directory or internal storage.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "• Dynamic OS Visual Themes: Switch live between SnapVM Cyber (Blue/Green Default), Ubuntu Linux (Yaru Orange/Aubergine), Windows 11 ARM (Fluent Azure/Mica), macOS Darwin (Aqua/Graphite), and Kali/Matrix Terminal (Phosphor Neon).",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutAuthorBannerCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                RoundedCornerShape(16.dp)
            )
            .testTag("about_app_author_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = "Author",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "About SnapVM Studio",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Creator & Lead Architect: Lord Bradley Callison",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Text(
                text = "Application Package: ${com.ruralerides.snapvm.BuildConfig.APPLICATION_ID} • Version ${com.ruralerides.snapvm.BuildConfig.VERSION_NAME} (Build ${com.ruralerides.snapvm.BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Copyright © 2026 Lord Bradley Callison. Distributed under the GNU General Public License v2.0 (GPL-2.0-only). Engineered for high-speed ARM64 and x86_64 hardware virtualization on Qualcomm Snapdragon and Android platforms.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssetDownloaderCard(
    context: Context,
    state: ManagedVmAssetState,
    onUpdateUrlOrHash: (String, String) -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit = {},
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onCreateVmFromAsset: (() -> Unit)? = null,
    onCreateAndLaunchVm: (() -> Unit)? = null
) {
    var showAdvancedConfig by rememberSaveable { mutableStateOf(false) }
    var customUrlInput by rememberSaveable(state.downloadUrl) { mutableStateOf(state.downloadUrl) }
    var expectedShaInput by rememberSaveable(state.expectedSha256) { mutableStateOf(state.expectedSha256) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("asset_card_${state.assetId.name}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.assetId.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = state.assetId.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                AssetStatusBadge(phase = state.phase)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Target Path: ${state.localFilePath}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (state.phase == AssetDownloadPhase.DOWNLOADING || state.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                Spacer(modifier = Modifier.height(10.dp))
                if (state.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { state.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                val downloadedStr = Formatter.formatFileSize(context, state.downloadedBytes)
                val totalStr = if (state.totalBytes > 0L) {
                    Formatter.formatFileSize(context, state.totalBytes)
                } else {
                    "Streaming..."
                }
                val pct = if (state.totalBytes > 0L) "${(state.progressFraction * 100).toInt()}%" else ""
                Text(
                    text = if (state.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                        "Verifying SHA-256 digest ($downloadedStr)..."
                    } else {
                        "Downloading via OkHttp: $downloadedStr / $totalStr $pct"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (!state.computedSha256.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Verified SHA-256 Digest (${Formatter.formatFileSize(context, state.downloadedBytes)})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = state.computedSha256,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("SHA-256", state.computedSha256))
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy SHA-256",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (showAdvancedConfig) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = customUrlInput,
                    onValueChange = {
                        customUrlInput = it
                        onUpdateUrlOrHash(it, expectedShaInput)
                    },
                    label = { Text("Mirror URL (HTTPS)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = expectedShaInput,
                    onValueChange = {
                        expectedShaInput = it
                        onUpdateUrlOrHash(customUrlInput, it)
                    },
                    label = { Text("Optional Expected SHA-256 Checksum (64-hex)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showAdvancedConfig = !showAdvancedConfig }
                ) {
                    Text(
                        text = if (showAdvancedConfig) "Hide URL / SHA" else "Mirror URL / SHA",
                        maxLines = 1,
                        softWrap = false
                    )
                }

                if (state.phase == AssetDownloadPhase.DOWNLOADING) {
                    OutlinedButton(
                        onClick = onPause,
                        modifier = Modifier.testTag("pause_asset_${state.assetId.name}")
                    ) {
                        Text("Pause", maxLines = 1, softWrap = false)
                    }
                    FilledTonalButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("cancel_asset_${state.assetId.name}")
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Cancel", maxLines = 1, softWrap = false)
                    }
                } else {
                    if (state.isReadyForVm) {
                        if (onCreateVmFromAsset != null) {
                            OutlinedButton(
                                onClick = onCreateVmFromAsset,
                                modifier = Modifier.testTag("create_vm_from_asset_${state.assetId.name}")
                            ) {
                                Text("Add VM", maxLines = 1, softWrap = false)
                            }
                        }
                        if (onCreateAndLaunchVm != null) {
                            FilledTonalButton(
                                onClick = onCreateAndLaunchVm,
                                modifier = Modifier.testTag("boot_vm_from_asset_${state.assetId.name}")
                            ) {
                                Text("Create & Boot", maxLines = 1, softWrap = false)
                            }
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_asset_${state.assetId.name}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Delete downloaded asset",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Button(
                        onClick = onDownload,
                        modifier = Modifier.testTag("download_asset_${state.assetId.name}")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                state.phase == AssetDownloadPhase.PAUSED -> "Resume"
                                state.isReadyForVm -> "Re-Verify"
                                else -> "Download"
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetStatusBadge(phase: AssetDownloadPhase) {
    val (label, bgColor, fgColor) = when (phase) {
        AssetDownloadPhase.VERIFIED_READY -> Triple(
            "VERIFIED & AUTO-LINKED",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        AssetDownloadPhase.DOWNLOADING -> Triple(
            "DOWNLOADING",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        AssetDownloadPhase.PAUSED -> Triple(
            "PAUSED (RESUMABLE)",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        AssetDownloadPhase.VERIFYING_SHA256 -> Triple(
            "SHA-256 CHECK",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        AssetDownloadPhase.HASH_MISMATCH -> Triple(
            "SHA-256 MISMATCH",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        AssetDownloadPhase.ERROR -> Triple(
            "FAILED",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        AssetDownloadPhase.NOT_DOWNLOADED -> Triple(
            "NOT DOWNLOADED",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fgColor
        )
    }
}

@Composable
private fun OnDemandModuleRow(
    module: OnDemandEngineModuleStatus,
    onRequestInstall: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (module.binaryExistsInNativeDir) {
                        Icons.Default.CheckCircle
                    } else {
                        Icons.Default.Warning
                    },
                    contentDescription = null,
                    tint = if (module.binaryExistsInNativeDir) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = module.displayTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "Target: ${module.targetBinaryName} • ${if (module.binaryExistsInNativeDir) "INSTALLED" else "MISSING"}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = if (module.binaryExistsInNativeDir) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
            Text(
                text = module.statusDetail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(
                onClick = onRequestInstall,
                enabled = module.state != OnDemandModuleInstallState.INSTALLED_IN_NATIVE_LIB_DIR,
                modifier = Modifier.testTag("split_install_${module.moduleName}")
            ) {
                Text(
                    if (module.binaryExistsInNativeDir) "Installed" else "Request Module",
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun EngineAvailabilityCard(report: EngineAvailabilityReport) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeveloperBoard,
                        contentDescription = null,
                        tint = if (report.isInstalled) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = report.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Arch: ${report.supportedArchitectures.joinToString(", ")} • License: ${report.licenseSpdx}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val badgeBg = when {
                    report.isInstalled -> MaterialTheme.colorScheme.secondaryContainer
                    report.isHostOptional -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.errorContainer
                }
                val badgeFg = when {
                    report.isInstalled -> MaterialTheme.colorScheme.onSecondaryContainer
                    report.isHostOptional -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onErrorContainer
                }
                val badgeText = when {
                    report.isInstalled -> "INSTALLED"
                    report.isHostOptional -> "HOST N/A"
                    else -> "MISSING"
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Binary: ${report.primaryBinaryPath}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = report.statusSummary,
                style = MaterialTheme.typography.bodySmall
            )
            if (report.missingDependencies.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Missing in nativeLibraryDir: ${report.missingDependencies.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Upstream: ${report.upstreamRepoUrl}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun NativeLibraryDirDiagnosticCard(preFlightStatus: QemuPreFlightStatus) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "nativeLibraryDir & ProcessBuilder Environment Inspector",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "LD_LIBRARY_PATH=${preFlightStatus.nativeLibraryDir}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Extracted .so files found (${preFlightStatus.installedNativeSoFiles.size}): " +
                    if (preFlightStatus.installedNativeSoFiles.isEmpty()) {
                        "None (run .github/workflows/build-apk.yml to bundle Termux ARM64 packages)"
                    } else {
                        preFlightStatus.installedNativeSoFiles.joinToString(", ")
                    },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            if (preFlightStatus.missingTermuxSharedLibs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Missing Termux .so Binaries & Shared Libraries (${preFlightStatus.missingTermuxSharedLibs.size}):",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = preFlightStatus.missingTermuxSharedLibs.joinToString(", "),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun UpstreamLicenseCard(
    context: Context,
    project: UpstreamOpenSourceProject
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = project.spdxLicense,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = project.roleInSnapVm,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = project.copyrightNotice,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = project.repositoryUrl,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(project.name, project.repositoryUrl))
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy repository URL",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
