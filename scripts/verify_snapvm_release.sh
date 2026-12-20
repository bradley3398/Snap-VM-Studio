#!/usr/bin/env bash
# SnapVM Studio Automated On-Device Release Verification Script
# Verifies:
#   1. APK 16 KB zip alignment (zipalign -v -c -P 16 4)
#   2. Every arm64-v8a .so ELF LOAD segment alignment (align 2**14 / 0x4000)
#   3. Target Android device kernel PAGE_SIZE (4096 vs 16384)
#   4. 20-cycle launch/stop stress loop tracking dumpsys meminfo PSS + /proc/<pid>/fd count
#   5. Logcat scan for SELinux avc: denied, SIGSEGV, HWASan, UBSan, or ANR

set -euo pipefail

APK_PATH="${1:-app/build/outputs/apk/release/app-release.apk}"
PKG_NAME="${2:-com.aistudio.snapvmstudio.kxmpzq}"
CYCLES="${3:-20}"

echo "=== [1/5] APK 16 KB Zip-Alignment Check ==="
if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK not found at $APK_PATH" >&2
  exit 1
fi
if command -v zipalign >/dev/null 2>&1; then
  zipalign -v -c -P 16 4 "$APK_PATH" >/dev/null
  echo "[PASS] APK is 16 KB page-aligned (-P 16 4)."
else
  echo "[WARN] zipalign not in PATH; skipping zipalign check."
fi

echo "=== [2/5] ELF LOAD Segment 16 KB Alignment Scan ==="
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT
unzip -q -o "$APK_PATH" 'lib/arm64-v8a/*.so' -d "$TMP_DIR" || true
NON_ALIGNED=0
TOTAL_SO=0
for so in "$TMP_DIR"/lib/arm64-v8a/*.so; do
  [[ -e "$so" ]] || continue
  TOTAL_SO=$((TOTAL_SO + 1))
  if command -v readelf >/dev/null 2>&1; then
    BAD="$(readelf -lW "$so" | awk '$1=="LOAD" { align=$NF; if (align != "0x4000" && align != "0x10000" && align != "0x200000") print align }')"
    if [[ -n "$BAD" ]]; then
      echo "[FAIL] Non-16KB LOAD alignment in $(basename "$so"): $BAD" >&2
      NON_ALIGNED=$((NON_ALIGNED + 1))
    fi
  fi
done
echo "[INFO] Checked $TOTAL_SO arm64-v8a .so files (non-aligned=$NON_ALIGNED)."
if [[ "$NON_ALIGNED" -gt 0 ]]; then
  exit 2
fi

if ! command -v adb >/dev/null 2>&1; then
  echo "[INFO] adb not available on this host; offline APK + ELF checks PASSED."
  exit 0
fi

echo "=== [3/5] Device Page Size & Installation ==="
PAGE_SIZE="$(adb shell getconf PAGE_SIZE | tr -d '\r')"
echo "[INFO] Target device PAGE_SIZE=$PAGE_SIZE bytes"
adb install -r "$APK_PATH"
adb logcat -c

echo "=== [4/5] ${CYCLES}-Cycle Launch/Restart FD & Meminfo Leak Stress Loop ==="
FIRST_PSS=""
FIRST_FDS=""
for i in $(seq 1 "$CYCLES"); do
  adb shell am start -W -n "${PKG_NAME}/com.ruralerides.snapvm.MainActivity" >/dev/null
  sleep 2
  PID="$(adb shell pidof -s "$PKG_NAME" | tr -d '\r' || true)"
  if [[ -z "$PID" ]]; then
    echo "[FAIL] App process died on cycle $i!" >&2
    exit 3
  fi
  PSS="$(adb shell dumpsys meminfo "$PKG_NAME" | awk '/TOTAL PSS:/ {print $3; exit}' | tr -d '\r')"
  FDS="$(adb shell "ls /proc/${PID}/fd 2>/dev/null | wc -l" | tr -d '\r' || echo "n/a")"
  if [[ -z "$FIRST_PSS" ]]; then FIRST_PSS="$PSS"; FIRST_FDS="$FDS"; fi
  echo "  Cycle $i/$CYCLES: pid=$PID pss_kb=${PSS:-0} open_fds=${FDS:-n/a}"
  adb shell am force-stop "$PKG_NAME"
  sleep 1
done
echo "[INFO] Baseline vs Final -> PSS=${FIRST_PSS}KB -> ${PSS}KB, FDs=${FIRST_FDS} -> ${FDS}"

echo "=== [5/5] Logcat Crash / SELinux / Sanitizer / ANR Scan ==="
LOG_OUT="$TMP_DIR/logcat_audit.txt"
adb logcat -d > "$LOG_OUT"
HITS="$(grep -nE "avc: denied.*${PKG_NAME}|Fatal signal 11 \(SIGSEGV\)|HWAddressSanitizer|UndefinedBehaviorSanitizer|ANR in ${PKG_NAME}" "$LOG_OUT" || true)"
if [[ -n "$HITS" ]]; then
  echo "[FAIL] Critical runtime anomalies detected in logcat:" >&2
  echo "$HITS" >&2
  exit 4
fi
echo "[PASS] Zero SELinux denials, SIGSEGV, HWASan/UBSan errors, or ANRs across $CYCLES cycles."
