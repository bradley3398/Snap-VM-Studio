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
ENABLE_D3D10="${ENABLE_D3D10:-true}"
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

  private:
    uint32_t mWidth = 1280;
    uint32_t mHeight = 720;
  };

}
EOF

cat > "${SNAP_WSI_DIR}/wsi_platform_snap_headless.cpp" <<'EOF'
#include "wsi_platform_snap_headless.h"
#include "../../util/log/log.h"

#include <cstdlib>
#include <cstring>
#include <string>
#if defined(__ANDROID__)
#include <dlfcn.h>
#endif

namespace dxvk::wsi {

  static const char *kSnapHeadlessMarker = "DXVK_WSI_SNAP_HEADLESS";

  static uint32_t readEnvUint(const char *name, uint32_t fallback, uint32_t minVal, uint32_t maxVal) {
    const char *raw = std::getenv(name);
    if (!raw || !*raw) return fallback;
    char *endp = nullptr;
    unsigned long val = std::strtoul(raw, &endp, 10);
    if (endp == raw || val < minVal || val > maxVal) return fallback;
    return static_cast<uint32_t>(val);
  }

  static uint32_t defaultHeadlessWidth() {
    static uint32_t w = readEnvUint("SNAPVM_DXVK_DEFAULT_W", 1280, 320, 7680);
    return w;
  }

  static uint32_t defaultHeadlessHeight() {
    static uint32_t h = readEnvUint("SNAPVM_DXVK_DEFAULT_H", 720, 240, 4320);
    return h;
  }

  static uint32_t defaultHeadlessHz() {
    static uint32_t hz = readEnvUint("SNAPVM_DXVK_DEFAULT_HZ", 60, 24, 240);
    return hz;
  }

#if defined(__ANDROID__)
  using FnHostGetWindowSize = void (*)(void *window, int *width, int *height);
  using FnHostSetWindowSize = void (*)(void *window, int width, int height);

  static FnHostGetWindowSize resolveHostGetWindowSize() {
    static bool probed = false;
    static FnHostGetWindowSize fn = nullptr;
    if (!probed) {
      probed = true;
      fn = reinterpret_cast<FnHostGetWindowSize>(dlsym(RTLD_DEFAULT, "SDL_GetWindowSize"));
    }
    return fn;
  }

  static FnHostSetWindowSize resolveHostSetWindowSize() {
    static bool probed = false;
    static FnHostSetWindowSize fn = nullptr;
    if (!probed) {
      probed = true;
      fn = reinterpret_cast<FnHostSetWindowSize>(dlsym(RTLD_DEFAULT, "SDL_SetWindowSize"));
    }
    return fn;
  }
#endif

  static WsiMode makeMode(uint32_t w, uint32_t h) {
    WsiMode mode = {};
    mode.width = w > 0 ? w : defaultHeadlessWidth();
    mode.height = h > 0 ? h : defaultHeadlessHeight();
    mode.refreshRate = WsiRational { defaultHeadlessHz(), 1 };
    mode.bitsPerPixel = 32;
    mode.interlaced = false;
    return mode;
  }

  SnapHeadlessWsiDriver::SnapHeadlessWsiDriver() {
    mWidth = defaultHeadlessWidth();
    mHeight = defaultHeadlessHeight();
    Logger::info(
        std::string("SnapVM Android WSI initialized: ") + kSnapHeadlessMarker +
        " (default " + std::to_string(mWidth) + "x" + std::to_string(mHeight) +
        "@" + std::to_string(defaultHeadlessHz()) + "Hz)");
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
    pRect->right = static_cast<LONG>(mWidth);
    pRect->bottom = static_cast<LONG>(mHeight);
    return true;
  }

  bool SnapHeadlessWsiDriver::getDisplayMode(HMONITOR hMonitor, uint32_t ModeNumber, WsiMode *pMode) {
    if (!hMonitor || !pMode) return false;
    struct ModeEntry { uint32_t w; uint32_t h; };
    static const ModeEntry kModes[] = {
      { 1280, 720 },
      { 1280, 800 },
      { 1024, 768 },
      { 800, 600 },
      { 640, 480 },
      { 1600, 900 },
      { 1920, 1080 },
    };
    if (ModeNumber >= sizeof(kModes) / sizeof(kModes[0])) return false;
    *pMode = makeMode(kModes[ModeNumber].w, kModes[ModeNumber].h);
    return true;
  }

  bool SnapHeadlessWsiDriver::getCurrentDisplayMode(HMONITOR hMonitor, WsiMode *pMode) {
    if (!hMonitor || !pMode) return false;
    *pMode = makeMode(mWidth, mHeight);
    return true;
  }

  bool SnapHeadlessWsiDriver::getDesktopDisplayMode(HMONITOR hMonitor, WsiMode *pMode) {
    return getCurrentDisplayMode(hMonitor, pMode);
  }

  WsiEdidData SnapHeadlessWsiDriver::getMonitorEdid(HMONITOR) {
    return {};
  }

  void SnapHeadlessWsiDriver::getWindowSize(HWND hWindow, uint32_t *pWidth, uint32_t *pHeight) {
#if defined(__ANDROID__)
    if (hWindow != nullptr) {
      if (auto fn = resolveHostGetWindowSize()) {
        int hw = 0, hh = 0;
        fn(reinterpret_cast<void *>(hWindow), &hw, &hh);
        if (hw > 0 && hh > 0) {
          mWidth = static_cast<uint32_t>(hw);
          mHeight = static_cast<uint32_t>(hh);
        }
      }
    }
#else
    (void)hWindow;
#endif
    if (pWidth) *pWidth = mWidth;
    if (pHeight) *pHeight = mHeight;
  }

  void SnapHeadlessWsiDriver::resizeWindow(HWND hWindow, DxvkWindowState *, uint32_t Width, uint32_t Height) {
    if (Width > 0 && Height > 0 && (Width != mWidth || Height != mHeight)) {
      Logger::info(
          std::string("SnapVM HEADLESS WSI resizeWindow: ") +
          std::to_string(mWidth) + "x" + std::to_string(mHeight) +
          " -> " + std::to_string(Width) + "x" + std::to_string(Height));
      mWidth = Width;
      mHeight = Height;
#if defined(__ANDROID__)
      if (hWindow != nullptr) {
        if (auto fn = resolveHostSetWindowSize()) {
          fn(reinterpret_cast<void *>(hWindow), static_cast<int>(Width), static_cast<int>(Height));
        }
      }
#else
      (void)hWindow;
#endif
    }
  }

  bool SnapHeadlessWsiDriver::setWindowMode(HMONITOR, HWND hWindow, DxvkWindowState *, const WsiMode &pMode) {
    if (pMode.width > 0 && pMode.height > 0 && (pMode.width != mWidth || pMode.height != mHeight)) {
      Logger::info(
          std::string("SnapVM HEADLESS WSI setWindowMode: ") +
          std::to_string(mWidth) + "x" + std::to_string(mHeight) +
          " -> " + std::to_string(pMode.width) + "x" + std::to_string(pMode.height));
      mWidth = pMode.width;
      mHeight = pMode.height;
#if defined(__ANDROID__)
      if (hWindow != nullptr) {
        if (auto fn = resolveHostSetWindowSize()) {
          fn(reinterpret_cast<void *>(hWindow), static_cast<int>(pMode.width), static_cast<int>(pMode.height));
        }
      }
#else
      (void)hWindow;
#endif
    }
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

  bool SnapHeadlessWsiDriver::isWindow(HWND) {
    return true;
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
    static bool loggedOnce = false;
    if (!loggedOnce) {
      loggedOnce = true;
      Logger::warn(
          "SnapVM HEADLESS WSI createSurface invoked without Vulkan surface extension -> returning VkResult=" +
          std::to_string(static_cast<int>(VK_ERROR_EXTENSION_NOT_PRESENT)));
    }
    if (pSurface) *pSurface = VK_NULL_HANDLE;
    return VK_ERROR_EXTENSION_NOT_PRESENT;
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
#     Upstream dxvk v2.6.1 uses `wsi_src = [` (list literal, NOT `files(`) and unconditionally
#     requires `dep_displayinfo`; handle both cleanly and assert the file is registered.
wsi_meson = root / "src/wsi/meson.build"
if not wsi_meson.is_file():
    raise SystemExit("ERROR: Missing src/wsi/meson.build")
src = wsi_meson.read_text(encoding="utf-8")
out = src
if "wsi_platform_snap_headless.cpp" not in out:
    if "wsi_src = [" in out:
        out = out.replace(
            "wsi_src = [",
            "wsi_src = [\n  'snap_headless/wsi_platform_snap_headless.cpp',",
            1,
        )
    elif "wsi_src = files(" in out:
        out = out.replace(
            "wsi_src = files(",
            "wsi_src = files(\n  'snap_headless/wsi_platform_snap_headless.cpp',",
            1,
        )
    else:
        raise SystemExit("ERROR: Could not locate wsi_src in src/wsi/meson.build")
if "wsi_deps = [ dep_displayinfo ]" in out:
    out = out.replace(
        "wsi_deps = [ dep_displayinfo ]",
        "wsi_deps = []\nif dep_displayinfo.found()\n  wsi_deps += [ dep_displayinfo ]\nendif",
        1,
    )
if "snap_headless/wsi_platform_snap_headless.cpp" not in out:
    raise SystemExit("ERROR: Failed to register SnapHeadlessWsiDriver in src/wsi/meson.build")
wsi_meson.write_text(out, encoding="utf-8")
print("Patched src/wsi/meson.build to compile SnapHeadlessWsiDriver.")

# (b) src/wsi/wsi_platform.cpp: register &SnapHeadlessWSI in wsiBootstrap[] and default
#     DXVK_WSI_DRIVER to "HEADLESS" on Android when unset (matching QubeVM).
wsi_plat = root / "src/wsi/wsi_platform.cpp"
if not wsi_plat.is_file():
    raise SystemExit("ERROR: Missing src/wsi/wsi_platform.cpp")
src = wsi_plat.read_text(encoding="utf-8")
out = src
if "extern WsiBootstrap SnapHeadlessWSI;" not in out:
    out = out.replace(
        "#include \"../util/util_error.h\"",
        "#include \"../util/util_error.h\"\n#if defined(__ANDROID__)\n#include <cstdio>\n#include <dlfcn.h>\n#include \"../util/log/log.h\"\n#endif",
        1,
    )
    out = out.replace(
        "namespace dxvk::wsi {",
        "namespace dxvk::wsi {\n  extern WsiBootstrap SnapHeadlessWSI;\n#if defined(__ANDROID__)\n  static const char *s_snapvmChosenWsi = \"none\";\n#endif",
        1,
    )
if "&SnapHeadlessWSI" not in out:
    replaced = False
    if "static const WsiBootstrap *wsiBootstrap[] = {" in out:
        out = out.replace(
            "static const WsiBootstrap *wsiBootstrap[] = {",
            "static const WsiBootstrap *wsiBootstrap[] = {\n    &SnapHeadlessWSI,",
            1,
        )
        replaced = True
    elif re.search(r"static const std::array<WsiBootstrap \*,\s*\d+>\s*wsiBootstrap\s*=\s*\{\{", out):
        out = re.sub(
            r"static const std::array<WsiBootstrap \*,\s*\d+>\s*wsiBootstrap\s*=\s*\{\{",
            "static const std::vector<WsiBootstrap *> wsiBootstrap = {\n    &SnapHeadlessWSI,",
            out,
            count=1,
        )
        out = out.replace("}};", "};", 1)
        if "#include <vector>" not in out:
            out = "#include <vector>\n" + out
        replaced = True
    if not replaced:
        raise SystemExit("ERROR: Failed to insert &SnapHeadlessWSI into wsiBootstrap[] in src/wsi/wsi_platform.cpp")
if 'throw DxvkError("DXVK_WSI_DRIVER environment variable unset");' in out and "SNAPVM_ANDROID_WSI_DEFAULT" not in out:
    out = out.replace(
        'throw DxvkError("DXVK_WSI_DRIVER environment variable unset");',
        '/* SNAPVM_ANDROID_WSI_DEFAULT */\n#if defined(__ANDROID__)\n        hint = "HEADLESS";\n#else\n        throw DxvkError("DXVK_WSI_DRIVER environment variable unset");\n#endif',
        1,
    )
old_wsi_loop = '''    bool success = false;
    for (const WsiBootstrap *b : wsiBootstrap) {
      if (hint == b->name && b->createDriver(&s_driver)) {
        success = true;
        break;
      }
    }

    if (!success)
      throw DxvkError("Failed to initialize WSI.");'''
new_wsi_loop = '''    bool success = false;
    const char *chosenName = "none";
    for (const WsiBootstrap *b : wsiBootstrap) {
      if (hint == b->name && b->createDriver(&s_driver)) {
        success = true;
        chosenName = b->name.c_str();
        break;
      }
    }
#if defined(__ANDROID__)
    s_snapvmChosenWsi = chosenName;
    int hasSdl2Compiled = 0;
#if defined(DXVK_WSI_SDL2)
    hasSdl2Compiled = 1;
#endif
    int hasGetExtsSym = 0;
    int hasCreateSurfSym = 0;
    void *hostHandle = dlopen(nullptr, RTLD_NOW);
    if (hostHandle != nullptr) {
      hasGetExtsSym = dlsym(hostHandle, "SDL_Vulkan_GetInstanceExtensions") != nullptr ? 1 : 0;
      hasCreateSurfSym = dlsym(hostHandle, "SDL_Vulkan_CreateSurface") != nullptr ? 1 : 0;
      dlclose(hostHandle);
    }
    char wsiMsg[256];
    std::snprintf(
        wsiMsg, sizeof(wsiMsg),
        "[SNAPVM-VMVGA-WSI] init hint=%s chosen=%s sdl2Compiled=%d sdlGetExtsSym=%d sdlCreateSurfSym=%d",
        hint.c_str(), chosenName, hasSdl2Compiled, hasGetExtsSym, hasCreateSurfSym);
    std::fprintf(stderr, "%s\\n", wsiMsg);
    if (success) {
      Logger::info(wsiMsg);
    } else {
      Logger::warn(wsiMsg);
    }
#endif
    if (!success)
      throw DxvkError("Failed to initialize WSI.");'''
if old_wsi_loop in out and "[SNAPVM-VMVGA-WSI] init hint=" not in out:
    out = out.replace(old_wsi_loop, new_wsi_loop, 1)
old_get_inst_exts = '''  std::vector<const char *> getInstanceExtensions() {
    return s_driver->getInstanceExtensions();
  }'''
new_get_inst_exts = '''  std::vector<const char *> getInstanceExtensions() {
    auto exts = s_driver->getInstanceExtensions();
#if defined(__ANDROID__)
    static bool loggedExts = false;
    if (!loggedExts) {
      loggedExts = true;
      std::string joined;
      for (size_t i = 0; i < exts.size(); i++) {
        if (i > 0) joined += ", ";
        joined += exts[i] ? exts[i] : "<null>";
      }
      std::string msg = std::string("[SNAPVM-VMVGA-WSI] getInstanceExtensions driver=") +
          s_snapvmChosenWsi + " count=" + std::to_string(exts.size()) + " exts=[" + joined + "]";
      std::fprintf(stderr, "%s\\n", msg.c_str());
      Logger::info(msg);
    }
#endif
    return exts;
  }'''
if old_get_inst_exts in out and "[SNAPVM-VMVGA-WSI] getInstanceExtensions driver=" not in out:
    out = out.replace(old_get_inst_exts, new_get_inst_exts, 1)
if "&SnapHeadlessWSI" not in out or 'hint = "HEADLESS";' not in out:
    raise SystemExit("ERROR: src/wsi/wsi_platform.cpp missing &SnapHeadlessWSI or Android HEADLESS default")
if "[SNAPVM-VMVGA-WSI] init hint=" not in out or "[SNAPVM-VMVGA-WSI] getInstanceExtensions driver=" not in out:
    raise SystemExit("ERROR: src/wsi/wsi_platform.cpp missing [SNAPVM-VMVGA-WSI] init/extension logging")
wsi_plat.write_text(out, encoding="utf-8")
print("Patched src/wsi/wsi_platform.cpp to register HEADLESS WSI driver, Android default & WSI diagnostics.")

# (c) src/d3d9/d3d9_options.cpp: default deferSurfaceCreation = true on Android
d3d9_opt = root / "src/d3d9/d3d9_options.cpp"
if not d3d9_opt.is_file():
    raise SystemExit("ERROR: Missing src/d3d9/d3d9_options.cpp")
src = d3d9_opt.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_DEFER_SURFACE" not in src:
    pat = r'(this->deferSurfaceCreation\s*=\s*config\.getOption<bool>\s*\("d3d9\.deferSurfaceCreation",\s*)false(\s*\);)'
    m = re.search(pat, src)
    if not m:
        raise SystemExit("ERROR: Could not locate d3d9.deferSurfaceCreation in src/d3d9/d3d9_options.cpp")
    repl = (
        "/* SNAPVM_ANDROID_DEFER_SURFACE */\n"
        "#ifdef __ANDROID__\n"
        f"    {m.group(1)}true{m.group(2)}\n"
        "#else\n"
        f"    {m.group(1)}false{m.group(2)}\n"
        "#endif"
    )
    out = src[:m.start()] + repl + src[m.end():]
    d3d9_opt.write_text(out, encoding="utf-8")
    print("Patched src/d3d9/d3d9_options.cpp: deferSurfaceCreation=true on Android.")

# (c2) src/dxvk/dxvk_extensions.h: on Android, make khrSwapchain and khrSurface Optional
#      (never Required) so surfaceless HEADLESS WSI runs cleanly without VK_KHR_swapchain,
#      while opt-in SDL2/AImageReader 3D-AHB presentation (SNAPVM_VMVGA_D3D9_AHB_PRESENT=1)
#      can create a live VkSwapchainKHR backed by VK_KHR_android_surface.
dxvk_ext_h = root / "src/dxvk/dxvk_extensions.h"
if not dxvk_ext_h.is_file():
    raise SystemExit("ERROR: Missing src/dxvk/dxvk_extensions.h")
src = dxvk_ext_h.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_HEADLESS_EXTS" not in src:
    out = src
    pat_swap = r'(DxvkExt\s+khrSwapchain\s*=\s*\{\s*VK_KHR_SWAPCHAIN_EXTENSION_NAME,\s*)DxvkExtMode::Required(\s*\};)'
    m_swap = re.search(pat_swap, out)
    if not m_swap:
        raise SystemExit("ERROR: Could not locate khrSwapchain in src/dxvk/dxvk_extensions.h")
    out = out[:m_swap.start()] + (
        "/* SNAPVM_ANDROID_HEADLESS_EXTS */\n"
        "#if defined(__ANDROID__)\n"
        f"    {m_swap.group(1)}DxvkExtMode::Optional{m_swap.group(2)}\n"
        "#else\n"
        f"    {m_swap.group(1)}DxvkExtMode::Required{m_swap.group(2)}\n"
        "#endif"
    ) + out[m_swap.end():]

    pat_surf = r'(DxvkExt\s+khrSurface\s*=\s*\{\s*VK_KHR_SURFACE_EXTENSION_NAME,\s*)DxvkExtMode::Required(\s*\};)'
    m_surf = re.search(pat_surf, out)
    if not m_surf:
        raise SystemExit("ERROR: Could not locate khrSurface in src/dxvk/dxvk_extensions.h")
    out = out[:m_surf.start()] + (
        "#if defined(__ANDROID__)\n"
        f"    {m_surf.group(1)}DxvkExtMode::Optional{m_surf.group(2)}\n"
        "#else\n"
        f"    {m_surf.group(1)}DxvkExtMode::Required{m_surf.group(2)}\n"
        "#endif"
    ) + out[m_surf.end():]

    dxvk_ext_h.write_text(out, encoding="utf-8")
    print("Patched src/dxvk/dxvk_extensions.h: khrSwapchain=Optional, khrSurface=Optional on Android.")

# (d) src/vulkan/vulkan_loader.cpp: Android/Adreno SnapVM Vulkan Filter (QubeVM pattern)
#     - Loads /system/lib64/libvulkan.so first, then libvulkan.so (never libvulkan.so.1)
#     - Logs real compiled string literal "SnapVM Vulkan Filter" via Logger::info(...)
#     - Wraps vkGetInstanceProcAddr to hide unsupported desktop extensions and
#       mask unsupported device feature bits (Core, Vulkan11/12/13, Robustness2FeaturesEXT).
#     - NOTE: Keep VK_KHR_shader_float_controls ENABLED on Adreno (0x5143) so Adreno 7xx/8xx
#       DXVK D3D9/D3D11 SPIR-V shaders compile and execute cleanly without black frames.
vk_loader = root / "src/vulkan/vulkan_loader.cpp"
if not vk_loader.is_file():
    raise SystemExit("ERROR: Missing src/vulkan/vulkan_loader.cpp")
src = vk_loader.read_text(encoding="utf-8")
if "SnapVM Vulkan Filter" not in src:
    out = src
    old_dll_list = '''#else
      "libvulkan.so",
      "libvulkan.so.1",
#endif'''
    new_dll_list = '''#elif defined(__ANDROID__)
      snapvm_vk_filter::preferredVulkanLib(),
      "libvulkan.so",
#else
      "libvulkan.so",
      "libvulkan.so.1",
#endif'''
    if old_dll_list in out:
        out = out.replace(old_dll_list, new_dll_list, 1)
    elif '"libvulkan.so.1"' in out:
        out = out.replace('"libvulkan.so.1"', 'snapvm_vk_filter::preferredVulkanLib()', 1)
    else:
        raise SystemExit("ERROR: Could not locate Vulkan SONAME list in src/vulkan/vulkan_loader.cpp")

    old_load_fail = '''      HMODULE library = LoadLibraryA(dllName);
      if (!library)
        continue;'''
    new_load_fail = '''      HMODULE library = LoadLibraryA(dllName);
      if (!library) {
#if defined(__ANDROID__)
        const char* dlErr = dlerror();
        Logger::warn(std::string("SnapVM Vulkan Filter: LoadLibraryA(") +
                     (dllName ? dllName : "null") + ") failed: " +
                     (dlErr ? dlErr : "unknown"));
#endif
        continue;
      }'''
    if old_load_fail in out:
        out = out.replace(old_load_fail, new_load_fail, 1)

    filter_code = r'''
#if defined(__ANDROID__)
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <string>
#include <vector>

namespace snapvm_vk_filter {
  static const char *preferredVulkanLib() {
    static const char *cached = nullptr;
    if (!cached) {
      const char *overrideLib = std::getenv("SNAPVM_DXVK_VULKAN_LIB");
      if (overrideLib && overrideLib[0] != '\0') {
        cached = overrideLib;
        dxvk::Logger::info(std::string("SnapVM Vulkan Filter: using SNAPVM_DXVK_VULKAN_LIB=") + cached);
      } else {
        cached = "/system/lib64/libvulkan.so";
      }
    }
    return cached;
  }
  static std::mutex g_mutex;
  static PFN_vkGetInstanceProcAddr g_realGipa = nullptr;
  static VkInstance g_lastInstance = VK_NULL_HANDLE;
  static PFN_vkEnumerateDeviceExtensionProperties g_realEnumDevExt = nullptr;
  static PFN_vkCreateDevice g_realCreateDevice = nullptr;
  static PFN_vkGetPhysicalDeviceProperties g_realGetPhysProps = nullptr;
  static PFN_vkGetPhysicalDeviceFeatures g_realGetPhysFeats = nullptr;
  static PFN_vkGetPhysicalDeviceFeatures2 g_realGetPhysFeats2 = nullptr;
  static bool g_loggedInit = false;

  static void ensureHelpersLocked() {
    if (!g_realGipa) return;
    if (!g_realGetPhysProps)
      g_realGetPhysProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(g_realGipa(g_lastInstance, "vkGetPhysicalDeviceProperties"));
    if (!g_realGetPhysFeats)
      g_realGetPhysFeats = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures>(g_realGipa(g_lastInstance, "vkGetPhysicalDeviceFeatures"));
    if (!g_realGetPhysFeats2)
      g_realGetPhysFeats2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(g_realGipa(g_lastInstance, "vkGetPhysicalDeviceFeatures2"));
  }

  static bool isBlockedExtension(const char *name, uint32_t vendorId) {
    (void)vendorId;
    if (!name) return false;
    if (std::strcmp(name, "VK_EXT_hdr_metadata") == 0) return true;
    if (std::strcmp(name, "VK_EXT_swapchain_maintenance1") == 0) return true;
    if (std::strcmp(name, "VK_EXT_graphics_pipeline_library") == 0) return true;
    /* Keep VK_KHR_shader_float_controls enabled on Adreno 7xx/8xx (0x5143) for DXVK SPIR-V correctness. */
    return false;
  }

  static uint32_t maskBoolArray(VkBool32 *req, const VkBool32 *sup, size_t count) {
    uint32_t masked = 0;
    for (size_t i = 0; i < count; i++) {
      if (req[i] && !sup[i]) {
        req[i] = VK_FALSE;
        masked++;
      }
    }
    return masked;
  }

  template <typename T>
  static uint32_t maskExtFeatureStruct(
      PFN_vkGetPhysicalDeviceFeatures2 realFeats2,
      VkPhysicalDevice phys,
      VkBaseOutStructure *node,
      VkStructureType sType,
      size_t firstBoolOffset) {
    T sup = {};
    sup.sType = sType;
    VkPhysicalDeviceFeatures2 query = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2 };
    query.pNext = &sup;
    realFeats2(phys, &query);
    auto *reqBytes = reinterpret_cast<uint8_t *>(node) + firstBoolOffset;
    const auto *supBytes = reinterpret_cast<const uint8_t *>(&sup) + firstBoolOffset;
    return maskBoolArray(
        reinterpret_cast<VkBool32 *>(reqBytes),
        reinterpret_cast<const VkBool32 *>(supBytes),
        (sizeof(T) - firstBoolOffset) / sizeof(VkBool32));
  }

  static void clearSparseFeatures(VkPhysicalDeviceFeatures &f) {
    f.sparseBinding = VK_FALSE;
    f.sparseResidencyBuffer = VK_FALSE;
    f.sparseResidencyImage2D = VK_FALSE;
    f.sparseResidencyImage3D = VK_FALSE;
    f.sparseResidency2Samples = VK_FALSE;
    f.sparseResidency4Samples = VK_FALSE;
    f.sparseResidency8Samples = VK_FALSE;
    f.sparseResidency16Samples = VK_FALSE;
    f.sparseResidencyAliased = VK_FALSE;
  }

  static VKAPI_ATTR void VKAPI_CALL hookedGetPhysFeats(
      VkPhysicalDevice phys, VkPhysicalDeviceFeatures *pFeatures) {
    PFN_vkGetPhysicalDeviceFeatures realFeats = nullptr;
    {
      std::lock_guard<std::mutex> lock(g_mutex);
      ensureHelpersLocked();
      realFeats = g_realGetPhysFeats;
    }
    if (!realFeats || !pFeatures) return;
    realFeats(phys, pFeatures);
    clearSparseFeatures(*pFeatures);
  }

  static VKAPI_ATTR void VKAPI_CALL hookedGetPhysFeats2(
      VkPhysicalDevice phys, VkPhysicalDeviceFeatures2 *pFeatures) {
    PFN_vkGetPhysicalDeviceFeatures2 realFeats2 = nullptr;
    {
      std::lock_guard<std::mutex> lock(g_mutex);
      ensureHelpersLocked();
      realFeats2 = g_realGetPhysFeats2;
    }
    if (!realFeats2 || !pFeatures) return;
    realFeats2(phys, pFeatures);
    clearSparseFeatures(pFeatures->features);
  }

  static VKAPI_ATTR VkResult VKAPI_CALL hookedEnumDevExt(
      VkPhysicalDevice phys, const char *layer, uint32_t *pCount, VkExtensionProperties *pProps) {
    PFN_vkEnumerateDeviceExtensionProperties realEnum = nullptr;
    PFN_vkGetPhysicalDeviceProperties realProps = nullptr;
    {
      std::lock_guard<std::mutex> lock(g_mutex);
      ensureHelpersLocked();
      realEnum = g_realEnumDevExt;
      realProps = g_realGetPhysProps;
    }
    if (!realEnum) return VK_ERROR_INITIALIZATION_FAILED;
    uint32_t vendorId = 0;
    if (realProps) {
      VkPhysicalDeviceProperties props = {};
      realProps(phys, &props);
      vendorId = props.vendorID;
    }
    uint32_t rawCount = 0;
    VkResult res = realEnum(phys, layer, &rawCount, nullptr);
    if (res != VK_SUCCESS) {
      static bool loggedCountErr = false;
      if (!loggedCountErr) {
        loggedCountErr = true;
        dxvk::Logger::err(
            "SnapVM Vulkan Filter: vkEnumerateDeviceExtensionProperties(count) failed VkResult=" +
            std::to_string(static_cast<int>(res)));
      }
      return res;
    }
    std::vector<VkExtensionProperties> raw(rawCount);
    if (rawCount > 0) {
      res = realEnum(phys, layer, &rawCount, raw.data());
      if (res != VK_SUCCESS && res != VK_INCOMPLETE) {
        static bool loggedListErr = false;
        if (!loggedListErr) {
          loggedListErr = true;
          dxvk::Logger::err(
              "SnapVM Vulkan Filter: vkEnumerateDeviceExtensionProperties(list) failed VkResult=" +
              std::to_string(static_cast<int>(res)));
        }
        return res;
      }
      raw.resize(rawCount);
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
    PFN_vkCreateDevice realCreate = nullptr;
    PFN_vkGetPhysicalDeviceProperties realProps = nullptr;
    PFN_vkGetPhysicalDeviceFeatures realFeats = nullptr;
    PFN_vkGetPhysicalDeviceFeatures2 realFeats2 = nullptr;
    {
      std::lock_guard<std::mutex> lock(g_mutex);
      ensureHelpersLocked();
      realCreate = g_realCreateDevice;
      realProps = g_realGetPhysProps;
      realFeats = g_realGetPhysFeats;
      realFeats2 = g_realGetPhysFeats2;
    }
    if (!realCreate || !pCreateInfo) return VK_ERROR_INITIALIZATION_FAILED;
    uint32_t vendorId = 0;
    if (realProps) {
      VkPhysicalDeviceProperties props = {};
      realProps(phys, &props);
      vendorId = props.vendorID;
      static bool loggedDevice = false;
      if (!loggedDevice) {
        loggedDevice = true;
        char devBuf[512];
        std::snprintf(devBuf, sizeof(devBuf),
            "SnapVM Vulkan Filter: physicalDevice=%s vendor=0x%x device=0x%x driverVersion=0x%x",
            props.deviceName, props.vendorID, props.deviceID, props.driverVersion);
        dxvk::Logger::info(devBuf);
        std::fprintf(stderr, "[SNAPVM-VMVGA-VK] physicalDevice=%s vendor=0x%x device=0x%x driverVersion=0x%x\n",
            props.deviceName, props.vendorID, props.deviceID, props.driverVersion);
        std::fflush(stderr);
      }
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
    if (pCreateInfo->pEnabledFeatures && realFeats) {
      VkPhysicalDeviceFeatures sup = {};
      realFeats(phys, &sup);
      clearSparseFeatures(sup);
      modFeats = *pCreateInfo->pEnabledFeatures;
      clearSparseFeatures(modFeats);
      maskBoolArray(reinterpret_cast<VkBool32 *>(&modFeats),
                    reinterpret_cast<const VkBool32 *>(&sup),
                    sizeof(VkPhysicalDeviceFeatures) / sizeof(VkBool32));
      mod.pEnabledFeatures = &modFeats;
    }

    uint32_t totalMasked = 0;
    if (realFeats2 && pCreateInfo->pNext) {
      VkPhysicalDeviceFeatures2 sup2 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2 };
      realFeats2(phys, &sup2);
      clearSparseFeatures(sup2.features);
      for (auto *node = const_cast<VkBaseOutStructure *>(reinterpret_cast<const VkBaseOutStructure *>(pCreateInfo->pNext));
           node != nullptr; node = node->pNext) {
        if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2) {
          auto *req2 = reinterpret_cast<VkPhysicalDeviceFeatures2 *>(node);
          clearSparseFeatures(req2->features);
          totalMasked += maskBoolArray(reinterpret_cast<VkBool32 *>(&req2->features),
                        reinterpret_cast<const VkBool32 *>(&sup2.features),
                        sizeof(VkPhysicalDeviceFeatures) / sizeof(VkBool32));
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceVulkan11Features>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES,
              offsetof(VkPhysicalDeviceVulkan11Features, storageBuffer16BitAccess));
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceVulkan12Features>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES,
              offsetof(VkPhysicalDeviceVulkan12Features, samplerMirrorClampToEdge));
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceVulkan13Features>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES,
              offsetof(VkPhysicalDeviceVulkan13Features, robustImageAccess));
#ifdef VK_EXT_robustness2
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceRobustness2FeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_EXT,
              offsetof(VkPhysicalDeviceRobustness2FeaturesEXT, robustBufferAccess2));
#endif
#ifdef VK_EXT_transform_feedback
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TRANSFORM_FEEDBACK_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceTransformFeedbackFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_TRANSFORM_FEEDBACK_FEATURES_EXT,
              offsetof(VkPhysicalDeviceTransformFeedbackFeaturesEXT, transformFeedback));
#endif
#ifdef VK_EXT_extended_dynamic_state3
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTENDED_DYNAMIC_STATE_3_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceExtendedDynamicState3FeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTENDED_DYNAMIC_STATE_3_FEATURES_EXT,
              offsetof(VkPhysicalDeviceExtendedDynamicState3FeaturesEXT, extendedDynamicState3TessellationDomainOrigin));
#endif
#ifdef VK_EXT_vertex_attribute_divisor
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT,
              offsetof(VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT, vertexAttributeInstanceRateDivisor));
#endif
#ifdef VK_EXT_custom_border_color
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_CUSTOM_BORDER_COLOR_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceCustomBorderColorFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_CUSTOM_BORDER_COLOR_FEATURES_EXT,
              offsetof(VkPhysicalDeviceCustomBorderColorFeaturesEXT, customBorderColors));
#endif
#ifdef VK_EXT_depth_clip_enable
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DEPTH_CLIP_ENABLE_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceDepthClipEnableFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DEPTH_CLIP_ENABLE_FEATURES_EXT,
              offsetof(VkPhysicalDeviceDepthClipEnableFeaturesEXT, depthClipEnable));
#endif
#ifdef VK_EXT_depth_bias_control
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DEPTH_BIAS_CONTROL_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceDepthBiasControlFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DEPTH_BIAS_CONTROL_FEATURES_EXT,
              offsetof(VkPhysicalDeviceDepthBiasControlFeaturesEXT, depthBiasControl));
#endif
#ifdef VK_EXT_line_rasterization
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_LINE_RASTERIZATION_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceLineRasterizationFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_LINE_RASTERIZATION_FEATURES_EXT,
              offsetof(VkPhysicalDeviceLineRasterizationFeaturesEXT, rectangularLines));
#endif
#ifdef VK_EXT_non_seamless_cube_map
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_NON_SEAMLESS_CUBE_MAP_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceNonSeamlessCubeMapFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_NON_SEAMLESS_CUBE_MAP_FEATURES_EXT,
              offsetof(VkPhysicalDeviceNonSeamlessCubeMapFeaturesEXT, nonSeamlessCubeMap));
#endif
#ifdef VK_EXT_attachment_feedback_loop_layout
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ATTACHMENT_FEEDBACK_LOOP_LAYOUT_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceAttachmentFeedbackLoopLayoutFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ATTACHMENT_FEEDBACK_LOOP_LAYOUT_FEATURES_EXT,
              offsetof(VkPhysicalDeviceAttachmentFeedbackLoopLayoutFeaturesEXT, attachmentFeedbackLoopLayout));
#endif
#ifdef VK_EXT_shader_module_identifier
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_MODULE_IDENTIFIER_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceShaderModuleIdentifierFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_MODULE_IDENTIFIER_FEATURES_EXT,
              offsetof(VkPhysicalDeviceShaderModuleIdentifierFeaturesEXT, shaderModuleIdentifier));
#endif
#ifdef VK_KHR_maintenance5
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MAINTENANCE_5_FEATURES_KHR) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceMaintenance5FeaturesKHR>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MAINTENANCE_5_FEATURES_KHR,
              offsetof(VkPhysicalDeviceMaintenance5FeaturesKHR, maintenance5));
#endif
#ifdef VK_EXT_fragment_shader_interlock
        } else if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADER_INTERLOCK_FEATURES_EXT) {
          totalMasked += maskExtFeatureStruct<VkPhysicalDeviceFragmentShaderInterlockFeaturesEXT>(
              realFeats2, phys, node, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADER_INTERLOCK_FEATURES_EXT,
              offsetof(VkPhysicalDeviceFragmentShaderInterlockFeaturesEXT, fragmentShaderSampleInterlock));
#endif
        }
      }
    }
    VkResult createRes = realCreate(phys, &mod, pAlloc, pDevice);
    if (createRes != VK_SUCCESS) {
      static uint32_t createErrLogs = 0;
      if (createErrLogs < 8u) {
        createErrLogs++;
        dxvk::Logger::err(
            "SnapVM Vulkan Filter: vkCreateDevice failed VkResult=" +
            std::to_string(static_cast<int>(createRes)) +
            " (requestedExts=" + std::to_string(mod.enabledExtensionCount) +
            " maskedFeats=" + std::to_string(totalMasked) + ")");
        std::fprintf(stderr,
            "[SNAPVM-VMVGA-VK] vkCreateDevice failed VkResult=%d requestedExts=%u maskedFeats=%u cap_reached=%u\n",
            static_cast<int>(createRes), mod.enabledExtensionCount, totalMasked,
            static_cast<unsigned>(createErrLogs >= 8u ? 1u : 0u));
        std::fflush(stderr);
      }
    } else if (totalMasked > 0) {
      static uint32_t maskedInfoLogs = 0;
      if (maskedInfoLogs < 4u) {
        maskedInfoLogs++;
        std::fprintf(stderr,
            "[SNAPVM-VMVGA-VK] vkCreateDevice OK (exts=%u maskedUnsupportedFeats=%u)\n",
            mod.enabledExtensionCount, totalMasked);
        std::fflush(stderr);
      }
    }
    return createRes;
  }

  static PFN_vkVoidFunction getInstanceProcAddr(
      PFN_vkGetInstanceProcAddr realGipa, VkInstance inst, const char *name) {
    if (!realGipa || !name) return nullptr;
    PFN_vkVoidFunction fn = realGipa(inst, name);
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_loggedInit) {
      g_loggedInit = true;
      dxvk::Logger::info("SnapVM Vulkan Filter: active for Android/Adreno extension & feature compatibility");
    }
    g_realGipa = realGipa;
    if (inst != VK_NULL_HANDLE) g_lastInstance = inst;
    if (!fn) return nullptr;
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
      return reinterpret_cast<PFN_vkVoidFunction>(hookedGetPhysFeats);
    } else if (std::strcmp(name, "vkGetPhysicalDeviceFeatures2") == 0 ||
               std::strcmp(name, "vkGetPhysicalDeviceFeatures2KHR") == 0) {
      g_realGetPhysFeats2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(fn);
      return reinterpret_cast<PFN_vkVoidFunction>(hookedGetPhysFeats2);
    }
    return fn;
  }
}
#endif
'''
    if "namespace dxvk::vk {" not in out:
        raise SystemExit("ERROR: Could not locate namespace dxvk::vk in src/vulkan/vulkan_loader.cpp")
    out = out.replace("namespace dxvk::vk {", filter_code + "\nnamespace dxvk::vk {", 1)
    old_sym = "return m_getInstanceProcAddr(instance, name);"
    new_sym = """#if defined(__ANDROID__)
    return snapvm_vk_filter::getInstanceProcAddr(m_getInstanceProcAddr, instance, name);
#else
    return m_getInstanceProcAddr(instance, name);
#endif"""
    if old_sym not in out:
        raise SystemExit("ERROR: Could not locate LibraryLoader::sym return in src/vulkan/vulkan_loader.cpp")
    out = out.replace(old_sym, new_sym, 1)
    if '"SnapVM Vulkan Filter:' not in out:
        raise SystemExit("ERROR: Failed to embed SnapVM Vulkan Filter log string")
    vk_loader.write_text(out, encoding="utf-8")
    print("Patched src/vulkan/vulkan_loader.cpp with Android/Adreno SnapVM Vulkan Filter.")

# (e) src/util/util_env.cpp: guard create_directories against non-writable Android paths
util_env = root / "src/util/util_env.cpp"
if not util_env.is_file():
    raise SystemExit("ERROR: Missing src/util/util_env.cpp")
src = util_env.read_text(encoding="utf-8")
if "SNAPVM_SAFE_CREATE_DIRS" not in src:
    old_cd = "return std::filesystem::create_directories(path);"
    if old_cd not in src:
        raise SystemExit("ERROR: Could not locate create_directories(path) in src/util/util_env.cpp")
    out = src.replace(
        old_cd,
        "/* SNAPVM_SAFE_CREATE_DIRS */\n    std::error_code ec;\n    return std::filesystem::create_directories(path, ec) || std::filesystem::exists(path, ec);",
        1,
    )
    util_env.write_text(out, encoding="utf-8")
    print("Patched src/util/util_env.cpp with non-throwing create_directories.")

# (f) src/wsi/sdl2/wsi_platform_sdl2.cpp: keep Android host-process WSI resolution fallback & log DxvkError
wsi_sdl2 = root / "src/wsi/sdl2/wsi_platform_sdl2.cpp"
if wsi_sdl2.is_file():
    src = wsi_sdl2.read_text(encoding="utf-8")
    if "SNAPVM_ANDROID_HOST_WSI_PATCH" not in src:
        out = src
        if "#include <dlfcn.h>" not in out:
            out = out.replace(
                "#include <SDL_vulkan.h>",
                "#include <SDL_vulkan.h>\n#if defined(__ANDROID__)\n#include <cstdio>\n#include <dlfcn.h>\n#include \"../../util/log/log.h\"\n#endif",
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
    int hasGetExts = (libsdl != nullptr && dlsym(libsdl, "SDL_Vulkan_GetInstanceExtensions") != nullptr) ? 1 : 0;
    int hasCreateSurf = (libsdl != nullptr && dlsym(libsdl, "SDL_Vulkan_CreateSurface") != nullptr) ? 1 : 0;
    std::fprintf(stderr, "[SNAPVM-VMVGA-WSI] Sdl2WsiDriver host dlopen: getExts=%d createSurf=%d\\n",
                 hasGetExts, hasCreateSurf);
    Logger::info(std::string("[SNAPVM-VMVGA-WSI] Sdl2WsiDriver host dlopen: getExts=") +
                 std::to_string(hasGetExts) + " createSurf=" + std::to_string(hasCreateSurf));
    if (libsdl != nullptr && !hasCreateSurf) {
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
        if old_load not in out:
            raise SystemExit("ERROR: Could not locate LoadLibraryA anchor in src/wsi/sdl2/wsi_platform_sdl2.cpp")
        out = out.replace(old_load, new_load, 1)
        old_create_sdl2 = '''  static bool createSdl2WsiDriver(WsiDriver **driver) {
    try {
      *driver = new Sdl2WsiDriver();
    } catch (const DxvkError& e) {
      return false;
    }
    return true;
  }'''
        new_create_sdl2 = '''  static bool createSdl2WsiDriver(WsiDriver **driver) {
    try {
      *driver = new Sdl2WsiDriver();
    } catch (const DxvkError& e) {
#if defined(__ANDROID__)
      std::fprintf(stderr, "[SNAPVM-VMVGA-WSI] createSdl2WsiDriver failed: %s\\n", e.message().c_str());
      Logger::warn(std::string("[SNAPVM-VMVGA-WSI] createSdl2WsiDriver failed: ") + e.message());
#endif
      return false;
    }
    return true;
  }'''
        if old_create_sdl2 not in out:
            raise SystemExit("ERROR: Could not locate createSdl2WsiDriver anchor in src/wsi/sdl2/wsi_platform_sdl2.cpp")
        out = out.replace(old_create_sdl2, new_create_sdl2, 1)
        wsi_sdl2.write_text(out, encoding="utf-8")
        print("Patched src/wsi/sdl2/wsi_platform_sdl2.cpp for Android host-process WSI fallback & error logging.")

# (g) src/d3d11/d3d11_device.cpp: gate desktop-only Vulkan features by supported.* on Android
#     so Adapter->checkFeatureSupport(features) and vkCreateDevice succeed on Adreno/Mali/Xclipse
#     mobile Vulkan drivers instead of silently failing D3D11CreateDevice (d3d11Ready=0).
d3d11_dev = root / "src/d3d11/d3d11_device.cpp"
if not d3d11_dev.is_file():
    raise SystemExit("ERROR: Missing src/d3d11/d3d11_device.cpp")
src = d3d11_dev.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_D3D11_FEATURES" not in src:
    old_block = '''    // Required for feature level 10_1
    enabled.core.features.depthBiasClamp                          = VK_TRUE;
    enabled.core.features.depthClamp                              = VK_TRUE;
    enabled.core.features.dualSrcBlend                            = VK_TRUE;
    enabled.core.features.fillModeNonSolid                        = VK_TRUE;
    enabled.core.features.fullDrawIndexUint32                     = VK_TRUE;
    enabled.core.features.geometryShader                          = VK_TRUE;
    enabled.core.features.imageCubeArray                          = VK_TRUE;
    enabled.core.features.independentBlend                        = VK_TRUE;
    enabled.core.features.multiViewport                           = VK_TRUE;
    enabled.core.features.occlusionQueryPrecise                   = VK_TRUE;
    enabled.core.features.pipelineStatisticsQuery                 = supported.core.features.pipelineStatisticsQuery;
    enabled.core.features.sampleRateShading                       = VK_TRUE;
    enabled.core.features.samplerAnisotropy                       = supported.core.features.samplerAnisotropy;
    enabled.core.features.shaderClipDistance                      = VK_TRUE;
    enabled.core.features.shaderCullDistance                      = VK_TRUE;
    enabled.core.features.shaderImageGatherExtended               = VK_TRUE;
    enabled.core.features.textureCompressionBC                    = VK_TRUE;

    enabled.vk12.samplerMirrorClampToEdge                         = VK_TRUE;

    enabled.vk13.shaderDemoteToHelperInvocation                   = VK_TRUE;

    enabled.extCustomBorderColor.customBorderColors               = supported.extCustomBorderColor.customBorderColorWithoutFormat;
    enabled.extCustomBorderColor.customBorderColorWithoutFormat   = supported.extCustomBorderColor.customBorderColorWithoutFormat;

    enabled.extTransformFeedback.transformFeedback                = VK_TRUE;
    enabled.extTransformFeedback.geometryStreams                  = VK_TRUE;'''
    new_block = '''    /* SNAPVM_ANDROID_D3D11_FEATURES: gate desktop-only Vulkan features by supported.* on Android */
#if defined(__ANDROID__)
    enabled.core.features.depthBiasClamp                          = supported.core.features.depthBiasClamp;
    enabled.core.features.depthClamp                              = supported.core.features.depthClamp;
    enabled.core.features.dualSrcBlend                            = supported.core.features.dualSrcBlend;
    enabled.core.features.fillModeNonSolid                        = supported.core.features.fillModeNonSolid;
    enabled.core.features.fullDrawIndexUint32                     = supported.core.features.fullDrawIndexUint32;
    enabled.core.features.geometryShader                          = supported.core.features.geometryShader;
    enabled.core.features.imageCubeArray                          = supported.core.features.imageCubeArray;
    enabled.core.features.independentBlend                        = supported.core.features.independentBlend;
    enabled.core.features.multiViewport                           = supported.core.features.multiViewport;
    enabled.core.features.occlusionQueryPrecise                   = supported.core.features.occlusionQueryPrecise;
    enabled.core.features.pipelineStatisticsQuery                 = supported.core.features.pipelineStatisticsQuery;
    enabled.core.features.sampleRateShading                       = supported.core.features.sampleRateShading;
    enabled.core.features.samplerAnisotropy                       = supported.core.features.samplerAnisotropy;
    enabled.core.features.shaderClipDistance                      = supported.core.features.shaderClipDistance;
    enabled.core.features.shaderCullDistance                      = supported.core.features.shaderCullDistance;
    enabled.core.features.shaderImageGatherExtended               = supported.core.features.shaderImageGatherExtended;
    enabled.core.features.textureCompressionBC                    = supported.core.features.textureCompressionBC;

    enabled.vk12.samplerMirrorClampToEdge                         = supported.vk12.samplerMirrorClampToEdge;

    enabled.vk13.shaderDemoteToHelperInvocation                   = supported.vk13.shaderDemoteToHelperInvocation;

    enabled.extCustomBorderColor.customBorderColors               = supported.extCustomBorderColor.customBorderColorWithoutFormat;
    enabled.extCustomBorderColor.customBorderColorWithoutFormat   = supported.extCustomBorderColor.customBorderColorWithoutFormat;

    enabled.extTransformFeedback.transformFeedback                = supported.extTransformFeedback.transformFeedback;
    enabled.extTransformFeedback.geometryStreams                  = supported.extTransformFeedback.geometryStreams;
#else
    // Required for feature level 10_1
    enabled.core.features.depthBiasClamp                          = VK_TRUE;
    enabled.core.features.depthClamp                              = VK_TRUE;
    enabled.core.features.dualSrcBlend                            = VK_TRUE;
    enabled.core.features.fillModeNonSolid                        = VK_TRUE;
    enabled.core.features.fullDrawIndexUint32                     = VK_TRUE;
    enabled.core.features.geometryShader                          = VK_TRUE;
    enabled.core.features.imageCubeArray                          = VK_TRUE;
    enabled.core.features.independentBlend                        = VK_TRUE;
    enabled.core.features.multiViewport                           = VK_TRUE;
    enabled.core.features.occlusionQueryPrecise                   = VK_TRUE;
    enabled.core.features.pipelineStatisticsQuery                 = supported.core.features.pipelineStatisticsQuery;
    enabled.core.features.sampleRateShading                       = VK_TRUE;
    enabled.core.features.samplerAnisotropy                       = supported.core.features.samplerAnisotropy;
    enabled.core.features.shaderClipDistance                      = VK_TRUE;
    enabled.core.features.shaderCullDistance                      = VK_TRUE;
    enabled.core.features.shaderImageGatherExtended               = VK_TRUE;
    enabled.core.features.textureCompressionBC                    = VK_TRUE;

    enabled.vk12.samplerMirrorClampToEdge                         = VK_TRUE;

    enabled.vk13.shaderDemoteToHelperInvocation                   = VK_TRUE;

    enabled.extCustomBorderColor.customBorderColors               = supported.extCustomBorderColor.customBorderColorWithoutFormat;
    enabled.extCustomBorderColor.customBorderColorWithoutFormat   = supported.extCustomBorderColor.customBorderColorWithoutFormat;

    enabled.extTransformFeedback.transformFeedback                = VK_TRUE;
    enabled.extTransformFeedback.geometryStreams                  = VK_TRUE;
#endif'''
    if old_block not in src:
        raise SystemExit("ERROR: Could not locate D3D11Device::GetDeviceFeatures baseline block in src/d3d11/d3d11_device.cpp")
    src = src.replace(old_block, new_block, 1)
    old_chk = '''    if (!Adapter->checkFeatureSupport(features))
      return D3D_FEATURE_LEVEL();'''
    new_chk = '''    if (!Adapter->checkFeatureSupport(features)) {
      Logger::err("D3D11Device::GetMaxFeatureLevel: Adapter->checkFeatureSupport(features) returned false");
      return D3D_FEATURE_LEVEL();
    }'''
    if old_chk in src:
        src = src.replace(old_chk, new_chk, 1)
    d3d11_dev.write_text(src, encoding="utf-8")
    print("Patched src/d3d11/d3d11_device.cpp: Android-safe D3D10/D3D11 baseline Vulkan feature gating.")

# (h) src/d3d11/d3d11_features.cpp: allow Feature Level 11_0 on Android mobile Vulkan when
#     fragmentStoresAndAtomics is supported even if tessellationShader/multiDrawIndirect is absent.
d3d11_feat = root / "src/d3d11/d3d11_features.cpp"
if not d3d11_feat.is_file():
    raise SystemExit("ERROR: Missing src/d3d11/d3d11_features.cpp")
src = d3d11_feat.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_FL11_RELAX" not in src:
    old_fl = '''    // Check Feature Level 11_0 features
    if (!m_features.core.features.drawIndirectFirstInstance
     || !m_features.core.features.fragmentStoresAndAtomics
     || !m_features.core.features.multiDrawIndirect
     || !m_features.core.features.tessellationShader)
      return D3D_FEATURE_LEVEL_10_1;'''
    new_fl = '''    /* SNAPVM_ANDROID_FL11_RELAX: keep FL 11_0 on Android mobile Vulkan when fragmentStoresAndAtomics is present */
#if defined(__ANDROID__)
    if (!m_features.core.features.fragmentStoresAndAtomics)
      return D3D_FEATURE_LEVEL_10_1;
#else
    // Check Feature Level 11_0 features
    if (!m_features.core.features.drawIndirectFirstInstance
     || !m_features.core.features.fragmentStoresAndAtomics
     || !m_features.core.features.multiDrawIndirect
     || !m_features.core.features.tessellationShader)
      return D3D_FEATURE_LEVEL_10_1;
#endif'''
    if old_fl not in src:
        raise SystemExit("ERROR: Could not locate GetMaxFeatureLevel FL 11_0 check in src/d3d11/d3d11_features.cpp")
    d3d11_feat.write_text(src.replace(old_fl, new_fl, 1), encoding="utf-8")
    print("Patched src/d3d11/d3d11_features.cpp: Android mobile Vulkan FL 11_0 relaxation.")

# (i) src/d3d11/d3d11_main.cpp: always log DxvkError::message() and stderr telemetry on D3D10/D3D11 failure.
d3d11_main = root / "src/d3d11/d3d11_main.cpp"
if not d3d11_main.is_file():
    raise SystemExit("ERROR: Missing src/d3d11/d3d11_main.cpp")
src = d3d11_main.read_text(encoding="utf-8")
if "SNAPVM_D3D11_ERR_DETAIL" not in src:
    if "#include <cstdio>" not in src:
        src = "#include <cstdio>\n" + src
    m_fl_err = re.search(r'    if \(!devFeatureLevel\) \{[^}]*return E_INVALIDARG;\n    \}', src)
    new_fl_err = r'''    if (!devFeatureLevel) {
      Logger::err("D3D11InternalCreateDevice: Minimum required feature level not supported");
      std::fprintf(stderr, "[SNAPVM-VMVGA-D3D11] internal fail: minFeatureLevel=0x%x > maxFeatureLevel=0x%x\n",
          static_cast<unsigned>(minFeatureLevel), static_cast<unsigned>(maxFeatureLevel));
      std::fflush(stderr);
      return E_INVALIDARG;
    }'''
    if m_fl_err:
        src = src[:m_fl_err.start()] + new_fl_err + src[m_fl_err.end():]
    old_err = '      Logger::err("D3D11InternalCreateDevice: Failed to create D3D11 device");'
    new_err = (
        '      /* SNAPVM_D3D11_ERR_DETAIL */\n'
        '      Logger::err(std::string("D3D11InternalCreateDevice: Failed to create D3D11 device: ") + e.message());\n'
        r'      std::fprintf(stderr, "[SNAPVM-VMVGA-D3D11] DxvkError: %s\n", e.message().c_str());' '\n'
        '      std::fflush(stderr);'
    )
    if old_err not in src:
        raise SystemExit("ERROR: Could not locate D3D11InternalCreateDevice error log in src/d3d11/d3d11_main.cpp")
    d3d11_main.write_text(src.replace(old_err, new_err, 1), encoding="utf-8")
    print("Patched src/d3d11/d3d11_main.cpp: include DxvkError::message() + stderr telemetry on D3D10/D3D11 failure.")

# (j) src/dxvk/dxvk_adapter.cpp: keep DxvkDevice::m_features 100% consistent with real Android
#     mobile Vulkan capabilities (fixes BOTH D3D9 and D3D10/D3D11!) and report exact VkResult on failure.
dxvk_adapter = root / "src/dxvk/dxvk_adapter.cpp"
if not dxvk_adapter.is_file():
    raise SystemExit("ERROR: Missing src/dxvk/dxvk_adapter.cpp")
src = dxvk_adapter.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_DXVK_ADAPTER_FEATURES" not in src:
    adapter_replacements = [
        (
            "    enabledFeatures.core.features.robustBufferAccess = VK_TRUE;",
            "    /* SNAPVM_ANDROID_DXVK_ADAPTER_FEATURES */\n"
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.core.features.robustBufferAccess = m_deviceFeatures.core.features.robustBufferAccess;\n"
            "#else\n"
            "    enabledFeatures.core.features.robustBufferAccess = VK_TRUE;\n"
            "#endif",
        ),
        (
            "    enabledFeatures.core.features.multiDrawIndirect = VK_TRUE;\n"
            "    enabledFeatures.vk11.shaderDrawParameters = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.core.features.multiDrawIndirect = m_deviceFeatures.core.features.multiDrawIndirect;\n"
            "    enabledFeatures.vk11.shaderDrawParameters = m_deviceFeatures.vk11.shaderDrawParameters;\n"
            "#else\n"
            "    enabledFeatures.core.features.multiDrawIndirect = VK_TRUE;\n"
            "    enabledFeatures.vk11.shaderDrawParameters = VK_TRUE;\n"
            "#endif",
        ),
        (
            "    enabledFeatures.vk12.vulkanMemoryModel = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.vk12.vulkanMemoryModel = m_deviceFeatures.vk12.vulkanMemoryModel;\n"
            "#else\n"
            "    enabledFeatures.vk12.vulkanMemoryModel = VK_TRUE;\n"
            "#endif",
        ),
        (
            "    enabledFeatures.vk12.hostQueryReset = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.vk12.hostQueryReset = m_deviceFeatures.vk12.hostQueryReset;\n"
            "#else\n"
            "    enabledFeatures.vk12.hostQueryReset = VK_TRUE;\n"
            "#endif",
        ),
        (
            "    enabledFeatures.vk12.timelineSemaphore = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.vk12.timelineSemaphore = m_deviceFeatures.vk12.timelineSemaphore;\n"
            "#else\n"
            "    enabledFeatures.vk12.timelineSemaphore = VK_TRUE;\n"
            "#endif",
        ),
        (
            "    enabledFeatures.vk13.synchronization2 = VK_TRUE;\n"
            "    enabledFeatures.vk13.dynamicRendering = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.vk13.synchronization2 = m_deviceFeatures.vk13.synchronization2;\n"
            "    enabledFeatures.vk13.dynamicRendering = m_deviceFeatures.vk13.dynamicRendering;\n"
            "#else\n"
            "    enabledFeatures.vk13.synchronization2 = VK_TRUE;\n"
            "    enabledFeatures.vk13.dynamicRendering = VK_TRUE;\n"
            "#endif",
        ),
        (
            "      enabledFeatures.vk13.maintenance4 = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "      enabledFeatures.vk13.maintenance4 = m_deviceFeatures.vk13.maintenance4;\n"
            "#else\n"
            "      enabledFeatures.vk13.maintenance4 = VK_TRUE;\n"
            "#endif",
        ),
        (
            "    enabledFeatures.extRobustness2.robustBufferAccess2 = VK_TRUE;\n"
            "    enabledFeatures.extRobustness2.robustImageAccess2 = m_deviceFeatures.extRobustness2.robustImageAccess2;\n"
            "    enabledFeatures.extRobustness2.nullDescriptor = VK_TRUE;",
            "#if defined(__ANDROID__)\n"
            "    enabledFeatures.extRobustness2.robustBufferAccess2 = m_deviceFeatures.extRobustness2.robustBufferAccess2;\n"
            "    enabledFeatures.extRobustness2.robustImageAccess2 = m_deviceFeatures.extRobustness2.robustImageAccess2;\n"
            "    enabledFeatures.extRobustness2.nullDescriptor = m_deviceFeatures.extRobustness2.nullDescriptor;\n"
            "#else\n"
            "    enabledFeatures.extRobustness2.robustBufferAccess2 = VK_TRUE;\n"
            "    enabledFeatures.extRobustness2.robustImageAccess2 = m_deviceFeatures.extRobustness2.robustImageAccess2;\n"
            "    enabledFeatures.extRobustness2.nullDescriptor = VK_TRUE;\n"
            "#endif",
        ),
        (
            '    if (vr != VK_SUCCESS)\n      throw DxvkError("DxvkAdapter: Failed to create device");',
            '    if (vr != VK_SUCCESS)\n      throw DxvkError(std::string("DxvkAdapter: Failed to create device (VkResult=") + std::to_string(static_cast<int>(vr)) + ")");',
        ),
    ]
    out = src
    for old_s, new_s in adapter_replacements:
        if old_s not in out:
            raise SystemExit(f"ERROR: Could not locate expected anchor in src/dxvk/dxvk_adapter.cpp: {old_s[:60]}")
        out = out.replace(old_s, new_s, 1)
    dxvk_adapter.write_text(out, encoding="utf-8")
    print("Patched src/dxvk/dxvk_adapter.cpp: Android-honest DxvkDevice feature gating + explicit VkResult error.")

# (k) src/d3d9/d3d9_device.cpp: gate desktop-only Vulkan features by supported.* on Android
#     (parity with D3D11Device::GetDeviceFeatures so D3D9 never assumes unsupported mobile features).
d3d9_dev = root / "src/d3d9/d3d9_device.cpp"
if not d3d9_dev.is_file():
    raise SystemExit("ERROR: Missing src/d3d9/d3d9_device.cpp")
src = d3d9_dev.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_D3D9_FEATURES" not in src:
    old_d3d9_feats = '''    // Geometry shaders are used for some meta ops
    enabled.core.features.geometryShader = VK_TRUE;
    enabled.core.features.robustBufferAccess = VK_TRUE;

    enabled.vk12.samplerMirrorClampToEdge = VK_TRUE;

    enabled.vk13.shaderDemoteToHelperInvocation = VK_TRUE;

    enabled.extMemoryPriority.memoryPriority = supported.extMemoryPriority.memoryPriority;

    enabled.extVertexAttributeDivisor.vertexAttributeInstanceRateDivisor = supported.extVertexAttributeDivisor.vertexAttributeInstanceRateDivisor;
    enabled.extVertexAttributeDivisor.vertexAttributeInstanceRateZeroDivisor = supported.extVertexAttributeDivisor.vertexAttributeInstanceRateZeroDivisor;

    // ProcessVertices
    enabled.core.features.vertexPipelineStoresAndAtomics = supported.core.features.vertexPipelineStoresAndAtomics;
    enabled.vk12.shaderInt8 = supported.vk12.shaderInt8;

    // DXVK Meta
    enabled.core.features.imageCubeArray = VK_TRUE;

    // SM1 level hardware
    enabled.core.features.depthClamp = VK_TRUE;
    enabled.core.features.depthBiasClamp = VK_TRUE;
    enabled.core.features.fillModeNonSolid = VK_TRUE;
    enabled.core.features.pipelineStatisticsQuery = supported.core.features.pipelineStatisticsQuery;
    enabled.core.features.sampleRateShading = VK_TRUE;
    enabled.core.features.samplerAnisotropy = supported.core.features.samplerAnisotropy;
    enabled.core.features.shaderClipDistance = VK_TRUE;
    enabled.core.features.shaderCullDistance = VK_TRUE;

    // Ensure we support real BC formats and unofficial vendor ones.
    enabled.core.features.textureCompressionBC = VK_TRUE;

    // SM2 level hardware
    enabled.core.features.occlusionQueryPrecise = VK_TRUE;

    // SM3 level hardware
    enabled.core.features.multiViewport = VK_TRUE;
    enabled.core.features.independentBlend = VK_TRUE;

    // D3D10 level hardware supports this in D3D9 native.
    enabled.core.features.fullDrawIndexUint32 = VK_TRUE;'''
    new_d3d9_feats = '''    /* SNAPVM_ANDROID_D3D9_FEATURES: gate desktop-only Vulkan features by supported.* on Android */
#if defined(__ANDROID__)
    enabled.core.features.geometryShader = supported.core.features.geometryShader;
    enabled.core.features.robustBufferAccess = supported.core.features.robustBufferAccess;

    enabled.vk12.samplerMirrorClampToEdge = supported.vk12.samplerMirrorClampToEdge;

    enabled.vk13.shaderDemoteToHelperInvocation = supported.vk13.shaderDemoteToHelperInvocation;

    enabled.extMemoryPriority.memoryPriority = supported.extMemoryPriority.memoryPriority;

    enabled.extVertexAttributeDivisor.vertexAttributeInstanceRateDivisor = supported.extVertexAttributeDivisor.vertexAttributeInstanceRateDivisor;
    enabled.extVertexAttributeDivisor.vertexAttributeInstanceRateZeroDivisor = supported.extVertexAttributeDivisor.vertexAttributeInstanceRateZeroDivisor;

    enabled.core.features.vertexPipelineStoresAndAtomics = supported.core.features.vertexPipelineStoresAndAtomics;
    enabled.vk12.shaderInt8 = supported.vk12.shaderInt8;

    enabled.core.features.imageCubeArray = supported.core.features.imageCubeArray;

    enabled.core.features.depthClamp = supported.core.features.depthClamp;
    enabled.core.features.depthBiasClamp = supported.core.features.depthBiasClamp;
    enabled.core.features.fillModeNonSolid = supported.core.features.fillModeNonSolid;
    enabled.core.features.pipelineStatisticsQuery = supported.core.features.pipelineStatisticsQuery;
    enabled.core.features.sampleRateShading = supported.core.features.sampleRateShading;
    enabled.core.features.samplerAnisotropy = supported.core.features.samplerAnisotropy;
    enabled.core.features.shaderClipDistance = supported.core.features.shaderClipDistance;
    enabled.core.features.shaderCullDistance = supported.core.features.shaderCullDistance;

    enabled.core.features.textureCompressionBC = supported.core.features.textureCompressionBC;

    enabled.core.features.occlusionQueryPrecise = supported.core.features.occlusionQueryPrecise;

    enabled.core.features.multiViewport = supported.core.features.multiViewport;
    enabled.core.features.independentBlend = supported.core.features.independentBlend;

    enabled.core.features.fullDrawIndexUint32 = supported.core.features.fullDrawIndexUint32;
#else
''' + old_d3d9_feats + "\n#endif"
    if old_d3d9_feats not in src:
        raise SystemExit("ERROR: Could not locate D3D9DeviceEx::GetDeviceFeatures baseline block in src/d3d9/d3d9_device.cpp")
    d3d9_dev.write_text(src.replace(old_d3d9_feats, new_d3d9_feats, 1), encoding="utf-8")
    print("Patched src/d3d9/d3d9_device.cpp: Android-safe D3D9 baseline Vulkan feature gating.")

# (l) src/d3d11/d3d11_options.cpp: default dxgi.deferSurfaceCreation = true on Android HEADLESS
#     (parity with d3d9.deferSurfaceCreation so D3D10/D3D11/DXGI never eagerly call createSurface).
d3d11_opt = root / "src/d3d11/d3d11_options.cpp"
if not d3d11_opt.is_file():
    raise SystemExit("ERROR: Missing src/d3d11/d3d11_options.cpp")
src = d3d11_opt.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_DXGI_DEFER_SURFACE" not in src:
    pat = r'(this->deferSurfaceCreation\s*=\s*config\.getOption<bool>\s*\("dxgi\.deferSurfaceCreation",\s*)false(\s*\);)'
    m = re.search(pat, src)
    if not m:
        raise SystemExit("ERROR: Could not locate dxgi.deferSurfaceCreation in src/d3d11/d3d11_options.cpp")
    repl = (
        "/* SNAPVM_ANDROID_DXGI_DEFER_SURFACE */\n"
        "#ifdef __ANDROID__\n"
        f"    {m.group(1)}true{m.group(2)}\n"
        "#else\n"
        f"    {m.group(1)}false{m.group(2)}\n"
        "#endif"
    )
    d3d11_opt.write_text(src[:m.start()] + repl + src[m.end():], encoding="utf-8")
    print("Patched src/d3d11/d3d11_options.cpp: dxgi.deferSurfaceCreation=true on Android.")

# (m) Self-check all patched C++ files for unterminated string literals (e.g. raw newlines inside "...")
#     so a Python string-escaping typo fails immediately before Meson/Ninja runs.
def verify_cpp_string_literals(path):
    text = path.read_text(encoding="utf-8")
    in_block_comment = False
    for lineno, line in enumerate(text.splitlines(), 1):
        i = 0
        n = len(line)
        in_str = False
        in_char = False
        while i < n:
            ch = line[i]
            nxt = line[i + 1] if i + 1 < n else ""
            if in_block_comment:
                if ch == "*" and nxt == "/":
                    in_block_comment = False
                    i += 2
                    continue
                i += 1
                continue
            if not in_str and not in_char:
                if ch == "/" and nxt == "/":
                    break
                if ch == "/" and nxt == "*":
                    in_block_comment = True
                    i += 2
                    continue
                if ch == '"':
                    in_str = True
                    i += 1
                    continue
                if ch == "'":
                    in_char = True
                    i += 1
                    continue
            elif in_str:
                if ch == "\\":
                    i += 2
                    continue
                if ch == '"':
                    in_str = False
                    i += 1
                    continue
            elif in_char:
                if ch == "\\":
                    i += 2
                    continue
                if ch == "'":
                    in_char = False
                    i += 1
                    continue
            i += 1
        if in_str:
            raise SystemExit(f"ERROR: Unterminated C++ string literal in {path}:{lineno}: {line}")

for rel_path in (
    "src/wsi/snap_headless/wsi_platform_snap_headless.h",
    "src/wsi/snap_headless/wsi_platform_snap_headless.cpp",
    "src/wsi/wsi_platform.cpp",
    "src/wsi/sdl2/wsi_platform_sdl2.cpp",
    "src/d3d9/d3d9_options.cpp",
    "src/d3d9/d3d9_device.cpp",
    "src/dxvk/dxvk_extensions.h",
    "src/dxvk/dxvk_adapter.cpp",
    "src/vulkan/vulkan_loader.cpp",
    "src/util/util_env.cpp",
    "src/d3d11/d3d11_device.cpp",
    "src/d3d11/d3d11_features.cpp",
    "src/d3d11/d3d11_options.cpp",
    "src/d3d11/d3d11_main.cpp",
):
    fp = root / rel_path
    if fp.is_file():
        verify_cpp_string_literals(fp)
print("Verified all patched DXVK C++ files: zero unterminated string literals.")
PY

MESON_OPTS_FILE="${WORK_DIR}/dxvk/meson_options.txt"
WSI_ARGS=()
if [[ -f "${MESON_OPTS_FILE}" ]] && grep -q "'native_sdl2'" "${MESON_OPTS_FILE}"; then
  echo "Detected modern doitsujin/dxvk per-backend WSI options in meson_options.txt (mode=${DXVK_WSI_MODE}, keeping native_sdl2=enabled for runtime AHB toggle)."
  for opt in native_sdl2 native_sdl3 native_glfw native_xcb native_wayland; do
    if grep -q "'${opt}'" "${MESON_OPTS_FILE}"; then
      # Always keep headers-only SDL2 WSI (-DDXVK_WSI_SDL2, zero libSDL2.so DT_NEEDED)
      # compiled in alongside SnapHeadlessWSI so runtime DXVK_WSI_DRIVER=SDL2 works
      # when SNAPVM_VMVGA_D3D9_AHB_PRESENT=1 is enabled.
      if [[ "${opt}" == "native_sdl2" ]]; then
        WSI_ARGS+=("-D${opt}=enabled")
      else
        WSI_ARGS+=("-D${opt}=disabled")
      fi
    fi
  done
elif [[ -f "${MESON_OPTS_FILE}" ]] && grep -q "'dxvk_native_wsi'" "${MESON_OPTS_FILE}"; then
  echo "Detected legacy dxvk_native_wsi option in meson_options.txt (mode=${DXVK_WSI_MODE}, sdl2.pc keeps -DDXVK_WSI_SDL2 enabled alongside SnapHeadlessWSI)."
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
  -Denable_d3d10="${ENABLE_D3D10}" \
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
if [[ "${ENABLE_D3D10}" == "true" ]]; then
  copy_deref_so "${BUILD_DIR}/src/d3d10" "libdxvk_d3d10core.so"
  OUT_SOS+=("${OUTPUT_DIR}/libdxvk_d3d10core.so")
fi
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
    if os.path.basename(p) == "libdxvk_d3d10core.so":
        assert b"libdxvk_d3d11.so" in data, f"{p}: missing libdxvk_d3d11.so linkage"
        print(f"OK 16KB aligned D3D10 core bridge (-> libdxvk_d3d11.so): {p} ({len(data)} bytes)")
    else:
        assert b"DXVK_WSI_SNAP_HEADLESS" in data, f"{p}: missing DXVK_WSI_SNAP_HEADLESS"
        assert b"SnapVM Vulkan Filter" in data, f"{p}: missing SnapVM Vulkan Filter"
        assert b"Sdl2WsiDriver" in data, f"{p}: missing Sdl2WsiDriver (needed for runtime DXVK_WSI_DRIVER=SDL2)"
        print(f"OK 16KB aligned + HEADLESS+SDL2 WSI + Adreno Vulkan Filter: {p} ({len(data)} bytes)")
PY
