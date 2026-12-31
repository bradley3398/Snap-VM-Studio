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
// 3. Complete loader export table: exports all global, instance, physical-device,
//    device, and surface Vulkan entry points (including vkEnumerateDeviceExtensionProperties)
//    so dlsym() callers like QEMU vmware_vga_dxvk.c and DXVK always resolve cleanly.
// 4. Single diagnostic init line: emits one clear [SNAPVM-ADRENOTOOLS-VK] line to stderr
//    and logcat stating whether adrenotools_open_libvulkan() succeeded or fell back to
//    /system/lib64/libvulkan.so (with exact reason).

#include <android/log.h>
#include <atomic>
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
using VkBool32 = uint32_t;
using VkInstance = void*;
using VkDevice = void*;
using VkPhysicalDevice = void*;
using VkSurfaceKHR = uint64_t;
using PFN_vkVoidFunction = void (*)();

constexpr VkResult SNAP_VK_SUCCESS = 0;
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

// Global / Instance
using PFN_vkGetInstanceProcAddr = PFN_vkVoidFunction (*)(VkInstance, const char*);
using PFN_vkGetDeviceProcAddr = PFN_vkVoidFunction (*)(VkDevice, const char*);
using PFN_vkEnumerateInstanceVersion = VkResult (*)(uint32_t*);
using PFN_vkCreateInstance = VkResult (*)(const void*, const void*, VkInstance*);
using PFN_vkDestroyInstance = void (*)(VkInstance, const void*);
using PFN_vkEnumerateInstanceExtensionProperties = VkResult (*)(const char*, uint32_t*, void*);
using PFN_vkEnumerateInstanceLayerProperties = VkResult (*)(uint32_t*, void*);

// Physical Device enumeration & queries
using PFN_vkEnumeratePhysicalDevices = VkResult (*)(VkInstance, uint32_t*, VkPhysicalDevice*);
using PFN_vkEnumeratePhysicalDeviceGroups = VkResult (*)(VkInstance, uint32_t*, void*);
using PFN_vkEnumerateDeviceExtensionProperties = VkResult (*)(VkPhysicalDevice, const char*, uint32_t*, void*);
using PFN_vkEnumerateDeviceLayerProperties = VkResult (*)(VkPhysicalDevice, uint32_t*, void*);
using PFN_vkGetPhysicalDeviceProperties = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceProperties2 = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceFeatures = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceFeatures2 = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceQueueFamilyProperties = void (*)(VkPhysicalDevice, uint32_t*, void*);
using PFN_vkGetPhysicalDeviceQueueFamilyProperties2 = void (*)(VkPhysicalDevice, uint32_t*, void*);
using PFN_vkGetPhysicalDeviceMemoryProperties = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceMemoryProperties2 = void (*)(VkPhysicalDevice, void*);
using PFN_vkGetPhysicalDeviceFormatProperties = void (*)(VkPhysicalDevice, int32_t, void*);
using PFN_vkGetPhysicalDeviceFormatProperties2 = void (*)(VkPhysicalDevice, int32_t, void*);
using PFN_vkGetPhysicalDeviceImageFormatProperties =
    VkResult (*)(VkPhysicalDevice, int32_t, int32_t, int32_t, uint32_t, uint32_t, void*);
using PFN_vkGetPhysicalDeviceImageFormatProperties2 = VkResult (*)(VkPhysicalDevice, const void*, void*);
using PFN_vkGetPhysicalDeviceSparseImageFormatProperties =
    void (*)(VkPhysicalDevice, int32_t, int32_t, uint32_t, uint32_t, int32_t, uint32_t*, void*);
using PFN_vkGetPhysicalDeviceSparseImageFormatProperties2 =
    void (*)(VkPhysicalDevice, const void*, uint32_t*, void*);
using PFN_vkGetPhysicalDeviceExternalBufferProperties = void (*)(VkPhysicalDevice, const void*, void*);
using PFN_vkGetPhysicalDeviceExternalFenceProperties = void (*)(VkPhysicalDevice, const void*, void*);
using PFN_vkGetPhysicalDeviceExternalSemaphoreProperties = void (*)(VkPhysicalDevice, const void*, void*);

// Device lifecycle
using PFN_vkCreateDevice = VkResult (*)(VkPhysicalDevice, const void*, const void*, VkDevice*);
using PFN_vkDestroyDevice = void (*)(VkDevice, const void*);

// Surface / WSI
using PFN_vkCreateAndroidSurfaceKHR = VkResult (*)(VkInstance, const void*, const void*, VkSurfaceKHR*);
using PFN_vkCreateHeadlessSurfaceEXT = VkResult (*)(VkInstance, const void*, const void*, VkSurfaceKHR*);
using PFN_vkDestroySurfaceKHR = void (*)(VkInstance, VkSurfaceKHR, const void*);
using PFN_vkGetPhysicalDeviceSurfaceSupportKHR =
    VkResult (*)(VkPhysicalDevice, uint32_t, VkSurfaceKHR, VkBool32*);
using PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR =
    VkResult (*)(VkPhysicalDevice, VkSurfaceKHR, void*);
using PFN_vkGetPhysicalDeviceSurfaceFormatsKHR =
    VkResult (*)(VkPhysicalDevice, VkSurfaceKHR, uint32_t*, void*);
using PFN_vkGetPhysicalDeviceSurfacePresentModesKHR =
    VkResult (*)(VkPhysicalDevice, VkSurfaceKHR, uint32_t*, int32_t*);

struct ShimState {
    void* vkHandle = nullptr;
    void* adrenoToolsHandle = nullptr;
    bool usingCustomTurnip = false;
    std::atomic<VkInstance> lastInstance{nullptr};

    PFN_vkGetInstanceProcAddr realGetInstanceProcAddr = nullptr;
    PFN_vkGetDeviceProcAddr realGetDeviceProcAddr = nullptr;
    PFN_vkEnumerateInstanceVersion realEnumerateInstanceVersion = nullptr;
    PFN_vkCreateInstance realCreateInstance = nullptr;
    PFN_vkDestroyInstance realDestroyInstance = nullptr;
    PFN_vkEnumerateInstanceExtensionProperties realEnumerateInstanceExtensionProperties = nullptr;
    PFN_vkEnumerateInstanceLayerProperties realEnumerateInstanceLayerProperties = nullptr;

    PFN_vkEnumeratePhysicalDevices realEnumeratePhysicalDevices = nullptr;
    PFN_vkEnumeratePhysicalDeviceGroups realEnumeratePhysicalDeviceGroups = nullptr;
    PFN_vkEnumerateDeviceExtensionProperties realEnumerateDeviceExtensionProperties = nullptr;
    PFN_vkEnumerateDeviceLayerProperties realEnumerateDeviceLayerProperties = nullptr;
    PFN_vkGetPhysicalDeviceProperties realGetPhysicalDeviceProperties = nullptr;
    PFN_vkGetPhysicalDeviceProperties2 realGetPhysicalDeviceProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceFeatures realGetPhysicalDeviceFeatures = nullptr;
    PFN_vkGetPhysicalDeviceFeatures2 realGetPhysicalDeviceFeatures2 = nullptr;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties realGetPhysicalDeviceQueueFamilyProperties = nullptr;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties2 realGetPhysicalDeviceQueueFamilyProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceMemoryProperties realGetPhysicalDeviceMemoryProperties = nullptr;
    PFN_vkGetPhysicalDeviceMemoryProperties2 realGetPhysicalDeviceMemoryProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceFormatProperties realGetPhysicalDeviceFormatProperties = nullptr;
    PFN_vkGetPhysicalDeviceFormatProperties2 realGetPhysicalDeviceFormatProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceImageFormatProperties realGetPhysicalDeviceImageFormatProperties = nullptr;
    PFN_vkGetPhysicalDeviceImageFormatProperties2 realGetPhysicalDeviceImageFormatProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceSparseImageFormatProperties realGetPhysicalDeviceSparseImageFormatProperties = nullptr;
    PFN_vkGetPhysicalDeviceSparseImageFormatProperties2 realGetPhysicalDeviceSparseImageFormatProperties2 = nullptr;
    PFN_vkGetPhysicalDeviceExternalBufferProperties realGetPhysicalDeviceExternalBufferProperties = nullptr;
    PFN_vkGetPhysicalDeviceExternalFenceProperties realGetPhysicalDeviceExternalFenceProperties = nullptr;
    PFN_vkGetPhysicalDeviceExternalSemaphoreProperties realGetPhysicalDeviceExternalSemaphoreProperties = nullptr;

    PFN_vkCreateDevice realCreateDevice = nullptr;
    PFN_vkDestroyDevice realDestroyDevice = nullptr;

    PFN_vkCreateAndroidSurfaceKHR realCreateAndroidSurfaceKHR = nullptr;
    PFN_vkCreateHeadlessSurfaceEXT realCreateHeadlessSurfaceEXT = nullptr;
    PFN_vkDestroySurfaceKHR realDestroySurfaceKHR = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceSupportKHR realGetPhysicalDeviceSurfaceSupportKHR = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR realGetPhysicalDeviceSurfaceCapabilitiesKHR = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceFormatsKHR realGetPhysicalDeviceSurfaceFormatsKHR = nullptr;
    PFN_vkGetPhysicalDeviceSurfacePresentModesKHR realGetPhysicalDeviceSurfacePresentModesKHR = nullptr;
};

ShimState g_state;
std::once_flag g_initOnce;
thread_local bool g_inInit = false;

void logLine(int prio, const std::string& msg) {
    std::fprintf(stderr, "[SNAPVM-ADRENOTOOLS-VK] %s\n", msg.c_str());
    std::fflush(stderr);
    __android_log_write(prio, SNAP_VK_LOG_TAG, msg.c_str());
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
Fn resolveVkSymbol(void* handle, PFN_vkGetInstanceProcAddr gipa, VkInstance instance, const char* name) {
    if (handle != nullptr) {
        void* sym = dlsym(handle, name);
        if (sym != nullptr) {
            return reinterpret_cast<Fn>(sym);
        }
    }
    if (gipa != nullptr) {
        PFN_vkVoidFunction fn = gipa(instance, name);
        if (fn != nullptr) {
            return reinterpret_cast<Fn>(fn);
        }
        if (instance != nullptr) {
            fn = gipa(nullptr, name);
            if (fn != nullptr) {
                return reinterpret_cast<Fn>(fn);
            }
        }
    }
    return nullptr;
}

template <typename Fn>
Fn lookupOrResolve(Fn cached, VkInstance instanceHint, const char* name) {
    if (cached != nullptr) {
        return cached;
    }
    VkInstance inst = instanceHint != nullptr
        ? instanceHint
        : g_state.lastInstance.load(std::memory_order_acquire);
    return resolveVkSymbol<Fn>(g_state.vkHandle, g_state.realGetInstanceProcAddr, inst, name);
}

void bindSymbolsFromHandle(void* handle) {
    g_state.vkHandle = handle;
    if (handle == nullptr) {
        return;
    }
    auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(handle, "vkGetInstanceProcAddr"));
    g_state.realGetInstanceProcAddr = gipa;

    g_state.realGetDeviceProcAddr =
        resolveVkSymbol<PFN_vkGetDeviceProcAddr>(handle, gipa, nullptr, "vkGetDeviceProcAddr");
    g_state.realEnumerateInstanceVersion =
        resolveVkSymbol<PFN_vkEnumerateInstanceVersion>(handle, gipa, nullptr, "vkEnumerateInstanceVersion");
    g_state.realCreateInstance =
        resolveVkSymbol<PFN_vkCreateInstance>(handle, gipa, nullptr, "vkCreateInstance");
    g_state.realDestroyInstance =
        resolveVkSymbol<PFN_vkDestroyInstance>(handle, gipa, nullptr, "vkDestroyInstance");
    g_state.realEnumerateInstanceExtensionProperties =
        resolveVkSymbol<PFN_vkEnumerateInstanceExtensionProperties>(
            handle, gipa, nullptr, "vkEnumerateInstanceExtensionProperties");
    g_state.realEnumerateInstanceLayerProperties =
        resolveVkSymbol<PFN_vkEnumerateInstanceLayerProperties>(
            handle, gipa, nullptr, "vkEnumerateInstanceLayerProperties");

    g_state.realEnumeratePhysicalDevices =
        resolveVkSymbol<PFN_vkEnumeratePhysicalDevices>(handle, gipa, nullptr, "vkEnumeratePhysicalDevices");
    g_state.realEnumeratePhysicalDeviceGroups =
        resolveVkSymbol<PFN_vkEnumeratePhysicalDeviceGroups>(
            handle, gipa, nullptr, "vkEnumeratePhysicalDeviceGroups");
    g_state.realEnumerateDeviceExtensionProperties =
        resolveVkSymbol<PFN_vkEnumerateDeviceExtensionProperties>(
            handle, gipa, nullptr, "vkEnumerateDeviceExtensionProperties");
    g_state.realEnumerateDeviceLayerProperties =
        resolveVkSymbol<PFN_vkEnumerateDeviceLayerProperties>(
            handle, gipa, nullptr, "vkEnumerateDeviceLayerProperties");
    g_state.realGetPhysicalDeviceProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceProperties>(handle, gipa, nullptr, "vkGetPhysicalDeviceProperties");
    g_state.realGetPhysicalDeviceProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceProperties2>(handle, gipa, nullptr, "vkGetPhysicalDeviceProperties2");
    g_state.realGetPhysicalDeviceFeatures =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceFeatures>(handle, gipa, nullptr, "vkGetPhysicalDeviceFeatures");
    g_state.realGetPhysicalDeviceFeatures2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceFeatures2>(handle, gipa, nullptr, "vkGetPhysicalDeviceFeatures2");
    g_state.realGetPhysicalDeviceQueueFamilyProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceQueueFamilyProperties");
    g_state.realGetPhysicalDeviceQueueFamilyProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceQueueFamilyProperties2>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceQueueFamilyProperties2");
    g_state.realGetPhysicalDeviceMemoryProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceMemoryProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceMemoryProperties");
    g_state.realGetPhysicalDeviceMemoryProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceMemoryProperties2>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceMemoryProperties2");
    g_state.realGetPhysicalDeviceFormatProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceFormatProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceFormatProperties");
    g_state.realGetPhysicalDeviceFormatProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceFormatProperties2>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceFormatProperties2");
    g_state.realGetPhysicalDeviceImageFormatProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceImageFormatProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceImageFormatProperties");
    g_state.realGetPhysicalDeviceImageFormatProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceImageFormatProperties2>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceImageFormatProperties2");
    g_state.realGetPhysicalDeviceSparseImageFormatProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceSparseImageFormatProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceSparseImageFormatProperties");
    g_state.realGetPhysicalDeviceSparseImageFormatProperties2 =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceSparseImageFormatProperties2>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceSparseImageFormatProperties2");
    g_state.realGetPhysicalDeviceExternalBufferProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceExternalBufferProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceExternalBufferProperties");
    g_state.realGetPhysicalDeviceExternalFenceProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceExternalFenceProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceExternalFenceProperties");
    g_state.realGetPhysicalDeviceExternalSemaphoreProperties =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceExternalSemaphoreProperties>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceExternalSemaphoreProperties");

    g_state.realCreateDevice =
        resolveVkSymbol<PFN_vkCreateDevice>(handle, gipa, nullptr, "vkCreateDevice");
    g_state.realDestroyDevice =
        resolveVkSymbol<PFN_vkDestroyDevice>(handle, gipa, nullptr, "vkDestroyDevice");

    g_state.realCreateAndroidSurfaceKHR =
        resolveVkSymbol<PFN_vkCreateAndroidSurfaceKHR>(handle, gipa, nullptr, "vkCreateAndroidSurfaceKHR");
    g_state.realCreateHeadlessSurfaceEXT =
        resolveVkSymbol<PFN_vkCreateHeadlessSurfaceEXT>(handle, gipa, nullptr, "vkCreateHeadlessSurfaceEXT");
    g_state.realDestroySurfaceKHR =
        resolveVkSymbol<PFN_vkDestroySurfaceKHR>(handle, gipa, nullptr, "vkDestroySurfaceKHR");
    g_state.realGetPhysicalDeviceSurfaceSupportKHR =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceSurfaceSupportKHR>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceSurfaceSupportKHR");
    g_state.realGetPhysicalDeviceSurfaceCapabilitiesKHR =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
    g_state.realGetPhysicalDeviceSurfaceFormatsKHR =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceSurfaceFormatsKHR>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceSurfaceFormatsKHR");
    g_state.realGetPhysicalDeviceSurfacePresentModesKHR =
        resolveVkSymbol<PFN_vkGetPhysicalDeviceSurfacePresentModesKHR>(
            handle, gipa, nullptr, "vkGetPhysicalDeviceSurfacePresentModesKHR");
}

void fallbackToSystemVulkan(const std::string& reason) {
    void* sysHandle = dlopen(kSystemVulkanPath, RTLD_NOW | RTLD_LOCAL);
    if (sysHandle == nullptr) {
        const char* err = dlerror();
        logLine(
            ANDROID_LOG_ERROR,
            std::string("backend=failed reason=") + reason +
                "; dlopen(" + kSystemVulkanPath + ")=" + (err != nullptr ? err : "unknown"));
        return;
    }
    g_state.usingCustomTurnip = false;
    bindSymbolsFromHandle(sysHandle);
    logLine(
        ANDROID_LOG_WARN,
        std::string("backend=system_vulkan_fallback path=") + kSystemVulkanPath + " reason=" + reason);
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
            "missing SNAPVM_ADRENOTOOLS_DRIVER_DIR/DRIVER_NAME/HOOK_DIR");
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
            " missing vkGetInstanceProcAddr");
        return;
    }

    auto createInst = resolveVkSymbol<PFN_vkCreateInstance>(customVkHandle, gipa, nullptr, "vkCreateInstance");
    if (createInst == nullptr) {
        fallbackToSystemVulkan(
            std::string("adrenotools handle for ") + driverDir + driverName +
            " missing vkCreateInstance");
        return;
    }

    g_state.usingCustomTurnip = true;
    bindSymbolsFromHandle(customVkHandle);
    logLine(
        ANDROID_LOG_INFO,
        std::string("backend=adrenotools_turnip driver=") + driverName +
            " path=" + driverDir + driverName +
            " hookDir=" + hookDir +
            " tmpDir=" + (tmpDir.empty() ? "(null)" : tmpDir));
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

// ---- Global / Instance ----

SNAP_VK_EXPORT PFN_vkVoidFunction vkGetInstanceProcAddr(VkInstance instance, const char* pName) {
    ensureInitialized();
    if (g_state.realGetInstanceProcAddr == nullptr) {
        return nullptr;
    }
    return g_state.realGetInstanceProcAddr(instance, pName);
}

SNAP_VK_EXPORT PFN_vkVoidFunction vkGetDeviceProcAddr(VkDevice device, const char* pName) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realGetDeviceProcAddr, nullptr, "vkGetDeviceProcAddr");
    if (fn == nullptr) {
        return nullptr;
    }
    return fn(device, pName);
}

SNAP_VK_EXPORT VkResult vkEnumerateInstanceVersion(uint32_t* pApiVersion) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realEnumerateInstanceVersion, nullptr, "vkEnumerateInstanceVersion");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(pApiVersion);
}

SNAP_VK_EXPORT VkResult vkCreateInstance(
    const void* pCreateInfo,
    const void* pAllocator,
    VkInstance* pInstance) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realCreateInstance, nullptr, "vkCreateInstance");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    VkResult rc = fn(pCreateInfo, pAllocator, pInstance);
    if (rc == SNAP_VK_SUCCESS && pInstance != nullptr && *pInstance != nullptr) {
        g_state.lastInstance.store(*pInstance, std::memory_order_release);
    }
    return rc;
}

SNAP_VK_EXPORT void vkDestroyInstance(VkInstance instance, const void* pAllocator) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realDestroyInstance, instance, "vkDestroyInstance");
    if (fn != nullptr) {
        fn(instance, pAllocator);
    }
    VkInstance expected = instance;
    g_state.lastInstance.compare_exchange_strong(expected, nullptr, std::memory_order_acq_rel);
}

SNAP_VK_EXPORT VkResult vkEnumerateInstanceExtensionProperties(
    const char* pLayerName,
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realEnumerateInstanceExtensionProperties,
        nullptr,
        "vkEnumerateInstanceExtensionProperties");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(pLayerName, pPropertyCount, pProperties);
}

SNAP_VK_EXPORT VkResult vkEnumerateInstanceLayerProperties(
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realEnumerateInstanceLayerProperties,
        nullptr,
        "vkEnumerateInstanceLayerProperties");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(pPropertyCount, pProperties);
}

// ---- Physical Device enumeration & queries ----

SNAP_VK_EXPORT VkResult vkEnumeratePhysicalDevices(
    VkInstance instance,
    uint32_t* pPhysicalDeviceCount,
    VkPhysicalDevice* pPhysicalDevices) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realEnumeratePhysicalDevices, instance, "vkEnumeratePhysicalDevices");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(instance, pPhysicalDeviceCount, pPhysicalDevices);
}

SNAP_VK_EXPORT VkResult vkEnumeratePhysicalDeviceGroups(
    VkInstance instance,
    uint32_t* pPhysicalDeviceGroupCount,
    void* pPhysicalDeviceGroupProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realEnumeratePhysicalDeviceGroups,
        instance,
        "vkEnumeratePhysicalDeviceGroups");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(instance, pPhysicalDeviceGroupCount, pPhysicalDeviceGroupProperties);
}

SNAP_VK_EXPORT VkResult vkEnumerateDeviceExtensionProperties(
    VkPhysicalDevice physicalDevice,
    const char* pLayerName,
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realEnumerateDeviceExtensionProperties,
        nullptr,
        "vkEnumerateDeviceExtensionProperties");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, pLayerName, pPropertyCount, pProperties);
}

SNAP_VK_EXPORT VkResult vkEnumerateDeviceLayerProperties(
    VkPhysicalDevice physicalDevice,
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realEnumerateDeviceLayerProperties,
        nullptr,
        "vkEnumerateDeviceLayerProperties");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, pPropertyCount, pProperties);
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceProperties(
    VkPhysicalDevice physicalDevice,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realGetPhysicalDeviceProperties, nullptr, "vkGetPhysicalDeviceProperties");
    if (fn != nullptr) {
        fn(physicalDevice, pProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceProperties2(
    VkPhysicalDevice physicalDevice,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realGetPhysicalDeviceProperties2, nullptr, "vkGetPhysicalDeviceProperties2");
    if (fn != nullptr) {
        fn(physicalDevice, pProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceFeatures(
    VkPhysicalDevice physicalDevice,
    void* pFeatures) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realGetPhysicalDeviceFeatures, nullptr, "vkGetPhysicalDeviceFeatures");
    if (fn != nullptr) {
        fn(physicalDevice, pFeatures);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceFeatures2(
    VkPhysicalDevice physicalDevice,
    void* pFeatures) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realGetPhysicalDeviceFeatures2, nullptr, "vkGetPhysicalDeviceFeatures2");
    if (fn != nullptr) {
        fn(physicalDevice, pFeatures);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceQueueFamilyProperties(
    VkPhysicalDevice physicalDevice,
    uint32_t* pQueueFamilyPropertyCount,
    void* pQueueFamilyProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceQueueFamilyProperties,
        nullptr,
        "vkGetPhysicalDeviceQueueFamilyProperties");
    if (fn != nullptr) {
        fn(physicalDevice, pQueueFamilyPropertyCount, pQueueFamilyProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceQueueFamilyProperties2(
    VkPhysicalDevice physicalDevice,
    uint32_t* pQueueFamilyPropertyCount,
    void* pQueueFamilyProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceQueueFamilyProperties2,
        nullptr,
        "vkGetPhysicalDeviceQueueFamilyProperties2");
    if (fn != nullptr) {
        fn(physicalDevice, pQueueFamilyPropertyCount, pQueueFamilyProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceMemoryProperties(
    VkPhysicalDevice physicalDevice,
    void* pMemoryProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceMemoryProperties,
        nullptr,
        "vkGetPhysicalDeviceMemoryProperties");
    if (fn != nullptr) {
        fn(physicalDevice, pMemoryProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceMemoryProperties2(
    VkPhysicalDevice physicalDevice,
    void* pMemoryProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceMemoryProperties2,
        nullptr,
        "vkGetPhysicalDeviceMemoryProperties2");
    if (fn != nullptr) {
        fn(physicalDevice, pMemoryProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceFormatProperties(
    VkPhysicalDevice physicalDevice,
    int32_t format,
    void* pFormatProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceFormatProperties,
        nullptr,
        "vkGetPhysicalDeviceFormatProperties");
    if (fn != nullptr) {
        fn(physicalDevice, format, pFormatProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceFormatProperties2(
    VkPhysicalDevice physicalDevice,
    int32_t format,
    void* pFormatProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceFormatProperties2,
        nullptr,
        "vkGetPhysicalDeviceFormatProperties2");
    if (fn != nullptr) {
        fn(physicalDevice, format, pFormatProperties);
    }
}

SNAP_VK_EXPORT VkResult vkGetPhysicalDeviceImageFormatProperties(
    VkPhysicalDevice physicalDevice,
    int32_t format,
    int32_t type,
    int32_t tiling,
    uint32_t usage,
    uint32_t flags,
    void* pImageFormatProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceImageFormatProperties,
        nullptr,
        "vkGetPhysicalDeviceImageFormatProperties");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, format, type, tiling, usage, flags, pImageFormatProperties);
}

SNAP_VK_EXPORT VkResult vkGetPhysicalDeviceImageFormatProperties2(
    VkPhysicalDevice physicalDevice,
    const void* pImageFormatInfo,
    void* pImageFormatProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceImageFormatProperties2,
        nullptr,
        "vkGetPhysicalDeviceImageFormatProperties2");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, pImageFormatInfo, pImageFormatProperties);
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceSparseImageFormatProperties(
    VkPhysicalDevice physicalDevice,
    int32_t format,
    int32_t type,
    uint32_t samples,
    uint32_t usage,
    int32_t tiling,
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceSparseImageFormatProperties,
        nullptr,
        "vkGetPhysicalDeviceSparseImageFormatProperties");
    if (fn != nullptr) {
        fn(physicalDevice, format, type, samples, usage, tiling, pPropertyCount, pProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceSparseImageFormatProperties2(
    VkPhysicalDevice physicalDevice,
    const void* pFormatInfo,
    uint32_t* pPropertyCount,
    void* pProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceSparseImageFormatProperties2,
        nullptr,
        "vkGetPhysicalDeviceSparseImageFormatProperties2");
    if (fn != nullptr) {
        fn(physicalDevice, pFormatInfo, pPropertyCount, pProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceExternalBufferProperties(
    VkPhysicalDevice physicalDevice,
    const void* pExternalBufferInfo,
    void* pExternalBufferProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceExternalBufferProperties,
        nullptr,
        "vkGetPhysicalDeviceExternalBufferProperties");
    if (fn != nullptr) {
        fn(physicalDevice, pExternalBufferInfo, pExternalBufferProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceExternalFenceProperties(
    VkPhysicalDevice physicalDevice,
    const void* pExternalFenceInfo,
    void* pExternalFenceProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceExternalFenceProperties,
        nullptr,
        "vkGetPhysicalDeviceExternalFenceProperties");
    if (fn != nullptr) {
        fn(physicalDevice, pExternalFenceInfo, pExternalFenceProperties);
    }
}

SNAP_VK_EXPORT void vkGetPhysicalDeviceExternalSemaphoreProperties(
    VkPhysicalDevice physicalDevice,
    const void* pExternalSemaphoreInfo,
    void* pExternalSemaphoreProperties) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceExternalSemaphoreProperties,
        nullptr,
        "vkGetPhysicalDeviceExternalSemaphoreProperties");
    if (fn != nullptr) {
        fn(physicalDevice, pExternalSemaphoreInfo, pExternalSemaphoreProperties);
    }
}

// ---- Device lifecycle ----

SNAP_VK_EXPORT VkResult vkCreateDevice(
    VkPhysicalDevice physicalDevice,
    const void* pCreateInfo,
    const void* pAllocator,
    VkDevice* pDevice) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realCreateDevice, nullptr, "vkCreateDevice");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, pCreateInfo, pAllocator, pDevice);
}

SNAP_VK_EXPORT void vkDestroyDevice(VkDevice device, const void* pAllocator) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realDestroyDevice, nullptr, "vkDestroyDevice");
    if (fn != nullptr) {
        fn(device, pAllocator);
    }
}

// ---- Surface / WSI ----

SNAP_VK_EXPORT VkResult vkCreateAndroidSurfaceKHR(
    VkInstance instance,
    const void* pCreateInfo,
    const void* pAllocator,
    VkSurfaceKHR* pSurface) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realCreateAndroidSurfaceKHR, instance, "vkCreateAndroidSurfaceKHR");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(instance, pCreateInfo, pAllocator, pSurface);
}

SNAP_VK_EXPORT VkResult vkCreateHeadlessSurfaceEXT(
    VkInstance instance,
    const void* pCreateInfo,
    const void* pAllocator,
    VkSurfaceKHR* pSurface) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realCreateHeadlessSurfaceEXT, instance, "vkCreateHeadlessSurfaceEXT");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(instance, pCreateInfo, pAllocator, pSurface);
}

SNAP_VK_EXPORT void vkDestroySurfaceKHR(
    VkInstance instance,
    VkSurfaceKHR surface,
    const void* pAllocator) {
    ensureInitialized();
    auto fn = lookupOrResolve(g_state.realDestroySurfaceKHR, instance, "vkDestroySurfaceKHR");
    if (fn != nullptr) {
        fn(instance, surface, pAllocator);
    }
}

SNAP_VK_EXPORT VkResult vkGetPhysicalDeviceSurfaceSupportKHR(
    VkPhysicalDevice physicalDevice,
    uint32_t queueFamilyIndex,
    VkSurfaceKHR surface,
    VkBool32* pSupported) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceSurfaceSupportKHR,
        nullptr,
        "vkGetPhysicalDeviceSurfaceSupportKHR");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, queueFamilyIndex, surface, pSupported);
}

SNAP_VK_EXPORT VkResult vkGetPhysicalDeviceSurfaceCapabilitiesKHR(
    VkPhysicalDevice physicalDevice,
    VkSurfaceKHR surface,
    void* pSurfaceCapabilities) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceSurfaceCapabilitiesKHR,
        nullptr,
        "vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, surface, pSurfaceCapabilities);
}

SNAP_VK_EXPORT VkResult vkGetPhysicalDeviceSurfaceFormatsKHR(
    VkPhysicalDevice physicalDevice,
    VkSurfaceKHR surface,
    uint32_t* pSurfaceFormatCount,
    void* pSurfaceFormats) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceSurfaceFormatsKHR,
        nullptr,
        "vkGetPhysicalDeviceSurfaceFormatsKHR");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, surface, pSurfaceFormatCount, pSurfaceFormats);
}

SNAP_VK_EXPORT VkResult vkGetPhysicalDeviceSurfacePresentModesKHR(
    VkPhysicalDevice physicalDevice,
    VkSurfaceKHR surface,
    uint32_t* pPresentModeCount,
    int32_t* pPresentModes) {
    ensureInitialized();
    auto fn = lookupOrResolve(
        g_state.realGetPhysicalDeviceSurfacePresentModesKHR,
        nullptr,
        "vkGetPhysicalDeviceSurfacePresentModesKHR");
    if (fn == nullptr) {
        return SNAP_VK_ERROR_INITIALIZATION_FAILED;
    }
    return fn(physicalDevice, surface, pPresentModeCount, pPresentModes);
}

} // extern "C"
