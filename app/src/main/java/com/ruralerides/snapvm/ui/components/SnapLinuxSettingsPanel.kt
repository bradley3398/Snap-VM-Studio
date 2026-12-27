package com.ruralerides.snapvm.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxGlobalSettingsStore
import com.ruralerides.snapvm.engine.SnapLinuxNativeMesaOverlayEngine
import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Dedicated **SnapLinux Settings** panel — strictly Linux-only settings (VirGL 3D & ANGLE bridge,
 * non-destructive `/opt/mesa-freedreno` & `/opt/mesa-panvk` native container overlays,
 * Direct X11 + MIT-SHM vs Xtigervnc display transport, PulseAudio, PRoot runtime defaults,
 * Android 12–17 OEM background stability checklist, and Linux cache cleanup).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapLinuxSettingsPanel(
    installedLinux: List<SnapLinuxContainerEngine.InstalledSnapLinuxInstance>,
    deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile?,
    cardBg: Color,
    border: Color,
    accent: Color,
    secondary: Color,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(SnapLinuxGlobalSettingsStore.load(context)) }
    var virglProbeRunning by remember { mutableStateOf(false) }
    var virglProbeOutput by remember { mutableStateOf<String?>(null) }
    var overlayBusy by remember { mutableStateOf(false) }
    var overlayStatusText by remember { mutableStateOf<String?>(null) }
    var overlayRefreshTick by remember { mutableStateOf(0) }

    fun updateSettings(transform: (SnapLinuxGlobalSettingsStore.LinuxGlobalSettings) -> SnapLinuxGlobalSettingsStore.LinuxGlobalSettings) {
        val next = transform(settings)
        settings = next
        SnapLinuxGlobalSettingsStore.save(context, next)
    }

    val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true ||
        (deviceProfile?.gpuRendererRaw?.contains("adreno", ignoreCase = true) == true)
    val isMali = deviceProfile?.gpuRendererRaw?.let {
        it.contains("mali", ignoreCase = true) || it.contains("immortalis", ignoreCase = true)
    } == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snap_linux_settings_panel"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. VirGL 3D & ANGLE Hardware Bridge
        LinuxSettingsCard(
            title = "VirGL 3D & ANGLE Hardware Bridge",
            icon = Icons.Default.Speed,
            cardBg = cardBg,
            border = border,
            accent = accent
        ) {
            Text(
                text = "Hermetic VirGL sidecar (virgl_runtime_lib + ANGLE-Vulkan / ANGLE-GL / Native Android EGL, isolated from Wine sysroot and /system/lib64).",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SnapLinuxGlobalSettingsStore.VirglModePreference.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.virglMode == mode,
                        onClick = {
                            updateSettings { it.copy(virglMode = mode) }
                            onStatusMessage("VirGL mode preference set to ${mode.label}")
                        },
                        label = { Text(mode.id, fontSize = 11.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("linux_settings_virgl_mode_${mode.id}")
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            LinuxSettingsSwitchRow(
                title = "Auto-Start Host VirGL Bridge on Boot",
                subtitle = "Starts VirGL sidecar automatically for hardware 3D across all distros",
                checked = settings.autoStartVirglOnBoot,
                testTag = "linux_settings_autostart_virgl_switch",
                onCheckedChange = { v -> updateSettings { it.copy(autoStartVirglOnBoot = v) } }
            )
            LinuxSettingsSwitchRow(
                title = "Verbose VirGL / EGL Debug Logging",
                subtitle = "Exports VIRGL_LOG_LEVEL=debug, VIRGL_DEBUG=all, EGL_LOG_LEVEL=debug",
                checked = settings.virglVerboseDebug,
                testTag = "linux_settings_virgl_verbose_switch",
                onCheckedChange = { v -> updateSettings { it.copy(virglVerboseDebug = v) } }
            )
            Spacer(Modifier.height(8.dp))
            Button(
                enabled = !virglProbeRunning,
                onClick = {
                    virglProbeRunning = true
                    virglProbeOutput = "Probing native VirGL/ANGLE libraries and launching live vtest handshake…"
                    scope.launch {
                        val report = withContext(Dispatchers.IO) {
                            val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
                            val diagHeader = SnapVirgl3dSidecar.diagnoseNativeEglAndAngleLibs(nativeDir)
                            val probeTag = "linux_settings_probe"
                            val probeSock = SnapVirgl3dSidecar.socketFileForLinuxCache(context.cacheDir, "settings_probe")
                            val logs = mutableListOf<String>()
                            val ok = SnapVirgl3dSidecar.start(
                                tag = probeTag,
                                nativeLibraryDir = nativeDir,
                                cacheDir = context.cacheDir,
                                socketFile = probeSock,
                                scope = this,
                                filesDir = context.filesDir,
                                onLog = { logs += it },
                                preferredMode = settings.virglMode.id,
                                verboseDebug = settings.virglVerboseDebug
                            )
                            val mode = SnapVirgl3dSidecar.activeMode(probeTag)
                            val tail = SnapVirgl3dSidecar.readServerLogTail(context.cacheDir, probeTag, 8)
                            SnapVirgl3dSidecar.stop(probeTag)
                            buildString {
                                appendLine(if (ok) "LIVE PROBE PASS: VirGL READY ($mode)" else "LIVE PROBE FAILED: falling back to /opt Mesa or LLVMpipe")
                                appendLine(diagHeader)
                                if (tail.isNotBlank()) appendLine(tail)
                                if (!ok && logs.isNotEmpty()) appendLine(logs.takeLast(4).joinToString("\n"))
                            }.trim()
                        }
                        virglProbeOutput = report
                        virglProbeRunning = false
                        onStatusMessage(report.lineSequence().firstOrNull() ?: "VirGL probe complete.")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("linux_settings_live_virgl_probe_btn"),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
            ) {
                Icon(Icons.Default.Build, contentDescription = "Live VirGL Hardware Probe", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (virglProbeRunning) "Probing VirGL Hardware…" else "Run Live VirGL Hardware Probe", fontWeight = FontWeight.Bold)
            }
            virglProbeOutput?.let { out ->
                Spacer(Modifier.height(6.dp))
                Surface(
                    color = Color(0xFF0B0F14),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = out,
                        color = Color(0xFFE2E8F0),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }

        // 2. Non-Destructive Native Container Mesa Overlays (/opt/mesa-freedreno & /opt/mesa-panvk)
        LinuxSettingsCard(
            title = "Native Container Mesa Overlays (/opt/)",
            icon = Icons.Default.CloudDownload,
            cardBg = cardBg,
            border = border,
            accent = secondary
        ) {
            Text(
                text = "Extracts non-destructively under /opt/ without overwriting distro apt/pacman/dnf/apk packages. Adreno 660/7xx/8xx uses MESA_LOADER_DRIVER_OVERRIDE=kgsl directly over /dev/kgsl-3d0.",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
            LinuxSettingsSwitchRow(
                title = "Disable DRI3 Present Wait Fence (Adreno)",
                subtitle = "Exports MESA_DRI3_DISABLE_PRESENT_WAIT_FENCE=1 to eliminate DRI3 frame stalls",
                checked = settings.disableDri3PresentWaitFence,
                testTag = "linux_settings_dri3_fence_switch",
                onCheckedChange = { v -> updateSettings { it.copy(disableDri3PresentWaitFence = v) } }
            )
            LinuxSettingsSwitchRow(
                title = "Experimental Mali PanVK (/opt/mesa-panvk)",
                subtitle = "Opt-in kbase + PANVK_MERGE_SUBMIT=1 when /dev/mali0 is readable (VirGL + ANGLE stays default)",
                checked = settings.enableExperimentalMaliPanvk,
                testTag = "linux_settings_mali_panvk_switch",
                onCheckedChange = { v -> updateSettings { it.copy(enableExperimentalMaliPanvk = v) } }
            )
            Spacer(Modifier.height(8.dp))
            if (installedLinux.isEmpty()) {
                Text(
                    text = "Install a SnapLinux container first (Debian 13, Ubuntu, Arch, Fedora, Alpine, Kali) to attach a native /opt Mesa overlay.",
                    color = Color(0xFFF59E0B),
                    fontSize = 11.sp
                )
            } else {
                val refreshKey = overlayRefreshTick
                installedLinux.forEach { inst ->
                    val freedrenoTag = remember(inst.containerId, refreshKey) {
                        SnapLinuxNativeMesaOverlayEngine.readInstalledTag(
                            inst.rootDir,
                            SnapLinuxNativeMesaOverlayEngine.OverlayKind.ADRENO_FREEDRENO
                        )
                    }
                    val panvkTag = remember(inst.containerId, refreshKey) {
                        SnapLinuxNativeMesaOverlayEngine.readInstalledTag(
                            inst.rootDir,
                            SnapLinuxNativeMesaOverlayEngine.OverlayKind.MALI_PANVK
                        )
                    }
                    Surface(
                        color = Color(0xFF0B0F14),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "${inst.displayTitle} (${inst.config.distroId})",
                                color = Color(0xFFF8FAFC),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "Adreno KGSL: ${freedrenoTag ?: "Not installed"} • Mali PanVK: ${panvkTag ?: "Not installed"}",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Button(
                                    enabled = !overlayBusy,
                                    onClick = {
                                        overlayBusy = true
                                        overlayStatusText = "Installing Adreno KGSL Mesa into ${inst.displayTitle}…"
                                        scope.launch {
                                            val res = SnapLinuxNativeMesaOverlayEngine.downloadAndInstallOverlay(
                                                distroRoot = inst.rootDir,
                                                distroId = inst.config.distroId,
                                                cacheDir = context.cacheDir,
                                                kind = SnapLinuxNativeMesaOverlayEngine.OverlayKind.ADRENO_FREEDRENO,
                                                onProgress = { p -> overlayStatusText = p }
                                            )
                                            overlayStatusText = res.message
                                            overlayBusy = false
                                            overlayRefreshTick++
                                            onStatusMessage(res.message)
                                        }
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("linux_settings_install_freedreno_${inst.containerId}"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isAdreno) secondary else accent,
                                        contentColor = Color(0xFF0B0F14)
                                    )
                                ) {
                                    Text(
                                        if (freedrenoTag != null) "Update Adreno KGSL Mesa" else "Install Adreno KGSL Mesa",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                }
                                if (settings.enableExperimentalMaliPanvk || isMali) {
                                    OutlinedButton(
                                        enabled = !overlayBusy,
                                        onClick = {
                                            overlayBusy = true
                                            overlayStatusText = "Checking Mali PanVK overlay for ${inst.displayTitle}…"
                                            scope.launch {
                                                val res = SnapLinuxNativeMesaOverlayEngine.downloadAndInstallOverlay(
                                                    distroRoot = inst.rootDir,
                                                    distroId = inst.config.distroId,
                                                    cacheDir = context.cacheDir,
                                                    kind = SnapLinuxNativeMesaOverlayEngine.OverlayKind.MALI_PANVK,
                                                    onProgress = { p -> overlayStatusText = p }
                                                )
                                                overlayStatusText = res.message
                                                overlayBusy = false
                                                overlayRefreshTick++
                                                onStatusMessage(res.message)
                                            }
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("linux_settings_install_panvk_${inst.containerId}")
                                    ) {
                                        Text("Install Mali PanVK", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            overlayStatusText?.let { msg ->
                Spacer(Modifier.height(4.dp))
                Text(msg, color = Color(0xFFE2E8F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }

        // 3. Display Transport (Direct X11 + MIT-SHM vs Xtigervnc RFB) & Defaults
        LinuxSettingsCard(
            title = "Linux Display Transport & Defaults",
            icon = Icons.Default.DisplaySettings,
            cardBg = cardBg,
            border = border,
            accent = accent
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SnapLinuxGlobalSettingsStore.LinuxDisplayTransport.entries.forEach { t ->
                    FilterChip(
                        selected = settings.displayTransport == t,
                        onClick = {
                            updateSettings { it.copy(displayTransport = t) }
                            onStatusMessage("Linux display transport set to ${t.label}")
                        },
                        label = { Text(t.label, fontSize = 11.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("linux_settings_transport_${t.id}")
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = settings.displayTransport.detail,
                color = Color(0xFF94A3B8),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
            Text("Default Resolution & DPI", color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(1280 to 720, 1280 to 800, 1600 to 900, 1920 to 1080).forEach { (w, h) ->
                    FilterChip(
                        selected = settings.defaultScreenWidth == w && settings.defaultScreenHeight == h,
                        onClick = { updateSettings { it.copy(defaultScreenWidth = w, defaultScreenHeight = h) } },
                        label = { Text("${w}x${h}", fontSize = 11.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("linux_settings_res_${w}x${h}")
                    )
                }
                listOf(96, 120, 144, 168).forEach { dpi ->
                    FilterChip(
                        selected = settings.defaultDpi == dpi,
                        onClick = { updateSettings { it.copy(defaultDpi = dpi) } },
                        label = { Text("${dpi} DPI", fontSize = 11.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("linux_settings_dpi_$dpi")
                    )
                }
            }
            LinuxSettingsSwitchRow(
                title = "Auto-Disable XFCE Compositor (xfwm4)",
                subtitle = "Prevents VirGL/Xtigervnc black-screen compositing traps on Linux desktops",
                checked = settings.defaultXfwmCompositorOff,
                testTag = "linux_settings_xfwm_compositor_switch",
                onCheckedChange = { v -> updateSettings { it.copy(defaultXfwmCompositorOff = v) } }
            )
        }

        // 4. Linux Audio & PRoot Runtime
        LinuxSettingsCard(
            title = "Linux Audio & PRoot Runtime",
            icon = Icons.Default.GraphicEq,
            cardBg = cardBg,
            border = border,
            accent = secondary
        ) {
            LinuxSettingsSwitchRow(
                title = "PulseAudio Bridge Enabled",
                subtitle = "Streams Linux desktop audio over loopback PulseAudio TCP 127.0.0.1:4713",
                checked = settings.defaultPulseAudioEnabled,
                testTag = "linux_settings_pulse_switch",
                onCheckedChange = { v -> updateSettings { it.copy(defaultPulseAudioEnabled = v) } }
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(30, 60, 100, 150).forEach { ms ->
                    FilterChip(
                        selected = settings.defaultPulseLatencyMs == ms,
                        onClick = { updateSettings { it.copy(defaultPulseLatencyMs = ms) } },
                        label = { Text("${ms}ms Audio", fontSize = 11.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("linux_settings_audio_${ms}ms")
                    )
                }
            }
            LinuxSettingsSwitchRow(
                title = "PRoot Link2Symlink Mode",
                subtitle = "Emulates POSIX hardlinks cleanly on Android app storage",
                checked = settings.defaultProotLink2Symlink,
                testTag = "linux_settings_proot_link2symlink_switch",
                onCheckedChange = { v -> updateSettings { it.copy(defaultProotLink2Symlink = v) } }
            )
            LinuxSettingsSwitchRow(
                title = "PRoot Seccomp Syscall Acceleration",
                subtitle = "Accelerates PRoot ptrace traps (disable only on strict OEM kernels returning EPERM)",
                checked = settings.defaultProotSeccomp,
                testTag = "linux_settings_proot_seccomp_switch",
                onCheckedChange = { v -> updateSettings { it.copy(defaultProotSeccomp = v) } }
            )
        }

        // 5. OEM Background Stability Checklist (Android 12–17 Phantom Process Killer)
        val oemChecklist = remember { buildOemBackgroundStabilityChecklist() }
        LinuxSettingsCard(
            title = "OEM Background Stability (${oemChecklist.oemLabel})",
            icon = Icons.Default.Security,
            cardBg = cardBg,
            border = border,
            accent = accent
        ) {
            Text(
                text = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • Host page size: ${com.ruralerides.snapvm.engine.WineEngineFutureGuard.probeHostPageSizeBytes()} B",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(6.dp))
            oemChecklist.steps.forEachIndexed { idx, step ->
                Text(
                    text = "${idx + 1}. $step",
                    color = Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }

        // 6. Linux Storage & Cache Cleanup
        LinuxSettingsCard(
            title = "Linux Temporary Cache Maintenance",
            icon = Icons.Default.Memory,
            cardBg = cardBg,
            border = border,
            accent = secondary
        ) {
            Text(
                text = "Cleans SnapLinux-only VirGL probe logs, temporary sockets, and cached Mesa overlay downloads without affecting installed distros, Wine, or VMs.",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    val freedBytes = SnapLinuxGlobalSettingsStore.cleanLinuxTempCaches(context.cacheDir)
                    val mb = String.format(java.util.Locale.US, "%.2f", freedBytes / (1024.0 * 1024.0))
                    onStatusMessage("Cleaned SnapLinux temp caches ($mb MB reclaimed).")
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("linux_settings_clean_cache_btn")
            ) {
                Icon(Icons.Default.CleaningServices, contentDescription = "Clean Linux Temp Caches", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Clean Linux Temp Caches", fontWeight = FontWeight.Bold)
            }
        }
    }
}

data class OemStabilityChecklist(
    val oemLabel: String,
    val steps: List<String>
)

fun buildOemBackgroundStabilityChecklist(
    manufacturer: String = runCatching { Build.MANUFACTURER }.getOrDefault("Android"),
    brand: String = runCatching { Build.BRAND }.getOrDefault("Android"),
    sdkInt: Int = runCatching { Build.VERSION.SDK_INT }.getOrDefault(34)
): OemStabilityChecklist {
    val low = "$manufacturer $brand".lowercase()
    val (oemLabel, oemSteps) = when {
        low.contains("samsung") -> "Samsung One UI" to listOf(
            "Settings → Apps → SnapVM Studio → Battery → Unrestricted.",
            "Device Care → Battery → Background usage limits → Never auto sleeping apps → Add SnapVM Studio."
        )
        low.contains("xiaomi") || low.contains("redmi") || low.contains("poco") -> "Xiaomi HyperOS / MIUI" to listOf(
            "Settings → Apps → SnapVM Studio → Battery saver → No restrictions.",
            "Lock SnapVM Studio in Recents and enable Autostart so PRoot & QEMU child processes survive."
        )
        low.contains("oppo") || low.contains("oneplus") || low.contains("realme") || low.contains("vivo") || low.contains("iqoo") -> "ColorOS / OxygenOS / OriginOS" to listOf(
            "App Info → Battery usage → Allow background activity + Allow foreground activity.",
            "Disable Sleep Standby Optimization for SnapVM Studio to prevent child-process reaping."
        )
        low.contains("huawei") || low.contains("honor") -> "EMUI / MagicOS" to listOf(
            "App Launch → SnapVM Studio → Manage manually (enable Auto-launch, Secondary launch, Run in background)."
        )
        else -> "Pixel / Stock Android / GrapheneOS" to listOf(
            "App Info → App battery usage → Allow background usage → Unrestricted.",
            "On GrapheneOS, ensure Exploit Protection Compatibility Mode is enabled if PRoot/JIT binaries require it."
        )
    }
    val ppkStep = if (sdkInt >= 31) {
        "Android 12–17 Phantom Process Killer: Developer Options → Disable child process restrictions (or keep SnapVM foreground notification active)."
    } else {
        "Keep SnapVM Studio foreground session notification active during long Linux/VM runs."
    }
    return OemStabilityChecklist(
        oemLabel = oemLabel,
        steps = oemSteps + ppkStep
    )
}

@Composable
private fun LinuxSettingsCard(
    title: String,
    icon: ImageVector,
    cardBg: Color,
    border: Color,
    accent: Color,
    content: @Composable () -> Unit
) {
    Surface(
        color = cardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun LinuxSettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = Color(0xFFF1F5F9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 10.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
