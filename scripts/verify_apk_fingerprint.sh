#!/usr/bin/env bash
# SnapVM Studio — Verify APK Signing Certificate SHA-256 (v1/v2/v3/v4)
# Uses apksigner (supports APK Signature Scheme v2/v3 used on minSdk >= 24)
# with automatic fallback to apksigner.jar and keytool -printcert -jarfile.
set -euo pipefail

APK_PATH="${1:-app/build/outputs/apk/debug/app-debug.apk}"
FINGERPRINT_FILE="${2:-app/signing-fingerprint.txt}"

if [ ! -f "$APK_PATH" ]; then
  echo "ERROR: APK not found at $APK_PATH"
  exit 1
fi
if [ ! -f "$FINGERPRINT_FILE" ]; then
  echo "ERROR: Signing fingerprint file not found at $FINGERPRINT_FILE"
  exit 1
fi

EXPECTED_SHA=$(tr -d '[:space:]' < "$FINGERPRINT_FILE" | tr '[:lower:]' '[:upper:]')
EXPECTED_HEX=$(printf '%s' "$EXPECTED_SHA" | tr -d ':')

normalize_colons() {
  local raw_hex
  raw_hex=$(printf '%s' "$1" | tr -d '[:space:]:' | tr '[:lower:]' '[:upper:]')
  if [ "${#raw_hex}" -ne 64 ]; then
    return 1
  fi
  printf '%s' "$raw_hex" | sed -E 's/(..)/\1:/g; s/:$//'
}

ACTUAL_SHA=""
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android/sdk}}"

APKSIGNER_BIN=""
if command -v apksigner >/dev/null 2>&1; then
  APKSIGNER_BIN="$(command -v apksigner)"
elif [ -n "$SDK_ROOT" ] && [ -d "$SDK_ROOT/build-tools" ]; then
  APKSIGNER_BIN=$(find "$SDK_ROOT/build-tools" -maxdepth 2 -type f -name "apksigner" 2>/dev/null | sort -V | tail -n 1 || true)
fi

if [ -n "$APKSIGNER_BIN" ]; then
  if APKSIGNER_OUT=$("$APKSIGNER_BIN" verify --print-certs "$APK_PATH" 2>&1); then
    RAW_DIGEST=$(printf '%s\n' "$APKSIGNER_OUT" | grep -m1 -E 'SHA-256 digest:' | sed -E 's/.*SHA-256 digest:[[:space:]]*//' || true)
    if [ -n "$RAW_DIGEST" ]; then
      ACTUAL_SHA=$(normalize_colons "$RAW_DIGEST" || true)
    fi
  else
    echo "Warning: apksigner binary returned error: $APKSIGNER_OUT" >&2
  fi
fi

if [ -z "$ACTUAL_SHA" ] && [ -n "$SDK_ROOT" ] && [ -d "$SDK_ROOT/build-tools" ]; then
  APKSIGNER_JAR=$(find "$SDK_ROOT/build-tools" -maxdepth 3 -type f -name "apksigner.jar" 2>/dev/null | sort -V | tail -n 1 || true)
  if [ -n "$APKSIGNER_JAR" ] && command -v java >/dev/null 2>&1; then
    if APKSIGNER_OUT=$(java -jar "$APKSIGNER_JAR" verify --print-certs "$APK_PATH" 2>&1); then
      RAW_DIGEST=$(printf '%s\n' "$APKSIGNER_OUT" | grep -m1 -E 'SHA-256 digest:' | sed -E 's/.*SHA-256 digest:[[:space:]]*//' || true)
      if [ -n "$RAW_DIGEST" ]; then
        ACTUAL_SHA=$(normalize_colons "$RAW_DIGEST" || true)
      fi
    fi
  fi
fi

# Fallback for v1-signed APKs when apksigner is unavailable
if [ -z "$ACTUAL_SHA" ] && command -v keytool >/dev/null 2>&1; then
  KEYTOOL_OUT=$(keytool -printcert -jarfile "$APK_PATH" 2>&1 || true)
  RAW_DIGEST=$(printf '%s\n' "$KEYTOOL_OUT" | grep -m1 'SHA256:' | sed -E 's/.*SHA256:[[:space:]]*//' || true)
  if [ -n "$RAW_DIGEST" ]; then
    ACTUAL_SHA=$(normalize_colons "$RAW_DIGEST" || true)
  fi
fi

echo "Verified output APK SHA-256: ${ACTUAL_SHA}"
if [ -z "$ACTUAL_SHA" ]; then
  echo "ERROR: Could not extract SHA-256 certificate digest from $APK_PATH"
  exit 1
fi

ACTUAL_HEX=$(printf '%s' "$ACTUAL_SHA" | tr -d ':')
if [ "$ACTUAL_HEX" != "$EXPECTED_HEX" ]; then
  echo "ERROR: Built APK certificate ($ACTUAL_SHA) does not match pinned $FINGERPRINT_FILE ($EXPECTED_SHA)"
  exit 1
fi

echo "PASS: Output APK certificate matches pinned permanent signing key ($EXPECTED_SHA)"
