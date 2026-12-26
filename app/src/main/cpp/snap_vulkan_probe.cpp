#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <cstdint>
#include <cstring>
#include <sstream>
#include <string>
#include <vector>

#define LOG_TAG "SNAPVM-VULKAN-PROBE"

namespace {

// Minimal Vulkan 1.0/1.1 ABI structs for runtime probing via dlopen("libvulkan.so")
using VkResult = int32_t;
using VkFlags = uint32_t;
using VkStructureType = int32_t;
using VkInstance = void*;
using VkPhysicalDevice = void*;

constexpr VkStructureType SNAP_VK_STRUCTURE_TYPE_APPLICATION_INFO = 0;
constexpr VkStructureType SNAP_VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO = 1;

struct VkApplicationInfo {
    VkStructureType sType;
    const void* pNext;
    const char* pApplicationName;
    uint32_t applicationVersion;
    const char* pEngineName;
    uint32_t engineVersion;
    uint32_t apiVersion;
};

struct VkInstanceCreateInfo {
    VkStructureType sType;
    const void* pNext;
    VkFlags flags;
    const VkApplicationInfo* pApplicationInfo;
    uint32_t enabledLayerCount;
    const char* const* ppEnabledLayerNames;
    uint32_t enabledExtensionCount;
    const char* const* ppEnabledExtensionNames;
};

struct alignas(8) VkPhysicalDeviceLimitsPartial {
    uint32_t maxImageDimension1D;
    uint32_t maxImageDimension2D;
    uint32_t maxImageDimension3D;
    uint32_t maxImageDimensionCube;
    uint32_t maxImageArrayLayers;
    uint32_t maxTexelBufferElements;
    uint32_t maxUniformBufferRange;
    uint32_t maxStorageBufferRange;
    uint8_t padding[512];
};

struct VkPhysicalDeviceProperties {
    uint32_t apiVersion;
    uint32_t driverVersion;
    uint32_t vendorID;
    uint32_t deviceID;
    uint32_t deviceType;
    char deviceName[256];
    uint8_t pipelineCacheUUID[16];
    VkPhysicalDeviceLimitsPartial limits;
    uint8_t sparseProps[32];
};

struct VkExtensionProperties {
    char extensionName[256];
    uint32_t specVersion;
};

std::string escapeJson(const char* raw) {
    if (!raw) return "";
    std::string out;
    for (const char* p = raw; *p; ++p) {
        if (*p == '"' || *p == '\\') out.push_back('\\');
        if (static_cast<unsigned char>(*p) >= 0x20) out.push_back(*p);
    }
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_ruralerides_snapvm_core_gpu_GpuVulkanJniProbe_nativeProbeVulkanJson(JNIEnv* env, jclass) {
    static void* lib = []() -> void* {
        return dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    }();
    if (!lib) {
        return env->NewStringUTF("{\"available\":false,\"reason\":\"libvulkan.so unavailable\"}");
    }

    auto vkCreateInstance = reinterpret_cast<VkResult (*)(const VkInstanceCreateInfo*, const void*, VkInstance*)>(
        dlsym(lib, "vkCreateInstance")
    );
    auto vkDestroyInstance = reinterpret_cast<void (*)(VkInstance, const void*)>(
        dlsym(lib, "vkDestroyInstance")
    );
    auto vkEnumeratePhysicalDevices = reinterpret_cast<VkResult (*)(VkInstance, uint32_t*, VkPhysicalDevice*)>(
        dlsym(lib, "vkEnumeratePhysicalDevices")
    );
    auto vkGetPhysicalDeviceProperties = reinterpret_cast<void (*)(VkPhysicalDevice, VkPhysicalDeviceProperties*)>(
        dlsym(lib, "vkGetPhysicalDeviceProperties")
    );
    auto vkEnumerateDeviceExtensionProperties = reinterpret_cast<VkResult (*)(VkPhysicalDevice, const char*, uint32_t*, VkExtensionProperties*)>(
        dlsym(lib, "vkEnumerateDeviceExtensionProperties")
    );

    if (!vkCreateInstance || !vkDestroyInstance || !vkEnumeratePhysicalDevices || !vkGetPhysicalDeviceProperties) {
        return env->NewStringUTF("{\"available\":false,\"reason\":\"missing Vulkan core symbols\"}");
    }

    VkApplicationInfo appInfo{};
    appInfo.sType = SNAP_VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "SnapVMStudio";
    appInfo.apiVersion = (1u << 22) | (1u << 12); // Try Vulkan 1.1 first

    VkInstanceCreateInfo createInfo{};
    createInfo.sType = SNAP_VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    createInfo.pApplicationInfo = &appInfo;

    VkInstance instance = nullptr;
    if (vkCreateInstance(&createInfo, nullptr, &instance) != 0 || !instance) {
        // Fallback to Vulkan 1.0 for older GPUs/drivers
        appInfo.apiVersion = (1u << 22);
        instance = nullptr;
        if (vkCreateInstance(&createInfo, nullptr, &instance) != 0 || !instance) {
            return env->NewStringUTF("{\"available\":false,\"reason\":\"vkCreateInstance failed\"}");
        }
    }

    uint32_t devCount = 0;
    const VkResult countRes = vkEnumeratePhysicalDevices(instance, &devCount, nullptr);
    if ((countRes != 0 && countRes != 5 /* VK_INCOMPLETE */) || devCount == 0) {
        vkDestroyInstance(instance, nullptr);
        return env->NewStringUTF("{\"available\":false,\"reason\":\"no physical devices\"}");
    }

    std::vector<VkPhysicalDevice> devices(devCount);
    const VkResult listRes = vkEnumeratePhysicalDevices(instance, &devCount, devices.data());
    if ((listRes != 0 && listRes != 5 /* VK_INCOMPLETE */) || devCount == 0 || !devices[0]) {
        vkDestroyInstance(instance, nullptr);
        return env->NewStringUTF("{\"available\":false,\"reason\":\"failed to enumerate physical devices\"}");
    }

    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(devices[0], &props);

    std::vector<std::string> matchedExts;
    bool hasExternalMemFd = false;
    bool hasAhbExt = false;
    bool hasExternalSemFd = false;
    bool hasExternalFenceFd = false;
    bool hasTimelineSem = false;
    bool hasSync2 = false;
    bool hasDynRendering = false;
    bool hasDescIndexing = false;

    if (vkEnumerateDeviceExtensionProperties) {
        uint32_t extCount = 0;
        if (vkEnumerateDeviceExtensionProperties(devices[0], nullptr, &extCount, nullptr) == 0 && extCount > 0) {
            std::vector<VkExtensionProperties> exts(extCount);
            if (vkEnumerateDeviceExtensionProperties(devices[0], nullptr, &extCount, exts.data()) == 0) {
                for (const auto& e : exts) {
                    const std::string name(e.extensionName);
                    if (name == "VK_KHR_external_memory_fd") hasExternalMemFd = true;
                    if (name == "VK_ANDROID_external_memory_android_hardware_buffer") hasAhbExt = true;
                    if (name == "VK_KHR_external_semaphore_fd") hasExternalSemFd = true;
                    if (name == "VK_KHR_external_fence_fd") hasExternalFenceFd = true;
                    if (name == "VK_KHR_timeline_semaphore") hasTimelineSem = true;
                    if (name == "VK_KHR_synchronization2") hasSync2 = true;
                    if (name == "VK_KHR_dynamic_rendering") hasDynRendering = true;
                    if (name == "VK_EXT_descriptor_indexing") hasDescIndexing = true;

                    if (name == "VK_KHR_external_memory_fd" ||
                        name == "VK_EXT_external_memory_dma_buf" ||
                        name == "VK_EXT_external_memory_host" ||
                        name == "VK_KHR_external_semaphore_fd" ||
                        name == "VK_KHR_external_fence_fd" ||
                        name == "VK_KHR_timeline_semaphore" ||
                        name == "VK_KHR_synchronization2" ||
                        name == "VK_KHR_driver_properties" ||
                        name == "VK_KHR_surface" ||
                        name == "VK_KHR_swapchain" ||
                        name == "VK_KHR_maintenance1" ||
                        name == "VK_KHR_maintenance2" ||
                        name == "VK_KHR_maintenance3" ||
                        name == "VK_KHR_maintenance4" ||
                        name == "VK_EXT_custom_border_color" ||
                        name == "VK_EXT_host_query_reset" ||
                        name == "VK_EXT_graphics_pipeline_library" ||
                        name == "VK_KHR_push_descriptor" ||
                        name == "VK_EXT_robustness2" ||
                        name == "VK_EXT_map_memory_placed" ||
                        name == "VK_EXT_mutable_descriptor_type" ||
                        name == "VK_EXT_descriptor_indexing" ||
                        name == "VK_KHR_dynamic_rendering" ||
                        name == "VK_EXT_extended_dynamic_state" ||
                        name == "VK_ANDROID_external_memory_android_hardware_buffer") {
                        matchedExts.push_back(name);
                    }
                }
            }
        }
    }

    const uint32_t apiMajor = (props.apiVersion >> 22) & 0x7Fu;
    const uint32_t apiMinor = (props.apiVersion >> 12) & 0x3FFu;
    const uint32_t apiPatch = props.apiVersion & 0xFFFu;
    const bool vortekReady = (apiMajor > 1 || (apiMajor == 1 && apiMinor >= 1)) && (hasAhbExt || hasExternalMemFd);
    const bool venusReady = (apiMajor > 1 || (apiMajor == 1 && apiMinor >= 2)) &&
        hasExternalMemFd && (hasExternalSemFd || hasTimelineSem) && (hasSync2 || hasDynRendering || hasDescIndexing || hasExternalFenceFd);

    std::ostringstream oss;
    oss << "{\"available\":true"
        << ",\"deviceName\":\"" << escapeJson(props.deviceName) << "\""
        << ",\"vendorId\":" << props.vendorID
        << ",\"deviceId\":" << props.deviceID
        << ",\"deviceType\":" << props.deviceType
        << ",\"apiVersion\":\"" << apiMajor << "." << apiMinor << "." << apiPatch << "\""
        << ",\"driverVersion\":" << props.driverVersion
        << ",\"maxStorageBufferRange\":" << props.limits.maxStorageBufferRange
        << ",\"vortekReady\":" << (vortekReady ? "true" : "false")
        << ",\"venusReady\":" << (venusReady ? "true" : "false")
        << ",\"extensions\":[";
    for (size_t i = 0; i < matchedExts.size(); ++i) {
        if (i > 0) oss << ",";
        oss << "\"" << matchedExts[i] << "\"";
    }
    oss << "]}";

    vkDestroyInstance(instance, nullptr);
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_ruralerides_snapvm_core_gpu_GpuVulkanJniProbe_nativeVerifyDlopenBatch(
    JNIEnv* env,
    jclass,
    jobjectArray paths
) {
    if (!paths) {
        return env->NewStringUTF("[]");
    }
    const jsize count = env->GetArrayLength(paths);
    std::ostringstream oss;
    oss << "[";
    for (jsize i = 0; i < count; ++i) {
        if (i > 0) oss << ",";
        auto jPath = static_cast<jstring>(env->GetObjectArrayElement(paths, i));
        const char* rawPath = jPath ? env->GetStringUTFChars(jPath, nullptr) : nullptr;
        std::string pathStr = rawPath ? rawPath : "";
        if (jPath && rawPath) {
            env->ReleaseStringUTFChars(jPath, rawPath);
        }
        if (jPath) {
            env->DeleteLocalRef(jPath);
        }

        dlerror();
        void* handle = pathStr.empty()
            ? nullptr
            : dlopen(pathStr.c_str(), RTLD_NOW | RTLD_GLOBAL | RTLD_NODELETE);
        const char* err = handle ? nullptr : dlerror();
        oss << "{\"path\":\"" << escapeJson(pathStr.c_str()) << "\""
            << ",\"ok\":" << (handle ? "true" : "false")
            << ",\"error\":\"" << escapeJson(err ? err : "") << "\"}";
    }
    oss << "]";
    return env->NewStringUTF(oss.str().c_str());
}

} // extern "C"

