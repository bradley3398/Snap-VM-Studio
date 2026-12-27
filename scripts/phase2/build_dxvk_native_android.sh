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
DXVK_WSI_MODE="${DXVK_WSI_MODE:-headless}" # headless | sdl2
ENABLE_DXGI="${ENABLE_DXGI:-true}"
WORK_DIR="${WORK_DIR:-$(pwd)/build-phase2/work-dxvk-native}"
OUTPUT_DIR="${OUTPUT_DIR:-$(pwd)/build-phase2/dxvk-native/arm64-v8a}"
CROSS_TEMPLATE="$(cd "$(dirname "$0")" && pwd)/meson-android-arm64-dxvk.txt"

mkdir -p "${WORK_DIR}" "${OUTPUT_DIR}"

CROSS_FILE="${WORK_DIR}/meson-android-arm64-resolved.txt"
sed \
  -e "s|@ANDROID_NDK_HOME@|${ANDROID_NDK_HOME}|g" \
  -e "s|@ANDROID_API@|${ANDROID_API}|g" \
  "${CROSS_TEMPLATE}" > "${CROSS_FILE}"

if [[ ! -d "${WORK_DIR}/dxvk" ]]; then
  git clone --depth 1 --branch "${DXVK_TAG}" --recurse-submodules "${DXVK_REPO}" "${WORK_DIR}/dxvk"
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
  if [[ "${DXVK_WSI_MODE}" == "sdl2" ]]; then
    WSI_ARGS+=("-Ddxvk_native_wsi=sdl2")
  else
    WSI_ARGS+=("-Ddxvk_native_wsi=headless")
  fi
else
  echo "NOTE: No explicit native WSI option found in meson_options.txt; using DXVK default WSI abstraction."
fi

BUILD_DIR="${WORK_DIR}/build-arm64"
rm -rf "${BUILD_DIR}"

meson setup "${BUILD_DIR}" "${WORK_DIR}/dxvk" \
  --cross-file "${CROSS_FILE}" \
  --buildtype=release \
  -Denable_d3d9=true \
  -Denable_d3d10=false \
  -Denable_d3d11=true \
  -Denable_dxgi="${ENABLE_DXGI}" \
  "${WSI_ARGS[@]}"

NINJA_TARGETS=(src/d3d9/libdxvk_d3d9.so src/d3d11/libdxvk_d3d11.so)
OUT_SOS=("${OUTPUT_DIR}/libdxvk_d3d9.so" "${OUTPUT_DIR}/libdxvk_d3d11.so")
if [[ "${ENABLE_DXGI}" == "true" ]]; then
  NINJA_TARGETS+=(src/dxgi/libdxvk_dxgi.so)
  OUT_SOS+=("${OUTPUT_DIR}/libdxvk_dxgi.so")
fi

ninja -C "${BUILD_DIR}" "${NINJA_TARGETS[@]}"

cp -f "${BUILD_DIR}/src/d3d9/libdxvk_d3d9.so" "${OUTPUT_DIR}/libdxvk_d3d9.so"
cp -f "${BUILD_DIR}/src/d3d11/libdxvk_d3d11.so" "${OUTPUT_DIR}/libdxvk_d3d11.so"
if [[ "${ENABLE_DXGI}" == "true" && -f "${BUILD_DIR}/src/dxgi/libdxvk_dxgi.so" ]]; then
  cp -f "${BUILD_DIR}/src/dxgi/libdxvk_dxgi.so" "${OUTPUT_DIR}/libdxvk_dxgi.so"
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
    print(f"OK 16KB aligned: {p}")
PY
