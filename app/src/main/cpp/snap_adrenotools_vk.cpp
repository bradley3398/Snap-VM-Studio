// SnapVM Studio — 16 KB-aligned AdrenoTools Android-WSI Vulkan Loader Shim
//
// Loaded by libqemu-system-x86_64-vmvga.so and libdxvk_*.so via SNAPVM_DXVK_VULKAN_LIB
// ONLY when TURNIP_CUSTOM is active on an Adreno host with an AdrenoTools/Android-HAL
// Turnip .so driver (e.g. Turnip_v27.0.0-R4-Unified).
//
// Design guarantees:
// 1. Calls adrenotools_open_libvulkan() inside libadrenotools.so so Android's native
//    /system/lib64/libvulkan.so HAL loader opens the custom Turnip driver with full
//    VK_KHR_android_surface and VK_ANDROID_external_memory_android_hardware_buffer
//    (3D-AHB) support.
// 2. Recursion guard: NEVER stages or dlopen()s unqualified "libvulkan.so". Fallback
//    strictly uses absolute "/system/lib64/libvulkan.so", and a thread_local guard
//    prevents re-entrant initialization loops.
// 3. Safety fallback: Any missing env var, missing libadrenotools.so, NULL handle, or
//    missing vkGetInstanceProcAddr logs an explicit [SNAPVM-ADRENOTOOLS-VK] diagnostic
//    to stderr + logcat and falls back cleanly to /system/lib64/libvulkan.so so DXVK
//    never hits VK_ERROR_INCOMPATIBLE_DRIVER (-9) / cb_process 1042 blackscreen.

#include <android/log.h>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <string>

#define SNAP_VK_EXPORT __attribute__((visibility("default")))
#define SNAP_VK_LOG_TAG "SNAPVM-ADRENOTOOLS-VK"

namespace {

using VkResult = int32_t;
using VkInstance = void*;
using VkDevice = void*;
using VkPhysicalDevice = void*;
using VkSurfaceKHR = uint64_t;
using PFN_vkVoidFunction = void (*)();

constexpr VkResult SNAP_VK_ERROR_INITIALIZATION_FAILED = -3;
constexpr int SNAP_ADRENOTOOLS_DRIVER_CUSTOM = 1 << 0;
constexpr const char* kSystemVulkanPath = "/system/lib64/libvulkan.so";

using PFN_adrenotools_open_libvulkan = void* (*)(
    int dlopenMode,
    int featureFlags,
    const char* tmpLibDir,
    const char* hookLibDir,
    const char* customDriverDir,
    const char* customDriverName,
    const char* fileRedirectDir,
    void** userMappingHandle);

using PFN_adrenotools_set_turbo = void (*)(bool turbo);

using PFN_vkGetInstanceProcAddr = PFN_vkVoidFunction (*)(VkInstance, const char*);
using PFN_vkGetDeviceProcAddr = PFN_vkVoidFunction (*)(VkDevice, const char*);
using PFN_vkEnumerateInstanceVersion = VkResult (*)(uint32_t*);
using PFN_vkCreateInstance = VkResult (*)(const void*, const void*, VkInstance*);
using PFN_vkDestroyInstance = void (*)(VkInstance, const void*);
using PFN_vkEnumerateInstanceExtensionProperties = VkResult (*)(const char*, uint32_t*, void*);
using PFN_vkEnumerateInstanceLayerProperties = VkResult (*)(uint32_t*, void*);
using PFN_vkEnumeratePhysicalDevices = VkResult (*)(VkInstance, uint32_t*, VkPhysicalDevice*);
using PFN_vkGetPhysicalDeviceProperties = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceProperties2 = void (*)(VkPhysicalDevice, void*);
using PFN_vkCreateDevice = VkResult (*)(VkPhysicalDevice, const void*, const void*, VkDevice*);
using PFN_vkCreateAndroidSurfaceKHR = VkResult (*)(VkInstance, const void*, const void*, VkSurfaceKHR*);
using PFN_vkDestroySurfaceKHR = void (*)(VkInstance, VkSurfaceKHR, const void*);

struct ShimState {
    void* vkHandle = nullptr;
    void* adrenoToolsHandle = nullptr;
    bool usingCustomTurnip = false;
    PFN_vkGetInstanceProcAddr realGetInstanceProcAddr = nullptr;
    PFN_vkGetDeviceProcAddr realGetDeviceProcAddr = nullptr;
    PFN_vkEnumerateInstanceVersion realEnumerateInstanceVersion = nullptr;
    PFN_vkCreateInstance realCreateInstance = nullptr;
    PFN_vkDestroyInstance realDestroyInstance = nullptr;
    PFN_vkEnumerateInstanceExtensionProperties realEnumerateInstanceExtensionProperties = nullptr;
    PFN_vkEnumerateInstanceLayerProperties realEnumerateInstanceLayerProperties = nullptr;
    PFN_vkEnumeratePhysicalDevices realEnumeratePhysicalDevices = nullptr;
    PFN_vkGetPhysicalDeviceProperties realGetPhysicalDeviceProperties = nullptr;
    PFN_vkGetPhysicalDeviceProperties2 realGetPhysicalDeviceProperties2 = nullptr;
    PFN_vkCreateDevice realCreateDevice = nullptr;
    PFN_vkCreateAndroidSurfaceKHR realCreateAndroidSurfaceKHR = nullptr;
    PFN_vkDestroySurfaceKHR realDestroySurfaceKHR = nullptr;
};

ShimState g_state;
std::once_flag g_initOnce;
thread_local bool g_inInit = false;

void logInfo(const char* msg) {
    std::fprintf(stderr, "[SNAPVM-ADRENOTOOLS-VK] %s\n", msg);
    std::fflush(stderr);
    __android_log_write(ANDROID_LOG_INFO, SNAP_VK_LOG_TAG, msg);
}

void logWarn(const char* msg) {
    std::fprintf(stderr, "[SNAPVM-ADRENOTOOLS-VK] WARN: %s\n", msg);
    std::fflush(stderr);
    __android_log_write(ANDROID_LOG_WARN, SNAP_VK_LOG_TAG, msg);
}

std::string readEnvString(const char* name) {
    const char* raw = std::getenv(name);
    if (raw == nullptr || raw[0] == '\0') {
        return {};
    }
    return std::string(raw);
}

// libhook_impl.so formats custom driver paths as "%s%s" (dir + name),
// so directory arguments MUST end with a trailing '/'.
std::string ensureTrailingSlash(std::string dir) {
    if (!dir.empty() && dir.back() != '/') {
        dir.push_back('/');
    }
    return dir;
}

template <typename Fn>
Fn resolveVkSymbol(void* handle, PFN_vkGetInstanceProcAddr gipa, const char* name) {
    if (handle != nullptr) {
        void* sym = dlsym(handle, name);
        if (sym != nullptr) {
            return reinterpret_cast<Fn>(sym);
        }
    }
    if (gipa != nullptr) {
        PFN_vkVoidFunction fn = gipa(nullptr, name);
        if (fn != nullptr) {
            return reinterpret_cast<Fn>(fn);
        }
    }
    return nullptr;
}

void bindSymbolsFromHandle(void* handle) {
    g_state.vkHandle = handle;
    if (handle == nullptr) {
        return;
    }
    g_state.realGetInstanceProcAddr =
        reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(handle, "vkGetInstanceProcAddr"));
    g_state.realGetDeviceProcAddr =
        resolveVkSymbol<PFN_vkGetDeviceProcAddr>(handle, g_state.realGetInstanceProcAddr, "vkGetDeviceProcAddr");
    g_state.realEnumerateInstanceVersion =
        resolveVkSymbol<PFN_vkEnumerateInstanceVersion>(handle, g_state.realGetInstanceProcAddr, "vkEnumerateInstanceVersion");
    g_state.realCreateInstance =
        resolveVkSymbol<PFN_vkCreateInstance>(handle, g_state.realGetInstanceProcAddr, "vkCreateInstance");
    g_state.realDestroyInstance =
        resolveVkSymbol<PFN_vkDestroyInstance>(handle, g_state.realGetInstanceProcAddr, "vkDestroyInstance");
    g_state.realEnumerateInstanceExtensionProperties =
        resolveVkSymbol<PFN_vkEnumerateInstanceExtensionProperties>(
            handle, g_state.realGetInstanceProcAddr, "vkEnumerateInstanceExtensionProperties");
    g_state.realEnumerateInstanceLayerProperties =
        resolveVkSymbol<PFN_vkEnumerateInstanceLayerProperties>(
            handle, g_state.realGetInstanceProcAddr, "vkEnumerateInstanceLayerProperties");
    g_state.realEnumeratePhysicalDevices =
        resolveVkSymbol<PFN_vkEnumeratePhysicalDevices>(
            handle, g_state.realGetInstanceProcAddr, "vkEnumeratePhysicalDevices");
    g_state.realGetPhysicalDeviceProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceProperties>(
            handle, g_state.realGetInstanceProcAddr, "vkGetPhysicalDeviceProperties");
    g_state.realGetPhysicalDeviceProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceProperties2>(
            handle, g_state.realGetInstanceProcAddr, "vkGetPhysicalDeviceProperties2");
    g_state.realCreateDevice =
        resolveVkSymbol<PFN_vkCreateDevice>(handle, g_state.realGetInstanceProcAddr, "vkCreateDevice");
    g_state.realCreateAndroidSurfaceKHR =
        resolveVkSymbol<PFN_vkCreateAndroidSurfaceKHR>(
            handle, g_state.realGetInstanceProcAddr, "vkCreateAndroidSurfaceKHR");
    g_state.realDestroySurfaceKHR =
        resolveVkSymbol<PFN_vkDestroySurfaceKHR>(
            handle, g_state.realGetInstanceProcAddr, "vkDestroySurfaceKHR");
}

void fallbackToSystemVulkan(const std::string& reason) {
    logWarn((reason + " — falling back to " + kSystemVulkanPath).c_str());
    void* sysHandle = dlopen(kSystemVulkanPath, RTLD_NOW | RTLD_LOCAL);
    if (sysHandle == nullptr) {
        const char* err = dlerror();
        std::string msg = std::string("dlopen(") + kSystemVulkanPath + ") failed: " +
                          (err != nullptr ? err : "unknown");
        logWarn(msg.c_str());
        return;
    }
    g_state.usingCustomTurnip = false;
    bindSymbolsFromHandle(sysHandle);
    logInfo("Fallback active -> /system/lib64/libvulkan.so (Android system Vulkan WSI)");
}

void initOnceImpl() {
    g_inInit = true;
    struct Guard {
        ~Guard() { g_inInit = false; }
    } resetGuard;

    const std::string driverDir = ensureTrailingSlash(readEnvString("SNAPVM_ADRENOTOOLS_DRIVER_DIR"));
    const std::string driverName = readEnvString("SNAPVM_ADRENOTOOLS_DRIVER_NAME");
    const std::string hookDir = ensureTrailingSlash(readEnvString("SNAPVM_ADRENOTOOLS_HOOK_DIR"));
    std::string tmpDir = ensureTrailingSlash(readEnvString("SNAPVM_ADRENOTOOLS_TMP_DIR"));
    if (tmpDir.empty()) {
        tmpDir = ensureTrailingSlash(readEnvString("TMPDIR"));
    }

    if (driverDir.empty() || driverName.empty() || hookDir.empty()) {
        fallbackToSystemVulkan(
            "Missing required AdrenoTools env var (SNAPVM_ADRENOTOOLS_DRIVER_DIR/DRIVER_NAME/HOOK_DIR)");
        return;
    }

    const std::string adrenoToolsPath = hookDir + "libadrenotools.so";
    void* toolsHandle = dlopen(adrenoToolsPath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (toolsHandle == nullptr) {
        toolsHandle = dlopen("libadrenotools.so", RTLD_NOW | RTLD_LOCAL);
    }
    if (toolsHandle == nullptr) {
        const char* err = dlerror();
        fallbackToSystemVulkan(
            std::string("dlopen(") + adrenoToolsPath + ") failed: " + (err != nullptr ? err : "unknown"));
        return;
    }
    g_state.adrenoToolsHandle = toolsHandle;

    auto openVulkan = reinterpret_cast<PFN_adrenotools_open_libvulkan>(
        dlsym(toolsHandle, "adrenotools_open_libvulkan"));
    if (openVulkan == nullptr) {
        fallbackToSystemVulkan("libadrenotools.so missing symbol adrenotools_open_libvulkan");
        return;
    }

    const std::string turboEnv = readEnvString("SNAPVM_ADRENOTOOLS_TURBO");
    if (turboEnv == "1" || turboEnv == "true") {
        auto setTurbo = reinterpret_cast<PFN_adrenotools_set_turbo>(
            dlsym(toolsHandle, "adrenotools_set_turbo"));
        if (setTurbo != nullptr) {
            setTurbo(true);
        }
    }

    void* customVkHandle = openVulkan(
        RTLD_NOW | RTLD_LOCAL,
        SNAP_ADRENOTOOLS_DRIVER_CUSTOM,
        tmpDir.empty() ? nullptr : tmpDir.c_str(),
        hookDir.c_str(),
        driverDir.c_str(),
        driverName.c_str(),
        nullptr,
        nullptr);

    if (customVkHandle == nullptr) {
        const char* err = dlerror();
        fallbackToSystemVulkan(
            std::string("adrenotools_open_libvulkan returned NULL for ") + driverDir + driverName +
            " (dlerror=" + (err != nullptr ? err : "none") + ")");
        return;
    }

    auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(
        dlsym(customVkHandle, "vkGetInstanceProcAddr"));
    if (gipa == nullptr) {
        fallbackToSystemVulkan(
            std::string("adrenotools handle for ") + driverDir + driverName +
            " failed to resolve vkGetInstanceProcAddr");
        return;
    }

    auto createInst = resolveVkSymbol<PFN_vkCreateInstance>(customVkHandle, gipa, "vkCreateInstance");
    if (createInst == nullptr) {
        fallbackToSystemVulkan(
            std::string("adrenotools handle for ") + driverDir + driverName +
            " failed to resolve vkCreateInstance");
        return;
    }

    g_state.usingCustomTurnip = true;
    bindSymbolsFromHandle(customVkHandle);
    logInfo(
        (std::string("Active custom Turnip HAL via adrenotools_open_libvulkan: driver=") +
         driverDir + driverName + " hookDir=" + hookDir + " tmpDir=" +
         (tmpDir.empty() ? "(null)" : tmpDir))
            .c_str());
}

void ensureInitialized() {
    if (g_inInit) {
        // Re-entrancy guard: never deadlock std::call_once or recurse into adrenotools.
        if (g_state.vkHandle == nullptr) {
            void* sysHandle = dlopen(kSystemVulkanPath, RTLD_NOW | RTLD_LOCAL);
            if (sysHandle != nullptr) {
                bindSymbolsFromHandle(sysHandle);
            }
        }
        return;
    }
    std::call_once(g_initOnce, initOnceImpl);
}

} // namespace

extern "C" {

SNAP_VK_EXPORT PFN_vkVoidFunction vkGetInstanceProcAddr(VkInstance instance, const char* pName) {
    ensureInitialized();
    if (g_state.realGetInstanceProcAddr == nullptr) {
        return nullptr;
    }
    return g_state.realGetInstanceProcAddr(instance, pName);
}

SNAP_VK_EXPORT PFN_vkVoidFunction vkGetDeviceProcAddr(VkDevice device, const char* pName) {
    ensureInitialized();
    if (g_state.realGetDeviceProcAddr == nullptr) {
        return nullptr;
    }
    return g_state.realGetDeviceProcAddr(device, pName);
}

SNAP_VK_EXPORT VkResult vkEnumerateInstanceVersion(uint32_t* pApiVersion) {
    ensureInitialized();
    if (g_state.realEnumerateInstanceVersion == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realEnumerateInstanceVersion(pApiVersion);
}

SNAP_VK_EXPORT VkResult vkCreateInstance(
    const void* pCreateInfo,
    const void* pAllocator,
    VkInstance* pInstance) {
    ensureInitialized();
    if (g_state.realCreateInstance == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realCreateInstance(pCreateInfo, pAllocator, pInstance);
}

SNAP_VK_EXPORT void vkDestroyInstance(VkInstance instance, const void* pAllocator) {
    ensureInitialized();
    if (g_state.realDestroyInstance != nullptr) {
        g_state.realDestroyInstance(instance, pAllocator);
    }
}

SNAP_VK_EXPORT VkResult vkEnumerateInstanceExtensionProperties(
    const char* pLayerName,
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    if (g_state.realEnumerateInstanceExtensionProperties == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realEnumerateInstanceExtensionProperties(pLayerName, pPropertyCount, pProperties);
}

SNAP_VK_EXPORT VkResult vkEnumerateInstanceLayerProperties(
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    if (g_state.realEnumerateInstanceLayerProperties == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realEnumerateInstanceLayerProperties(pPropertyCount, pProperties);
}

SNAP_VK_EXPORT VkResult vkEnumeratePhysicalDevices(
    VkInstance instance,
    uint32_t* pPhysicalDeviceCount,
    VkPhysicalDevice* pPhysicalDevices) {
    ensureInitialized();
    if (g_state.realEnumeratePhysicalDevices == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realEnumeratePhysicalDevices(instance, pPhysicalDeviceCount, pPhysicalDevices);
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceProperties(
    VkPhysicalDevice physicalDevice,
    void* pProperties) {
    ensureInitialized();
    if (g_state.realGetPhysicalDeviceProperties != nullptr) {
        g_state.realGetPhysicalDeviceProperties(physicalDevice, pProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceProperties2(
    VkPhysicalDevice physicalDevice,
    void* pProperties) {
    ensureInitialized();
    if (g_state.realGetPhysicalDeviceProperties2 != nullptr) {
        g_state.realGetPhysicalDeviceProperties2(physicalDevice, pProperties);
    }
}

SNAP_VK_EXPORT VkResult vkCreateDevice(
    VkPhysicalDevice physicalDevice,
    const void* pCreateInfo,
    const void* pAllocator,
    VkDevice* pDevice) {
    ensureInitialized();
    if (g_state.realCreateDevice == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realCreateDevice(physicalDevice, pCreateInfo, pAllocator, pDevice);
}

SNAP_VK_EXPORT VkResult vkCreateAndroidSurfaceKHR(
    VkInstance instance,
    const void* pCreateInfo,
    const void* pAllocator,
    VkSurfaceKHR* pSurface) {
    ensureInitialized();
    if (g_state.realCreateAndroidSurfaceKHR == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return g_state.realCreateAndroidSurfaceKHR(instance, pCreateInfo, pAllocator, pSurface);
}

SNAP_VK_EXPORT void vkDestroySurfaceKHR(
    VkInstance instance,
    VkSurfaceKHR surface,
    const void* pAllocator) {
    ensureInitialized();
    if (g_state.realDestroySurfaceKHR != nullptr) {
        g_state.realDestroySurfaceKHR(instance, surface, pAllocator);
    }
}

} // extern "C"
