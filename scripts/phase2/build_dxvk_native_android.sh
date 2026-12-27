#!/usr/bin/env bash
# Builds Android ARM64 16 KB page-aligned dxvk-native shared libraries
# (libdxvk_d3d9.so, libdxvk_d3d11.so, and libdxvk_dxgi.so when enabled)
# for SnapVM Studio's Phase 2 QEMU 11.2.0 VMVGA + dxvk-native Windows 7/Vista Aero pipeline.
#
# Android ARM64 enhancements:
# - Surfaceless Android `HEADLESS` WSI backend (`DXVK_WSI_SNAP_HEADLESS`) returning zero
#   required Vulkan surface instance extensions so DXVK initializes cleanly on stock
#   Android `/system/lib64/libvulkan.so` (Qualcomm Adreno, Mali, Xclipse) with zero
#   `VK_EXT_headless_surface` or `VK_KHR_surface` failures.
# - `d3d9.deferSurfaceCreation = true` by default on Android.
# - In-process Android/Adreno Vulkan extension & feature filter (`SnapVM Vulkan Filter`)
#   in `src/vulkan/vulkan_loader.cpp` stripping desktop/unsupported extensions
#   (`VK_EXT_hdr_metadata`, `VK_EXT_swapchain_maintenance1`, `VK_EXT_graphics_pipeline_library`,
#   and Adreno `0x5143` `VK_KHR_shader_float_controls`) and masking unsupported device
#   feature bits before `vkCreateDevice`.
# - Preserves SDL2 host-process symbol resolution (`dlopen(nullptr, RTLD_NOW)`) as fallback.
#
# Intended to run inside GitHub Actions (ubuntu-24.04 + Android NDK r27c+).

set -euo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c+ root}"
ANDROID_API="${ANDROID_API:-29}"
DXVK_REPO="${DXVK_REPO:-https://github.com/doitsujin/dxvk.git}"
DXVK_TAG="${DXVK_TAG:-v2.6.1}"
DXVK_WSI_MODE="${DXVK_WSI_MODE:-headless}" # headless | sdl2
ENABLE_DXGI="${ENABLE_DXGI:-true}"
SDL2_VER="${SDL2_VER:-2.30.11}"
WORK_DIR="${WORK_DIR:-$(pwd)/build-phase2/work-dxvk-native}"
OUTPUT_DIR="${OUTPUT_DIR:-$(pwd)/build-phase2/dxvk-native/arm64-v8a}"
CROSS_TEMPLATE="$(cd "$(dirname "$0")" && pwd)/meson-android-arm64-dxvk.txt"

SYSROOT="${WORK_DIR}/sysroot"
DEPS_DIR="${WORK_DIR}/deps"
mkdir -p "${WORK_DIR}" "${OUTPUT_DIR}" "${SYSROOT}/lib/pkgconfig" "${DEPS_DIR}"

CROSS_FILE="${WORK_DIR}/meson-android-arm64-resolved.txt"
sed \
  -e "s|@ANDROID_NDK_HOME@|${ANDROID_NDK_HOME}|g" \
  -e "s|@ANDROID_API@|${ANDROID_API}|g" \
  "${CROSS_TEMPLATE}" > "${CROSS_FILE}"

# Stage official SDL2 headers ONLY (zero host glibc .so linkage) for optional sdl2 fallback mode.
SDL2_DIR="${DEPS_DIR}/sdl2-${SDL2_VER}"
if [[ ! -f "${SDL2_DIR}/include/SDL.h" ]]; then
  echo "=== Fetching SDL2 ${SDL2_VER} headers for DXVK-Native Android cross-build ==="
  curl -fsSL "https://github.com/libsdl-org/SDL/releases/download/release-${SDL2_VER}/SDL2-${SDL2_VER}.tar.gz" -o "${DEPS_DIR}/SDL2.tar.gz"
  rm -rf "${SDL2_DIR}" && mkdir -p "${SDL2_DIR}"
  tar -xzf "${DEPS_DIR}/SDL2.tar.gz" -C "${SDL2_DIR}" --strip-components=1
fi
cat > "${SYSROOT}/lib/pkgconfig/sdl2.pc" <<EOF
prefix=${SDL2_DIR}
includedir=${SDL2_DIR}/include

Name: sdl2
Description: Simple DirectMedia Layer 2 (headers-only for DXVK-Native Android cross-build)
Version: ${SDL2_VER}
Cflags: -I${SDL2_DIR}/include
EOF
cp -f "${SYSROOT}/lib/pkgconfig/sdl2.pc" "${SYSROOT}/lib/pkgconfig/SDL2.pc"

export PKG_CONFIG_LIBDIR="${SYSROOT}/lib/pkgconfig"
export PKG_CONFIG_PATH="${SYSROOT}/lib/pkgconfig"

if [[ ! -d "${WORK_DIR}/dxvk" ]]; then
  git clone --depth 1 --branch "${DXVK_TAG}" --recurse-submodules "${DXVK_REPO}" "${WORK_DIR}/dxvk"
fi

# 1. Inject surfaceless Android HEADLESS WSI driver (DXVK_WSI_SNAP_HEADLESS) so DXVK
#    requires ZERO Vulkan surface extensions on Android offscreen VMVGA readback.
SNAP_WSI_DIR="${WORK_DIR}/dxvk/src/wsi/snap_headless"
mkdir -p "${SNAP_WSI_DIR}"
cat > "${SNAP_WSI_DIR}/wsi_platform_snap_headless.h" <<'EOF'
#pragma once

#include "../wsi_platform.h"

namespace dxvk::wsi {

  class SnapHeadlessWsiDriver : public WsiDriver {
  public:
    SnapHeadlessWsiDriver();
    ~SnapHeadlessWsiDriver() override;

    std::vector<const char *> getInstanceExtensions() override;
    HMONITOR getDefaultMonitor() override;
    HMONITOR enumMonitors(uint32_t index) override;
    HMONITOR enumMonitors(const LUID *adapterLUID[], uint32_t numLUIDs, uint32_t index) override;
    bool getDisplayName(HMONITOR hMonitor, WCHAR (&Name)[32]) override;
    bool getDesktopCoordinates(HMONITOR hMonitor, RECT *pRect) override;
    bool getDisplayMode(HMONITOR hMonitor, uint32_t ModeNumber, WsiMode *pMode) override;
    bool getCurrentDisplayMode(HMONITOR hMonitor, WsiMode *pMode) override;
    bool getDesktopDisplayMode(HMONITOR hMonitor, WsiMode *pMode) override;
    WsiEdidData getMonitorEdid(HMONITOR hMonitor) override;
    void getWindowSize(HWND hWindow, uint32_t *pWidth, uint32_t *pHeight) override;
    void resizeWindow(HWND hWindow, DxvkWindowState *pState, uint32_t Width, uint32_t Height) override;
    bool setWindowMode(HMONITOR hMonitor, HWND hWindow, DxvkWindowState *pState, const WsiMode &pMode) override;
    bool enterFullscreenMode(HMONITOR hMonitor, HWND hWindow, DxvkWindowState *pState, bool ModeSwitch) override;
    bool leaveFullscreenMode(HWND hWindow, DxvkWindowState *pState, bool restoreCoordinates) override;
    bool restoreDisplayMode() override;
    HMONITOR getWindowMonitor(HWND hWindow) override;
    bool isWindow(HWND hWindow) override;
    bool isMinimized(HWND hWindow) override;
    bool isOccluded(HWND hWindow) override;
    void updateFullscreenWindow(HMONITOR hMonitor, HWND hWindow, bool forceTopmost) override;
    VkResult createSurface(HWND hWindow, PFN_vkGetInstanceProcAddr pfnVkGetInstanceProcAddr, VkInstance instance, VkSurfaceKHR *pSurface) override;
  };

}
EOF

cat > "${SNAP_WSI_DIR}/wsi_platform_snap_headless.cpp" <<'EOF'
#include "wsi_platform_snap_headless.h"
#include "../../util/log/log.h"

#include <cstring>

namespace dxvk::wsi {

  static const char *kSnapHeadlessMarker = "DXVK_WSI_SNAP_HEADLESS";

  static WsiMode makeDefaultMode() {
    WsiMode mode = {};
    mode.width = 1280;
    mode.height = 800;
    mode.refreshRate = WsiRational { 60, 1 };
    mode.bitsPerPixel = 32;
    mode.interlaced = false;
    return mode;
  }

  SnapHeadlessWsiDriver::SnapHeadlessWsiDriver() {
    Logger::info(std::string("SnapVM Android WSI initialized: ") + kSnapHeadlessMarker);
  }

  SnapHeadlessWsiDriver::~SnapHeadlessWsiDriver() = default;

  std::vector<const char *> SnapHeadlessWsiDriver::getInstanceExtensions() {
    /* Surfaceless offscreen readback requires ZERO Vulkan WSI instance extensions */
    return {};
  }

  HMONITOR SnapHeadlessWsiDriver::getDefaultMonitor() {
    return reinterpret_cast<HMONITOR>(uintptr_t(1));
  }

  HMONITOR SnapHeadlessWsiDriver::enumMonitors(uint32_t index) {
    return index == 0 ? getDefaultMonitor() : nullptr;
  }

  HMONITOR SnapHeadlessWsiDriver::enumMonitors(const LUID *[], uint32_t, uint32_t index) {
    return enumMonitors(index);
  }

  bool SnapHeadlessWsiDriver::getDisplayName(HMONITOR hMonitor, WCHAR (&Name)[32]) {
    if (!hMonitor) return false;
    static const char kName[] = "\\\\.\\DISPLAY1";
    std::memset(Name, 0, sizeof(Name));
    for (size_t i = 0; i < sizeof(kName) - 1 && i < 31; i++) {
      Name[i] = static_cast<WCHAR>(kName[i]);
    }
    return true;
  }

  bool SnapHeadlessWsiDriver::getDesktopCoordinates(HMONITOR hMonitor, RECT *pRect) {
    if (!hMonitor || !pRect) return false;
    pRect->left = 0;
    pRect->top = 0;
    pRect->right = 1280;
    pRect->bottom = 800;
    return true;
  }

  bool SnapHeadlessWsiDriver::getDisplayMode(HMONITOR hMonitor, uint32_t ModeNumber, WsiMode *pMode) {
    if (!hMonitor || !pMode || ModeNumber > 0) return false;
    *pMode = makeDefaultMode();
    return true;
  }

  bool SnapHeadlessWsiDriver::getCurrentDisplayMode(HMONITOR hMonitor, WsiMode *pMode) {
    if (!hMonitor || !pMode) return false;
    *pMode = makeDefaultMode();
    return true;
  }

  bool SnapHeadlessWsiDriver::getDesktopDisplayMode(HMONITOR hMonitor, WsiMode *pMode) {
    return getCurrentDisplayMode(hMonitor, pMode);
  }

  WsiEdidData SnapHeadlessWsiDriver::getMonitorEdid(HMONITOR) {
    return {};
  }

  void SnapHeadlessWsiDriver::getWindowSize(HWND, uint32_t *pWidth, uint32_t *pHeight) {
    if (pWidth) *pWidth = 1280;
    if (pHeight) *pHeight = 800;
  }

  void SnapHeadlessWsiDriver::resizeWindow(HWND, DxvkWindowState *, uint32_t, uint32_t) {}

  bool SnapHeadlessWsiDriver::setWindowMode(HMONITOR, HWND, DxvkWindowState *, const WsiMode &) {
    return true;
  }

  bool SnapHeadlessWsiDriver::enterFullscreenMode(HMONITOR, HWND, DxvkWindowState *, bool) {
    return true;
  }

  bool SnapHeadlessWsiDriver::leaveFullscreenMode(HWND, DxvkWindowState *, bool) {
    return true;
  }

  bool SnapHeadlessWsiDriver::restoreDisplayMode() {
    return true;
  }

  HMONITOR SnapHeadlessWsiDriver::getWindowMonitor(HWND) {
    return getDefaultMonitor();
  }

  bool SnapHeadlessWsiDriver::isWindow(HWND hWindow) {
    return hWindow != nullptr;
  }

  bool SnapHeadlessWsiDriver::isMinimized(HWND) {
    return false;
  }

  bool SnapHeadlessWsiDriver::isOccluded(HWND) {
    return false;
  }

  void SnapHeadlessWsiDriver::updateFullscreenWindow(HMONITOR, HWND, bool) {}

  VkResult SnapHeadlessWsiDriver::createSurface(
      HWND, PFN_vkGetInstanceProcAddr, VkInstance, VkSurfaceKHR *pSurface) {
    if (pSurface) *pSurface = VK_NULL_HANDLE;
    return VK_ERROR_FEATURE_NOT_PRESENT;
  }

  WsiBootstrap SnapHeadlessWSI = {
    "HEADLESS",
    [](WsiDriver **driver) -> bool {
      *driver = new SnapHeadlessWsiDriver();
      return true;
    }
  };

}
EOF

# 2. Wire SnapHeadlessWSI into src/wsi/meson.build and src/wsi/wsi_platform.cpp,
#    enable d3d9.deferSurfaceCreation = true on Android, add Android/Adreno Vulkan filter
#    in src/vulkan/vulkan_loader.cpp, guard util_env.cpp, and patch sdl2 WSI fallback.
python3 - "${WORK_DIR}/dxvk" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])

# (a) src/wsi/meson.build: include snap_headless/wsi_platform_snap_headless.cpp
wsi_meson = root / "src/wsi/meson.build"
if wsi_meson.is_file():
    src = wsi_meson.read_text(encoding="utf-8")
    if "wsi_platform_snap_headless.cpp" not in src:
        anchor = "wsi_src = files("
        if anchor in src:
            out = src.replace(
                anchor,
                "wsi_src = files(\n  'snap_headless/wsi_platform_snap_headless.cpp',",
                1,
            )
            wsi_meson.write_text(out, encoding="utf-8")
            print("Patched src/wsi/meson.build to compile SnapHeadlessWsiDriver.")

# (b) src/wsi/wsi_platform.cpp: register SnapHeadlessWSI first on Android
wsi_plat = root / "src/wsi/wsi_platform.cpp"
if wsi_plat.is_file():
    src = wsi_plat.read_text(encoding="utf-8")
    if "SnapHeadlessWSI" not in src:
        out = src
        decl_anchor = "extern WsiBootstrap"
        if decl_anchor in out:
            out = out.replace(decl_anchor, "extern WsiBootstrap SnapHeadlessWSI;\n  " + decl_anchor, 1)
        else:
            out = out.replace(
                "namespace dxvk::wsi {",
                "namespace dxvk::wsi {\n  extern WsiBootstrap SnapHeadlessWSI;",
                1,
            )
        list_anchor = "static const std::array<WsiBootstrap *, "
        m = re.search(r"(static const std::array<WsiBootstrap \*,\s*\d+>\s*wsiBootstrap\s*=\s*\{\{?|static const WsiBootstrap \*\s*wsiBootstrap\[\]\s*=\s*\{)", out)
        if m:
            # Make it a plain array or insert &SnapHeadlessWSI cleanly
            out = re.sub(
                r"static const std::array<WsiBootstrap \*,\s*\d+>\s*wsiBootstrap\s*=\s*\{\{",
                "static const std::vector<WsiBootstrap *> wsiBootstrap = {\n    &SnapHeadlessWSI,",
                out,
                count=1,
            )
            out = out.replace("}};", "};", 1)
        else:
            # Generic fallback: register inside wsiDriver list
            m2 = re.search(r"(wsiDrivers\s*=\s*\{)", out)
            if m2:
                out = out.replace(m2.group(1), m2.group(1) + "\n    &SnapHeadlessWSI,", 1)
        if "#include <vector>" not in out:
            out = "#include <vector>\n" + out
        if "SnapHeadlessWSI" not in out:
            raise SystemExit("ERROR: Failed to register SnapHeadlessWSI in src/wsi/wsi_platform.cpp")
        wsi_plat.write_text(out, encoding="utf-8")
        print("Patched src/wsi/wsi_platform.cpp to register HEADLESS WSI driver.")

# (c) src/d3d9/d3d9_options.cpp: default deferSurfaceCreation = true on Android
d3d9_opt = root / "src/d3d9/d3d9_options.cpp"
if d3d9_opt.is_file():
    src = d3d9_opt.read_text(encoding="utf-8")
    if "SNAPVM_ANDROID_DEFER_SURFACE" not in src:
        old = 'this->deferSurfaceCreation            = config.getOption<bool>("d3d9.deferSurfaceCreation",           false);'
        if old in src:
            new = '/* SNAPVM_ANDROID_DEFER_SURFACE */\n#ifdef __ANDROID__\n    this->deferSurfaceCreation            = config.getOption<bool>("d3d9.deferSurfaceCreation",           true);\n#else\n    this->deferSurfaceCreation            = config.getOption<bool>("d3d9.deferSurfaceCreation",           false);\n#endif'
            d3d9_opt.write_text(src.replace(old, new, 1), encoding="utf-8")
            print("Patched src/d3d9/d3d9_options.cpp: deferSurfaceCreation=true on Android.")
        else:
            out = re.sub(
                r'(deferSurfaceCreation\s*=\s*config\.getOption<bool>\("d3d9\.deferSurfaceCreation",\s*)false(\);)',
                r'/* SNAPVM_ANDROID_DEFER_SURFACE */ \1true\2',
                src,
                count=1,
            )
            if out != src:
                d3d9_opt.write_text(out, encoding="utf-8")
                print("Patched src/d3d9/d3d9_options.cpp via regex: deferSurfaceCreation=true.")

# (d) src/vulkan/vulkan_loader.cpp: Android/Adreno SnapVM Vulkan Filter
vk_loader = root / "src/vulkan/vulkan_loader.cpp"
if vk_loader.is_file():
    src = vk_loader.read_text(encoding="utf-8")
    if "SnapVM Vulkan Filter" not in src:
        out = src
        # Ensure Android loads unversioned libvulkan.so with /system/lib64/libvulkan.so fallback
        if '"libvulkan.so.1"' in out:
            out = out.replace(
                '"libvulkan.so.1"',
                '"libvulkan.so"',
            )
        filter_code = '''
/* SnapVM Vulkan Filter — Android / Qualcomm Adreno compatibility wrapper */
#if defined(__ANDROID__)
#include <algorithm>
#include <cstring>
#include <vector>

namespace snapvm_vk_filter {
  static PFN_vkEnumerateDeviceExtensionProperties g_realEnumDevExt = nullptr;
  static PFN_vkCreateDevice g_realCreateDevice = nullptr;
  static PFN_vkGetPhysicalDeviceProperties g_realGetPhysProps = nullptr;
  static PFN_vkGetPhysicalDeviceFeatures g_realGetPhysFeats = nullptr;
  static PFN_vkGetPhysicalDeviceFeatures2 g_realGetPhysFeats2 = nullptr;

  static bool isBlockedExtension(const char *name, uint32_t vendorId) {
    if (!name) return false;
    if (std::strcmp(name, "VK_EXT_hdr_metadata") == 0) return true;
    if (std::strcmp(name, "VK_EXT_swapchain_maintenance1") == 0) return true;
    if (std::strcmp(name, "VK_EXT_graphics_pipeline_library") == 0) return true;
    if (vendorId == 0x5143u && std::strcmp(name, "VK_KHR_shader_float_controls") == 0) return true;
    return false;
  }

  static void maskBoolArray(VkBool32 *req, const VkBool32 *sup, size_t count) {
    for (size_t i = 0; i < count; i++) {
      if (req[i] && !sup[i]) req[i] = VK_FALSE;
    }
  }

  static VKAPI_ATTR VkResult VKAPI_CALL hookedEnumDevExt(
      VkPhysicalDevice phys, const char *layer, uint32_t *pCount, VkExtensionProperties *pProps) {
    if (!g_realEnumDevExt) return VK_ERROR_INITIALIZATION_FAILED;
    uint32_t vendorId = 0;
    if (g_realGetPhysProps) {
      VkPhysicalDeviceProperties props = {};
      g_realGetPhysProps(phys, &props);
      vendorId = props.vendorID;
    }
    uint32_t rawCount = 0;
    VkResult res = g_realEnumDevExt(phys, layer, &rawCount, nullptr);
    if (res != VK_SUCCESS) return res;
    std::vector<VkExtensionProperties> raw(rawCount);
    if (rawCount > 0) {
      res = g_realEnumDevExt(phys, layer, &rawCount, raw.data());
      if (res != VK_SUCCESS && res != VK_INCOMPLETE) return res;
    }
    std::vector<VkExtensionProperties> filtered;
    filtered.reserve(raw.size());
    for (const auto &ext : raw) {
      if (!isBlockedExtension(ext.extensionName, vendorId)) {
        filtered.push_back(ext);
      }
    }
    if (!pProps) {
      *pCount = static_cast<uint32_t>(filtered.size());
      return VK_SUCCESS;
    }
    uint32_t toCopy = std::min(*pCount, static_cast<uint32_t>(filtered.size()));
    for (uint32_t i = 0; i < toCopy; i++) pProps[i] = filtered[i];
    *pCount = toCopy;
    return toCopy < filtered.size() ? VK_INCOMPLETE : VK_SUCCESS;
  }

  static VKAPI_ATTR VkResult VKAPI_CALL hookedCreateDevice(
      VkPhysicalDevice phys, const VkDeviceCreateInfo *pCreateInfo,
      const VkAllocationCallbacks *pAlloc, VkDevice *pDevice) {
    if (!g_realCreateDevice || !pCreateInfo) return VK_ERROR_INITIALIZATION_FAILED;
    uint32_t vendorId = 0;
    if (g_realGetPhysProps) {
      VkPhysicalDeviceProperties props = {};
      g_realGetPhysProps(phys, &props);
      vendorId = props.vendorID;
    }
    VkDeviceCreateInfo mod = *pCreateInfo;
    std::vector<const char *> keptExts;
    for (uint32_t i = 0; i < pCreateInfo->enabledExtensionCount; i++) {
      const char *ext = pCreateInfo->ppEnabledExtensionNames[i];
      if (!isBlockedExtension(ext, vendorId)) keptExts.push_back(ext);
    }
    mod.enabledExtensionCount = static_cast<uint32_t>(keptExts.size());
    mod.ppEnabledExtensionNames = keptExts.empty() ? nullptr : keptExts.data();

    VkPhysicalDeviceFeatures modFeats = {};
    if (pCreateInfo->pEnabledFeatures && g_realGetPhysFeats) {
      VkPhysicalDeviceFeatures sup = {};
      g_realGetPhysFeats(phys, &sup);
      modFeats = *pCreateInfo->pEnabledFeatures;
      maskBoolArray(reinterpret_cast<VkBool32 *>(&modFeats),
                    reinterpret_cast<const VkBool32 *>(&sup),
                    sizeof(VkPhysicalDeviceFeatures) / sizeof(VkBool32));
      mod.pEnabledFeatures = &modFeats;
    }

    if (g_realGetPhysFeats2 && pCreateInfo->pNext) {
      VkPhysicalDeviceVulkan11Features sup11 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES };
      VkPhysicalDeviceVulkan12Features sup12 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES };
      VkPhysicalDeviceVulkan13Features sup13 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES };
      VkPhysicalDeviceFeatures2 sup2 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2 };
      sup2.pNext = &sup11; sup11.pNext = &sup12; sup12.pNext = &sup13;
      g_realGetPhysFeats2(phys, &sup2);
      for (auto *node = const_cast<VkBaseOutStructure *>(reinterpret_cast<const VkBaseOutStructure *>(pCreateInfo->pNext));
           node != nullptr; node = node->pNext) {
        if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2) {
          auto *req2 = reinterpret_cast<VkPhysicalDeviceFeatures2 *>(node);
          maskBoolArray(reinterpret_cast<VkBool32 *>(&req2->features),
                        reinterpret_cast<const VkBool32 *>(&sup2.features),
                        sizeof(VkPhysicalDeviceFeatures) / sizeof(VkBool32));
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES) {
          auto *req11 = reinterpret_cast<VkPhysicalDeviceVulkan11Features *>(node);
          maskBoolArray(&req11->storageBuffer16BitAccess, &sup11.storageBuffer16BitAccess,
                        (sizeof(sup11) - offsetof(VkPhysicalDeviceVulkan11Features, storageBuffer16BitAccess)) / sizeof(VkBool32));
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES) {
          auto *req12 = reinterpret_cast<VkPhysicalDeviceVulkan12Features *>(node);
          maskBoolArray(&req12->samplerMirrorClampToEdge, &sup12.samplerMirrorClampToEdge,
                        (sizeof(sup12) - offsetof(VkPhysicalDeviceVulkan12Features, samplerMirrorClampToEdge)) / sizeof(VkBool32));
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES) {
          auto *req13 = reinterpret_cast<VkPhysicalDeviceVulkan13Features *>(node);
          maskBoolArray(&req13->robustImageAccess, &sup13.robustImageAccess,
                        (sizeof(sup13) - offsetof(VkPhysicalDeviceVulkan13Features, robustImageAccess)) / sizeof(VkBool32));
        }
      }
    }
    return g_realCreateDevice(phys, &mod, pAlloc, pDevice);
  }

  static PFN_vkVoidFunction intercept(VkInstance inst, const char *name, PFN_vkVoidFunction fn) {
    if (!fn || !name) return fn;
    if (std::strcmp(name, "vkEnumerateDeviceExtensionProperties") == 0) {
      g_realEnumDevExt = reinterpret_cast<PFN_vkEnumerateDeviceExtensionProperties>(fn);
      return reinterpret_cast<PFN_vkVoidFunction>(hookedEnumDevExt);
    }
    if (std::strcmp(name, "vkCreateDevice") == 0) {
      g_realCreateDevice = reinterpret_cast<PFN_vkCreateDevice>(fn);
      return reinterpret_cast<PFN_vkVoidFunction>(hookedCreateDevice);
    }
    if (std::strcmp(name, "vkGetPhysicalDeviceProperties") == 0) {
      g_realGetPhysProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(fn);
    } else if (std::strcmp(name, "vkGetPhysicalDeviceFeatures") == 0) {
      g_realGetPhysFeats = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures>(fn);
    } else if (std::strcmp(name, "vkGetPhysicalDeviceFeatures2") == 0) {
      g_realGetPhysFeats2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(fn);
    }
    (void)inst;
    return fn;
  }
}
#endif
'''
        out = out.replace("namespace dxvk::vk {", filter_code + "\nnamespace dxvk::vk {", 1)
        old_sym = "return m_getInstanceProcAddr(m_instance, name);"
        new_sym = """PFN_vkVoidFunction fn = m_getInstanceProcAddr(m_instance, name);
#if defined(__ANDROID__)
    fn = snapvm_vk_filter::intercept(m_instance, name, fn);
#endif
    return fn;"""
        if old_sym in out:
            out = out.replace(old_sym, new_sym, 1)
        # Fallback to /system/lib64/libvulkan.so if dlopen("libvulkan.so") fails
        old_dl = 'dlopen("libvulkan.so", RTLD_NOW)'
        if old_dl in out:
            out = out.replace(
                old_dl,
                '(dlopen("libvulkan.so", RTLD_NOW) ?: dlopen("/system/lib64/libvulkan.so", RTLD_NOW))',
                1,
            )
        vk_loader.write_text(out, encoding="utf-8")
        print("Patched src/vulkan/vulkan_loader.cpp with Android/Adreno SnapVM Vulkan Filter.")

# (e) src/util/util_env.cpp: guard create_directories against non-writable Android paths
util_env = root / "src/util/util_env.cpp"
if util_env.is_file():
    src = util_env.read_text(encoding="utf-8")
    if "SNAPVM_SAFE_CREATE_DIRS" not in src and "std::filesystem::create_directories" in src:
        out = src.replace(
            "return std::filesystem::create_directories(path);",
            "/* SNAPVM_SAFE_CREATE_DIRS */\n    std::error_code ec;\n    return std::filesystem::create_directories(path, ec) || std::filesystem::exists(path, ec);",
            1,
        )
        if out != src:
            util_env.write_text(out, encoding="utf-8")
            print("Patched src/util/util_env.cpp with non-throwing create_directories.")

# (f) src/wsi/sdl2/wsi_platform_sdl2.cpp: keep Android host-process WSI resolution fallback
wsi_sdl2 = root / "src/wsi/sdl2/wsi_platform_sdl2.cpp"
if wsi_sdl2.is_file():
    src = wsi_sdl2.read_text(encoding="utf-8")
    if "SNAPVM_ANDROID_HOST_WSI_PATCH" not in src:
        out = src
        if "#include <dlfcn.h>" not in out:
            out = out.replace(
                "#include <SDL_vulkan.h>",
                "#include <SDL_vulkan.h>\n#if defined(__ANDROID__)\n#include <dlfcn.h>\n#endif",
                1,
            )
        old_load = '''    libsdl = LoadLibraryA( // FIXME: Get soname as string from meson
#if defined(_WIN32)
        "SDL2.dll"
#elif defined(__APPLE__)
        "libSDL2-2.0.0.dylib"
#else
        "libSDL2-2.0.so.0"
#endif
      );'''
        new_load = '''    /* SNAPVM_ANDROID_HOST_WSI_PATCH */
#if defined(__ANDROID__)
    libsdl = reinterpret_cast<HMODULE>(dlopen(nullptr, RTLD_NOW));
    if (libsdl != nullptr && dlsym(libsdl, "SDL_Vulkan_CreateSurface") == nullptr) {
      dlclose(libsdl);
      libsdl = nullptr;
    }
    if (libsdl == nullptr) {
      libsdl = LoadLibraryA("libSDL2-2.0.so.0");
    }
#else
    libsdl = LoadLibraryA( // FIXME: Get soname as string from meson
#if defined(_WIN32)
        "SDL2.dll"
#elif defined(__APPLE__)
        "libSDL2-2.0.0.dylib"
#else
        "libSDL2-2.0.so.0"
#endif
      );
#endif'''
        if old_load in out:
            out = out.replace(old_load, new_load, 1)
            wsi_sdl2.write_text(out, encoding="utf-8")
            print("Patched src/wsi/sdl2/wsi_platform_sdl2.cpp for Android host-process WSI fallback.")
PY

MESON_OPTS_FILE="${WORK_DIR}/dxvk/meson_options.txt"
WSI_ARGS=()
if [[ -f "${MESON_OPTS_FILE}" ]] && grep -q "'native_sdl2'" "${MESON_OPTS_FILE}"; then
  echo "Detected modern doitsujin/dxvk per-backend WSI options in meson_options.txt (mode=${DXVK_WSI_MODE})."
  for opt in native_sdl2 native_sdl3 native_glfw native_xcb native_wayland; do
    if grep -q "'${opt}'" "${MESON_OPTS_FILE}"; then
      if [[ "${DXVK_WSI_MODE}" == "sdl2" && "${opt}" == "native_sdl2" ]]; then
        WSI_ARGS+=("-D${opt}=enabled")
      else
        WSI_ARGS+=("-D${opt}=disabled")
      fi
    fi
  done
elif [[ -f "${MESON_OPTS_FILE}" ]] && grep -q "'dxvk_native_wsi'" "${MESON_OPTS_FILE}"; then
  echo "Detected legacy dxvk_native_wsi option in meson_options.txt (mode=${DXVK_WSI_MODE})."
  if [[ "${DXVK_WSI_MODE}" == "headless" ]]; then
    WSI_ARGS+=("-Ddxvk_native_wsi=headless")
  else
    WSI_ARGS+=("-Ddxvk_native_wsi=sdl2")
  fi
fi

BUILD_DIR="${WORK_DIR}/build-arm64"
rm -rf "${BUILD_DIR}"

meson setup "${BUILD_DIR}" "${WORK_DIR}/dxvk" \
  --cross-file "${CROSS_FILE}" \
  --buildtype=release \
  -Denable_d3d8=false \
  -Denable_d3d9=true \
  -Denable_d3d10=false \
  -Denable_d3d11=true \
  -Denable_dxgi="${ENABLE_DXGI}" \
  "${WSI_ARGS[@]}"

ninja -C "${BUILD_DIR}" -j"$(nproc)"

STRIP="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
copy_deref_so() {
  local src_dir="$1"
  local base_name="$2"
  local dst="${OUTPUT_DIR}/${base_name}"
  local src="${src_dir}/${base_name}"
  if [[ ! -e "${src}" ]]; then
    src="$(find "${src_dir}" -maxdepth 1 -name "${base_name}*" -type f | sort | head -n 1 || true)"
  fi
  if [[ -z "${src}" || ! -e "${src}" ]]; then
    echo "ERROR: Expected built artifact ${base_name} not found in ${src_dir}" >&2
    exit 1
  fi
  cp -Lf "${src}" "${dst}"
  if [[ -x "${STRIP}" ]]; then
    "${STRIP}" --strip-unneeded "${dst}" || true
  fi
}

OUT_SOS=("${OUTPUT_DIR}/libdxvk_d3d9.so" "${OUTPUT_DIR}/libdxvk_d3d11.so")
copy_deref_so "${BUILD_DIR}/src/d3d9" "libdxvk_d3d9.so"
copy_deref_so "${BUILD_DIR}/src/d3d11" "libdxvk_d3d11.so"
if [[ "${ENABLE_DXGI}" == "true" ]]; then
  copy_deref_so "${BUILD_DIR}/src/dxgi" "libdxvk_dxgi.so"
  OUT_SOS+=("${OUTPUT_DIR}/libdxvk_dxgi.so")
fi

# Verify 16 KB ELF PT_LOAD alignment and surfaceless HEADLESS + Vulkan Filter markers
python3 - "${OUT_SOS[@]}" <<'PY'
import os, struct, sys
for p in sys.argv[1:]:
    if not os.path.exists(p):
        raise SystemExit(f"Missing expected artifact: {p}")
    with open(p, "rb") as f:
        data = f.read()
    hdr = data[:64]
    assert hdr[:4] == b"\x7fELF" and hdr[4] == 2, f"{p}: not ELF64"
    e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
    for i in range(e_phnum):
        ph = data[e_phoff + i * e_phentsize : e_phoff + (i + 1) * e_phentsize]
        p_type = struct.unpack_from("<I", ph, 0)[0]
        p_align = struct.unpack_from("<Q", ph, 48)[0]
        if p_type == 1:
            assert p_align >= 0x4000, f"{p}: PT_LOAD[{i}] align 0x{p_align:x} < 0x4000"
    assert b"DXVK_WSI_SNAP_HEADLESS" in data, f"{p}: missing DXVK_WSI_SNAP_HEADLESS"
    assert b"SnapVM Vulkan Filter" in data, f"{p}: missing SnapVM Vulkan Filter"
    print(f"OK 16KB aligned + HEADLESS WSI + Adreno Vulkan Filter: {p} ({len(data)} bytes)")
PY
