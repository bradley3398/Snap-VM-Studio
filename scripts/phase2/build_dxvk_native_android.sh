#!/usr/bin/env bash
# Builds Android ARM64 16 KB page-aligned dxvk-native (libdxvk_d3d9.so & libdxvk_d3d11.so)
# for SnapVM Studio's Phase 2 QEMU VMVGA + dxvk-native Windows 7/Vista Aero pipeline.
# Intended to run inside GitHub Actions (ubuntu-24.04 + Android NDK r27c+).

set -euo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c+ root}"
ANDROID_API="${ANDROID_API:-29}"
DXVK_REPO="${DXVK_REPO:-https://github.com/doitsujin/dxvk.git}"
DXVK_TAG="${DXVK_TAG:-v2.5.3}"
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

BUILD_DIR="${WORK_DIR}/build-arm64"
rm -rf "${BUILD_DIR}"

meson setup "${BUILD_DIR}" "${WORK_DIR}/dxvk" \
  --cross-file "${CROSS_FILE}" \
  --buildtype=release \
  -Denable_d3d9=true \
  -Denable_d3d10=false \
  -Denable_d3d11=true \
  -Denable_dxgi=true \
  -Ddxvk_native_wsi=sdl2

ninja -C "${BUILD_DIR}" src/d3d9/libdxvk_d3d9.so src/d3d11/libdxvk_d3d11.so

cp -f "${BUILD_DIR}/src/d3d9/libdxvk_d3d9.so" "${OUTPUT_DIR}/libdxvk_d3d9.so"
cp -f "${BUILD_DIR}/src/d3d11/libdxvk_d3d11.so" "${OUTPUT_DIR}/libdxvk_d3d11.so"

# Verify 16 KB ELF PT_LOAD alignment on both output shared libraries
python3 - "${OUTPUT_DIR}/libdxvk_d3d9.so" "${OUTPUT_DIR}/libdxvk_d3d11.so" <<'PY'
import struct, sys
for p in sys.argv[1:]:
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
