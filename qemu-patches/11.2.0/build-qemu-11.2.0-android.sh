#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-only
# SnapVM Studio — Full QEMU 11.2.0 Android NDK/Meson Build Script
# Modified by: Bradley Callison / Rural ERides (2026-12-22)
set -euo pipefail

QEMU_TAG="${QEMU_TAG:-v11.2.0}"
TARGET_ABI="${TARGET_ABI:-arm64-v8a}"
NDK_TRIPLE="${NDK_TRIPLE:-aarch64-linux-android}"
ANDROID_API="${ANDROID_API:-28}"
ANDROID_NDK_HOME="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME before running}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK_DIR="${PWD}/qemu-build-${TARGET_ABI}"
DIST_DIR="${PWD}/dist"
mkdir -p "${WORK_DIR}" "${DIST_DIR}"

TOOLCHAIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="${TOOLCHAIN}/${NDK_TRIPLE}${ANDROID_API}-clang"
CXX="${TOOLCHAIN}/${NDK_TRIPLE}${ANDROID_API}-clang++"
AR="${TOOLCHAIN}/llvm-ar"
STRIP="${TOOLCHAIN}/llvm-strip"

echo "=== SnapVM Studio Full QEMU ${QEMU_TAG} Build (${TARGET_ABI}, API ${ANDROID_API}) ==="
if [ ! -d "${WORK_DIR}/qemu" ]; then
  git clone --branch "${QEMU_TAG}" --depth 1 https://gitlab.com/qemu-project/qemu.git "${WORK_DIR}/qemu"
fi

cd "${WORK_DIR}/qemu"
for patch_file in "${SCRIPT_DIR}"/*.patch; do
  [ -f "${patch_file}" ] || continue
  echo "Applying patch metadata check: $(basename "${patch_file}")"
  git apply --check "${patch_file}" 2>/dev/null && git apply "${patch_file}" || \
    echo "NOTE: $(basename "${patch_file}") requires sysroot adaptation or already applied; continuing with explicit linker flags."
done

mkdir -p "${WORK_DIR}/build"
cd "${WORK_DIR}/build"

../configure \
  --target-list=aarch64-softmmu,x86_64-softmmu \
  --cross-prefix="${TOOLCHAIN}/${NDK_TRIPLE}-" \
  --cc="${CC}" \
  --cxx="${CXX}" \
  --extra-cflags="-O3 -fPIC -D_FILE_OFFSET_BITS=64 -DSNAPVM_ANDROID_QEMU_112=1" \
  --extra-ldflags="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -pie" \
  --enable-tcg \
  --enable-pa \
  --enable-vnc \
  --enable-vnc-jpeg \
  --enable-slirp \
  --enable-virtfs \
  --enable-zstd \
  --enable-tools \
  --disable-docs \
  --disable-werror \
  --disable-gtk \
  --disable-sdl

ninja -j"$(nproc)" qemu-system-aarch64 qemu-system-x86_64 qemu-img

PKG_DIR="${WORK_DIR}/pkg"
rm -rf "${PKG_DIR}"
mkdir -p "${PKG_DIR}"
for bin in qemu-system-aarch64 qemu-system-x86_64 qemu-img; do
  if [ -f "${bin}" ]; then
    "${STRIP}" "${bin}" || true
    cp "${bin}" "${PKG_DIR}/lib${bin}.so"
  fi
done

# Verify 16 KB LOAD alignment
python3 - <<'PY' "${PKG_DIR}"
import glob, os, struct, sys
for path in sorted(glob.glob(os.path.join(sys.argv[1], "*"))):
    with open(path, "rb") as f:
        hdr = f.read(64)
        if hdr[:4] != b"\x7fELF":
            continue
        e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
        f.seek(e_phoff)
        for _ in range(e_phnum):
            ph = f.read(e_phentsize)
            p_type = struct.unpack_from("<I", ph, 0)[0]
            p_align = struct.unpack_from("<Q", ph, 48)[0]
            if p_type == 1 and p_align < 16384:
                raise SystemExit(f"ERROR: {path} PT_LOAD align {p_align} < 16384")
    print(f"OK 16KB aligned: {os.path.basename(path)}")
PY

ARCHIVE="${DIST_DIR}/snapvm-qemu-11.2.0-${TARGET_ABI}-16kb.tar.zst"
tar -C "${PKG_DIR}" -cf - . | zstd -19 -T0 -o "${ARCHIVE}"
sha256sum "${ARCHIVE}" > "${ARCHIVE}.sha256"
echo "SUCCESS: Packaged ${ARCHIVE}"
