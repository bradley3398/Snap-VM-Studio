package com.ruralerides.snapvm.core.gpu

/**
 * JNI bridge to `libsnapvm_core.so` (`snap_vulkan_probe.cpp`).
 *
 * Calls `dlopen("libvulkan.so")` -> `vkEnumeratePhysicalDevices` -> `vkGetPhysicalDeviceProperties`
 * and returns a structured JSON payload with `deviceName`, `vendorId`, `deviceId`, `apiVersion`,
 * `maxStorageBufferRange`, and Vulkan external-memory / GPL extensions, plus `nativeVerifyDlopenBatch`
 * for real `dlopen(RTLD_NOW)` shared-library diagnostics.
 */
object GpuVulkanJniProbe {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("snapvm_core")
        true
    } catch (_: Throwable) {
        try {
            System.loadLibrary("snap_vulkan_probe")
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    external fun nativeProbeVulkanJson(): String

    @JvmStatic
    external fun nativeVerifyDlopenBatch(paths: Array<String>): String

    fun probeRawJsonOrNull(): String? {
        if (!isNativeLoaded) return null
        return runCatching { nativeProbeVulkanJson() }.getOrNull()
    }

    fun verifyDlopenBatchOrNull(paths: List<String>): String? {
        if (!isNativeLoaded || paths.isEmpty()) return null
        return runCatching { nativeVerifyDlopenBatch(paths.toTypedArray()) }.getOrNull()
    }
}
