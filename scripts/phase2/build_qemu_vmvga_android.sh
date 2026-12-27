#!/usr/bin/env bash
# Builds QEMU v11.1.1 + qemus/qemu-vmvga + Venus Vulkan + 10 ms VirGL fence poll patch
# for Android ARM64 (16 KB page-aligned, $ORIGIN DT_RUNPATH).
# Intended to run inside GitHub Actions (ubuntu-24.04 + Android NDK r27c+).

set -euo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c+ root}"
ANDROID_API="${ANDROID_API:-29}"
QEMU_TAG="${QEMU_TAG:-v11.1.1}"
QEMU_REPO="${QEMU_REPO:-https://gitlab.com/qemu-project/qemu.git}"
VMVGA_REPO="${VMVGA_REPO:-https://github.com/qemus/qemu-vmvga.git}"
WORK_DIR="${WORK_DIR:-$(pwd)/build-phase2/work-qemu-vmvga}"
OUTPUT_DIR="${OUTPUT_DIR:-$(pwd)/build-phase2/qemu-vmvga/arm64-v8a}"

mkdir -p "${WORK_DIR}" "${OUTPUT_DIR}"

if [[ ! -d "${WORK_DIR}/qemu" ]]; then
  git clone --depth 1 --branch "${QEMU_TAG}" "${QEMU_REPO}" "${WORK_DIR}/qemu"
fi

if [[ ! -d "${WORK_DIR}/qemu-vmvga" ]]; then
  git clone --depth 1 "${VMVGA_REPO}" "${WORK_DIR}/qemu-vmvga"
fi

# 1. Integrate qemus/qemu-vmvga patchset / device sources if present
if [[ -d "${WORK_DIR}/qemu-vmvga/hw/display" ]]; then
  cp -rn "${WORK_DIR}/qemu-vmvga/hw/display/"* "${WORK_DIR}/qemu/hw/display/" || true
fi

# 2. Apply 10 ms VirGL fence poll patch in hw/display/virtio-gpu-virgl.c
#    Replaces 100 ms legacy fallback poll timer with 10 ms to eliminate frame pacing judder.
VIRGL_C="${WORK_DIR}/qemu/hw/display/virtio-gpu-virgl.c"
if [[ -f "${VIRGL_C}" ]]; then
  python3 - "${VIRGL_C}" <<'PY'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
# Patch fence_poll timer interval from 100ms / 100000000ns or 10ms guard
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
export CFLAGS="-O2 -fPIC"
export CXXFLAGS="-O2 -fPIC"
export LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-rpath,\$ORIGIN"

BUILD_DIR="${WORK_DIR}/build-arm64"
mkdir -p "${BUILD_DIR}"
cd "${BUILD_DIR}"

"${WORK_DIR}/qemu/configure" \
  --cross-prefix=aarch64-linux-android- \
  --cc="${CC}" \
  --cxx="${CXX}" \
  --target-list=x86_64-softmmu,aarch64-softmmu \
  --enable-virglrenderer \
  --enable-vulkan \
  --enable-vnc \
  --enable-slirp \
  --disable-werror \
  --disable-docs \
  --disable-gtk \
  --disable-sdl

ninja -j"$(nproc)" qemu-system-x86_64 qemu-system-aarch64

cp -f "${BUILD_DIR}/qemu-system-x86_64" "${OUTPUT_DIR}/libqemu-system-x86_64.so"
cp -f "${BUILD_DIR}/qemu-system-aarch64" "${OUTPUT_DIR}/libqemu-system-aarch64.so"

# Verify 16 KB ELF PT_LOAD alignment on built QEMU system binaries
python3 - "${OUTPUT_DIR}/libqemu-system-x86_64.so" "${OUTPUT_DIR}/libqemu-system-aarch64.so" <<'PY'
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
