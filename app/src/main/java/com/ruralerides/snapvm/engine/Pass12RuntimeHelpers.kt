package com.ruralerides.snapvm.engine

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputDevice
import com.ruralerides.snapvm.data.VirtualMachineEntity
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 3-state Performance & Thermal HUD display modes cyclable from the in-session toolbar.
 */
enum class PerfHudDisplayMode(val label: String) {
    OFF("HUD: Off"),
    COMPACT("HUD: Compact"),
    FULL("HUD: Full");

    fun next(): PerfHudDisplayMode = when (this) {
        OFF -> COMPACT
        COMPACT -> FULL
        FULL -> OFF
    }
}

data class HudEngineLabels(
    val backendLabel: String,
    val gpuDriverLabel: String
)

enum class ThermalWarningLevel {
    NORMAL,
    ELEVATED,
    THROTTLING
}

object PerformanceHudLogic {

    fun classifyThermalWarning(
        thermalTempC: Float,
        isThrottled: Boolean
    ): ThermalWarningLevel = when {
        isThrottled || thermalTempC >= 43f -> ThermalWarningLevel.THROTTLING
        thermalTempC >= 38f -> ThermalWarningLevel.ELEVATED
        else -> ThermalWarningLevel.NORMAL
    }

    fun resolveEngineAndGpuLabels(
        vm: VirtualMachineEntity?,
        activeAccelStatus: String
    ): HudEngineLabels {
        if (vm == null) {
            val fallbackBackend = when {
                activeAccelStatus.contains("AVF", ignoreCase = true) ||
                    activeAccelStatus.contains("Hardware", ignoreCase = true) -> "AVF"
                else -> "QEMU TCG"
            }
            return HudEngineLabels(backendLabel = fallbackBackend, gpuDriverLabel = "SoftGPU")
        }

        val isWine = WineContainerConfigStore.isWineEnvironment(vm)
        val backend = when {
            isWine && (vm.userspaceExecutionMode.equals("BOX64_WINE", ignoreCase = true) ||
                vm.engineType.equals(VirtualizationEngineType.BOX64_FEX, ignoreCase = true)) -> "Wine-Box64"
            isWine && (vm.engineType.equals(VirtualizationEngineType.FEX_WINE_DXVK, ignoreCase = true) ||
                vm.userspaceExecutionMode.contains("FEX", ignoreCase = true) ||
                vm.userspaceExecutionMode.contains("PROTON", ignoreCase = true)) -> "Wine-FEX"
            isWine -> "Wine-Box64"
            activeAccelStatus.contains("AVF", ignoreCase = true) ||
                activeAccelStatus.contains("Hardware", ignoreCase = true) ||
                vm.engineType.equals(VirtualizationEngineType.AVF_CROSVM, ignoreCase = true) ||
                vm.engineType.equals(VirtualizationEngineType.AVF_FERROCHROME, ignoreCase = true) ||
                vm.engineType.equals(VirtualizationEngineType.AVF_MICRODROID_EL2, ignoreCase = true) -> "AVF EL2"
            else -> "QEMU TCG"
        }

        val gpuDriver = when {
            isWine && (vm.vulkanIcdMode.contains("turnip", ignoreCase = true) ||
                vm.adrenoDriverMode.contains("turnip", ignoreCase = true) ||
                vm.turnipZinkEnabled ||
                vm.vgaCard.contains("turnip", ignoreCase = true) ||
                vm.enable3dAcceleration) -> "Turnip"
            vm.vgaCard.contains("virgl", ignoreCase = true) ||
                vm.vgaCard.contains("virtio-vga-gl", ignoreCase = true) ||
                vm.vgaCard.contains("virtio-gpu-gl", ignoreCase = true) ||
                vm.enable3dAcceleration -> "VirGL"
            else -> "SoftGPU"
        }

        return HudEngineLabels(backendLabel = backend, gpuDriverLabel = gpuDriver)
    }
}

data class PhysicalHardwareInputState(
    val hasPhysicalGamepad: Boolean = false,
    val hasPhysicalKeyboard: Boolean = false,
    val connectedDeviceNames: List<String> = emptyList()
) {
    val shouldAutoHideTouchOverlay: Boolean
        get() = hasPhysicalGamepad || hasPhysicalKeyboard
}

object PhysicalInputDetector {

    fun classifyInputDeviceSources(
        sources: Int,
        keyboardType: Int,
        isVirtual: Boolean
    ): Pair<Boolean, Boolean> {
        if (isVirtual) return false to false
        val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        val isFullKeyboard = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
            keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
        return isGamepad to isFullKeyboard
    }

    fun scanConnectedDevices(context: Context): PhysicalHardwareInputState {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            ?: return PhysicalHardwareInputState()
        var hasGamepad = false
        var hasKeyboard = false
        val names = mutableListOf<String>()

        for (id in im.inputDeviceIds) {
            val dev = im.getInputDevice(id) ?: continue
            val isVirtual = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) dev.isVirtual else (id < 0)
            val (gp, kb) = classifyInputDeviceSources(dev.sources, dev.keyboardType, isVirtual)
            if (gp || kb) {
                if (gp) hasGamepad = true
                if (kb) hasKeyboard = true
                val label = dev.name?.takeIf { it.isNotBlank() } ?: "External Controller"
                if (label !in names) names.add(label)
            }
        }
        return PhysicalHardwareInputState(
            hasPhysicalGamepad = hasGamepad,
            hasPhysicalKeyboard = hasKeyboard,
            connectedDeviceNames = names
        )
    }

    fun observePhysicalHardwareInputs(context: Context): Flow<PhysicalHardwareInputState> = callbackFlow {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        trySend(scanConnectedDevices(context))
        if (im == null) {
            awaitClose {}
            return@callbackFlow
        }
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                trySend(scanConnectedDevices(context))
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                trySend(scanConnectedDevices(context))
            }

            override fun onInputDeviceChanged(deviceId: Int) {
                trySend(scanConnectedDevices(context))
            }
        }
        im.registerInputDeviceListener(listener, null)
        awaitClose {
            try {
                im.unregisterInputDeviceListener(listener)
            } catch (_: Exception) {
            }
        }
    }.distinctUntilChanged()
}

data class Qcow2SnapshotEntry(
    val id: String,
    val tag: String,
    val vmSize: String,
    val date: String,
    val vmClock: String
)

/**
 * Pure command builder & output parser for `qemu-img snapshot` QCOW2 operations.
 */
object VmSnapshotCommandBuilder {

    fun sanitizeSnapshotTag(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.ifBlank { "snap_${System.currentTimeMillis() / 1000L}" }
    }

    fun buildCreateSnapshotArgs(diskPath: String, tag: String): List<String> =
        listOf("snapshot", "-c", sanitizeSnapshotTag(tag), diskPath)

    fun buildApplySnapshotArgs(diskPath: String, tag: String): List<String> =
        listOf("snapshot", "-a", sanitizeSnapshotTag(tag), diskPath)

    fun buildDeleteSnapshotArgs(diskPath: String, tag: String): List<String> =
        listOf("snapshot", "-d", sanitizeSnapshotTag(tag), diskPath)

    fun buildListSnapshotsArgs(diskPath: String): List<String> =
        listOf("snapshot", "-l", diskPath)

    fun parseQemuImgSnapshotList(output: String): List<Qcow2SnapshotEntry> {
        if (output.isBlank()) return emptyList()
        val entries = mutableListOf<Qcow2SnapshotEntry>()
        val rowRegex = Regex(
            """^\s*(\d+)\s+(\S+)\s+(\S+(?:\s+\S+)?)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})\s+(\S+)"""
        )
        for (line in output.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("Snapshot list:") || trimmed.startsWith("ID ")) {
                continue
            }
            val match = rowRegex.find(line)
            if (match != null) {
                val (id, tag, vmSize, date, vmClock) = match.destructured
                entries.add(
                    Qcow2SnapshotEntry(
                        id = id.trim(),
                        tag = tag.trim(),
                        vmSize = vmSize.trim(),
                        date = date.trim(),
                        vmClock = vmClock.trim()
                    )
                )
            }
        }
        return entries
    }
}
