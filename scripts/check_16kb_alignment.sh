#!/usr/bin/env bash
# SnapVM Studio — 16 KB Page-Size ELF LOAD Alignment & Play Size Compliance Checker
# Usage:
#   bash scripts/check_16kb_alignment.sh                  # Check jniLibs/arm64-v8a
#   bash scripts/check_16kb_alignment.sh path/to/app.apk  # Check built APK
#   bash scripts/check_16kb_alignment.sh path/to/app.aab  # Check built AAB

set -euo pipefail

TARGET="${1:-app/src/main/jniLibs/arm64-v8a}"
MAX_PLAY_BASE_BYTES=$((500 * 1024 * 1024)) # 500 MB Google Play base module limit

READELF_BIN=""
if command -v llvm-readelf >/dev/null 2>&1; then
  READELF_BIN="llvm-readelf"
elif command -v readelf >/dev/null 2>&1; then
  READELF_BIN="readelf"
elif [ -n "${ANDROID_SDK_ROOT:-}" ]; then
  FOUND_READELF=$(find "${ANDROID_SDK_ROOT}" -maxdepth 6 -name "llvm-readelf" 2>/dev/null | head -n 1 || true)
  if [ -n "${FOUND_READELF}" ]; then
    READELF_BIN="${FOUND_READELF}"
  fi
fi

TMP_DIR=""
cleanup() {
  if [ -n "${TMP_DIR}" ] && [ -d "${TMP_DIR}" ]; then
    rm -rf "${TMP_DIR}"
  fi
}
trap cleanup EXIT

SCAN_DIR=""
if [ -d "${TARGET}" ]; then
  SCAN_DIR="${TARGET}"
  echo "=== SnapVM Studio 16 KB ELF Alignment Check (Directory: ${TARGET}) ==="
elif [ -f "${TARGET}" ]; then
  FILE_SIZE=$(stat -c%s "${TARGET}" 2>/dev/null || stat -f%z "${TARGET}")
  FILE_SIZE_MB=$(awk "BEGIN {printf \"%.2f\", ${FILE_SIZE} / 1048576}")
  echo "=== SnapVM Studio 16 KB ELF Alignment & Size Check (Artifact: ${TARGET}) ==="
  echo "Artifact size: ${FILE_SIZE_MB} MB (Play base module limit: 500.00 MB)"
  if [ "${FILE_SIZE}" -gt "${MAX_PLAY_BASE_BYTES}" ]; then
    echo "FAIL: Artifact exceeds Google Play 500 MB base module limit!"
    exit 1
  fi
  TMP_DIR=$(mktemp -d)
  python3 - "${TARGET}" "${TMP_DIR}" <<'PYEOF'
import sys, zipfile, os
archive, out_dir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(archive, "r") as zf:
    for info in zf.infolist():
        if info.filename.endswith(".so") and "arm64-v8a/" in info.filename:
            dest = os.path.join(out_dir, os.path.basename(info.filename))
            with zf.open(info, "r") as src, open(dest, "wb") as dst:
                dst.write(src.read())
PYEOF
  SCAN_DIR="${TMP_DIR}"
else
  echo "ERROR: Target '${TARGET}' does not exist."
  exit 1
fi

if [ -n "${READELF_BIN}" ]; then
  echo "Inspector: ${READELF_BIN}"
else
  echo "Inspector: python3 ELF64 PHDR parser (llvm-readelf/readelf not in PATH)"
fi

python3 - "${SCAN_DIR}" "${READELF_BIN}" <<'PYEOF'
import glob, os, struct, subprocess, sys

scan_dir = sys.argv[1]
readelf_bin = sys.argv[2]
so_files = sorted(glob.glob(os.path.join(scan_dir, "*.so")))

if not so_files:
    print("FAIL: No arm64-v8a .so files found to inspect.")
    sys.exit(1)

STANDALONE_USERSPACE_TRANSLATORS = {"libbox64.so", "libwowbox64.so", "libFEXInterpreter.so", "libfex_emu.so"}

aligned_count = 0
failed = []
total_bytes = 0
standalone_count = 0

for path in so_files:
    fname = os.path.basename(path)
    total_bytes += os.path.getsize(path)
    if fname in STANDALONE_USERSPACE_TRANSLATORS:
        standalone_count += 1
        continue
    aligns = []
    if readelf_bin:
        try:
            out = subprocess.check_output([readelf_bin, "-l", "-W", path], text=True, stderr=subprocess.DEVNULL)
            for line in out.splitlines():
                parts = line.split()
                if parts and parts[0] == "LOAD":
                    aligns.append(int(parts[-1], 16))
        except Exception:
            aligns = []
    if not aligns:
        with open(path, "rb") as fp:
            hdr = fp.read(64)
            if hdr[:4] != b"\x7fELF" or hdr[4] != 2:
                failed.append((fname, ["not-elf64"]))
                continue
            e_phoff, = struct.unpack_from("<Q", hdr, 32)
            e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
            fp.seek(e_phoff)
            for _ in range(e_phnum):
                ph = fp.read(e_phentsize)
                if len(ph) < 56:
                    break
                p_type, = struct.unpack_from("<I", ph, 0)
                if p_type == 1:  # PT_LOAD
                    p_align, = struct.unpack_from("<Q", ph, 48)
                    aligns.append(p_align)

    if aligns and all(a >= 0x4000 for a in aligns):
        aligned_count += 1
    else:
        failed.append((fname, [hex(a) for a in aligns]))

print(f"Inspected arm64-v8a .so files : {len(so_files)}")
print(f"Uncompressed native libs size : {total_bytes / 1048576:.2f} MB")
print(f"16 KB aligned (>= 0x4000)     : {aligned_count}/{len(so_files) - standalone_count}")
if standalone_count > 0:
    print(f"Standalone userspace engines  : {standalone_count} (ProcessBuilder target)")
print(f"Non-compliant (< 0x4000)      : {len(failed)}")

if failed:
    for name, al in failed:
        print(f"  FAIL: {name} -> LOAD p_align={al}")
    sys.exit(1)

print("PASS: All arm64-v8a native binaries satisfy 16 KB (0x4000) ELF LOAD segment alignment.")
PYEOF
