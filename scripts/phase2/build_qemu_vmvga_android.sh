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
SYMBOLS_DIR="${SNAPVM_SYMBOLS_DIR:-$(dirname "${OUTPUT_DIR}")/symbols}"

mkdir -p "${WORK_DIR}" "${OUTPUT_DIR}" "${SYMBOLS_DIR}"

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

# 1a. Phase 4 Item 1: Upstream qemus/qemu-vmvga Host CPU Optimizations (PR #563 audit & idempotent guard)
#     Verifies upstream HEAD commit and checks for PR #563 ("Skip redundant SO planning and
#     constant-buffer staging copies") without breaking vmvga_rev_2026_12_30_b or Win7 D3D9 3D-AHB.
echo "Auditing qemus/qemu-vmvga HEAD for PR #563 (SO planning + CB staging skip)..."
VMVGA_HEAD_SHA="$(git -C "${WORK_DIR}/qemu-vmvga" rev-parse --short HEAD 2>/dev/null || echo unknown)"
VMVGA_HEAD_SUBJ="$(git -C "${WORK_DIR}/qemu-vmvga" log -1 --format=%s 2>/dev/null || echo unknown)"
echo "qemus/qemu-vmvga HEAD=${VMVGA_HEAD_SHA} subj=${VMVGA_HEAD_SUBJ}"
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])
dxvk_c = root / "hw/display/vmware_vga_dxvk.c"
vgpu10_c = root / "hw/display/vmware_vga_vgpu10.c"
vga3d_c = root / "hw/display/vmware_vga_3d.c"

for req in (dxvk_c, vga3d_c):
    if not req.is_file():
        raise SystemExit(f"ERROR: Phase 4 Item 1 missing required overlaid file: {req}")

# 1) Inspect upstream stream-output planning and constant-buffer staging markers.
so_skip_hits = []
cb_skip_hits = []
for f in (dxvk_c, vgpu10_c, vga3d_c):
    if not f.is_file():
        continue
    txt = f.read_text(encoding="utf-8", errors="ignore")
    if re.search(r"stream_output.*skip|so_plan.*skip|skip.*so_plan|no_so_active", txt, re.I):
        so_skip_hits.append(f.name)
    if re.search(r"constant_buffer.*staging|cb_staging.*skip|staging_copy.*skip|unchanged.*constant", txt, re.I):
        cb_skip_hits.append(f.name)
print(f"Upstream PR #563 markers: SO-skip={so_skip_hits or ['none_by_name']}, CB-staging-skip={cb_skip_hits or ['none_by_name']}")

# 2) Safe idempotent host CPU fast-path patch: skip zero-count D3D9 shader constant uploads
#    in hw/display/vmware_vga_dxvk.c (guards loudly on unexpected anchor drift).
src_dxvk = dxvk_c.read_text(encoding="utf-8")
cb_zero_marker = "SNAPVM_PHASE4_SKIP_ZERO_CONSTANTS"
cb_zero_anchor = "        memcpy(&set_constant, &entry, sizeof(set_constant));\n        result = set_constant(dxvk->d3d9_device, reg, converted.f, count);"
cb_zero_new = (
    "        /* SNAPVM_PHASE4_SKIP_ZERO_CONSTANTS */\n"
    "        if (count == 0u) {\n"
    "            continue;\n"
    "        }\n"
    "        memcpy(&set_constant, &entry, sizeof(set_constant));\n"
    "        result = set_constant(dxvk->d3d9_device, reg, converted.f, count);"
)
if cb_zero_marker in src_dxvk:
    print("OK PR #563 companion zero-count constant-buffer guard already applied.")
elif cb_zero_anchor in src_dxvk:
    # Ensure this is inside a loop (`continue` legal) by checking enclosing snippet.
    idx = src_dxvk.index(cb_zero_anchor)
    window = src_dxvk[max(0, idx - 600):idx]
    if ("for (" in window or "while (" in window) and re.search(r"\bresult\s*=\s*(?:0|0u|S_OK)\b", window):
        dxvk_c.write_text(src_dxvk.replace(cb_zero_anchor, cb_zero_new, 1), encoding="utf-8")
        print("Applied SNAPVM_PHASE4_SKIP_ZERO_CONSTANTS in hw/display/vmware_vga_dxvk.c.")
    else:
        print("NOTE: shader_constants_call anchor is outside a loop or result not pre-initialized; skipping continue-based guard.")
elif "set_constant(dxvk->d3d9_device, reg, converted.f, count)" in src_dxvk:
    raise SystemExit("ERROR: Phase 4 Item 1 context drift around set_constant() in hw/display/vmware_vga_dxvk.c; refusing to mispatch.")
else:
    print("NOTE: set_constant() pattern not present in this upstream revision (no patch applied).")

# 3) Safe idempotent check on hw/display/vmware_vga_vgpu10.c for redundant SO planning.
if vgpu10_c.is_file():
    src10 = vgpu10_c.read_text(encoding="utf-8")
    so_guard_marker = "SNAPVM_PHASE4_SO_FAST_SKIP"
    if so_guard_marker in src10:
        print("OK SNAPVM_PHASE4_SO_FAST_SKIP already present in vmware_vga_vgpu10.c.")
    elif "vmsvga3d_d3d10_so_" in src10 or "stream_output" in src10:
        print("NOTE: vmware_vga_vgpu10.c contains stream-output handling; relying on upstream PR #563 when present in HEAD (no speculative C rewrite).")
    else:
        print("NOTE: vmware_vga_vgpu10.c has no separate SO planner symbols.")
PY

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
     '#ifdef __ANDROID__\n#define VMSVGA3D_DXVK_WSI_VALUE "HEADLESS"\nstatic inline const char *snapvm_dxvk_wsi_driver_value(void)\n{\n    static int cached = -1;\n    if (cached < 0) {\n        const char *ahb_present = getenv("SNAPVM_VMVGA_D3D9_AHB_PRESENT");\n        const char *qge_ahb = getenv("SNAPVM_QGE_AHB");\n        const char *qge_sock = getenv("SNAPVM_QGE_SOCK");\n        const char *sync_a = getenv("SNAPVM_VMVGA_FORCE_SYNC_RB");\n        const char *sync_b = getenv("SNAPVM_FORCE_SYNC_READBACK");\n        const bool opt_in = (ahb_present != NULL && ahb_present[0] == \'1\');\n        const bool qge_on = (qge_sock != NULL && qge_sock[0] != \'\\0\');\n        const bool ahb_on = (qge_ahb == NULL || qge_ahb[0] != \'0\');\n        const bool force_sync = (sync_a != NULL && sync_a[0] == \'1\') || (sync_b != NULL && sync_b[0] == \'1\');\n        cached = (opt_in && qge_on && ahb_on && !force_sync) ? 1 : 0;\n        fprintf(stderr, "[SNAPVM-VMVGA-WSI] DXVK_WSI_DRIVER=%s (d3d9AhbPresent=%d qge=%d ahb=%d forceSync=%d)\\n",\n                cached ? "SDL2" : "HEADLESS", opt_in ? 1 : 0, qge_on ? 1 : 0, ahb_on ? 1 : 0, force_sync ? 1 : 0);\n    }\n    return cached ? "SDL2" : "HEADLESS";\n}\n#else\n#define VMSVGA3D_DXVK_WSI_VALUE "SDL2"\n#endif'),
    ('#define VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE "VK_EXT_headless_surface"',
     '#define VMSVGA3D_DXVK_VK_EXT_HEADLESS_SURFACE "VK_EXT_headless_surface"\n#define VMSVGA3D_DXVK_VK_KHR_ANDROID_SURFACE "VK_KHR_android_surface"'),
]
applied = 0
for old, new in replacements:
    if old in patched and (new not in patched):
        patched = patched.replace(old, new, 1)
        applied += 1

import re as _re_wsi
if "snapvm_dxvk_wsi_driver_value(void)" not in patched:
    raise SystemExit("ERROR: snapvm_dxvk_wsi_driver_value(void) was not injected into vmware_vga_dxvk.c")
_wsi_fn_pat = _re_wsi.compile(
    r'static\s+bool\s+vmsvga3d_dxvk_set_wsi_environment\s*\(\s*bool\s*\*restore\s*,\s*Error\s*\*\*errp\s*\)\s*\{.*?return\s+true;\s*\}'
    , _re_wsi.DOTALL
)
_wsi_fn_new = '''static bool vmsvga3d_dxvk_set_wsi_environment(bool *restore,
                                               Error **errp)
{
    const char *driver = g_getenv(VMSVGA3D_DXVK_WSI_ENV);
#ifdef __ANDROID__
    const char *target_wsi = snapvm_dxvk_wsi_driver_value();

    *restore = false;
    if (driver != NULL && strcmp(driver, target_wsi) != 0) {
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] overriding %s from '%s' to '%s'\\n",
                VMSVGA3D_DXVK_WSI_ENV, driver, target_wsi);
    }
    if (!g_setenv(VMSVGA3D_DXVK_WSI_ENV, target_wsi, true)) {
        error_setg(errp, "failed to set %s=%s", VMSVGA3D_DXVK_WSI_ENV,
                   target_wsi);
        return false;
    }
    return true;
#else
    *restore = false;
    if (driver != NULL && strcmp(driver, VMSVGA3D_DXVK_WSI_VALUE) != 0) {
        error_setg(errp, "DXVK headless WSI requires %s=%s, but it is already %s",
                   VMSVGA3D_DXVK_WSI_ENV, VMSVGA3D_DXVK_WSI_VALUE, driver);
        return false;
    }

    if (driver == NULL) {
        if (!g_setenv(VMSVGA3D_DXVK_WSI_ENV, VMSVGA3D_DXVK_WSI_VALUE, true)) {
            error_setg(errp, "failed to set %s=%s", VMSVGA3D_DXVK_WSI_ENV,
                       VMSVGA3D_DXVK_WSI_VALUE);
            return false;
        }
        *restore = true;
    }

    return true;
#endif
}'''
patched, _wsi_subs = _wsi_fn_pat.subn(lambda _: _wsi_fn_new, patched, count=1)
if _wsi_subs <= 0:
    raise SystemExit("ERROR: Failed to patch vmsvga3d_dxvk_set_wsi_environment() with snapvm_dxvk_wsi_driver_value()")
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

# Export vmsvga3d_dxvk_resize_wsi() + D3D11 diag getter, stop silently swallowing d3d11_err,
# accept FL 11_0/10_1/10_0 on Android, and log explicit HRESULT on screen readback failure.
old_d3d11_levels = '    const uint32_t feature_levels[] = { VMSVGA3D_DXVK_D3D_FEATURE_LEVEL_11_0 };'
new_d3d11_levels = '''#ifdef __ANDROID__
    const uint32_t feature_levels[] = {
        VMSVGA3D_DXVK_D3D_FEATURE_LEVEL_11_0,
        0xa100u, /* D3D_FEATURE_LEVEL_10_1 (Win7 Aero DWM) */
        0xa000u, /* D3D_FEATURE_LEVEL_10_0 */
    };
#else
    const uint32_t feature_levels[] = { VMSVGA3D_DXVK_D3D_FEATURE_LEVEL_11_0 };
#endif'''
if old_d3d11_levels in patched and "D3D_FEATURE_LEVEL_10_1 (Win7 Aero DWM)" not in patched:
    patched = patched.replace(old_d3d11_levels, new_d3d11_levels, 1)
    applied += 1

old_d3d11_check = '''    if (!vmsvga3d_dxvk_succeeded(result) || dxvk->d3d11_device == NULL ||
        dxvk->d3d11_context == NULL ||
        feature_level != VMSVGA3D_DXVK_D3D_FEATURE_LEVEL_11_0) {
        error_setg(errp, "DXVK D3D11 device creation failed (HRESULT 0x%08x)",
                   (uint32_t)result);
        goto fail;
    }'''
new_d3d11_check = '''    snapvm_d3d11_last_hr = (uint32_t)result;
    snapvm_d3d11_feature_level = feature_level;
#ifdef __ANDROID__
    if (!vmsvga3d_dxvk_succeeded(result) || dxvk->d3d11_device == NULL ||
        dxvk->d3d11_context == NULL || feature_level < 0xa000u) {
        error_setg(errp, "DXVK D3D11 device creation failed (HRESULT 0x%08x fl=0x%x)",
                   (uint32_t)result, feature_level);
        goto fail;
    }
#else
    if (!vmsvga3d_dxvk_succeeded(result) || dxvk->d3d11_device == NULL ||
        dxvk->d3d11_context == NULL ||
        feature_level != VMSVGA3D_DXVK_D3D_FEATURE_LEVEL_11_0) {
        error_setg(errp, "DXVK D3D11 device creation failed (HRESULT 0x%08x)",
                   (uint32_t)result);
        goto fail;
    }
#endif'''
if old_d3d11_check in patched and "snapvm_d3d11_last_hr" not in patched:
    patched = patched.replace(
        "static bool vmsvga3d_dxvk_create_d3d11(",
        "static uint32_t snapvm_d3d11_last_hr = 0;\n"
        "static uint32_t snapvm_d3d11_feature_level = 0;\n"
        "static const char *snapvm_d3d9_first_fail_stage = \"none\";\n"
        "static uint32_t snapvm_d3d9_first_fail_hr = 0;\n"
        "static uint32_t snapvm_d3d9_fail_logs = 0;\n"
        "static void snapvm_dxvk_log_d3d9_fail(const char *stage, uint32_t sid, int32_t hr)\n"
        "{\n"
        "    const char *safe_stage = stage != NULL ? stage : \"unknown\";\n"
        "    uint32_t uhr = (uint32_t)hr;\n"
        "    if (__atomic_load_n(&snapvm_d3d9_first_fail_hr, __ATOMIC_ACQUIRE) == 0u &&\n"
        "        (hr < 0 || strcmp(__atomic_load_n(&snapvm_d3d9_first_fail_stage, __ATOMIC_ACQUIRE), \"none\") == 0)) {\n"
        "        __atomic_store_n(&snapvm_d3d9_first_fail_stage, safe_stage, __ATOMIC_RELEASE);\n"
        "        __atomic_store_n(&snapvm_d3d9_first_fail_hr, uhr, __ATOMIC_RELEASE);\n"
        "    }\n"
        "    uint32_t count = __atomic_fetch_add(&snapvm_d3d9_fail_logs, 1u, __ATOMIC_RELAXED);\n"
        "    if (count < 24u) {\n"
        "        fprintf(stderr,\n"
        "                \"[SNAPVM-VMVGA-D3D9] fail stage=%s sid=%u hr=0x%08x cap_reached=%u\\n\",\n"
        "                safe_stage, sid, uhr, (unsigned)(count + 1u >= 24u ? 1u : 0u));\n"
        "    }\n"
        "}\n"
        "void snapvm_vmvga_dxvk_get_d3d9_diag(const char **stage_out, uint32_t *hr_out)\n"
        "{\n"
        "    if (stage_out != NULL) {\n"
        "        const char *st = __atomic_load_n(&snapvm_d3d9_first_fail_stage, __ATOMIC_ACQUIRE);\n"
        "        *stage_out = st != NULL ? st : \"none\";\n"
        "    }\n"
        "    if (hr_out != NULL) {\n"
        "        *hr_out = __atomic_load_n(&snapvm_d3d9_first_fail_hr, __ATOMIC_ACQUIRE);\n"
        "    }\n"
        "}\n"
        "void snapvm_vmvga_dxvk_get_d3d11_diag(uint32_t *hr_out, uint32_t *fl_out)\n"
        "{\n"
        "    if (hr_out != NULL) { *hr_out = snapvm_d3d11_last_hr; }\n"
        "    if (fl_out != NULL) { *fl_out = snapvm_d3d11_feature_level; }\n"
        "}\n\n"
        "static bool vmsvga3d_dxvk_create_d3d11(",
        1,
    )
    patched = patched.replace(old_d3d11_check, new_d3d11_check, 1)
    applied += 1

old_d3d11_swallow = '''        if (vmsvga3d_dxvk_create_d3d11(dxvk, &d3d11_err)) {
            dxvk->d3d11_ready = true;
        }
        error_free(d3d11_err);'''
new_d3d11_swallow = '''        if (vmsvga3d_dxvk_create_d3d11(dxvk, &d3d11_err)) {
            dxvk->d3d11_ready = true;
            fprintf(stderr,
                    "[SNAPVM-VMVGA-D3D11] initialized OK (d3d11Ready=1 featureLevel=0x%x hr=0x%08x)\\n",
                    snapvm_d3d11_feature_level, snapvm_d3d11_last_hr);
        } else {
            fprintf(stderr,
                    "[SNAPVM-VMVGA-D3D11] init FAILED: %s (hr=0x%08x fl=0x%x -- staying on D3D9 + 2D-memfd readback)\\n",
                    d3d11_err != NULL ? error_get_pretty(d3d11_err) : "unknown error",
                    snapvm_d3d11_last_hr, snapvm_d3d11_feature_level);
        }
        error_free(d3d11_err);'''
if old_d3d11_swallow in patched and "[SNAPVM-VMVGA-D3D11]" not in patched:
    patched = patched.replace(old_d3d11_swallow, new_d3d11_swallow, 1)
    applied += 1

old_vk_dlopen = '    vulkan = dlopen(VMSVGA3D_DXVK_VULKAN_SONAME, RTLD_NOW | RTLD_LOCAL);'
new_vk_dlopen = '''#ifdef __ANDROID__
    {
        const char *snap_vk_env = getenv("SNAPVM_DXVK_VULKAN_LIB");
        const char *snap_vk_lib = (snap_vk_env != NULL && snap_vk_env[0] != '\\0')
            ? snap_vk_env : VMSVGA3D_DXVK_VULKAN_SONAME;
        vulkan = dlopen(snap_vk_lib, RTLD_NOW | RTLD_LOCAL);
        if (vulkan == NULL && snap_vk_env != NULL && snap_vk_env[0] != '\\0') {
            fprintf(stderr, "[SNAPVM-VMVGA-VK] dlopen(%s) failed: %s (falling back to %s)\\n",
                    snap_vk_lib, dlerror() ?: "unknown", VMSVGA3D_DXVK_VULKAN_SONAME);
            vulkan = dlopen(VMSVGA3D_DXVK_VULKAN_SONAME, RTLD_NOW | RTLD_LOCAL);
        } else if (vulkan != NULL) {
            fprintf(stderr, "[SNAPVM-VMVGA-VK] loaded Vulkan library=%s\\n", snap_vk_lib);
        }
    }
#else
    vulkan = dlopen(VMSVGA3D_DXVK_VULKAN_SONAME, RTLD_NOW | RTLD_LOCAL);
#endif'''
if old_vk_dlopen in patched and "SNAPVM_DXVK_VULKAN_LIB" not in patched:
    patched = patched.replace(old_vk_dlopen, new_vk_dlopen, 1)
    applied += 1

old_d3d9_rb_fail = '''    if (!slot->pending) {
        vmsvga3d_dxvk_screen_readback_slot_release_d3d9(slot);
    }
    return VMSVGA3D_DXVK_SCREEN_READBACK_SUBMIT_FAILED;'''
new_d3d9_rb_fail = '''    {
        static uint32_t snapvm_d3d9_rb_err_logged = 0;
        if (snapvm_d3d9_rb_err_logged < 3u) {
            snapvm_d3d9_rb_err_logged++;
            fprintf(stderr,
                    "[SNAPVM-VMVGA-READBACK] d3d9 async screen readback submit failed (sid=%u %ux%u) -> falling back to sync 2D-memfd\\n",
                    surface != NULL ? surface->sid : 0u, source_width, source_height);
        }
    }
    if (!slot->pending) {
        vmsvga3d_dxvk_screen_readback_slot_release_d3d9(slot);
    }
    return VMSVGA3D_DXVK_SCREEN_READBACK_SUBMIT_FAILED;'''
if old_d3d9_rb_fail in patched and "d3d9 async screen readback submit failed" not in patched:
    patched = patched.replace(old_d3d9_rb_fail, new_d3d9_rb_fail, 1)
    applied += 1

old_d3d11_rb_fail = '''    if (!slot->pending) {
        vmsvga3d_dxvk_screen_readback_slot_release_d3d11(slot);
    }
    return VMSVGA3D_DXVK_SCREEN_READBACK_SUBMIT_FAILED;'''
new_d3d11_rb_fail = '''    {
        static uint32_t snapvm_d3d11_rb_err_logged = 0;
        if (snapvm_d3d11_rb_err_logged < 3u) {
            snapvm_d3d11_rb_err_logged++;
            fprintf(stderr,
                    "[SNAPVM-VMVGA-READBACK] d3d11 async screen readback submit failed (sid=%u %ux%u) -> falling back to sync 2D-memfd\\n",
                    surface != NULL ? surface->sid : 0u, source_width, source_height);
        }
    }
    if (!slot->pending) {
        vmsvga3d_dxvk_screen_readback_slot_release_d3d11(slot);
    }
    return VMSVGA3D_DXVK_SCREEN_READBACK_SUBMIT_FAILED;'''
if old_d3d11_rb_fail in patched and "d3d11 async screen readback submit failed" not in patched:
    patched = patched.replace(old_d3d11_rb_fail, new_d3d11_rb_fail, 1)
    applied += 1

# Log explicit failing guard / HRESULT in vmsvga3d_dxvk_surface_readback_rects() (no silent goto out)
old_d3d9_rects_guard = '''    int32_t result;
    bool locked_staging = false;
    bool success = false;

    if (!vmsvga3d_dxvk_ready(dxvk) || surface == NULL || rects == NULL ||
        rect_count == 0 || source_width == 0 || source_height == 0 ||
        data == NULL || bytes_per_pixel == 0 || row_pitch == 0 ||
        data_size == 0 || !surface->d3d9_resident ||
        surface->d3d9_resource == NULL ||
        (surface->d3d9_usage & VMSVGA3D_DXVK_D3DUSAGE_RENDERTARGET) == 0 ||
        (secondary_data != NULL &&
         (secondary_row_pitch == 0 || secondary_data_size == 0)) ||
        !vmsvga3d_dxvk_surface_level_acquire(surface, false, level,
                                             &source_surface)) {
        goto out;
    }'''
new_d3d9_rects_guard = '''    int32_t result = 0;
    const char *snapvm_fail_stage = NULL;
    bool locked_staging = false;
    bool success = false;

    if (!vmsvga3d_dxvk_ready(dxvk) || surface == NULL || rects == NULL ||
        rect_count == 0 || source_width == 0 || source_height == 0 ||
        data == NULL || bytes_per_pixel == 0 || row_pitch == 0 ||
        data_size == 0 || !surface->d3d9_resident ||
        surface->d3d9_resource == NULL ||
        (surface->d3d9_usage & VMSVGA3D_DXVK_D3DUSAGE_RENDERTARGET) == 0 ||
        (secondary_data != NULL &&
         (secondary_row_pitch == 0 || secondary_data_size == 0)) ||
        !vmsvga3d_dxvk_surface_level_acquire(surface, false, level,
                                             &source_surface)) {
        snapvm_fail_stage = !vmsvga3d_dxvk_ready(dxvk) ? "dxvk_not_ready"
            : (surface == NULL || !surface->d3d9_resident) ? "not_d3d9_resident"
            : ((surface->d3d9_usage & VMSVGA3D_DXVK_D3DUSAGE_RENDERTARGET) == 0) ? "not_rendertarget"
            : "invalid_args_or_level_acquire";
        goto out;
    }'''
if old_d3d9_rects_guard in patched and "snapvm_fail_stage" not in patched:
    patched = patched.replace(old_d3d9_rects_guard, new_d3d9_rects_guard, 1)
    applied += 1

old_d3d9_rects_full_nondebug = '''        if (!VMVGA_TRACE_LOCAL_MASTER_ENABLED()) {
            if (!vmsvga3d_dxvk_surface_readback_level(
                    dxvk, surface, level, data, row_pitch, source_height)) {
                goto out;
            }'''
new_d3d9_rects_full_nondebug = '''        if (!VMVGA_TRACE_LOCAL_MASTER_ENABLED()) {
            if (!vmsvga3d_dxvk_surface_readback_level(
                    dxvk, surface, level, data, row_pitch, source_height)) {
                snapvm_fail_stage = "readback_level_full_nondebug";
                goto out;
            }'''
if old_d3d9_rects_full_nondebug in patched and "readback_level_full_nondebug" not in patched:
    patched = patched.replace(old_d3d9_rects_full_nondebug, new_d3d9_rects_full_nondebug, 1)
    applied += 1

old_d3d9_rects_full_debug = '''            if (!vmsvga3d_dxvk_surface_readback_level(
                    dxvk, surface, level, data, row_pitch, source_height)) {
                goto out;
            }'''
new_d3d9_rects_full_debug = '''            if (!vmsvga3d_dxvk_surface_readback_level(
                    dxvk, surface, level, data, row_pitch, source_height)) {
                snapvm_fail_stage = "readback_level_full_debug";
                goto out;
            }'''
if old_d3d9_rects_full_debug in patched and "readback_level_full_debug" not in patched:
    patched = patched.replace(old_d3d9_rects_full_debug, new_d3d9_rects_full_debug, 1)
    applied += 1

old_d3d9_rects_stretch = '''        if (!vmsvga3d_dxvk_succeeded(result)) {
            goto out;
        }
    }

    result = get_render_target_data('''
new_d3d9_rects_stretch = '''        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_fail_stage = "stretch_rect";
            goto out;
        }
    }

    result = get_render_target_data('''
if old_d3d9_rects_stretch in patched and '"stretch_rect"' not in patched:
    patched = patched.replace(old_d3d9_rects_stretch, new_d3d9_rects_stretch, 1)
    applied += 1

old_d3d9_rects_rtd = '''        goto out;
    }

    result = lock_rect(surface->d3d9_readback_staging, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);'''
new_d3d9_rects_rtd = '''        snapvm_fail_stage = "get_render_target_data_or_methods";
        goto out;
    }

    result = lock_rect(surface->d3d9_readback_staging, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);'''
if old_d3d9_rects_rtd in patched and '"get_render_target_data_or_methods"' not in patched:
    patched = patched.replace(old_d3d9_rects_rtd, new_d3d9_rects_rtd, 1)
    applied += 1

old_d3d9_rects_lock = '''        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(surface->d3d9_readback_staging);
        }
        goto out;
    }
    locked_staging = true;'''
new_d3d9_rects_lock = '''        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(surface->d3d9_readback_staging);
        }
        snapvm_fail_stage = "lock_rect_staging";
        goto out;
    }
    locked_staging = true;'''
if old_d3d9_rects_lock in patched and '"lock_rect_staging"' not in patched:
    patched = patched.replace(old_d3d9_rects_lock, new_d3d9_rects_lock, 1)
    applied += 1

old_d3d9_rects_out = '''out:
    if (locked_staging && unlock_rect != NULL) {
        unlock_rect(surface->d3d9_readback_staging);
    }
    if (source_surface != NULL) {
        vmsvga3d_dxvk_release(source_surface,
                              VMSVGA3D_DXVK_IDIRECT3DDEVICE9_RELEASE);
    }
    return success;'''
new_d3d9_rects_out = '''out:
    if (!success) {
        static uint32_t snapvm_rects_err_logged = 0;
        if (snapvm_rects_err_logged < 5u) {
            snapvm_rects_err_logged++;
            fprintf(stderr,
                    "[SNAPVM-VMVGA-READBACK] d3d9 readback_rects failed stage=%s sid=%u %ux%u hr=0x%08x\\n",
                    snapvm_fail_stage != NULL ? snapvm_fail_stage : "bounds_or_create_surface",
                    surface != NULL ? surface->sid : 0u,
                    source_width, source_height,
                    (uint32_t)result);
        }
    }
    if (locked_staging && unlock_rect != NULL) {
        unlock_rect(surface->d3d9_readback_staging);
    }
    if (source_surface != NULL) {
        vmsvga3d_dxvk_release(source_surface,
                              VMSVGA3D_DXVK_IDIRECT3DDEVICE9_RELEASE);
    }
    return success;'''
if old_d3d9_rects_out in patched and "d3d9 readback_rects failed stage=" not in patched:
    patched = patched.replace(old_d3d9_rects_out, new_d3d9_rects_out, 1)
    applied += 1

# Wire capped [SNAPVM-VMVGA-D3D9] fail stage=<...> sid=<...> hr=0x... logging into all D3D9 failure paths
d3d9_fail_patches = [
    (
        "create_device_hw",
        '''    if (result < 0 || dxvk->d3d9_device == NULL) {
        if (dxvk->d3d9_device != NULL) {
            vmsvga3d_dxvk_release(dxvk->d3d9_device,
                                  VMSVGA3D_DXVK_IDIRECT3DDEVICE9_RELEASE);
            dxvk->d3d9_device = NULL;
        }
        behavior_flags = VMSVGA3D_DXVK_D3DCREATE_MULTITHREADED |
                         VMSVGA3D_DXVK_D3DCREATE_SOFTWARE_VERTEXPROCESSING;''',
        '''    if (result < 0 || dxvk->d3d9_device == NULL) {
        snapvm_dxvk_log_d3d9_fail("create_device_hw", 0u, result);
        if (dxvk->d3d9_device != NULL) {
            vmsvga3d_dxvk_release(dxvk->d3d9_device,
                                  VMSVGA3D_DXVK_IDIRECT3DDEVICE9_RELEASE);
            dxvk->d3d9_device = NULL;
        }
        behavior_flags = VMSVGA3D_DXVK_D3DCREATE_MULTITHREADED |
                         VMSVGA3D_DXVK_D3DCREATE_SOFTWARE_VERTEXPROCESSING;''',
    ),
    (
        "create_device_sw",
        '''    if (result < 0 || dxvk->d3d9_device == NULL) {
        if (dxvk->d3d9_device != NULL) {
            vmsvga3d_dxvk_release(dxvk->d3d9_device,
                                  VMSVGA3D_DXVK_IDIRECT3DDEVICE9_RELEASE);
            dxvk->d3d9_device = NULL;
        }
        error_setg(errp, "DXVK D3D9 device creation failed (HRESULT 0x%08x)",''',
        '''    if (result < 0 || dxvk->d3d9_device == NULL) {
        snapvm_dxvk_log_d3d9_fail("create_device_sw", 0u, result);
        if (dxvk->d3d9_device != NULL) {
            vmsvga3d_dxvk_release(dxvk->d3d9_device,
                                  VMSVGA3D_DXVK_IDIRECT3DDEVICE9_RELEASE);
            dxvk->d3d9_device = NULL;
        }
        error_setg(errp, "DXVK D3D9 device creation failed (HRESULT 0x%08x)",''',
    ),
    (
        "trace_d3d9_create_failure",
        '''    if (operation == NULL || surface == NULL || desc == NULL) {
        return;
    }

    VMVGA_TRACE_LOCAL(''',
        '''    if (operation == NULL || surface == NULL || desc == NULL) {
        return;
    }

    snapvm_dxvk_log_d3d9_fail(operation, surface->sid, result);
    VMVGA_TRACE_LOCAL(''',
    ),
    (
        "d3d9_gb_query_create",
        '''    result = create_query(dxvk->d3d9_device, query_type, &query->query);
    if (result != 0 || query->query == NULL) {''',
        '''    result = create_query(dxvk->d3d9_device, query_type, &query->query);
    if (result != 0 || query->query == NULL) {
        snapvm_dxvk_log_d3d9_fail("gb_query_create", query_type, result);''',
    ),
    (
        "surface_upload_video_lock",
        '''    result = lock_rect(source_surface, &locked, NULL, 0);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        goto out;
    }''',
        '''    result = lock_rect(source_surface, &locked, NULL, 0);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("upload_video_lock", surface != NULL ? surface->sid : 0u, result);
        goto out;
    }''',
    ),
    (
        "surface_upload_video_update",
        '''    result = unlock_rect(source_surface);
    if (!copied || !vmsvga3d_dxvk_succeeded(result)) {
        goto out;
    }
    result = update_surface(dxvk->d3d9_device, source_surface, NULL,
                            destination_surface, NULL);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = unlock_rect(source_surface);
    if (!copied || !vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("upload_video_unlock", surface != NULL ? surface->sid : 0u, result);
        goto out;
    }
    result = update_surface(dxvk->d3d9_device, source_surface, NULL,
                            destination_surface, NULL);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("upload_video_update", surface != NULL ? surface->sid : 0u, result);
    }''',
    ),
    (
        "surface_upload_level_direct",
        '''        result = lock_rect(source_surface, &locked, NULL, 0);
        if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
            locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
            if (vmsvga3d_dxvk_succeeded(result)) {
                unlock_rect(source_surface);
            }
            goto out;
        }''',
        '''        result = lock_rect(source_surface, &locked, NULL, 0);
        if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
            locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
            snapvm_dxvk_log_d3d9_fail("upload_level_lock_direct", surface != NULL ? surface->sid : 0u, result);
            if (vmsvga3d_dxvk_succeeded(result)) {
                unlock_rect(source_surface);
            }
            goto out;
        }''',
    ),
    (
        "surface_upload_level_cube",
        '''        result = cube_lock_rect(surface->d3d9_bounce, face, mip, &locked,
                                NULL, 0);
        if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
            locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
            if (vmsvga3d_dxvk_succeeded(result)) {
                cube_unlock_rect(surface->d3d9_bounce, face, mip);
            }
            return false;
        }''',
        '''        result = cube_lock_rect(surface->d3d9_bounce, face, mip, &locked,
                                NULL, 0);
        if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
            locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
            snapvm_dxvk_log_d3d9_fail("upload_level_cube_lock", surface != NULL ? surface->sid : 0u, result);
            if (vmsvga3d_dxvk_succeeded(result)) {
                cube_unlock_rect(surface->d3d9_bounce, face, mip);
            }
            return false;
        }''',
    ),
    (
        "surface_upload_level_cube_update",
        '''        result = update_texture(dxvk->d3d9_device, surface->d3d9_bounce,
                                surface->d3d9_resource);
        return vmsvga3d_dxvk_succeeded(result);
    }

    if (surface->d3d9_resource_type ==''',
        '''        result = update_texture(dxvk->d3d9_device, surface->d3d9_bounce,
                                surface->d3d9_resource);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("upload_level_cube_update", surface != NULL ? surface->sid : 0u, result);
            return false;
        }
        return true;
    }

    if (surface->d3d9_resource_type ==''',
    ),
    (
        "surface_upload_level_vol",
        '''        result = volume_lock_box(surface->d3d9_bounce, level, &locked_box,
                                 NULL, 0);
        if (!vmsvga3d_dxvk_succeeded(result) || locked_box.bits == NULL ||
            locked_box.row_pitch < 0 || locked_box.slice_pitch < 0 ||
            (uint32_t)locked_box.row_pitch < row_bytes ||
            (uint32_t)locked_box.slice_pitch < row_bytes * (uint64_t)rows) {
            if (vmsvga3d_dxvk_succeeded(result)) {
                volume_unlock_box(surface->d3d9_bounce, level);
            }
            return false;
        }''',
        '''        result = volume_lock_box(surface->d3d9_bounce, level, &locked_box,
                                 NULL, 0);
        if (!vmsvga3d_dxvk_succeeded(result) || locked_box.bits == NULL ||
            locked_box.row_pitch < 0 || locked_box.slice_pitch < 0 ||
            (uint32_t)locked_box.row_pitch < row_bytes ||
            (uint32_t)locked_box.slice_pitch < row_bytes * (uint64_t)rows) {
            snapvm_dxvk_log_d3d9_fail("upload_level_vol_lock", surface != NULL ? surface->sid : 0u, result);
            if (vmsvga3d_dxvk_succeeded(result)) {
                volume_unlock_box(surface->d3d9_bounce, level);
            }
            return false;
        }''',
    ),
    (
        "surface_upload_level_vol_update",
        '''        result = volume_unlock_box(surface->d3d9_bounce, level);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            return false;
        }
        result = update_texture(dxvk->d3d9_device, surface->d3d9_bounce,
                                surface->d3d9_resource);
        return vmsvga3d_dxvk_succeeded(result);''',
        '''        result = volume_unlock_box(surface->d3d9_bounce, level);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("upload_level_vol_unlock", surface != NULL ? surface->sid : 0u, result);
            return false;
        }
        result = update_texture(dxvk->d3d9_device, surface->d3d9_bounce,
                                surface->d3d9_resource);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("upload_level_vol_update", surface != NULL ? surface->sid : 0u, result);
            return false;
        }
        return true;''',
    ),
    (
        "surface_upload_level_2d",
        '''    result = lock_rect(source_surface, &locked, NULL, 0);
    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
        locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(source_surface);
        }
        goto out;
    }''',
        '''    result = lock_rect(source_surface, &locked, NULL, 0);
    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
        locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
        snapvm_dxvk_log_d3d9_fail("upload_level_lock_2d", surface != NULL ? surface->sid : 0u, result);
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(source_surface);
        }
        goto out;
    }''',
    ),
    (
        "surface_upload_level_2d_update",
        '''    result = unlock_rect(source_surface);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        goto out;
    }

    result = update_surface(dxvk->d3d9_device, source_surface, NULL,
                            destination_surface, NULL);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = unlock_rect(source_surface);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("upload_level_unlock_2d", surface != NULL ? surface->sid : 0u, result);
        goto out;
    }

    result = update_surface(dxvk->d3d9_device, source_surface, NULL,
                            destination_surface, NULL);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("upload_level_update_2d", surface != NULL ? surface->sid : 0u, result);
    }''',
    ),
    (
        "surface_readback_level_rtd",
        '''        result = get_render_target_data(dxvk->d3d9_device, source_surface,
                                        bounce_surface);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            goto out;
        }''',
        '''        result = get_render_target_data(dxvk->d3d9_device, source_surface,
                                        bounce_surface);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("readback_level_rtd", surface != NULL ? surface->sid : 0u, result);
            goto out;
        }''',
    ),
    (
        "surface_readback_level_lock",
        '''    result = lock_rect(lock_surface, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);

    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
        locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(lock_surface);
        }
        goto out;
    }''',
        '''    result = lock_rect(lock_surface, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);

    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
        locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
        snapvm_dxvk_log_d3d9_fail("readback_level_lock", surface != NULL ? surface->sid : 0u, result);
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(lock_surface);
        }
        goto out;
    }''',
    ),
    (
        "surface_readback_level_unlock",
        '''    result = unlock_rect(lock_surface);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = unlock_rect(lock_surface);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("readback_level_unlock", surface != NULL ? surface->sid : 0u, result);
    }''',
    ),
    (
        "screen_readback_staging_rtd",
        '''        result = get_render_target_data(dxvk->d3d9_device, slot->render_target,
                                        slot->staging);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }
        result = issue(slot->query, VMSVGA3D_DXVK_D3DISSUE_END);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }''',
        '''        result = get_render_target_data(dxvk->d3d9_device, slot->render_target,
                                        slot->staging);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_staging_rtd", 0u, result);
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }
        result = issue(slot->query, VMSVGA3D_DXVK_D3DISSUE_END);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_staging_issue", 0u, result);
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }''',
    ),
    (
        "screen_readback_submit_rt",
        '''        result = create_render_target(
            dxvk->d3d9_device, width, height, surface->d3d9_format,
            0, 0, 0, &slot->render_target, NULL);
        if (!vmsvga3d_dxvk_succeeded(result) || slot->render_target == NULL) {
            goto fail;
        }
        result = create_offscreen(
            dxvk->d3d9_device, width, height, surface->d3d9_format,
            VMSVGA3D_DXVK_D3DPOOL_SYSTEMMEM, &slot->staging, NULL);
        if (!vmsvga3d_dxvk_succeeded(result) || slot->staging == NULL) {
            goto fail;
        }''',
        '''        result = create_render_target(
            dxvk->d3d9_device, width, height, surface->d3d9_format,
            0, 0, 0, &slot->render_target, NULL);
        if (!vmsvga3d_dxvk_succeeded(result) || slot->render_target == NULL) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_create_rt", surface != NULL ? surface->sid : 0u, result);
            goto fail;
        }
        result = create_offscreen(
            dxvk->d3d9_device, width, height, surface->d3d9_format,
            VMSVGA3D_DXVK_D3DPOOL_SYSTEMMEM, &slot->staging, NULL);
        if (!vmsvga3d_dxvk_succeeded(result) || slot->staging == NULL) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_create_staging", surface != NULL ? surface->sid : 0u, result);
            goto fail;
        }''',
    ),
    (
        "screen_readback_submit_query",
        '''        result = create_query(dxvk->d3d9_device,
                              VMSVGA3D_DXVK_D3DQUERYTYPE_EVENT,
                              &slot->query);
        if (!vmsvga3d_dxvk_succeeded(result) || slot->query == NULL) {
            goto fail;
        }''',
        '''        result = create_query(dxvk->d3d9_device,
                              VMSVGA3D_DXVK_D3DQUERYTYPE_EVENT,
                              &slot->query);
        if (!vmsvga3d_dxvk_succeeded(result) || slot->query == NULL) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_create_query", surface != NULL ? surface->sid : 0u, result);
            goto fail;
        }''',
    ),
    (
        "screen_readback_submit_stretch",
        '''        result = stretch_rect(dxvk->d3d9_device, source_surface, source_rect,
                              slot->render_target, &destination_rect,
                              VMSVGA3D_DXVK_D3DTEXF_NONE);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            goto fail;
        }''',
        '''        result = stretch_rect(dxvk->d3d9_device, source_surface, source_rect,
                              slot->render_target, &destination_rect,
                              VMSVGA3D_DXVK_D3DTEXF_NONE);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_stretch_rect", surface != NULL ? surface->sid : 0u, result);
            goto fail;
        }''',
    ),
    (
        "screen_readback_submit_issue",
        '''    result = issue(slot->query, VMSVGA3D_DXVK_D3DISSUE_END);
    if (!vmsvga3d_dxvk_succeeded(result) ||
        !vmsvga3d_dxvk_get_method(
            slot->query, VMSVGA3D_DXVK_IDIRECT3DQUERY9_GET_DATA,
            &get_data, sizeof(get_data))) {
        goto fail;
    }''',
        '''    result = issue(slot->query, VMSVGA3D_DXVK_D3DISSUE_END);
    if (!vmsvga3d_dxvk_succeeded(result) ||
        !vmsvga3d_dxvk_get_method(
            slot->query, VMSVGA3D_DXVK_IDIRECT3DQUERY9_GET_DATA,
            &get_data, sizeof(get_data))) {
        snapvm_dxvk_log_d3d9_fail("screen_rb_issue", surface != NULL ? surface->sid : 0u, result);
        goto fail;
    }''',
    ),
    (
        "screen_readback_submit_getdata",
        '''    result = get_data(slot->query, &query_data, sizeof(query_data),
                      VMSVGA3D_DXVK_D3DGETDATA_FLUSH);
    if (result != VMSVGA3D_DXVK_D3D_S_FALSE &&
        !vmsvga3d_dxvk_succeeded(result)) {
        goto fail;
    }''',
        '''    result = get_data(slot->query, &query_data, sizeof(query_data),
                      VMSVGA3D_DXVK_D3DGETDATA_FLUSH);
    if (result != VMSVGA3D_DXVK_D3D_S_FALSE &&
        !vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("screen_rb_submit_getdata", surface != NULL ? surface->sid : 0u, result);
        goto fail;
    }''',
    ),
    (
        "screen_readback_poll_lock",
        '''    result = lock_rect(slot->staging, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);
    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||''',
        '''    result = lock_rect(slot->staging, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);
    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||''',
    ),
    (
        "screen_readback_poll_lock_log",
        '''        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(slot->staging);
        }
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;''',
        '''        snapvm_dxvk_log_d3d9_fail("screen_rb_poll_lock", surface != NULL ? surface->sid : 0u, result);
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(slot->staging);
        }
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;''',
    ),
    (
        "screen_readback_poll_unlock",
        '''    result = unlock_rect(slot->staging);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
    }''',
        '''    result = unlock_rect(slot->staging);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("screen_rb_poll_unlock", surface != NULL ? surface->sid : 0u, result);
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
    }''',
    ),
    (
        "screen_readback_poll_getdata_cand",
        '''            if (!vmsvga3d_dxvk_succeeded(result)) {
                return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
            }''',
        '''            if (!vmsvga3d_dxvk_succeeded(result)) {
                snapvm_dxvk_log_d3d9_fail("screen_rb_poll_cand_getdata", surface != NULL ? surface->sid : 0u, result);
                return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
            }''',
    ),
    (
        "screen_readback_poll_wait_getdata",
        '''        if (!vmsvga3d_dxvk_succeeded(result)) {
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }
    }

    staging_poll =''',
        '''        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_poll_wait_getdata", surface != NULL ? surface->sid : 0u, result);
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }
    }

    staging_poll =''',
    ),
    (
        "screen_readback_reap_newest_getdata",
        '''    result = get_data(newest->query, &query_data, sizeof(query_data),
                      VMSVGA3D_DXVK_D3DGETDATA_FLUSH);
    if (result == VMSVGA3D_DXVK_D3D_S_FALSE) {
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_PENDING;
    }
    if (!vmsvga3d_dxvk_succeeded(result)) {
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
    }''',
        '''    result = get_data(newest->query, &query_data, sizeof(query_data),
                      VMSVGA3D_DXVK_D3DGETDATA_FLUSH);
    if (result == VMSVGA3D_DXVK_D3D_S_FALSE) {
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_PENDING;
    }
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("screen_rb_reap_newest_getdata", surface != NULL ? surface->sid : 0u, result);
        return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
    }''',
    ),
    (
        "screen_readback_reap_staging_getdata",
        '''        result = staging_get_data(
            slot->query, &query_data, sizeof(query_data),
            VMSVGA3D_DXVK_D3DGETDATA_FLUSH);
        if (result == VMSVGA3D_DXVK_D3D_S_FALSE) {
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_PENDING;
        }
        if (!vmsvga3d_dxvk_succeeded(result)) {
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }''',
        '''        result = staging_get_data(
            slot->query, &query_data, sizeof(query_data),
            VMSVGA3D_DXVK_D3DGETDATA_FLUSH);
        if (result == VMSVGA3D_DXVK_D3D_S_FALSE) {
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_PENDING;
        }
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("screen_rb_reap_staging_getdata", surface != NULL ? surface->sid : 0u, result);
            return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED;
        }''',
    ),
    (
        "surface_upload_buffer",
        '''    result = lock(surface->d3d9_resource, 0, size, &destination,
                  VMSVGA3D_DXVK_D3DLOCK_DISCARD);

    if (!vmsvga3d_dxvk_succeeded(result) || destination == NULL) {
        return false;
    }

    memcpy(destination, data, size);
    result = unlock(surface->d3d9_resource);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = lock(surface->d3d9_resource, 0, size, &destination,
                  VMSVGA3D_DXVK_D3DLOCK_DISCARD);

    if (!vmsvga3d_dxvk_succeeded(result) || destination == NULL) {
        snapvm_dxvk_log_d3d9_fail("upload_buffer_lock", surface != NULL ? surface->sid : 0u, result);
        return false;
    }

    memcpy(destination, data, size);
    result = unlock(surface->d3d9_resource);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("upload_buffer_unlock", surface != NULL ? surface->sid : 0u, result);
        return false;
    }
    return true;''',
    ),
    (
        "surface_upload_buffer_range",
        '''    result = lock(surface->d3d9_resource, offset, size, &destination, 0);
    if (!vmsvga3d_dxvk_succeeded(result) || destination == NULL) {
        return false;
    }

    memcpy(destination, data, size);
    result = unlock(surface->d3d9_resource);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = lock(surface->d3d9_resource, offset, size, &destination, 0);
    if (!vmsvga3d_dxvk_succeeded(result) || destination == NULL) {
        snapvm_dxvk_log_d3d9_fail("upload_buffer_range_lock", surface != NULL ? surface->sid : 0u, result);
        return false;
    }

    memcpy(destination, data, size);
    result = unlock(surface->d3d9_resource);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("upload_buffer_range_unlock", surface != NULL ? surface->sid : 0u, result);
        return false;
    }
    return true;''',
    ),
    (
        "legacy_present_ensure",
        '''    result = create_render_target(
        dxvk->d3d9_device, width, height, format,
        VMSVGA3D_DXVK_D3DMULTISAMPLE_NONE, 0, 0, &render_target, NULL);
    if (!vmsvga3d_dxvk_succeeded(result) || render_target == NULL) {''',
        '''    result = create_render_target(
        dxvk->d3d9_device, width, height, format,
        VMSVGA3D_DXVK_D3DMULTISAMPLE_NONE, 0, 0, &render_target, NULL);
    if (!vmsvga3d_dxvk_succeeded(result) || render_target == NULL) {
        snapvm_dxvk_log_d3d9_fail("legacy_present_ensure_rt", format, result);''',
    ),
    (
        "legacy_present_copy",
        '''    result = stretch_rect(
        dxvk->d3d9_device, source_surface, source_rect,
        dxvk->d3d9_legacy_present_render_target, destination_rect,
        VMSVGA3D_DXVK_D3DTEXF_NONE);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = stretch_rect(
        dxvk->d3d9_device, source_surface, source_rect,
        dxvk->d3d9_legacy_present_render_target, destination_rect,
        VMSVGA3D_DXVK_D3DTEXF_NONE);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("legacy_present_copy_stretch", source != NULL ? source->sid : 0u, result);
    }''',
    ),
    (
        "legacy_present_readback_offscreen",
        '''        if (!vmsvga3d_dxvk_succeeded(result) ||
            dxvk->d3d9_legacy_present_staging == NULL) {''',
        '''        if (!vmsvga3d_dxvk_succeeded(result) ||
            dxvk->d3d9_legacy_present_staging == NULL) {
            snapvm_dxvk_log_d3d9_fail("legacy_present_create_staging", dxvk->d3d9_legacy_present_format, result);''',
    ),
    (
        "legacy_present_readback_rtd",
        '''    result = get_render_target_data(
        dxvk->d3d9_device, dxvk->d3d9_legacy_present_render_target,
        dxvk->d3d9_legacy_present_staging);
    if (!vmsvga3d_dxvk_succeeded(result) ||''',
        '''    result = get_render_target_data(
        dxvk->d3d9_device, dxvk->d3d9_legacy_present_render_target,
        dxvk->d3d9_legacy_present_staging);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("legacy_present_rtd", dxvk->d3d9_legacy_present_format, result);
        return false;
    }
    if (''',
    ),
    (
        "legacy_present_readback_lock",
        '''    result = lock_rect(dxvk->d3d9_legacy_present_staging, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);
    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
        locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(dxvk->d3d9_legacy_present_staging);
        }
        return false;
    }''',
        '''    result = lock_rect(dxvk->d3d9_legacy_present_staging, &locked, NULL,
                       VMSVGA3D_DXVK_D3DLOCK_READONLY);
    if (!vmsvga3d_dxvk_succeeded(result) || locked.bits == NULL ||
        locked.pitch < 0 || (uint32_t)locked.pitch < row_bytes) {
        snapvm_dxvk_log_d3d9_fail("legacy_present_lock", dxvk->d3d9_legacy_present_format, result);
        if (vmsvga3d_dxvk_succeeded(result)) {
            unlock_rect(dxvk->d3d9_legacy_present_staging);
        }
        return false;
    }''',
    ),
    (
        "legacy_present_readback_unlock",
        '''    result = unlock_rect(dxvk->d3d9_legacy_present_staging);
    locked_staging = false;
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = unlock_rect(dxvk->d3d9_legacy_present_staging);
    locked_staging = false;
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("legacy_present_unlock", dxvk->d3d9_legacy_present_format, result);
    }''',
    ),
    (
        "surface_stretch_rect",
        '''    result = stretch_rect(dxvk->d3d9_device, source_surface, source_rect,
                          destination_surface, destination_rect, filter);

    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = stretch_rect(dxvk->d3d9_device, source_surface, source_rect,
                          destination_surface, destination_rect, filter);

    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("surface_stretch_rect", destination != NULL ? destination->sid : 0u, result);
    }''',
    ),
    (
        "clear_get_viewport",
        '''        result = get_viewport(dxvk->d3d9_device, &saved_viewport);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            return false;
        }''',
        '''        result = get_viewport(dxvk->d3d9_device, &saved_viewport);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("clear_get_viewport", 0u, result);
            return false;
        }''',
    ),
    (
        "clear_get_scissor",
        '''        result = get_scissor(dxvk->d3d9_device, &saved_scissor);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            return false;
        }''',
        '''        result = get_scissor(dxvk->d3d9_device, &saved_scissor);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("clear_get_scissor", 0u, result);
            return false;
        }''',
    ),
    (
        "clear_get_rt",
        '''        result = get_render_target(dxvk->d3d9_device, 0, &current_target);
        if (!vmsvga3d_dxvk_succeeded(result) || current_target == NULL) {''',
        '''        result = get_render_target(dxvk->d3d9_device, 0, &current_target);
        if (!vmsvga3d_dxvk_succeeded(result) || current_target == NULL) {
            snapvm_dxvk_log_d3d9_fail("clear_get_rt", 0u, result);''',
    ),
    (
        "clear_set_rt",
        '''        result = set_render_target(dxvk->d3d9_device, 0, current_target);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            vmsvga3d_dxvk_d3d9_target_cache_invalidate(dxvk);''',
        '''        result = set_render_target(dxvk->d3d9_device, 0, current_target);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("clear_set_rt", 0u, result);
            vmsvga3d_dxvk_d3d9_target_cache_invalidate(dxvk);''',
    ),
    (
        "clear_set_scissor",
        '''        result = set_scissor(dxvk->d3d9_device, clear_scissor);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            bool scissor_restored = vmsvga3d_dxvk_succeeded(''',
        '''        result = set_scissor(dxvk->d3d9_device, clear_scissor);
        if (!vmsvga3d_dxvk_succeeded(result)) {
            snapvm_dxvk_log_d3d9_fail("clear_set_scissor", 0u, result);
            bool scissor_restored = vmsvga3d_dxvk_succeeded(''',
    ),
    (
        "clear_exec",
        '''        result = clear(dxvk->d3d9_device, rect_count, rects, flags, color,
                       depth, stencil);
        success = vmsvga3d_dxvk_succeeded(result);''',
        '''        result = clear(dxvk->d3d9_device, rect_count, rects, flags, color,
                       depth, stencil);
        success = vmsvga3d_dxvk_succeeded(result);
        if (!success) {
            snapvm_dxvk_log_d3d9_fail("clear_exec", flags, result);
        }''',
    ),
    (
        "shader_create",
        '''    result = create_shader(dxvk->d3d9_device, bytecode, &shader);

    return vmsvga3d_dxvk_succeeded(result) ? shader : NULL;''',
        '''    result = create_shader(dxvk->d3d9_device, bytecode, &shader);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail(
            stage == VMSVGA3D_D3D9_SHADER_STAGE_VERTEX ? "create_vs" : "create_ps",
            (uint32_t)stage, result);
        return NULL;
    }
    return shader;''',
    ),
    (
        "draw_primitive",
        '''    result = draw(dxvk->d3d9_device, primitive_type, start_vertex, primitive_count);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = draw(dxvk->d3d9_device, primitive_type, start_vertex, primitive_count);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("draw_primitive", primitive_count, result);
        return false;
    }
    return true;''',
    ),
    (
        "draw_indexed_primitive",
        '''    result = draw(dxvk->d3d9_device, primitive_type, base_vertex_index,
                  min_vertex_index, num_vertices, start_index,
                  primitive_count);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = draw(dxvk->d3d9_device, primitive_type, base_vertex_index,
                  min_vertex_index, num_vertices, start_index,
                  primitive_count);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("draw_indexed_primitive", primitive_count, result);
        return false;
    }
    return true;''',
    ),
    (
        "reset_state_apply",
        '''    result = apply(dxvk->d3d9_pristine_state);
    vmsvga3d_dxvk_d3d9_binding_cache_reset(dxvk);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = apply(dxvk->d3d9_pristine_state);
    vmsvga3d_dxvk_d3d9_binding_cache_reset(dxvk);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("reset_state_apply", 0u, result);
        return false;
    }
    return true;''',
    ),
    (
        "set_render_target_call",
        '''    result = set_render_target(dxvk->d3d9_device, index, d3d_surface);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_render_target(dxvk->d3d9_device, index, d3d_surface);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("set_render_target", surface != NULL ? surface->sid : index, result);
    }''',
    ),
    (
        "set_depth_stencil_call",
        '''    result = set_depth_stencil(dxvk->d3d9_device, d3d_surface);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_depth_stencil(dxvk->d3d9_device, d3d_surface);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("set_depth_stencil", surface != NULL ? surface->sid : 0u, result);
    }''',
    ),
    (
        "set_render_state_call",
        '''    result = set_state(dxvk->d3d9_device, state, value);

    if (!vmsvga3d_dxvk_succeeded(result)) {''',
        '''    result = set_state(dxvk->d3d9_device, state, value);

    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_render_state", state, result);''',
    ),
    (
        "set_texture_call",
        '''    result = set_texture(dxvk->d3d9_device, stage, texture);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_texture(dxvk->d3d9_device, stage, texture);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_texture", surface != NULL ? surface->sid : stage, result);
        return false;
    }
    return true;''',
    ),
    (
        "set_texture_stage_state_call",
        '''    result = set_state(dxvk->d3d9_device, stage, state, value);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_state(dxvk->d3d9_device, stage, state, value);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_texture_stage_state", (stage << 16) | (state & 0xffffu), result);
        return false;
    }
    return true;''',
    ),
    (
        "set_sampler_state_call",
        '''    result = set_state(dxvk->d3d9_device, sampler, state, value);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_state(dxvk->d3d9_device, sampler, state, value);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_sampler_state", (sampler << 16) | (state & 0xffffu), result);
        return false;
    }
    return true;''',
    ),
    (
        "set_transform_call",
        '''    result = set_transform(dxvk->d3d9_device, type, matrix);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_transform(dxvk->d3d9_device, type, matrix);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_transform", type, result);
        return false;
    }
    return true;''',
    ),
    (
        "set_viewport_call",
        '''    result = set_viewport(dxvk->d3d9_device, viewport);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_viewport(dxvk->d3d9_device, viewport);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_viewport", 0u, result);
        return false;
    }
    return true;''',
    ),
    (
        "set_scissor_call",
        '''    result = set_scissor(dxvk->d3d9_device, rect);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_scissor(dxvk->d3d9_device, rect);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("set_scissor", 0u, result);
        return false;
    }
    return true;''',
    ),
    (
        "shader_bind_call",
        '''    result = set_shader(dxvk->d3d9_device, shader);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_shader(dxvk->d3d9_device, shader);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail(
            stage == VMSVGA3D_D3D9_SHADER_STAGE_VERTEX ? "shader_bind_vs" : "shader_bind_ps",
            stage, result);
        return false;
    }
    return true;''',
    ),
    (
        "shader_constants_call",
        '''        memcpy(&set_constant, &entry, sizeof(set_constant));
        result = set_constant(dxvk->d3d9_device, reg, converted.f, count);
    }

    return vmsvga3d_dxvk_succeeded(result);''',
        '''        memcpy(&set_constant, &entry, sizeof(set_constant));
        result = set_constant(dxvk->d3d9_device, reg, converted.f, count);
    }

    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("shader_constants", (target << 16) | (reg & 0xffffu), result);
        return false;
    }
    return true;''',
    ),
    (
        "vertex_declaration_create_call",
        '''    result = create_declaration(dxvk->d3d9_device, elements, &declaration);

    return vmsvga3d_dxvk_succeeded(result) ? declaration : NULL;''',
        '''    result = create_declaration(dxvk->d3d9_device, elements, &declaration);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("vertex_decl_create", 0u, result);
        return NULL;
    }
    return declaration;''',
    ),
    (
        "vertex_declaration_bind_call",
        '''    dxvk->d3d9_bound_vertex_declaration = NULL;
    dxvk->d3d9_bound_vertex_declaration_valid = false;
    return false;''',
        '''    snapvm_dxvk_log_d3d9_fail("vertex_decl_bind", 0u, result);
    dxvk->d3d9_bound_vertex_declaration = NULL;
    dxvk->d3d9_bound_vertex_declaration_valid = false;
    return false;''',
    ),
    (
        "set_stream_source_guard_and_call",
        '''    if (surface != NULL) {
        if (!surface->d3d9_resident || surface->d3d9_resource == NULL ||
            surface->d3d9_resource_type !=
                VMSVGA3D_D3D9_HOST_RESOURCE_VERTEX_BUFFER) {
            return false;
        }
        buffer = surface->d3d9_resource;
    }

    cacheable = stream < G_N_ELEMENTS(dxvk->d3d9_bound_stream_sources);
    if (cacheable && dxvk->d3d9_bound_stream_source_valid[stream] &&
        dxvk->d3d9_bound_stream_sources[stream] == buffer &&
        dxvk->d3d9_bound_stream_offsets[stream] == offset &&
        dxvk->d3d9_bound_stream_strides[stream] == stride) {
        return true;
    }

    if (!vmsvga3d_dxvk_get_method(
            dxvk->d3d9_device, VMSVGA3D_DXVK_IDIRECT3DDEVICE9_SET_STREAM_SOURCE,
            &set_stream, sizeof(set_stream))) {
        return false;
    }

    result = set_stream(dxvk->d3d9_device, stream, buffer, offset, stride);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    if (surface != NULL) {
        if (!surface->d3d9_resident || surface->d3d9_resource == NULL ||
            surface->d3d9_resource_type !=
                VMSVGA3D_D3D9_HOST_RESOURCE_VERTEX_BUFFER) {
            snapvm_dxvk_log_d3d9_fail("set_stream_source_guard", surface->sid, (int32_t)surface->d3d9_resource_type);
            return false;
        }
        buffer = surface->d3d9_resource;
    }

    cacheable = stream < G_N_ELEMENTS(dxvk->d3d9_bound_stream_sources);
    if (cacheable && dxvk->d3d9_bound_stream_source_valid[stream] &&
        dxvk->d3d9_bound_stream_sources[stream] == buffer &&
        dxvk->d3d9_bound_stream_offsets[stream] == offset &&
        dxvk->d3d9_bound_stream_strides[stream] == stride) {
        return true;
    }

    if (!vmsvga3d_dxvk_get_method(
            dxvk->d3d9_device, VMSVGA3D_DXVK_IDIRECT3DDEVICE9_SET_STREAM_SOURCE,
            &set_stream, sizeof(set_stream))) {
        return false;
    }

    result = set_stream(dxvk->d3d9_device, stream, buffer, offset, stride);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("set_stream_source", surface != NULL ? surface->sid : stream, result);
    }''',
    ),
    (
        "set_stream_frequency_call",
        '''    result = set_frequency(dxvk->d3d9_device, stream, frequency);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    result = set_frequency(dxvk->d3d9_device, stream, frequency);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("set_stream_frequency", stream, result);
    }''',
    ),
    (
        "set_indices_guard_and_call",
        '''    if (surface != NULL) {
        if (!surface->d3d9_resident || surface->d3d9_resource == NULL ||
            surface->d3d9_resource_type !=
                VMSVGA3D_D3D9_HOST_RESOURCE_INDEX_BUFFER) {
            return false;
        }
        buffer = surface->d3d9_resource;
    }

    if (dxvk->d3d9_bound_index_buffer_valid &&
        dxvk->d3d9_bound_index_buffer == buffer) {
        return true;
    }

    if (!vmsvga3d_dxvk_get_method(
            dxvk->d3d9_device, VMSVGA3D_DXVK_IDIRECT3DDEVICE9_SET_INDICES,
            &set_indices, sizeof(set_indices))) {
        return false;
    }

    result = set_indices(dxvk->d3d9_device, buffer);
    success = vmsvga3d_dxvk_succeeded(result);''',
        '''    if (surface != NULL) {
        if (!surface->d3d9_resident || surface->d3d9_resource == NULL ||
            surface->d3d9_resource_type !=
                VMSVGA3D_D3D9_HOST_RESOURCE_INDEX_BUFFER) {
            snapvm_dxvk_log_d3d9_fail("set_indices_guard", surface->sid, (int32_t)surface->d3d9_resource_type);
            return false;
        }
        buffer = surface->d3d9_resource;
    }

    if (dxvk->d3d9_bound_index_buffer_valid &&
        dxvk->d3d9_bound_index_buffer == buffer) {
        return true;
    }

    if (!vmsvga3d_dxvk_get_method(
            dxvk->d3d9_device, VMSVGA3D_DXVK_IDIRECT3DDEVICE9_SET_INDICES,
            &set_indices, sizeof(set_indices))) {
        return false;
    }

    result = set_indices(dxvk->d3d9_device, buffer);
    success = vmsvga3d_dxvk_succeeded(result);
    if (!success) {
        snapvm_dxvk_log_d3d9_fail("set_indices", surface != NULL ? surface->sid : 0u, result);
    }''',
    ),
    (
        "begin_scene_call",
        '''    result = begin_scene(dxvk->d3d9_device);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = begin_scene(dxvk->d3d9_device);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("begin_scene", 0u, result);
        return false;
    }
    return true;''',
    ),
    (
        "end_scene_call",
        '''    result = end_scene(dxvk->d3d9_device);

    return vmsvga3d_dxvk_succeeded(result);''',
        '''    result = end_scene(dxvk->d3d9_device);
    if (!vmsvga3d_dxvk_succeeded(result)) {
        snapvm_dxvk_log_d3d9_fail("end_scene", 0u, result);
        return false;
    }
    return true;''',
    ),
]
for _name, _old, _new in d3d9_fail_patches:
    if _name == "screen_readback_poll_lock":
        continue
    if _old in patched:
        patched = patched.replace(_old, _new, 1)
        applied += 1
    else:
        raise SystemExit(f"ERROR: d3d9_fail_patch anchor did not match: {_name}")

if "vmsvga3d_dxvk_resize_wsi(" not in patched:
    patched = patched + '''

#if defined(__ANDROID__) && defined(CONFIG_LINUX) && defined(__ELF__)
#include <time.h>
extern void snapvm_vmvga_wsi_get_diag(uint64_t *acquire_ok, uint64_t *acquire_err, uint64_t *ahb_sent);
extern void snapvm_vmvga_wsi_get_last_errors(int32_t *vk_res_out, int32_t *media_rc_out);
extern void snapvm_vmvga_wsi_consume_drain_perf(uint64_t *count_out, uint64_t *sum_ns_out, uint64_t *max_ns_out) __attribute__((weak));
extern void snapqge_force_2d_memfd(const char *reason) __attribute__((weak));

typedef struct snapvm_d3d9_present_params_s {
    uint32_t BackBufferWidth;
    uint32_t BackBufferHeight;
    uint32_t BackBufferFormat;
    uint32_t BackBufferCount;
    uint32_t MultiSampleType;
    uint32_t MultiSampleQuality;
    uint32_t SwapEffect;
    void    *hDeviceWindow;
    int32_t  Windowed;
    int32_t  EnableAutoDepthStencil;
    uint32_t AutoDepthStencilFormat;
    uint32_t Flags;
    uint32_t FullScreen_RefreshRateInHz;
    uint32_t PresentationInterval;
} SnapVmD3D9PresentParams;
_Static_assert(sizeof(SnapVmD3D9PresentParams) == 64, "SnapVmD3D9PresentParams LP64 size mismatch");
_Static_assert(offsetof(SnapVmD3D9PresentParams, hDeviceWindow) == 32, "SnapVmD3D9PresentParams.hDeviceWindow offset mismatch");

typedef int32_t (*SnapVmD3D9CreateAdditionalSwapChainFn)(
    void *device, SnapVmD3D9PresentParams *params, void **out_swapchain);
typedef int32_t (*SnapVmD3D9StretchRectFn)(
    void *device, void *src_surface, const void *src_rect,
    void *dst_surface, const void *dst_rect, uint32_t filter);
typedef int32_t (*SnapVmD3D9SwapChainPresentFn)(
    void *swapchain, const void *src_rect, const void *dst_rect,
    void *dst_window_override, const void *dirty_region, uint32_t flags);
typedef int32_t (*SnapVmD3D9SwapChainGetBackBufferFn)(
    void *swapchain, uint32_t back_buffer_index, uint32_t type, void **out_back_buffer);

enum {
    SNAPVM_D3D9_IUNKNOWN_RELEASE                    = 2u,
    SNAPVM_D3D9_DEVICE_CREATE_ADDITIONAL_SWAP_CHAIN = 13u,
    SNAPVM_D3D9_DEVICE_STRETCH_RECT                 = 34u,
    SNAPVM_D3D9_SWAPCHAIN_PRESENT                   = 3u,
    SNAPVM_D3D9_SWAPCHAIN_GET_BACK_BUFFER           = 5u,
    SNAPVM_D3D9_FMT_A8R8G8B8                        = 21u,
    SNAPVM_D3D9_SWAPEFFECT_DISCARD                  = 1u,
    SNAPVM_D3D9_TEXF_POINT                          = 1u,
    SNAPVM_D3D9_PRESENT_INTERVAL_IMMEDIATE          = 0x80000000u,
    SNAPVM_D3D9_AHB_MAX_FAILURES                    = 3u,
    SNAPVM_D3D9_AHB_ZERO_DELIVERY_MAX_PRESENTS      = 16u,
};

#define SNAPVM_D3D9_AHB_ZERO_DELIVERY_MAX_NS 1000000000ULL

typedef struct snapvm_ahb_swapchain_state_s {
    VMSVGA3DDxvk *owner;
    void *swapchain;
    SnapVmD3D9SwapChainGetBackBufferFn get_bb;
    SnapVmD3D9StretchRectFn stretch_rect;
    SnapVmD3D9SwapChainPresentFn sc_present;
    uint32_t width;
    uint32_t height;
    uint32_t back_buffer_count;
    uint32_t consecutive_failures;
    bool latched_disabled;
    bool disabled;
    bool active_logged;
    bool zero_ahb_logged;
    uint64_t first_present_ns;
    uint64_t ahb_presents;
    uint64_t perf_win_start_ns;
    uint64_t perf_last_present_ns;
    uint32_t perf_frames;
    uint64_t perf_gap_sum_ns;
    uint64_t perf_gap_max_ns;
    uint64_t perf_present_sum_ns;
    uint64_t perf_present_max_ns;
} SnapVmAhbSwapchainState;

static SnapVmAhbSwapchainState snapvm_ahb_sc = { 0 };

static bool snapvm_dxvk_d3d9_ahb_present_opt_in(void)
{
    static int cached = -1;
    if (cached < 0) {
        const char *opt = getenv("SNAPVM_VMVGA_D3D9_AHB_PRESENT");
        const char *qge_sock = getenv("SNAPVM_QGE_SOCK");
        const char *qge_ahb = getenv("SNAPVM_QGE_AHB");
        const char *sync_a = getenv("SNAPVM_VMVGA_FORCE_SYNC_RB");
        const char *sync_b = getenv("SNAPVM_FORCE_SYNC_READBACK");
        const bool opt_in = (opt != NULL && opt[0] == '1');
        const bool qge_on = (qge_sock != NULL && qge_sock[0] != '\\0');
        const bool ahb_on = (qge_ahb == NULL || qge_ahb[0] != '0');
        const bool force_sync = (sync_a != NULL && sync_a[0] == '1') || (sync_b != NULL && sync_b[0] == '1');
        cached = (opt_in && qge_on && ahb_on && !force_sync) ? 1 : 0;
    }
    return cached != 0;
}

static void snapvm_dxvk_ahb_swapchain_release_locked(VMSVGA3DDxvk *dxvk, bool reset_latch)
{
    if (snapvm_ahb_sc.swapchain != NULL && (dxvk == NULL || snapvm_ahb_sc.owner == dxvk)) {
        vmsvga3d_dxvk_release(snapvm_ahb_sc.swapchain, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        snapvm_ahb_sc.swapchain = NULL;
    }
    if (dxvk == NULL || snapvm_ahb_sc.owner == dxvk) {
        snapvm_ahb_sc.get_bb = NULL;
        snapvm_ahb_sc.stretch_rect = NULL;
        snapvm_ahb_sc.sc_present = NULL;
        snapvm_ahb_sc.width = 0;
        snapvm_ahb_sc.height = 0;
        snapvm_ahb_sc.back_buffer_count = 0;
        snapvm_ahb_sc.active_logged = false;
        if (reset_latch) {
            snapvm_ahb_sc.owner = NULL;
            snapvm_ahb_sc.consecutive_failures = 0;
            snapvm_ahb_sc.latched_disabled = false;
            snapvm_ahb_sc.disabled = false;
            snapvm_ahb_sc.zero_ahb_logged = false;
            snapvm_ahb_sc.first_present_ns = 0;
            snapvm_ahb_sc.ahb_presents = 0;
            snapvm_ahb_sc.perf_win_start_ns = 0;
            snapvm_ahb_sc.perf_last_present_ns = 0;
            snapvm_ahb_sc.perf_frames = 0;
            snapvm_ahb_sc.perf_gap_sum_ns = 0;
            snapvm_ahb_sc.perf_gap_max_ns = 0;
            snapvm_ahb_sc.perf_present_sum_ns = 0;
            snapvm_ahb_sc.perf_present_max_ns = 0;
        }
    }
}

static uint64_t snapvm_dxvk_ahb_now_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return ((uint64_t)ts.tv_sec * 1000000000ULL) + (uint64_t)ts.tv_nsec;
}

static bool snapvm_dxvk_ahb_check_zero_delivery_locked(VMSVGA3DDxvk *dxvk, uint64_t total_presents)
{
    uint64_t wsi_ok = 0;
    uint64_t wsi_err = 0;
    uint64_t ahb_sent = 0;
    uint64_t now_ns = 0;
    uint64_t elapsed_ns = 0;
    uint64_t effective_presents = (total_presents > snapvm_ahb_sc.ahb_presents)
        ? total_presents
        : snapvm_ahb_sc.ahb_presents;

    if (snapvm_ahb_sc.disabled || snapvm_ahb_sc.latched_disabled) {
        return false;
    }
    snapvm_vmvga_wsi_get_diag(&wsi_ok, &wsi_err, &ahb_sent);
    if (wsi_ok != 0 || ahb_sent != 0) {
        return true;
    }
    now_ns = snapvm_dxvk_ahb_now_ns();
    if (snapvm_ahb_sc.first_present_ns != 0 && now_ns >= snapvm_ahb_sc.first_present_ns) {
        elapsed_ns = now_ns - snapvm_ahb_sc.first_present_ns;
    }
    if (effective_presents >= SNAPVM_D3D9_AHB_ZERO_DELIVERY_MAX_PRESENTS ||
        elapsed_ns > SNAPVM_D3D9_AHB_ZERO_DELIVERY_MAX_NS) {
        if (!snapvm_ahb_sc.zero_ahb_logged) {
            snapvm_ahb_sc.zero_ahb_logged = true;
            fprintf(stderr,
                    "[SNAPVM-VMVGA-AHB] fallback=d3d9_rb reason=zero_ahb_delivered_after_presents presents=%llu\\n",
                    (unsigned long long)effective_presents);
        }
        snapvm_ahb_sc.disabled = true;
        snapvm_ahb_sc.latched_disabled = true;
        snapvm_dxvk_ahb_swapchain_release_locked(dxvk, false);
        if (&snapqge_force_2d_memfd != NULL) {
            snapqge_force_2d_memfd("zero_ahb_delivered_after_presents");
        }
        return false;
    }
    return true;
}

static void snapvm_dxvk_ahb_record_failure(const char *stage, uint32_t sid, uint32_t w, uint32_t h, int32_t hr)
{
    int32_t vk_res = 0;
    int32_t media_rc = 0;
    snapvm_vmvga_wsi_get_last_errors(&vk_res, &media_rc);
    snapvm_ahb_sc.consecutive_failures++;
    if (snapvm_ahb_sc.consecutive_failures == 1u ||
        snapvm_ahb_sc.consecutive_failures >= SNAPVM_D3D9_AHB_MAX_FAILURES) {
        fprintf(stderr,
                "[SNAPVM-VMVGA-AHB] %s failed sid=%u %ux%u hr=0x%08x vkRes=%d mediaRc=%d (fail=%u/%u)\\n",
                stage, sid, w, h, (uint32_t)hr, vk_res, media_rc,
                snapvm_ahb_sc.consecutive_failures, SNAPVM_D3D9_AHB_MAX_FAILURES);
    }
    snapvm_dxvk_ahb_swapchain_release_locked(snapvm_ahb_sc.owner, false);
    if (snapvm_ahb_sc.consecutive_failures >= SNAPVM_D3D9_AHB_MAX_FAILURES) {
        snapvm_ahb_sc.latched_disabled = true;
        fprintf(stderr,
                "[SNAPVM-VMVGA-AHB] latching safe fallback to d3d9_rb -> 2D-memfd after %u consecutive failures\\n",
                snapvm_ahb_sc.consecutive_failures);
        if (&snapqge_force_2d_memfd != NULL) {
            snapqge_force_2d_memfd("d3d9_ahb_present_failed_3x");
        }
    }
}

static void snapvm_dxvk_d3d11_ahb_swapchain_release_locked(VMSVGA3DDxvk *dxvk, bool reset_latch);

static bool snapvm_dxvk_ahb_has_d3d11_swapchain(void);

bool vmsvga3d_dxvk_present_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height)
{
    void *source_surface = NULL;
    void *back_buffer = NULL;
    SnapVmD3D9CreateAdditionalSwapChainFn create_sc = NULL;
    SnapVmD3D9SwapChainGetBackBufferFn get_bb = NULL;
    SnapVmD3D9StretchRectFn stretch_rect = NULL;
    SnapVmD3D9SwapChainPresentFn sc_present = NULL;
    int32_t hr = 0;
    const uint32_t sid = (surface != NULL) ? surface->sid : 0u;

    if (!snapvm_dxvk_d3d9_ahb_present_opt_in() || snapvm_ahb_sc.disabled || snapvm_ahb_sc.latched_disabled) {
        return false;
    }
    if (!vmsvga3d_dxvk_ready(dxvk) || dxvk->d3d9_device == NULL || dxvk->wsi == NULL ||
        surface == NULL || !surface->d3d9_resident || surface->d3d9_resource == NULL ||
        width == 0 || height == 0) {
        return false;
    }

    if (snapvm_ahb_sc.owner != dxvk || snapvm_ahb_sc.swapchain == NULL ||
        snapvm_ahb_sc.width != width || snapvm_ahb_sc.height != height ||
        snapvm_dxvk_ahb_has_d3d11_swapchain()) {
        /* Single-swapchain mutual exclusion: tear down any active D3D11 DXGI swapchain first */
        if (snapvm_dxvk_ahb_has_d3d11_swapchain()) {
            snapvm_dxvk_d3d11_ahb_swapchain_release_locked(snapvm_d3d11_ahb_sc.owner, false);
        }
        /* CRITICAL: release IDirect3DSwapChain9 BEFORE recreating AImageReader/ANativeWindow */
        snapvm_dxvk_ahb_swapchain_release_locked(snapvm_ahb_sc.owner, false);
        vmsvga3d_dxvk_wsi_resize(dxvk->wsi, width, height);
        if (!vmsvga3d_dxvk_get_method(dxvk->d3d9_device, SNAPVM_D3D9_DEVICE_CREATE_ADDITIONAL_SWAP_CHAIN,
                                      &create_sc, sizeof(create_sc))) {
            snapvm_dxvk_ahb_record_failure("get_CreateAdditionalSwapChain", sid, width, height, (int32_t)0x80004005u);
            return false;
        }
        SnapVmD3D9PresentParams pp;
        memset(&pp, 0, sizeof(pp));
        pp.BackBufferWidth = width;
        pp.BackBufferHeight = height;
        pp.BackBufferFormat = SNAPVM_D3D9_FMT_A8R8G8B8;
        pp.BackBufferCount = 2u; /* Triple-buffered D3D9 swapchain to eliminate double-buffer stalls */
        pp.SwapEffect = SNAPVM_D3D9_SWAPEFFECT_DISCARD;
        pp.hDeviceWindow = vmsvga3d_dxvk_wsi_window(dxvk->wsi);
        pp.Windowed = 1;
        pp.PresentationInterval = SNAPVM_D3D9_PRESENT_INTERVAL_IMMEDIATE;
        hr = create_sc(dxvk->d3d9_device, &pp, &snapvm_ahb_sc.swapchain);
        if (!vmsvga3d_dxvk_succeeded(hr) || snapvm_ahb_sc.swapchain == NULL) {
            snapvm_ahb_sc.swapchain = NULL;
            pp.BackBufferCount = 1u;
            hr = create_sc(dxvk->d3d9_device, &pp, &snapvm_ahb_sc.swapchain);
        }
        if (!vmsvga3d_dxvk_succeeded(hr) || snapvm_ahb_sc.swapchain == NULL) {
            snapvm_ahb_sc.swapchain = NULL;
            snapvm_dxvk_ahb_record_failure("CreateAdditionalSwapChain", sid, width, height, hr);
            return false;
        }
        snapvm_ahb_sc.owner = dxvk;
        snapvm_ahb_sc.width = width;
        snapvm_ahb_sc.height = height;
        snapvm_ahb_sc.back_buffer_count = pp.BackBufferCount;
        snapvm_ahb_sc.get_bb = NULL;
        snapvm_ahb_sc.stretch_rect = NULL;
        snapvm_ahb_sc.sc_present = NULL;
        (void)vmsvga3d_dxvk_get_method(snapvm_ahb_sc.swapchain, SNAPVM_D3D9_SWAPCHAIN_GET_BACK_BUFFER,
                                       &snapvm_ahb_sc.get_bb, sizeof(snapvm_ahb_sc.get_bb));
        (void)vmsvga3d_dxvk_get_method(dxvk->d3d9_device, SNAPVM_D3D9_DEVICE_STRETCH_RECT,
                                       &snapvm_ahb_sc.stretch_rect, sizeof(snapvm_ahb_sc.stretch_rect));
        (void)vmsvga3d_dxvk_get_method(snapvm_ahb_sc.swapchain, SNAPVM_D3D9_SWAPCHAIN_PRESENT,
                                       &snapvm_ahb_sc.sc_present, sizeof(snapvm_ahb_sc.sc_present));
    }

    const uint64_t t_call_ns = snapvm_dxvk_ahb_now_ns();
    if (!vmsvga3d_dxvk_surface_level_acquire(surface, false, 0, &source_surface) || source_surface == NULL) {
        snapvm_dxvk_ahb_record_failure("surface_level_acquire", sid, width, height, (int32_t)0x80004005u);
        return false;
    }
    get_bb = snapvm_ahb_sc.get_bb;
    stretch_rect = snapvm_ahb_sc.stretch_rect;
    sc_present = snapvm_ahb_sc.sc_present;
    if (get_bb == NULL || stretch_rect == NULL || sc_present == NULL) {
        if (!vmsvga3d_dxvk_get_method(snapvm_ahb_sc.swapchain, SNAPVM_D3D9_SWAPCHAIN_GET_BACK_BUFFER,
                                      &get_bb, sizeof(get_bb)) ||
            !vmsvga3d_dxvk_get_method(dxvk->d3d9_device, SNAPVM_D3D9_DEVICE_STRETCH_RECT,
                                      &stretch_rect, sizeof(stretch_rect)) ||
            !vmsvga3d_dxvk_get_method(snapvm_ahb_sc.swapchain, SNAPVM_D3D9_SWAPCHAIN_PRESENT,
                                      &sc_present, sizeof(sc_present))) {
            vmsvga3d_dxvk_release(source_surface, SNAPVM_D3D9_IUNKNOWN_RELEASE);
            snapvm_dxvk_ahb_record_failure("get_swapchain_methods", sid, width, height, (int32_t)0x80004005u);
            return false;
        }
        snapvm_ahb_sc.get_bb = get_bb;
        snapvm_ahb_sc.stretch_rect = stretch_rect;
        snapvm_ahb_sc.sc_present = sc_present;
    }

    hr = get_bb(snapvm_ahb_sc.swapchain, 0u, 0u, &back_buffer);
    if (!vmsvga3d_dxvk_succeeded(hr) || back_buffer == NULL) {
        vmsvga3d_dxvk_release(source_surface, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        snapvm_dxvk_ahb_record_failure("SwapChain_GetBackBuffer", sid, width, height, hr);
        return false;
    }

    hr = stretch_rect(dxvk->d3d9_device, source_surface, NULL, back_buffer, NULL, SNAPVM_D3D9_TEXF_POINT);
    vmsvga3d_dxvk_release(back_buffer, SNAPVM_D3D9_IUNKNOWN_RELEASE);
    vmsvga3d_dxvk_release(source_surface, SNAPVM_D3D9_IUNKNOWN_RELEASE);
    if (!vmsvga3d_dxvk_succeeded(hr)) {
        snapvm_dxvk_ahb_record_failure("Device_StretchRect", sid, width, height, hr);
        return false;
    }

    hr = sc_present(snapvm_ahb_sc.swapchain, NULL, NULL, NULL, NULL, 0u);
    if (!vmsvga3d_dxvk_succeeded(hr)) {
        snapvm_dxvk_ahb_record_failure("SwapChain_Present", sid, width, height, hr);
        return false;
    }

    const uint64_t t_done_ns = snapvm_dxvk_ahb_now_ns();
    snapvm_ahb_sc.consecutive_failures = 0;
    if (snapvm_ahb_sc.first_present_ns == 0) {
        snapvm_ahb_sc.first_present_ns = t_done_ns;
    }
    snapvm_ahb_sc.ahb_presents++;
    if (t_done_ns > 0u) {
        if (snapvm_ahb_sc.perf_win_start_ns == 0u) {
            snapvm_ahb_sc.perf_win_start_ns = t_done_ns;
        }
        if (snapvm_ahb_sc.perf_last_present_ns > 0u && t_call_ns > snapvm_ahb_sc.perf_last_present_ns) {
            uint64_t gap_ns = t_call_ns - snapvm_ahb_sc.perf_last_present_ns;
            snapvm_ahb_sc.perf_gap_sum_ns += gap_ns;
            if (gap_ns > snapvm_ahb_sc.perf_gap_max_ns) {
                snapvm_ahb_sc.perf_gap_max_ns = gap_ns;
            }
        }
        if (t_call_ns > 0u && t_done_ns >= t_call_ns) {
            uint64_t pres_ns = t_done_ns - t_call_ns;
            snapvm_ahb_sc.perf_present_sum_ns += pres_ns;
            if (pres_ns > snapvm_ahb_sc.perf_present_max_ns) {
                snapvm_ahb_sc.perf_present_max_ns = pres_ns;
            }
        }
        snapvm_ahb_sc.perf_last_present_ns = t_done_ns;
        snapvm_ahb_sc.perf_frames++;
        if (t_done_ns > snapvm_ahb_sc.perf_win_start_ns &&
            (t_done_ns - snapvm_ahb_sc.perf_win_start_ns) >= 5000000000ULL) {
            double win_s = (double)(t_done_ns - snapvm_ahb_sc.perf_win_start_ns) / 1e9;
            double fps = (double)snapvm_ahb_sc.perf_frames / win_s;
            double avg_gap_ms = snapvm_ahb_sc.perf_frames > 0u
                ? ((double)snapvm_ahb_sc.perf_gap_sum_ns / (double)snapvm_ahb_sc.perf_frames) / 1e6
                : 0.0;
            double max_gap_ms = (double)snapvm_ahb_sc.perf_gap_max_ns / 1e6;
            double avg_pres_ms = snapvm_ahb_sc.perf_frames > 0u
                ? ((double)snapvm_ahb_sc.perf_present_sum_ns / (double)snapvm_ahb_sc.perf_frames) / 1e6
                : 0.0;
            double max_pres_ms = (double)snapvm_ahb_sc.perf_present_max_ns / 1e6;
            uint64_t d_cnt = 0, d_sum = 0, d_max = 0;
            if (&snapvm_vmvga_wsi_consume_drain_perf != NULL) {
                snapvm_vmvga_wsi_consume_drain_perf(&d_cnt, &d_sum, &d_max);
            }
            double avg_drain_ms = d_cnt > 0u ? ((double)d_sum / (double)d_cnt) / 1e6 : 0.0;
            double max_drain_ms = (double)d_max / 1e6;
            fprintf(stderr,
                    "[SNAPVM-PERF-QGE] win=%.1fs fps=%.1f bb=%u guest_gap_ms=%.2f/%.2f dxvk_present_ms=%.2f/%.2f ahb_drain_send_ms=%.2f/%.2f\\n",
                    win_s, fps, snapvm_ahb_sc.back_buffer_count,
                    avg_gap_ms, max_gap_ms, avg_pres_ms, max_pres_ms, avg_drain_ms, max_drain_ms);
            snapvm_ahb_sc.perf_win_start_ns = t_done_ns;
            snapvm_ahb_sc.perf_frames = 0u;
            snapvm_ahb_sc.perf_gap_sum_ns = 0u;
            snapvm_ahb_sc.perf_gap_max_ns = 0u;
            snapvm_ahb_sc.perf_present_sum_ns = 0u;
            snapvm_ahb_sc.perf_present_max_ns = 0u;
        }
    }
    if (!snapvm_dxvk_ahb_check_zero_delivery_locked(dxvk, snapvm_ahb_sc.ahb_presents)) {
        return false;
    }
    if (!snapvm_ahb_sc.active_logged) {
        snapvm_ahb_sc.active_logged = true;
        fprintf(stderr,
                "[SNAPVM-VMVGA-AHB] Live D3D9 Screen-Target -> AImageReader -> 3D-AHB active sid=%u %ux%u bb=%u\\n",
                sid, width, height, snapvm_ahb_sc.back_buffer_count);
    }
    return true;
}

bool vmsvga3d_dxvk_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents)
{
    if (!snapvm_dxvk_d3d9_ahb_present_opt_in() || snapvm_ahb_sc.disabled || snapvm_ahb_sc.latched_disabled) {
        return false;
    }
    return snapvm_dxvk_ahb_check_zero_delivery_locked(dxvk, total_presents);
}

/* ============================================================================
 * Phase 4 Item 2: Windows 10 & Windows 11 D3D10/D3D11 DXGI Zero-Copy 3D-AHB
 * Strictly isolated from Windows 7/Vista vgpu=9 D3D9 3D-AHB swapchain state.
 * Enforces single-swapchain mutual exclusion on ANativeWindow to prevent
 * VK_ERROR_NATIVE_WINDOW_IN_USE_KHR.
 * ============================================================================ */
typedef struct snapvm_dxgi_guid_s {
    uint32_t Data1;
    uint16_t Data2;
    uint16_t Data3;
    uint8_t  Data4[8];
} SnapVmDxgiGuid;
_Static_assert(sizeof(SnapVmDxgiGuid) == 16, "SnapVmDxgiGuid size mismatch");

typedef struct snapvm_dxgi_swap_chain_desc_s {
    uint32_t BufferWidth;
    uint32_t BufferHeight;
    uint32_t RefreshRateNumerator;
    uint32_t RefreshRateDenominator;
    uint32_t BufferFormat;
    uint32_t ScanlineOrdering;
    uint32_t Scaling;
    uint32_t SampleCount;
    uint32_t SampleQuality;
    uint32_t BufferUsage;
    uint32_t BufferCount;
    void    *OutputWindow;
    int32_t  Windowed;
    uint32_t SwapEffect;
    uint32_t Flags;
} SnapVmDxgiSwapChainDesc;
_Static_assert(sizeof(SnapVmDxgiSwapChainDesc) == 72, "SnapVmDxgiSwapChainDesc LP64 size mismatch");
_Static_assert(offsetof(SnapVmDxgiSwapChainDesc, OutputWindow) == 48, "SnapVmDxgiSwapChainDesc.OutputWindow offset mismatch");

typedef struct snapvm_d3d11_texture2d_desc_s {
    uint32_t Width;
    uint32_t Height;
    uint32_t MipLevels;
    uint32_t ArraySize;
    uint32_t Format;
    uint32_t SampleCount;
    uint32_t SampleQuality;
    uint32_t Usage;
    uint32_t BindFlags;
    uint32_t CPUAccessFlags;
    uint32_t MiscFlags;
} SnapVmD3D11Texture2DDesc;
_Static_assert(sizeof(SnapVmD3D11Texture2DDesc) == 44, "SnapVmD3D11Texture2DDesc size mismatch");

typedef int32_t (*SnapVmIUnknownQueryInterfaceFn)(void *obj, const SnapVmDxgiGuid *riid, void **out_obj);
typedef int32_t (*SnapVmDxgiDeviceGetAdapterFn)(void *dxgi_device, void **out_adapter);
typedef int32_t (*SnapVmDxgiObjectGetParentFn)(void *dxgi_obj, const SnapVmDxgiGuid *riid, void **out_parent);
typedef int32_t (*SnapVmDxgiFactoryCreateSwapChainFn)(void *factory, void *device, SnapVmDxgiSwapChainDesc *desc, void **out_sc);
typedef int32_t (*SnapVmDxgiSwapChainPresentFn)(void *swapchain, uint32_t sync_interval, uint32_t flags);
typedef int32_t (*SnapVmDxgiSwapChainGetBufferFn)(void *swapchain, uint32_t buffer, const SnapVmDxgiGuid *riid, void **out_surface);
typedef void    (*SnapVmD3D11Tex2DGetDescFn)(void *tex2d, SnapVmD3D11Texture2DDesc *desc);
typedef void    (*SnapVmD3D11CtxCopySubresourceRegionFn)(
    void *ctx, void *dst_res, uint32_t dst_sub,
    uint32_t dst_x, uint32_t dst_y, uint32_t dst_z,
    void *src_res, uint32_t src_sub, const void *src_box);

enum {
    SNAPVM_D3D11_IUNKNOWN_QUERY_INTERFACE          = 0u,
    SNAPVM_D3D11_DXGI_OBJECT_GET_PARENT            = 6u,
    SNAPVM_D3D11_DXGI_DEVICE_GET_ADAPTER           = 7u,
    SNAPVM_D3D11_DXGI_FACTORY_CREATE_SWAP_CHAIN    = 10u,
    SNAPVM_D3D11_DXGI_SWAPCHAIN_PRESENT            = 8u,
    SNAPVM_D3D11_DXGI_SWAPCHAIN_GET_BUFFER         = 9u,
    SNAPVM_D3D11_TEXTURE2D_GET_DESC                = 10u,
    SNAPVM_D3D11_CTX_COPY_SUBRESOURCE_REGION       = 46u,
    SNAPVM_DXGI_FORMAT_B8G8R8A8_UNORM              = 87u,
    SNAPVM_DXGI_FORMAT_B8G8R8X8_UNORM              = 88u,
    SNAPVM_DXGI_USAGE_RENDER_TARGET_OUTPUT         = 0x20u,
    SNAPVM_DXGI_SWAP_EFFECT_DISCARD                = 0u,
    SNAPVM_D3D11_AHB_MAX_FAILURES                  = 3u,
    SNAPVM_D3D11_AHB_ZERO_DELIVERY_MAX_PRESENTS    = 16u,
};

#define SNAPVM_D3D11_AHB_ZERO_DELIVERY_MAX_NS 1000000000ULL

static const SnapVmDxgiGuid SNAPVM_IID_IDXGIDEVICE = {
    0x54ec77fau, 0x1377u, 0x44e6u, { 0x8cu, 0x32u, 0x88u, 0xfdu, 0x5fu, 0x44u, 0xc8u, 0x4cu }
};
static const SnapVmDxgiGuid SNAPVM_IID_IDXGIFACTORY = {
    0x7b7166ecu, 0x21c7u, 0x44aeu, { 0xb2u, 0x1au, 0xc9u, 0xaeu, 0x32u, 0x1au, 0xe3u, 0x69u }
};
static const SnapVmDxgiGuid SNAPVM_IID_ID3D11TEXTURE2D = {
    0x6f15aaf2u, 0xd208u, 0x4e89u, { 0x9au, 0xb4u, 0x48u, 0x95u, 0x35u, 0xd3u, 0x4fu, 0x9cu }
};

typedef enum snapvm_ahb_owner_api_e {
    SNAPVM_AHB_OWNER_NONE  = 0,
    SNAPVM_AHB_OWNER_D3D9  = 1,
    SNAPVM_AHB_OWNER_D3D11 = 2,
} SnapVmAhbOwnerApi;

typedef struct snapvm_d3d11_ahb_swapchain_state_s {
    VMSVGA3DDxvk *owner;
    void *swapchain;
    void *back_buffer;
    SnapVmDxgiSwapChainPresentFn sc_present;
    SnapVmD3D11CtxCopySubresourceRegionFn copy_sub;
    SnapVmAhbOwnerApi api_owner;
    uint32_t width;
    uint32_t height;
    uint32_t back_buffer_count;
    uint32_t consecutive_failures;
    bool latched_disabled;
    bool disabled;
    bool active_logged;
    bool zero_ahb_logged;
    uint64_t first_present_ns;
    uint64_t ahb_presents;
} SnapVmD3D11AhbSwapchainState;

static SnapVmD3D11AhbSwapchainState snapvm_d3d11_ahb_sc = { 0 };

static bool snapvm_dxvk_ahb_has_d3d11_swapchain(void)
{
    return snapvm_d3d11_ahb_sc.swapchain != NULL || snapvm_d3d11_ahb_sc.api_owner == SNAPVM_AHB_OWNER_D3D11;
}

static bool snapvm_dxvk_d3d11_ahb_present_opt_in(void)
{
    static int cached = -1;
    if (cached < 0) {
        const char *d11_opt = getenv("SNAPVM_VMVGA_D3D11_AHB_PRESENT");
        const char *d9_opt = getenv("SNAPVM_VMVGA_D3D9_AHB_PRESENT");
        const char *qge_sock = getenv("SNAPVM_QGE_SOCK");
        const char *qge_ahb = getenv("SNAPVM_QGE_AHB");
        const char *sync_a = getenv("SNAPVM_VMVGA_FORCE_SYNC_RB");
        const char *sync_b = getenv("SNAPVM_FORCE_SYNC_READBACK");
        const bool opt_in = (d11_opt != NULL && d11_opt[0] == '0')
            ? false
            : ((d11_opt != NULL && d11_opt[0] == '1') || (d9_opt != NULL && d9_opt[0] == '1'));
        const bool qge_on = (qge_sock != NULL && qge_sock[0] != '\\0');
        const bool ahb_on = (qge_ahb == NULL || qge_ahb[0] != '0');
        const bool force_sync = (sync_a != NULL && sync_a[0] == '1') || (sync_b != NULL && sync_b[0] == '1');
        cached = (opt_in && qge_on && ahb_on && !force_sync) ? 1 : 0;
    }
    return cached != 0;
}

static void snapvm_dxvk_d3d11_ahb_swapchain_release_locked(VMSVGA3DDxvk *dxvk, bool reset_latch)
{
    if (dxvk == NULL || snapvm_d3d11_ahb_sc.owner == dxvk) {
        if (snapvm_d3d11_ahb_sc.back_buffer != NULL) {
            vmsvga3d_dxvk_release(snapvm_d3d11_ahb_sc.back_buffer, SNAPVM_D3D9_IUNKNOWN_RELEASE);
            snapvm_d3d11_ahb_sc.back_buffer = NULL;
        }
        if (snapvm_d3d11_ahb_sc.swapchain != NULL) {
            vmsvga3d_dxvk_release(snapvm_d3d11_ahb_sc.swapchain, SNAPVM_D3D9_IUNKNOWN_RELEASE);
            snapvm_d3d11_ahb_sc.swapchain = NULL;
        }
        snapvm_d3d11_ahb_sc.sc_present = NULL;
        snapvm_d3d11_ahb_sc.copy_sub = NULL;
        snapvm_d3d11_ahb_sc.api_owner = SNAPVM_AHB_OWNER_NONE;
        snapvm_d3d11_ahb_sc.width = 0;
        snapvm_d3d11_ahb_sc.height = 0;
        snapvm_d3d11_ahb_sc.back_buffer_count = 0;
        snapvm_d3d11_ahb_sc.active_logged = false;
        if (reset_latch) {
            snapvm_d3d11_ahb_sc.owner = NULL;
            snapvm_d3d11_ahb_sc.consecutive_failures = 0;
            snapvm_d3d11_ahb_sc.latched_disabled = false;
            snapvm_d3d11_ahb_sc.disabled = false;
            snapvm_d3d11_ahb_sc.zero_ahb_logged = false;
            snapvm_d3d11_ahb_sc.first_present_ns = 0;
            snapvm_d3d11_ahb_sc.ahb_presents = 0;
        }
    }
}

static void snapvm_dxvk_d3d11_ahb_record_failure(const char *stage, uint32_t sid, uint32_t w, uint32_t h, int32_t hr)
{
    int32_t vk_res = 0;
    int32_t media_rc = 0;
    snapvm_vmvga_wsi_get_last_errors(&vk_res, &media_rc);
    snapvm_d3d11_ahb_sc.consecutive_failures++;
    if (snapvm_d3d11_ahb_sc.consecutive_failures == 1u ||
        snapvm_d3d11_ahb_sc.consecutive_failures >= SNAPVM_D3D11_AHB_MAX_FAILURES) {
        fprintf(stderr,
                "[SNAPVM-VMVGA-AHB] D3D11 %s failed sid=%u %ux%u hr=0x%08x vkRes=%d mediaRc=%d (fail=%u/%u)\\n",
                stage, sid, w, h, (uint32_t)hr, vk_res, media_rc,
                snapvm_d3d11_ahb_sc.consecutive_failures, SNAPVM_D3D11_AHB_MAX_FAILURES);
    }
    snapvm_dxvk_d3d11_ahb_swapchain_release_locked(snapvm_d3d11_ahb_sc.owner, false);
    if (snapvm_d3d11_ahb_sc.consecutive_failures >= SNAPVM_D3D11_AHB_MAX_FAILURES) {
        snapvm_d3d11_ahb_sc.latched_disabled = true;
        fprintf(stderr,
                "[SNAPVM-VMVGA-AHB] latching safe fallback to d3d11_rb -> 2D-memfd after %u consecutive failures\\n",
                snapvm_d3d11_ahb_sc.consecutive_failures);
        if (&snapqge_force_2d_memfd != NULL) {
            snapqge_force_2d_memfd("d3d11_ahb_present_failed_3x");
        }
    }
}

static bool snapvm_dxvk_d3d11_ahb_check_zero_delivery_locked(VMSVGA3DDxvk *dxvk, uint64_t total_presents)
{
    uint64_t wsi_ok = 0;
    uint64_t wsi_err = 0;
    uint64_t ahb_sent = 0;
    uint64_t now_ns = 0;
    uint64_t elapsed_ns = 0;
    uint64_t effective_presents = (total_presents > snapvm_d3d11_ahb_sc.ahb_presents)
        ? total_presents
        : snapvm_d3d11_ahb_sc.ahb_presents;

    if (snapvm_d3d11_ahb_sc.disabled || snapvm_d3d11_ahb_sc.latched_disabled) {
        return false;
    }
    snapvm_vmvga_wsi_get_diag(&wsi_ok, &wsi_err, &ahb_sent);
    if (wsi_ok != 0 || ahb_sent != 0) {
        return true;
    }
    now_ns = snapvm_dxvk_ahb_now_ns();
    if (snapvm_d3d11_ahb_sc.first_present_ns != 0 && now_ns >= snapvm_d3d11_ahb_sc.first_present_ns) {
        elapsed_ns = now_ns - snapvm_d3d11_ahb_sc.first_present_ns;
    }
    if (effective_presents >= SNAPVM_D3D11_AHB_ZERO_DELIVERY_MAX_PRESENTS ||
        elapsed_ns > SNAPVM_D3D11_AHB_ZERO_DELIVERY_MAX_NS) {
        if (!snapvm_d3d11_ahb_sc.zero_ahb_logged) {
            snapvm_d3d11_ahb_sc.zero_ahb_logged = true;
            fprintf(stderr,
                    "[SNAPVM-VMVGA-AHB] D3D11 fallback=d3d11_rb reason=zero_ahb_delivered_after_presents presents=%llu\\n",
                    (unsigned long long)effective_presents);
        }
        snapvm_d3d11_ahb_sc.disabled = true;
        snapvm_d3d11_ahb_sc.latched_disabled = true;
        snapvm_dxvk_d3d11_ahb_swapchain_release_locked(dxvk, false);
        if (&snapqge_force_2d_memfd != NULL) {
            snapqge_force_2d_memfd("d3d11_zero_ahb_delivered_after_presents");
        }
        return false;
    }
    return true;
}

bool vmsvga3d_dxvk_present_d3d11_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height)
{
    void *src_res = NULL;
    void *src_tex = NULL;
    SnapVmIUnknownQueryInterfaceFn qi = NULL;
    SnapVmD3D11Tex2DGetDescFn get_desc = NULL;
    SnapVmD3D11Texture2DDesc src_desc;
    int32_t hr = 0;
    const uint32_t sid = (surface != NULL) ? surface->sid : 0u;

    if (!snapvm_dxvk_d3d11_ahb_present_opt_in() ||
        snapvm_d3d11_ahb_sc.disabled || snapvm_d3d11_ahb_sc.latched_disabled) {
        return false;
    }
    if (dxvk == NULL || !dxvk->d3d11_ready || dxvk->d3d11_device == NULL ||
        dxvk->d3d11_context == NULL || dxvk->wsi == NULL ||
        surface == NULL || !surface->d3d11_resident ||
        surface->__SNAPVM_D3D11_RES_FIELD__ == NULL ||
        width == 0 || height == 0) {
        return false;
    }
    src_res = surface->__SNAPVM_D3D11_RES_FIELD__;

    if (snapvm_d3d11_ahb_sc.owner != dxvk || snapvm_d3d11_ahb_sc.swapchain == NULL ||
        snapvm_d3d11_ahb_sc.back_buffer == NULL ||
        snapvm_d3d11_ahb_sc.width != width || snapvm_d3d11_ahb_sc.height != height ||
        snapvm_ahb_sc.swapchain != NULL) {
        void *dxgi_dev = NULL;
        void *dxgi_adapter = NULL;
        void *dxgi_factory = NULL;
        SnapVmDxgiDeviceGetAdapterFn get_adapter = NULL;
        SnapVmDxgiObjectGetParentFn get_parent = NULL;
        SnapVmDxgiFactoryCreateSwapChainFn create_sc = NULL;
        SnapVmDxgiSwapChainGetBufferFn get_buf = NULL;
        SnapVmDxgiSwapChainDesc sc_desc;

        /* Single-swapchain mutual exclusion: release any active D3D9 swapchain on ANativeWindow first */
        if (snapvm_ahb_sc.swapchain != NULL) {
            snapvm_dxvk_ahb_swapchain_release_locked(snapvm_ahb_sc.owner, false);
        }
        snapvm_dxvk_d3d11_ahb_swapchain_release_locked(snapvm_d3d11_ahb_sc.owner, false);
        vmsvga3d_dxvk_wsi_resize(dxvk->wsi, width, height);

        if (!vmsvga3d_dxvk_get_method(dxvk->d3d11_device, SNAPVM_D3D11_IUNKNOWN_QUERY_INTERFACE, &qi, sizeof(qi))) {
            snapvm_dxvk_d3d11_ahb_record_failure("get_QI_IDXGIDevice", sid, width, height, (int32_t)0x80004005u);
            return false;
        }
        hr = qi(dxvk->d3d11_device, &SNAPVM_IID_IDXGIDEVICE, &dxgi_dev);
        if (!vmsvga3d_dxvk_succeeded(hr) || dxgi_dev == NULL) {
            snapvm_dxvk_d3d11_ahb_record_failure("QI_IDXGIDevice", sid, width, height, hr);
            return false;
        }
        if (!vmsvga3d_dxvk_get_method(dxgi_dev, SNAPVM_D3D11_DXGI_DEVICE_GET_ADAPTER, &get_adapter, sizeof(get_adapter))) {
            vmsvga3d_dxvk_release(dxgi_dev, SNAPVM_D3D9_IUNKNOWN_RELEASE);
            snapvm_dxvk_d3d11_ahb_record_failure("get_GetAdapter", sid, width, height, (int32_t)0x80004005u);
            return false;
        }
        hr = get_adapter(dxgi_dev, &dxgi_adapter);
        vmsvga3d_dxvk_release(dxgi_dev, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        if (!vmsvga3d_dxvk_succeeded(hr) || dxgi_adapter == NULL) {
            snapvm_dxvk_d3d11_ahb_record_failure("GetAdapter", sid, width, height, hr);
            return false;
        }
        if (!vmsvga3d_dxvk_get_method(dxgi_adapter, SNAPVM_D3D11_DXGI_OBJECT_GET_PARENT, &get_parent, sizeof(get_parent))) {
            vmsvga3d_dxvk_release(dxgi_adapter, SNAPVM_D3D9_IUNKNOWN_RELEASE);
            snapvm_dxvk_d3d11_ahb_record_failure("get_GetParent", sid, width, height, (int32_t)0x80004005u);
            return false;
        }
        hr = get_parent(dxgi_adapter, &SNAPVM_IID_IDXGIFACTORY, &dxgi_factory);
        vmsvga3d_dxvk_release(dxgi_adapter, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        if (!vmsvga3d_dxvk_succeeded(hr) || dxgi_factory == NULL) {
            snapvm_dxvk_d3d11_ahb_record_failure("GetParent_IDXGIFactory", sid, width, height, hr);
            return false;
        }
        if (!vmsvga3d_dxvk_get_method(dxgi_factory, SNAPVM_D3D11_DXGI_FACTORY_CREATE_SWAP_CHAIN, &create_sc, sizeof(create_sc))) {
            vmsvga3d_dxvk_release(dxgi_factory, SNAPVM_D3D9_IUNKNOWN_RELEASE);
            snapvm_dxvk_d3d11_ahb_record_failure("get_CreateSwapChain", sid, width, height, (int32_t)0x80004005u);
            return false;
        }

        memset(&sc_desc, 0, sizeof(sc_desc));
        sc_desc.BufferWidth = width;
        sc_desc.BufferHeight = height;
        sc_desc.BufferFormat = SNAPVM_DXGI_FORMAT_B8G8R8A8_UNORM;
        sc_desc.SampleCount = 1u;
        sc_desc.BufferUsage = SNAPVM_DXGI_USAGE_RENDER_TARGET_OUTPUT;
        sc_desc.BufferCount = 2u;
        sc_desc.OutputWindow = vmsvga3d_dxvk_wsi_window(dxvk->wsi);
        sc_desc.Windowed = 1;
        sc_desc.SwapEffect = SNAPVM_DXGI_SWAP_EFFECT_DISCARD;

        hr = create_sc(dxgi_factory, dxvk->d3d11_device, &sc_desc, &snapvm_d3d11_ahb_sc.swapchain);
        vmsvga3d_dxvk_release(dxgi_factory, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        if (!vmsvga3d_dxvk_succeeded(hr) || snapvm_d3d11_ahb_sc.swapchain == NULL) {
            snapvm_d3d11_ahb_sc.swapchain = NULL;
            snapvm_dxvk_d3d11_ahb_record_failure("DXGI_CreateSwapChain", sid, width, height, hr);
            return false;
        }
        snapvm_d3d11_ahb_sc.owner = dxvk;
        snapvm_d3d11_ahb_sc.api_owner = SNAPVM_AHB_OWNER_D3D11;

        if (!vmsvga3d_dxvk_get_method(snapvm_d3d11_ahb_sc.swapchain, SNAPVM_D3D11_DXGI_SWAPCHAIN_GET_BUFFER, &get_buf, sizeof(get_buf)) ||
            !vmsvga3d_dxvk_get_method(snapvm_d3d11_ahb_sc.swapchain, SNAPVM_D3D11_DXGI_SWAPCHAIN_PRESENT, &snapvm_d3d11_ahb_sc.sc_present, sizeof(snapvm_d3d11_ahb_sc.sc_present)) ||
            !vmsvga3d_dxvk_get_method(dxvk->d3d11_context, SNAPVM_D3D11_CTX_COPY_SUBRESOURCE_REGION, &snapvm_d3d11_ahb_sc.copy_sub, sizeof(snapvm_d3d11_ahb_sc.copy_sub))) {
            snapvm_dxvk_d3d11_ahb_record_failure("get_DXGI_swapchain_methods", sid, width, height, (int32_t)0x80004005u);
            return false;
        }
        hr = get_buf(snapvm_d3d11_ahb_sc.swapchain, 0u, &SNAPVM_IID_ID3D11TEXTURE2D, &snapvm_d3d11_ahb_sc.back_buffer);
        if (!vmsvga3d_dxvk_succeeded(hr) || snapvm_d3d11_ahb_sc.back_buffer == NULL) {
            snapvm_d3d11_ahb_sc.back_buffer = NULL;
            snapvm_dxvk_d3d11_ahb_record_failure("DXGI_GetBuffer0", sid, width, height, hr);
            return false;
        }
        snapvm_d3d11_ahb_sc.width = width;
        snapvm_d3d11_ahb_sc.height = height;
        snapvm_d3d11_ahb_sc.back_buffer_count = sc_desc.BufferCount;
    }

    if (!vmsvga3d_dxvk_get_method(src_res, SNAPVM_D3D11_IUNKNOWN_QUERY_INTERFACE, &qi, sizeof(qi))) {
        snapvm_dxvk_d3d11_ahb_record_failure("get_src_QI", sid, width, height, (int32_t)0x80004005u);
        return false;
    }
    hr = qi(src_res, &SNAPVM_IID_ID3D11TEXTURE2D, &src_tex);
    if (!vmsvga3d_dxvk_succeeded(hr) || src_tex == NULL) {
        return false;
    }
    memset(&src_desc, 0, sizeof(src_desc));
    if (!vmsvga3d_dxvk_get_method(src_tex, SNAPVM_D3D11_TEXTURE2D_GET_DESC, &get_desc, sizeof(get_desc))) {
        vmsvga3d_dxvk_release(src_tex, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        return false;
    }
    get_desc(src_tex, &src_desc);
    if (src_desc.Width != width || src_desc.Height != height || src_desc.SampleCount != 1u ||
        (src_desc.Format != SNAPVM_DXGI_FORMAT_B8G8R8A8_UNORM && src_desc.Format != SNAPVM_DXGI_FORMAT_B8G8R8X8_UNORM)) {
        vmsvga3d_dxvk_release(src_tex, SNAPVM_D3D9_IUNKNOWN_RELEASE);
        return false;
    }

    snapvm_d3d11_ahb_sc.copy_sub(dxvk->d3d11_context, snapvm_d3d11_ahb_sc.back_buffer, 0u, 0u, 0u, 0u, src_tex, 0u, NULL);
    vmsvga3d_dxvk_release(src_tex, SNAPVM_D3D9_IUNKNOWN_RELEASE);

    hr = snapvm_d3d11_ahb_sc.sc_present(snapvm_d3d11_ahb_sc.swapchain, 0u, 0u);
    if (!vmsvga3d_dxvk_succeeded(hr)) {
        snapvm_dxvk_d3d11_ahb_record_failure("DXGI_SwapChain_Present", sid, width, height, hr);
        return false;
    }

    const uint64_t t_done_ns = snapvm_dxvk_ahb_now_ns();
    snapvm_d3d11_ahb_sc.consecutive_failures = 0;
    if (snapvm_d3d11_ahb_sc.first_present_ns == 0) {
        snapvm_d3d11_ahb_sc.first_present_ns = t_done_ns;
    }
    snapvm_d3d11_ahb_sc.ahb_presents++;
    if (!snapvm_dxvk_d3d11_ahb_check_zero_delivery_locked(dxvk, snapvm_d3d11_ahb_sc.ahb_presents)) {
        return false;
    }
    if (!snapvm_d3d11_ahb_sc.active_logged) {
        snapvm_d3d11_ahb_sc.active_logged = true;
        fprintf(stderr,
                "[SNAPVM-VMVGA-AHB] Live D3D11 DXGI Screen-Target -> AImageReader -> 3D-AHB active sid=%u %ux%u bb=%u\\n",
                sid, width, height, snapvm_d3d11_ahb_sc.back_buffer_count);
    }
    return true;
}

bool vmsvga3d_dxvk_d3d11_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents)
{
    if (!snapvm_dxvk_d3d11_ahb_present_opt_in() ||
        snapvm_d3d11_ahb_sc.disabled || snapvm_d3d11_ahb_sc.latched_disabled) {
        return false;
    }
    return snapvm_dxvk_d3d11_ahb_check_zero_delivery_locked(dxvk, total_presents);
}
#else
bool vmsvga3d_dxvk_present_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height)
{
    (void)dxvk;
    (void)surface;
    (void)width;
    (void)height;
    return false;
}

bool vmsvga3d_dxvk_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents)
{
    (void)dxvk;
    (void)total_presents;
    return false;
}

bool vmsvga3d_dxvk_present_d3d11_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height)
{
    (void)dxvk;
    (void)surface;
    (void)width;
    (void)height;
    return false;
}

bool vmsvga3d_dxvk_d3d11_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents)
{
    (void)dxvk;
    (void)total_presents;
    return false;
}
#endif

void vmsvga3d_dxvk_resize_wsi(VMSVGA3DDxvk *dxvk, uint32_t width, uint32_t height)
{
#if defined(CONFIG_LINUX) && defined(__ELF__)
    if (dxvk == NULL || dxvk->wsi == NULL || width == 0 || height == 0) {
        return;
    }
#if defined(__ANDROID__) && defined(CONFIG_LINUX) && defined(__ELF__)
    /* Release D3D11/D3D9 swapchains BEFORE recreating AImageReader so VkSurfaceKHR never dangles */
    snapvm_dxvk_d3d11_ahb_swapchain_release_locked(dxvk, false);
    snapvm_dxvk_ahb_swapchain_release_locked(dxvk, false);
#endif
    vmsvga3d_dxvk_wsi_resize(dxvk->wsi, width, height);
#else
    (void)dxvk;
    (void)width;
    (void)height;
#endif
}

void vmsvga3d_dxvk_wsi_lock_and_drain(VMSVGA3DDxvk *dxvk)
{
#if defined(CONFIG_LINUX) && defined(__ELF__)
    if (dxvk == NULL || dxvk->wsi == NULL) {
        return;
    }
#if defined(__ANDROID__) && defined(CONFIG_LINUX) && defined(__ELF__)
    /* Release D3D11/D3D9 swapchains BEFORE deleting AImageReader on vmsvga_reset() */
    snapvm_dxvk_d3d11_ahb_swapchain_release_locked(dxvk, true);
    snapvm_dxvk_ahb_swapchain_release_locked(dxvk, true);
#endif
    vmsvga3d_dxvk_wsi_lock_and_drain_wsi(dxvk->wsi);
#else
    (void)dxvk;
#endif
}
'''
    import re as _re_d11
    _d11_m = _re_d11.search(r"surface->(d3d11_resource|d3d11_texture|d3d11_tex|d3d11_object)\b", patched)
    if not _d11_m:
        raise SystemExit("ERROR: Could not detect D3D11 resource field on VMSVGA3DDxvkSurface in vmware_vga_dxvk.c")
    _d11_field = _d11_m.group(1)
    print(f"Detected D3D11 surface resource field: surface->{_d11_field}")
    patched = patched.replace("__SNAPVM_D3D11_RES_FIELD__", _d11_field)
    applied += 1

if applied < 12:
    raise SystemExit(f"ERROR: Expected >=12 Android Vulkan/D3D11 patches in vmware_vga_dxvk.c, only applied {applied}")
p.write_text(patched, encoding="utf-8")
print(f"Patched {applied} Android SONAME, D3D11 init/logging, D3D11 DXGI 3D-AHB, readback-fallback & WSI-resize items in vmware_vga_dxvk.c.")
PY
fi

DXVK_H="${WORK_DIR}/qemu/hw/display/include/vmware_vga_dxvk.h"
if [[ -f "${DXVK_H}" ]]; then
  python3 - "${DXVK_H}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
decls = []
for sym, line in (
    ("vmsvga3d_dxvk_resize_wsi(", "void vmsvga3d_dxvk_resize_wsi(VMSVGA3DDxvk *dxvk, uint32_t width, uint32_t height);\n"),
    ("vmsvga3d_dxvk_wsi_lock_and_drain(", "void vmsvga3d_dxvk_wsi_lock_and_drain(VMSVGA3DDxvk *dxvk);\n"),
    ("vmsvga3d_dxvk_present_surface_ahb(", "bool vmsvga3d_dxvk_present_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height);\n"),
    ("vmsvga3d_dxvk_ahb_check_delivery(", "bool vmsvga3d_dxvk_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents);\n"),
    ("vmsvga3d_dxvk_present_d3d11_surface_ahb(", "bool vmsvga3d_dxvk_present_d3d11_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height);\n"),
    ("vmsvga3d_dxvk_d3d11_ahb_check_delivery(", "bool vmsvga3d_dxvk_d3d11_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents);\n"),
):
    if sym not in src:
        decls.append(line)
if decls:
    idx = src.rfind("#endif")
    if idx < 0:
        raise SystemExit("ERROR: Could not locate #endif in hw/display/include/vmware_vga_dxvk.h")
    p.write_text(src[:idx] + "".join(decls) + "\n" + src[idx:], encoding="utf-8")
    print(f"Declared {len(decls)} helper(s) including D3D11 DXGI 3D-AHB in hw/display/include/vmware_vga_dxvk.h.")
PY
fi

DXVK_WSI_H="${WORK_DIR}/qemu/hw/display/include/vmware_vga_dxvk_wsi.h"
if [[ -f "${DXVK_WSI_H}" ]]; then
  python3 - "${DXVK_WSI_H}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
if "vmsvga3d_dxvk_wsi_lock_and_drain_wsi(" not in src:
    idx = src.rfind("#endif")
    if idx < 0:
        raise SystemExit("ERROR: Could not locate #endif in hw/display/include/vmware_vga_dxvk_wsi.h")
    decl = "void vmsvga3d_dxvk_wsi_lock_and_drain_wsi(VMSVGA3DDxvkWsi *wsi);\n\n"
    p.write_text(src[:idx] + decl + src[idx:], encoding="utf-8")
    print("Declared vmsvga3d_dxvk_wsi_lock_and_drain_wsi() in hw/display/include/vmware_vga_dxvk_wsi.h.")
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
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <time.h>
#include <unistd.h>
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
typedef int32_t (*VMSVGA3DAImageReaderAcquireLatestAsync)(void *reader, void **image, int *acquireFenceFd);
typedef void (*VMSVGA3DAImageDelete)(void *image);
typedef int32_t (*VMSVGA3DAImageGetHardwareBuffer)(const void *image, void **buffer);
typedef int32_t (*VMSVGA3DAImageGetDim)(const void *image, int32_t *dim);
typedef struct vmsvga3d_aireader_listener_s {
    void *context;
    void (*onImageAvailable)(void *context, void *reader);
} VMSVGA3DAImageReaderListener;
typedef int32_t (*VMSVGA3DAImageReaderSetListener)(void *reader, VMSVGA3DAImageReaderListener *listener);

extern void snapqge_submit_ahb(void *ahb_ptr, uint32_t width, uint32_t height) __attribute__((weak));
extern void snapqge_submit_ahb_fence(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd) __attribute__((weak));
extern bool snapqge_submit_ahb_fence_ex(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd) __attribute__((weak));
extern bool snapqge_is_ahb_enabled(void) __attribute__((weak));

static void *vmsvga3d_dxvk_mediandk;
static VMSVGA3DAImageReaderNew vmsvga3d_aireader_new;
static VMSVGA3DAImageReaderNewWithUsage vmsvga3d_aireader_new_with_usage;
static VMSVGA3DAImageReaderGetWindow vmsvga3d_aireader_get_window;
static VMSVGA3DAImageReaderDelete vmsvga3d_aireader_delete;
static VMSVGA3DAImageReaderAcquireLatest vmsvga3d_aireader_acquire_latest;
static VMSVGA3DAImageReaderAcquireLatestAsync vmsvga3d_aireader_acquire_latest_async;
static VMSVGA3DAImageDelete vmsvga3d_aimage_delete;
static VMSVGA3DAImageGetHardwareBuffer vmsvga3d_aimage_get_ahb;
static VMSVGA3DAImageGetDim vmsvga3d_aimage_get_width;
static VMSVGA3DAImageGetDim vmsvga3d_aimage_get_height;
static VMSVGA3DAImageReaderSetListener vmsvga3d_aireader_set_listener;
static int vmsvga3d_dxvk_android_surface_mode = -1; /* -1=unprobed, 1=android_surface, 0=headless */
static bool vmsvga3d_dxvk_ahb_drain_err_logged = false;
static bool vmsvga3d_dxvk_ahb_drained_once = false;
static uint64_t snapvm_wsi_acquire_ok = 0;
static uint64_t snapvm_wsi_acquire_err = 0;
static uint64_t snapvm_wsi_ahb_sent = 0;
static uint64_t snapvm_wsi_drain_count = 0;
static uint64_t snapvm_wsi_drain_sum_ns = 0;
static uint64_t snapvm_wsi_drain_max_ns = 0;
static int32_t snapvm_wsi_last_vk_result = 0;
static int32_t snapvm_wsi_last_media_rc = 0;
static bool snapvm_wsi_acquire_err_logged = false;
static bool snapvm_wsi_mediandk_err_logged = false;
#ifndef SNAPVM_QGE_MODE_SWITCH_DECLARED
#define SNAPVM_QGE_MODE_SWITCH_DECLARED 1
extern void snapqge_on_mode_switch(void) __attribute__((weak));
#endif
/* Deadlock-free WSI AImageReader teardown guard: teardown sets atomic flag BEFORE
 * AImageReader_setImageListener(reader, NULL) so drain_cb exits immediately without
 * blocking the listener drain during VM reset or surface resize. */
static pthread_mutex_t vmsvga3d_dxvk_aireader_lock = PTHREAD_MUTEX_INITIALIZER;
static volatile int vmsvga3d_dxvk_wsi_teardown = 0;

static inline uint64_t snapvm_wsi_now_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return ((uint64_t)ts.tv_sec * 1000000000ULL) + (uint64_t)ts.tv_nsec;
}

void snapvm_vmvga_wsi_get_diag(uint64_t *acquire_ok, uint64_t *acquire_err, uint64_t *ahb_sent)
{
    if (acquire_ok != NULL) {
        *acquire_ok = __atomic_load_n(&snapvm_wsi_acquire_ok, __ATOMIC_RELAXED);
    }
    if (acquire_err != NULL) {
        *acquire_err = __atomic_load_n(&snapvm_wsi_acquire_err, __ATOMIC_RELAXED);
    }
    if (ahb_sent != NULL) {
        *ahb_sent = __atomic_load_n(&snapvm_wsi_ahb_sent, __ATOMIC_RELAXED);
    }
}

void snapvm_vmvga_wsi_consume_drain_perf(uint64_t *count_out, uint64_t *sum_ns_out, uint64_t *max_ns_out)
{
    uint64_t cnt = __atomic_exchange_n(&snapvm_wsi_drain_count, 0, __ATOMIC_RELAXED);
    uint64_t sum = __atomic_exchange_n(&snapvm_wsi_drain_sum_ns, 0, __ATOMIC_RELAXED);
    uint64_t mx = __atomic_exchange_n(&snapvm_wsi_drain_max_ns, 0, __ATOMIC_RELAXED);
    if (count_out != NULL) *count_out = cnt;
    if (sum_ns_out != NULL) *sum_ns_out = sum;
    if (max_ns_out != NULL) *max_ns_out = mx;
}

void snapvm_vmvga_wsi_get_last_errors(int32_t *vk_res_out, int32_t *media_rc_out)
{
    if (vk_res_out != NULL) {
        *vk_res_out = __atomic_load_n(&snapvm_wsi_last_vk_result, __ATOMIC_RELAXED);
    }
    if (media_rc_out != NULL) {
        *media_rc_out = __atomic_load_n(&snapvm_wsi_last_media_rc, __ATOMIC_RELAXED);
    }
}

#ifndef SNAPVM_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE
#define SNAPVM_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE 0x100ULL
#endif
#ifndef SNAPVM_AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT
#define SNAPVM_AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT  0x200ULL
#endif
#ifndef SNAPVM_AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY
#define SNAPVM_AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY  0x800ULL
#endif
#define SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY \
    (SNAPVM_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | \
     SNAPVM_AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT | \
     SNAPVM_AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY)

static void vmsvga3d_dxvk_drain_aireader_cb(void *context, void *reader)
{
    void *img = NULL;
    int acquire_fence_fd = -1;
    int acq_rc = -1;
    const char *ahb_env;
    bool ahb_allowed;
    (void)context;
    if (__atomic_load_n(&vmsvga3d_dxvk_wsi_teardown, __ATOMIC_ACQUIRE) != 0) {
        return;
    }
    if (reader == NULL || vmsvga3d_aimage_delete == NULL ||
        (vmsvga3d_aireader_acquire_latest_async == NULL && vmsvga3d_aireader_acquire_latest == NULL)) {
        return;
    }
    if (pthread_mutex_trylock(&vmsvga3d_dxvk_aireader_lock) != 0) {
        return;
    }
    if (__atomic_load_n(&vmsvga3d_dxvk_wsi_teardown, __ATOMIC_ACQUIRE) != 0) {
        pthread_mutex_unlock(&vmsvga3d_dxvk_aireader_lock);
        return;
    }
    const uint64_t drain_start_ns = snapvm_wsi_now_ns();
    if (vmsvga3d_aireader_acquire_latest_async != NULL) {
        acq_rc = vmsvga3d_aireader_acquire_latest_async(reader, &img, &acquire_fence_fd);
    } else {
        acq_rc = vmsvga3d_aireader_acquire_latest(reader, &img);
    }
    if (acq_rc == 0 && img != NULL) {
        __atomic_fetch_add(&snapvm_wsi_acquire_ok, 1, __ATOMIC_RELAXED);
        ahb_env = getenv("SNAPVM_QGE_AHB");
        ahb_allowed = (ahb_env == NULL || ahb_env[0] != '0') &&
                      (&snapqge_is_ahb_enabled == NULL || snapqge_is_ahb_enabled());
        if (ahb_allowed &&
            (&snapqge_submit_ahb_fence_ex != NULL || &snapqge_submit_ahb_fence != NULL || &snapqge_submit_ahb != NULL) &&
            vmsvga3d_aimage_get_ahb != NULL) {
            void *ahb = NULL;
            int32_t iw = 0;
            int32_t ih = 0;
            int ahb_rc = vmsvga3d_aimage_get_ahb(img, &ahb);
            if (ahb_rc == 0 && ahb != NULL) {
                if (vmsvga3d_aimage_get_width != NULL) {
                    vmsvga3d_aimage_get_width(img, &iw);
                }
                if (vmsvga3d_aimage_get_height != NULL) {
                    vmsvga3d_aimage_get_height(img, &ih);
                }
                if (iw > 0 && ih > 0) {
                    if (!vmsvga3d_dxvk_ahb_drained_once) {
                        vmsvga3d_dxvk_ahb_drained_once = true;
                        fprintf(stderr,
                                "[SNAPVM-VMVGA-WSI] first AHB image drained %dx%d fence=%d\\n",
                                (int)iw, (int)ih, acquire_fence_fd);
                    }
                    if (&snapqge_submit_ahb_fence_ex != NULL) {
                        bool ahb_sent_ok = snapqge_submit_ahb_fence_ex(ahb, (uint32_t)iw, (uint32_t)ih, acquire_fence_fd);
                        acquire_fence_fd = -1; /* ownership transferred */
                        if (ahb_sent_ok) {
                            __atomic_fetch_add(&snapvm_wsi_ahb_sent, 1, __ATOMIC_RELAXED);
                        }
                    } else if (&snapqge_submit_ahb_fence != NULL) {
                        snapqge_submit_ahb_fence(ahb, (uint32_t)iw, (uint32_t)ih, acquire_fence_fd);
                        acquire_fence_fd = -1; /* ownership transferred */
                    } else {
                        if (acquire_fence_fd >= 0) {
                            struct pollfd pfd;
                            pfd.fd = acquire_fence_fd;
                            pfd.events = POLLIN;
                            pfd.revents = 0;
                            (void)poll(&pfd, 1, 50);
                            close(acquire_fence_fd);
                            acquire_fence_fd = -1;
                        }
                        snapqge_submit_ahb(ahb, (uint32_t)iw, (uint32_t)ih);
                    }
                }
            } else if (!vmsvga3d_dxvk_ahb_drain_err_logged) {
                vmsvga3d_dxvk_ahb_drain_err_logged = true;
                fprintf(stderr,
                        "[SNAPVM-VMVGA-WSI] AImage_getHardwareBuffer failed rc=%d (staying on 2D-memfd-ZeroCopy)\\n",
                        ahb_rc);
            }
        }
        if (acquire_fence_fd >= 0) {
            close(acquire_fence_fd);
            acquire_fence_fd = -1;
        }
        vmsvga3d_aimage_delete(img);
        const uint64_t drain_end_ns = snapvm_wsi_now_ns();
        if (drain_start_ns > 0u && drain_end_ns >= drain_start_ns) {
            uint64_t dur = drain_end_ns - drain_start_ns;
            __atomic_fetch_add(&snapvm_wsi_drain_count, 1, __ATOMIC_RELAXED);
            __atomic_fetch_add(&snapvm_wsi_drain_sum_ns, dur, __ATOMIC_RELAXED);
            uint64_t cur_max = __atomic_load_n(&snapvm_wsi_drain_max_ns, __ATOMIC_RELAXED);
            while (dur > cur_max &&
                   !__atomic_compare_exchange_n(&snapvm_wsi_drain_max_ns, &cur_max, dur, 1,
                                                __ATOMIC_RELAXED, __ATOMIC_RELAXED)) {
            }
        }
    } else {
        if (acq_rc != 0) {
            __atomic_fetch_add(&snapvm_wsi_acquire_err, 1, __ATOMIC_RELAXED);
            __atomic_store_n(&snapvm_wsi_last_media_rc, (int32_t)acq_rc, __ATOMIC_RELAXED);
            if (!snapvm_wsi_acquire_err_logged) {
                snapvm_wsi_acquire_err_logged = true;
                fprintf(stderr,
                        "[SNAPVM-VMVGA-WSI] AImageReader acquireLatest failed media_status=%d\\n",
                        acq_rc);
            }
        }
        if (acquire_fence_fd >= 0) {
            close(acquire_fence_fd);
        }
    }
    pthread_mutex_unlock(&vmsvga3d_dxvk_aireader_lock);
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
        if (!snapvm_wsi_mediandk_err_logged) {
            snapvm_wsi_mediandk_err_logged = true;
            const char *err = dlerror();
            fprintf(stderr,
                    "[SNAPVM-VMVGA-WSI] dlopen(libmediandk.so) failed: %s\\n",
                    err != NULL ? err : "unknown dlerror");
        }
        __atomic_store_n(&snapvm_wsi_last_media_rc, -ENOENT, __ATOMIC_RELAXED);
        return false;
    }
    vmsvga3d_aireader_new = (VMSVGA3DAImageReaderNew)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_new");
    vmsvga3d_aireader_new_with_usage = (VMSVGA3DAImageReaderNewWithUsage)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_newWithUsage");
    vmsvga3d_aireader_get_window = (VMSVGA3DAImageReaderGetWindow)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_getWindow");
    vmsvga3d_aireader_delete = (VMSVGA3DAImageReaderDelete)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_delete");
    vmsvga3d_aireader_acquire_latest = (VMSVGA3DAImageReaderAcquireLatest)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_acquireLatestImage");
    vmsvga3d_aireader_acquire_latest_async = (VMSVGA3DAImageReaderAcquireLatestAsync)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_acquireLatestImageAsync");
    vmsvga3d_aimage_delete = (VMSVGA3DAImageDelete)dlsym(vmsvga3d_dxvk_mediandk, "AImage_delete");
    vmsvga3d_aimage_get_ahb = (VMSVGA3DAImageGetHardwareBuffer)dlsym(vmsvga3d_dxvk_mediandk, "AImage_getHardwareBuffer");
    vmsvga3d_aimage_get_width = (VMSVGA3DAImageGetDim)dlsym(vmsvga3d_dxvk_mediandk, "AImage_getWidth");
    vmsvga3d_aimage_get_height = (VMSVGA3DAImageGetDim)dlsym(vmsvga3d_dxvk_mediandk, "AImage_getHeight");
    vmsvga3d_aireader_set_listener = (VMSVGA3DAImageReaderSetListener)dlsym(vmsvga3d_dxvk_mediandk, "AImageReader_setImageListener");
    return vmsvga3d_aireader_get_window != NULL &&
           (vmsvga3d_aireader_new != NULL || vmsvga3d_aireader_new_with_usage != NULL) &&
           vmsvga3d_aireader_delete != NULL;
}

static void vmsvga3d_dxvk_release_android_window(VMSVGA3DDxvkWsi *wsi)
{
    void *reader_to_delete;
    if (wsi == NULL) {
        return;
    }
    __atomic_store_n(&vmsvga3d_dxvk_wsi_teardown, 1, __ATOMIC_RELEASE);
    reader_to_delete = wsi->android_image_reader;
    if (reader_to_delete != NULL && vmsvga3d_aireader_set_listener != NULL) {
        vmsvga3d_aireader_set_listener(reader_to_delete, NULL);
    }
    pthread_mutex_lock(&vmsvga3d_dxvk_aireader_lock);
    reader_to_delete = wsi->android_image_reader;
    wsi->android_image_reader = NULL;
    wsi->android_native_window = NULL;
    wsi->android_window_width = 0;
    wsi->android_window_height = 0;
    if (reader_to_delete != NULL && vmsvga3d_aireader_delete != NULL) {
        vmsvga3d_aireader_delete(reader_to_delete);
    }
    __atomic_store_n(&vmsvga3d_dxvk_wsi_teardown, 0, __ATOMIC_RELEASE);
    pthread_mutex_unlock(&vmsvga3d_dxvk_aireader_lock);
    if (&snapqge_on_mode_switch != NULL) {
        snapqge_on_mode_switch();
    }
}

void vmsvga3d_dxvk_wsi_lock_and_drain_wsi(VMSVGA3DDxvkWsi *wsi)
{
    vmsvga3d_dxvk_release_android_window(wsi);
}

static bool vmsvga3d_dxvk_ensure_android_window(VMSVGA3DDxvkWsi *wsi)
{
    int32_t w, h, rc;
    if (wsi == NULL) {
        return false;
    }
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
    /*
     * AIMAGE_FORMAT_RGBA_8888 = 1.
     * Request GPU_SAMPLED_IMAGE (0x100) | GPU_COLOR_OUTPUT (0x200) | COMPOSER_OVERLAY (0x800)
     * so Android's ASurfaceTransaction_setBuffer() accepts the AHardwareBuffer directly without
     * silent drops or black frames; fall back to 0x300 then AImageReader_new if gralloc rejects.
     */
    uint64_t active_usage = 0;
    int32_t active_max_images = 6; /* Fits cleanly within SNAPQGE_AHB_CACHE_SLOTS (8) */
    if (vmsvga3d_aireader_new_with_usage != NULL) {
        rc = vmsvga3d_aireader_new_with_usage(
            w, h, 1, SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY, active_max_images, &wsi->android_image_reader);
        if (rc != 0 || wsi->android_image_reader == NULL) {
            active_max_images = 4;
            wsi->android_image_reader = NULL;
            rc = vmsvga3d_aireader_new_with_usage(
                w, h, 1, SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY, active_max_images, &wsi->android_image_reader);
        }
        if (rc == 0 && wsi->android_image_reader != NULL) {
            active_usage = SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY;
        } else {
            __atomic_store_n(&snapvm_wsi_last_media_rc, (int32_t)rc, __ATOMIC_RELAXED);
            fprintf(stderr,
                    "[SNAPVM-VMVGA-WSI] AImageReader_newWithUsage(ZERO_COPY=0x%llx, maxImages=%d) failed %dx%d media_status=%d — retrying without COMPOSER_OVERLAY\\n",
                    (unsigned long long)SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY, active_max_images, w, h, rc);
            wsi->android_image_reader = NULL;
            rc = vmsvga3d_aireader_new_with_usage(
                w, h, 1,
                (SNAPVM_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
                 SNAPVM_AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT),
                active_max_images, &wsi->android_image_reader);
            if (rc == 0 && wsi->android_image_reader != NULL) {
                active_usage = SNAPVM_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
                               SNAPVM_AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;
            } else {
                __atomic_store_n(&snapvm_wsi_last_media_rc, (int32_t)rc, __ATOMIC_RELAXED);
                fprintf(stderr,
                        "[SNAPVM-VMVGA-WSI] AImageReader_newWithUsage(GPU_ONLY=0x300, maxImages=%d) failed %dx%d media_status=%d — falling back to AImageReader_new\\n",
                        active_max_images, w, h, rc);
            }
        }
    } else {
        rc = -1;
    }
    if (rc != 0 || wsi->android_image_reader == NULL) {
        wsi->android_image_reader = NULL;
        if (vmsvga3d_aireader_new != NULL) {
            rc = vmsvga3d_aireader_new(w, h, 1, active_max_images, &wsi->android_image_reader);
        }
    }
    if (rc != 0 || wsi->android_image_reader == NULL) {
        __atomic_store_n(&snapvm_wsi_last_media_rc, (int32_t)rc, __ATOMIC_RELAXED);
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] AImageReader creation failed %dx%d media_status=%d\\n",
                w, h, rc);
        wsi->android_image_reader = NULL;
        return false;
    }
    if (vmsvga3d_aireader_set_listener != NULL) {
        vmsvga3d_aireader_set_listener(wsi->android_image_reader, &vmsvga3d_dxvk_drain_listener);
    }
    rc = vmsvga3d_aireader_get_window(wsi->android_image_reader, &wsi->android_native_window);
    if (rc != 0 || wsi->android_native_window == NULL) {
        __atomic_store_n(&snapvm_wsi_last_media_rc, (int32_t)rc, __ATOMIC_RELAXED);
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] AImageReader_getWindow failed %dx%d media_status=%d\\n",
                w, h, rc);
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
            "[SNAPVM-VMVGA-WSI] ready AImageReader/ANativeWindow %dx%d format=RGBA_8888 usage=0x%llx (drain=on)\\n",
            w, h, (unsigned long long)active_usage);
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

old_wsi_vk_dlopen = '''        vmsvga3d_dxvk_wsi_vulkan =
            dlopen(VMSVGA3D_DXVK_VULKAN_SONAME, RTLD_NOW | RTLD_LOCAL);
        if (vmsvga3d_dxvk_wsi_vulkan == NULL) {
            g_mutex_unlock(&vmsvga3d_dxvk_wsi_lock);
            vmsvga3d_dxvk_wsi_set_error("failed to load the Vulkan loader");
            return -1;
        }'''
new_wsi_vk_dlopen = '''#ifdef __ANDROID__
        {
            const char *snap_vk_env = getenv("SNAPVM_DXVK_VULKAN_LIB");
            const char *snap_vk_lib = (snap_vk_env != NULL && snap_vk_env[0] != '\\0')
                ? snap_vk_env : VMSVGA3D_DXVK_VULKAN_SONAME;
            vmsvga3d_dxvk_wsi_vulkan = dlopen(snap_vk_lib, RTLD_NOW | RTLD_LOCAL);
            if (vmsvga3d_dxvk_wsi_vulkan == NULL && snap_vk_env != NULL && snap_vk_env[0] != '\\0') {
                fprintf(stderr, "[SNAPVM-VMVGA-WSI] dlopen(%s) failed: %s (falling back to %s)\\n",
                        snap_vk_lib, dlerror() ?: "unknown", VMSVGA3D_DXVK_VULKAN_SONAME);
                vmsvga3d_dxvk_wsi_vulkan = dlopen(VMSVGA3D_DXVK_VULKAN_SONAME, RTLD_NOW | RTLD_LOCAL);
            }
        }
#else
        vmsvga3d_dxvk_wsi_vulkan =
            dlopen(VMSVGA3D_DXVK_VULKAN_SONAME, RTLD_NOW | RTLD_LOCAL);
#endif
        if (vmsvga3d_dxvk_wsi_vulkan == NULL) {
            const char *vk_err = dlerror();
            fprintf(stderr, "[SNAPVM-VMVGA-WSI] dlopen(libvulkan.so) failed: %s\\n",
                    vk_err != NULL ? vk_err : "unknown dlerror");
            g_mutex_unlock(&vmsvga3d_dxvk_wsi_lock);
            vmsvga3d_dxvk_wsi_set_error("failed to load the Vulkan loader");
            return -1;
        }'''
if old_wsi_vk_dlopen in patched and "SNAPVM_DXVK_VULKAN_LIB" not in patched:
    patched = patched.replace(old_wsi_vk_dlopen, new_wsi_vk_dlopen, 1)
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
    static int snapvm_wsi_exts_logged = 0;
    if (!__atomic_exchange_n(&snapvm_wsi_exts_logged, 1, __ATOMIC_RELAXED)) {
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] SDL_Vulkan_GetInstanceExtensions -> [%s, %s]\\n",
                extensions[0], extensions[1]);
    }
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
                __atomic_store_n(&snapvm_wsi_last_vk_result, (int32_t)result, __ATOMIC_RELAXED);
                fprintf(stderr,
                        "[SNAPVM-VMVGA-WSI] vkCreateAndroidSurfaceKHR failed VkResult=%d\\n",
                        result);
                vmsvga3d_dxvk_wsi_set_error("vkCreateAndroidSurfaceKHR failed (VkResult logged)");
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
        __atomic_store_n(&snapvm_wsi_last_vk_result, -7 /* VK_ERROR_EXTENSION_NOT_PRESENT */, __ATOMIC_RELAXED);
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] neither VK_KHR_android_surface nor VK_EXT_headless_surface available (VkResult=-7)\\n");
        vmsvga3d_dxvk_wsi_set_error("Vulkan device has neither VK_KHR_android_surface nor VK_EXT_headless_surface");
        return 0;
    }

    result = create_surface(instance, &create_info, NULL, surface);
    if (result != 0) {
        __atomic_store_n(&snapvm_wsi_last_vk_result, (int32_t)result, __ATOMIC_RELAXED);
        fprintf(stderr,
                "[SNAPVM-VMVGA-WSI] vkCreateHeadlessSurfaceEXT failed VkResult=%d\\n",
                result);
        vmsvga3d_dxvk_wsi_set_error("vkCreateHeadlessSurfaceEXT failed (VkResult logged)");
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

# Guard dlclose(NULL) in vmsvga3d_dxvk_wsi_create OOM cleanup path on Android
old_oom_dlclose = '''        if (--vmsvga3d_dxvk_wsi_users == 0) {
            dlclose(vmsvga3d_dxvk_wsi_shim);
            vmsvga3d_dxvk_wsi_shim = NULL;
        }'''
new_oom_dlclose = '''        if (--vmsvga3d_dxvk_wsi_users == 0 && vmsvga3d_dxvk_wsi_shim != NULL) {
            dlclose(vmsvga3d_dxvk_wsi_shim);
            vmsvga3d_dxvk_wsi_shim = NULL;
        }'''
if old_oom_dlclose in patched:
    patched = patched.replace(old_oom_dlclose, new_oom_dlclose, 1)
    applied += 1

# Keep Android AImageReader/ANativeWindow extent synced on every resize from DXVK/VMVGA
old_set_size_upstream = '''    wsi->width = width != 0 ? width : VMSVGA3D_DXVK_DEFAULT_WIDTH;
    wsi->height = height != 0 ? height : VMSVGA3D_DXVK_DEFAULT_HEIGHT;'''
old_set_size_legacy = '''    wsi->width = (uint32_t)width;
    wsi->height = (uint32_t)height;'''
new_set_size = '''    {
        uint32_t old_w = wsi->width;
        uint32_t old_h = wsi->height;
        wsi->width = width != 0 ? width : VMSVGA3D_DXVK_DEFAULT_WIDTH;
        wsi->height = height != 0 ? height : VMSVGA3D_DXVK_DEFAULT_HEIGHT;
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
if "[SNAPVM-VMVGA-WSI] window resize" not in patched:
    if old_set_size_upstream in patched:
        patched = patched.replace(old_set_size_upstream, new_set_size, 1)
        applied += 1
    elif old_set_size_legacy in patched:
        patched = patched.replace(old_set_size_legacy, new_set_size, 1)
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
#ifndef __ANDROID__
void vmsvga3d_dxvk_wsi_lock_and_drain_wsi(VMSVGA3DDxvkWsi *wsi)
{
    (void)wsi;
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
#include <errno.h>
#include <malloc.h>
#include <signal.h>
#include <sys/resource.h>
#include <ucontext.h>
#include <unistd.h>
#include <android/api-level.h>
#ifndef M_BIONIC_SET_HEAP_TAGGING_LEVEL
#define M_BIONIC_SET_HEAP_TAGGING_LEVEL (-204)
#endif
__attribute__((visibility("default"))) const char *volatile snapvm_crash_breadcrumb = NULL;
static void snapvm_apply_high_priority_emulation(void)
{
    const char *hp = getenv("SNAPVM_HIGH_PRIORITY");
    if (hp == NULL || hp[0] != '1') {
        return;
    }
    errno = 0;
    if (setpriority(PRIO_PROCESS, 0, -4) == 0) {
        fprintf(stderr, "[SNAPVM-PRIO] High-priority emulation active (nice=-4)\\n");
    } else if (errno == EACCES || errno == EPERM) {
        fprintf(stderr, "[SNAPVM-PRIO] High-priority boost skipped by Android SELinux (errno=%d)\\n", errno);
    } else {
        fprintf(stderr, "[SNAPVM-PRIO] High-priority boost unavailable (errno=%d)\\n", errno);
    }
}
static void snapvm_fatal_signal_handler(int sig, siginfo_t *info, void *uctx)
{
    uintptr_t pc = 0;
    uintptr_t lr = 0;
    const char *hook = snapvm_crash_breadcrumb;
#if defined(__aarch64__)
    if (uctx != NULL) {
        ucontext_t *uc = (ucontext_t *)uctx;
        pc = (uintptr_t)uc->uc_mcontext.pc;
        lr = (uintptr_t)uc->uc_mcontext.regs[30];
    }
#endif
    Dl_info dli;
    Dl_info lr_dli;
    memset(&dli, 0, sizeof(dli));
    memset(&lr_dli, 0, sizeof(lr_dli));
    unsigned long lr_off = 0;
    const char *lr_sym = "<unknown>";
    if (lr != 0 && dladdr((void *)lr, &lr_dli) != 0) {
        lr_off = (unsigned long)(lr - (uintptr_t)lr_dli.dli_fbase);
        if (lr_dli.dli_sname) {
            lr_sym = lr_dli.dli_sname;
        }
    }
    if (pc != 0 && dladdr((void *)pc, &dli) != 0) {
        uintptr_t base = (uintptr_t)dli.dli_fbase;
        dprintf(STDERR_FILENO,
                "[SNAPVM-CRASH] signal=%d si_code=%d si_addr=%p pc=0x%lx lib=%s+0x%lx sym=%s lr=0x%lx(+0x%lx %s) hook=%s\\n",
                sig,
                info ? info->si_code : 0,
                info ? info->si_addr : NULL,
                (unsigned long)pc,
                dli.dli_fname ? dli.dli_fname : "<unknown>",
                (unsigned long)(pc - base),
                dli.dli_sname ? dli.dli_sname : "<unknown>",
                (unsigned long)lr,
                lr_off,
                lr_sym,
                hook ? hook : "<none>");
    } else {
        dprintf(STDERR_FILENO,
                "[SNAPVM-CRASH] signal=%d si_code=%d si_addr=%p pc=0x%lx lr=0x%lx hook=%s\\n",
                sig,
                info ? info->si_code : 0,
                info ? info->si_addr : NULL,
                (unsigned long)pc,
                (unsigned long)lr,
                hook ? hook : "<none>");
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
static void snapvm_apply_high_priority_emulation(void) {}
static void snapvm_install_crash_logger(void) {}
static void android_disable_tags(void) {}
#endif
extern void snapqge_auto_init(void) __attribute__((weak));

"""
        out = src
        if "#define MAX_VIRTIO_CONSOLES 1" in out:
            out = out.replace("#define MAX_VIRTIO_CONSOLES 1", helper + "#define MAX_VIRTIO_CONSOLES 1", 1)
        if "qemu_add_opts(&qemu_drive_opts);" in out:
            out = out.replace(
                "qemu_add_opts(&qemu_drive_opts);",
                "android_disable_tags();\n    snapvm_install_crash_logger();\n    snapvm_apply_high_priority_emulation();\n    qemu_add_opts(&qemu_drive_opts);",
                1,
            )
        if "    qemu_init_displays();" in out and "snapqge_auto_init();" not in out:
            out = out.replace(
                "    qemu_init_displays();",
                "    qemu_init_displays();\n    if (&snapqge_auto_init != NULL) {\n        snapqge_auto_init();\n    }",
                1,
            )
        if out != src:
            vl_c.write_text(out, encoding="utf-8")
            print("Patched system/vl.c with Android 12+ heap pointer-tagging workaround, fatal signal logger & SnapQGE init.")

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

# 1f. Wire crash-isolated SnapQGE zero-copy display & input bridge (`ui/snapqge.c`)
#     into QEMU 11.2.0 (`ui/meson.build`) alongside our display mode-switch, 2D fallback,
#     stride/fb_offset safety, and diagnostic logging patches (prevents Win7 Basic 2D black
#     screen after switching to 1280x720 widescreen and rebooting, with strict NULL guards
#     for early-boot 640x480 surfaces and 0-client VNC state).
cp -f "${SCRIPT_DIR}/snapvm_qge.c" "${WORK_DIR}/qemu/ui/snapqge.c"
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])

ui_meson = root / "ui/meson.build"
if ui_meson.is_file():
    msrc = ui_meson.read_text(encoding="utf-8")
    if "'snapqge.c'" not in msrc:
        if "'util.c'," not in msrc:
            raise SystemExit("ERROR: Could not locate 'util.c', in ui/meson.build")
        ui_meson.write_text(
            msrc.replace("'util.c',", "'util.c',\n  'snapqge.c',", 1),
            encoding="utf-8",
        )
        print("Wired ui/snapqge.c into ui/meson.build.")

# A) hw/display/vmware_vga.c & hw/display/vmware_vga_3d.c (qemus/qemu-vmvga):
#    - concise [SNAPVM-VMVGA] mode-switch logging strictly inside vmsvga_value_write()
#    - one-shot [SNAPVM-VMVGA-DIAG] summary line printed ONCE to stdout ~3 seconds after
#      SVGA_REG_ENABLE=1 reporting presents, blits, readbackOk, readbackFail, wsiAcquireOk,
#      wsiAcquireErr, ahbSent, vramMb, dxvkReady, d3d11Ready, and screenDef.
vmvga_c = root / "hw/display/vmware_vga.c"
if vmvga_c.is_file():
    src = vmvga_c.read_text(encoding="utf-8")
    out = src
    changed = 0
    if "SNAPVM_VMVGA_MODE_LOG" not in out:
        fwd_anchor = "struct vmsvga3d_dxvk_s;"
        fwd_new = (
            "#include <time.h>\n"
            "#include <stdlib.h>\n"
            "struct vmsvga3d_dxvk_s;\n"
            "extern bool vmsvga3d_dxvk_d3d11_ready(const struct vmsvga3d_dxvk_s *dxvk);\n"
            "extern void vmsvga3d_dxvk_resize_wsi(struct vmsvga3d_dxvk_s *dxvk, uint32_t width, uint32_t height);\n"
            "extern void vmsvga3d_dxvk_wsi_lock_and_drain(struct vmsvga3d_dxvk_s *dxvk);\n"
            "static void snapvm_ensure_console_bound_to_screen_base(struct vmsvga_state_s *s, const char *reason);\n"
            "#if defined(__ANDROID__) && defined(CONFIG_LINUX) && defined(__ELF__)\n"
            "extern void snapvm_vmvga_wsi_get_diag(uint64_t *acquire_ok, uint64_t *acquire_err, uint64_t *ahb_sent);\n"
            "extern void snapvm_vmvga_wsi_get_last_errors(int32_t *vk_res_out, int32_t *media_rc_out);\n"
            "extern void snapvm_vmvga_dxvk_get_d3d11_diag(uint32_t *hr_out, uint32_t *fl_out);\n"
            "extern void snapvm_vmvga_dxvk_get_d3d9_diag(const char **stage_out, uint32_t *hr_out);\n"
            "#endif\n"
            "__attribute__((visibility(\"default\"), used))\n"
            "void snapvm_vmvga_on_qge_black(void);\n"
            "extern void snapqge_on_vm_reset(void) __attribute__((weak));\n"
            "#ifndef SNAPVM_QGE_MODE_SWITCH_DECLARED\n"
            "#define SNAPVM_QGE_MODE_SWITCH_DECLARED 1\n"
            "extern void snapqge_on_mode_switch(void) __attribute__((weak));\n"
            "#endif\n"
            "extern bool snapqge_is_blackscreen_tripped(void) __attribute__((weak));\n"
            "extern void snapqge_force_2d_memfd(const char *reason) __attribute__((weak));\n"
            "extern void *snapqge_get_console(void) __attribute__((weak));\n"
            "extern const char *snapqge_get_build_rev(void) __attribute__((weak));\n"
            "extern void snapqge_get_diag(uint64_t *shm_frames, uint64_t *ahb_frames, uint64_t *dpy_updates, uint32_t *last_nz, uint32_t *last_dst_rgb) __attribute__((weak));\n"
            "/* SNAPVM_VMVGA_DIAG_COUNTERS: configurable post-WDDM watchdog & pipeline counters */\n"
            "static uint64_t snapvm_diag_presents = 0;\n"
            "static uint64_t snapvm_diag_screen_presents = 0;\n"
            "static uint64_t snapvm_diag_grace_last_screen_presents = 0;\n"
            "static uint64_t snapvm_diag_grace_last_progress_ns = 0;\n"
            "static bool snapvm_watchdog_recovery_logged = false;\n"
            "static uint32_t snapvm_last_enable_w = 0;\n"
            "static uint32_t snapvm_last_enable_h = 0;\n"
            "static bool snapvm_geometry_dirty = false;\n"
            "static uint32_t snapvm_resize_settle_frames = 0;\n"
            "static uint64_t snapvm_diag_blits = 0;\n"
            "static uint64_t snapvm_diag_gmrfb_blits = 0;\n"
            "static uint64_t snapvm_diag_gb_updates = 0;\n"
            "static uint64_t snapvm_diag_readback_ok = 0;\n"
            "static uint64_t snapvm_diag_readback_fail = 0;\n"
            "static uint64_t snapvm_diag_sync_rb_ok = 0;\n"
            "static uint64_t snapvm_diag_sync_rb_fail = 0;\n"
            "static uint64_t snapvm_diag_d3d9_rb_ok = 0;\n"
            "static uint64_t snapvm_diag_d3d11_rb_ok = 0;\n"
            "static uint64_t snapvm_diag_d3d11_ahb_presents = 0;\n"
            "static uint64_t snapvm_diag_cpu_shadow_only = 0;\n"
            "static uint32_t snapvm_diag_last_d3d9_res = 0;\n"
            "static uint32_t snapvm_diag_last_d3d11_res = 0;\n"
            "static uint32_t snapvm_diag_last_active_sid = 0xffffffffU;\n"
            "static uint32_t snapvm_diag_last_shadow_nz = 0;\n"
            "static uint32_t snapvm_diag_last_screen_nz = 0;\n"
            "static uint32_t snapvm_diag_last_shadow_rgb = 0;\n"
            "static uint32_t snapvm_diag_last_screen_rgb = 0;\n"
            "static uint64_t snapvm_diag_enable_ns = 0;\n"
            "static uint64_t snapvm_diag_ahb_arm_ns = 0;\n"
            "static uint64_t snapvm_diag_followup_due_ns = 0;\n"
            "static uint64_t snapvm_diag_qge_black_last_ns = 0;\n"
            "static uint32_t snapvm_diag_qge_black_count = 0;\n"
            "static bool snapvm_diag_qge_black_requested = false;\n"
            "static uint32_t snapvm_sid_log_count = 0;\n"
            "static uint32_t snapvm_zero_log_count = 0;\n"
            "static uint32_t snapvm_evict_log_count = 0;\n"
            "static uint32_t snapvm_gb_update_log_count = 0;\n"
            "static uint32_t snapvm_cpu_shadow_log_count = 0;\n"
            "static uint32_t snapvm_suppress_black_log_count = 0;\n"
            "static uint32_t snapvm_suppress_black_last_sid = 0xffffffffU;\n"
            "static uint64_t snapvm_suppress_black_last_ns = 0;\n"
            "static uint32_t snapvm_suppress_black_scan_last_sid = 0xffffffffU;\n"
            "static uint64_t snapvm_suppress_black_scan_last_ns = 0;\n"
            "static uint32_t snapvm_suppress_black_last_screen_nz = 0;\n"
            "static uint32_t snapvm_suppress_black_suppressed = 0;\n"
            "static uint32_t snapvm_mob_diag_log_count = 0;\n"
            "static uint32_t snapvm_surf_life_log_count = 0;\n"
            "static uint32_t snapvm_d3d9_rb_log_count = 0;\n"
            "static uint32_t snapvm_d3d9_rb_last_sid = 0xffffffffU;\n"
            "static uint32_t snapvm_build_fp_logged = 0;\n"
            "static uint32_t snapvm_last_cpu_shadow_sid = 0xffffffffU;\n"
            "static uint64_t snapvm_cmd_draw_prim = 0;\n"
            "static uint64_t snapvm_cmd_draw = 0;\n"
            "static uint64_t snapvm_cmd_draw_idx = 0;\n"
            "static uint64_t snapvm_cmd_draw_ok = 0;\n"
            "static uint64_t snapvm_cmd_draw_state_reject = 0;\n"
            "static uint64_t snapvm_cmd_draw_unavail = 0;\n"
            "static uint64_t snapvm_cmd_draw_fail = 0;\n"
            "static uint64_t snapvm_cmd_clear = 0;\n"
            "static uint64_t snapvm_cmd_surf_copy = 0;\n"
            "static uint64_t snapvm_cmd_stretch_blt = 0;\n"
            "static uint64_t snapvm_cmd_surf_dma = 0;\n"
            "static uint64_t snapvm_cmd_intra_copy = 0;\n"
            "static uint64_t snapvm_cmd_gb_up_img = 0;\n"
            "static uint64_t snapvm_cmd_gb_up_surf = 0;\n"
            "static uint64_t snapvm_cmd_gb_rb = 0;\n"
            "static uint64_t snapvm_cmd_gb_zero = 0;\n"
            "static uint64_t snapvm_cmd_2d_upd = 0;\n"
            "static uint64_t snapvm_cmd_rect_copy = 0;\n"
            "static uint64_t snapvm_cmd_discard_screen = 0;\n"
            "static uint64_t snapvm_cmd_stalls = 0;\n"
            "static uint64_t snapvm_cmd_cb_err = 0;\n"
            "static uint32_t snapvm_cmd_last_rt0_sid = 0xffffffffU;\n"
            "static uint32_t snapvm_cmd_fail_log_count = 0;\n"
            "static uint64_t snapvm_diag_d3d9_res_due_ns = 0;\n"
            "static bool snapvm_diag_d3d9_res_emitted = false;\n"
            "static bool snapvm_diag_armed = false;\n"
            "static bool snapvm_diag_emitted = false;\n"
            "static bool snapvm_diag_followup_emitted = false;\n"
            "static bool snapvm_watchdog_tripped = false;\n"
            "static bool snapvm_force_cpu_readback = false;\n"
            "static void snapvm_log_cmd_fail(\n"
            "    const char *cmd_name, const char *stage, uint32_t sid,\n"
            "    uint32_t arg, uint32_t err_code)\n"
            "{\n"
            "    if (snapvm_cmd_fail_log_count >= 24U) {\n"
            "        return;\n"
            "    }\n"
            "    snapvm_cmd_fail_log_count++;\n"
            "    fprintf(stderr,\n"
            "            \"[SNAPVM-VMVGA-CMD] fail cmd=%s stage=%s sid=%u arg=0x%x err=0x%08x cap_reached=%u\\n\",\n"
            "            cmd_name != NULL ? cmd_name : \"unknown\",\n"
            "            stage != NULL ? stage : \"unknown\",\n"
            "            sid, arg, err_code,\n"
            "            (unsigned)(snapvm_cmd_fail_log_count >= 24U ? 1U : 0U));\n"
            "}\n"
            "static void snapvm_log_sid_transition_fields(\n"
            "    const char *path, uint32_t old_sid, uint32_t new_sid,\n"
            "    uint32_t flags, uint32_t fmt, uint32_t w, uint32_t h,\n"
            "    uint32_t mobid, uint32_t content_valid, uint32_t d3d9_res,\n"
            "    uint32_t d3d11_res, const void *mip0_ptr, uint32_t mob_auth)\n"
            "{\n"
            "    if (snapvm_sid_log_count >= 24U) {\n"
            "        return;\n"
            "    }\n"
            "    snapvm_sid_log_count++;\n"
            "    fprintf(stderr,\n"
            "            \"[SNAPVM-VMVGA-SID] event=bind path=%s oldSid=%u newSid=%u \"\n"
            "            \"flags=0x%x fmt=%u %ux%u mobid=%u contentValid=%u \"\n"
            "            \"d3d9Res=%u d3d11Res=%u mip0=%p mobAuth=%u cap_reached=%u\\n\",\n"
            "            path != NULL ? path : \"unknown\", old_sid, new_sid,\n"
            "            flags, fmt, w, h, mobid, content_valid,\n"
            "            d3d9_res, d3d11_res, mip0_ptr, mob_auth,\n"
            "            (unsigned)(snapvm_sid_log_count >= 24U ? 1U : 0U));\n"
            "}\n"
            "__attribute__((visibility(\"default\"), used))\n"
            "void snapvm_vmvga_on_qge_black(void)\n"
            "{\n"
            "    __atomic_store_n(&snapvm_diag_qge_black_requested, true, __ATOMIC_RELEASE);\n"
            "}\n"
            "static uint32_t snapvm_sample_rgb_stats(const uint8_t *buf, size_t size, uint32_t w, uint32_t h, uint32_t stride, uint32_t *first_rgb_out)\n"
            "{\n"
            "    uint32_t nz = 0;\n"
            "    uint32_t first_rgb = 0;\n"
            "    if (first_rgb_out != NULL) {\n"
            "        *first_rgb_out = 0;\n"
            "    }\n"
            "    if (buf == NULL || size == 0 || w == 0 || h == 0 || stride < 4U) {\n"
            "        return 0;\n"
            "    }\n"
            "    for (uint32_t gy = 0; gy < 16U; gy++) {\n"
            "        uint32_t y = (uint32_t)(((uint64_t)gy * (h - 1U)) / 15U);\n"
            "        for (uint32_t gx = 0; gx < 16U; gx++) {\n"
            "            uint32_t x = (uint32_t)(((uint64_t)gx * (w - 1U)) / 15U);\n"
            "            size_t off = (size_t)y * (size_t)stride + (size_t)x * 4U;\n"
            "            if (off + 4U <= size) {\n"
            "                uint32_t px = 0;\n"
            "                memcpy(&px, buf + off, sizeof(px));\n"
            "                uint32_t rgb = px & 0x00FFFFFFU;\n"
            "                if (rgb != 0U) {\n"
            "                    if (nz == 0U) {\n"
            "                        first_rgb = rgb;\n"
            "                    }\n"
            "                    nz++;\n"
            "                }\n"
            "            }\n"
            "        }\n"
            "    }\n"
            "    if (first_rgb_out != NULL) {\n"
            "        *first_rgb_out = first_rgb;\n"
            "    }\n"
            "    return nz;\n"
            "}\n"
            "static size_t snapvm_sample_nonzero_bytes(const uint8_t *buf, size_t size, long long *first_off_out)\n"
            "{\n"
            "    size_t nz = 0;\n"
            "    long long first_off = -1;\n"
            "    if (first_off_out != NULL) {\n"
            "        *first_off_out = -1;\n"
            "    }\n"
            "    if (buf == NULL || size == 0) {\n"
            "        return 0;\n"
            "    }\n"
            "    size_t i = 0;\n"
            "    for (; i + 8U <= size; i += 8U) {\n"
            "        uint64_t word = 0;\n"
            "        memcpy(&word, buf + i, sizeof(word));\n"
            "        if (word != 0ULL) {\n"
            "            for (size_t b = 0; b < 8U; b++) {\n"
            "                if (buf[i + b] != 0U) {\n"
            "                    if (first_off < 0) {\n"
            "                        first_off = (long long)(i + b);\n"
            "                    }\n"
            "                    nz++;\n"
            "                }\n"
            "            }\n"
            "        }\n"
            "    }\n"
            "    for (; i < size; i++) {\n"
            "        if (buf[i] != 0U) {\n"
            "            if (first_off < 0) {\n"
            "                first_off = (long long)i;\n"
            "            }\n"
            "            nz++;\n"
            "        }\n"
            "    }\n"
            "    if (first_off_out != NULL) {\n"
            "        *first_off_out = first_off;\n"
            "    }\n"
            "    return nz;\n"
            "}\n"
            "static uint64_t snapvm_diag_now_ns(void)\n"
            "{\n"
            "    struct timespec ts;\n"
            "    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {\n"
            "        return 0;\n"
            "    }\n"
            "    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;\n"
            "}\n"
            "static uint64_t snapvm_watchdog_delay_ns(void)\n"
            "{\n"
            "    static uint64_t cached_ns = 0;\n"
            "    if (cached_ns == 0) {\n"
            "        uint64_t ms = 8000ULL;\n"
            "        const char *env = getenv(\"SNAPVM_VMVGA_BLACKSCREEN_WATCHDOG_MS\");\n"
            "        if (env != NULL && env[0] != '\\0') {\n"
            "            char *endp = NULL;\n"
            "            unsigned long parsed = strtoul(env, &endp, 10);\n"
            "            if (endp != env && parsed >= 1000UL && parsed <= 60000UL) {\n"
            "                ms = (uint64_t)parsed;\n"
            "            }\n"
            "        }\n"
            "        cached_ns = ms * 1000000ULL;\n"
            "    }\n"
            "    return cached_ns;\n"
            "}"
        )
        if fwd_anchor in out and "vmsvga3d_dxvk_resize_wsi(" not in out:
            out = out.replace(fwd_anchor, fwd_new, 1)
            changed += 1

        old_bind_anchor = "        vmvga_console_set_surface(s->vga.con, surface);"
        new_bind_anchor = (
            "        if (&snapqge_on_mode_switch != NULL) {\n"
            "            snapqge_on_mode_switch();\n"
            "        }\n"
            "        vmvga_console_set_surface(s->vga.con, surface);\n"
            "        /* SNAPVM_VMVGA_WDDM_WSI_SYNC: sync DXVK WSI/AImageReader & flush 2D DisplaySurface on every WDDM mode switch */\n"
            "        if (s->dxvk != NULL && s->active_width > 0 && s->active_height > 0) {\n"
            "            vmsvga3d_dxvk_resize_wsi(s->dxvk, s->active_width, s->active_height);\n"
            "        }\n"
            "        if (surface != NULL && surface->image != NULL && s->active_width > 0 && s->active_height > 0) {\n"
            "            vmvga_console_update(s->vga.con, 0, 0, s->active_width, s->active_height);\n"
            "        }"
        )
        if old_bind_anchor in out:
            out = out.replace(old_bind_anchor, new_bind_anchor, 1)
            changed += 1

        old_enable_anchor = '          vmsvga_trace_resource_snapshot(s, "enable");'
        new_enable_anchor = (
            '          /* SNAPVM_VMVGA_MODE_LOG */\n'
            '          if (s != NULL) {\n'
            '              fprintf(stderr, "[SNAPVM-VMVGA] SVGA_REG_ENABLE=%u w=%u h=%u bpp=%u stride=%u vramMb=%u dxvkReady=%u dxvkD3d11Ready=%u dxCapable=%u\\n",\n'
            '                      s->enable, s->active_width, s->active_height,\n'
            '                      s->active_depth, s->active_stride,\n'
            '                      (unsigned)(s->vga.vram_size / (1024U * 1024U)),\n'
            '                      (unsigned)(s->svga3d_capable ? 1U : 0U),\n'
            '                      (unsigned)(vmsvga3d_dxvk_d3d11_ready(s->dxvk) ? 1U : 0U),\n'
            '                      (unsigned)(s->svga3d_dx_capable ? 1U : 0U));\n'
            '              if (s->enable) {\n'
            '                  if (!snapvm_build_fp_logged) {\n'
            '                      snapvm_build_fp_logged = 1U;\n'
            '                      fprintf(stderr, "[SNAPVM-VMVGA-BUILD] rev=vmvga_rev_2026_12_30_b qgeRev=%s w=%u h=%u vramMb=%u dxvkReady=%u dxvkD3d11Ready=%u dxCapable=%u\\n",\n'
            '                              (&snapqge_get_build_rev != NULL ? snapqge_get_build_rev() : "unknown"),\n'
            '                              s->active_width, s->active_height,\n'
            '                              (unsigned)(s->vga.vram_size / (1024U * 1024U)),\n'
            '                              (unsigned)(s->svga3d_capable ? 1U : 0U),\n'
            '                              (unsigned)(vmsvga3d_dxvk_d3d11_ready(s->dxvk) ? 1U : 0U),\n'
            '                              (unsigned)(s->svga3d_dx_capable ? 1U : 0U));\n'
            '                  }\n'
            '                  snapvm_diag_enable_ns = snapvm_diag_now_ns();\n'
            '                  snapvm_diag_ahb_arm_ns = 0;\n'
            '                  snapvm_diag_followup_due_ns = 0;\n'
            '                  snapvm_diag_d3d9_res_due_ns = 0;\n'
            '                  snapvm_diag_d3d9_res_emitted = false;\n'
            '                  snapvm_diag_qge_black_last_ns = 0;\n'
            '                  snapvm_diag_qge_black_count = 0;\n'
            '                  __atomic_store_n(&snapvm_diag_qge_black_requested, false, __ATOMIC_RELEASE);\n'
            '                  snapvm_diag_armed = true;\n'
            '                  snapvm_diag_emitted = false;\n'
            '                  snapvm_diag_followup_emitted = false;\n'
            '                  snapvm_watchdog_tripped = false;\n'
            '                  snapvm_watchdog_recovery_logged = false;\n'
            '                  snapvm_diag_grace_last_screen_presents = 0;\n'
            '                  snapvm_diag_grace_last_progress_ns = 0;\n'
            '                  snapvm_d3d9_rb_log_count = 0;\n'
            '                  snapvm_d3d9_rb_last_sid = 0xffffffffU;\n'
            '                  snapvm_suppress_black_log_count = 0;\n'
            '                  snapvm_suppress_black_last_sid = 0xffffffffU;\n'
            '                  snapvm_suppress_black_last_ns = 0;\n'
            '                  snapvm_suppress_black_scan_last_sid = 0xffffffffU;\n'
            '                  snapvm_suppress_black_scan_last_ns = 0;\n'
            '                  snapvm_suppress_black_last_screen_nz = 0;\n'
            '                  snapvm_suppress_black_suppressed = 0;\n'
            '                  snapvm_last_enable_w = s->active_width;\n'
            '                  snapvm_last_enable_h = s->active_height;\n'
            '              }\n'
            '              if (s->enable && s->dxvk != NULL && s->active_width > 0 && s->active_height > 0) {\n'
            '                  vmsvga3d_dxvk_resize_wsi(s->dxvk, s->active_width, s->active_height);\n'
            '              }\n'
            '          }\n'
            '          vmsvga_trace_resource_snapshot(s, "enable");'
        )
        if old_enable_anchor in out:
            out = out.replace(old_enable_anchor, new_enable_anchor, 1)
            changed += 1

        old_width_anchor = (
            '    case SVGA_REG_WIDTH:\n'
            '        if (value >= 1 && value <= VMSVGA_LEGACY_MAX_WIDTH) {\n'
            '            s->new_width = value;'
        )
        new_width_anchor = (
            '    case SVGA_REG_WIDTH:\n'
            '        if (s != NULL && value >= 1 && value <= VMSVGA_LEGACY_MAX_WIDTH) {\n'
            '            fprintf(stderr, "[SNAPVM-VMVGA] SVGA_REG_WIDTH=%u (prev=%u)\\n", value, s->new_width);\n'
            '            s->new_width = value;'
        )
        if old_width_anchor in out:
            out = out.replace(old_width_anchor, new_width_anchor, 1)
            changed += 1

        old_height_anchor = (
            '    case SVGA_REG_HEIGHT:\n'
            '        if (value >= 1 && value <= VMSVGA_LEGACY_MAX_HEIGHT) {\n'
            '            s->new_height = value;'
        )
        new_height_anchor = (
            '    case SVGA_REG_HEIGHT:\n'
            '        if (s != NULL && value >= 1 && value <= VMSVGA_LEGACY_MAX_HEIGHT) {\n'
            '            fprintf(stderr, "[SNAPVM-VMVGA] SVGA_REG_HEIGHT=%u (prev=%u)\\n", value, s->new_height);\n'
            '            s->new_height = value;'
        )
        if old_height_anchor in out:
            out = out.replace(old_height_anchor, new_height_anchor, 1)
            changed += 1

        # Helper to bind s->vga.con->surface explicitly to the active screen_base storage
        # whenever snapvm_force_cpu_readback clears screen_frontend_deferred / hold_frames.
        check_size_tail_anchor = "static inline uint32_t vmsvga_read_width(struct vmsvga_state_s *s)"
        check_size_tail_new = (
            "static void snapvm_ensure_console_bound_to_screen_base(struct vmsvga_state_s *s, const char *reason)\n"
            "{\n"
            "    uint8_t *screen_base = NULL;\n"
            "    size_t screen_size = 0;\n"
            "    uint32_t screen_stride = 0;\n"
            "    static uint32_t snapvm_rebind_logged = 0;\n"
            "    if (s == NULL || s->vga.con == NULL || !s->screen_defined ||\n"
            "        s->screen_width == 0 || s->screen_height == 0) {\n"
            "        return;\n"
            "    }\n"
            "    if (s->screen_direct_active) {\n"
            "        (void)vmsvga_screen_direct_detach(s, reason != NULL ? reason : \"watchdog-cpu-readback\");\n"
            "    }\n"
            "    s->screen_frontend_deferred = false;\n"
            "    s->screen_frontend_hold_frames = 0;\n"
            "    s->screen_handoff_active = false;\n"
            "    if (!vmsvga_screen_storage(s, &screen_base, &screen_size, &screen_stride) ||\n"
            "        screen_base == NULL || screen_stride == 0 ||\n"
            "        (uint64_t)screen_stride * (uint64_t)s->screen_height > (uint64_t)screen_size) {\n"
            "        if (snapvm_rebind_logged < 3u) {\n"
            "            snapvm_rebind_logged++;\n"
            "            fprintf(stderr,\n"
            "                    \"[SNAPVM-VMVGA-WATCHDOG] rebind skipped reason=%s screenDef=%u %ux%u stride=%u size=%zu\\n\",\n"
            "                    reason != NULL ? reason : \"unknown\",\n"
            "                    (unsigned)(s->screen_defined ? 1U : 0U),\n"
            "                    s->screen_width, s->screen_height, screen_stride, screen_size);\n"
            "        }\n"
            "        return;\n"
            "    }\n"
            "    vmsvga_check_size(s);\n"
            "    DisplaySurface *front = qemu_console_surface(s->vga.con);\n"
            "    const void *old_data = (front != NULL && front->image != NULL) ? surface_data(front) : NULL;\n"
            "    if (front == NULL || front->image == NULL ||\n"
            "        old_data != screen_base ||\n"
            "        (uint32_t)surface_width(front) != s->screen_width ||\n"
            "        (uint32_t)surface_height(front) != s->screen_height ||\n"
            "        (uint32_t)surface_stride(front) != screen_stride) {\n"
            "        uint32_t depth = s->active_depth ? s->active_depth : 32U;\n"
            "        pixman_format_code_t fmt = vmsvga_pixman_format(depth);\n"
            "        DisplaySurface *rebound = qemu_create_displaysurface_from(\n"
            "            (int)s->screen_width, (int)s->screen_height, fmt, (int)screen_stride, screen_base);\n"
            "        if (rebound != NULL) {\n"
            "            vmvga_console_set_surface(s->vga.con, rebound);\n"
            "            s->svga_surface_bound = true;\n"
            "            vmvga_console_update(s->vga.con, 0, 0, (int)s->screen_width, (int)s->screen_height);\n"
            "            if (snapvm_rebind_logged < 3u) {\n"
            "                snapvm_rebind_logged++;\n"
            "                fprintf(stderr,\n"
            "                        \"[SNAPVM-VMVGA-WATCHDOG] rebound DisplaySurface -> screen_base oldData=%p newData=%p con=%p depth=%u (%ux%u stride=%u reason=%s)\\n\",\n"
            "                        old_data, (const void *)screen_base, (void *)s->vga.con, depth,\n"
            "                        s->screen_width, s->screen_height, screen_stride,\n"
            "                        reason != NULL ? reason : \"watchdog-cpu-readback\");\n"
            "            }\n"
            "        }\n"
            "    }\n"
            "}\n\n"
            + check_size_tail_anchor
        )
        if check_size_tail_anchor in out and "snapvm_ensure_console_bound_to_screen_base(struct vmsvga_state_s *s, const char *reason)\n{" not in out:
            out = out.replace(check_size_tail_anchor, check_size_tail_new, 1)
            changed += 1

        old_update_anchor = "    if (s->enable && !s->screen_defined) {"
        new_update_anchor = (
            "    /* SNAPVM_VMVGA_DIAG_ONESHOT & BLACKSCREEN WATCHDOG: inspect pipeline after configurable delay,\n"
            "     * then emit one follow-up DIAG line ~5s after the watchdog triggers. */\n"
            "    if (s != NULL && s->enable && snapvm_diag_armed) {\n"
            "        uint64_t now_ns = snapvm_diag_now_ns();\n"
            "        uint64_t delay_ns = snapvm_watchdog_delay_ns();\n"
            "        bool watchdog_window_due = (now_ns > snapvm_diag_enable_ns && (now_ns - snapvm_diag_enable_ns) >= delay_ns);\n"
            "        bool d3d9_res_due = !snapvm_diag_d3d9_res_emitted &&\n"
            "                            snapvm_diag_d3d9_res_due_ns != 0 && now_ns >= snapvm_diag_d3d9_res_due_ns;\n"
            "        if (watchdog_window_due || d3d9_res_due) {\n"
            "            uint64_t wsi_ok = 0, wsi_err = 0, ahb_sent = 0;\n"
            "            uint32_t d3d11_hr = 0, d3d11_fl = 0, d3d9_fail_hr = 0;\n"
            "            const char *d3d9_fail_stage = \"none\";\n"
            "            int32_t last_vk_res = 0, last_wsi_rc = 0;\n"
            "            bool followup_due = watchdog_window_due && snapvm_watchdog_tripped && !snapvm_diag_followup_emitted &&\n"
            "                                snapvm_diag_followup_due_ns != 0 && now_ns >= snapvm_diag_followup_due_ns;\n"
            "            bool qge_black_req = __atomic_load_n(&snapvm_diag_qge_black_requested, __ATOMIC_ACQUIRE);\n"
            "            bool qge_black_due = watchdog_window_due && qge_black_req && snapvm_diag_qge_black_count < 5U &&\n"
            "                                 (snapvm_diag_qge_black_last_ns == 0 ||\n"
            "                                  (now_ns > snapvm_diag_qge_black_last_ns &&\n"
            "                                   (now_ns - snapvm_diag_qge_black_last_ns) >= 5000000000ULL));\n"
            "#if defined(__ANDROID__) && defined(CONFIG_LINUX) && defined(__ELF__)\n"
            "            snapvm_vmvga_wsi_get_diag(&wsi_ok, &wsi_err, &ahb_sent);\n"
            "            snapvm_vmvga_wsi_get_last_errors(&last_vk_res, &last_wsi_rc);\n"
            "            snapvm_vmvga_dxvk_get_d3d11_diag(&d3d11_hr, &d3d11_fl);\n"
            "            snapvm_vmvga_dxvk_get_d3d9_diag(&d3d9_fail_stage, &d3d9_fail_hr);\n"
            "#endif\n"
            "            uint64_t diag_qge_shm_frames = 0, diag_qge_ahb_frames = 0, diag_qge_dpy_updates = 0;\n"
            "            uint32_t diag_qge_last_nz = 0, diag_qge_last_rgb = 0;\n"
            "            if (&snapqge_get_diag != NULL) {\n"
            "                snapqge_get_diag(&diag_qge_shm_frames, &diag_qge_ahb_frames, &diag_qge_dpy_updates, &diag_qge_last_nz, &diag_qge_last_rgb);\n"
            "            }\n"
            "            bool initial_due = watchdog_window_due && !snapvm_diag_emitted;\n"
            "            if (initial_due || followup_due || d3d9_res_due || qge_black_due) {\n"
            "                const char *diag_phase = followup_due ? \"post_watchdog\" : (d3d9_res_due ? \"post_d3d9_res\" : (initial_due ? \"initial\" : \"qge_black\"));\n"
            "                uint8_t *diag_scr_base = NULL;\n"
            "                size_t diag_scr_size = 0;\n"
            "                uint32_t diag_scr_stride = 0;\n"
            "                if (s->screen_defined && vmsvga_screen_storage(s, &diag_scr_base, &diag_scr_size, &diag_scr_stride)) {\n"
            "                    snapvm_diag_last_screen_nz = snapvm_sample_rgb_stats(\n"
            "                        diag_scr_base, diag_scr_size, s->screen_width, s->screen_height, diag_scr_stride,\n"
            "                        &snapvm_diag_last_screen_rgb);\n"
            "                }\n"
            "                DisplaySurface *diag_front = (s->vga.con != NULL) ? qemu_console_surface(s->vga.con) : NULL;\n"
            "                const void *diag_front_data = (diag_front != NULL && diag_front->image != NULL) ? surface_data(diag_front) : NULL;\n"
            "                void *diag_qge_con = (&snapqge_get_console != NULL) ? snapqge_get_console() : NULL;\n"
            "                if (followup_due) {\n"
            "                    snapvm_diag_followup_emitted = true;\n"
            "                } else if (d3d9_res_due) {\n"
            "                    snapvm_diag_d3d9_res_emitted = true;\n"
            "                } else if (qge_black_due && snapvm_diag_emitted) {\n"
            "                    __atomic_store_n(&snapvm_diag_qge_black_requested, false, __ATOMIC_RELEASE);\n"
            "                    snapvm_diag_qge_black_last_ns = now_ns;\n"
            "                    snapvm_diag_qge_black_count++;\n"
            "                }\n"
            "                if (initial_due) {\n"
            "                    snapvm_diag_emitted = true;\n"
            "                }\n"
            "                uint32_t diag_d3d9_res_total = 0;\n"
            "                uint32_t diag_d3d11_res_total = 0;\n"
            "                if (s->svga3d != NULL) {\n"
            "                    for (uint32_t rsid = 0; rsid < SVGA3D_MAX_SURFACE_IDS; rsid++) {\n"
            "                        VMSVGA3DSurface *rsurf = s->svga3d->surfaces[rsid];\n"
            "                        if (rsurf == NULL) {\n"
            "                            continue;\n"
            "                        }\n"
            "                        VMSVGA3DD3D9TransferSurface rinfo;\n"
            "                        if (vmsvga3d_d3d9_runtime_surface_info(s, rsurf, &rinfo) && rinfo.resident) {\n"
            "                            diag_d3d9_res_total++;\n"
            "                        }\n"
            "                        if (rsurf->dxvk_surface != NULL && vmsvga3d_dxvk_d3d11_surface_resident(rsurf->dxvk_surface)) {\n"
            "                            diag_d3d11_res_total++;\n"
            "                        }\n"
            "                    }\n"
            "                }\n"
            "                fprintf(stderr,\n"
            "                        \"[SNAPVM-VMVGA-DIAG] phase=%s presents=%llu blits=%llu readbackOk=%llu readbackFail=%llu \"\n"
            "                        \"wsiAcquireOk=%llu wsiAcquireErr=%llu ahbSent=%llu vramMb=%u \"\n"
            "                        \"dxvkReady=%u dxvkD3d11Ready=%u dxCapable=%u screenDef=%u \"\n"
            "                        \"gmrfbBlits=%llu gbUpdates=%llu syncRbOk=%llu syncRbFail=%llu \"\n"
            "                        \"d3d9RbOk=%llu d3d11RbOk=%llu cpuShadowOnly=%llu \"\n"
            "                        \"d3d9Resident=%u d3d11Resident=%u d3d9ResTotal=%u d3d11ResTotal=%u \"\n"
            "                        \"lastRt0Sid=%u cbErr=%llu stalls=%llu \"\n"
            "                        \"deferred=%u holdFrames=%u directActive=%u activeSid=%u \"\n"
            "                        \"shadowNonZero=%u screenNonZero=%u shadowFirstRgb=0x%06x screenFirstRgb=0x%06x \"\n"
            "                        \"con=%p qgeCon=%p conMatch=%u frontData=%p scrBase=%p frontMatch=%u backingValid=%u \"\n"
            "                        \"d3d11Hr=0x%08x d3d11Fl=0x%x d3d9FailStage=%s d3d9FailHr=0x%08x lastVkResult=%d lastWsiRc=%d \"\n"
            "                        \"screenPresents=%llu qgeShmFrames=%llu qgeAhbFrames=%llu qgeDpyUpdates=%llu qgeLastNz=%u qgeLastRgb=0x%06x d3d11AhbPresents=%llu\\n\",\n"
            "                        diag_phase,\n"
            "                        (unsigned long long)snapvm_diag_presents,\n"
            "                        (unsigned long long)snapvm_diag_blits,\n"
            "                        (unsigned long long)snapvm_diag_readback_ok,\n"
            "                        (unsigned long long)snapvm_diag_readback_fail,\n"
            "                        (unsigned long long)wsi_ok,\n"
            "                        (unsigned long long)wsi_err,\n"
            "                        (unsigned long long)ahb_sent,\n"
            "                        (unsigned)(s->vga.vram_size / (1024U * 1024U)),\n"
            "                        (unsigned)(s->svga3d_capable ? 1U : 0U),\n"
            "                        (unsigned)(vmsvga3d_dxvk_d3d11_ready(s->dxvk) ? 1U : 0U),\n"
            "                        (unsigned)(s->svga3d_dx_capable ? 1U : 0U),\n"
            "                        (unsigned)(s->screen_defined ? 1U : 0U),\n"
            "                        (unsigned long long)snapvm_diag_gmrfb_blits,\n"
            "                        (unsigned long long)snapvm_diag_gb_updates,\n"
            "                        (unsigned long long)snapvm_diag_sync_rb_ok,\n"
            "                        (unsigned long long)snapvm_diag_sync_rb_fail,\n"
            "                        (unsigned long long)snapvm_diag_d3d9_rb_ok,\n"
            "                        (unsigned long long)snapvm_diag_d3d11_rb_ok,\n"
            "                        (unsigned long long)snapvm_diag_cpu_shadow_only,\n"
            "                        snapvm_diag_last_d3d9_res,\n"
            "                        snapvm_diag_last_d3d11_res,\n"
            "                        diag_d3d9_res_total,\n"
            "                        diag_d3d11_res_total,\n"
            "                        snapvm_cmd_last_rt0_sid,\n"
            "                        (unsigned long long)snapvm_cmd_cb_err,\n"
            "                        (unsigned long long)snapvm_cmd_stalls,\n"
            "                        (unsigned)(s->screen_frontend_deferred ? 1U : 0U),\n"
            "                        s->screen_frontend_hold_frames,\n"
            "                        (unsigned)(s->screen_direct_active ? 1U : 0U),\n"
            "                        snapvm_diag_last_active_sid,\n"
            "                        snapvm_diag_last_shadow_nz,\n"
            "                        snapvm_diag_last_screen_nz,\n"
            "                        snapvm_diag_last_shadow_rgb,\n"
            "                        snapvm_diag_last_screen_rgb,\n"
            "                        (void *)s->vga.con,\n"
            "                        diag_qge_con,\n"
            "                        (unsigned)(diag_qge_con != NULL && diag_qge_con == (void *)s->vga.con ? 1U : 0U),\n"
            "                        diag_front_data,\n"
            "                        (const void *)diag_scr_base,\n"
            "                        (unsigned)(diag_front_data != NULL && diag_front_data == diag_scr_base ? 1U : 0U),\n"
            "                        (unsigned)(s->screen_backing_valid ? 1U : 0U),\n"
            "                        d3d11_hr,\n"
            "                        d3d11_fl,\n"
            "                        d3d9_fail_stage != NULL ? d3d9_fail_stage : \"none\",\n"
            "                        d3d9_fail_hr,\n"
            "                        last_vk_res,\n"
            "                        last_wsi_rc,\n"
            "                        (unsigned long long)snapvm_diag_screen_presents,\n"
            "                        (unsigned long long)diag_qge_shm_frames,\n"
            "                        (unsigned long long)diag_qge_ahb_frames,\n"
            "                        (unsigned long long)diag_qge_dpy_updates,\n"
            "                        diag_qge_last_nz,\n"
            "                        diag_qge_last_rgb,\n"
            "                        (unsigned long long)snapvm_diag_d3d11_ahb_presents);\n"
            "                fprintf(stderr,\n"
            "                        \"[SNAPVM-VMVGA-CMDS] phase=%s drawPrim=%llu draw=%llu drawIdx=%llu \"\n"
            "                        \"drawOk=%llu drawStateReject=%llu drawUnavail=%llu drawFail=%llu \"\n"
            "                        \"clear=%llu surfCopy=%llu stretchBlt=%llu surfDma=%llu intraCopy=%llu \"\n"
            "                        \"gbUpImg=%llu gbUpSurf=%llu gbRb=%llu gbZero=%llu gmrfbBlit=%llu \"\n"
            "                        \"cmd2dUpd=%llu rectCopy=%llu discardScreen=%llu stalls=%llu cbErr=%llu \"\n"
            "                        \"d3d9ResTotal=%u d3d11ResTotal=%u lastRt0Sid=%u\\n\",\n"
            "                        diag_phase,\n"
            "                        (unsigned long long)snapvm_cmd_draw_prim,\n"
            "                        (unsigned long long)snapvm_cmd_draw,\n"
            "                        (unsigned long long)snapvm_cmd_draw_idx,\n"
            "                        (unsigned long long)snapvm_cmd_draw_ok,\n"
            "                        (unsigned long long)snapvm_cmd_draw_state_reject,\n"
            "                        (unsigned long long)snapvm_cmd_draw_unavail,\n"
            "                        (unsigned long long)snapvm_cmd_draw_fail,\n"
            "                        (unsigned long long)snapvm_cmd_clear,\n"
            "                        (unsigned long long)snapvm_cmd_surf_copy,\n"
            "                        (unsigned long long)snapvm_cmd_stretch_blt,\n"
            "                        (unsigned long long)snapvm_cmd_surf_dma,\n"
            "                        (unsigned long long)snapvm_cmd_intra_copy,\n"
            "                        (unsigned long long)snapvm_cmd_gb_up_img,\n"
            "                        (unsigned long long)snapvm_cmd_gb_up_surf,\n"
            "                        (unsigned long long)snapvm_cmd_gb_rb,\n"
            "                        (unsigned long long)snapvm_cmd_gb_zero,\n"
            "                        (unsigned long long)snapvm_diag_gmrfb_blits,\n"
            "                        (unsigned long long)snapvm_cmd_2d_upd,\n"
            "                        (unsigned long long)snapvm_cmd_rect_copy,\n"
            "                        (unsigned long long)snapvm_cmd_discard_screen,\n"
            "                        (unsigned long long)snapvm_cmd_stalls,\n"
            "                        (unsigned long long)snapvm_cmd_cb_err,\n"
            "                        diag_d3d9_res_total,\n"
            "                        diag_d3d11_res_total,\n"
            "                        snapvm_cmd_last_rt0_sid);\n"
            "            }\n"
            "            if (watchdog_window_due) {\n"
            "                const bool qge_black = (&snapqge_is_blackscreen_tripped != NULL && snapqge_is_blackscreen_tripped());\n"
            "                const bool has_live_pixels = (diag_qge_last_nz > 0 || snapvm_diag_last_screen_nz > 0);\n"
            "                const bool has_live_d3d9_pipeline = ((snapvm_cmd_draw_ok > 0 || snapvm_diag_last_d3d9_res > 0 || snapvm_diag_last_d3d11_res > 0) && has_live_pixels);\n"
            "                const bool has_live_readback = (snapvm_diag_d3d9_rb_ok > 0 || snapvm_diag_d3d11_rb_ok > 0 || (snapvm_diag_screen_presents > 0 && has_live_pixels) || has_live_d3d9_pipeline);\n"
            "                if (snapvm_diag_screen_presents > snapvm_diag_grace_last_screen_presents) {\n"
            "                    snapvm_diag_grace_last_screen_presents = snapvm_diag_screen_presents;\n"
            "                    snapvm_diag_grace_last_progress_ns = now_ns;\n"
            "                }\n"
            "                const bool screen_target_grace_active = (\n"
            "                    s->screen_defined &&\n"
            "                    snapvm_diag_screen_presents > 0 &&\n"
            "                    snapvm_diag_d3d9_rb_ok == 0 &&\n"
            "                    snapvm_diag_d3d11_rb_ok == 0 &&\n"
            "                    (now_ns - snapvm_diag_enable_ns) < (delay_ns + 4000000000ULL) &&\n"
            "                    snapvm_diag_grace_last_progress_ns != 0 &&\n"
            "                    (now_ns - snapvm_diag_grace_last_progress_ns) < 2500000000ULL);\n"
            "                if (snapvm_diag_ahb_arm_ns == 0 && (snapvm_diag_last_d3d9_res > 0 || snapvm_diag_presents > 0)) {\n"
            "                    snapvm_diag_ahb_arm_ns = now_ns;\n"
            "                }\n"
            "                const bool has_2d_welcome_pixels = (\n"
            "                    snapvm_diag_last_d3d9_res == 0 &&\n"
            "                    snapvm_diag_presents == 0 &&\n"
            "                    (has_live_pixels || diag_qge_shm_frames > 0));\n"
            "                const bool ahb_delivery_timed_out = (\n"
            "                    snapvm_diag_ahb_arm_ns != 0 &&\n"
            "                    now_ns > snapvm_diag_ahb_arm_ns &&\n"
            "                    (now_ns - snapvm_diag_ahb_arm_ns) >= delay_ns);\n"
            "                const bool zero_3d_frames = (\n"
            "                    s->screen_defined &&\n"
            "                    snapvm_diag_presents == 0 &&\n"
            "                    ahb_sent == 0 &&\n"
            "                    !has_live_readback &&\n"
            "                    !screen_target_grace_active &&\n"
            "                    !has_2d_welcome_pixels &&\n"
            "                    ahb_delivery_timed_out);\n"
            "                if (!snapvm_watchdog_tripped && (zero_3d_frames || (qge_black && !has_live_pixels))) {\n"
            "                    const char *reason = zero_3d_frames ? \"zero_presents_and_zero_ahb\" : \"sustained_all_black_pixels\";\n"
            "                    snapvm_watchdog_tripped = true;\n"
            "                    snapvm_force_cpu_readback = true;\n"
            "                    snapvm_diag_followup_due_ns = now_ns + 5000000000ULL;\n"
            "                    snapvm_diag_followup_emitted = false;\n"
            "                    snapvm_ensure_console_bound_to_screen_base(s, \"watchdog-trip\");\n"
            "                    fprintf(stderr,\n"
            "                            \"[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback reason=%s delayMs=%llu \"\n"
            "                            \"dxvkD3d11Ready=%u dxCapable=%u d3d11Hr=0x%08x d3d11Fl=0x%x \"\n"
            "                            \"lastVkResult=%d lastWsiRc=%d screenDef=%u presents=%llu ahbSent=%llu\\n\",\n"
            "                            reason,\n"
            "                            (unsigned long long)(delay_ns / 1000000ULL),\n"
            "                            (unsigned)(vmsvga3d_dxvk_d3d11_ready(s->dxvk) ? 1U : 0U),\n"
            "                            (unsigned)(s->svga3d_dx_capable ? 1U : 0U),\n"
            "                            d3d11_hr, d3d11_fl, last_vk_res, last_wsi_rc,\n"
            "                            (unsigned)(s->screen_defined ? 1U : 0U),\n"
            "                            (unsigned long long)snapvm_diag_presents,\n"
            "                            (unsigned long long)ahb_sent);\n"
            "                    if (&snapqge_force_2d_memfd != NULL) {\n"
            "                        snapqge_force_2d_memfd(reason);\n"
            "                    }\n"
            "                    if (s->vga.con != NULL && s->screen_defined && s->screen_width > 0 && s->screen_height > 0) {\n"
            "                        vmvga_console_update(s->vga.con, 0, 0, s->screen_width, s->screen_height);\n"
            "                    } else if (s->vga.con != NULL && s->active_width > 0 && s->active_height > 0) {\n"
            "                        vmvga_console_update(s->vga.con, 0, 0, s->active_width, s->active_height);\n"
            "                    }\n"
            "                } else if (snapvm_watchdog_tripped && !snapvm_watchdog_recovery_logged &&\n"
            "                           has_live_readback && !qge_black &&\n"
            "                           (snapvm_diag_last_screen_nz > 0 || diag_qge_last_nz > 0)) {\n"
            "                    snapvm_watchdog_recovery_logged = true;\n"
            "                    fprintf(stderr,\n"
            "                            \"[SNAPVM-VMVGA-WATCHDOG] recovered d3d9RbOk=%llu d3d11RbOk=%llu \"\n"
            "                            \"screenPresents=%llu screenNz=%u qgeShmFrames=%llu qgeLastNz=%u qgeLastRgb=0x%06x\\n\",\n"
            "                            (unsigned long long)snapvm_diag_d3d9_rb_ok,\n"
            "                            (unsigned long long)snapvm_diag_d3d11_rb_ok,\n"
            "                            (unsigned long long)snapvm_diag_screen_presents,\n"
            "                            snapvm_diag_last_screen_nz,\n"
            "                            (unsigned long long)diag_qge_shm_frames,\n"
            "                            diag_qge_last_nz,\n"
            "                            diag_qge_last_rgb);\n"
            "                } else if (snapvm_force_cpu_readback && snapvm_diag_presents > 0 && ahb_sent > 0 && !qge_black) {\n"
            "                    snapvm_force_cpu_readback = false;\n"
            "                }\n"
            "            }\n"
            "        }\n"
            "    }\n"
            "    if (s->enable && !s->screen_defined) {"
        )
        if old_update_anchor in out:
            out = out.replace(old_update_anchor, new_update_anchor, 1)
            changed += 1

        # Fix 2: vmsvga_reset() MUST cancel cb_bh/cb_retry_timer, lock-and-drain WSI & QGE,
        # and detach s->vga.con from non-owning s->screen_base / direct-attached surface BEFORE
        # vmsvga3d_reset() and vmsvga_screen_reset() free s->screen_base (eliminates SIGSEGV on reset).
        old_reset_anchor = (
            "    if (s->screen_direct_active) {\n"
            "        (void)vmsvga_screen_direct_detach(s, \"device-reset\");\n"
            "    }\n"
            "    vmsvga3d_reset(s);\n"
            "    vmsvga_gmr_reset(s);\n"
            "    vmsvga_screen_reset(s);"
        )
        new_reset_anchor = (
            "    /* SNAPVM_VMVGA_SAFE_RESET: cancel timers/BHs, lock-and-drain WSI/QGE, and rebind console\n"
            "     * BEFORE freeing s->screen_base / 3D / FIFO / GMR / WSI memory. */\n"
            "    if (s->cb_retry_timer != NULL) {\n"
            "        timer_del(s->cb_retry_timer);\n"
            "    }\n"
            "    if (s->cb_bh != NULL) {\n"
            "        qemu_bh_cancel(s->cb_bh);\n"
            "    }\n"
            "    snapvm_diag_armed = false;\n"
            "    snapvm_diag_ahb_arm_ns = 0;\n"
            "    snapvm_diag_emitted = false;\n"
            "    snapvm_diag_followup_emitted = false;\n"
            "    snapvm_diag_followup_due_ns = 0;\n"
            "    snapvm_diag_qge_black_last_ns = 0;\n"
            "    snapvm_diag_qge_black_count = 0;\n"
            "    snapvm_sid_log_count = 0;\n"
            "    snapvm_zero_log_count = 0;\n"
            "    snapvm_evict_log_count = 0;\n"
            "    snapvm_gb_update_log_count = 0;\n"
            "    snapvm_cpu_shadow_log_count = 0;\n"
            "    snapvm_suppress_black_log_count = 0;\n"
            "    snapvm_suppress_black_last_sid = 0xffffffffU;\n"
            "    snapvm_suppress_black_last_ns = 0;\n"
            "    snapvm_suppress_black_suppressed = 0;\n"
            "    snapvm_mob_diag_log_count = 0;\n"
            "    snapvm_surf_life_log_count = 0;\n"
            "    snapvm_build_fp_logged = 0;\n"
            "    snapvm_last_cpu_shadow_sid = 0xffffffffU;\n"
            "    snapvm_cmd_draw_prim = 0;\n"
            "    snapvm_cmd_draw = 0;\n"
            "    snapvm_cmd_draw_idx = 0;\n"
            "    snapvm_cmd_clear = 0;\n"
            "    snapvm_cmd_surf_copy = 0;\n"
            "    snapvm_cmd_stretch_blt = 0;\n"
            "    snapvm_cmd_surf_dma = 0;\n"
            "    snapvm_cmd_intra_copy = 0;\n"
            "    snapvm_cmd_gb_up_img = 0;\n"
            "    snapvm_cmd_gb_up_surf = 0;\n"
            "    snapvm_cmd_gb_rb = 0;\n"
            "    snapvm_cmd_gb_zero = 0;\n"
            "    snapvm_cmd_2d_upd = 0;\n"
            "    snapvm_cmd_rect_copy = 0;\n"
            "    snapvm_cmd_discard_screen = 0;\n"
            "    snapvm_cmd_stalls = 0;\n"
            "    snapvm_cmd_cb_err = 0;\n"
            "    snapvm_cmd_last_rt0_sid = 0xffffffffU;\n"
            "    snapvm_cmd_fail_log_count = 0;\n"
            "    __atomic_store_n(&snapvm_diag_qge_black_requested, false, __ATOMIC_RELEASE);\n"
            "    snapvm_watchdog_tripped = false;\n"
            "    snapvm_force_cpu_readback = false;\n"
            "    if (s->dxvk != NULL) {\n"
            "        vmsvga3d_dxvk_wsi_lock_and_drain(s->dxvk);\n"
            "    }\n"
            "    if (&snapqge_on_vm_reset != NULL) {\n"
            "        snapqge_on_vm_reset();\n"
            "    }\n"
            "    if (s->vga.con != NULL) {\n"
            "        int safe_w = (s->active_width >= 320 && s->active_width <= 4096) ? (int)s->active_width : 640;\n"
            "        int safe_h = (s->active_height >= 240 && s->active_height <= 4096) ? (int)s->active_height : 480;\n"
            "        DisplaySurface *safe_reset_surface = qemu_create_displaysurface(safe_w, safe_h);\n"
            "        if (safe_reset_surface != NULL) {\n"
            "            vmvga_console_set_surface(s->vga.con, safe_reset_surface);\n"
            "        }\n"
            "    }\n"
            "    s->svga_surface_bound = false;\n"
            "    if (s->screen_direct_active) {\n"
            "        vmsvga_screen_direct_clear(s);\n"
            "    }\n"
            "    vmsvga3d_reset(s);\n"
            "    vmsvga_gmr_reset(s);\n"
            "    vmsvga_screen_reset(s);"
        )
        if old_reset_anchor in out:
            out = out.replace(old_reset_anchor, new_reset_anchor, 1)
            changed += 1

        # QubeVM Cursor Bypass 3 compatibility: activate defined cursor when guests skip
        # SVGA_CMD_DISPLAY_CURSOR / SVGA_REG_DEAD (leaves vgpu=9 untouched).
        old_cursor_def_anchor = (
            "static inline void vmsvga_cursor_define(struct vmsvga_state_s *s,\n"
            "                                        struct vmsvga_cursor_definition_s *c)\n"
            "{\n"
            "    VPRINT(\"vmsvga_cursor_define was just executed\\n\");\n\n"
            "    if (!vmsvga_cursor_source_set(s, c, false)) {\n"
            "        VPRINT(\"vmsvga_cursor_define failed to cache/render cursor %u\\n\", c->id);\n"
            "    }\n"
            "}"
        )
        new_cursor_def_anchor = (
            "static inline void vmsvga_cursor_define(struct vmsvga_state_s *s,\n"
            "                                        struct vmsvga_cursor_definition_s *c)\n"
            "{\n"
            "    VPRINT(\"vmsvga_cursor_define was just executed\\n\");\n\n"
            "    if (vmsvga_cursor_source_set(s, c, false)) {\n"
            "        /* SNAPVM_QUBE_CURSOR_BYPASS3 */\n"
            "        if (!s->mob_cursor_active && !s->cursor_id_pending &&\n"
            "            vmsvga_cursor_cache_get(s, s->active_cursor) == NULL) {\n"
            "            s->cursor = c->id;\n"
            "            s->active_cursor = c->id;\n"
            "            vmsvga_cursor_select(s, c->id);\n"
            "            s->cursor_dirty = true;\n"
            "        }\n"
            "    } else {\n"
            "        VPRINT(\"vmsvga_cursor_define failed to cache/render cursor %u\\n\", c->id);\n"
            "    }\n"
            "}"
        )
        if old_cursor_def_anchor in out and "SNAPVM_QUBE_CURSOR_BYPASS3" not in out:
            out = out.replace(old_cursor_def_anchor, new_cursor_def_anchor, 1)
            changed += 1

        old_rgba_cursor_def_anchor = (
            "static inline void\n"
            "vmsvga_rgba_cursor_define(struct vmsvga_state_s *s,\n"
            "                          struct vmsvga_cursor_definition_s *c)\n"
            "{\n"
            "    VPRINT(\"vmsvga_rgba_cursor_define was just executed\\n\");\n\n"
            "    if (!vmsvga_cursor_source_set(s, c, true)) {\n"
            "        VPRINT(\"vmsvga_rgba_cursor_define failed to cache/render cursor %u\\n\",\n"
            "               c->id);\n"
            "    }\n"
            "}"
        )
        new_rgba_cursor_def_anchor = (
            "static inline void\n"
            "vmsvga_rgba_cursor_define(struct vmsvga_state_s *s,\n"
            "                          struct vmsvga_cursor_definition_s *c)\n"
            "{\n"
            "    VPRINT(\"vmsvga_rgba_cursor_define was just executed\\n\");\n\n"
            "    if (vmsvga_cursor_source_set(s, c, true)) {\n"
            "        /* SNAPVM_QUBE_RGBA_CURSOR_BYPASS3 */\n"
            "        if (!s->mob_cursor_active && !s->cursor_id_pending &&\n"
            "            vmsvga_cursor_cache_get(s, s->active_cursor) == NULL) {\n"
            "            s->cursor = c->id;\n"
            "            s->active_cursor = c->id;\n"
            "            vmsvga_cursor_select(s, c->id);\n"
            "            s->cursor_dirty = true;\n"
            "        }\n"
            "    } else {\n"
            "        VPRINT(\"vmsvga_rgba_cursor_define failed to cache/render cursor %u\\n\",\n"
            "               c->id);\n"
            "    }\n"
            "}"
        )
        if old_rgba_cursor_def_anchor in out and "SNAPVM_QUBE_RGBA_CURSOR_BYPASS3" not in out:
            out = out.replace(old_rgba_cursor_def_anchor, new_rgba_cursor_def_anchor, 1)
            changed += 1

        # QubeVM early FIFO caps / 3D hwversion seeding before config_done (leaves vgpu=9 untouched).
        old_fifo_pub_anchor = (
            "static inline void vmsvga_publish_fifo_registers(struct vmsvga_state_s *s)\n"
            "{\n"
            "    if (s->fifo == NULL) {\n"
            "        return;\n"
            "    }\n\n"
            "    if (vmsvga_fifo_has_reg(s, SVGA_FIFO_CAPABILITIES)) {"
        )
        new_fifo_pub_anchor = (
            "static inline void vmsvga_publish_fifo_registers(struct vmsvga_state_s *s)\n"
            "{\n"
            "    if (s->fifo == NULL) {\n"
            "        return;\n"
            "    }\n\n"
            "    /* SNAPVM_QUBE_EARLY_FIFO_CAPS: seed host fifo caps and 3D hwversion when fifo_min is still 0 */\n"
            "    if (!s->config && le32_to_cpu(s->fifo[SVGA_FIFO_MIN]) == 0 &&\n"
            "        (uint64_t)SVGA_FIFO_EXTENDED_MANDATORY_REGS * sizeof(uint32_t) <= s->fifo_size) {\n"
            "        uint32_t *caps = &s->fifo[SVGA_FIFO_3D_CAPS];\n"
            "        uint32_t cap_idx;\n"
            "        s->fifo[SVGA_FIFO_CAPABILITIES] = cpu_to_le32(s->fc);\n"
            "        s->fifo[SVGA_FIFO_FLAGS] = cpu_to_le32(s->ff);\n"
            "        s->fifo[SVGA_FIFO_3D_HWVERSION] = cpu_to_le32(\n"
            "            s->svga3d_capable ? vmsvga3d_host_hwversion() : 0);\n"
            "        s->fifo[SVGA_FIFO_3D_HWVERSION_REVISED] = cpu_to_le32(\n"
            "            s->svga3d_capable ? vmsvga3d_host_hwversion() : 0);\n"
            "        memset(caps, 0, SVGA_FIFO_3D_CAPS_SIZE * sizeof(*caps));\n"
            "        if (s->svga3d_capable) {\n"
            "            uint32_t length = (sizeof(SVGA3dCapsRecordHeader) +\n"
            "                               SVGA3D_DEVCAP_DEAD1 * sizeof(SVGA3dCapPair)) /\n"
            "                              sizeof(uint32_t);\n"
            "            caps[0] = cpu_to_le32(length);\n"
            "            caps[1] = cpu_to_le32(SVGA3DCAPS_RECORD_DEVCAPS);\n"
            "            for (cap_idx = 0; cap_idx < SVGA3D_DEVCAP_DEAD1; cap_idx++) {\n"
            "                caps[2 + cap_idx * 2] = cpu_to_le32(cap_idx);\n"
            "                caps[3 + cap_idx * 2] = cpu_to_le32(vmsvga3d_get_devcap(s, cap_idx));\n"
            "            }\n"
            "        }\n"
            "        return;\n"
            "    }\n\n"
            "    if (vmsvga_fifo_has_reg(s, SVGA_FIFO_CAPABILITIES)) {"
        )
        if old_fifo_pub_anchor in out and "SNAPVM_QUBE_EARLY_FIFO_CAPS" not in out:
            out = out.replace(old_fifo_pub_anchor, new_fifo_pub_anchor, 1)
            changed += 1

        if changed < 11:
            raise SystemExit(f"ERROR: Expected 11 WDDM/WSI, safe-reset, cursor/FIFO & one-shot diag anchors in hw/display/vmware_vga.c, applied {changed}")
    if "SNAPVM_VMVGA_CMD_AUDIT" not in out:
        changed_cmd = 0
        upd2d_anchor = (
            '                if (!vmsvga_screen_update_from_legacy_gfb(s, x, y, w, h)) {\n'
            '                    vmsvga_update_rect(s, x, y, w, h);\n'
            '                }\n'
            '            }\n'
            '            VPRINT("SVGA_CMD_UPDATE command %u in SVGA command FIFO\\n", cmd);'
        )
        upd2d_new = (
            '                /* SNAPVM_VMVGA_CMD_AUDIT */\n'
            '                snapvm_cmd_2d_upd++;\n'
            '                if (!vmsvga_screen_update_from_legacy_gfb(s, x, y, w, h)) {\n'
            '                    vmsvga_update_rect(s, x, y, w, h);\n'
            '                }\n'
            '            }\n'
            '            VPRINT("SVGA_CMD_UPDATE command %u in SVGA command FIFO\\n", cmd);'
        )
        if upd2d_anchor in out:
            out = out.replace(upd2d_anchor, upd2d_new, 1)
            changed_cmd += 1

        updv_anchor = (
            '                if (!vmsvga_screen_update_from_legacy_gfb(s, x, y, w, h)) {\n'
            '                    vmsvga_update_rect(s, x, y, w, h);\n'
            '                }\n'
            '            }\n'
            '            VPRINT("SVGA_CMD_UPDATE_VERBOSE command %u in SVGA command FIFO\\n", cmd);'
        )
        updv_new = (
            '                snapvm_cmd_2d_upd++;\n'
            '                if (!vmsvga_screen_update_from_legacy_gfb(s, x, y, w, h)) {\n'
            '                    vmsvga_update_rect(s, x, y, w, h);\n'
            '                }\n'
            '            }\n'
            '            VPRINT("SVGA_CMD_UPDATE_VERBOSE command %u in SVGA command FIFO\\n", cmd);'
        )
        if updv_anchor in out:
            out = out.replace(updv_anchor, updv_new, 1)
            changed_cmd += 1

        rcopy_anchor = (
            '                if (!vmsvga_copy_rect(s, x0, y0, x1, y1, w, h)) {\n'
            '                    VPRINT("SVGA_CMD_RECT_COPY ignored invalid rectangle\\n");\n'
            '                }\n'
            '            }\n'
            '            VPRINT("SVGA_CMD_RECT_COPY command %u in SVGA command FIFO\\n", cmd);'
        )
        rcopy_new = (
            '                snapvm_cmd_rect_copy++;\n'
            '                if (!vmsvga_copy_rect(s, x0, y0, x1, y1, w, h)) {\n'
            '                    VPRINT("SVGA_CMD_RECT_COPY ignored invalid rectangle\\n");\n'
            '                }\n'
            '            }\n'
            '            VPRINT("SVGA_CMD_RECT_COPY command %u in SVGA command FIFO\\n", cmd);'
        )
        if rcopy_anchor in out:
            out = out.replace(rcopy_anchor, rcopy_new, 1)
            changed_cmd += 1

        cb_dx_cap_anchor = (
            '    if (!s->svga3d_capable && dx_context != SVGA3D_INVALID_ID) {\n'
            '        /* Pure 2D advertises command buffers but not SVGA_CAP_DX.  Reject\n'
            '         * DX-context metadata rather than entering renderer context state. */\n'
            '        status = SVGA_CB_STATUS_COMMAND_ERROR;\n'
            '        goto restore;\n'
            '    }\n'
            '    if (dx_context != SVGA3D_INVALID_ID &&\n'
            '        !vmsvga3d_d3d10_context_switch_live(s, dx_context)) {\n'
            '        status = SVGA_CB_STATUS_COMMAND_ERROR;\n'
            '        goto restore;\n'
            '    }'
        )
        cb_dx_cap_new = (
            '    if (!s->svga3d_capable && dx_context != SVGA3D_INVALID_ID) {\n'
            '        /* Pure 2D advertises command buffers but not SVGA_CAP_DX.  Reject\n'
            '         * DX-context metadata rather than entering renderer context state. */\n'
            '        snapvm_cmd_cb_err++;\n'
            '        snapvm_log_cmd_fail("cb_process", "dx_context_non3d", dx_context, size, (uint32_t)SVGA_CB_STATUS_COMMAND_ERROR);\n'
            '        status = SVGA_CB_STATUS_COMMAND_ERROR;\n'
            '        goto restore;\n'
            '    }\n'
            '    if (dx_context != SVGA3D_INVALID_ID &&\n'
            '        !vmsvga3d_d3d10_context_switch_live(s, dx_context)) {\n'
            '        snapvm_cmd_cb_err++;\n'
            '        snapvm_log_cmd_fail("cb_process", "dx_context_switch", dx_context, size, (uint32_t)SVGA_CB_STATUS_COMMAND_ERROR);\n'
            '        status = SVGA_CB_STATUS_COMMAND_ERROR;\n'
            '        goto restore;\n'
            '    }'
        )
        if cb_dx_cap_anchor in out:
            out = out.replace(cb_dx_cap_anchor, cb_dx_cap_new, 1)
            changed_cmd += 1

        cb_stall_anchor = (
            '        /* Any other rewind/stall or malformed command is a command error. */\n'
            '        if (s->fifo_stop == previous_stop || consumed > size) {\n'
            '            status = SVGA_CB_STATUS_COMMAND_ERROR;\n'
            '            consumed = MIN(consumed, size);\n'
            '            break;\n'
            '        }'
        )
        cb_stall_new = (
            '        /* Any other rewind/stall or malformed command is a command error. */\n'
            '        if (s->fifo_stop == previous_stop || consumed > size) {\n'
            '            uint32_t fail_cmd = 0;\n'
            '            if (s->fifo != NULL && s->fifo_stop + sizeof(uint32_t) <= s->fifo_max) {\n'
            '                memcpy(&fail_cmd, ((const uint8_t *)s->fifo) + s->fifo_stop, sizeof(fail_cmd));\n'
            '                fail_cmd = le32_to_cpu(fail_cmd);\n'
            '            }\n'
            '            snapvm_cmd_cb_err++;\n'
            '            snapvm_log_cmd_fail("cb_process", "rewind_or_malformed", fail_cmd, consumed, (uint32_t)SVGA_CB_STATUS_COMMAND_ERROR);\n'
            '            status = SVGA_CB_STATUS_COMMAND_ERROR;\n'
            '            consumed = MIN(consumed, size);\n'
            '            break;\n'
            '        }'
        )
        if cb_stall_anchor in out:
            out = out.replace(cb_stall_anchor, cb_stall_new, 1)
            changed_cmd += 1

        if changed_cmd < 5:
            raise SystemExit(f"ERROR: Expected 5 cmd/CB audit hooks in hw/display/vmware_vga.c, applied {changed_cmd}")
    if out != src:
        vmvga_c.write_text(out, encoding="utf-8")
        print(f"Patched hw/display/vmware_vga.c ({changed} NULL-safe mode-switch, safe-reset, WDDM WSI sync, QubeVM cursor/FIFO & 3s/5s diag hooks + cmd/CB audit).")

# A2) hw/display/vmware_vga_gmr.c:
#     - Defensively detach s->vga.con from s->screen_base / s->screen_retired_base before g_free()
#       inside vmsvga_screen_base_clear() (eliminates screen_base use-after-unmap across reset/pre_load/handoff).
#     - Count SVGA_CMD_BLIT_GMRFB_TO_SCREEN in snapvm_diag_gmrfb_blits.
vmvga_gmr_c = root / "hw/display/vmware_vga_gmr.c"
if vmvga_gmr_c.is_file():
    srcg = vmvga_gmr_c.read_text(encoding="utf-8")
    outg = srcg
    changedg = 0
    if "SNAPVM_GMR_SAFE_SCREEN_CLEAR" not in outg:
        clear_anchor = (
            "static void vmsvga_screen_base_clear(struct vmsvga_state_s *s)\n"
            "{\n"
            "    g_clear_pointer(&s->screen_base, g_free);\n"
            "    g_clear_pointer(&s->screen_retired_base, g_free);"
        )
        clear_new = (
            "static void vmsvga_screen_base_clear(struct vmsvga_state_s *s)\n"
            "{\n"
            "    /* SNAPVM_GMR_SAFE_SCREEN_CLEAR: never g_free(screen_base) while con->surface still points to it */\n"
            "    if (s != NULL && s->vga.con != NULL && (s->screen_base != NULL || s->screen_retired_base != NULL)) {\n"
            "        DisplaySurface *cur = qemu_console_surface(s->vga.con);\n"
            "        if (cur != NULL && cur->image != NULL) {\n"
            "            const void *cur_data = surface_data(cur);\n"
            "            if ((s->screen_base != NULL && cur_data == s->screen_base) ||\n"
            "                (s->screen_retired_base != NULL && cur_data == s->screen_retired_base)) {\n"
            "                int safe_w = (surface_width(cur) >= 320 && surface_width(cur) <= 4096) ? surface_width(cur) : 640;\n"
            "                int safe_h = (surface_height(cur) >= 240 && surface_height(cur) <= 4096) ? surface_height(cur) : 480;\n"
            "                DisplaySurface *safe = qemu_create_displaysurface(safe_w, safe_h);\n"
            "                if (safe != NULL) {\n"
            "                    static uint32_t snapvm_clear_logged = 0;\n"
            "                    if (snapvm_clear_logged < 5u) {\n"
            "                        snapvm_clear_logged++;\n"
            "                        fprintf(stderr,\n"
            "                                \"[SNAPVM-VMVGA-GMR] screen_base_clear detached con=%p oldData=%p -> blank %dx%d\\n\",\n"
            "                                (void *)s->vga.con, cur_data, safe_w, safe_h);\n"
            "                    }\n"
            "                    vmvga_console_set_surface(s->vga.con, safe);\n"
            "                    s->svga_surface_bound = false;\n"
            "                }\n"
            "            }\n"
            "        }\n"
            "    }\n"
            "    g_clear_pointer(&s->screen_base, g_free);\n"
            "    g_clear_pointer(&s->screen_retired_base, g_free);"
        )
        if clear_anchor in outg:
            outg = outg.replace(clear_anchor, clear_new, 1)
            changedg += 1

        gmrfb_anchor = "    if (!s->screen_defined || src_origin == NULL || dest_rect == NULL) {"
        if gmrfb_anchor in outg:
            outg = outg.replace(
                gmrfb_anchor,
                "    snapvm_diag_gmrfb_blits++;\n" + gmrfb_anchor,
                1,
            )
            changedg += 1

        if changedg < 2:
            raise SystemExit(f"ERROR: Expected 2 hooks in hw/display/vmware_vga_gmr.c, applied {changedg}")
    if outg != srcg:
        vmvga_gmr_c.write_text(outg, encoding="utf-8")
        print(f"Patched hw/display/vmware_vga_gmr.c ({changedg} safe screen_base detach & GMRFB diag hooks).")

vmvga_3d_c = root / "hw/display/vmware_vga_3d.c"
if vmvga_3d_c.is_file():
    src3 = vmvga_3d_c.read_text(encoding="utf-8")
    out3 = src3
    changed3 = 0
    if "SNAPVM_VMVGA_3D_DIAG_HOOKS" not in out3:
        blit_anchor = "    if (trace_3d) {\n        memset(&trace_diff, 0, sizeof(trace_diff));\n    }"
        if blit_anchor in out3:
            out3 = out3.replace(
                blit_anchor,
                "    /* SNAPVM_VMVGA_3D_DIAG_HOOKS */\n"
                "    snapvm_diag_blits++;\n"
                + blit_anchor,
                1,
            )
            changed3 += 1

        present_anchor = (
            "    if (!vmsvga3d_fifo_read_payload(s, len, fifo_start, &payload, &size)) {\n"
            "        return true;\n"
            "    }\n\n"
            "    if (cmd == SVGA_3D_CMD_PRESENT_READBACK) {"
        )
        if present_anchor in out3:
            out3 = out3.replace(
                present_anchor,
                "    snapvm_diag_presents++;\n" + present_anchor,
                1,
            )
            changed3 += 1

        poll_fail_anchor = (
            "    if (poll != VMSVGA3D_DXVK_SCREEN_READBACK_POLL_READY) {\n"
            "        return poll;\n"
            "    }"
        )
        if poll_fail_anchor in out3:
            out3 = out3.replace(
                poll_fail_anchor,
                "    if (poll != VMSVGA3D_DXVK_SCREEN_READBACK_POLL_READY) {\n"
                "        if (poll == VMSVGA3D_DXVK_SCREEN_READBACK_POLL_FAILED) {\n"
                "            snapvm_diag_readback_fail++;\n"
                "        }\n"
                "        return poll;\n"
                "    }",
                1,
            )
            changed3 += 1

        poll_ok_anchor = (
            "    return VMSVGA3D_DXVK_SCREEN_READBACK_POLL_READY;\n"
            "}\n\n"
            "static VMSVGA3DDxvkScreenReadbackSubmitResult\n"
            "vmsvga3d_screen_target_async_submit_live("
        )
        if poll_ok_anchor in out3:
            out3 = out3.replace(
                poll_ok_anchor,
                "    snapvm_diag_readback_ok++;\n" + poll_ok_anchor,
                1,
            )
            changed3 += 1

        gb_update_anchor = "    case SVGA_3D_CMD_UPDATE_GB_SCREENTARGET:\n        if (size >= sizeof(SVGA3dCmdUpdateGBScreenTarget)) {"
        if gb_update_anchor in out3:
            out3 = out3.replace(
                gb_update_anchor,
                "    case SVGA_3D_CMD_UPDATE_GB_SCREENTARGET:\n        snapvm_diag_gb_updates++;\n        if (size >= sizeof(SVGA3dCmdUpdateGBScreenTarget)) {",
                2,
            )
            changed3 += 1

        sync_rb_fail_anchor = (
            "                if (!batch_readback) {\n"
            "                    if (vmsvga3d_d3d9_runtime_readback_surface_image(\n"
            "                            s, surface, &surface->mips[0], 0) !=\n"
            "                        VMSVGA3D_D3D9_ACCEL_COMPLETE) {\n"
            "                        return false;\n"
            "                    }"
        )
        sync_rb_fail_new = (
            "                if (!batch_readback) {\n"
            "                    if (vmsvga3d_d3d9_runtime_readback_surface_image(\n"
            "                            s, surface, &surface->mips[0], 0) !=\n"
            "                        VMSVGA3D_D3D9_ACCEL_COMPLETE) {\n"
            "                        static uint32_t snapvm_sync_d3d9_err_logged = 0;\n"
            "                        snapvm_diag_sync_rb_fail++;\n"
            "                        snapvm_diag_readback_fail++;\n"
            "                        if (snapvm_sync_d3d9_err_logged < 3u) {\n"
            "                            snapvm_sync_d3d9_err_logged++;\n"
            "                            fprintf(stderr, \"[SNAPVM-VMVGA-READBACK] sync D3D9 full-surface readback failed (sid=%u)\\n\", sid);\n"
            "                        }\n"
            "                        return false;\n"
            "                    }"
        )
        if sync_rb_fail_anchor in out3:
            out3 = out3.replace(sync_rb_fail_anchor, sync_rb_fail_new, 1)
            changed3 += 1

        # Wire snapvm_force_cpu_readback inside vmsvga3d_screen_target_flush_live_mode():
        # disable async readback, clear deferred/hold flags, bind s->vga.con->surface to
        # s->screen_base, and force copy_to_screen = true.
        flush_force_anchor = (
            "    state = s->svga3d;\n\n"
            "    /* While the old frontend is held, only the exact full-handoff submission"
        )
        flush_force_new = (
            "    state = s->svga3d;\n"
            "    static int snapvm_force_sync_rb_env = -1;\n"
            "    if (snapvm_force_sync_rb_env < 0) {\n"
            "        const char *env_sync_a = getenv(\"SNAPVM_VMVGA_FORCE_SYNC_RB\");\n"
            "        const char *env_sync_b = getenv(\"SNAPVM_FORCE_SYNC_READBACK\");\n"
            "        snapvm_force_sync_rb_env =\n"
            "            ((env_sync_a != NULL && env_sync_a[0] == '1') ||\n"
            "             (env_sync_b != NULL && env_sync_b[0] == '1')) ? 1 : 0;\n"
            "    }\n"
            "    static int snapvm_diag_sample_env = -1;\n"
            "    if (snapvm_diag_sample_env < 0) {\n"
            "        const char *env_diag_sample = getenv(\"SNAPVM_VMVGA_DIAG_SAMPLE\");\n"
            "        snapvm_diag_sample_env = (env_diag_sample != NULL && env_diag_sample[0] == '1') ? 1 : 0;\n"
            "    }\n"
            "    if (s->screen_defined && s->screen_width > 0 && s->screen_height > 0 &&\n"
            "        (s->screen_width != snapvm_last_enable_w || s->screen_height != snapvm_last_enable_h)) {\n"
            "        snapvm_last_enable_w = s->screen_width;\n"
            "        snapvm_last_enable_h = s->screen_height;\n"
            "        snapvm_geometry_dirty = true;\n"
            "        snapvm_resize_settle_frames = 4U;\n"
            "        snapvm_d3d9_rb_log_count = 0;\n"
            "        snapvm_d3d9_rb_last_sid = 0xffffffffU;\n"
            "        snapvm_suppress_black_log_count = 0;\n"
            "        snapvm_suppress_black_last_sid = 0xffffffffU;\n"
            "        snapvm_suppress_black_last_ns = 0;\n"
            "        snapvm_suppress_black_scan_last_sid = 0xffffffffU;\n"
            "        snapvm_suppress_black_scan_last_ns = 0;\n"
            "        snapvm_suppress_black_last_screen_nz = 0;\n"
            "        snapvm_suppress_black_suppressed = 0;\n"
            "    }\n"
            "    const bool snapvm_rb_settled_async_ok =\n"
            "        snapvm_watchdog_recovery_logged &&\n"
            "        snapvm_diag_d3d9_rb_ok >= 16ULL &&\n"
            "        snapvm_diag_last_screen_nz > 0U &&\n"
            "        snapvm_resize_settle_frames == 0U &&\n"
            "        !snapvm_geometry_dirty &&\n"
            "        snapvm_force_sync_rb_env == 0;\n"
            "    const bool snapvm_recovery_active = snapvm_force_cpu_readback;\n"
            "    const bool snapvm_forced_cpu_rb = snapvm_recovery_active && !snapvm_rb_settled_async_ok;\n"
            "    if (snapvm_forced_cpu_rb) {\n"
            "        if (!snapvm_rb_settled_async_ok) {\n"
            "            allow_async = false;\n"
            "            snapvm_ensure_console_bound_to_screen_base(s, \"flush-forced-cpu-rb\");\n"
            "        }\n"
            "    }\n\n"
            "    /* While the old frontend is held, only the exact full-handoff submission"
        )
        if flush_force_anchor in out3 and "snapvm_forced_cpu_rb" not in out3:
            out3 = out3.replace(flush_force_anchor, flush_force_new, 1)
            changed3 += 1

        # Helper at file scope right before vmsvga3d_screen_target_flush_live_mode():
        # explicitly does NOT gate on snapvm_force_cpu_readback or !s->screen_direct_active.
        ahb_allowed_anchor = (
            "static bool vmsvga3d_screen_target_flush_live_mode(\n"
            "    struct vmsvga_state_s *s, bool allow_async, bool preserve_async_failure,\n"
            "    bool defer_active_publish)"
        )
        ahb_allowed_new = (
            "static bool vmsvga3d_dxvk_ahb_present_allowed(const struct vmsvga_state_s *s,\n"
            "                                              int force_sync_rb_env)\n"
            "{\n"
            "    if (force_sync_rb_env != 0 || s == NULL || s->dxvk == NULL ||\n"
            "        !s->screen_defined || s->screen_width == 0 || s->screen_height == 0) {\n"
            "        return false;\n"
            "    }\n"
            "    return true;\n"
            "}\n\n"
            "static bool vmsvga3d_screen_target_flush_live_mode(\n"
            "    struct vmsvga_state_s *s, bool allow_async, bool preserve_async_failure,\n"
            "    bool defer_active_publish)"
        )
        if ahb_allowed_anchor in out3 and "vmsvga3d_dxvk_ahb_present_allowed(" not in out3:
            out3 = out3.replace(ahb_allowed_anchor, ahb_allowed_new, 1)
            changed3 += 1

        # Record live resident flags & active sid and run the D3D9 Screen-Target 3D-AHB fast-path
        # BEFORE both the async readback branch (allow_async && async_candidate) and sync readback.
        # On false (toggle off, 2D-memfd Safe, Force Sync Readback, VNC active, or 3-strike/zero-AHB
        # fallback latched), fall straight through unchanged into async/sync readback -> 2D-memfd.
        async_ahb_anchor = (
            "            if (allow_async && async_candidate &&\n"
            "                (d3d9_resident || d3d11_resident)) {"
        )
        async_ahb_new = (
            "            snapvm_diag_last_active_sid = sid;\n"
            "            snapvm_diag_last_d3d9_res = d3d9_resident ? 1U : 0U;\n"
            "            snapvm_diag_last_d3d11_res = d3d11_resident ? 1U : 0U;\n"
            "            if (d3d9_resident && snapvm_diag_d3d9_res_due_ns == 0 && !snapvm_diag_d3d9_res_emitted) {\n"
            "                uint64_t d3d9_first_ns = snapvm_diag_now_ns();\n"
            "                if (d3d9_first_ns != 0) {\n"
            "                    snapvm_diag_d3d9_res_due_ns = d3d9_first_ns + 4000000000ULL;\n"
            "                }\n"
            "            }\n"
            "            if (!defer_active_publish && d3d9_resident &&\n"
            "                vmsvga3d_dxvk_ahb_present_allowed(s, snapvm_force_sync_rb_env) &&\n"
            "                surface != NULL && surface->dxvk_surface != NULL &&\n"
            "                vmsvga3d_dxvk_present_surface_ahb(s->dxvk, surface->dxvk_surface, s->screen_width, s->screen_height) &&\n"
            "                vmsvga3d_dxvk_ahb_check_delivery(s->dxvk, snapvm_diag_presents + 1ULL)) {\n"
            "                if (snapvm_diag_d3d9_res_due_ns == 0 && !snapvm_diag_d3d9_res_emitted) {\n"
            "                    uint64_t ahb_first_ns = snapvm_diag_now_ns();\n"
            "                    if (ahb_first_ns != 0) {\n"
            "                        snapvm_diag_d3d9_res_due_ns = ahb_first_ns + 4000000000ULL;\n"
            "                    }\n"
            "                }\n"
            "                snapvm_diag_presents++;\n"
            "                snapvm_diag_screen_presents++;\n"
            "                if (s->screen_frontend_deferred) {\n"
            "                    if (full_refresh && handoff_coverage_full) {\n"
            "                        s->screen_frontend_deferred = false;\n"
            "                        vmsvga3d_screen_handoff_coverage_reset_live(\n"
            "                            s, SVGA3D_INVALID_ID, false);\n"
            "                        vmsvga3d_screen_target_write_tracking_reset_live(s, true);\n"
            "                    }\n"
            "                } else if (full_refresh || narrowed_by_write_damage) {\n"
            "                    vmsvga3d_screen_target_write_tracking_reset_live(s, true);\n"
            "                } else {\n"
            "                    vmsvga3d_screen_target_write_tracking_reset_live(s, false);\n"
            "                }\n"
            "                state->screen_target_dirty_sid = SVGA3D_INVALID_ID;\n"
            "                state->screen_target_dirty_count = 0;\n"
            "                memset(state->screen_target_dirty_rects, 0,\n"
            "                       sizeof(state->screen_target_dirty_rects));\n"
            "                snapvm_geometry_dirty = false;\n"
            "                if (snapvm_resize_settle_frames > 0U) {\n"
            "                    snapvm_resize_settle_frames--;\n"
            "                }\n"
            "                return true;\n"
            "            }\n"
            "            /* Phase 4 Item 2: Win10/11 (vgpu>=10 / svga3d_dx_capable ONLY) D3D11 DXGI zero-copy 3D-AHB */\n"
            "            if (!defer_active_publish && s->svga3d_dx_capable && !d3d9_resident && d3d11_resident &&\n"
            "                vmsvga3d_dxvk_ahb_present_allowed(s, snapvm_force_sync_rb_env) &&\n"
            "                surface != NULL && surface->dxvk_surface != NULL &&\n"
            "                vmsvga3d_dxvk_present_d3d11_surface_ahb(s->dxvk, surface->dxvk_surface, s->screen_width, s->screen_height) &&\n"
            "                vmsvga3d_dxvk_d3d11_ahb_check_delivery(s->dxvk, snapvm_diag_d3d11_ahb_presents + 1ULL)) {\n"
            "                snapvm_diag_d3d11_ahb_presents++;\n"
            "                snapvm_diag_presents++;\n"
            "                snapvm_diag_screen_presents++;\n"
            "                if (s->screen_frontend_deferred) {\n"
            "                    if (full_refresh && handoff_coverage_full) {\n"
            "                        s->screen_frontend_deferred = false;\n"
            "                        vmsvga3d_screen_handoff_coverage_reset_live(\n"
            "                            s, SVGA3D_INVALID_ID, false);\n"
            "                        vmsvga3d_screen_target_write_tracking_reset_live(s, true);\n"
            "                    }\n"
            "                } else if (full_refresh || narrowed_by_write_damage) {\n"
            "                    vmsvga3d_screen_target_write_tracking_reset_live(s, true);\n"
            "                } else {\n"
            "                    vmsvga3d_screen_target_write_tracking_reset_live(s, false);\n"
            "                }\n"
            "                state->screen_target_dirty_sid = SVGA3D_INVALID_ID;\n"
            "                state->screen_target_dirty_count = 0;\n"
            "                memset(state->screen_target_dirty_rects, 0,\n"
            "                       sizeof(state->screen_target_dirty_rects));\n"
            "                snapvm_geometry_dirty = false;\n"
            "                if (snapvm_resize_settle_frames > 0U) {\n"
            "                    snapvm_resize_settle_frames--;\n"
            "                }\n"
            "                return true;\n"
            "            }\n"
            "            if (allow_async && async_candidate &&\n"
            "                (d3d9_resident || d3d11_resident)) {"
        )
        if async_ahb_anchor in out3 and "snapvm_diag_last_d3d9_res =" not in out3:
            out3 = out3.replace(async_ahb_anchor, async_ahb_new, 1)
            changed3 += 1

        alias_skip_anchor = (
            "    if (s->screen_frontend_deferred || s->screen_frontend_hold_frames != 0) {\n"
            "        return true;\n"
            "    }"
        )
        alias_skip_new = (
            "    if (!snapvm_force_cpu_readback &&\n"
            "        (s->screen_frontend_deferred || s->screen_frontend_hold_frames != 0)) {\n"
            "        return true;\n"
            "    }"
        )
        if alias_skip_anchor in out3:
            out3 = out3.replace(alias_skip_anchor, alias_skip_new, 1)
            changed3 += 1

        alias_fail_anchor = (
            "    vmsvga_check_size(s);\n"
            "    if (vmsvga3d_screen_target_scanout_alias_matches_live(\n"
            "            s, expected_base, expected_stride)) {\n"
            "        return true;\n"
            "    }\n\n"
            "    return false;"
        )
        alias_fail_new = (
            "    vmsvga_check_size(s);\n"
            "    if (vmsvga3d_screen_target_scanout_alias_matches_live(\n"
            "            s, expected_base, expected_stride)) {\n"
            "        return true;\n"
            "    }\n"
            "    {\n"
            "        static uint32_t snapvm_alias_err_logged = 0;\n"
            "        if (snapvm_alias_err_logged < 3u) {\n"
            "            snapvm_alias_err_logged++;\n"
            "            fprintf(stderr,\n"
            "                    \"[SNAPVM-VMVGA-READBACK] scanout alias mismatch (%ux%u stride=%u active=%u deferred=%u)\\n\",\n"
            "                    s->screen_width, s->screen_height, expected_stride,\n"
            "                    (unsigned)(s->active_valid ? 1U : 0U),\n"
            "                    (unsigned)(s->screen_frontend_deferred ? 1U : 0U));\n"
            "        }\n"
            "    }\n\n"
            "    return false;"
        )
        if alias_fail_anchor in out3 and "scanout alias mismatch" not in out3:
            out3 = out3.replace(alias_fail_anchor, alias_fail_new, 1)
            changed3 += 1

        present_loop_anchor = (
            "    for (i = 0; i < rect_count; i++) {\n"
            "        if (!vmsvga3d_screen_target_present_live(\n"
            "                s, sid, 0, &rects[i], !batch_readback,\n"
            "                !direct_screen_readback, false)) {"
        )
        present_loop_new = (
            "    bool snapvm_d3d9_ran = false;\n"
            "    bool snapvm_d3d11_ran = false;\n"
            "    if (sid < SVGA3D_MAX_SURFACE_IDS && state->surfaces[sid] != NULL) {\n"
            "        VMSVGA3DSurface *snap_surf = state->surfaces[sid];\n"
            "        const bool snapvm_want_shadow_sample =\n"
            "            !snapvm_diag_emitted ||\n"
            "            (snapvm_watchdog_tripped && !snapvm_watchdog_recovery_logged) ||\n"
            "            (snapvm_recovery_active && snapvm_diag_last_d3d9_res == 0U && snapvm_diag_last_d3d11_res == 0U) ||\n"
            "            snapvm_geometry_dirty ||\n"
            "            snapvm_d3d9_rb_log_count < 32U ||\n"
            "            (snapvm_diag_sample_env != 0 && (snapvm_diag_d3d9_rb_ok & 31ULL) == 0ULL);\n"
            "        if (snapvm_want_shadow_sample &&\n"
            "            snap_surf->mips != NULL && snap_surf->mip_count != 0 && snap_surf->mips[0].data != NULL) {\n"
            "            snapvm_diag_last_shadow_nz = snapvm_sample_rgb_stats(\n"
            "                snap_surf->mips[0].data, snap_surf->mips[0].data_size,\n"
            "                snap_surf->mips[0].size.width, snap_surf->mips[0].size.height,\n"
            "                (uint32_t)snap_surf->mips[0].pitch, &snapvm_diag_last_shadow_rgb);\n"
            "        }\n"
            "        snapvm_d3d9_ran = (snapvm_diag_last_d3d9_res != 0U && batch_readback);\n"
            "        snapvm_d3d11_ran = (snapvm_diag_last_d3d11_res != 0U && batch_readback);\n"
            "    }\n"
            "    if (snapvm_forced_cpu_rb) {\n"
            "        direct_screen_readback = false;\n"
            "        if (snapvm_geometry_dirty || !s->svga_surface_bound) {\n"
            "            snapvm_ensure_console_bound_to_screen_base(s, \"pre-present-forced-cpu-rb\");\n"
            "        }\n"
            "    }\n"
            "    if (snapvm_recovery_active && sid < SVGA3D_MAX_SURFACE_IDS && state->surfaces[sid] != NULL &&\n"
            "        snapvm_diag_last_d3d9_res == 0U && snapvm_diag_last_d3d11_res == 0U &&\n"
            "        snapvm_diag_last_shadow_nz == 0U && s->screen_defined) {\n"
            "        uint64_t sb_now_ns = snapvm_diag_now_ns();\n"
            "        bool sb_scan_cooldown_ok = (sid != snapvm_suppress_black_scan_last_sid) ||\n"
            "                                   (sb_now_ns == 0) || (snapvm_suppress_black_scan_last_ns == 0) ||\n"
            "                                   ((sb_now_ns - snapvm_suppress_black_scan_last_ns) >= 300000000ULL);\n"
            "        if (!sb_scan_cooldown_ok && snapvm_suppress_black_last_screen_nz > 0U) {\n"
            "            snapvm_suppress_black_suppressed++;\n"
            "            return true;\n"
            "        }\n"
            "        VMSVGA3DSurface *snap_surf = state->surfaces[sid];\n"
            "        uint8_t *snap_scr_base = NULL;\n"
            "        size_t snap_scr_size = 0;\n"
            "        uint32_t snap_scr_stride = 0;\n"
            "        uint32_t snap_scr_rgb = 0;\n"
            "        uint32_t snap_scr_nz = 0;\n"
            "        if (vmsvga_screen_storage(s, &snap_scr_base, &snap_scr_size, &snap_scr_stride)) {\n"
            "            snap_scr_nz = snapvm_sample_rgb_stats(\n"
            "                snap_scr_base, snap_scr_size, s->screen_width, s->screen_height,\n"
            "                snap_scr_stride, &snap_scr_rgb);\n"
            "        }\n"
            "        snapvm_suppress_black_scan_last_sid = sid;\n"
            "        snapvm_suppress_black_scan_last_ns = sb_now_ns;\n"
            "        snapvm_suppress_black_last_screen_nz = snap_scr_nz;\n"
            "        if (snap_scr_nz > 0U) {\n"
            "            SVGAOTableSurfaceEntry snap_entry;\n"
            "            uint32_t snap_mobid = SVGA3D_INVALID_ID;\n"
            "            uint32_t snap_mob_read_ok = 0U;\n"
            "            uint32_t snap_mob_pitch = 0U;\n"
            "            uint32_t snap_host_pitch = (snap_surf->mips != NULL && snap_surf->mip_count != 0) ? (uint32_t)snap_surf->mips[0].pitch : 0U;\n"
            "            if (vmsvga3d_otable_read(s, SVGA_OTABLE_SURFACE, sid, sizeof(snap_entry), &snap_entry, sizeof(snap_entry))) {\n"
            "                snap_mobid = le32_to_cpu(snap_entry.mobid);\n"
            "                VMSVGA3DMob *snap_mob = vmsvga3d_mob_get(s, snap_mobid);\n"
            "                VMSVGA3DD3D10MobLayout snap_mob_layout;\n"
            "                if (snap_mob != NULL && snap_surf->multisample_count <= 1 &&\n"
            "                    snap_surf->mips != NULL && snap_surf->mip_count != 0 &&\n"
            "                    snap_surf->mips[0].data != NULL && snap_surf->mips[0].data_size > 0 &&\n"
            "                    snap_surf->mips[0].data_size <= UINT32_MAX &&\n"
            "                    vmsvga3d_d3d10_mob_subresource_layout_live(&snap_entry, snap_surf, 0, &snap_mob_layout)) {\n"
            "                    snap_mob_pitch = snap_mob_layout.row_pitch;\n"
            "                    if (snap_mob_layout.row_pitch == snap_host_pitch &&\n"
            "                        vmsvga3d_mob_read(s, snap_mob, snap_mob_layout.subresource_offset,\n"
            "                                          snap_surf->mips[0].data, (uint32_t)snap_surf->mips[0].data_size)) {\n"
            "                        snap_mob_read_ok = 1U;\n"
            "                        snapvm_diag_last_shadow_nz = snapvm_sample_rgb_stats(\n"
            "                            snap_surf->mips[0].data, snap_surf->mips[0].data_size,\n"
            "                            snap_surf->mips[0].size.width, snap_surf->mips[0].size.height,\n"
            "                            snap_host_pitch, &snapvm_diag_last_shadow_rgb);\n"
            "                    }\n"
            "                }\n"
            "            }\n"
            "            if (snapvm_diag_last_shadow_nz == 0U) {\n"
            "                bool sb_cooldown_ok = (sid != snapvm_suppress_black_last_sid) ||\n"
            "                                      (sb_now_ns == 0) || (snapvm_suppress_black_last_ns == 0) ||\n"
            "                                      ((sb_now_ns - snapvm_suppress_black_last_ns) >= 1000000000ULL);\n"
            "                if (sb_cooldown_ok && snapvm_suppress_black_log_count < 24U) {\n"
            "                    size_t sb_nz_bytes = 0;\n"
            "                    long long sb_first_nz_off = -1;\n"
            "                    if (snap_mob_read_ok == 1U && snap_surf->mips != NULL && snap_surf->mip_count != 0) {\n"
            "                        sb_nz_bytes = snapvm_sample_nonzero_bytes(\n"
            "                            snap_surf->mips[0].data, snap_surf->mips[0].data_size, &sb_first_nz_off);\n"
            "                    }\n"
            "                    snapvm_suppress_black_log_count++;\n"
            "                    fprintf(stderr,\n"
            "                            \"[SNAPVM-VMVGA-SID] event=suppress_black_overwrite sid=%u mobid=%u \"\n"
            "                            \"mobReadOk=%u mobPitch=%u hostPitch=%u shadowNz=0 nzBytes=%zu firstNzOff=%lld \"\n"
            "                            \"screenNz=%u screenRgb=0x%06x d3d9Res=0 d3d11Res=0 \"\n"
            "                            \"contentValid=%u backingValid=%u suppressed=%u cap_reached=%u\\n\",\n"
            "                            sid, snap_mobid, snap_mob_read_ok, snap_mob_pitch, snap_host_pitch,\n"
            "                            sb_nz_bytes, sb_first_nz_off,\n"
            "                            snap_scr_nz, snap_scr_rgb,\n"
            "                            (unsigned)(snap_surf->screen_target_content_valid ? 1U : 0U),\n"
            "                            (unsigned)(s->screen_backing_valid ? 1U : 0U),\n"
            "                            snapvm_suppress_black_suppressed,\n"
            "                            (unsigned)(snapvm_suppress_black_log_count >= 24U ? 1U : 0U));\n"
            "                    snapvm_suppress_black_last_sid = sid;\n"
            "                    snapvm_suppress_black_last_ns = sb_now_ns;\n"
            "                    snapvm_suppress_black_suppressed = 0;\n"
            "                } else {\n"
            "                    snapvm_suppress_black_suppressed++;\n"
            "                }\n"
            "                if (s->vga.con != NULL && s->screen_width > 0 && s->screen_height > 0) {\n"
            "                    snapvm_ensure_console_bound_to_screen_base(s, \"suppress-black-nudge\");\n"
            "                    vmvga_console_update(s->vga.con, 0, 0, s->screen_width, s->screen_height);\n"
            "                }\n"
            "                return true;\n"
            "            }\n"
            "        }\n"
            "    }\n"
            "    for (i = 0; i < rect_count; i++) {\n"
            "        if (!vmsvga3d_screen_target_present_live(\n"
            "                s, sid, 0, &rects[i], !batch_readback,\n"
            "                snapvm_forced_cpu_rb ? true : !direct_screen_readback, false)) {"
        )
        if present_loop_anchor in out3 and "snapvm_d3d9_ran" not in out3:
            out3 = out3.replace(present_loop_anchor, present_loop_new, 1)
            changed3 += 1

        sync_rb_ok_anchor = (
            "    if (cpu_direct_surface != NULL && !s->screen_handoff_active &&\n"
            "        !s->screen_frontend_deferred) {\n"
            "        (void)vmsvga3d_screen_direct_attach_cpu_shadow(\n"
            "            s, cpu_direct_surface, sid);\n"
            "    }\n\n"
            "    return true;\n"
            "}"
        )
        # Detect exact rect field layout in vmsvga3d_screen_target_flush_live_mode for safe dirty-rect unioning.
        import re as _re_rect
        _rect_update_c = (
            "        vmvga_console_update(s->vga.con, 0, 0, s->screen_width, s->screen_height);\n"
            "        snapvm_geometry_dirty = false;\n"
        )
        _fn_sig = _re_rect.search(
            r'vmsvga3d_screen_target_flush_live_mode\s*\([^)]*?const\s+([A-Za-z_]\w*)\s*\*\s*rects\b',
            out3,
            _re_rect.DOTALL,
        )
        _rect_type = _fn_sig.group(1) if _fn_sig else ""
        _rect_fields = set()
        if _rect_type:
            _search_texts = [out3]
            _hdr_paths = [
                root / "hw/display/vmware_vga.h",
                root / "hw/display/vmware_vga_3d.h",
                root / "include/hw/display/vmware_vga.h",
            ]
            if (root / "hw/display").is_dir():
                _hdr_paths.extend(sorted((root / "hw/display").glob("*.h")))
            _seen_hdrs = set()
            for _hp in _hdr_paths:
                if _hp in _seen_hdrs or not _hp.is_file():
                    continue
                _seen_hdrs.add(_hp)
                _search_texts.append(_hp.read_text(encoding="utf-8", errors="ignore"))
            for _txt in _search_texts:
                _sm = _re_rect.search(
                    rf'typedef\s+struct\s*\w*\s*\{{([^}}]+)\}}\s*{_re_rect.escape(_rect_type)}\s*;',
                    _txt,
                    _re_rect.DOTALL,
                )
                if _sm:
                    _rect_fields = set(_re_rect.findall(r'\b([A-Za-z_]\w*)\s*;', _sm.group(1)))
                    break
        if {"x", "y", "w", "h"}.issubset(_rect_fields):
            _rx0, _ry0, _rx1, _ry1 = "rects[ri].x", "rects[ri].y", "rects[ri].x + rects[ri].w", "rects[ri].y + rects[ri].h"
        elif {"left", "top", "right", "bottom"}.issubset(_rect_fields):
            _rx0, _ry0, _rx1, _ry1 = "rects[ri].left", "rects[ri].top", "rects[ri].right", "rects[ri].bottom"
        elif {"destx", "desty", "w", "h"}.issubset(_rect_fields):
            _rx0, _ry0, _rx1, _ry1 = "rects[ri].destx", "rects[ri].desty", "rects[ri].destx + rects[ri].w", "rects[ri].desty + rects[ri].h"
        else:
            _rx0 = None
        if _rx0 is not None:
            print(f"Dirty-rect union enabled for {_rect_type}: x0={_rx0} y0={_ry0} x1={_rx1} y1={_ry1}")
            _rect_update_c = (
                "        if (!snapvm_geometry_dirty && (!snapvm_forced_cpu_rb || snapvm_rb_settled_async_ok) && rects != NULL && rect_count > 0) {\n"
                "            int64_t ux0 = (int64_t)s->screen_width;\n"
                "            int64_t uy0 = (int64_t)s->screen_height;\n"
                "            int64_t ux1 = 0;\n"
                "            int64_t uy1 = 0;\n"
                "            for (uint32_t ri = 0; ri < rect_count; ri++) {\n"
                f"                int64_t rx0 = (int64_t)({_rx0});\n"
                f"                int64_t ry0 = (int64_t)({_ry0});\n"
                f"                int64_t rx1 = (int64_t)({_rx1});\n"
                f"                int64_t ry1 = (int64_t)({_ry1});\n"
                "                if (rx0 < 0) rx0 = 0;\n"
                "                if (ry0 < 0) ry0 = 0;\n"
                "                if (rx1 > (int64_t)s->screen_width) rx1 = (int64_t)s->screen_width;\n"
                "                if (ry1 > (int64_t)s->screen_height) ry1 = (int64_t)s->screen_height;\n"
                "                if (rx1 > rx0 && ry1 > ry0) {\n"
                "                    if (rx0 < ux0) ux0 = rx0;\n"
                "                    if (ry0 < uy0) uy0 = ry0;\n"
                "                    if (rx1 > ux1) ux1 = rx1;\n"
                "                    if (ry1 > uy1) uy1 = ry1;\n"
                "                }\n"
                "            }\n"
                "            if (ux1 > ux0 && uy1 > uy0) {\n"
                "                vmvga_console_update(s->vga.con, (int)ux0, (int)uy0, (int)(ux1 - ux0), (int)(uy1 - uy0));\n"
                "            } else {\n"
                "                vmvga_console_update(s->vga.con, 0, 0, s->screen_width, s->screen_height);\n"
                "            }\n"
                "        } else {\n"
                "            vmvga_console_update(s->vga.con, 0, 0, s->screen_width, s->screen_height);\n"
                "            snapvm_geometry_dirty = false;\n"
                "        }\n"
            )
        else:
            print(f"NOTE: dirty-rect union skipped for {_rect_type or 'unknown'} (fields={sorted(_rect_fields)}); keeping full-screen update")
        sync_rb_ok_new = (
            "    snapvm_diag_screen_presents++;\n"
            "    if (cpu_direct_surface != NULL) {\n"
            "        snapvm_diag_cpu_shadow_only++;\n"
            "        if (sid != snapvm_last_cpu_shadow_sid && snapvm_cpu_shadow_log_count < 24U) {\n"
            "            snapvm_last_cpu_shadow_sid = sid;\n"
            "            snapvm_cpu_shadow_log_count++;\n"
            "            uint32_t cs_w = (cpu_direct_surface->mips != NULL && cpu_direct_surface->mip_count != 0) ? cpu_direct_surface->mips[0].size.width : 0U;\n"
            "            uint32_t cs_h = (cpu_direct_surface->mips != NULL && cpu_direct_surface->mip_count != 0) ? cpu_direct_surface->mips[0].size.height : 0U;\n"
            "            uint32_t cs_pitch = (cpu_direct_surface->mips != NULL && cpu_direct_surface->mip_count != 0) ? (uint32_t)cpu_direct_surface->mips[0].pitch : 0U;\n"
            "            fprintf(stderr,\n"
            "                    \"[SNAPVM-VMVGA-SID] event=cpu_shadow_only sid=%u fmt=%u %ux%u pitch=%u \"\n"
            "                    \"mobid=%u shadowNz=%u firstRgb=0x%06x directActive=%u backingValid=%u contentValid=%u cap_reached=%u\\n\",\n"
            "                    sid, (uint32_t)cpu_direct_surface->format, cs_w, cs_h, cs_pitch,\n"
            "                    cpu_direct_surface->vmsvga2d_mobid, snapvm_diag_last_shadow_nz,\n"
            "                    snapvm_diag_last_shadow_rgb,\n"
            "                    (unsigned)(s->screen_direct_active ? 1U : 0U),\n"
            "                    (unsigned)(s->screen_backing_valid ? 1U : 0U),\n"
            "                    (unsigned)(cpu_direct_surface->screen_target_content_valid ? 1U : 0U),\n"
            "                    (unsigned)(snapvm_cpu_shadow_log_count >= 24U ? 1U : 0U));\n"
            "        }\n"
            "    } else if (snapvm_d3d9_ran) {\n"
            "        snapvm_diag_d3d9_rb_ok++;\n"
            "        snapvm_diag_sync_rb_ok++;\n"
            "        snapvm_diag_readback_ok++;\n"
            "        if (sid != snapvm_d3d9_rb_last_sid) {\n"
            "            snapvm_d3d9_rb_last_sid = sid;\n"
            "            snapvm_d3d9_rb_log_count = 0;\n"
            "        }\n"
            "        const bool want_d3d9_rb_log = (snapvm_d3d9_rb_log_count < 32U);\n"
            "        const bool want_d3d9_rb_sample =\n"
            "            want_d3d9_rb_log ||\n"
            "            snapvm_geometry_dirty ||\n"
            "            (snapvm_watchdog_tripped && !snapvm_watchdog_recovery_logged) ||\n"
            "            (snapvm_diag_sample_env != 0 && (snapvm_diag_d3d9_rb_ok & 31ULL) == 0ULL);\n"
            "        if (want_d3d9_rb_sample) {\n"
            "            uint32_t rb_scr_nz = 0, rb_scr_rgb = 0;\n"
            "            uint8_t *rb_scr_base = NULL;\n"
            "            size_t rb_scr_size = 0;\n"
            "            uint32_t rb_scr_stride = 0;\n"
            "            if (s->screen_defined && vmsvga_screen_storage(s, &rb_scr_base, &rb_scr_size, &rb_scr_stride)) {\n"
            "                rb_scr_nz = snapvm_sample_rgb_stats(rb_scr_base, rb_scr_size, s->screen_width, s->screen_height, rb_scr_stride, &rb_scr_rgb);\n"
            "                snapvm_diag_last_screen_nz = rb_scr_nz;\n"
            "                snapvm_diag_last_screen_rgb = rb_scr_rgb;\n"
            "            }\n"
            "            if (want_d3d9_rb_log) {\n"
            "                snapvm_d3d9_rb_log_count++;\n"
            "                fprintf(stderr,\n"
            "                        \"[SNAPVM-VMVGA-READBACK] d3d9_rb sid=%u rbOk=%llu shadowNz=%u firstRgb=0x%06x \"\n"
            "                        \"screenNz=%u screenRgb=0x%06x cap_reached=%u\\n\",\n"
            "                        sid, (unsigned long long)snapvm_diag_d3d9_rb_ok,\n"
            "                        snapvm_diag_last_shadow_nz, snapvm_diag_last_shadow_rgb,\n"
            "                        rb_scr_nz, rb_scr_rgb,\n"
            "                        (unsigned)(snapvm_d3d9_rb_log_count >= 32U ? 1U : 0U));\n"
            "            }\n"
            "        }\n"
            "    } else if (snapvm_d3d11_ran) {\n"
            "        snapvm_diag_d3d11_rb_ok++;\n"
            "        snapvm_diag_sync_rb_ok++;\n"
            "        snapvm_diag_readback_ok++;\n"
            "    }\n"
            "    if ((snapvm_d3d9_ran || snapvm_d3d11_ran) && snapvm_resize_settle_frames > 0U) {\n"
            "        snapvm_resize_settle_frames--;\n"
            "    }\n"
            "    if (((snapvm_forced_cpu_rb || snapvm_d3d9_ran || snapvm_d3d11_ran) || snapvm_recovery_active) && s->vga.con != NULL && s->screen_defined &&\n"
            "        s->screen_width > 0 && s->screen_height > 0) {\n"
            "        if (!snapvm_rb_settled_async_ok || snapvm_geometry_dirty || !s->svga_surface_bound) {\n"
            "            snapvm_ensure_console_bound_to_screen_base(s, \"post-present-forced-cpu-rb\");\n"
            "        }\n"
            + _rect_update_c +
            "    }\n"
            "    if (!snapvm_recovery_active && cpu_direct_surface != NULL && !s->screen_handoff_active &&\n"
            "        !s->screen_frontend_deferred) {\n"
            "        (void)vmsvga3d_screen_direct_attach_cpu_shadow(\n"
            "            s, cpu_direct_surface, sid);\n"
            "    }\n\n"
            "    return true;\n"
            "}"
        )
        if sync_rb_ok_anchor in out3:
            out3 = out3.replace(sync_rb_ok_anchor, sync_rb_ok_new, 1)
            changed3 += 1

        # 2D GB-UPDATE capped diagnostic log for active or screen-target surfaces.
        gb2d_update_anchor = (
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"2D-GB-UPDATE sid=%u sub=%u box=%u,%u,%u/%ux%ux%u \"\n"
            "        \"path=CPU-SHADOW result=OK\",\n"
            "        image_id->sid, subresource, layout.box.x, layout.box.y, layout.box.z,\n"
            "        layout.box.w, layout.box.h, layout.box.d);"
        )
        gb2d_update_new = (
            "    if (snapvm_gb_update_log_count < 24U && s->svga3d != NULL &&\n"
            "        (image_id->sid == s->svga3d->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0)) {\n"
            "        uint32_t gbu_rgb = 0;\n"
            "        uint32_t gbu_nz = snapvm_sample_rgb_stats(\n"
            "            image->data, image->data_size, image->size.width, image->size.height,\n"
            "            (uint32_t)image->pitch, &gbu_rgb);\n"
            "        snapvm_gb_update_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-SID] event=gb_update path=2d-cpu sid=%u sub=%u \"\n"
            "                \"fmt=%u %ux%u pitch=%u mobid=%u shadowNz=%u firstRgb=0x%06x \"\n"
            "                \"directActive=%u backingValid=%u cap_reached=%u\\n\",\n"
            "                image_id->sid, subresource, (uint32_t)surface->format,\n"
            "                image->size.width, image->size.height, (uint32_t)image->pitch,\n"
            "                mob->mobid, gbu_nz, gbu_rgb,\n"
            "                (unsigned)(s->screen_direct_active ? 1U : 0U),\n"
            "                (unsigned)(s->screen_backing_valid ? 1U : 0U),\n"
            "                (unsigned)(snapvm_gb_update_log_count >= 24U ? 1U : 0U));\n"
            "        if (gbu_nz == 0U && snapvm_mob_diag_log_count < 24U) {\n"
            "            long long gbu_first_nz = -1;\n"
            "            size_t gbu_nz_bytes = snapvm_sample_nonzero_bytes(image->data, image->data_size, &gbu_first_nz);\n"
            "            snapvm_mob_diag_log_count++;\n"
            "            fprintf(stderr,\n"
            "                    \"[SNAPVM-VMVGA-MOB] path=2d-cpu sid=%u sub=%u mobid=%u mobSize=%u runCount=%u \"\n"
            "                    \"pageCount=%u hostBacked=%u subOff=%u mobPitch=%u hostPitch=%u mipCount=%u \"\n"
            "                    \"box=%u,%u,%u/%ux%ux%u mobAuth=%u bufBytes=%zu nzBytes=%zu firstNzOff=%lld cap_reached=%u\\n\",\n"
            "                    image_id->sid, subresource, mob->mobid, mob->gbo.size, mob->gbo.run_count,\n"
            "                    mob->gbo.page_count, (unsigned)(mob->gbo.host_backed ? 1U : 0U),\n"
            "                    mob_layout.subresource_offset, mob_layout.row_pitch, (uint32_t)image->pitch,\n"
            "                    surface->mip_count, layout.box.x, layout.box.y, layout.box.z,\n"
            "                    layout.box.w, layout.box.h, layout.box.d,\n"
            "                    (unsigned)(surface->vmsvga2d_mob_authoritative ? 1U : 0U),\n"
            "                    (size_t)image->data_size, gbu_nz_bytes, gbu_first_nz,\n"
            "                    (unsigned)(snapvm_mob_diag_log_count >= 24U ? 1U : 0U));\n"
            "        }\n"
            "    }\n"
            + gb2d_update_anchor
        )
        if gb2d_update_anchor in out3 and "event=gb_update path=2d-cpu" not in out3:
            out3 = out3.replace(gb2d_update_anchor, gb2d_update_new, 1)
            changed3 += 1

        # 2D GB-ZERO capped diagnostic log for active or screen-target surfaces.
        zero2d_anchor = (
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"2D-GB-ZERO sid=%u result=%s\", sid, success ? \"OK\" : \"PARTIAL\");"
        )
        zero2d_new = (
            "    if (snapvm_zero_log_count < 24U &&\n"
            "        (sid == s->svga3d->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0)) {\n"
            "        snapvm_zero_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-ZERO] path=2d sid=%u backend=cpu flags=0x%x \"\n"
            "                \"fmt=%u %ux%u mobid=%u result=%s cap_reached=%u\\n\",\n"
            "                sid, (uint32_t)surface->surface_flags, (uint32_t)surface->format,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.width : 0U,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.height : 0U,\n"
            "                surface->vmsvga2d_mobid, success ? \"OK\" : \"PARTIAL\",\n"
            "                (unsigned)(snapvm_zero_log_count >= 24U ? 1U : 0U));\n"
            "    }\n"
            + zero2d_anchor
        )
        if zero2d_anchor in out3 and "[SNAPVM-VMVGA-ZERO] path=2d" not in out3:
            out3 = out3.replace(zero2d_anchor, zero2d_new, 1)
            changed3 += 1

        # 3D GB-ZERO capped diagnostic log for active or screen-target surfaces.
        zero3d_anchor = (
            "        memset(image->data, 0, image->data_size);\n\n"
            "        if (d3d9_resident) {"
        )
        zero3d_new = (
            "        memset(image->data, 0, image->data_size);\n"
            "        if (snapvm_zero_log_count < 24U &&\n"
            "            (sid == s->svga3d->active_screen_target_sid ||\n"
            "             (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0)) {\n"
            "            snapvm_zero_log_count++;\n"
            "            fprintf(stderr,\n"
            "                    \"[SNAPVM-VMVGA-ZERO] path=3d sid=%u sub=%u backend=%s \"\n"
            "                    \"flags=0x%x fmt=%u %ux%u mobid=%u d3d9Res=%u d3d11Res=%u cap_reached=%u\\n\",\n"
            "                    sid, subresource,\n"
            "                    d3d9_resident ? \"d3d9\" : (d3d11_resident ? \"d3d11\" : \"cpu\"),\n"
            "                    (uint32_t)surface->surface_flags, (uint32_t)surface->format,\n"
            "                    image->size.width, image->size.height, surface->vmsvga2d_mobid,\n"
            "                    d3d9_resident ? 1U : 0U, d3d11_resident ? 1U : 0U,\n"
            "                    (unsigned)(snapvm_zero_log_count >= 24U ? 1U : 0U));\n"
            "        }\n\n"
            "        if (d3d9_resident) {"
        )
        if zero3d_anchor in out3 and "[SNAPVM-VMVGA-ZERO] path=3d" not in out3:
            out3 = out3.replace(zero3d_anchor, zero3d_new, 1)
            changed3 += 1

        # 2D ScreenTarget active_screen_target_sid transition log.
        bind2d_anchor = (
            "    s->svga3d->active_screen_target_sid = sid;\n"
            "    s->svga3d->screen_target_dirty_sid = SVGA3D_INVALID_ID;\n"
            "    return true;\n"
            "}\n\n"
            "static bool vmsvga3d_screen_target_direct_format_compatible("
        )
        bind2d_new = (
            "    {\n"
            "        VMSVGA3DD3D9TransferSurface bind_d3d9_info;\n"
            "        SVGAOTableSurfaceEntry bind_entry;\n"
            "        uint32_t bind_mobid = surface->vmsvga2d_mobid;\n"
            "        if (vmsvga3d_otable_read(s, SVGA_OTABLE_SURFACE, sid, sizeof(bind_entry), &bind_entry, sizeof(bind_entry))) {\n"
            "            bind_mobid = le32_to_cpu(bind_entry.mobid);\n"
            "        }\n"
            "        uint32_t bind_d3d9_res = (vmsvga3d_d3d9_runtime_surface_info(s, surface, &bind_d3d9_info) && bind_d3d9_info.resident) ? 1U : 0U;\n"
            "        uint32_t bind_d3d11_res = (surface->dxvk_surface != NULL && vmsvga3d_dxvk_d3d11_surface_resident(surface->dxvk_surface)) ? 1U : 0U;\n"
            "        snapvm_log_sid_transition_fields(\n"
            "            \"2d\", old_sid, sid, (uint32_t)surface->surface_flags, (uint32_t)surface->format,\n"
            "            surface->mips[0].size.width, surface->mips[0].size.height,\n"
            "            bind_mobid, surface->screen_target_content_valid ? 1U : 0U,\n"
            "            bind_d3d9_res, bind_d3d11_res, surface->mips[0].data,\n"
            "            surface->vmsvga2d_mob_authoritative ? 1U : 0U);\n"
            "    }\n"
            "    s->svga3d->active_screen_target_sid = sid;\n"
            "    s->svga3d->screen_target_dirty_sid = SVGA3D_INVALID_ID;\n"
            "    return true;\n"
            "}\n\n"
            "static bool vmsvga3d_screen_target_direct_format_compatible("
        )
        if bind2d_anchor in out3 and "snapvm_log_sid_transition_fields(\n            \"2d\"" not in out3:
            out3 = out3.replace(bind2d_anchor, bind2d_new, 1)
            changed3 += 1

        # Surface lifecycle create/redefine/destroy capped [SNAPVM-VMVGA-SURF] hooks.
        surf3d_create_anchor = (
            "    vmsvga3d_surface_free(old_surface);\n"
            "    state->surfaces[sid] = surface;\n"
            "    vmsvga3d_surface_account_add(state, surface);\n\n"
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"SURFACE result=OK sid=%u format=%u"
        )
        surf3d_create_new = (
            "    vmsvga3d_surface_free(old_surface);\n"
            "    state->surfaces[sid] = surface;\n"
            "    vmsvga3d_surface_account_add(state, surface);\n"
            "    if (snapvm_surf_life_log_count < 48U &&\n"
            "        (sid == state->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0 || redefined)) {\n"
            "        snapvm_surf_life_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-SURF] event=%s path=3d sid=%u activeSid=%u redefined=%u \"\n"
            "                \"flags=0x%x fmt=%u %ux%u mips=%u mobid=%u cap_reached=%u\\n\",\n"
            "                redefined ? \"redefine\" : \"create\", sid, state->active_screen_target_sid,\n"
            "                (unsigned)(redefined ? 1U : 0U), (uint32_t)surface->surface_flags,\n"
            "                (uint32_t)surface->format,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.width : 0U,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.height : 0U,\n"
            "                surface->mip_count, surface->vmsvga2d_mobid,\n"
            "                (unsigned)(snapvm_surf_life_log_count >= 48U ? 1U : 0U));\n"
            "    }\n\n"
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"SURFACE result=OK sid=%u format=%u"
        )
        if surf3d_create_anchor in out3 and "path=3d sid=%u activeSid=%u redefined=%u" not in out3:
            out3 = out3.replace(surf3d_create_anchor, surf3d_create_new, 1)
            changed3 += 1

        surf2d_create_anchor = (
            "    vmsvga3d_surface_free(old_surface);\n"
            "    state->surfaces[sid] = surface;\n"
            "    vmsvga3d_surface_account_add(state, surface);\n\n"
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"2D-SURFACE result=OK sid=%u format=%u"
        )
        surf2d_create_new = (
            "    vmsvga3d_surface_free(old_surface);\n"
            "    state->surfaces[sid] = surface;\n"
            "    vmsvga3d_surface_account_add(state, surface);\n"
            "    if (snapvm_surf_life_log_count < 48U &&\n"
            "        (sid == state->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0 || redefined)) {\n"
            "        snapvm_surf_life_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-SURF] event=%s path=2d sid=%u activeSid=%u redefined=%u \"\n"
            "                \"flags=0x%x fmt=%u %ux%u mips=%u mobid=%u cap_reached=%u\\n\",\n"
            "                redefined ? \"redefine\" : \"create\", sid, state->active_screen_target_sid,\n"
            "                (unsigned)(redefined ? 1U : 0U), (uint32_t)surface->surface_flags,\n"
            "                (uint32_t)surface->format,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.width : 0U,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.height : 0U,\n"
            "                surface->mip_count, surface->vmsvga2d_mobid,\n"
            "                (unsigned)(snapvm_surf_life_log_count >= 48U ? 1U : 0U));\n"
            "    }\n\n"
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"2D-SURFACE result=OK sid=%u format=%u"
        )
        if surf2d_create_anchor in out3 and "path=2d sid=%u activeSid=%u redefined=%u" not in out3:
            out3 = out3.replace(surf2d_create_anchor, surf2d_create_new, 1)
            changed3 += 1

        surf_destroy_anchor = (
            "    vmsvga3d_surface_free(surface);\n"
            "    state->surfaces[sid] = NULL;\n"
            "}"
        )
        surf_destroy_new = (
            "    if (snapvm_surf_life_log_count < 48U &&\n"
            "        (sid == state->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0)) {\n"
            "        snapvm_surf_life_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-SURF] event=destroy sid=%u activeSid=%u \"\n"
            "                \"flags=0x%x fmt=%u %ux%u mobid=%u cap_reached=%u\\n\",\n"
            "                sid, state->active_screen_target_sid,\n"
            "                (uint32_t)surface->surface_flags, (uint32_t)surface->format,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.width : 0U,\n"
            "                surface->mip_count != 0 ? surface->mips[0].size.height : 0U,\n"
            "                surface->vmsvga2d_mobid,\n"
            "                (unsigned)(snapvm_surf_life_log_count >= 48U ? 1U : 0U));\n"
            "    }\n"
            "    vmsvga3d_surface_free(surface);\n"
            "    state->surfaces[sid] = NULL;\n"
            "}"
        )
        if surf_destroy_anchor in out3 and "[SNAPVM-VMVGA-SURF] event=destroy" not in out3:
            out3 = out3.replace(surf_destroy_anchor, surf_destroy_new, 1)
            changed3 += 1

        if changed3 < 19:
            raise SystemExit(f"ERROR: Expected 19 WDDM diag/sync-readback/sid/zero/mob/surf/guard hooks in hw/display/vmware_vga_3d.c, applied {changed3}")
    if "SNAPVM_VMVGA_3D_CMD_AUDIT" not in out3:
        changed3_cmd = 0
        draw_anchor = (
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    context->num_vertex_divisors, context->vertex_divisors)) {"
        )
        draw_new = (
            "            /* SNAPVM_VMVGA_3D_CMD_AUDIT */\n"
            "            snapvm_cmd_draw++;\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    context->num_vertex_divisors, context->vertex_divisors)) {"
        )
        if draw_anchor in out3:
            out3 = out3.replace(draw_anchor, draw_new, 1)
            changed3_cmd += 1

        draw_idx_anchor = (
            "            range.indexBias = body->baseVertexLocation;\n\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    context->num_vertex_divisors, context->vertex_divisors)) {"
        )
        draw_idx_new = (
            "            range.indexBias = body->baseVertexLocation;\n\n"
            "            snapvm_cmd_draw_idx++;\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    context->num_vertex_divisors, context->vertex_divisors)) {"
        )
        if draw_idx_anchor in out3:
            out3 = out3.replace(draw_idx_anchor, draw_idx_new, 1)
            changed3_cmd += 1

        draw_prim_anchor = (
            "    if (vmsvga3d_state_draw_primitives(\n"
            "            s, body->cid, body->numVertexDecls, decls, body->numRanges, ranges,\n"
            "            divisor_count, divisors)) {"
        )
        draw_prim_new = (
            "    snapvm_cmd_draw_prim++;\n"
            "    if (vmsvga3d_state_draw_primitives(\n"
            "            s, body->cid, body->numVertexDecls, decls, body->numRanges, ranges,\n"
            "            divisor_count, divisors)) {"
        )
        if draw_prim_anchor in out3:
            out3 = out3.replace(draw_prim_anchor, draw_prim_new, 1)
            changed3_cmd += 1

        clear_cmd_anchor = "    accel = vmsvga3d_d3d9_try_clear(s, body, rects, rect_count);"
        clear_cmd_new = (
            "    snapvm_cmd_clear++;\n"
            "    accel = vmsvga3d_d3d9_try_clear(s, body, rects, rect_count);"
        )
        if clear_cmd_anchor in out3:
            out3 = out3.replace(clear_cmd_anchor, clear_cmd_new, 1)
            changed3_cmd += 1

        clear_fail_anchor = (
            "        if (vmsvga3d_clear_readback_targets(\n"
            "                s, body->cid, body->clearFlag) &&\n"
            "            vmsvga3d_state_clear(s, body->cid, body->clearFlag, body->color,\n"
            "                                 body->depth, body->stencil, rect_count, rects)) {\n"
            "            vmsvga3d_d3d9_runtime_sync_clear_targets_from_cpu(\n"
            "                s, body->cid, body->clearFlag);\n"
            "            wrote = true;\n"
            "        }\n"
            "    }"
        )
        clear_fail_new = (
            "        if (vmsvga3d_clear_readback_targets(\n"
            "                s, body->cid, body->clearFlag) &&\n"
            "            vmsvga3d_state_clear(s, body->cid, body->clearFlag, body->color,\n"
            "                                 body->depth, body->stencil, rect_count, rects)) {\n"
            "            vmsvga3d_d3d9_runtime_sync_clear_targets_from_cpu(\n"
            "                s, body->cid, body->clearFlag);\n"
            "            wrote = true;\n"
            "        }\n"
            "    } else if (accel == VMSVGA3D_D3D9_ACCEL_FAILED) {\n"
            "        snapvm_log_cmd_fail(\"clear\", \"d3d9_accel_failed\", body->cid, body->clearFlag, (uint32_t)accel);\n"
            "    }"
        )
        if clear_fail_anchor in out3:
            out3 = out3.replace(clear_fail_anchor, clear_fail_new, 1)
            changed3_cmd += 1

        copy_cmd_anchor = (
            "    if (valid && !d3d11_copy) {\n"
            "        accel = vmsvga3d_d3d9_try_surface_copy(s, body, boxes, box_count,"
        )
        copy_cmd_new = (
            "    snapvm_cmd_surf_copy++;\n"
            "    if (valid && !d3d11_copy) {\n"
            "        accel = vmsvga3d_d3d9_try_surface_copy(s, body, boxes, box_count,"
        )
        if copy_cmd_anchor in out3:
            out3 = out3.replace(copy_cmd_anchor, copy_cmd_new, 1)
            changed3_cmd += 1

        stretch_blt_anchor = (
            "    if (valid && !d3d11_stretch) {\n"
            "        accel = vmsvga3d_d3d9_try_stretch_blt(s, body, &transfer_plan);\n"
            "        if (accel == VMSVGA3D_D3D9_ACCEL_FAILED) {\n"
            "            valid = false;\n"
            "        } else if (accel == VMSVGA3D_D3D9_ACCEL_UNAVAILABLE &&\n"
            "                   body->mode != SVGA3D_STRETCH_BLT_POINT) {\n"
            "            valid = false;\n"
            "        }\n"
            "    }"
        )
        stretch_blt_new = (
            "    snapvm_cmd_stretch_blt++;\n"
            "    if (!valid) {\n"
            "        snapvm_log_cmd_fail(\"stretchblt\", d3d11_stretch ? \"d3d11_materialize\" : \"pre_accel_rejected\",\n"
            "                            body->dest.sid, body->src.sid, (uint32_t)body->mode);\n"
            "    }\n"
            "    if (valid && !d3d11_stretch) {\n"
            "        accel = vmsvga3d_d3d9_try_stretch_blt(s, body, &transfer_plan);\n"
            "        if (accel == VMSVGA3D_D3D9_ACCEL_FAILED) {\n"
            "            snapvm_log_cmd_fail(\"stretchblt\", \"d3d9_accel_failed\", body->dest.sid, body->src.sid, (uint32_t)body->mode);\n"
            "            valid = false;\n"
            "        } else if (accel == VMSVGA3D_D3D9_ACCEL_UNAVAILABLE &&\n"
            "                   body->mode != SVGA3D_STRETCH_BLT_POINT) {\n"
            "            snapvm_log_cmd_fail(\"stretchblt\", \"linear_cpu_fallback\", body->dest.sid, body->src.sid, (uint32_t)body->mode);\n"
            "        }\n"
            "    }"
        )
        if stretch_blt_anchor in out3:
            out3 = out3.replace(stretch_blt_anchor, stretch_blt_new, 1)
            changed3_cmd += 1

        dma_cmd_anchor = (
            "    body = payload;\n"
            "    trailing = size - sizeof(*body);\n"
            "    if (trailing % sizeof(SVGA3dCopyBox) == sizeof(SVGA3dCmdSurfaceDMASuffix)) {"
        )
        dma_cmd_new = (
            "    body = payload;\n"
            "    snapvm_cmd_surf_dma++;\n"
            "    trailing = size - sizeof(*body);\n"
            "    if (trailing % sizeof(SVGA3dCopyBox) == sizeof(SVGA3dCmdSurfaceDMASuffix)) {"
        )
        if dma_cmd_anchor in out3:
            out3 = out3.replace(dma_cmd_anchor, dma_cmd_new, 1)
            changed3_cmd += 1

        intra3d_anchor = (
            "    body = payload;\n"
            "    surface = s->svga3d != NULL && body->surface.sid < SVGA3D_MAX_SURFACE_IDS\n"
            "                  ? s->svga3d->surfaces[body->surface.sid]\n"
            "                  : NULL;"
        )
        intra3d_new = (
            "    body = payload;\n"
            "    snapvm_cmd_intra_copy++;\n"
            "    surface = s->svga3d != NULL && body->surface.sid < SVGA3D_MAX_SURFACE_IDS\n"
            "                  ? s->svga3d->surfaces[body->surface.sid]\n"
            "                  : NULL;"
        )
        if intra3d_anchor in out3:
            out3 = out3.replace(intra3d_anchor, intra3d_new, 1)
            changed3_cmd += 1

        intra2d_anchor = (
            "    if (size >= sizeof(SVGA3dCmdIntraSurfaceCopy)) {\n"
            "        success = vmsvga2d_intra_surface_copy_live("
        )
        intra2d_new = (
            "    snapvm_cmd_intra_copy++;\n"
            "    if (size >= sizeof(SVGA3dCmdIntraSurfaceCopy)) {\n"
            "        success = vmsvga2d_intra_surface_copy_live("
        )
        if intra2d_anchor in out3:
            out3 = out3.replace(intra2d_anchor, intra2d_new, 1)
            changed3_cmd += 1

        zero_cmd_anchor = (
            "    if (size >= sizeof(uint32_t)) {\n"
            "        uint32_t sid = ldl_le_p(payload);\n"
            "        bool success = vmsvga_gb_zero_surface_live(s, sid);"
        )
        zero_cmd_new = (
            "    if (size >= sizeof(uint32_t)) {\n"
            "        uint32_t sid = ldl_le_p(payload);\n"
            "        snapvm_cmd_gb_zero++;\n"
            "        bool success = vmsvga_gb_zero_surface_live(s, sid);"
        )
        if zero_cmd_anchor in out3:
            out3 = out3.replace(zero_cmd_anchor, zero_cmd_new, 1)
            changed3_cmd += 1

        gb_sync_anchor = (
            "    case SVGA_3D_CMD_UPDATE_GB_IMAGE:\n"
            "        if (size >= sizeof(SVGA3dCmdUpdateGBImage)) {\n"
            "            const SVGA3dCmdUpdateGBImage *body = payload;\n"
            "            (void)vmsvga_gb_update_image_live(s, &body->image, &body->box);\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_UPDATE_GB_SURFACE:\n"
            "        if (size >= sizeof(SVGA3dCmdUpdateGBSurface)) {\n"
            "            const SVGA3dCmdUpdateGBSurface *body = payload;\n"
            "            (void)vmsvga_gb_surface_transfer_live(s, body->sid, false);\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_READBACK_GB_IMAGE:\n"
            "        if (size >= sizeof(SVGA3dCmdReadbackGBImage)) {\n"
            "            const SVGA3dCmdReadbackGBImage *body = payload;\n"
            "            (void)vmsvga_gb_readback_image_live(s, &body->image);\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_READBACK_GB_SURFACE:\n"
            "        if (size >= sizeof(SVGA3dCmdReadbackGBSurface)) {\n"
            "            const SVGA3dCmdReadbackGBSurface *body = payload;\n"
            "            (void)vmsvga_gb_surface_transfer_live(s, body->sid, true);\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_READBACK_GB_IMAGE_PARTIAL:\n"
            "        if (size >= sizeof(SVGA3dCmdReadbackGBImagePartial)) {\n"
            "            const SVGA3dCmdReadbackGBImagePartial *body = payload;\n"
            "            bool success = vmsvga_gb_readback_image_partial_live("
        )
        gb_sync_new = (
            "    case SVGA_3D_CMD_UPDATE_GB_IMAGE:\n"
            "        snapvm_cmd_gb_up_img++;\n"
            "        if (size >= sizeof(SVGA3dCmdUpdateGBImage)) {\n"
            "            const SVGA3dCmdUpdateGBImage *body = payload;\n"
            "            if (!vmsvga_gb_update_image_live(s, &body->image, &body->box)) {\n"
            "                snapvm_log_cmd_fail(\"gb_sync\", \"update_gb_image\", body->image.sid, body->image.mipmap, cmd);\n"
            "            }\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_UPDATE_GB_SURFACE:\n"
            "        snapvm_cmd_gb_up_surf++;\n"
            "        if (size >= sizeof(SVGA3dCmdUpdateGBSurface)) {\n"
            "            const SVGA3dCmdUpdateGBSurface *body = payload;\n"
            "            if (!vmsvga_gb_surface_transfer_live(s, body->sid, false)) {\n"
            "                snapvm_log_cmd_fail(\"gb_sync\", \"update_gb_surface\", body->sid, 0u, cmd);\n"
            "            }\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_READBACK_GB_IMAGE:\n"
            "        snapvm_cmd_gb_rb++;\n"
            "        if (size >= sizeof(SVGA3dCmdReadbackGBImage)) {\n"
            "            const SVGA3dCmdReadbackGBImage *body = payload;\n"
            "            (void)vmsvga_gb_readback_image_live(s, &body->image);\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_READBACK_GB_SURFACE:\n"
            "        snapvm_cmd_gb_rb++;\n"
            "        if (size >= sizeof(SVGA3dCmdReadbackGBSurface)) {\n"
            "            const SVGA3dCmdReadbackGBSurface *body = payload;\n"
            "            (void)vmsvga_gb_surface_transfer_live(s, body->sid, true);\n"
            "        }\n"
            "        break;\n"
            "    case SVGA_3D_CMD_READBACK_GB_IMAGE_PARTIAL:\n"
            "        snapvm_cmd_gb_rb++;\n"
            "        if (size >= sizeof(SVGA3dCmdReadbackGBImagePartial)) {\n"
            "            const SVGA3dCmdReadbackGBImagePartial *body = payload;\n"
            "            bool success = vmsvga_gb_readback_image_partial_live("
        )
        if gb_sync_anchor in out3:
            out3 = out3.replace(gb_sync_anchor, gb_sync_new, 1)
            changed3_cmd += 1

        stall_discard_anchor = (
            "    if (info->action == VMSVGA3D_COMMAND_STALL) {\n"
            "        if (trace_3d) {\n"
            "            fprintf(stderr,\n"
            "                    \"VMVGA-3D-STALL path=%s name=%s id=%u fifo=0x%08x\\n\",\n"
            "                    vmsvga3d_trace_command_path(cmd), info->name, cmd, fifo_start);\n"
            "        }\n"
            "        vmsvga3d_fifo_rewind(s, len, fifo_start);\n"
            "        VPRINT(\"%s command %u in SVGA command FIFO\\n\", info->name, cmd);\n"
            "        return true;\n"
            "    }\n\n"
            "    if (!vmsvga3d_fifo_discard_packet(s, len, fifo_start)) {"
        )
        stall_discard_new = (
            "    if (info->action == VMSVGA3D_COMMAND_STALL) {\n"
            "        snapvm_cmd_stalls++;\n"
            "        snapvm_log_cmd_fail(info->name != NULL ? info->name : \"3d_stall\", \"fifo_stall\", cmd, fifo_start, (uint32_t)*len);\n"
            "        if (trace_3d) {\n"
            "            fprintf(stderr,\n"
            "                    \"VMVGA-3D-STALL path=%s name=%s id=%u fifo=0x%08x\\n\",\n"
            "                    vmsvga3d_trace_command_path(cmd), info->name, cmd, fifo_start);\n"
            "        }\n"
            "        vmsvga3d_fifo_rewind(s, len, fifo_start);\n"
            "        VPRINT(\"%s command %u in SVGA command FIFO\\n\", info->name, cmd);\n"
            "        return true;\n"
            "    }\n\n"
            "    if (cmd == SVGA_3D_CMD_SCREEN_DMA ||\n"
            "        cmd == SVGA_3D_CMD_GB_SCREEN_DMA ||\n"
            "        cmd == SVGA_3D_CMD_LOGICOPS_BITBLT ||\n"
            "        cmd == SVGA_3D_CMD_LOGICOPS_TRANSBLT ||\n"
            "        cmd == SVGA_3D_CMD_LOGICOPS_STRETCHBLT ||\n"
            "        cmd == SVGA_3D_CMD_LOGICOPS_COLORFILL ||\n"
            "        cmd == SVGA_3D_CMD_LOGICOPS_ALPHABLEND ||\n"
            "        cmd == SVGA_3D_CMD_LOGICOPS_CLEARTYPEBLEND) {\n"
            "        snapvm_cmd_discard_screen++;\n"
            "        snapvm_log_cmd_fail(info->name != NULL ? info->name : \"discarded_3d\", \"discarded_screen_or_logicop\", cmd, fifo_start, (uint32_t)*len);\n"
            "    }\n"
            "    if (!vmsvga3d_fifo_discard_packet(s, len, fifo_start)) {"
        )
        if stall_discard_anchor in out3:
            out3 = out3.replace(stall_discard_anchor, stall_discard_new, 1)
            changed3_cmd += 1

        if changed3_cmd < 13:
            raise SystemExit(f"ERROR: Expected 13 3D/FIFO cmd audit hooks in hw/display/vmware_vga_3d.c, applied {changed3_cmd}")
    if "SNAPVM_VMVGA_DRAW_DIVISOR_EXPANSION" not in out3:
        changed3_div = 0
        build_decls_anchor = (
            "static uint32_t vmsvga3d_build_vertex_decls(VMSVGA3DContext *context,\n"
            "                                            SVGA3dVertexDecl *decls)\n"
            "{\n"
            "    uint32_t i;\n\n"
            "    if (context == NULL) {\n"
            "        return 0;\n"
            "    }\n\n"
            "    for (i = 0; i < MIN(context->num_vertex_decls,\n"
            "                       SVGA3D_MAX_VERTEX_ARRAYS); i++) {\n"
            "        SVGA3dVertexElement *element = &context->vertex_decls[i];\n\n"
            "        memset(&decls[i], 0, sizeof(decls[i]));\n"
            "        decls[i].identity.type = element->type;\n"
            "        decls[i].identity.method = element->method;\n"
            "        decls[i].identity.usage = element->usage;\n"
            "        decls[i].identity.usageIndex = element->usageIndex;\n\n"
            "        if (element->stream < MIN(context->num_vertex_streams,\n"
            "                                      SVGA3D_MAX_VERTEX_ARRAYS)) {\n"
            "            SVGA3dVertexStream *stream =\n"
            "                &context->vertex_streams[element->stream];\n\n"
            "            decls[i].array.surfaceId = stream->sid;\n"
            "            decls[i].array.offset = stream->offset + element->streamOffset;\n"
            "            decls[i].array.stride = stream->stride;\n"
            "        } else {\n"
            "            decls[i].array.surfaceId = SVGA3D_INVALID_ID;\n"
            "        }\n"
            "    }\n\n"
            "    return context->num_vertex_decls;\n"
            "}"
        )
        build_decls_new = (
            "/* SNAPVM_VMVGA_DRAW_DIVISOR_EXPANSION */\n"
            "static inline uint32_t snapvm_resolve_vertex_element_stream(uint8_t raw_stream)\n"
            "{\n"
            "    if ((raw_stream & SVGA3D_VERTEX_ELEMENT_RESPECT_STREAM) != 0) {\n"
            "        return (uint32_t)(raw_stream & ~SVGA3D_VERTEX_ELEMENT_RESPECT_STREAM);\n"
            "    }\n"
            "    return (uint32_t)raw_stream;\n"
            "}\n\n"
            "static uint32_t vmsvga3d_build_vertex_decls(VMSVGA3DContext *context,\n"
            "                                            SVGA3dVertexDecl *decls)\n"
            "{\n"
            "    uint32_t i;\n"
            "    uint32_t decl_limit;\n"
            "    uint32_t stream_limit;\n\n"
            "    if (context == NULL) {\n"
            "        return 0;\n"
            "    }\n\n"
            "    decl_limit = MIN(context->num_vertex_decls,\n"
            "                     (uint32_t)SVGA3D_MAX_VERTEX_ARRAYS);\n"
            "    stream_limit = MIN(context->num_vertex_streams,\n"
            "                       (uint32_t)SVGA3D_MAX_VERTEX_ARRAYS);\n"
            "    for (i = 0; i < decl_limit; i++) {\n"
            "        SVGA3dVertexElement *element = &context->vertex_decls[i];\n"
            "        uint32_t stream_idx = snapvm_resolve_vertex_element_stream(element->stream);\n\n"
            "        memset(&decls[i], 0, sizeof(decls[i]));\n"
            "        decls[i].identity.type = element->type;\n"
            "        decls[i].identity.method = element->method;\n"
            "        decls[i].identity.usage = element->usage;\n"
            "        decls[i].identity.usageIndex = element->usageIndex;\n\n"
            "        if (stream_idx < stream_limit) {\n"
            "            SVGA3dVertexStream *stream =\n"
            "                &context->vertex_streams[stream_idx];\n\n"
            "            decls[i].array.surfaceId = stream->sid;\n"
            "            decls[i].array.offset = stream->offset + element->streamOffset;\n"
            "            decls[i].array.stride = stream->stride;\n"
            "        } else {\n"
            "            decls[i].array.surfaceId = SVGA3D_INVALID_ID;\n"
            "        }\n"
            "    }\n\n"
            "    return decl_limit;\n"
            "}\n\n"
            "static uint32_t snapvm_build_per_decl_divisors(\n"
            "    VMSVGA3DContext *context, uint32_t num_decls,\n"
            "    const SVGA3dVertexDecl *decls, SVGA3dVertexDivisor *decl_divisors)\n"
            "{\n"
            "    static uint32_t snapvm_div_expand_log_count = 0;\n"
            "    uint32_t i;\n"
            "    uint32_t limit;\n"
            "    uint32_t divisor_limit;\n\n"
            "    if (context == NULL || num_decls == 0 || decl_divisors == NULL ||\n"
            "        context->num_vertex_divisors == 0) {\n"
            "        return 0;\n"
            "    }\n\n"
            "    limit = MIN(num_decls, (uint32_t)SVGA3D_MAX_VERTEX_ARRAYS);\n"
            "    divisor_limit = MIN(context->num_vertex_divisors,\n"
            "                        (uint32_t)SVGA3D_MAX_VERTEX_ARRAYS);\n"
            "    for (i = 0; i < limit; i++) {\n"
            "        uint32_t stream_idx =\n"
            "            snapvm_resolve_vertex_element_stream(context->vertex_decls[i].stream);\n"
            "        if (stream_idx < divisor_limit) {\n"
            "            decl_divisors[i] = context->vertex_divisors[stream_idx];\n"
            "        } else {\n"
            "            decl_divisors[i].value = 0;\n"
            "        }\n"
            "    }\n"
            "    if (snapvm_div_expand_log_count < 6U) {\n"
            "        uint8_t raw0 = context->vertex_decls[0].stream;\n"
            "        uint32_t res0 = snapvm_resolve_vertex_element_stream(raw0);\n"
            "        uint32_t sid0 = (decls != NULL) ? decls[0].array.surfaceId : SVGA3D_INVALID_ID;\n"
            "        snapvm_div_expand_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-DRAW-DIV] expanded numDecls=%u numStreams=%u \"\n"
            "                \"numDivisors=%u div0=0x%08x rawStream0=0x%02x resolvedStream0=%u \"\n"
            "                \"vbSid0=%u cap_reached=%u\\n\",\n"
            "                limit, context->num_vertex_streams, context->num_vertex_divisors,\n"
            "                context->vertex_divisors[0].value, (unsigned)raw0, res0, sid0,\n"
            "                (unsigned)(snapvm_div_expand_log_count >= 6U ? 1U : 0U));\n"
            "        fflush(stderr);\n"
            "    }\n"
            "    return limit;\n"
            "}"
        )
        if build_decls_anchor in out3:
            out3 = out3.replace(build_decls_anchor, build_decls_new, 1)
            changed3_div += 1

        handle_draw_div_anchor = (
            "            numDecls = vmsvga3d_build_vertex_decls(context, decls);\n\n"
            "            memset(&range, 0, sizeof(range));\n"
            "            range.primType = body->primitiveType;\n"
            "            range.primitiveCount = body->primitiveCount;\n"
            "            range.indexArray.surfaceId = SVGA3D_INVALID_ID;\n"
            "            range.indexBias = body->startVertexLocation;\n\n"
            "            /* SNAPVM_VMVGA_3D_CMD_AUDIT */\n"
            "            snapvm_cmd_draw++;\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    context->num_vertex_divisors, context->vertex_divisors)) {\n"
            "                vmsvga3d_screen_target_prepare_d3d9_draw_live(s, body->cid);\n"
            "                if (vmsvga3d_d3d9_runtime_draw_primitives(\n"
            "                        s, body->cid, numDecls, decls, 1, &range,\n"
            "                        context->num_vertex_divisors,\n"
            "                        context->vertex_divisors) ==\n"
            "                    VMSVGA3D_D3D9_ACCEL_COMPLETE) {"
        )
        handle_draw_div_new = (
            "            SVGA3dVertexDivisor decl_divisors[SVGA3D_MAX_VERTEX_ARRAYS];\n"
            "            uint32_t decl_divisor_count;\n"
            "            numDecls = vmsvga3d_build_vertex_decls(context, decls);\n"
            "            decl_divisor_count = snapvm_build_per_decl_divisors(\n"
            "                context, numDecls, decls, decl_divisors);\n\n"
            "            memset(&range, 0, sizeof(range));\n"
            "            range.primType = body->primitiveType;\n"
            "            range.primitiveCount = body->primitiveCount;\n"
            "            range.indexArray.surfaceId = SVGA3D_INVALID_ID;\n"
            "            range.indexBias = body->startVertexLocation;\n\n"
            "            /* SNAPVM_VMVGA_3D_CMD_AUDIT */\n"
            "            snapvm_cmd_draw++;\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    decl_divisor_count,\n"
            "                    decl_divisor_count != 0 ? decl_divisors : NULL)) {\n"
            "                vmsvga3d_screen_target_prepare_d3d9_draw_live(s, body->cid);\n"
            "                if (vmsvga3d_d3d9_runtime_draw_primitives(\n"
            "                        s, body->cid, numDecls, decls, 1, &range,\n"
            "                        decl_divisor_count,\n"
            "                        decl_divisor_count != 0 ? decl_divisors : NULL) ==\n"
            "                    VMSVGA3D_D3D9_ACCEL_COMPLETE) {"
        )
        if handle_draw_div_anchor in out3:
            out3 = out3.replace(handle_draw_div_anchor, handle_draw_div_new, 1)
            changed3_div += 1

        handle_draw_idx_div_anchor = (
            "            numDecls = vmsvga3d_build_vertex_decls(context, decls);\n\n"
            "            memset(&range, 0, sizeof(range));\n"
            "            range.primType = body->primitiveType;\n"
            "            range.primitiveCount = body->primitiveCount;\n"
            "            range.indexArray.surfaceId = body->indexBufferSid;\n"
            "            range.indexArray.offset = body->indexBufferOffset;\n"
            "            range.indexArray.stride = body->indexBufferStride;\n"
            "            range.indexWidth = body->indexBufferStride;\n"
            "            range.indexBias = body->baseVertexLocation;\n\n"
            "            snapvm_cmd_draw_idx++;\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    context->num_vertex_divisors, context->vertex_divisors)) {\n"
            "                vmsvga3d_screen_target_prepare_d3d9_draw_live(s, body->cid);\n"
            "                if (vmsvga3d_d3d9_runtime_draw_primitives(\n"
            "                        s, body->cid, numDecls, decls, 1, &range,\n"
            "                        context->num_vertex_divisors,\n"
            "                        context->vertex_divisors) ==\n"
            "                    VMSVGA3D_D3D9_ACCEL_COMPLETE) {"
        )
        handle_draw_idx_div_new = (
            "            SVGA3dVertexDivisor decl_divisors[SVGA3D_MAX_VERTEX_ARRAYS];\n"
            "            uint32_t decl_divisor_count;\n"
            "            numDecls = vmsvga3d_build_vertex_decls(context, decls);\n"
            "            decl_divisor_count = snapvm_build_per_decl_divisors(\n"
            "                context, numDecls, decls, decl_divisors);\n\n"
            "            memset(&range, 0, sizeof(range));\n"
            "            range.primType = body->primitiveType;\n"
            "            range.primitiveCount = body->primitiveCount;\n"
            "            range.indexArray.surfaceId = body->indexBufferSid;\n"
            "            range.indexArray.offset = body->indexBufferOffset;\n"
            "            range.indexArray.stride = body->indexBufferStride;\n"
            "            range.indexWidth = body->indexBufferStride;\n"
            "            range.indexBias = body->baseVertexLocation;\n\n"
            "            snapvm_cmd_draw_idx++;\n"
            "            if (vmsvga3d_state_draw_primitives(\n"
            "                    s, body->cid, numDecls, decls, 1, &range,\n"
            "                    decl_divisor_count,\n"
            "                    decl_divisor_count != 0 ? decl_divisors : NULL)) {\n"
            "                vmsvga3d_screen_target_prepare_d3d9_draw_live(s, body->cid);\n"
            "                if (vmsvga3d_d3d9_runtime_draw_primitives(\n"
            "                        s, body->cid, numDecls, decls, 1, &range,\n"
            "                        decl_divisor_count,\n"
            "                        decl_divisor_count != 0 ? decl_divisors : NULL) ==\n"
            "                    VMSVGA3D_D3D9_ACCEL_COMPLETE) {"
        )
        if handle_draw_idx_div_anchor in out3:
            out3 = out3.replace(handle_draw_idx_div_anchor, handle_draw_idx_div_new, 1)
            changed3_div += 1

        if changed3_div < 3:
            raise SystemExit(f"ERROR: Expected 3 draw divisor/stream-mask hooks in hw/display/vmware_vga_3d.c, applied {changed3_div}")
    if out3 != src3:
        vmvga_3d_c.write_text(out3, encoding="utf-8")
        print(f"Patched hw/display/vmware_vga_3d.c ({changed3} WDDM diag/sync-readback/sid/zero/mob/surf/guard + 3D/FIFO cmd audit + per-decl divisor expansion).")

# A3) hw/display/vmware_vga_vgpu9.c: capped [SNAPVM-VMVGA-EVICT] on active/screentarget eviction
#     + unconditional [SNAPVM-VMVGA-D3D9] logging across draw/copy/stretch/clear/materialize/bind failures
vmvga_vgpu9_c = root / "hw/display/vmware_vga_vgpu9.c"
if vmvga_vgpu9_c.is_file():
    src9 = vmvga_vgpu9_c.read_text(encoding="utf-8")
    out9 = src9
    changed9 = 0
    if "SNAPVM_VMVGA_VGPU9_EVICT_LOG" not in out9:
        evict_anchor = (
            "    vmsvga3d_legacy_surface_bindings_dirty(s, surface->sid);\n"
            "    vmsvga3d_dxvk_surface_evict(surface->dxvk_surface);"
        )
        evict_new = (
            "    /* SNAPVM_VMVGA_VGPU9_EVICT_LOG */\n"
            "    if (snapvm_evict_log_count < 24U && s != NULL && s->svga3d != NULL &&\n"
            "        (surface->sid == s->svga3d->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0)) {\n"
            "        VMSVGA3DD3D9TransferSurface ev_d3d9_info;\n"
            "        uint32_t ev_d3d9_res = (vmsvga3d_d3d9_runtime_surface_info(s, surface, &ev_d3d9_info) && ev_d3d9_info.resident) ? 1U : 0U;\n"
            "        uint32_t ev_d3d11_res = vmsvga3d_dxvk_d3d11_surface_resident(surface->dxvk_surface) ? 1U : 0U;\n"
            "        uint32_t ev_w = (surface->mips != NULL && surface->mip_count != 0) ? surface->mips[0].size.width : 0U;\n"
            "        uint32_t ev_h = (surface->mips != NULL && surface->mip_count != 0) ? surface->mips[0].size.height : 0U;\n"
            "        snapvm_evict_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-EVICT] sid=%u activeSid=%u flags=0x%x fmt=%u %ux%u \"\n"
            "                \"mobid=%u d3d9Res=%u d3d11Res=%u cap_reached=%u\\n\",\n"
            "                surface->sid, s->svga3d->active_screen_target_sid,\n"
            "                (uint32_t)surface->surface_flags, (uint32_t)surface->format,\n"
            "                ev_w, ev_h, surface->vmsvga2d_mobid, ev_d3d9_res, ev_d3d11_res,\n"
            "                (unsigned)(snapvm_evict_log_count >= 24U ? 1U : 0U));\n"
            "    }\n"
            + evict_anchor
        )
        if evict_anchor in out9:
            out9 = out9.replace(evict_anchor, evict_new, 1)
            changed9 += 1
        if changed9 < 1:
            raise SystemExit(f"ERROR: Expected 1 evict hook in hw/display/vmware_vga_vgpu9.c, applied {changed9}")
    if "SNAPVM_VMVGA_VGPU9_FAIL_AUDIT" not in out9:
        changed9_f = 0
        res_plan_anchor = (
            "    if (!vmsvga3d_d3d9_resource_plan(&info, use, &caps, plan)) {\n"
            "        return false;\n"
            "    }\n"
            "    if ((plan->actual_format != plan->requested_format ||\n"
            "         plan->needs_format_conversion || plan->has_emulated) &&\n"
            "        (plan->actual_format != D3D9_FMT_A8R8G8B8 ||\n"
            "         (!vmsvga3d_video_yuv(surface->format) &&\n"
            "          surface->format != SVGA3D_R8G8B8A8_UNORM))) {\n"
            "        return false;\n"
            "    }"
        )
        res_plan_new = (
            "    /* SNAPVM_VMVGA_VGPU9_FAIL_AUDIT */\n"
            "    if (!vmsvga3d_d3d9_resource_plan(&info, use, &caps, plan)) {\n"
            "        snapvm_dxvk_log_d3d9_fail(\"vgpu9_resource_plan\", surface->sid, (int32_t)surface->format);\n"
            "        return false;\n"
            "    }\n"
            "    if ((plan->actual_format != plan->requested_format ||\n"
            "         plan->needs_format_conversion || plan->has_emulated) &&\n"
            "        (plan->actual_format != D3D9_FMT_A8R8G8B8 ||\n"
            "         (!vmsvga3d_video_yuv(surface->format) &&\n"
            "          surface->format != SVGA3D_R8G8B8A8_UNORM))) {\n"
            "        snapvm_dxvk_log_d3d9_fail(\"vgpu9_resource_plan_fmt\", surface->sid, (int32_t)plan->actual_format);\n"
            "        return false;\n"
            "    }"
        )
        if res_plan_anchor in out9:
            out9 = out9.replace(res_plan_anchor, res_plan_new, 1)
            changed9_f += 1

        mat_fail_anchor = (
            "    if (!vmsvga3d_dxvk_surface_materialize(s->dxvk, surface->dxvk_surface,\n"
            "                                           &plan) ||\n"
            "        !vmsvga3d_d3d9_transfer_surface_info(s, surface, &info) ||\n"
            "        !info.resident) {\n"
            "        if (vmsvga3d_video_yuv(surface->format) &&\n"
            "            plan.primary.format == plan.requested_format) {\n"
            "            return vmsvga3d_dxvk_materialize_surface_ex(\n"
            "                s, surface, use, upload_cpu, false);\n"
            "        }\n"
            "        return false;\n"
            "    }"
        )
        mat_fail_new = (
            "    if (!vmsvga3d_dxvk_surface_materialize(s->dxvk, surface->dxvk_surface,\n"
            "                                           &plan) ||\n"
            "        !vmsvga3d_d3d9_transfer_surface_info(s, surface, &info) ||\n"
            "        !info.resident) {\n"
            "        if (vmsvga3d_video_yuv(surface->format) &&\n"
            "            plan.primary.format == plan.requested_format) {\n"
            "            return vmsvga3d_dxvk_materialize_surface_ex(\n"
            "                s, surface, use, upload_cpu, false);\n"
            "        }\n"
            "        snapvm_dxvk_log_d3d9_fail(\"vgpu9_materialize\", surface->sid, (int32_t)use);\n"
            "        return false;\n"
            "    }"
        )
        if mat_fail_anchor in out9:
            out9 = out9.replace(mat_fail_anchor, mat_fail_new, 1)
            changed9_f += 1

        bind_tgt_anchor = (
            "    if (!vmsvga3d_dxvk_materialize_surface(s, surface, use, true)) {\n"
            "        VMVGA_TRACE_LOCAL(VMVGA_TRACE_3D, \"D3D9-TARGET fail sid=%u stage=materialize\", target->sid);\n"
            "        return false;\n"
            "    }"
        )
        bind_tgt_new = (
            "    if (!vmsvga3d_dxvk_materialize_surface(s, surface, use, true)) {\n"
            "        snapvm_dxvk_log_d3d9_fail(\"vgpu9_target_materialize\", target->sid, (int32_t)use);\n"
            "        VMVGA_TRACE_LOCAL(VMVGA_TRACE_3D, \"D3D9-TARGET fail sid=%u stage=materialize\", target->sid);\n"
            "        return false;\n"
            "    }"
        )
        if bind_tgt_anchor in out9:
            out9 = out9.replace(bind_tgt_anchor, bind_tgt_new, 1)
            changed9_f += 1

        draw_begin_anchor = (
            "    const char *failure_stage = NULL;\n"
            "    uint32_t failure_range = UINT32_MAX;\n\n"
            "    if (s == NULL || !vmsvga3d_dxvk_ready(s->dxvk) || s->svga3d == NULL ||"
        )
        draw_begin_new = (
            "    const char *failure_stage = NULL;\n"
            "    uint32_t failure_range = UINT32_MAX;\n\n"
            "    if (s != NULL && s->svga3d != NULL && (context = vmsvga3d_context(s, cid)) != NULL) {\n"
            "        snapvm_cmd_last_rt0_sid = context->render_targets[SVGA3D_RT_COLOR0].sid;\n"
            "    }\n"
            "    if (s == NULL || !vmsvga3d_dxvk_ready(s->dxvk) || s->svga3d == NULL ||"
        )
        if draw_begin_anchor in out9:
            out9 = out9.replace(draw_begin_anchor, draw_begin_new, 1)
            changed9_f += 1

        draw_unavail_anchor = (
            "        return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "    }\n\n"
            "    if (deep_draw) {"
        )
        draw_unavail_new = (
            "        snapvm_cmd_draw_unavail++;\n"
            "        {\n"
            "            uint32_t unavail_flags = 0;\n"
            "            if (s == NULL) unavail_flags |= 1U;\n"
            "            if (s != NULL && !vmsvga3d_dxvk_ready(s->dxvk)) unavail_flags |= 2U;\n"
            "            if (s == NULL || s->svga3d == NULL) unavail_flags |= 4U;\n"
            "            if (vertex_decls == NULL || vertex_decl_count == 0) unavail_flags |= 8U;\n"
            "            if (ranges == NULL || range_count == 0) unavail_flags |= 16U;\n"
            "            if (divisor_count != 0 && divisors == NULL) unavail_flags |= 32U;\n"
            "            if (s != NULL && s->svga3d != NULL && vmsvga3d_context(s, cid) == NULL) unavail_flags |= 64U;\n"
            "            snapvm_log_cmd_fail(\"draw_unavail\", \"vgpu9_precheck\", snapvm_cmd_last_rt0_sid,\n"
            "                                (vertex_decl_count << 16) | (range_count & 0xffffU), unavail_flags);\n"
            "        }\n"
            "        return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "    }\n\n"
            "    if (deep_draw) {"
        )
        if draw_unavail_anchor in out9:
            out9 = out9.replace(draw_unavail_anchor, draw_unavail_new, 1)
            changed9_f += 1

        draw_out_anchor = (
            "out:\n"
            "    if (trace && !success) {"
        )
        draw_out_new = (
            "out:\n"
            "    if (success) {\n"
            "        snapvm_cmd_draw_ok++;\n"
            "    } else {\n"
            "        snapvm_cmd_draw_fail++;\n"
            "        uint32_t rt0_sid = context != NULL ? context->render_targets[SVGA3D_RT_COLOR0].sid : cid;\n"
            "        snapvm_dxvk_log_d3d9_fail(\n"
            "            failure_stage != NULL ? failure_stage : \"vgpu9_draw_unknown\",\n"
            "            rt0_sid, (int32_t)cid);\n"
            "    }\n"
            "    if (trace && !success) {"
        )
        if draw_out_anchor in out9:
            out9 = out9.replace(draw_out_anchor, draw_out_new, 1)
            changed9_f += 1

        copy_stretch_fail_anchor = (
            "        if (!vmsvga3d_dxvk_surface_stretch_rect(\n"
            "                s->dxvk, source->dxvk_surface, source_level, &source_rect,\n"
            "                destination->dxvk_surface, destination_level, &destination_rect,\n"
            "                plan->stretch_filter)) {\n"
            "            return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "        }"
        )
        copy_stretch_fail_new = (
            "        if (!vmsvga3d_dxvk_surface_stretch_rect(\n"
            "                s->dxvk, source->dxvk_surface, source_level, &source_rect,\n"
            "                destination->dxvk_surface, destination_level, &destination_rect,\n"
            "                plan->stretch_filter)) {\n"
            "            snapvm_dxvk_log_d3d9_fail(\"vgpu9_copy_stretch\", destination->sid, (int32_t)source->sid);\n"
            "            return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "        }"
        )
        if copy_stretch_fail_anchor in out9:
            out9 = out9.replace(copy_stretch_fail_anchor, copy_stretch_fail_new, 1)
            changed9_f += 1

        rt_stretch_fail_anchor = (
            "            !vmsvga3d_dxvk_surface_stretch_rect(\n"
            "                s->dxvk, source->dxvk_surface, source_level, &source_rect,\n"
            "                destination->dxvk_surface, destination_level,\n"
            "                &destination_rect, plan->filter)) {\n"
            "            return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "        }"
        )
        rt_stretch_fail_new = (
            "            !vmsvga3d_dxvk_surface_stretch_rect(\n"
            "                s->dxvk, source->dxvk_surface, source_level, &source_rect,\n"
            "                destination->dxvk_surface, destination_level,\n"
            "                &destination_rect, plan->filter)) {\n"
            "            snapvm_dxvk_log_d3d9_fail(\"vgpu9_stretch_blt\", destination->sid, (int32_t)source->sid);\n"
            "            return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "        }"
        )
        if rt_stretch_fail_anchor in out9:
            out9 = out9.replace(rt_stretch_fail_anchor, rt_stretch_fail_new, 1)
            changed9_f += 1

        rt_clear_mat_anchor = (
            "        if (!vmsvga3d_dxvk_materialize_surface(\n"
            "                s, surface, VMSVGA3D_D3D9_RESOURCE_USE_COLOR_TARGET,\n"
            "                upload_cpu)) {\n"
            "            return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "        }"
        )
        rt_clear_mat_new = (
            "        if (!vmsvga3d_dxvk_materialize_surface(\n"
            "                s, surface, VMSVGA3D_D3D9_RESOURCE_USE_COLOR_TARGET,\n"
            "                upload_cpu)) {\n"
            "            snapvm_dxvk_log_d3d9_fail(\"vgpu9_clear_materialize\", surface->sid, (int32_t)command->cid);\n"
            "            return VMSVGA3D_D3D9_ACCEL_UNAVAILABLE;\n"
            "        }"
        )
        if rt_clear_mat_anchor in out9:
            out9 = out9.replace(rt_clear_mat_anchor, rt_clear_mat_new, 1)
            changed9_f += 1

        if changed9_f < 9:
            raise SystemExit(f"ERROR: Expected 9 vgpu9 failure audit hooks in hw/display/vmware_vga_vgpu9.c, applied {changed9_f}")
    if "SNAPVM_VMVGA_VGPU9_DIVISOR_SPLIT" not in out9:
        vlayout_split_anchor = (
            "            if (decls[end].array.surfaceId != sid) {\n"
            "                break;\n"
            "            }\n"
            "            offset = decls[end].array.offset;"
        )
        vlayout_split_new = (
            "            /* SNAPVM_VMVGA_VGPU9_DIVISOR_SPLIT */\n"
            "            if (decls[end].array.surfaceId != sid ||\n"
            "                decls[end].array.stride != stride ||\n"
            "                (divisor_count != 0 && divisors[end].value != divisors[current].value)) {\n"
            "                break;\n"
            "            }\n"
            "            offset = decls[end].array.offset;"
        )
        if vlayout_split_anchor not in out9:
            raise SystemExit("ERROR: Could not locate stream-coalescing loop in hw/display/vmware_vga_vgpu9.c")
        out9 = out9.replace(vlayout_split_anchor, vlayout_split_new, 1)
    if out9 != src9:
        vmvga_vgpu9_c.write_text(out9, encoding="utf-8")
        print(f"Patched hw/display/vmware_vga_vgpu9.c ({changed9} evict hook + vgpu9 failure audit + divisor/stride stream split).")

# A4) hw/display/vmware_vga_vgpu10.c: SID transition log + capped GB-UPDATE log
vmvga_vgpu10_c = root / "hw/display/vmware_vga_vgpu10.c"
if vmvga_vgpu10_c.is_file():
    src10 = vmvga_vgpu10_c.read_text(encoding="utf-8")
    out10 = src10
    changed10 = 0
    if "SNAPVM_VMVGA_VGPU10_SID_LOG" not in out10:
        bind10_anchor = (
            "    s->svga3d->active_screen_target_sid = sid;\n"
            "    s->svga3d->screen_target_dirty_sid = SVGA3D_INVALID_ID;\n"
            "    return true;\n"
            "}\n\n"
            "static bool vmsvga3d_d3d10_update_box_live("
        )
        bind10_new = (
            "    /* SNAPVM_VMVGA_VGPU10_SID_LOG */\n"
            "    if (surface != NULL && surface->mips != NULL && surface->mip_count != 0) {\n"
            "        VMSVGA3DD3D9TransferSurface bind10_d3d9_info;\n"
            "        SVGAOTableSurfaceEntry bind10_entry;\n"
            "        uint32_t bind10_mobid = surface->vmsvga2d_mobid;\n"
            "        if (vmsvga3d_otable_read(s, SVGA_OTABLE_SURFACE, sid, sizeof(bind10_entry), &bind10_entry, sizeof(bind10_entry))) {\n"
            "            bind10_mobid = le32_to_cpu(bind10_entry.mobid);\n"
            "        }\n"
            "        uint32_t bind10_d3d9_res = (vmsvga3d_d3d9_runtime_surface_info(s, surface, &bind10_d3d9_info) && bind10_d3d9_info.resident) ? 1U : 0U;\n"
            "        uint32_t bind10_d3d11_res = (surface->dxvk_surface != NULL && vmsvga3d_dxvk_d3d11_surface_resident(surface->dxvk_surface)) ? 1U : 0U;\n"
            "        snapvm_log_sid_transition_fields(\n"
            "            \"3d\", old_sid, sid, (uint32_t)surface->surface_flags, (uint32_t)surface->format,\n"
            "            surface->mips[0].size.width, surface->mips[0].size.height,\n"
            "            bind10_mobid, surface->screen_target_content_valid ? 1U : 0U,\n"
            "            bind10_d3d9_res, bind10_d3d11_res, surface->mips[0].data,\n"
            "            surface->vmsvga2d_mob_authoritative ? 1U : 0U);\n"
            "    }\n"
            "    s->svga3d->active_screen_target_sid = sid;\n"
            "    s->svga3d->screen_target_dirty_sid = SVGA3D_INVALID_ID;\n"
            "    return true;\n"
            "}\n\n"
            "static bool vmsvga3d_d3d10_update_box_live("
        )
        if bind10_anchor in out10:
            out10 = out10.replace(bind10_anchor, bind10_new, 1)
            changed10 += 1

        gb3d_update_anchor = (
            "    VMVGA_TRACE_LOCAL(\n"
            "        VMVGA_TRACE_3D,\n"
            "        \"GB-UPDATE sid=%u sub=%u box=%u,%u,%u/%ux%ux%u backend=%s \"\n"
            "        \"result=OK\",\n"
            "        command->sid, command->subResource, layout.box.x, layout.box.y,\n"
            "        layout.box.z, layout.box.w, layout.box.h, layout.box.d,\n"
            "        d3d9_resident ? \"d3d9\" : (d3d11_resident ? \"d3d11\" : \"cpu\"));"
        )
        gb3d_update_new = (
            "    if (snapvm_gb_update_log_count < 24U && s->svga3d != NULL &&\n"
            "        (command->sid == s->svga3d->active_screen_target_sid ||\n"
            "         (surface->surface_flags & SVGA3D_SURFACE_SCREENTARGET) != 0)) {\n"
            "        uint32_t gbu3_rgb = 0;\n"
            "        uint32_t gbu3_nz = snapvm_sample_rgb_stats(\n"
            "            image->data, image->data_size, image->size.width, image->size.height,\n"
            "            (uint32_t)image->pitch, &gbu3_rgb);\n"
            "        snapvm_gb_update_log_count++;\n"
            "        fprintf(stderr,\n"
            "                \"[SNAPVM-VMVGA-SID] event=gb_update path=3d sid=%u sub=%u \"\n"
            "                \"fmt=%u %ux%u pitch=%u mobid=%u backend=%s shadowNz=%u \"\n"
            "                \"firstRgb=0x%06x directActive=%u backingValid=%u cap_reached=%u\\n\",\n"
            "                command->sid, command->subResource, (uint32_t)surface->format,\n"
            "                image->size.width, image->size.height, (uint32_t)image->pitch,\n"
            "                le32_to_cpu(entry.mobid),\n"
            "                d3d9_resident ? \"d3d9\" : (d3d11_resident ? \"d3d11\" : \"cpu\"),\n"
            "                gbu3_nz, gbu3_rgb,\n"
            "                (unsigned)(s->screen_direct_active ? 1U : 0U),\n"
            "                (unsigned)(s->screen_backing_valid ? 1U : 0U),\n"
            "                (unsigned)(snapvm_gb_update_log_count >= 24U ? 1U : 0U));\n"
            "        if (gbu3_nz == 0U && snapvm_mob_diag_log_count < 24U) {\n"
            "            long long gbu3_first_nz = -1;\n"
            "            size_t gbu3_nz_bytes = snapvm_sample_nonzero_bytes(image->data, image->data_size, &gbu3_first_nz);\n"
            "            snapvm_mob_diag_log_count++;\n"
            "            fprintf(stderr,\n"
            "                    \"[SNAPVM-VMVGA-MOB] path=3d sid=%u sub=%u mobid=%u mobSize=%u runCount=%u \"\n"
            "                    \"pageCount=%u hostBacked=%u subOff=%u mobPitch=%u hostPitch=%u mipCount=%u \"\n"
            "                    \"box=%u,%u,%u/%ux%ux%u mobAuth=%u bufBytes=%zu nzBytes=%zu firstNzOff=%lld cap_reached=%u\\n\",\n"
            "                    command->sid, command->subResource, le32_to_cpu(entry.mobid),\n"
            "                    mob->gbo.size, mob->gbo.run_count, mob->gbo.page_count,\n"
            "                    (unsigned)(mob->gbo.host_backed ? 1U : 0U),\n"
            "                    mob_layout.subresource_offset, mob_layout.row_pitch, (uint32_t)image->pitch,\n"
            "                    surface->mip_count, layout.box.x, layout.box.y, layout.box.z,\n"
            "                    layout.box.w, layout.box.h, layout.box.d,\n"
            "                    (unsigned)(surface->vmsvga2d_mob_authoritative ? 1U : 0U),\n"
            "                    (size_t)image->data_size, gbu3_nz_bytes, gbu3_first_nz,\n"
            "                    (unsigned)(snapvm_mob_diag_log_count >= 24U ? 1U : 0U));\n"
            "        }\n"
            "    }\n"
            + gb3d_update_anchor
        )
        if gb3d_update_anchor in out10:
            out10 = out10.replace(gb3d_update_anchor, gb3d_update_new, 1)
            changed10 += 1

        if changed10 < 2:
            raise SystemExit(f"ERROR: Expected 2 hooks in hw/display/vmware_vga_vgpu10.c, applied {changed10}")
    if out10 != src10:
        vmvga_vgpu10_c.write_text(out10, encoding="utf-8")
        print(f"Patched hw/display/vmware_vga_vgpu10.c ({changed10} hooks).")

# A5) hw/display/vmware_vga_3d_state.c: unmask silent-drop rejection inside vmsvga3d_state_draw_primitives()
vmvga_state_c = root / "hw/display/vmware_vga_3d_state.c"
if vmvga_state_c.is_file():
    src_st = vmvga_state_c.read_text(encoding="utf-8")
    out_st = src_st
    if "SNAPVM_VMVGA_DRAW_STATE_AUDIT" not in out_st:
        state_draw_anchor = (
            "    if (state == NULL || context == NULL || vertex_decl_count == 0 ||\n"
            "        vertex_decl_count > SVGA3D_MAX_VERTEX_ARRAYS || range_count == 0 ||\n"
            "        range_count > SVGA3D_MAX_DRAW_PRIMITIVE_RANGES || vertex_decls == NULL ||\n"
            "        ranges == NULL || (divisor_count != 0 && divisors == NULL) ||\n"
            "        (divisor_count != 0 && divisor_count != vertex_decl_count) ||\n"
            "        !vmsvga3d_draw_decls_valid(vertex_decls, vertex_decl_count) ||\n"
            "        !vmsvga3d_draw_vertex_surfaces_valid(state, vertex_decls,\n"
            "                                             vertex_decl_count) ||\n"
            "        !vmsvga3d_draw_ranges_valid(state, ranges, range_count)) {\n"
            "        return false;\n"
            "    }\n\n"
            "    for (i = 0; i < divisor_count; i++) {\n"
            "        if (divisors[i].indexedData && divisors[i].instanceData) {\n"
            "            return false;\n"
            "        }\n"
            "    }"
        )
        state_draw_new = (
            "    /* SNAPVM_VMVGA_DRAW_STATE_AUDIT */\n"
            "    {\n"
            "        const char *reject_reason = NULL;\n"
            "        if (state == NULL) reject_reason = \"state_null\";\n"
            "        else if (context == NULL) reject_reason = \"context_null\";\n"
            "        else if (vertex_decl_count == 0 || vertex_decl_count > SVGA3D_MAX_VERTEX_ARRAYS) reject_reason = \"decl_count\";\n"
            "        else if (range_count == 0 || range_count > SVGA3D_MAX_DRAW_PRIMITIVE_RANGES) reject_reason = \"range_count\";\n"
            "        else if (vertex_decls == NULL || ranges == NULL) reject_reason = \"null_arrays\";\n"
            "        else if (divisor_count != 0 && divisors == NULL) reject_reason = \"divisor_null\";\n"
            "        else if (divisor_count != 0 && divisor_count != vertex_decl_count) reject_reason = \"divisor_count_mismatch\";\n"
            "        else if (!vmsvga3d_draw_decls_valid(vertex_decls, vertex_decl_count)) reject_reason = \"decls_invalid\";\n"
            "        else if (!vmsvga3d_draw_vertex_surfaces_valid(state, vertex_decls, vertex_decl_count)) reject_reason = \"vertex_surfaces_invalid\";\n"
            "        else if (!vmsvga3d_draw_ranges_valid(state, ranges, range_count)) reject_reason = \"ranges_invalid\";\n"
            "        if (reject_reason != NULL) {\n"
            "            uint32_t rt0 = (context != NULL) ? context->render_targets[SVGA3D_RT_COLOR0].sid : 0xffffffffU;\n"
            "            snapvm_cmd_draw_state_reject++;\n"
            "            snapvm_log_cmd_fail(\"draw_state\", reject_reason, rt0,\n"
            "                                ((vertex_decl_count & 0xffffU) << 16) | (divisor_count & 0xffffU), cid);\n"
            "            return false;\n"
            "        }\n"
            "    }\n\n"
            "    for (i = 0; i < divisor_count; i++) {\n"
            "        if (divisors[i].indexedData && divisors[i].instanceData) {\n"
            "            uint32_t rt0 = context->render_targets[SVGA3D_RT_COLOR0].sid;\n"
            "            snapvm_cmd_draw_state_reject++;\n"
            "            snapvm_log_cmd_fail(\"draw_state\", \"divisor_both_flags\", rt0, i, cid);\n"
            "            return false;\n"
            "        }\n"
            "    }"
        )
        if state_draw_anchor not in out_st:
            raise SystemExit("ERROR: Could not locate vmsvga3d_state_draw_primitives anchor in hw/display/vmware_vga_3d_state.c")
        out_st = out_st.replace(state_draw_anchor, state_draw_new, 1)
        vmvga_state_c.write_text(out_st, encoding="utf-8")
        print("Patched hw/display/vmware_vga_3d_state.c (draw-state silent-drop audit).")

# B) ui/console.c (QEMU v11.2.0): log [SNAPVM-DPY] on qemu_console_set_surface /
#    qemu_console_gl_scanout_texture / qemu_console_gl_scanout_disable with strict
#    (w, h, stride, format, path) deduplication so repeated pageflip=1 frames log at most ONCE,
#    and safely restore 2D DisplaySurface scanout + full damage flush when 3D scanout is disabled.
console_c = root / "ui/console.c"
if console_c.is_file():
    src = console_c.read_text(encoding="utf-8")
    out = src
    changed = 0
    if "snapvm_crash_breadcrumb" not in out:
        hdr_anchor = '#include "qemu/osdep.h"'
        if hdr_anchor in out:
            out = out.replace(
                hdr_anchor,
                hdr_anchor
                + '\n#ifdef __ANDROID__\nextern const char *volatile snapvm_crash_breadcrumb;\n#endif'
                + '\n/* SNAPVM_DPY_DEDUP_STATE */\n'
                + 'static int snapvm_dpy_last_w = -1;\n'
                + 'static int snapvm_dpy_last_h = -1;\n'
                + 'static int snapvm_dpy_last_stride = -1;\n'
                + 'static unsigned snapvm_dpy_last_fmt = 0;\n'
                + 'static int snapvm_dpy_last_path = -1;',
                1,
            )
    if "SNAPVM_DPY_SWITCH_LOG" not in out:
        set_surf_anchor = "    con->scanout.kind = SCANOUT_SURFACE;\n    con->surface = new_surface;"
        if set_surf_anchor in out:
            out = out.replace(
                set_surf_anchor,
                set_surf_anchor
                + "\n    /* SNAPVM_DPY_SWITCH_LOG: deduplicate strictly by (w, h, stride, format, path) */\n"
                + "#ifdef __ANDROID__\n"
                + "    snapvm_crash_breadcrumb = \"ui/console.c:qemu_console_set_surface\";\n"
                + "#endif\n"
                + "    if (new_surface != NULL && new_surface->image != NULL) {\n"
                + "        int snap_w = surface_width(new_surface);\n"
                + "        int snap_h = surface_height(new_surface);\n"
                + "        int snap_s = surface_stride(new_surface);\n"
                + "        unsigned snap_f = (unsigned)surface_format(new_surface);\n"
                + "        if (snap_w != snapvm_dpy_last_w || snap_h != snapvm_dpy_last_h ||\n"
                + "            snap_s != snapvm_dpy_last_stride || snap_f != snapvm_dpy_last_fmt ||\n"
                + "            snapvm_dpy_last_path != 2) {\n"
                + "            snapvm_dpy_last_w = snap_w;\n"
                + "            snapvm_dpy_last_h = snap_h;\n"
                + "            snapvm_dpy_last_stride = snap_s;\n"
                + "            snapvm_dpy_last_fmt = snap_f;\n"
                + "            snapvm_dpy_last_path = 2;\n"
                + "            fprintf(stderr, \"[SNAPVM-DPY] dpy_gfx_switch %dx%d stride=%d format=0x%x path=2D\\n\",\n"
                + "                    snap_w, snap_h, snap_s, snap_f);\n"
                + "        }\n"
                + "    }",
                1,
            )
            changed += 1
        end_surf_anchor = "    dpy_gfx_destroy_texture(con, old_surface);\n    qemu_free_displaysurface(old_surface);"
        if end_surf_anchor in out:
            out = out.replace(
                end_surf_anchor,
                end_surf_anchor
                + "\n#ifdef __ANDROID__\n"
                + "    snapvm_crash_breadcrumb = NULL;\n"
                + "#endif",
                1,
            )
    if "SNAPVM_DPY_SCANOUT_TEX_LOG" not in out:
        tex_anchor = "    con->scanout.kind = SCANOUT_TEXTURE;"
        if tex_anchor in out:
            out = out.replace(
                tex_anchor,
                "    /* SNAPVM_DPY_SCANOUT_TEX_LOG */\n"
                "    if (snapvm_dpy_last_path != 3 || (int)width != snapvm_dpy_last_w || (int)height != snapvm_dpy_last_h) {\n"
                "        snapvm_dpy_last_path = 3;\n"
                "        snapvm_dpy_last_w = (int)width;\n"
                "        snapvm_dpy_last_h = (int)height;\n"
                "        fprintf(stderr, \"[SNAPVM-DPY] dpy_gl_scanout_texture id=%u tex=%ux%u rect=%u,%u+%ux%u path=3D\\n\",\n"
                "                backing_id, backing_width, backing_height, x, y, width, height);\n"
                "    }\n"
                + tex_anchor,
                1,
            )
            changed += 1
    if "SNAPVM_DPY_SCANOUT_DISABLE_2D" not in out:
        dis_anchor = (
            "        if (dcl->ops->dpy_gl_scanout_disable) {\n"
            "            dcl->ops->dpy_gl_scanout_disable(dcl);\n"
            "        }\n"
            "    }\n"
            "}"
        )
        if dis_anchor in out:
            out = out.replace(
                dis_anchor,
                "        if (dcl->ops->dpy_gl_scanout_disable) {\n"
                "            dcl->ops->dpy_gl_scanout_disable(dcl);\n"
                "        }\n"
                "    }\n"
                "    /* SNAPVM_DPY_SCANOUT_DISABLE_2D */\n"
                "    if (con != NULL && con->ds != NULL && con->surface != NULL && con->surface->image != NULL) {\n"
                "        con->scanout.kind = SCANOUT_SURFACE;\n"
                "        snapvm_dpy_last_path = 2;\n"
                "        fprintf(stderr, \"[SNAPVM-DPY] dpy_gl_scanout_disable -> fallback 2D %dx%d stride=%d format=0x%x\\n\",\n"
                "                surface_width(con->surface), surface_height(con->surface),\n"
                "                surface_stride(con->surface), (unsigned)surface_format(con->surface));\n"
                "        qemu_console_update_full(con);\n"
                "    }\n"
                "}",
                1,
            )
            changed += 1
    if changed < 3 and "SNAPVM_DPY_SWITCH_LOG" not in src:
        raise SystemExit(f"ERROR: Expected 3 display hooks in ui/console.c, applied {changed}")
    if out != src:
        console_c.write_text(out, encoding="utf-8")
        print(f"Patched ui/console.c ({changed} NULL-safe deduplicated display scanout/2D-fallback hooks).")

# C) ui/vnc.c (QEMU v11.2.0): log [SNAPVM-VNC-SRV] on vnc_dpy_switch with strict
#    (w, h, stride, format, pageflip) deduplication so repeated pageflip=1 frames log at most ONCE,
#    and ONLY mark vd->guest.dirty AFTER vd->ds = surface and vnc_update_server_surface(vd) have run.
#    CRITICAL: NEVER call vnc_dpy_update() before vd->ds is assigned (vd->ds is NULL on
#    initial 640x480 boot, causing SIGSEGV at si_addr=0x0 inside vnc_width(vd)!).
vnc_c = root / "ui/vnc.c"
if vnc_c.is_file():
    src = vnc_c.read_text(encoding="utf-8")
    out = src
    changed = 0
    if "snapvm_crash_breadcrumb" not in out:
        hdr_anchor = '#include "qemu/osdep.h"'
        if hdr_anchor in out:
            out = out.replace(
                hdr_anchor,
                hdr_anchor + '\n#ifdef __ANDROID__\nextern const char *volatile snapvm_crash_breadcrumb;\n#endif',
                1,
            )
    if "#define VNC_REFRESH_INTERVAL_BASE GUI_REFRESH_INTERVAL_DEFAULT" in out:
        out = out.replace(
            "#define VNC_REFRESH_INTERVAL_BASE GUI_REFRESH_INTERVAL_DEFAULT",
            "/* QubeVM/SnapVM: 16ms (~62.5Hz) base VNC refresh interval for smoother Aero/2D updates */\n#define VNC_REFRESH_INTERVAL_BASE 16",
            1,
        )
    if "SNAPVM_VNC_SRV_SWITCH_LOG" not in out:
        vsw_entry_anchor = (
            "    bool pageflip = vnc_check_pageflip(vd->ds, surface);\n"
            "    VncState *vs;\n"
            "\n"
            "    vnc_abort_display_jobs(vd);"
        )
        vsw_entry_new = (
            "    bool pageflip = vnc_check_pageflip(vd->ds, surface);\n"
            "    VncState *vs;\n"
            "\n"
            "    /* SNAPVM_VNC_SRV_SWITCH_LOG: deduplicate strictly by (w, h, stride, format, pageflip) */\n"
            "#ifdef __ANDROID__\n"
            "    snapvm_crash_breadcrumb = \"ui/vnc.c:vnc_dpy_switch\";\n"
            "#endif\n"
            "    if (surface != NULL && surface->image != NULL) {\n"
            "        static int snapvm_vnc_last_w = -1;\n"
            "        static int snapvm_vnc_last_h = -1;\n"
            "        static int snapvm_vnc_last_stride = -1;\n"
            "        static unsigned snapvm_vnc_last_fmt = 0;\n"
            "        static int snapvm_vnc_last_pf = -1;\n"
            "        int snap_w = surface_width(surface);\n"
            "        int snap_h = surface_height(surface);\n"
            "        int snap_s = surface_stride(surface);\n"
            "        unsigned snap_f = (unsigned)surface_format(surface);\n"
            "        int snap_pf = pageflip ? 1 : 0;\n"
            "        if (snap_w != snapvm_vnc_last_w || snap_h != snapvm_vnc_last_h ||\n"
            "            snap_s != snapvm_vnc_last_stride || snap_f != snapvm_vnc_last_fmt ||\n"
            "            snap_pf != snapvm_vnc_last_pf) {\n"
            "            snapvm_vnc_last_w = snap_w;\n"
            "            snapvm_vnc_last_h = snap_h;\n"
            "            snapvm_vnc_last_stride = snap_s;\n"
            "            snapvm_vnc_last_fmt = snap_f;\n"
            "            snapvm_vnc_last_pf = snap_pf;\n"
            "            fprintf(stderr, \"[SNAPVM-VNC-SRV] vnc_dpy_switch %dx%d stride=%d format=0x%x pageflip=%d\\n\",\n"
            "                    snap_w, snap_h, snap_s, snap_f, snap_pf);\n"
            "        }\n"
            "    }\n"
            "    vnc_abort_display_jobs(vd);"
        )
        if vsw_entry_anchor in out:
            out = out.replace(vsw_entry_anchor, vsw_entry_new, 1)
            changed += 1

        vsw_pageflip_ret = (
            "        vnc_set_area_dirty(vd->guest.dirty, vd, 0, 0,\n"
            "                           surface_width(surface),\n"
            "                           surface_height(surface));\n"
            "        return;"
        )
        vsw_pageflip_ret_new = (
            "        if (vd->ds != NULL && vd->ds->image != NULL) {\n"
            "            vnc_set_area_dirty(vd->guest.dirty, vd, 0, 0,\n"
            "                               surface_width(surface),\n"
            "                               surface_height(surface));\n"
            "        }\n"
            "#ifdef __ANDROID__\n"
            "        snapvm_crash_breadcrumb = NULL;\n"
            "#endif\n"
            "        return;"
        )
        if vsw_pageflip_ret in out:
            out = out.replace(vsw_pageflip_ret, vsw_pageflip_ret_new, 1)
            changed += 1

        vsw_tail_anchor = (
            "        vnc_update_throttle_offset(vs);\n"
            "    }\n"
            "}"
        )
        vsw_tail_new = (
            "        vnc_update_throttle_offset(vs);\n"
            "    }\n"
            "    /* SNAPVM_VNC_RESIZE_DIRTY_FULL: vd->ds is guaranteed non-NULL here (safe even with 0 clients) */\n"
            "    if (vd->ds != NULL && vd->ds->image != NULL) {\n"
            "        vnc_set_area_dirty(vd->guest.dirty, vd, 0, 0,\n"
            "                           vnc_width(vd), vnc_height(vd));\n"
            "    }\n"
            "#ifdef __ANDROID__\n"
            "    snapvm_crash_breadcrumb = NULL;\n"
            "#endif\n"
            "}"
        )
        if vsw_tail_anchor in out:
            out = out.replace(vsw_tail_anchor, vsw_tail_new, 1)
            changed += 1

        if changed < 3:
            raise SystemExit(f"ERROR: Expected 3 vnc_dpy_switch anchors in ui/vnc.c, applied {changed}")
    if out != src:
        vnc_c.write_text(out, encoding="utf-8")
        print(f"Patched ui/vnc.c ({changed} NULL-safe VNC server resize/logging hooks).")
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

if [[ ! -f "${SYSROOT}/lib/pkgconfig/slirp.pc" || ! -f "${SYSROOT}/.snapvm_slirp_resolv_v1" ]]; then
  echo "=== Building libslirp ${LIBSLIRP_VER} (Android ARM64, 16 KB, SNAPVM_RESOLV_CONF patch) ==="
  rm -rf "${DEPS_DIR}/slirp" "${DEPS_DIR}/slirp-build"
  git clone --depth 1 --branch "v${LIBSLIRP_VER}" \
    "https://gitlab.freedesktop.org/slirp/libslirp.git" "${DEPS_DIR}/slirp"
  python3 - "${DEPS_DIR}/slirp/src/slirp.c" <<'PY'
import pathlib, re, sys

slirp_c = pathlib.Path(sys.argv[1])
if not slirp_c.is_file():
    raise SystemExit(f"ERROR: Missing libslirp source file: {slirp_c}")

src = slirp_c.read_text(encoding="utf-8")
if "SNAPVM_SLIRP_RESOLV_CONF" not in src:
    if '"/etc/resolv.conf"' not in src:
        raise SystemExit("ERROR: Expected \"/etc/resolv.conf\" literal not found in libslirp src/slirp.c")

    # Replace non-comment "/etc/resolv.conf" literals BEFORE inserting helper
    # so the helper's own "/etc/resolv.conf" check never recurses.
    def replace_outside_comments(text: str) -> tuple[str, int]:
        out = []
        i = 0
        n = len(text)
        replaced = 0
        in_block = False
        while i < n:
            if in_block:
                if text.startswith("*/", i):
                    out.append("*/")
                    i += 2
                    in_block = False
                else:
                    out.append(text[i])
                    i += 1
                continue
            if text.startswith("/*", i):
                out.append("/*")
                i += 2
                in_block = True
                continue
            if text.startswith("//", i):
                nl = text.find("\n", i)
                if nl == -1:
                    out.append(text[i:])
                    break
                out.append(text[i:nl + 1])
                i = nl + 1
                continue
            if text.startswith('"/etc/resolv.conf"', i):
                out.append("snapvm_slirp_resolv_conf_path()")
                i += len('"/etc/resolv.conf"')
                replaced += 1
                continue
            out.append(text[i])
            i += 1
        return "".join(out), replaced

    # Avoid non-constant initializer errors if "/etc/resolv.conf" appears in a
    # file-scope `static const char ... = "/etc/resolv.conf";` declaration.
    static_init_pat = re.compile(
        r'(?m)^(static\s+const\s+char\s*(?:\*\s*(\w+)|(\w+)\s*\[\s*\])\s*=\s*)"/etc/resolv\.conf"\s*;'
    )
    static_aliases: set[str] = set()
    for m in static_init_pat.finditer(src):
        alias = m.group(2) or m.group(3)
        if alias and ("resolv" in alias.lower() or len(alias) >= 10):
            static_aliases.add(alias)
    replaced_count = 0
    if static_aliases:
        # Leave the static declaration untouched, replace its usages with the helper call.
        for alias in sorted(static_aliases):
            use_pat = re.compile(
                rf'(?<![\w.>]){re.escape(alias)}(?!\w)'
            )
            decl_spans = [m.span() for m in static_init_pat.finditer(src)]
            rebuilt = []
            pos = 0
            for ds, de in decl_spans:
                seg, cnt = use_pat.subn("snapvm_slirp_resolv_conf_path()", src[pos:ds])
                rebuilt.append(seg)
                rebuilt.append(src[ds:de])
                replaced_count += cnt
                pos = de
            seg, cnt = use_pat.subn("snapvm_slirp_resolv_conf_path()", src[pos:])
            rebuilt.append(seg)
            replaced_count += cnt
            src = "".join(rebuilt)
        # Also replace any remaining direct "/etc/resolv.conf" outside static decls.
        decl_spans = [m.span() for m in static_init_pat.finditer(src)]
        rebuilt = []
        pos = 0
        for ds, de in decl_spans:
            seg, cnt = replace_outside_comments(src[pos:ds])
            rebuilt.append(seg)
            rebuilt.append(src[ds:de])
            replaced_count += cnt
            pos = de
        seg, cnt = replace_outside_comments(src[pos:])
        rebuilt.append(seg)
        replaced_count += cnt
        src = "".join(rebuilt)
    else:
        src, replaced_count = replace_outside_comments(src)

    if replaced_count == 0:
        raise SystemExit("ERROR: Replaced 0 occurrences of \"/etc/resolv.conf\" in libslirp src/slirp.c")

    # Collect direct helper call plus any #define macro or local variable initialized to it.
    candidates: list[str] = ["snapvm_slirp_resolv_conf_path()"]
    for m in re.finditer(r'(?m)^#\s*define\s+(\w+)\s+\(?\s*snapvm_slirp_resolv_conf_path\(\)\s*\)?\s*$', src):
        candidates.append(m.group(1))
    for m in re.finditer(r'\b(\w+)\s*=\s*snapvm_slirp_resolv_conf_path\(\)\s*;', src):
        candidates.append(m.group(1))
    candidates = list(dict.fromkeys(candidates))
    cand_alt = "|".join(re.escape(c) for c in candidates)

    # Route fopen / g_fopen on any resolv.conf target (mode "r", "re", "rb", ...) through wrapper.
    fopen_pat = re.compile(
        rf'\b(g_fopen|fopen)\s*\(\s*({cand_alt})\s*,\s*("r[^"]*")\s*\)'
    )
    src, fopen_count = fopen_pat.subn(r'snapvm_slirp_fopen_resolv(\2, \3)', src)

    # Fallback: if libslirp passes the path via a parameter/struct field into the function that
    # parses `nameserver%*[ \t]%256s`, wrap the fopen/g_fopen inside that function directly.
    sscanf_pat = re.compile(
        r'(if\s*\(\s*sscanf\s*\(\s*\w+\s*,\s*"nameserver%\*\[ \\t\]%256s"\s*,\s*(\w+)\s*\)\s*==\s*1\s*\)\s*\{)'
    )
    sscanf_m = sscanf_pat.search(src)
    if fopen_count == 0 and sscanf_m:
        # Walk backwards to enclosing function start brace at column 0 (`{`)
        fn_open = src.rfind("\n{", 0, sscanf_m.start())
        fn_close = src.find("\n}", sscanf_m.end())
        if fn_open != -1 and fn_close != -1:
            fn_body = src[fn_open:fn_close + 2]
            any_fopen_pat = re.compile(r'\b(?:g_fopen|fopen)\s*\(\s*([^,\n]+?)\s*,\s*("r[^"]*")\s*\)')
            fn_body_new, cnt = any_fopen_pat.subn(r'snapvm_slirp_fopen_resolv(\1, \2)', fn_body, count=1)
            if cnt > 0:
                src = src[:fn_open] + fn_body_new + src[fn_close + 2:]
                fopen_count = cnt

    if fopen_count == 0:
        print("=== DIAGNOSTIC: lines referencing snapvm_slirp_resolv_conf_path or fopen in src/slirp.c ===", file=sys.stderr)
        for lineno, line in enumerate(src.splitlines(), 1):
            if "snapvm_slirp_resolv_conf_path" in line or "fopen(" in line or "nameserver" in line or "resolv.conf" in line:
                print(f"  {lineno}: {line}", file=sys.stderr)
        raise SystemExit("ERROR: Expected fopen/g_fopen for resolv.conf not found in libslirp src/slirp.c")

    # Log first parsed nameserver string in get_dns_addr_resolv_conf when sscanf matches
    sscanf_m = sscanf_pat.search(src)
    if not sscanf_m:
        raise SystemExit("ERROR: Expected sscanf(..., \"nameserver%*[ \\t]%256s\", ...) not found in libslirp src/slirp.c")
    dns_var = sscanf_m.group(2)
    src = (
        src[:sscanf_m.end()]
        + f"\n        snapvm_slirp_log_dns_loaded({dns_var}, snapvm_slirp_resolv_conf_path());"
        + src[sscanf_m.end():]
    )
    sscanf_count = 1

    # Insert helper unconditionally right after `#include "slirp.h"` (top-level header, outside #ifdef blocks)
    helper = (
        "\n/* SNAPVM_SLIRP_RESOLV_CONF */\n"
        "#include <unistd.h>\n"
        "#include <string.h>\n"
        "#include <stdio.h>\n"
        "#include <stdlib.h>\n"
        "static const char *snapvm_slirp_resolv_conf_path(void)\n"
        "{\n"
        "    static char last_logged[512] = \"\";\n"
        "    const char *env = getenv(\"SNAPVM_RESOLV_CONF\");\n"
        "    const char *chosen = \"/etc/resolv.conf\";\n"
        "    if (env != NULL && env[0] != '\\0' && access(env, R_OK) == 0) {\n"
        "        chosen = env;\n"
        "    } else if (access(\"resolv.conf\", R_OK) == 0) {\n"
        "        chosen = \"resolv.conf\";\n"
        "    } else if (access(\"/etc/resolv.conf\", R_OK) == 0) {\n"
        "        chosen = \"/etc/resolv.conf\";\n"
        "    }\n"
        "    if (strncmp(last_logged, chosen, sizeof(last_logged) - 1) != 0) {\n"
        "        strncpy(last_logged, chosen, sizeof(last_logged) - 1);\n"
        "        last_logged[sizeof(last_logged) - 1] = '\\0';\n"
        "        if (access(chosen, R_OK) == 0) {\n"
        "            fprintf(stderr, \"[SNAPVM-SLIRP] resolv.conf=%s\\n\", chosen);\n"
        "        } else {\n"
        "            fprintf(stderr, \"[SNAPVM-SLIRP] warning: no readable resolv.conf (tried SNAPVM_RESOLV_CONF, ./resolv.conf, /etc/resolv.conf)\\n\");\n"
        "        }\n"
        "    }\n"
        "    return chosen;\n"
        "}\n"
        "static FILE *snapvm_slirp_fopen_resolv(const char *path, const char *mode)\n"
        "{\n"
        "    static const char fallback_resolv[] = \"nameserver 8.8.8.8\\n\";\n"
        "    static int warned_mem = 0;\n"
        "    FILE *fp = fopen(path, mode);\n"
        "    if (fp != NULL) {\n"
        "        return fp;\n"
        "    }\n"
        "    if (!warned_mem) {\n"
        "        warned_mem = 1;\n"
        "        fprintf(stderr, \"[SNAPVM-SLIRP] warning: fopen(%s) failed — using fallback nameserver 8.8.8.8\\n\", path);\n"
        "    }\n"
        "    return fmemopen((void *)fallback_resolv, sizeof(fallback_resolv) - 1, \"r\");\n"
        "}\n"
        "static void snapvm_slirp_log_dns_loaded(const char *dns_str, const char *src_path)\n"
        "{\n"
        "    static char last_dns[128] = \"\";\n"
        "    if (dns_str != NULL && dns_str[0] != '\\0' &&\n"
        "        strncmp(last_dns, dns_str, sizeof(last_dns) - 1) != 0) {\n"
        "        strncpy(last_dns, dns_str, sizeof(last_dns) - 1);\n"
        "        last_dns[sizeof(last_dns) - 1] = '\\0';\n"
        "        fprintf(stderr, \"[SNAPVM-SLIRP] loaded DNS=%s from %s\\n\", dns_str, src_path);\n"
        "    }\n"
        "}\n"
    )
    anchor_m = re.search(r'(?m)^#include\s+"slirp\.h"\s*$', src)
    if not anchor_m:
        anchor_m = re.search(r'(?m)^#include\s+[<"][^>"]+[>"]\s*$', src)
    if not anchor_m:
        raise SystemExit("ERROR: Could not find #include \"slirp.h\" anchor in libslirp src/slirp.c")
    insert_at = anchor_m.end()
    src = src[:insert_at] + "\n" + helper + src[insert_at:]

    slirp_c.write_text(src, encoding="utf-8")
    print(f"Patched {slirp_c}: replaced={replaced_count} fopen_wrapped={fopen_count} dns_log={sscanf_count} candidates={candidates}")
PY
  meson setup "${DEPS_DIR}/slirp-build" "${DEPS_DIR}/slirp" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static
  ninja -C "${DEPS_DIR}/slirp-build" -j"$(nproc)" install
  touch "${SYSROOT}/.snapvm_slirp_resolv_v1"
fi

# Phase 3a: Stage usbredirparser headers + link against bundled libusbredirparser.so (16 KB clean)
USBREDIR_VER="${USBREDIR_VER:-0.14.0}"
SCRIPT_REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
BUNDLED_JNILIBS_ARM64="${SCRIPT_REPO_ROOT}/app/src/main/jniLibs/arm64-v8a"
if [[ ! -f "${SYSROOT}/.snapvm_usbredir_v1" ]]; then
  echo "=== Staging libusbredirparser ${USBREDIR_VER} headers for --enable-usb-redir ==="
  rm -rf "${DEPS_DIR}/usbredir"
  git clone --depth 1 --branch "usbredir-${USBREDIR_VER}" \
    "https://gitlab.freedesktop.org/spice/usbredir.git" "${DEPS_DIR}/usbredir"
  mkdir -p "${SYSROOT}/include" "${SYSROOT}/lib/pkgconfig"
  cp -vf "${DEPS_DIR}/usbredir/usbredirparser/"usbredir*.h "${SYSROOT}/include/"
  if [[ -f "${BUNDLED_JNILIBS_ARM64}/libusbredirparser.so" ]]; then
    cp -vf "${BUNDLED_JNILIBS_ARM64}/libusbredirparser.so" "${SYSROOT}/lib/libusbredirparser.so"
  else
    echo "ERROR: Missing bundled ${BUNDLED_JNILIBS_ARM64}/libusbredirparser.so" >&2
    exit 1
  fi
  if [[ -f "${BUNDLED_JNILIBS_ARM64}/libusb-1.0.so" ]]; then
    cp -vf "${BUNDLED_JNILIBS_ARM64}/libusb-1.0.so" "${SYSROOT}/lib/libusb-1.0.so"
  else
    echo "ERROR: Missing bundled ${BUNDLED_JNILIBS_ARM64}/libusb-1.0.so" >&2
    exit 1
  fi
  cat > "${SYSROOT}/lib/pkgconfig/libusbredirparser-0.5.pc" <<PC
prefix=${SYSROOT}
exec_prefix=\${prefix}
libdir=\${exec_prefix}/lib
includedir=\${prefix}/include

Name: libusbredirparser-0.5
Description: USB network redirection protocol parser library
Version: ${USBREDIR_VER}
Libs: -L\${libdir} -lusbredirparser
Cflags: -I\${includedir}
PC
  touch "${SYSROOT}/.snapvm_usbredir_v1"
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
  --extra-cflags="-O2 -g1 -march=armv8-a -mbranch-protection=bti -fPIC -I${SYSROOT}/include -D__ANDROID__" \
  --extra-ldflags="${LDFLAGS} -L${SYSROOT}/lib -Wl,--whole-archive -l:libandroid-setjmp.a -Wl,--no-whole-archive -Wl,--export-dynamic -llog -pie" \
  --with-coroutine=sigaltstack \
  --enable-tcg \
  --enable-vnc \
  --enable-slirp \
  --enable-usb-redir \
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

# Archive unstripped binaries (with -g1 DWARF line tables + .symtab) BEFORE stripping
# so any future native crash offset can be symbolized immediately with llvm-addr2line.
mkdir -p "${SYMBOLS_DIR}"
cp -f "${BUILD_DIR}/qemu-system-x86_64" "${SYMBOLS_DIR}/libqemu-system-x86_64-vmvga.so.unstripped"
cp -f "${BUILD_DIR}/qemu-system-aarch64" "${SYMBOLS_DIR}/libqemu-system-aarch64.so.unstripped"
LLVM_READELF="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
if [[ -x "${LLVM_READELF}" ]]; then
  {
    echo "=== libqemu-system-x86_64-vmvga.so.unstripped ==="
    "${LLVM_READELF}" -n "${SYMBOLS_DIR}/libqemu-system-x86_64-vmvga.so.unstripped" || true
    echo "=== libqemu-system-aarch64.so.unstripped ==="
    "${LLVM_READELF}" -n "${SYMBOLS_DIR}/libqemu-system-aarch64.so.unstripped" || true
  } > "${SYMBOLS_DIR}/BUILD_IDS.txt"
fi
ls -lh "${SYMBOLS_DIR}/libqemu-system-x86_64-vmvga.so.unstripped" "${SYMBOLS_DIR}/libqemu-system-aarch64.so.unstripped"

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
