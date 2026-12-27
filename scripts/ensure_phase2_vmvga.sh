#!/usr/bin/env bash
# SnapVM Studio — Ensure Android 15–17 16 KB-aligned Phase 2 VMVGA binary
# (libqemu-system-x86_64-vmvga.so) is present and valid before unit tests and APK builds.
#
# Why this exists:
#   Large native binaries (>33 MB) can be skipped by web-based GitHub sync pushes while
#   GitHub Releases (`Vmvga` tag) holds the latest published Phase 2 build artifact.
#   In the unified pipeline (.github/workflows/build.yml), Job 1 builds & verifies the
#   QEMU 11.2.0 VMVGA bundle directly and passes it to Job 2 via actions/upload-artifact.
#   This script is retained for auxiliary workflows and local syncs; it NEVER overwrites
#   stock `libqemu-system-x86_64.so` (SPICE/PulseAudio) or VirGL `libqemu-system-aarch64.so`.
set -euo pipefail

TARGET="${1:-app/src/main/jniLibs/arm64-v8a/libqemu-system-x86_64-vmvga.so}"
REPO="${GITHUB_REPOSITORY:-bradley3398/Snap-VM-Studio}"
RELEASE_TAG="${SNAPVM_VMVGA_RELEASE_TAG:-Vmvga}"
STRICT_11_2="${SNAPVM_CI_PHASE2_STRICT:-false}"
mkdir -p "$(dirname "$TARGET")"

verify_phase2_vmvga_elf() {
  local elf_path="$1"
  local strict_mode="$2"
  python3 - "$elf_path" "$strict_mode" <<'PYEOF'
import os, struct, sys

path = sys.argv[1]
strict = sys.argv[2].lower() == "true"

if not os.path.isfile(path) or os.path.getsize(path) < 10_000_000:
    print(f"Missing or truncated VMVGA binary: {path}", file=sys.stderr)
    sys.exit(1)

with open(path, "rb") as f:
    data = f.read()

hdr = data[:64]
if len(hdr) < 64 or hdr[:4] != b"\x7fELF" or hdr[4] != 2:
    print("Not ELF64", file=sys.stderr)
    sys.exit(1)
if struct.unpack_from("<H", hdr, 18)[0] != 183:
    print("Not AArch64 ELF", file=sys.stderr)
    sys.exit(1)

e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
for i in range(e_phnum):
    ph = data[e_phoff + i * e_phentsize : e_phoff + (i + 1) * e_phentsize]
    p_type = struct.unpack_from("<I", ph, 0)[0]
    p_align = struct.unpack_from("<Q", ph, 48)[0]
    if p_type == 1 and p_align < 0x4000:
        print(f"PT_LOAD[{i}] not 16KB aligned: 0x{p_align:x}", file=sys.stderr)
        sys.exit(1)

e_shoff = struct.unpack_from("<Q", hdr, 40)[0]
e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", hdr, 58)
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

for banned in ("sigsetjmp", "siglongjmp", "setjmp", "longjmp"):
    if syms.get(banned, -1) == 0:
        print(f"Stale VMVGA binary has undefined Bionic {banned} import (Android 17 SIGILL risk)", file=sys.stderr)
        sys.exit(1)

base_markers = (
    b"vmvga\x00",
    b"VMSVGA3D",
    b"SNAPVM-CRASH",
    b"libdxvk_d3d9.so",
    b"libdxvk_d3d11.so",
    b"libvulkan.so",
)
for marker in base_markers:
    if marker not in data:
        print(f"Stale VMVGA binary missing required marker {marker!r}", file=sys.stderr)
        sys.exit(1)

for forbidden in (b"libdxvk_d3d11.so.0", b"libvulkan.so.1"):
    if forbidden in data:
        print(f"VMVGA binary contains forbidden versioned SONAME {forbidden!r}", file=sys.stderr)
        sys.exit(1)

has_qemu_11_2 = b"snapvm_coro_swap" in data
if strict or has_qemu_11_2:
    for marker in (b"snapvm_coro_swap", b"HEADLESS", b"audio-aaudio"):
        if marker not in data:
            print(f"QEMU 11.2.0 VMVGA binary missing required marker {marker!r}", file=sys.stderr)
            sys.exit(1)
    # Check qemu_coroutine_switch (if in .symtab or .dynsym) has ZERO autiasp (0xd50323bf)
    for sec_name in (".symtab", ".dynsym"):
        if sec_name not in sections:
            continue
        soff, ssz, slink, sentsz = sections[sec_name]
        sstroff = struct.unpack_from("<Q", data, e_shoff + slink * e_shentsize + 24)[0]
        for i in range(ssz // sentsz):
            st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, soff + i * sentsz)
            end = data.index(b"\x00", sstroff + st_name)
            name = data[sstroff + st_name:end].decode(errors="ignore")
            if name == "qemu_coroutine_switch" and st_size > 0 and st_shndx > 0:
                sec_hdr_off = e_shoff + st_shndx * e_shentsize
                _, _, _, sh_addr, sh_offset, _, _, _, _, _ = struct.unpack_from("<IIQQQQIIQQ", data, sec_hdr_off)
                fn_off = sh_offset + (st_value - sh_addr)
                fn_bytes = data[fn_off : fn_off + st_size]
                for woff in range(0, len(fn_bytes) - 3, 4):
                    if struct.unpack_from("<I", fn_bytes, woff)[0] == 0xd50323bf:
                        print("FAIL: qemu_coroutine_switch contains PAC autiasp (0xd50323bf) — Android 17 SIGILL risk!", file=sys.stderr)
                        sys.exit(1)
    print(f"Verified QEMU 11.2.0 Phase 2 VMVGA binary ({path}): {len(data)} bytes, 16KB aligned, snapvm_coro_swap BTI, HEADLESS WSI, native AAudio.")
else:
    print(f"Verified Phase 2 VMVGA binary ({path}): {len(data)} bytes, 16KB aligned, static setjmp, unversioned Android SONAMEs.")
PYEOF
}

if verify_phase2_vmvga_elf "$TARGET" "$STRICT_11_2" 2>/dev/null; then
  exit 0
fi

echo "libqemu-system-x86_64-vmvga.so is missing or stale at '${TARGET}'; downloading latest from GitHub Release '${RELEASE_TAG}' (${REPO})..."

TMP_OUT="${TARGET}.download.tmp"
trap 'rm -f "$TMP_OUT"' EXIT

URL="https://github.com/${REPO}/releases/download/${RELEASE_TAG}/libqemu-system-x86_64-vmvga.so"
CURL_AUTH=()
if [ -n "${GH_TOKEN:-${GITHUB_TOKEN:-}}" ]; then
  CURL_AUTH=(-H "Authorization: Bearer ${GH_TOKEN:-${GITHUB_TOKEN}}")
fi

curl -fsSL -L --retry 3 --retry-delay 2 --connect-timeout 20 --max-time 180 \
  "${CURL_AUTH[@]}" \
  "$URL" -o "$TMP_OUT"

verify_phase2_vmvga_elf "$TMP_OUT" "$STRICT_11_2"
chmod 755 "$TMP_OUT"
mv -f "$TMP_OUT" "$TARGET"
echo "Staged verified Phase 2 VMVGA binary -> ${TARGET} (stock libqemu-system-x86_64.so and VirGL libqemu-system-aarch64.so untouched)."
