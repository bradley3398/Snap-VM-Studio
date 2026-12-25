#!/usr/bin/env bash
# SnapVM Studio — Verify base & androidTest APK packaging hygiene.
# Ensures:
#   1. Base app-debug.apk does NOT contain libsnapvm_test_abi.so
#   2. Test app-debug-androidTest.apk contains 16 KB-aligned lib/arm64-v8a/libsnapvm_test_abi.so
#   3. Test AndroidManifest.xml declares android.test.runner and android.test.base
set -euo pipefail

BASE_APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
TEST_APK="${2:-app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk}"

if [ ! -f "$BASE_APK" ]; then
  echo "ERROR: Base APK not found at $BASE_APK" >&2
  exit 1
fi
if [ ! -f "$TEST_APK" ]; then
  echo "ERROR: AndroidTest APK not found at $TEST_APK" >&2
  exit 1
fi

python3 - "$BASE_APK" "$TEST_APK" <<'PYEOF'
import struct, sys, zipfile

base_apk, test_apk = sys.argv[1], sys.argv[2]
marker = "lib/arm64-v8a/libsnapvm_test_abi.so"

with zipfile.ZipFile(base_apk, "r") as z:
    base_has_marker = any("libsnapvm_test_abi.so" in n for n in z.namelist())
if base_has_marker:
    print(f"FAIL: Base APK {base_apk} must not contain libsnapvm_test_abi.so", file=sys.stderr)
    sys.exit(1)

with zipfile.ZipFile(test_apk, "r") as z:
    names = z.namelist()
    if marker not in names:
        print(f"FAIL: Test APK {test_apk} is missing {marker}", file=sys.stderr)
        sys.exit(1)
    data = z.read(marker)
    if data[:4] != b"\x7fELF" or data[4] != 2:
        print(f"FAIL: {marker} is not a valid ELF64 binary", file=sys.stderr)
        sys.exit(1)
    e_phoff, = struct.unpack_from("<Q", data, 32)
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    load_aligns = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        p_type, = struct.unpack_from("<I", data, off)
        if p_type == 1:  # PT_LOAD
            p_align, = struct.unpack_from("<Q", data, off + 48)
            load_aligns.append(p_align)
    if not load_aligns or any(a < 0x4000 for a in load_aligns):
        print(f"FAIL: {marker} PT_LOAD align < 0x4000: {[hex(a) for a in load_aligns]}", file=sys.stderr)
        sys.exit(1)

    manifest = z.read("AndroidManifest.xml")
    for lib in ("android.test.runner", "android.test.base"):
        if lib.encode("utf-8") not in manifest and lib.encode("utf-16le") not in manifest:
            print(f"FAIL: Test AndroidManifest.xml missing {lib}", file=sys.stderr)
            sys.exit(1)

print(f"PASS: Base APK clean, test APK contains 16 KB-aligned {marker} and android.test.runner/base.")
PYEOF
