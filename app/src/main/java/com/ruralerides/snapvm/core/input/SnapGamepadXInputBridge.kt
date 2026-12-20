package com.ruralerides.snapvm.core.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Production Gamepad-to-XInput Bridge (`SnapGamepadXInputBridge`).
 *
 * Maps Android USB OTG & Bluetooth controllers (Xbox, DualSense/DualShock, Switch Pro,
 * Backbone/Gamesir/Razer Kishi) into canonical 4-slot `XINPUT_GAMEPAD` states with:
 * - Scaled radial thumbstick deadzone (zero jump at deadzone edge, NaN-safe)
 * - Analog trigger normalization (`AXIS_LTRIGGER`/`AXIS_BRAKE` and `AXIS_RTRIGGER`/`AXIS_GAS` -> `0..255`)
 * - Unified D-pad handling (`AXIS_HAT_X`/`AXIS_HAT_Y` + `KEYCODE_DPAD_*`)
 * - Hotplug / disconnect lifecycle via `InputManager.InputDeviceListener` that zeroes state immediately
 *   when a controller disconnects so buttons/sticks never stick in Wine or QEMU guests.
 */
class SnapGamepadXInputBridge(
    private val leftDeadzone: Float = DEFAULT_LEFT_DEADZONE,
    private val rightDeadzone: Float = DEFAULT_RIGHT_DEADZONE,
    private val triggerThreshold: Float = DEFAULT_TRIGGER_THRESHOLD
) {
    companion object {
        const val MAX_SLOTS = 4
        const val DEFAULT_LEFT_DEADZONE = 0.14f
        const val DEFAULT_RIGHT_DEADZONE = 0.16f
        const val DEFAULT_TRIGGER_THRESHOLD = 0.05f
        const val XINPUT_PACKET_BYTES = 20

        // Standard Microsoft XInput wButtons bitmask constants
        const val XINPUT_GAMEPAD_DPAD_UP = 0x0001
        const val XINPUT_GAMEPAD_DPAD_DOWN = 0x0002
        const val XINPUT_GAMEPAD_DPAD_LEFT = 0x0004
        const val XINPUT_GAMEPAD_DPAD_RIGHT = 0x0008
        const val XINPUT_GAMEPAD_START = 0x0010
        const val XINPUT_GAMEPAD_BACK = 0x0020
        const val XINPUT_GAMEPAD_LEFT_THUMB = 0x0040
        const val XINPUT_GAMEPAD_RIGHT_THUMB = 0x0080
        const val XINPUT_GAMEPAD_LEFT_SHOULDER = 0x0100
        const val XINPUT_GAMEPAD_RIGHT_SHOULDER = 0x0200
        const val XINPUT_GAMEPAD_GUIDE = 0x0400
        const val XINPUT_GAMEPAD_A = 0x1000
        const val XINPUT_GAMEPAD_B = 0x2000
        const val XINPUT_GAMEPAD_X = 0x4000
        const val XINPUT_GAMEPAD_Y = 0x8000

        /**
         * Applies a scaled radial deadzone to `(rawX, rawY)` in `[-1f, 1f]` and maps to
         * canonical XInput signed 16-bit stick coordinates (`-32767..32767`), with Y inverted
         * to match XInput (`+Y = Up`, whereas Android `MotionEvent` uses `-Y = Up`).
         */
        fun applyScaledRadialDeadzone(
            rawX: Float,
            rawY: Float,
            deadzone: Float = DEFAULT_LEFT_DEADZONE,
            invertY: Boolean = true
        ): Pair<Short, Short> {
            val sx = if (rawX.isFinite()) rawX.coerceIn(-1f, 1f) else 0f
            val sy = if (rawY.isFinite()) rawY.coerceIn(-1f, 1f) else 0f
            val dz = deadzone.coerceIn(0f, 0.85f)
            val mag = hypot(sx.toDouble(), sy.toDouble()).toFloat()
            if (!mag.isFinite() || mag <= dz) {
                return 0.toShort() to 0.toShort()
            }
            val clampedMag = min(1f, mag)
            val scaledMag = ((clampedMag - dz) / max(0.001f, 1f - dz)).coerceIn(0f, 1f)
            val nx = (sx / mag) * scaledMag
            val ny = ((if (invertY) -sy else sy) / mag) * scaledMag
            val outX = (nx * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
            val outY = (ny * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
            return outX to outY
        }

        /**
         * Normalizes Android trigger axes (`AXIS_LTRIGGER`/`AXIS_BRAKE` or `AXIS_RTRIGGER`/`AXIS_GAS`)
         * to XInput unsigned byte range `0..255`. Handles both `[0..1]` and `[-1..1]` legacy reports.
         */
        fun normalizeTriggerAxis(
            primaryAxis: Float,
            fallbackAxis: Float = 0f,
            threshold: Float = DEFAULT_TRIGGER_THRESHOLD
        ): Int {
            val p = if (primaryAxis.isFinite()) primaryAxis else 0f
            val f = if (fallbackAxis.isFinite()) fallbackAxis else 0f
            val raw = max(p, f).coerceIn(0f, 1f)
            val th = threshold.coerceIn(0f, 0.5f)
            if (raw <= th) return 0
            val scaled = ((raw - th) / max(0.001f, 1f - th)).coerceIn(0f, 1f)
            return (scaled * 255f).roundToInt().coerceIn(0, 255)
        }

        fun keyCodeToXInputBit(keyCode: Int): Int = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> XINPUT_GAMEPAD_DPAD_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> XINPUT_GAMEPAD_DPAD_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> XINPUT_GAMEPAD_DPAD_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> XINPUT_GAMEPAD_DPAD_RIGHT
            KeyEvent.KEYCODE_BUTTON_START -> XINPUT_GAMEPAD_START
            KeyEvent.KEYCODE_BUTTON_SELECT -> XINPUT_GAMEPAD_BACK
            KeyEvent.KEYCODE_BUTTON_THUMBL -> XINPUT_GAMEPAD_LEFT_THUMB
            KeyEvent.KEYCODE_BUTTON_THUMBR -> XINPUT_GAMEPAD_RIGHT_THUMB
            KeyEvent.KEYCODE_BUTTON_L1 -> XINPUT_GAMEPAD_LEFT_SHOULDER
            KeyEvent.KEYCODE_BUTTON_R1 -> XINPUT_GAMEPAD_RIGHT_SHOULDER
            KeyEvent.KEYCODE_BUTTON_MODE -> XINPUT_GAMEPAD_GUIDE
            KeyEvent.KEYCODE_BUTTON_A -> XINPUT_GAMEPAD_A
            KeyEvent.KEYCODE_BUTTON_B -> XINPUT_GAMEPAD_B
            KeyEvent.KEYCODE_BUTTON_X -> XINPUT_GAMEPAD_X
            KeyEvent.KEYCODE_BUTTON_Y -> XINPUT_GAMEPAD_Y
            else -> 0
        }

        fun isGamepadDevice(device: InputDevice?): Boolean {
            if (device == null || device.isVirtual) return false
            val sources = device.sources
            return (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        }
    }

    data class XInputSlotState(
        val slotIndex: Int,
        val deviceId: Int = -1,
        val deviceName: String = "",
        val connected: Boolean = false,
        val buttons: Int = 0,
        val leftTrigger: Int = 0,
        val rightTrigger: Int = 0,
        val thumbLX: Short = 0,
        val thumbLY: Short = 0,
        val thumbRX: Short = 0,
        val thumbRY: Short = 0,
        val packetNumber: Int = 0
    ) {
        /**
         * Serializes to a 20-byte little-endian `XINPUT_STATE` wire packet:
         * `uint32 dwPacketNumber`, `uint16 wButtons`, `uint8 bLeftTrigger`, `uint8 bRightTrigger`,
         * `int16 sThumbLX`, `int16 sThumbLY`, `int16 sThumbRX`, `int16 sThumbRY`, `uint8 slot`, `uint8 connected`, `uint16 reserved`.
         */
        fun toWirePacket(): ByteArray {
            return ByteBuffer.allocate(XINPUT_PACKET_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(packetNumber)
                .putShort((buttons and 0xFFFF).toShort())
                .put((leftTrigger and 0xFF).toByte())
                .put((rightTrigger and 0xFF).toByte())
                .putShort(thumbLX)
                .putShort(thumbLY)
                .putShort(thumbRX)
                .putShort(thumbRY)
                .put((slotIndex and 0xFF).toByte())
                .put(if (connected) 1.toByte() else 0.toByte())
                .putShort(0)
                .array()
        }
    }

    private val lock = Any()
    private val slots = Array(MAX_SLOTS) { idx -> XInputSlotState(slotIndex = idx) }
    private val deviceToSlot = LinkedHashMap<Int, Int>()
    private var inputManager: InputManager? = null
    private var inputListener: InputManager.InputDeviceListener? = null
    private var onStatePacketListener: ((XInputSlotState) -> Unit)? = null

    private val _slotStates = MutableStateFlow(slots.toList())
    val slotStates: StateFlow<List<XInputSlotState>> = _slotStates.asStateFlow()

    fun setOnStatePacketListener(listener: ((XInputSlotState) -> Unit)?) {
        onStatePacketListener = listener
    }

    fun attachInputManager(context: Context) {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
        detachInputManager()
        inputManager = im

        // Pre-register already connected gamepads
        im.inputDeviceIds.forEach { id ->
            val dev = im.getInputDevice(id)
            if (isGamepadDevice(dev)) {
                registerDevice(id, dev?.name ?: "Gamepad $id")
            }
        }

        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                val dev = im.getInputDevice(deviceId)
                if (isGamepadDevice(dev)) {
                    registerDevice(deviceId, dev?.name ?: "Gamepad $deviceId")
                }
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                unregisterDevice(deviceId)
            }

            override fun onInputDeviceChanged(deviceId: Int) {
                val dev = im.getInputDevice(deviceId)
                if (dev == null || !isGamepadDevice(dev)) {
                    unregisterDevice(deviceId)
                }
            }
        }
        inputListener = listener
        im.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
    }

    fun detachInputManager() {
        val im = inputManager
        val listener = inputListener
        if (im != null && listener != null) {
            runCatching { im.unregisterInputDeviceListener(listener) }
        }
        inputListener = null
        inputManager = null
    }

    fun registerDevice(deviceId: Int, deviceName: String = "Controller $deviceId"): Int {
        val updated: XInputSlotState?
        val assignedSlot: Int
        synchronized(lock) {
            val existing = deviceToSlot[deviceId]
            if (existing != null) return existing
            val freeSlot = slots.indexOfFirst { !it.connected }
            if (freeSlot < 0) return -1
            assignedSlot = freeSlot
            deviceToSlot[deviceId] = freeSlot
            val next = XInputSlotState(
                slotIndex = freeSlot,
                deviceId = deviceId,
                deviceName = deviceName,
                connected = true,
                packetNumber = slots[freeSlot].packetNumber + 1
            )
            slots[freeSlot] = next
            updated = next
            publishSlotsLocked()
        }
        updated?.let { onStatePacketListener?.invoke(it) }
        return assignedSlot
    }

    /**
     * Immediately zeroes all sticks, triggers, and buttons for a disconnected controller
     * and broadcasts a clean release packet so Wine/QEMU guests never experience stuck input.
     */
    fun unregisterDevice(deviceId: Int): Boolean {
        val cleared: XInputSlotState
        synchronized(lock) {
            val slot = deviceToSlot.remove(deviceId) ?: return false
            cleared = XInputSlotState(
                slotIndex = slot,
                deviceId = -1,
                deviceName = "",
                connected = false,
                buttons = 0,
                leftTrigger = 0,
                rightTrigger = 0,
                thumbLX = 0,
                thumbLY = 0,
                thumbRX = 0,
                thumbRY = 0,
                packetNumber = slots[slot].packetNumber + 1
            )
            slots[slot] = cleared
            publishSlotsLocked()
        }
        onStatePacketListener?.invoke(cleared)
        return true
    }

    fun onKeyEvent(deviceId: Int, keyCode: Int, down: Boolean, deviceName: String = "Controller $deviceId"): Boolean {
        val bit = keyCodeToXInputBit(keyCode)
        val isDigitalTrigger = (keyCode == KeyEvent.KEYCODE_BUTTON_L2 || keyCode == KeyEvent.KEYCODE_BUTTON_R2)
        if (bit == 0 && !isDigitalTrigger) return false

        val updated: XInputSlotState
        synchronized(lock) {
            val slotIdx = deviceToSlot[deviceId] ?: registerDeviceLocked(deviceId, deviceName)
            if (slotIdx < 0) return false
            val cur = slots[slotIdx]
            val nextButtons = if (bit != 0) {
                if (down) cur.buttons or bit else cur.buttons and bit.inv()
            } else {
                cur.buttons
            }
            val nextLT = if (keyCode == KeyEvent.KEYCODE_BUTTON_L2) (if (down) 255 else 0) else cur.leftTrigger
            val nextRT = if (keyCode == KeyEvent.KEYCODE_BUTTON_R2) (if (down) 255 else 0) else cur.rightTrigger
            if (nextButtons == cur.buttons && nextLT == cur.leftTrigger && nextRT == cur.rightTrigger) {
                return true
            }
            updated = cur.copy(
                buttons = nextButtons,
                leftTrigger = nextLT,
                rightTrigger = nextRT,
                packetNumber = cur.packetNumber + 1
            )
            slots[slotIdx] = updated
            publishSlotsLocked()
        }
        onStatePacketListener?.invoke(updated)
        return true
    }

    fun onAxisSample(
        deviceId: Int,
        leftX: Float,
        leftY: Float,
        rightX: Float,
        rightY: Float,
        hatX: Float,
        hatY: Float,
        leftTrigger: Float,
        rightTrigger: Float,
        brakeAxis: Float = 0f,
        gasAxis: Float = 0f,
        deviceName: String = "Controller $deviceId"
    ): XInputSlotState? {
        val (lx, ly) = applyScaledRadialDeadzone(leftX, leftY, leftDeadzone, invertY = true)
        val (rx, ry) = applyScaledRadialDeadzone(rightX, rightY, rightDeadzone, invertY = true)
        val lt = normalizeTriggerAxis(leftTrigger, brakeAxis, triggerThreshold)
        val rt = normalizeTriggerAxis(rightTrigger, gasAxis, triggerThreshold)
        val safeHatX = if (hatX.isFinite()) hatX else 0f
        val safeHatY = if (hatY.isFinite()) hatY else 0f

        val updated: XInputSlotState
        synchronized(lock) {
            val slotIdx = deviceToSlot[deviceId] ?: registerDeviceLocked(deviceId, deviceName)
            if (slotIdx < 0) return null
            val cur = slots[slotIdx]
            val dpadMask = XINPUT_GAMEPAD_DPAD_UP or XINPUT_GAMEPAD_DPAD_DOWN or
                XINPUT_GAMEPAD_DPAD_LEFT or XINPUT_GAMEPAD_DPAD_RIGHT
            var nextButtons = cur.buttons and dpadMask.inv()
            if (safeHatX < -0.5f) nextButtons = nextButtons or XINPUT_GAMEPAD_DPAD_LEFT
            if (safeHatX > 0.5f) nextButtons = nextButtons or XINPUT_GAMEPAD_DPAD_RIGHT
            if (safeHatY < -0.5f) nextButtons = nextButtons or XINPUT_GAMEPAD_DPAD_UP
            if (safeHatY > 0.5f) nextButtons = nextButtons or XINPUT_GAMEPAD_DPAD_DOWN

            updated = cur.copy(
                buttons = nextButtons,
                leftTrigger = lt,
                rightTrigger = rt,
                thumbLX = lx,
                thumbLY = ly,
                thumbRX = rx,
                thumbRY = ry,
                packetNumber = cur.packetNumber + 1
            )
            slots[slotIdx] = updated
            publishSlotsLocked()
        }
        onStatePacketListener?.invoke(updated)
        return updated
    }

    fun handleMotionEvent(event: MotionEvent): Boolean {
        val devId = event.deviceId
        val devName = event.device?.name ?: "Gamepad $devId"
        return onAxisSample(
            deviceId = devId,
            leftX = event.getAxisValue(MotionEvent.AXIS_X),
            leftY = event.getAxisValue(MotionEvent.AXIS_Y),
            rightX = event.getAxisValue(MotionEvent.AXIS_Z),
            rightY = event.getAxisValue(MotionEvent.AXIS_RZ),
            hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X),
            hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y),
            leftTrigger = event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
            rightTrigger = event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
            brakeAxis = event.getAxisValue(MotionEvent.AXIS_BRAKE),
            gasAxis = event.getAxisValue(MotionEvent.AXIS_GAS),
            deviceName = devName
        ) != null
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        if (down && event.repeatCount > 0) return true
        return onKeyEvent(
            deviceId = event.deviceId,
            keyCode = event.keyCode,
            down = down,
            deviceName = event.device?.name ?: "Gamepad ${event.deviceId}"
        )
    }

    fun getSlotState(slotIndex: Int): XInputSlotState? = synchronized(lock) {
        slots.getOrNull(slotIndex)
    }

    fun resetAll() {
        val clearedList = mutableListOf<XInputSlotState>()
        synchronized(lock) {
            deviceToSlot.clear()
            for (i in slots.indices) {
                val cleared = XInputSlotState(slotIndex = i, packetNumber = slots[i].packetNumber + 1)
                slots[i] = cleared
                clearedList += cleared
            }
            publishSlotsLocked()
        }
        clearedList.forEach { onStatePacketListener?.invoke(it) }
    }

    private fun registerDeviceLocked(deviceId: Int, deviceName: String): Int {
        val existing = deviceToSlot[deviceId]
        if (existing != null) return existing
        val freeSlot = slots.indexOfFirst { !it.connected }
        if (freeSlot < 0) return -1
        deviceToSlot[deviceId] = freeSlot
        slots[freeSlot] = XInputSlotState(
            slotIndex = freeSlot,
            deviceId = deviceId,
            deviceName = deviceName,
            connected = true,
            packetNumber = slots[freeSlot].packetNumber + 1
        )
        publishSlotsLocked()
        return freeSlot
    }

    private fun publishSlotsLocked() {
        _slotStates.update { slots.toList() }
    }
}
