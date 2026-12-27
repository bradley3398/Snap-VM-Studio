#!/usr/bin/env bash
# Builds Android ARM64 16 KB page-aligned dxvk-native shared libraries
# (libdxvk_d3d9.so, libdxvk_d3d11.so, and libdxvk_dxgi.so when enabled)
# for SnapVM Studio's Phase 2 QEMU VMVGA + dxvk-native Windows 7/Vista Aero pipeline.
#
# Upstream alignment:
# - doitsujin/dxvk (https://github.com/doitsujin/dxvk):
#   In April 2025, DXVK replaced the legacy `-Ddxvk_native_wsi=...` option with
#   per-backend Meson `feature` options:
#     -Dnative_sdl2, -Dnative_sdl3, -Dnative_glfw, -Dnative_xcb, -Dnative_wayland
# - misyltoad/dxvk-native (https://github.com/misyltoad/dxvk-native):
#   Original DXVK Native WSI abstraction (`dxvk_wsi.h` / headless none-WSI),
#   subsequently upstreamed into doitsujin/dxvk.
#
# Android ARM64 NDK defaults to DXVK_WSI_MODE=headless (disables desktop WSIs that
# lack Android NDK headers). Override with DXVK_WSI_MODE=sdl2 only when providing SDL2.
# Intended to run inside GitHub Actions (ubuntu-24.04 + Android NDK r27c+).

set -euo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c+ root}"
ANDROID_API="${ANDROID_API:-29}"
DXVK_REPO="${DXVK_REPO:-https://github.com/doitsujin/dxvk.git}"
DXVK_TAG="${DXVK_TAG:-v2.6.1}"
DXVK_WSI_MODE="${DXVK_WSI_MODE:-sdl2}" # sdl2 | headless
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

# Stage official SDL2 headers ONLY (zero host glibc .so linkage).
# doitsujin/dxvk v2.6.1 requires SDL3, SDL2, or GLFW headers at configure time even though
# src/wsi/meson.build uses partial_dependency(compile_args: true, includes: true) and
# wsi_platform_sdl2.cpp dlopen()s libSDL2-2.0.so.0 at runtime (satisfied by qemus/qemu-vmvga).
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
# Also provide uppercase alias for Meson dependency('SDL2') fallback consistency
cp -f "${SYSROOT}/lib/pkgconfig/sdl2.pc" "${SYSROOT}/lib/pkgconfig/SDL2.pc"

export PKG_CONFIG_LIBDIR="${SYSROOT}/lib/pkgconfig"
export PKG_CONFIG_PATH="${SYSROOT}/lib/pkgconfig"

if [[ ! -d "${WORK_DIR}/dxvk" ]]; then
  git clone --depth 1 --branch "${DXVK_TAG}" --recurse-submodules "${DXVK_REPO}" "${WORK_DIR}/dxvk"
fi

# Patch DXVK SDL2 WSI on Android so it resolves exported SDL_* WSI entry points directly
# from the host QEMU executable (dlopen(nullptr, RTLD_NOW), linked with -Wl,--export-dynamic)
# instead of requiring an in-memory memfd synthetic ELF trampoline (which violates Android 17
# W^X / BTI/PAC linker policies). Falls back to libSDL2-2.0.so.0 if not exported by host.
WSI_SDL2_CPP="${WORK_DIR}/dxvk/src/wsi/sdl2/wsi_platform_sdl2.cpp"
if [[ -f "${WSI_SDL2_CPP}" ]]; then
  python3 - "${WSI_SDL2_CPP}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
if "SNAPVM_ANDROID_HOST_WSI_PATCH" not in src:
    patched = src
    if "#include <dlfcn.h>" not in patched:
        patched = patched.replace(
            '#include <SDL_vulkan.h>',
            '#include <SDL_vulkan.h>\n#if defined(__ANDROID__)\n#include <dlfcn.h>\n#endif',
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
    if old_load not in patched:
        raise SystemExit(f"ERROR: Could not locate LoadLibraryA block in {p}")
    patched = patched.replace(old_load, new_load, 1)
    p.write_text(patched, encoding="utf-8")
    print("Patched src/wsi/sdl2/wsi_platform_sdl2.cpp for Android host-process WSI resolution (zero memfd ELF).")
PY
fi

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
else
  echo "NOTE: No explicit native WSI option found in meson_options.txt; using DXVK default WSI abstraction."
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

# Verify 16 KB ELF PT_LOAD alignment on all output shared libraries
python3 - "${OUT_SOS[@]}" <<'PY'
import os, struct, sys
for p in sys.argv[1:]:
    if not os.path.exists(p):
        raise SystemExit(f"Missing expected artifact: {p}")
    with open(p, "rb") as f:
        hdr = f.read(64)
        assert hdr[:4] == b"\x7fELF" and hdr[4] == 2, f"{p}: not ELF64"
        e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
        f.seek(e_phoff)
        for i in range(e_phnum):
            ph = f.read(e_phentsize)
            p_type = struct.unpack_from("<I", ph, 0)[0]
            p_align = struct.unpack_from("<Q", ph, 48)[0]
            if p_type == 1:
                assert p_align >= 0x4000, f"{p}: PT_LOAD[{i}] align 0x{p_align:x} < 0x4000"
    print(f"OK 16KB aligned: {p} ({os.path.getsize(p)} bytes)")
PY
