#!/usr/bin/env bash
# SnapVM Studio — Ensure Android 17 16 KB-aligned Phase 2 VMVGA binary
# (libqemu-system-x86_64-vmvga.so) is present and up-to-date before unit tests and APK builds.
#
# Why this exists:
#   Large native binaries (>33 MB) can be skipped by web-based GitHub sync pushes while
#   GitHub Releases (`Vmvga` tag) always holds the latest Phase 2 build artifact.
#   This script NEVER overwrites stock `libqemu-system-x86_64.so` (SPICE/PulseAudio) or
#   VirGL-enabled `libqemu-system-aarch64.so`.
set -euo pipefail

TARGET="${1:-app/src/main/jniLibs/arm64-v8a/libqemu-system-x86_64-vmvga.so}"
REPO="${GITHUB_REPOSITORY:-bradley3398/Snap-VM-Studio}"
RELEASE_TAG="${SNAPVM_VMVGA_RELEASE_TAG:-Vmvga}"
mkdir -p "$(dirname "$TARGET")"

verify_phase2_vmvga_elf() {
  local elf_path="$1"
  python3 - "$elf_path" <<'PYEOF'
import os, struct, sys

path = sys.argv[1]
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

required_markers = (
    b"vmvga\x00",
    b"VK_KHR_android_surface",
    b"AImageReader_getWindow",
    b"SDL_Vulkan_CreateSurface",
    b"SNAPVM-CRASH",
    b"libdxvk_d3d11.so",
    b"libvulkan.so",
)
for marker in required_markers:
    if marker not in data:
        print(f"Stale VMVGA binary missing required marker {marker!r}", file=sys.stderr)
        sys.exit(1)

for forbidden in (b"libdxvk_d3d11.so.0", b"libvulkan.so.1"):
    if forbidden in data:
        print(f"VMVGA binary contains forbidden versioned SONAME {forbidden!r}", file=sys.stderr)
        sys.exit(1)

print(f"Verified Phase 2 VMVGA binary ({path}): {len(data)} bytes, 16KB aligned, static setjmp, Android WSI OK.")
PYEOF
}

if verify_phase2_vmvga_elf "$TARGET" 2>/dev/null; then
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

verify_phase2_vmvga_elf "$TMP_OUT"
chmod 755 "$TMP_OUT"
mv -f "$TMP_OUT" "$TARGET"
echo "Staged verified Phase 2 VMVGA binary -> ${TARGET} (stock libqemu-system-x86_64.so and VirGL libqemu-system-aarch64.so untouched)."
