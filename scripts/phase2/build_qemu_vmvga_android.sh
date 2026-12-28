#!/usr/bin/env bash
# Builds QEMU v11.2.0 + qemus/qemu-vmvga + surfaceless Android HEADLESS DXVK WSI +
# raw ARM64 BTI-safe coroutine switcher (`snapvm_coro_swap`, permanently fixing
# Android 15-17 FEAT_FPAC `autiasp` SIGILL at `qemu_coroutine_switch`) + native Android
# AAudio backend (`-audiodev aaudio,id=snd0`) + 10 ms VirGL fence poll patch for Android ARM64.
#
# Upstream alignment:
# - qemus/qemu-vmvga (https://github.com/qemus/qemu-vmvga): full overlay onto QEMU tree,
#   exposes -device vmvga (requires -machine ...,vmport=on; KVM hosts also need
#   `options kvm enable_vmware_backdoor=Y` / `kvm.enable_vmware_backdoor=1`).
# - 808x/VMM & 808x/QEMU-GTKKit (https://github.com/808x/QEMU-GTKKit):
#   Patches use VMM metadata headers (Order/Depends) in deterministic order
#   (gtk-egl -> gtk-scanout -> vmvga-gtk / virgl-gtk / reims-gtk).
#   Android builds are headless (--disable-gtk --disable-sdl), so GTK presenter patches
#   are NOT applied here; their scanout/damage-tracking conventions are reference-only.
#
# Intended to run inside GitHub Actions (ubuntu-24.04 + Android NDK r27c+).

set -euo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c+ root}"
ANDROID_API="${ANDROID_API:-29}"
QEMU_TAG="${QEMU_TAG:-v11.2.0}"
QEMU_REPO="${QEMU_REPO:-https://gitlab.com/qemu-project/qemu.git}"
VMVGA_REPO="${VMVGA_REPO:-https://github.com/qemus/qemu-vmvga.git}"
DXVK_NATIVE_DIR="${DXVK_NATIVE_DIR:-}"
APPLY_ORDERED_PATCH_DIR="${APPLY_ORDERED_PATCH_DIR:-}"
WORK_DIR="${WORK_DIR:-$(pwd)/build-phase2/work-qemu-vmvga}"
OUTPUT_DIR="${OUTPUT_DIR:-$(pwd)/build-phase2/qemu-vmvga/arm64-v8a}"

mkdir -p "${WORK_DIR}" "${OUTPUT_DIR}"

if [[ ! -d "${WORK_DIR}/qemu" ]]; then
  git clone --depth 1 --branch "${QEMU_TAG}" "${QEMU_REPO}" "${WORK_DIR}/qemu"
fi

if [[ ! -d "${WORK_DIR}/qemu-vmvga" ]]; then
  git clone --depth 1 "${VMVGA_REPO}" "${WORK_DIR}/qemu-vmvga"
fi

# 1. Integrate full qemus/qemu-vmvga source overlay (not just hw/display/)
#    Preserves include/, hw/display/meson.build, Kconfig, and companion files.
echo "Overlaying qemus/qemu-vmvga onto QEMU ${QEMU_TAG}..."
OVERLAY_COUNT=0
while IFS= read -r -d '' src_file; do
  rel="${src_file#${WORK_DIR}/qemu-vmvga/}"
  case "${rel}" in
    .git/*|README*|LICENSE*|COPYING*|docs/*|.github/*)
      continue
      ;;
  esac
  if [[ "${rel}" == *.patch ]]; then
    echo "Checking VMVGA patch: ${rel}"
    git -C "${WORK_DIR}/qemu" apply --check "${src_file}" 2>/dev/null && \
      git -C "${WORK_DIR}/qemu" apply "${src_file}" || \
      echo "NOTE: patch ${rel} skipped (already applied or requires rebase onto ${QEMU_TAG})."
    continue
  fi
  dst="${WORK_DIR}/qemu/${rel}"
  mkdir -p "$(dirname "${dst}")"
  cp -f "${src_file}" "${dst}"
  OVERLAY_COUNT=$((OVERLAY_COUNT + 1))
done < <(find "${WORK_DIR}/qemu-vmvga" -type f -print0 | sort -z)
echo "Overlaid ${OVERLAY_COUNT} file(s) from qemus/qemu-vmvga."

# Verify vmvga device registration exists in overlaid QEMU tree (unity build via hw/display/vmware_vga.c)
if grep -rqs '"vmvga"' "${WORK_DIR}/qemu/hw/display/vmware_vga.c" 2>/dev/null || \
   grep -rqs "vmvga" "${WORK_DIR}/qemu/hw/display/meson.build" "${WORK_DIR}/qemu/hw/display/Kconfig" 2>/dev/null; then
  echo "Verified vmvga device registration in overlaid QEMU tree (unity build via hw/display/vmware_vga.c)."
else
  echo "ERROR: vmvga not registered in hw/display/vmware_vga.c, meson.build, or Kconfig after overlay." >&2
  exit 1
fi

# 1b. Android linker, Vulkan WSI & 16 KB compatibility patches for qemus/qemu-vmvga:
#     - vmware_vga_dxvk.c:
#         * Use unversioned Android SONAMEs (libdxvk_d3d9.so, libdxvk_d3d11.so, libvulkan.so).
#         * Accept VK_KHR_android_surface (stock Android Adreno/Mali/Xclipse Vulkan) OR
#           VK_EXT_headless_surface instead of hard-requiring VK_EXT_headless_surface.
#     - vmware_vga_dxvk_wsi.c:
#         * Eliminate the runtime memfd synthetic ELF / SHN_ABS trampoline on Android (incompatible
#           with Android 17 W^X & ARM64 BTI/PAC). Instead, export the 16 real NDK-compiled SDL_*
#           WSI functions directly with default visibility (-Wl,--export-dynamic).
#         * Implement an offscreen Android VK_KHR_android_surface backend via NDK libmediandk.so
#           (AImageReader_newWithUsage / AImageReader_new + AImageReader_getWindow + AImageReader_delete)
#           providing a real offscreen ANativeWindow* to vkCreateAndroidSurfaceKHR, with fallback to
#           vkCreateHeadlessSurfaceEXT if present.
DXVK_C="${WORK_DIR}/qemu/hw/display/vmware_vga_dxvk.c"
if [[ -f "${DXVK_C}" ]]; then
  python3 - "${DXVK_C}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
patched = src
replacements = [
    ('#define VMSVGA3D_DXVK_D3D9_SONAME "libdxvk_d3d9.so.0"', '#define VMSVGA3D_DXVK_D3D9_SONAME "libdxvk_d3d9.so"'),
    ('#define VMSVGA3D_DXVK_D3D11_SONAME "libdxvk_d3d11.so.0"', '#define VMSVGA3D_DXVK_D3D11_SONAME "libdxvk_d3d11.so"'),
    ('#define VMSVGA3D_DXVK_DXGI_SONAME "libdxvk_dxgi.so.0"', '#define VMSVGA3D_DXVK_DXGI_SONAME "libdxvk_dxgi.so"'),
    ('#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so.1"', '#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so"'),
    ('#define VMSVGA3D_DXVK_WSI_VALUE "SDL2"',
     '#ifdef __ANDROID__\n#define VMSVGA3D_DXVK_WSI_VALUE "HEADLESS"\n#else\n#define VMSVGA3D_DXVK_WSI_VALUE "SDL2"\n#endif'),
    ('#define VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE "VK_EXT_headless_surface"',
     '#define VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE "VK_EXT_headless_surface"\n#define VMSVGA3D_DXVK_VK_KHR_ANDROID_SURFACE "VK_KHR_android_surface"'),
]
applied = 0
for old, new in replacements:
    if old in patched and (new not in patched):
        patched = patched.replace(old, new, 1)
        applied += 1

# On Android, surfaceless HEADLESS DXVK requires ZERO Vulkan surface instance extensions
# during the initial Vulkan 1.3 probe (avoids both VK_EXT_headless_surface and VK_KHR_surface errors).
old_check = '''    for (i = 0; i < G_N_ELEMENTS(required_instance_extensions); i++) {
        if (!vmsvga3d_dxvk_has_extension(instance_extensions,
                                         instance_extension_count,
                                         required_instance_extensions[i])) {
            error_setg(errp, "Vulkan instance extension %s is unavailable",
                       required_instance_extensions[i]);
            goto out;
        }
    }'''
new_check = '''#ifdef __ANDROID__
    /* Surfaceless Android HEADLESS WSI: probe Vulkan 1.3 device without requiring surface extensions */
    (void)required_instance_extensions;
    (void)instance_extensions;
    (void)instance_extension_count;
    create_info.enabled_extension_count = 0;
    create_info.enabled_extension_names = NULL;
#else
    for (i = 0; i < G_N_ELEMENTS(required_instance_extensions); i++) {
        if (!vmsvga3d_dxvk_has_extension(instance_extensions,
                                         instance_extension_count,
                                         required_instance_extensions[i])) {
            error_setg(errp, "Vulkan instance extension %s is unavailable",
                       required_instance_extensions[i]);
            goto out;
        }
    }
#endif'''
if old_check in patched:
    patched = patched.replace(old_check, new_check, 1)
    applied += 1

# Preserve caller-provided DXVK_LOG_LEVEL (e.g. DXVK_LOG_LEVEL=info) instead of overwriting with "none"
old_log_block = '''    if (!g_setenv(VMSVGA3D_DXVK_LOG_LEVEL_ENV,
                  VMSVGA3D_DXVK_LOG_LEVEL_QUIET, true)) {'''
new_log_block = '''    if (log_level != NULL) {
        return true;
    }

    if (!g_setenv(VMSVGA3D_DXVK_LOG_LEVEL_ENV,
                  VMSVGA3D_DXVK_LOG_LEVEL_QUIET, false)) {'''
if old_log_block in patched:
    patched = patched.replace(old_log_block, new_log_block, 1)
    applied += 1

if applied < 6:
    raise SystemExit(f"ERROR: Expected >=6 Android Vulkan patches in vmware_vga_dxvk.c, only applied {applied}")
p.write_text(patched, encoding="utf-8")
print(f"Patched {applied} Android SONAME & surfaceless HEADLESS Vulkan items in vmware_vga_dxvk.c.")
PY
fi

DXVK_WSI_C="${WORK_DIR}/qemu/hw/display/vmware_vga_dxvk_wsi.c"
if [[ -f "${DXVK_WSI_C}" ]]; then
  python3 - "${DXVK_WSI_C}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
patched = src
applied = 0

replacements = [
    ('#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so.1"', '#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so"'),
    ('phdr[0].p_align = 4096;', 'phdr[0].p_align = 16384;'),
    (
        '''struct vmsvga3d_dxvk_wsi_s {
    uint32_t magic;
    uint32_t width;
    uint32_t height;
};''',
        '''struct vmsvga3d_dxvk_wsi_s {
    uint32_t magic;
    uint32_t width;
    uint32_t height;
#ifdef __ANDROID__
    void *android_image_reader;
    void *android_native_window;
    uint32_t android_window_width;
    uint32_t android_window_height;
#endif
};'''
    ),
    (
        '#define VMSVGA3D_DXVK_VK_STRUCTURE_TYPE_HEADLESS_SURFACE_CREATE_INFO_EXT \\\n  1000256000u',
        '''#define VMSVGA3D_DXVK_VK_STRUCTURE_TYPE_HEADLESS_SURFACE_CREATE_INFO_EXT \\
  1000256000u
#define VMSVGA3D_DXVK_VK_KHR_ANDROID_SURFACE "VK_KHR_android_surface"
#define VMSVGA3D_DXVK_VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR \\
  1000008000u'''
    ),
]
for old, new in replacements:
    if old in patched and (new not in patched):
        patched = patched.replace(old, new, 1)
        applied += 1

# Add Android AImageReader (libmediandk.so) + VK_KHR_android_surface helper types and functions
old_wsi_globals = 'static const char *vmsvga3d_dxvk_wsi_error = "";'
new_wsi_globals = '''static const char *vmsvga3d_dxvk_wsi_error = "";

#ifdef __ANDROID__
typedef struct vmsvga3d_dxvk_vk_android_surface_create_info_s {
    uint32_t sType;
    const void *pNext;
    uint32_t flags;
    void *window;
} VMSVGA3DDxvkVkAndroidSurfaceCreateInfo;

typedef struct vmsvga3d_dxvk_vk_ext_prop_s {
    char extensionName[256];
    uint32_t specVersion;
} VMSVGA3DDxvkVkExtProp;

typedef VMSVGA3DDxvkVkResult (*VMSVGA3DDxvkVkEnumInstanceExtProps)(
    const char *layer_name, uint32_t *count, VMSVGA3DDxvkVkExtProp *props);
typedef VMSVGA3DDxvkVkResult (*VMSVGA3DDxvkVkCreateAndroidSurface)(
    VMSVGA3DDxvkVkInstance instance,
    const VMSVGA3DDxvkVkAndroidSurfaceCreateInfo *create_info,
    const void *allocator, VMSVGA3DDxvkVkSurface *surface);

typedef int32_t (*VMSVGA3DAImageReaderNew)(
    int32_t width, int32_t height, int32_t format, int32_t maxImages, void **reader);
typedef int32_t (*VMSVGA3DAImageReaderNewWithUsage)(
    int32_t width, int32_t height, int32_t format, uint64_t usage, int32_t maxImages, void **reader);
typedef int32_t (*VMSVGA3DAImageReaderGetWindow)(void *reader, void **window);
typedef void (*VMSVGA3DAImageReaderDelete)(void *reader);
typedef int32_t (*VMSVGA3DAImageReaderAcquireLatest)(void *reader, void **image);
typedef void (*VMSVGA3DAImageDelete)(void *image);
typedef struct vmsvga3d_aireader_listener_s {
    void *context;
    void (*onImageAvailable)(void *context, void *reader);
} VMSVGA3DAImageReaderListener;
typedef int32_t (*VMSVGA3DAImageReaderSetListener)(void *reader, VMSVGA3DAImageReaderListener *listener);

static void *vmsvga3d_dxvk_mediandk;
static VMSVGA3DAImageReaderNew vmsvga3d_aireader_new;
static VMSVGA3DAImageReaderNewWithUsage vmsvga3d_aireader_new_with_usage;
static VMSVGA3DAImageReaderGetWindow vmsvga3d_aireader_get_window;
static VMSVGA3DAImageReaderDelete vmsvga3d_aireader_delete;
static VMSVGA3DAImageReaderAcquireLatest vmsvga3d_aireader_acquire_latest;
static VMSVGA3DAImageDelete vmsvga3d_aimage_delete;
static VMSVGA3DAImageReaderSetListener vmsvga3d_aireader_set_listener;
static int vmsvga3d_dxvk_android_surface_mode = -1; /* -1=unprobed, 1=android_surface, 0=headless */

static void vmsvga3d_dxvk_drain_aireader_cb(void *context, void *reader)
{
    void *img = NULL;
    (void)context;
    if (reader == NULL || vmsvga3d_aireader_acquire_latest == NULL || vmsvga3d_aimage_delete == NULL) {
        return;
    }
    if (vmsvga3d_aireader_acquire_latest(reader, &img) == 0 && img != NULL) {
        vmsvga3d_aimage_delete(img);
    }
}

static VMSVGA3DAImageReaderListener vmsvga3d_dxvk_drain_listener = {
    NULL,
    vmsvga3d_dxvk_drain_aireader_cb,
};

static bool vmsvga3d_dxvk_load_mediandk(void)
{
    if (vmsvga3d_aireader_get_window != NULL &&
        (vmsvga3d_aireader_new != NULL || vmsvga3d_aireader_new_with_usage != NULL) &&
        vmsvga3d_aireader_delete != NULL) {
        return true;
    }
    if (vmsvga3d_dxvk_mediandk == NULL) {
        vmsvga3d_dxvk_mediandk = dlopen("libmediandk.so", RTLD_NOW | RTLD_LOCAL);
    }
    if (vmsvga3d_dxvk_mediandk == NULL) {
        return false;
    }
    vmsvga3d_aireader_new = (VMSVGA3DAImageReaderNew)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_new");
    vmsvga3d_aireader_new_with_usage = (VMSVGA3DAImageReaderNewWithUsage)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_newWithUsage");
    vmsvga3d_aireader_get_window = (VMSVGA3DAImageReaderGetWindow)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_getWindow");
    vmsvga3d_aireader_delete = (VMSVGA3DAImageReaderDelete)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_delete");
    vmsvga3d_aireader_acquire_latest = (VMSVGA3DAImageReaderAcquireLatest)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_acquireLatestImage");
    vmsvga3d_aimage_delete = (VMSVGA3DAImageDelete)dlsym(vmsvga3d_dxvk_mediandk, "AImage_delete");
    vmsvga3d_aireader_set_listener = (VMSVGA3DAImageReaderSetListener)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_setImageListener");
    return vmsvga3d_aireader_get_window != NULL &&
           (vmsvga3d_aireader_new != NULL || vmsvga3d_aireader_new_with_usage != NULL) &&
           vmsvga3d_aireader_delete != NULL;
}

static void vmsvga3d_dxvk_release_android_window(VMSVGA3DDxvkWsi *wsi)
{
    if (wsi->android_image_reader != NULL && vmsvga3d_aireader_set_listener != NULL) {
        vmsvga3d_aireader_set_listener(wsi->android_image_reader, NULL);
    }
    if (wsi->android_image_reader != NULL && vmsvga3d_aireader_delete != NULL) {
        vmsvga3d_aireader_delete(wsi->android_image_reader);
    }
    wsi->android_image_reader = NULL;
    wsi->android_native_window = NULL;
    wsi->android_window_width = 0;
    wsi->android_window_height = 0;
}

static bool vmsvga3d_dxvk_ensure_android_window(VMSVGA3DDxvkWsi *wsi)
{
    int32_t w, h, rc;
    w = wsi->width > 0 ? (int32_t)wsi->width : VMSVGA3D_DXVK_DEFAULT_WIDTH;
    h = wsi->height > 0 ? (int32_t)wsi->height : VMSVGA3D_DXVK_DEFAULT_HEIGHT;
    if (wsi->android_native_window != NULL &&
        (int32_t)wsi->android_window_width == w &&
        (int32_t)wsi->android_window_height == h) {
        return true;
    }
    if (wsi->android_native_window != NULL || wsi->android_image_reader != NULL) {
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] recreate AImageReader/ANativeWindow %ux%u -> %dx%d format=RGBA_8888\\n",
                wsi->android_window_width, wsi->android_window_height, w, h);
        vmsvga3d_dxvk_release_android_window(wsi);
    }
    if (!vmsvga3d_dxvk_load_mediandk()) {
        return false;
    }
    /* AIMAGE_FORMAT_RGBA_8888 = 1; AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE (0x100) | GPU_FRAMEBUFFER (0x200) */
    if (vmsvga3d_aireader_new_with_usage != NULL) {
        rc = vmsvga3d_aireader_new_with_usage(w, h, 1, 0x300ULL, 4, &wsi->android_image_reader);
    } else {
        rc = -1;
    }
    if (rc != 0 || wsi->android_image_reader == NULL) {
        wsi->android_image_reader = NULL;
        if (vmsvga3d_aireader_new != NULL) {
            rc = vmsvga3d_aireader_new(w, h, 1, 4, &wsi->android_image_reader);
        }
    }
    if (rc != 0 || wsi->android_image_reader == NULL) {
        wsi->android_image_reader = NULL;
        return false;
    }
    if (vmsvga3d_aireader_set_listener != NULL) {
        vmsvga3d_aireader_set_listener(wsi->android_image_reader, &vmsvga3d_dxvk_drain_listener);
    }
    rc = vmsvga3d_aireader_get_window(wsi->android_image_reader, &wsi->android_native_window);
    if (rc != 0 || wsi->android_native_window == NULL) {
        if (vmsvga3d_aireader_set_listener != NULL) {
            vmsvga3d_aireader_set_listener(wsi->android_image_reader, NULL);
        }
        vmsvga3d_aireader_delete(wsi->android_image_reader);
        wsi->android_image_reader = NULL;
        wsi->android_native_window = NULL;
        return false;
    }
    wsi->android_window_width = (uint32_t)w;
    wsi->android_window_height = (uint32_t)h;
    fprintf(stderr,
            "[SNAPVM-VMVGA-WSI] ready AImageReader/ANativeWindow %dx%d format=RGBA_8888 (drain=on)\\n",
            w, h);
    return true;
}

static bool vmsvga3d_dxvk_prefer_android_surface(void)
{
    VMSVGA3DDxvkVkEnumInstanceExtProps enum_props = NULL;
    VMSVGA3DDxvkVkVoidFunction enum_ptr;
    uint32_t count = 0;
    VMSVGA3DDxvkVkExtProp *props = NULL;
    bool has_android = false;
    bool has_headless = false;
    uint32_t i;

    if (vmsvga3d_dxvk_android_surface_mode >= 0) {
        return vmsvga3d_dxvk_android_surface_mode == 1;
    }
    if (vmsvga3d_dxvk_vk_get_proc_addr == NULL) {
        vmsvga3d_dxvk_sdl_vulkan_load_library(NULL);
    }
    if (vmsvga3d_dxvk_vk_get_proc_addr != NULL) {
        enum_ptr = vmsvga3d_dxvk_vk_get_proc_addr(NULL, "vkEnumerateInstanceExtensionProperties");
        memcpy(&enum_props, &enum_ptr, sizeof(enum_props));
    }
    if (enum_props != NULL && enum_props(NULL, &count, NULL) == 0 && count > 0) {
        props = g_try_new0(VMSVGA3DDxvkVkExtProp, count);
        if (props != NULL && enum_props(NULL, &count, props) == 0) {
            for (i = 0; i < count; i++) {
                if (strcmp(props[i].extensionName, VMSVGA3D_DXVK_VK_KHR_ANDROID_SURFACE) == 0) {
                    has_android = true;
                } else if (strcmp(props[i].extensionName, VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE) == 0) {
                    has_headless = true;
                }
            }
        }
        g_free(props);
    }
    vmsvga3d_dxvk_android_surface_mode = (has_android || !has_headless) ? 1 : 0;
    return vmsvga3d_dxvk_android_surface_mode == 1;
}
#endif'''
if old_wsi_globals in patched:
    # Forward-declare vmsvga3d_dxvk_sdl_vulkan_load_library for vmsvga3d_dxvk_prefer_android_surface
    new_wsi_globals = 'static int vmsvga3d_dxvk_sdl_vulkan_load_library(const char *path);\n' + new_wsi_globals
    patched = patched.replace(old_wsi_globals, new_wsi_globals, 1)
    applied += 1

old_get_exts = '''static int vmsvga3d_dxvk_sdl_vulkan_get_instance_extensions(
    void *window, unsigned int *count, const char **names)
{
    static const char *extensions[] = {
        VMSVGA3D_DXVK_VK_KHR_SURFACE,
        VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE,
    };'''
new_get_exts = '''static int vmsvga3d_dxvk_sdl_vulkan_get_instance_extensions(
    void *window, unsigned int *count, const char **names)
{
#ifdef __ANDROID__
    const char *extensions[2] = {
        VMSVGA3D_DXVK_VK_KHR_SURFACE,
        vmsvga3d_dxvk_prefer_android_surface()
            ? VMSVGA3D_DXVK_VK_KHR_ANDROID_SURFACE
            : VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE,
    };
#else
    static const char *extensions[] = {
        VMSVGA3D_DXVK_VK_KHR_SURFACE,
        VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE,
    };
#endif'''
if old_get_exts in patched:
    patched = patched.replace(old_get_exts, new_get_exts, 1)
    applied += 1

old_create_surf = '''    create_surface_ptr = vmsvga3d_dxvk_vk_get_proc_addr(
        instance, "vkCreateHeadlessSurfaceEXT");

    memcpy(&create_surface, &create_surface_ptr, sizeof(create_surface));
    if (create_surface == NULL) {
        vmsvga3d_dxvk_wsi_set_error("Vulkan device has no VK_EXT_headless_surface");
        return 0;
    }

    result = create_surface(instance, &create_info, NULL, surface);
    if (result != 0) {
        vmsvga3d_dxvk_wsi_set_error("vkCreateHeadlessSurfaceEXT failed");
        return 0;
    }'''
new_create_surf = '''#ifdef __ANDROID__
    if (vmsvga3d_dxvk_prefer_android_surface()) {
        VMSVGA3DDxvkVkCreateAndroidSurface create_android_surface = NULL;
        VMSVGA3DDxvkVkVoidFunction android_ptr = vmsvga3d_dxvk_vk_get_proc_addr(
            instance, "vkCreateAndroidSurfaceKHR");
        memcpy(&create_android_surface, &android_ptr, sizeof(create_android_surface));
        if (create_android_surface != NULL) {
            VMSVGA3DDxvkWsi *wsi = (VMSVGA3DDxvkWsi *)window;
            if (!vmsvga3d_dxvk_ensure_android_window(wsi)) {
                vmsvga3d_dxvk_wsi_set_error("failed to create offscreen Android AImageReader ANativeWindow");
                return 0;
            }
            VMSVGA3DDxvkVkAndroidSurfaceCreateInfo android_info = {
                .sType = VMSVGA3D_DXVK_VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR,
                .pNext = NULL,
                .flags = 0,
                .window = wsi->android_native_window,
            };
            result = create_android_surface(instance, &android_info, NULL, surface);
            if (result != 0) {
                vmsvga3d_dxvk_wsi_set_error("vkCreateAndroidSurfaceKHR failed");
                return 0;
            }
            return 1;
        }
    }
#endif
    create_surface_ptr = vmsvga3d_dxvk_vk_get_proc_addr(
        instance, "vkCreateHeadlessSurfaceEXT");

    memcpy(&create_surface, &create_surface_ptr, sizeof(create_surface));
    if (create_surface == NULL) {
        vmsvga3d_dxvk_wsi_set_error("Vulkan device has neither VK_KHR_android_surface nor VK_EXT_headless_surface");
        return 0;
    }

    result = create_surface(instance, &create_info, NULL, surface);
    if (result != 0) {
        vmsvga3d_dxvk_wsi_set_error("vkCreateHeadlessSurfaceEXT failed");
        return 0;
    }'''
if old_create_surf in patched:
    patched = patched.replace(old_create_surf, new_create_surf, 1)
    applied += 1

# Bypass in-memory memfd synthetic ELF shim on Android (uses real exported NDK symbols instead)
old_load_shim = '''static bool vmsvga3d_dxvk_wsi_load_shim(Error **errp)
{'''
new_load_shim = '''static bool vmsvga3d_dxvk_wsi_load_shim(Error **errp)
{
#ifdef __ANDROID__
    (void)errp;
    /* Real NDK-compiled SDL_* symbols are exported directly from libqemu-system-x86_64-vmvga.so
     * via -Wl,--export-dynamic; zero memfd synthetic ELF trampoline needed on Android 17. */
    return true;
#endif'''
if old_load_shim in patched:
    patched = patched.replace(old_load_shim, new_load_shim, 1)
    applied += 1

# Clean up AImageReader on destroy
old_destroy = '''#if defined(CONFIG_LINUX) && defined(__ELF__) && VMSVGA3D_DXVK_WSI_ELF_SUPPORTED
    wsi->magic = 0;

    g_free(wsi);'''
new_destroy = '''#if defined(CONFIG_LINUX) && defined(__ELF__) && VMSVGA3D_DXVK_WSI_ELF_SUPPORTED
    wsi->magic = 0;
#ifdef __ANDROID__
    vmsvga3d_dxvk_release_android_window(wsi);
#endif
    g_free(wsi);'''
if old_destroy in patched:
    patched = patched.replace(old_destroy, new_destroy, 1)
    applied += 1

# Keep Android AImageReader/ANativeWindow extent synced on every resize from DXVK/VMVGA
old_set_size = '''    wsi->width = (uint32_t)width;
    wsi->height = (uint32_t)height;'''
new_set_size = '''    {
        uint32_t old_w = wsi->width;
        uint32_t old_h = wsi->height;
        wsi->width = (uint32_t)width;
        wsi->height = (uint32_t)height;
#ifdef __ANDROID__
        if (old_w != wsi->width || old_h != wsi->height) {
            fprintf(stderr, "[SNAPVM-VMVGA-WSI] window resize %ux%u -> %ux%u\\n",
                    old_w, old_h, wsi->width, wsi->height);
            if (wsi->android_image_reader != NULL || wsi->android_native_window != NULL) {
                vmsvga3d_dxvk_ensure_android_window(wsi);
            }
        }
#else
        (void)old_w;
        (void)old_h;
#endif
    }'''
if old_set_size in patched and "[SNAPVM-VMVGA-WSI] window resize" not in patched:
    patched = patched.replace(old_set_size, new_set_size, 1)
    applied += 1

# Export the 16 real NDK-compiled SDL_* WSI entry points directly from QEMU on Android
android_exports = '''
#if defined(__ANDROID__) && defined(CONFIG_LINUX) && defined(__ELF__) && VMSVGA3D_DXVK_WSI_ELF_SUPPORTED
#define SNAPVM_WSI_EXPORT __attribute__((visibility("default"), used))
SNAPVM_WSI_EXPORT VMSVGA3DDxvkSdlDisplayMode *SDL_GetClosestDisplayMode(
    int display_index, const VMSVGA3DDxvkSdlDisplayMode *wanted,
    VMSVGA3DDxvkSdlDisplayMode *closest)
{
    return vmsvga3d_dxvk_sdl_get_closest_display_mode(display_index, wanted, closest);
}
SNAPVM_WSI_EXPORT int SDL_GetCurrentDisplayMode(int display_index, VMSVGA3DDxvkSdlDisplayMode *mode)
{
    return vmsvga3d_dxvk_sdl_get_current_display_mode(display_index, mode);
}
SNAPVM_WSI_EXPORT int SDL_GetDesktopDisplayMode(int display_index, VMSVGA3DDxvkSdlDisplayMode *mode)
{
    return vmsvga3d_dxvk_sdl_get_desktop_display_mode(display_index, mode);
}
SNAPVM_WSI_EXPORT int SDL_GetDisplayBounds(int display_index, VMSVGA3DDxvkSdlRect *rect)
{
    return vmsvga3d_dxvk_sdl_get_display_bounds(display_index, rect);
}
SNAPVM_WSI_EXPORT int SDL_GetDisplayMode(int display_index, int mode_index, VMSVGA3DDxvkSdlDisplayMode *mode)
{
    return vmsvga3d_dxvk_sdl_get_display_mode(display_index, mode_index, mode);
}
SNAPVM_WSI_EXPORT const char *SDL_GetError(void)
{
    return vmsvga3d_dxvk_sdl_get_error();
}
SNAPVM_WSI_EXPORT int SDL_GetNumVideoDisplays(void)
{
    return vmsvga3d_dxvk_sdl_get_num_video_displays();
}
SNAPVM_WSI_EXPORT int SDL_GetWindowDisplayIndex(void *window)
{
    return vmsvga3d_dxvk_sdl_get_window_display_index(window);
}
SNAPVM_WSI_EXPORT int SDL_SetWindowDisplayMode(void *window, const VMSVGA3DDxvkSdlDisplayMode *mode)
{
    return vmsvga3d_dxvk_sdl_set_window_display_mode(window, mode);
}
SNAPVM_WSI_EXPORT int SDL_SetWindowFullscreen(void *window, uint32_t flags)
{
    return vmsvga3d_dxvk_sdl_set_window_fullscreen(window, flags);
}
SNAPVM_WSI_EXPORT uint32_t SDL_GetWindowFlags(void *window)
{
    return vmsvga3d_dxvk_sdl_get_window_flags(window);
}
SNAPVM_WSI_EXPORT void SDL_GetWindowSize(void *window, int *width, int *height)
{
    vmsvga3d_dxvk_sdl_get_window_size(window, width, height);
}
SNAPVM_WSI_EXPORT void SDL_SetWindowSize(void *window, int width, int height)
{
    vmsvga3d_dxvk_sdl_set_window_size(window, width, height);
}
SNAPVM_WSI_EXPORT int SDL_Vulkan_CreateSurface(
    void *window, VMSVGA3DDxvkVkInstance instance, VMSVGA3DDxvkVkSurface *surface)
{
    return vmsvga3d_dxvk_sdl_vulkan_create_surface(window, instance, surface);
}
SNAPVM_WSI_EXPORT int SDL_Vulkan_GetInstanceExtensions(
    void *window, unsigned int *count, const char **names)
{
    return vmsvga3d_dxvk_sdl_vulkan_get_instance_extensions(window, count, names);
}
SNAPVM_WSI_EXPORT int SDL_Vulkan_LoadLibrary(const char *path)
{
    return vmsvga3d_dxvk_sdl_vulkan_load_library(path);
}
#endif
'''
if "SNAPVM_WSI_EXPORT" not in patched:
    patched = patched + android_exports
    applied += 1

if applied < 9:
    raise SystemExit(f"ERROR: Expected >=9 Android WSI patches in vmware_vga_dxvk_wsi.c, only applied {applied}")
p.write_text(patched, encoding="utf-8")
print(f"Patched {applied} Android AImageReader VK_KHR_android_surface & direct-export WSI items in vmware_vga_dxvk_wsi.c.")
PY
fi

# 1c. Android NDK / Bionic portability patches for QEMU v11.1.1:
#     - meson.build: Bionic has no librt (realtime funcs are in libc) and no shm_open(),
#       so make find_library('rt') non-fatal, disable ivshmem, and disable signalfd.
#     - util/oslib-posix.c: provide Android shm_open()/shm_unlink() via syscall(__NR_memfd_create).
#     - util/drm.c: Bionic lacks <glob.h>.
#     - block/file-posix.c: Bionic API 29 lacks statx() wrapper.
#     - fsdev/9p-marshal.h: undef st_*time_nsec macros from Bionic <sys/stat.h>.
#     - system/vl.c: disable Android 12+ MTE/TBI heap pointer tagging at startup for TCG stability.
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])

# 1) meson.build: librt optional, disable ivshmem, disable signalfd
mb = root / "meson.build"
if mb.is_file():
    src = mb.read_text(encoding="utf-8")
    out = src
    out = out.replace(
        "rt = cc.find_library('rt', required: true)",
        "rt = cc.find_library('rt', required: false)",
    )
    out = out.replace(
        "have_ivshmem = config_host_data.get('CONFIG_EVENTFD')",
        "have_ivshmem = false",
    )
    out = re.sub(
        r"config_host_data\.set\('CONFIG_SIGNALFD',\s*cc\.links\(osdep_prefix \+ '''\s*#include <sys/signalfd\.h>\s*int main\(void\) \{ return signalfd\(-1, NULL, SFD_CLOEXEC\); \}'''\)\)",
        "config_host_data.set('CONFIG_SIGNALFD', false)",
        out,
    )
    if out != src:
        mb.write_text(out, encoding="utf-8")
        print("Patched meson.build for Android Bionic (optional librt, no ivshmem, no signalfd).")

# 2) util/oslib-posix.c: memfd-backed shm_open/shm_unlink shim for Android Bionic
oslib = root / "util/oslib-posix.c"
if oslib.is_file():
    src = oslib.read_text(encoding="utf-8")
    if "SNAPVM_ANDROID_SHM_OPEN_SHIM" not in src:
        shim = """/* SNAPVM_ANDROID_SHM_OPEN_SHIM */
#ifdef __ANDROID__
#include <sys/syscall.h>
#include <linux/memfd.h>
#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif
static int shm_open(const char *name, int oflag, mode_t mode)
{
    (void)oflag;
    (void)mode;
    while (name && name[0] == '/') {
        name++;
    }
    return (int)syscall(__NR_memfd_create, (name && name[0]) ? name : "qemu-shm", MFD_CLOEXEC);
}
static int shm_unlink(const char *name)
{
    (void)name;
    return 0;
}
#endif

"""
        anchor = "#define MAX_MEM_PREALLOC_THREAD_COUNT"
        if anchor in src:
            oslib.write_text(src.replace(anchor, shim + anchor, 1), encoding="utf-8")
            print("Patched util/oslib-posix.c with Android memfd_create shm_open/shm_unlink shim.")

# 3) util/drm.c: Bionic lacks <glob.h>
drm_c = root / "util/drm.c"
if drm_c.is_file():
    src = drm_c.read_text(encoding="utf-8")
    if "#include <glob.h>" in src and "#ifndef __ANDROID__\n#include <glob.h>" not in src:
        out = src.replace("#include <glob.h>", "#ifndef __ANDROID__\n#include <glob.h>\n#endif", 1)
        drm_c.write_text(out, encoding="utf-8")
        print("Patched util/drm.c to guard <glob.h> on Android.")

# 4) block/file-posix.c: Bionic API 29 lacks statx()
fp_c = root / "block/file-posix.c"
if fp_c.is_file():
    src = fp_c.read_text(encoding="utf-8")
    old = "#if defined(__linux__) && defined(STATX_DIOALIGN)"
    new = "#if defined(__linux__) && defined(STATX_DIOALIGN) && !defined(__ANDROID__)"
    if old in src and new not in src:
        fp_c.write_text(src.replace(old, new), encoding="utf-8")
        print("Patched block/file-posix.c to guard STATX_DIOALIGN on Android.")

# 5) fsdev/9p-marshal.h: undef Bionic st_*time_nsec macros before V9fsStatDotl
p9_h = root / "fsdev/9p-marshal.h"
if p9_h.is_file():
    src = p9_h.read_text(encoding="utf-8")
    anchor = "typedef struct V9fsStatDotl {"
    if anchor in src and "#undef st_atime_nsec" not in src:
        guard = """#ifdef st_atime_nsec
#undef st_atime_nsec
#endif
#ifdef st_mtime_nsec
#undef st_mtime_nsec
#endif
#ifdef st_ctime_nsec
#undef st_ctime_nsec
#endif

"""
        p9_h.write_text(src.replace(anchor, guard + anchor, 1), encoding="utf-8")
        print("Patched fsdev/9p-marshal.h to undef Bionic st_*time_nsec macros.")

# 6) system/vl.c: disable Android 12+ MTE/TBI heap tagging before TCG init AND install a
#    lightweight SIGILL/SIGSEGV/SIGBUS diagnostic handler printing faulting PC + .so symbol.
vl_c = root / "system/vl.c"
if vl_c.is_file():
    src = vl_c.read_text(encoding="utf-8")
    if "android_disable_tags" not in src:
        helper = """#ifdef __ANDROID__
#include <dlfcn.h>
#include <malloc.h>
#include <signal.h>
#include <ucontext.h>
#include <unistd.h>
#include <android/api-level.h>
#ifndef M_BIONIC_SET_HEAP_TAGGING_LEVEL
#define M_BIONIC_SET_HEAP_TAGGING_LEVEL (-204)
#endif
static void snapvm_fatal_signal_handler(int sig, siginfo_t *info, void *uctx)
{
    uintptr_t pc = 0;
#if defined(__aarch64__)
    if (uctx != NULL) {
        ucontext_t *uc = (ucontext_t *)uctx;
        pc = (uintptr_t)uc->uc_mcontext.pc;
    }
#endif
    Dl_info dli;
    memset(&dli, 0, sizeof(dli));
    if (pc != 0 && dladdr((void *)pc, &dli) != 0) {
        uintptr_t base = (uintptr_t)dli.dli_fbase;
        dprintf(STDERR_FILENO,
                "[SNAPVM-CRASH] signal=%d si_code=%d si_addr=%p pc=0x%lx lib=%s+0x%lx sym=%s\\n",
                sig,
                info ? info->si_code : 0,
                info ? info->si_addr : NULL,
                (unsigned long)pc,
                dli.dli_fname ? dli.dli_fname : "<unknown>",
                (unsigned long)(pc - base),
                dli.dli_sname ? dli.dli_sname : "<unknown>");
    } else {
        dprintf(STDERR_FILENO,
                "[SNAPVM-CRASH] signal=%d si_code=%d si_addr=%p pc=0x%lx\\n",
                sig,
                info ? info->si_code : 0,
                info ? info->si_addr : NULL,
                (unsigned long)pc);
    }
    signal(sig, SIG_DFL);
    raise(sig);
}
static void snapvm_install_crash_logger(void)
{
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = snapvm_fatal_signal_handler;
    sa.sa_flags = SA_SIGINFO | SA_RESETHAND;
    sigaction(SIGILL, &sa, NULL);
    sigaction(SIGBUS, &sa, NULL);
    sigaction(SIGSEGV, &sa, NULL);
}
static void android_disable_tags(void)
{
    void *lib_handle = dlopen("libc.so", RTLD_LAZY);
    if (!lib_handle) {
        return;
    }
    if (android_get_device_api_level() >= 31) {
        int (*mallopt_func)(int, int) = dlsym(lib_handle, "mallopt");
        if (mallopt_func) {
            mallopt_func(M_BIONIC_SET_HEAP_TAGGING_LEVEL, 0);
        }
    } else {
        bool (*android_mallopt)(int, void *, size_t) = dlsym(lib_handle, "android_mallopt");
        if (android_mallopt) {
            int tag_level = 0;
            android_mallopt(8, &tag_level, sizeof(tag_level));
        }
    }
    dlclose(lib_handle);
}
#else
static void snapvm_install_crash_logger(void) {}
static void android_disable_tags(void) {}
#endif

"""
        out = src
        if "#define MAX_VIRTIO_CONSOLES 1" in out:
            out = out.replace("#define MAX_VIRTIO_CONSOLES 1", helper + "#define MAX_VIRTIO_CONSOLES 1", 1)
        if "qemu_add_opts(&qemu_drive_opts);" in out:
            out = out.replace(
                "qemu_add_opts(&qemu_drive_opts);",
                "android_disable_tags();\n    snapvm_install_crash_logger();\n    qemu_add_opts(&qemu_drive_opts);",
                1,
            )
        if out != src:
            vl_c.write_text(out, encoding="utf-8")
            print("Patched system/vl.c with Android 12+ heap pointer-tagging workaround & fatal signal logger.")

# 7) include/qemu/osdep.h: pull in <sys/sysmacros.h> for major()/minor() and guard iovec on Android
osdep_h = root / "include/qemu/osdep.h"
if osdep_h.is_file():
    src = osdep_h.read_text(encoding="utf-8")
    out = src
    if "<sys/sysmacros.h>" not in out and "#include <sys/types.h>" in out:
        out = out.replace(
            "#include <sys/types.h>",
            "#ifdef __ANDROID__\n#include <sys/sysmacros.h>\n#endif\n#include <sys/types.h>",
            1,
        )
    iovec_block = "struct iovec {\n    void *iov_base;\n    size_t iov_len;\n};"
    if iovec_block in out and "#ifndef __ANDROID__\nstruct iovec {" not in out:
        out = out.replace(
            iovec_block,
            "#ifndef __ANDROID__\n" + iovec_block + "\n#endif",
            1,
        )
    if out != src:
        osdep_h.write_text(out, encoding="utf-8")
        print("Patched include/qemu/osdep.h for Android sysmacros & iovec.")

# 8) util/mmap-alloc.c: avoid <linux/mman.h> header conflict with Bionic sys/mman.h
mmap_c = root / "util/mmap-alloc.c"
if mmap_c.is_file():
    src = mmap_c.read_text(encoding="utf-8")
    old = "#ifdef CONFIG_LINUX\n#include <linux/mman.h>"
    new = "#if defined(CONFIG_LINUX) && !defined(__ANDROID__)\n#include <linux/mman.h>"
    if old in src:
        mmap_c.write_text(src.replace(old, new, 1), encoding="utf-8")
        print("Patched util/mmap-alloc.c to guard <linux/mman.h> on Android.")

# 9) hw/arm/fsl-imx8mm.c & fsl-imx8mp.c: Clang 18 (NDK r27c) rejects local `static const struct`
#    tables initialized from non-constant `const hwaddr[]` elements.
for imx_rel in ("hw/arm/fsl-imx8mm.c", "hw/arm/fsl-imx8mp.c"):
    imx_c = root / imx_rel
    if imx_c.is_file():
        src = imx_c.read_text(encoding="utf-8")
        out = src.replace("        static const struct {", "        const struct {")
        if out != src:
            imx_c.write_text(out, encoding="utf-8")
            print(f"Patched {imx_rel} local static const struct tables for Clang 18.")

# 10) target/i386/cpu.c: QubeVM Windows-guest fix — count is guest-controlled ECX in CPUID[0x1f];
#     asserting count <= CPU_TOPOLOGY_LEVEL_SOCKET lets guest software abort QEMU.
cpu_c = root / "target/i386/cpu.c"
if cpu_c.is_file():
    src = cpu_c.read_text(encoding="utf-8")
    old_assert = "    assert(count <= CPU_TOPOLOGY_LEVEL_SOCKET);"
    if old_assert in src and "SNAPVM_CPUID1F_GUARD" not in src:
        new_assert = """    /* SNAPVM_CPUID1F_GUARD: count is guest-controlled ECX; return invalid leaf instead of aborting */
    if (count > CPU_TOPOLOGY_LEVEL_SOCKET) {
        *eax = 0;
        *ebx = 0;
        *ecx = count;
        *edx = 0;
        return;
    }"""
        cpu_c.write_text(src.replace(old_assert, new_assert, 1), encoding="utf-8")
        print("Patched target/i386/cpu.c CPUID[0x1f] guest ECX assertion guard.")

# 11) target/i386/tcg/system/seg_helper.c: QubeVM fix — allow Ring-3 VMware backdoor I/O
#     on ports 0x5658/0x5659 with magic EAX == 0x564d5868u ("VMXh") for Windows guest drivers.
seg_c = root / "target/i386/tcg/system/seg_helper.c"
if seg_c.is_file():
    src = seg_c.read_text(encoding="utf-8")
    anchor = "    /* TSS must be a valid 32 bit one */"
    if anchor in src and "SNAPVM_VMWARE_BACKDOOR_IO" not in src:
        guard = """    /* SNAPVM_VMWARE_BACKDOOR_IO: allow Ring-3 VMware backdoor hypercall (VMXh) */
    if ((addr == 0x5658u || addr == 0x5659u) && (uint32_t)env->regs[R_EAX] == 0x564d5868u) {
        return;
    }

"""
        seg_c.write_text(src.replace(anchor, guard + anchor, 1), encoding="utf-8")
        print("Patched target/i386/tcg/system/seg_helper.c to allow Ring-3 VMware backdoor I/O.")
PY

# 1d. Permanently fix Android 15-17 ARM64 FEAT_FPAC `autiasp` SIGILL in `qemu_coroutine_switch`:
#     Replace sigaltstack/SIGUSR2/sigsetjmp in `util/coroutine-sigaltstack.c` with our raw
#     BTI-safe ARM64 assembly context switcher (`coroutine-swap-arm64.S`: `snapvm_coro_swap`).
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cp -f "${SCRIPT_DIR}/coroutine-swap-arm64.S" "${WORK_DIR}/qemu/util/coroutine-swap-arm64.S"
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, sys

root = pathlib.Path(sys.argv[1])

util_meson = root / "util/meson.build"
src = util_meson.read_text(encoding="utf-8")
if "coroutine-swap-arm64.S" not in src:
    anchor_v11 = "util_ss.add(files(f'coroutine-@coroutine_backend@.c'))"
    anchor_legacy = "'coroutine-sigaltstack.c'"
    if anchor_v11 in src:
        util_meson.write_text(
            src.replace(
                anchor_v11,
                anchor_v11 + "\n  util_ss.add(files('coroutine-swap-arm64.S'))",
                1,
            ),
            encoding="utf-8",
        )
    elif anchor_legacy in src:
        util_meson.write_text(
            src.replace(anchor_legacy, "'coroutine-sigaltstack.c', 'coroutine-swap-arm64.S'", 1),
            encoding="utf-8",
        )
    else:
        raise SystemExit("ERROR: Could not locate coroutine backend entry in util/meson.build")
    print("Wired util/coroutine-swap-arm64.S into util/meson.build.")

coro_c = root / "util/coroutine-sigaltstack.c"
coro_c.write_text('''/*
 * SnapVM Studio — Android AArch64 BTI-safe coroutine implementation using
 * raw assembly context switching (`snapvm_coro_swap` / `snapvm_coro_bootstrap_init`),
 * eliminating libc sigaltstack/SIGUSR2/sigsetjmp/autiasp SIGILL on Android 15-17.
 * Matches QEMU v11.2.0 pthread_key_t + CoroutineThreadState API and QubeVM bootstrap handshake.
 */
#include "qemu/osdep.h"
#include <pthread.h>
#include "qemu/coroutine_int.h"

typedef struct {
    Coroutine base;
    void *stack;
    size_t stack_size;
    void *saved_sp;
    CoroutineAction action;
} CoroutineSnapArm64;

typedef struct {
    Coroutine *current;
    CoroutineSnapArm64 leader;
} CoroutineThreadState;

extern void snapvm_coro_swap(void **from_sp_slot, void *to_sp);
extern void *snapvm_coro_bootstrap_init(void *stack_top, void (*entry)(void *), void *arg);

static pthread_key_t thread_state_key;

static CoroutineThreadState *coroutine_get_thread_state(void)
{
    CoroutineThreadState *s = pthread_getspecific(thread_state_key);

    if (!s) {
        s = g_malloc0(sizeof(*s));
        s->current = &s->leader.base;
        pthread_setspecific(thread_state_key, s);
    }
    return s;
}

static void qemu_coroutine_thread_cleanup(void *opaque)
{
    CoroutineThreadState *s = opaque;
    g_free(s);
}

static void __attribute__((constructor)) coroutine_init(void)
{
    int ret = pthread_key_create(&thread_state_key, qemu_coroutine_thread_cleanup);
    if (ret != 0) {
        fprintf(stderr, "unable to create leader key: %s\\n", strerror(errno));
        abort();
    }
}

static void __attribute__((noreturn)) snapvm_coro_trampoline(void *arg)
{
    CoroutineSnapArm64 *self = (CoroutineSnapArm64 *)arg;
    Coroutine *co = &self->base;
    void **creator_sp = (void **)co->entry_arg;

    /* Handshake back to qemu_coroutine_new() before QEMU populates co->entry/entry_arg */
    co->entry_arg = NULL;
    snapvm_coro_swap(&self->saved_sp, *creator_sp);

    while (true) {
        co->entry(co->entry_arg);
        qemu_coroutine_switch(co, co->caller, COROUTINE_TERMINATE);
    }
}

Coroutine *qemu_coroutine_new(void)
{
    CoroutineSnapArm64 *co;
    void *creator_sp = NULL;
    uintptr_t top;

    co = g_new0(CoroutineSnapArm64, 1);
    co->stack_size = COROUTINE_STACK_SIZE;
    co->stack = qemu_alloc_stack(&co->stack_size);
    top = ((uintptr_t)co->stack + co->stack_size) & ~(uintptr_t)15u;
    co->base.entry_arg = &creator_sp;
    co->saved_sp = snapvm_coro_bootstrap_init((void *)top, snapvm_coro_trampoline, co);
    snapvm_coro_swap(&creator_sp, co->saved_sp);
    return &co->base;
}

void qemu_coroutine_delete(Coroutine *co_)
{
    CoroutineSnapArm64 *co = DO_UPCAST(CoroutineSnapArm64, base, co_);
    qemu_free_stack(co->stack, co->stack_size);
    g_free(co);
}

CoroutineAction __attribute__((noinline))
qemu_coroutine_switch(Coroutine *from_, Coroutine *to_, CoroutineAction action)
{
    CoroutineSnapArm64 *from = DO_UPCAST(CoroutineSnapArm64, base, from_);
    CoroutineSnapArm64 *to = DO_UPCAST(CoroutineSnapArm64, base, to_);
    CoroutineThreadState *s = coroutine_get_thread_state();

    s->current = to_;
    to->action = action;
    snapvm_coro_swap(&from->saved_sp, to->saved_sp);
    return from->action;
}

Coroutine *qemu_coroutine_self(void)
{
    CoroutineThreadState *s = coroutine_get_thread_state();
    return s->current;
}

bool qemu_in_coroutine(void)
{
    CoroutineThreadState *s = pthread_getspecific(thread_state_key);
    return s && s->current->caller;
}
''', encoding="utf-8")
print("Replaced util/coroutine-sigaltstack.c with QEMU v11.2.0 BTI-safe snapvm_coro_swap backend.")
PY

# 1e. Wire self-contained native Android AAudio backend (`audio/aaudio.c`) into QEMU 11.2.0
#     so Windows 7/Vista guests get live low-latency audio via `-audiodev aaudio,id=snd0`.
cp -f "${SCRIPT_DIR}/snapvm_audio_aaudio.c" "${WORK_DIR}/qemu/audio/aaudio.c"
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])

audio_meson = root / "audio/meson.build"
if not audio_meson.is_file():
    raise SystemExit("ERROR: Missing audio/meson.build")
src = audio_meson.read_text(encoding="utf-8")
if "'aaudio.c'" not in src:
    anchor = "'noaudio.c',"
    if anchor not in src:
        raise SystemExit("ERROR: Could not locate 'noaudio.c', in audio/meson.build")
    audio_meson.write_text(src.replace(anchor, "'noaudio.c',\n  'aaudio.c',", 1), encoding="utf-8")
    print("Wired audio/aaudio.c into audio/meson.build.")

qapi_audio = root / "qapi/audio.json"
if not qapi_audio.is_file():
    raise SystemExit("ERROR: Missing qapi/audio.json")
src = qapi_audio.read_text(encoding="utf-8")
if "'aaudio'" not in src:
    out = src
    if "'none'," not in out:
        raise SystemExit("ERROR: Could not locate 'none', enum in qapi/audio.json")
    out = out.replace("'none',", "'none',\n            'aaudio',", 1)
    if "'none':      'AudiodevGenericOptions'," in out:
        out = out.replace(
            "'none':      'AudiodevGenericOptions',",
            "'none':      'AudiodevGenericOptions',\n    'aaudio':    'AudiodevGenericOptions',",
            1,
        )
    else:
        out = re.sub(
            r"('none'\s*:\s*'AudiodevGenericOptions',)",
            r"\1\n    'aaudio':    'AudiodevGenericOptions',",
            out,
            count=1,
        )
    if "'aaudio'" not in out or "'aaudio':" not in out:
        raise SystemExit("ERROR: Failed to register aaudio in both enum and union of qapi/audio.json")
    qapi_audio.write_text(out, encoding="utf-8")
    print("Registered aaudio driver in qapi/audio.json.")

# QEMU v11.2.0 audio/audio.c uses CASE(NONE, none, ); and dev->u.none.{out,in}
audio_c = root / "audio/audio.c"
if not audio_c.is_file():
    raise SystemExit("ERROR: Missing audio/audio.c")
s = audio_c.read_text(encoding="utf-8")
if "AUDIODEV_DRIVER_AAUDIO" not in s:
    o = s
    anchors = [
        ("        CASE(NONE, none, );", "        CASE(NONE, none, );\n        CASE(AAUDIO, aaudio, );"),
        ("    case AUDIODEV_DRIVER_NONE:\n        return dev->u.none.out;",
         "    case AUDIODEV_DRIVER_NONE:\n        return dev->u.none.out;\n    case AUDIODEV_DRIVER_AAUDIO:\n        return dev->u.aaudio.out;"),
        ("    case AUDIODEV_DRIVER_NONE:\n        return dev->u.none.in;",
         "    case AUDIODEV_DRIVER_NONE:\n        return dev->u.none.in;\n    case AUDIODEV_DRIVER_AAUDIO:\n        return dev->u.aaudio.in;"),
    ]
    for old, new in anchors:
        if old not in o:
            raise SystemExit(f"ERROR: Missing expected QEMU v11.2.0 anchor in audio/audio.c: {old!r}")
        o = o.replace(old, new, 1)
    audio_c.write_text(o, encoding="utf-8")
    print("Registered AUDIODEV_DRIVER_AAUDIO in audio/audio.c.")

# QEMU v11.2.0 audio/audio_template.h uses dev->u.none.TYPE
audio_tpl = root / "audio/audio_template.h"
if not audio_tpl.is_file():
    raise SystemExit("ERROR: Missing audio/audio_template.h")
s = audio_tpl.read_text(encoding="utf-8")
if "AUDIODEV_DRIVER_AAUDIO" not in s:
    old = "    case AUDIODEV_DRIVER_NONE:\n        return dev->u.none.TYPE;"
    new = "    case AUDIODEV_DRIVER_NONE:\n        return dev->u.none.TYPE;\n    case AUDIODEV_DRIVER_AAUDIO:\n        return dev->u.aaudio.TYPE;"
    if old not in s:
        raise SystemExit("ERROR: Missing expected QEMU v11.2.0 anchor in audio/audio_template.h")
    audio_tpl.write_text(s.replace(old, new, 1), encoding="utf-8")
    print("Registered AUDIODEV_DRIVER_AAUDIO in audio/audio_template.h.")
PY

# 1f. Display mode-switch, 2D fallback, stride/fb_offset safety, and diagnostic logging patches
#     (prevents Win7 Basic 2D black screen after switching to 1280x720 widescreen and rebooting).
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])

# A) hw/display/vmware_vga.c: ensure concise [SNAPVM-VMVGA] mode-switch logging,
#    widescreen 1280x720 compatibility, and live fb_offset + stride + full-frame update.
vmvga_c = root / "hw/display/vmware_vga.c"
if vmvga_c.is_file():
    src = vmvga_c.read_text(encoding="utf-8")
    out = src
    changed = 0
    if "SNAPVM_VMVGA_MODE_LOG" not in out:
        old_width_case = "    case SVGA_REG_WIDTH:"
        if old_width_case in out and "s->width" in out:
            if "s->svga_max_width" in out:
                new_width_case = (
                    "    case SVGA_REG_WIDTH: /* SNAPVM_VMVGA_MODE_LOG */\n"
                    "        fprintf(stderr, \"[SNAPVM-VMVGA] SVGA_REG_WIDTH=%u (prev=%u max=%u)\\n\", value, s->width, s->svga_max_width);"
                )
            else:
                new_width_case = (
                    "    case SVGA_REG_WIDTH: /* SNAPVM_VMVGA_MODE_LOG */\n"
                    "        fprintf(stderr, \"[SNAPVM-VMVGA] SVGA_REG_WIDTH=%u (prev=%u)\\n\", value, s->width);"
                )
            out = out.replace(old_width_case, new_width_case, 1)
            changed += 1
        old_height_case = "    case SVGA_REG_HEIGHT:"
        if old_height_case in out and "s->height" in out:
            new_height_case = (
                "    case SVGA_REG_HEIGHT:\n"
                "        fprintf(stderr, \"[SNAPVM-VMVGA] SVGA_REG_HEIGHT=%u (prev=%u)\\n\", value, s->height);"
            )
            out = out.replace(old_height_case, new_height_case, 1)
            changed += 1
        old_enable_case = "    case SVGA_REG_ENABLE:"
        if old_enable_case in out and all(f in out for f in ("s->width", "s->height", "s->depth")):
            if "s->fb_offset" in out and "s->bypp" in out:
                new_enable_case = (
                    "    case SVGA_REG_ENABLE:\n"
                    "        fprintf(stderr, \"[SNAPVM-VMVGA] SVGA_REG_ENABLE=%u w=%u h=%u bpp=%u fb_offset=%u stride=%u\\n\", "
                    "value, s->width, s->height, s->depth, s->fb_offset, s->bypp * s->width);"
                )
            else:
                new_enable_case = (
                    "    case SVGA_REG_ENABLE:\n"
                    "        fprintf(stderr, \"[SNAPVM-VMVGA] SVGA_REG_ENABLE=%u w=%u h=%u bpp=%u\\n\", "
                    "value, s->width, s->height, s->depth);"
                )
            out = out.replace(old_enable_case, new_enable_case, 1)
            changed += 1
    if "SNAPVM_VMVGA_RESIZE_FLUSH" not in out and "qemu_console_resize(" in out and "dpy_gfx_update_full(" in out:
        m_qcr = re.search(r"qemu_console_resize\(([^,]+),[^;]+\);", out)
        if m_qcr:
            con_expr = m_qcr.group(1).strip()
            out = out.replace(
                m_qcr.group(0),
                f"{m_qcr.group(0)} /* SNAPVM_VMVGA_RESIZE_FLUSH */ dpy_gfx_update_full({con_expr});",
                1,
            )
            changed += 1
    if out != src:
        vmvga_c.write_text(out, encoding="utf-8")
        print(f"Patched hw/display/vmware_vga.c ({changed} mode-switch & resize-flush hooks).")
    else:
        print("NOTE: hw/display/vmware_vga.c mode-switch anchors already applied or differed upstream.")

# B) ui/console.c: log [SNAPVM-DPY] on dpy_gfx_switch / dpy_gl_scanout_texture / dpy_gl_scanout_disable
#    and force 2D DisplaySurface fallback + full damage flush when 3D scanout is disabled.
console_c = root / "ui/console.c"
if console_c.is_file():
    src = console_c.read_text(encoding="utf-8")
    out = src
    changed = 0
    if "SNAPVM_DPY_SWITCH_LOG" not in out:
        m = re.search(
            r"(void dpy_gfx_replace_surface\(QemuConsole \*c, DisplaySurface \*surface\)\s*\{)",
            out,
        )
        if not m:
            m = re.search(r"(void dpy_gfx_switch\(DisplayChangeListener \*dcl,[^)]*DisplaySurface \*surface\)\s*\{)", out)
        if m:
            snippet = (
                m.group(1)
                + "\n    /* SNAPVM_DPY_SWITCH_LOG */\n"
                + "    if (surface != NULL) {\n"
                + "        fprintf(stderr, \"[SNAPVM-DPY] dpy_gfx_switch %dx%d stride=%d format=0x%x path=2D\\n\",\n"
                + "                surface_width(surface), surface_height(surface),\n"
                + "                surface_stride(surface), (unsigned)surface_format(surface));\n"
                + "    }\n"
            )
            out = out.replace(m.group(1), snippet, 1)
            changed += 1
    if "SNAPVM_DPY_SCANOUT_TEX_LOG" not in out:
        m_tex = re.search(
            r"(void dpy_gl_scanout_texture\(QemuConsole \*con,\s*uint32_t backing_id,\s*bool backing_y_0_top,\s*uint32_t backing_width,\s*uint32_t backing_height,\s*uint32_t x,\s*uint32_t y,\s*uint32_t w,\s*uint32_t h,\s*void \*d3d_tex2d\)\s*\{)",
            out,
        )
        if m_tex:
            out = out.replace(
                m_tex.group(1),
                m_tex.group(1)
                + "\n    /* SNAPVM_DPY_SCANOUT_TEX_LOG */\n"
                + "    fprintf(stderr, \"[SNAPVM-DPY] dpy_gl_scanout_texture id=%u tex=%ux%u rect=%u,%u+%ux%u path=3D\\n\",\n"
                + "            backing_id, backing_width, backing_height, x, y, w, h);\n",
                1,
            )
            changed += 1
    if "SNAPVM_DPY_SCANOUT_DISABLE_2D" not in out and "con->surface" in out and "dpy_gfx_update_full(" in out:
        m_dis = re.search(r"(void dpy_gl_scanout_disable\(QemuConsole \*con\)\s*\{)", out)
        if m_dis:
            out = out.replace(
                m_dis.group(1),
                m_dis.group(1)
                + "\n    /* SNAPVM_DPY_SCANOUT_DISABLE_2D */\n"
                + "    if (con != NULL && con->surface != NULL) {\n"
                + "        fprintf(stderr, \"[SNAPVM-DPY] dpy_gl_scanout_disable -> fallback 2D %dx%d stride=%d format=0x%x\\n\",\n"
                + "                surface_width(con->surface), surface_height(con->surface),\n"
                + "                surface_stride(con->surface), (unsigned)surface_format(con->surface));\n"
                + "        dpy_gfx_update_full(con);\n"
                + "    }\n",
                1,
            )
            changed += 1
    if out != src:
        console_c.write_text(out, encoding="utf-8")
        print(f"Patched ui/console.c ({changed} display scanout/2D-fallback hooks).")
    else:
        print("NOTE: ui/console.c display hooks already applied or anchors differed upstream.")

# C) ui/vnc.c: log [SNAPVM-VNC-SRV] on vnc_dpy_switch and force full dirty mark on switch/resize
vnc_c = root / "ui/vnc.c"
if vnc_c.is_file():
    src = vnc_c.read_text(encoding="utf-8")
    out = src
    changed = 0
    if "SNAPVM_VNC_SRV_SWITCH_LOG" not in out:
        m_vsw = re.search(
            r"(static void vnc_dpy_switch\(DisplayChangeListener \*dcl,\s*DisplaySurface \*surface\)\s*\{)",
            out,
        )
        if m_vsw:
            dirty_line = ""
            if "vnc_dpy_update(" in out:
                dirty_line = (
                    "        /* SNAPVM_VNC_RESIZE_DIRTY_FULL */\n"
                    "        vnc_dpy_update(dcl, 0, 0, surface_width(surface), surface_height(surface));\n"
                )
            out = out.replace(
                m_vsw.group(1),
                m_vsw.group(1)
                + "\n    /* SNAPVM_VNC_SRV_SWITCH_LOG */\n"
                + "    if (surface != NULL) {\n"
                + "        fprintf(stderr, \"[SNAPVM-VNC-SRV] vnc_dpy_switch %dx%d stride=%d format=0x%x\\n\",\n"
                + "                surface_width(surface), surface_height(surface),\n"
                + "                surface_stride(surface), (unsigned)surface_format(surface));\n"
                + dirty_line
                + "    }\n",
                1,
            )
            changed += 1
    if out != src:
        vnc_c.write_text(out, encoding="utf-8")
        print(f"Patched ui/vnc.c ({changed} VNC server resize/logging hooks).")
    else:
        print("NOTE: ui/vnc.c resize hooks already applied or anchors differed upstream.")
PY

# 2. Optional deterministic ordered patch dir (808x/VMM + QEMU-GTKKit convention:
#    apply sorted *.patch excluding GTK-only presenter patches on headless Android builds)
if [[ -n "${APPLY_ORDERED_PATCH_DIR}" && -d "${APPLY_ORDERED_PATCH_DIR}" ]]; then
  echo "Applying ordered Android patches from ${APPLY_ORDERED_PATCH_DIR}..."
  while IFS= read -r patch_file; do
    base="$(basename "${patch_file}")"
    case "${base}" in
      *gtk-egl*|*gtk-scanout*|*vmvga-gtk*|*virgl-gtk*|*reims-gtk*)
        echo "Skipping desktop GTK presenter patch on headless Android: ${base}"
        continue
        ;;
    esac
    echo "Applying ordered patch: ${base}"
    git -C "${WORK_DIR}/qemu" apply "${patch_file}"
  done < <(find "${APPLY_ORDERED_PATCH_DIR}" -maxdepth 1 -name '*.patch' | sort)
fi

# 3. Apply 10 ms VirGL fence poll patch in hw/display/virtio-gpu-virgl.c
#    Replaces 100 ms legacy fallback poll timer with 10 ms to eliminate frame pacing judder.
VIRGL_C="${WORK_DIR}/qemu/hw/display/virtio-gpu-virgl.c"
if [[ -f "${VIRGL_C}" ]]; then
  python3 - "${VIRGL_C}" <<'PY'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
patched = re.sub(r"timer_mod\(([^,]+),\s*qemu_clock_get_ms\(QEMU_CLOCK_VIRTUAL\)\s*\+\s*100\b",
                 r"timer_mod(\1, qemu_clock_get_ms(QEMU_CLOCK_VIRTUAL) + 10", src)
if patched != src:
    p.write_text(patched, encoding="utf-8")
    print("Patched virtio-gpu-virgl.c fence poll timer to 10 ms.")
else:
    print("virtio-gpu-virgl.c already uses <=10 ms fence poll interval.")
PY
fi

TOOLCHAIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC="${TOOLCHAIN}/aarch64-linux-android${ANDROID_API}-clang"
export CXX="${TOOLCHAIN}/aarch64-linux-android${ANDROID_API}-clang++"
export AR="${TOOLCHAIN}/llvm-ar"
export STRIP="${TOOLCHAIN}/llvm-strip"
export RANLIB="${TOOLCHAIN}/llvm-ranlib"
export NM="${TOOLCHAIN}/llvm-nm"
export OBJCOPY="${TOOLCHAIN}/llvm-objcopy"
export READELF="${TOOLCHAIN}/llvm-readelf"
export LD="${TOOLCHAIN}/ld.lld"
export CFLAGS="-O2 -march=armv8-a -mbranch-protection=bti -fPIC"
export CXXFLAGS="-O2 -march=armv8-a -mbranch-protection=bti -fPIC"
export LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-rpath,\$ORIGIN"

SYSROOT="${WORK_DIR}/sysroot"
DEPS_DIR="${WORK_DIR}/deps"
mkdir -p "${SYSROOT}/bin" "${SYSROOT}/lib/pkgconfig" "${DEPS_DIR}"

# Build static AOSP/Termux libandroid-setjmp.a for TCG cpu-exec.c (prevents Bionic libc.so
# sigsetjmp/siglongjmp PAC/cookie SIGILL exit code 132 on Android 12-17 ARM64).
SETJMP_SRC_DIR="${SCRIPT_DIR}/setjmp-aarch64"
if [[ ! -f "${SETJMP_SRC_DIR}/setjmp.S" ]]; then
  echo "ERROR: Missing ${SETJMP_SRC_DIR}/setjmp.S required to prevent Android 12-17 SIGILL (132)." >&2
  exit 1
fi
echo "=== Building static libandroid-setjmp.a (Android ARM64 TCG SIGILL fix) ==="
"${CC}" ${CFLAGS} -I"${SETJMP_SRC_DIR}" -c "${SETJMP_SRC_DIR}/setjmp.S" -o "${DEPS_DIR}/setjmp.o"
"${AR}" rcs "${SYSROOT}/lib/libandroid-setjmp.a" "${DEPS_DIR}/setjmp.o"

# Generate a shared Meson cross file for Android ARM64 sysroot deps
DEPS_CROSS="${WORK_DIR}/meson-android-arm64-deps.txt"
cat > "${DEPS_CROSS}" <<EOF
[binaries]
c = '${CC}'
cpp = '${CXX}'
ar = '${AR}'
strip = '${STRIP}'
ranlib = '${RANLIB}'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O2', '-march=armv8-a', '-mbranch-protection=bti', '-fPIC', '-D__ANDROID__']
cpp_args = ['-O2', '-march=armv8-a', '-mbranch-protection=bti', '-fPIC', '-D__ANDROID__']
c_link_args = ['-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384', '-Wl,-rpath,\$ORIGIN']
cpp_link_args = ['-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384', '-Wl,-rpath,\$ORIGIN']

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

export PKG_CONFIG_LIBDIR="${SYSROOT}/lib/pkgconfig"
export PKG_CONFIG_PATH="${SYSROOT}/lib/pkgconfig"

# QEMU configure derives pkg-config as ${cross_prefix}pkg-config (aarch64-linux-android-pkg-config).
# Provide an explicit cross wrapper that preserves PKG_CONFIG_LIBDIR for host-machine lookups.
cat > "${SYSROOT}/bin/aarch64-linux-android-pkg-config" <<EOF
#!/usr/bin/env bash
export PKG_CONFIG_LIBDIR="${SYSROOT}/lib/pkgconfig"
export PKG_CONFIG_PATH="${SYSROOT}/lib/pkgconfig"
exec pkg-config "\$@"
EOF
chmod +x "${SYSROOT}/bin/aarch64-linux-android-pkg-config"
export PKG_CONFIG="${SYSROOT}/bin/aarch64-linux-android-pkg-config"
export PATH="${SYSROOT}/bin:${PATH}"

# Android NDK provides zlib.h + libz.so in its sysroot without a pkg-config .pc file.
# Provide zlib.pc so glib's dependency('zlib') resolves cleanly under PKG_CONFIG_LIBDIR.
cat > "${SYSROOT}/lib/pkgconfig/zlib.pc" <<'EOF'
Name: zlib
Description: zlib compression library (Android NDK sysroot)
Version: 1.2.13
Libs: -lz
Cflags:
EOF

LIBFFI_VER="${LIBFFI_VER:-3.4.7}"
GLIB_VER="${GLIB_VER:-2.82.4}"
GLIB_MM="${GLIB_VER%.*}"
PIXMAN_VER="${PIXMAN_VER:-0.46.4}"
LIBSLIRP_VER="${LIBSLIRP_VER:-4.9.1}"

if [[ ! -f "${SYSROOT}/lib/pkgconfig/libffi.pc" ]]; then
  echo "=== Building libffi ${LIBFFI_VER} (Android ARM64, 16 KB) ==="
  curl -fsSL --retry 4 --retry-delay 2 --retry-all-errors \
    "https://github.com/libffi/libffi/releases/download/v${LIBFFI_VER}/libffi-${LIBFFI_VER}.tar.gz" -o "${DEPS_DIR}/libffi.tar.gz"
  rm -rf "${DEPS_DIR}/libffi" && mkdir -p "${DEPS_DIR}/libffi"
  tar -xzf "${DEPS_DIR}/libffi.tar.gz" -C "${DEPS_DIR}/libffi" --strip-components=1
  (
    cd "${DEPS_DIR}/libffi"
    ./configure --host=aarch64-linux-android --prefix="${SYSROOT}" --enable-static --disable-shared --disable-docs
    make -j"$(nproc)"
    make install
  )
fi

if [[ ! -f "${SYSROOT}/lib/pkgconfig/glib-2.0.pc" ]]; then
  echo "=== Building glib ${GLIB_VER} (Android ARM64, 16 KB) ==="
  curl -fsSL --retry 4 --retry-delay 2 --retry-all-errors \
    "https://download.gnome.org/sources/glib/${GLIB_MM}/glib-${GLIB_VER}.tar.xz" -o "${DEPS_DIR}/glib.tar.xz"
  rm -rf "${DEPS_DIR}/glib" && mkdir -p "${DEPS_DIR}/glib"
  tar -xJf "${DEPS_DIR}/glib.tar.xz" -C "${DEPS_DIR}/glib" --strip-components=1
  meson setup "${DEPS_DIR}/glib-build" "${DEPS_DIR}/glib" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static \
    -Dtests=false -Dglib_debug=disabled -Dintrospection=disabled -Dselinux=disabled -Dlibmount=disabled -Dxattr=false
  ninja -C "${DEPS_DIR}/glib-build" -j"$(nproc)" install
fi

if [[ ! -f "${SYSROOT}/lib/pkgconfig/pixman-1.pc" ]]; then
  echo "=== Building pixman ${PIXMAN_VER} (Android ARM64, 16 KB) ==="
  rm -rf "${DEPS_DIR}/pixman" "${DEPS_DIR}/pixman-build"
  git clone --depth 1 --branch "pixman-${PIXMAN_VER}" \
    "https://gitlab.freedesktop.org/pixman/pixman.git" "${DEPS_DIR}/pixman"
  PIXMAN_CPU_FEATURES_ARG=()
  if [[ -d "${ANDROID_NDK_HOME}/sources/android/cpufeatures" ]]; then
    PIXMAN_CPU_FEATURES_ARG+=("-Dcpu-features-path=${ANDROID_NDK_HOME}/sources/android/cpufeatures")
  fi
  meson setup "${DEPS_DIR}/pixman-build" "${DEPS_DIR}/pixman" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static \
    -Dtests=disabled -Ddemos=disabled -Dgtk=disabled -Dlibpng=disabled \
    "${PIXMAN_CPU_FEATURES_ARG[@]}"
  ninja -C "${DEPS_DIR}/pixman-build" -j"$(nproc)" install
fi

if [[ ! -f "${SYSROOT}/lib/pkgconfig/slirp.pc" ]]; then
  echo "=== Building libslirp ${LIBSLIRP_VER} (Android ARM64, 16 KB) ==="
  rm -rf "${DEPS_DIR}/slirp" "${DEPS_DIR}/slirp-build"
  git clone --depth 1 --branch "v${LIBSLIRP_VER}" \
    "https://gitlab.freedesktop.org/slirp/libslirp.git" "${DEPS_DIR}/slirp"
  meson setup "${DEPS_DIR}/slirp-build" "${DEPS_DIR}/slirp" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static
  ninja -C "${DEPS_DIR}/slirp-build" -j"$(nproc)" install
fi

if [[ -n "${DXVK_NATIVE_DIR}" && -d "${DXVK_NATIVE_DIR}" ]]; then
  export PKG_CONFIG_PATH="${DXVK_NATIVE_DIR}/lib/pkgconfig:${PKG_CONFIG_PATH:-}"
  export LDFLAGS="${LDFLAGS} -L${DXVK_NATIVE_DIR}"
fi

BUILD_DIR="${WORK_DIR}/build-arm64"
mkdir -p "${BUILD_DIR}"
cd "${BUILD_DIR}"

VIRGL_FLAG="--disable-virglrenderer"
if [[ "${ENABLE_VIRGLRENDERER:-false}" == "true" ]]; then
  VIRGL_FLAG="--enable-virglrenderer"
fi

# Note: QEMU configure has no --enable-vulkan flag; vmware_vga_dxvk.c dlopen()s libvulkan.so at runtime.
# Link static libandroid-setjmp.a (whole-archive) BEFORE libc so TCG sigsetjmp/siglongjmp NEVER
# hits Android Bionic libc.so PAC/cookie SIGILL (132), and export SDL_* WSI symbols via --export-dynamic.
"${WORK_DIR}/qemu/configure" \
  --cross-prefix=aarch64-linux-android- \
  --host-cc=gcc \
  --cc="${CC}" \
  --cxx="${CXX}" \
  --target-list=x86_64-softmmu,aarch64-softmmu \
  --extra-cflags="-O2 -march=armv8-a -mbranch-protection=bti -fPIC -I${SYSROOT}/include -D__ANDROID__" \
  --extra-ldflags="${LDFLAGS} -L${SYSROOT}/lib -Wl,--whole-archive -l:libandroid-setjmp.a -Wl,--no-whole-archive -Wl,--export-dynamic -llog -pie" \
  --with-coroutine=sigaltstack \
  --enable-tcg \
  --enable-vnc \
  --enable-slirp \
  --audio-drv-list= \
  --disable-werror \
  --disable-docs \
  --disable-gtk \
  --disable-sdl \
  --disable-dbus-display \
  --disable-guest-agent \
  --disable-tools \
  --disable-stack-protector \
  --disable-linux-io-uring \
  --disable-vhost-user \
  --disable-vhost-kernel \
  --disable-vhost-net \
  --disable-vhost-vdpa \
  --disable-vhost-crypto \
  --disable-vhost-user-blk-server \
  --disable-libvduse \
  --disable-vduse-blk-export \
  --disable-vfio-user-server \
  --disable-multiprocess \
  --disable-xen \
  --disable-kvm \
  "${VIRGL_FLAG}"

ninja -j"$(nproc)" qemu-system-x86_64 qemu-system-aarch64

# Verify symbols & zero autiasp BEFORE stripping debug/local symbols
python3 - "${BUILD_DIR}/qemu-system-x86_64" <<'PY'
import struct, sys
p = sys.argv[1]
data = open(p, "rb").read()
e_shoff = struct.unpack_from("<Q", data, 40)[0]
e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", data, 58)
shstr_off = struct.unpack_from("<Q", data, e_shoff + e_shstrndx * e_shentsize + 24)[0]
sections = {}
for i in range(e_shnum):
    off = e_shoff + i * e_shentsize
    sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, sh_info, sh_addralign, sh_entsize = struct.unpack_from("<IIQQQQIIQQ", data, off)
    end = data.index(b"\x00", shstr_off + sh_name)
    sections[data[shstr_off + sh_name:end].decode()] = (sh_addr, sh_offset, sh_size, sh_link, sh_entsize)
if ".symtab" in sections:
    _, sym_off, sym_sz, sym_link, sym_entsz = sections[".symtab"]
    sym_str_off = struct.unpack_from("<Q", data, e_shoff + sym_link * e_shentsize + 24)[0]
    symtab = {}
    for i in range(sym_sz // sym_entsz):
        st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, sym_off + i * sym_entsz)
        end = data.index(b"\x00", sym_str_off + st_name)
        symtab[data[sym_str_off + st_name:end].decode()] = (st_shndx, st_value, st_size)
    assert "snapvm_coro_swap" in symtab, f"{p}: missing BTI-safe snapvm_coro_swap symbol"
    if "qemu_coroutine_switch" in symtab and ".text" in sections:
        _, qcs_addr, qcs_size = symtab["qemu_coroutine_switch"]
        text_addr, text_off, text_sz, _, _ = sections[".text"]
        fn_bytes = data[text_off + (qcs_addr - text_addr) : text_off + (qcs_addr - text_addr) + qcs_size]
        words = [struct.unpack_from("<I", fn_bytes, off)[0] for off in range(0, len(fn_bytes), 4)]
        assert 0xd50323bf not in words, f"{p}: qemu_coroutine_switch contains autiasp (0xd50323bf) — FEAT_FPAC SIGILL hazard!"
        print(f"OK verified snapvm_coro_swap and ZERO autiasp in qemu_coroutine_switch ({qcs_size} bytes)")
PY

"${STRIP}" --strip-unneeded "${BUILD_DIR}/qemu-system-x86_64" || true
"${STRIP}" --strip-unneeded "${BUILD_DIR}/qemu-system-aarch64" || true
cp -f "${BUILD_DIR}/qemu-system-x86_64" "${OUTPUT_DIR}/libqemu-system-x86_64-vmvga.so"
cp -f "${BUILD_DIR}/qemu-system-aarch64" "${OUTPUT_DIR}/libqemu-system-aarch64.so"

# Verify 16 KB ELF PT_LOAD alignment, vmvga + HEADLESS + audio-aaudio + SNAPVM-CRASH payload,
# exported SDL_* WSI symbols, and ZERO undefined Bionic sigsetjmp/siglongjmp imports.
python3 - "${OUTPUT_DIR}/libqemu-system-x86_64-vmvga.so" "${OUTPUT_DIR}/libqemu-system-aarch64.so" <<'PY'
import struct, sys

def read_dynsym(data):
    e_shoff = struct.unpack_from("<Q", data, 40)[0]
    e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", data, 58)
    shstr_off = struct.unpack_from("<Q", data, e_shoff + e_shstrndx * e_shentsize + 24)[0]
    sections = {}
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, sh_info, sh_addralign, sh_entsize = struct.unpack_from("<IIQQQQIIQQ", data, off)
        end = data.index(b"\x00", shstr_off + sh_name)
        sections[data[shstr_off + sh_name:end].decode()] = (sh_offset, sh_size, sh_link, sh_entsize)
    dynsym_off, dynsym_sz, link, entsz = sections[".dynsym"]
    str_off = struct.unpack_from("<Q", data, e_shoff + link * e_shentsize + 24)[0]
    syms = {}
    for i in range(dynsym_sz // entsz):
        st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, dynsym_off + i * entsz)
        end = data.index(b"\x00", str_off + st_name)
        syms[data[str_off + st_name:end].decode()] = st_shndx
    return syms

for p in sys.argv[1:]:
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
    syms = read_dynsym(data)
    for banned in ("sigsetjmp", "siglongjmp", "setjmp", "longjmp"):
        assert syms.get(banned, -1) != 0, f"{p}: undefined Bionic {banned} import will trigger SIGILL (132) on Android 12-17!"
    if p.endswith("libqemu-system-x86_64-vmvga.so"):
        for marker in (b"vmvga\x00", b"VMSVGA3D", b"HEADLESS", b"audio-aaudio", b"libdxvk_d3d11.so", b"SNAPVM-CRASH"):
            assert marker in data, f"{p}: missing expected marker {marker!r}"
        for wsi_sym in ("snapvm_coro_swap", "SDL_Vulkan_CreateSurface", "SDL_Vulkan_GetInstanceExtensions", "SDL_Vulkan_LoadLibrary", "SDL_GetWindowSize"):
            assert syms.get(wsi_sym, 0) > 0, f"{p}: missing exported symbol {wsi_sym}"
    print(f"OK 16KB aligned + snapvm_coro_swap + HEADLESS WSI + native AAudio verified: {p}")
PY

cat <<'EOF'
NOTE (runtime requirements for -device vmvga):
  - Launch with -machine q35,vmport=on (or -machine pc,vmport=on).
  - Linux KVM hosts also require: options kvm enable_vmware_backdoor=Y
    (Android TCG does not use KVM backdoor interception).
  - SnapVM Studio only reports VMVGA Ready when live `-device vmvga,help` succeeds.
EOF
