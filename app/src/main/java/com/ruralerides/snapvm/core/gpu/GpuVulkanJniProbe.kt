package com.ruralerides.snapvm.core.gpu

/**
 * JNI bridge to `libsnapvm_core.so` (`snap_vulkan_probe.cpp`).
 *
 * Calls `dlopen("libvulkan.so")` -> `vkEnumeratePhysicalDevices` -> `vkGetPhysicalDeviceProperties`
 * and returns a structured JSON payload with `deviceName`, `vendorId`, `deviceId`, `apiVersion`,
 * `maxStorageBufferRange`, and Vulkan external-memory / GPL extensions.
 */
object GpuVulkanJniProbe {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("snapvm_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun nativeProbeVulkanJson(): String

    fun probeRawJsonOrNull(): String? {
        if (!isNativeLoaded) return null
        return runCatching { nativeProbeVulkanJson() }.getOrNull()
    }
}
