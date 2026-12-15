#!/usr/bin/env bash
# Helper to inspect a .jks upload keystore's SHA-1 fingerprint and base64-encode it
# for GitHub Actions secret `KEYSTORE_BASE64`.
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: bash scripts/encode_keystore_for_github.sh <path-to-upload-key.jks> [alias=upload]"
  exit 1
fi

JKS_PATH="$1"
ALIAS="${2:-upload}"

if [ ! -f "$JKS_PATH" ]; then
  echo "ERROR: Keystore not found: $JKS_PATH"
  exit 1
fi

echo "=== Keystore Certificate Fingerprints (alias: $ALIAS) ==="
keytool -list -v -keystore "$JKS_PATH" -alias "$ALIAS" | grep -E "Alias name:|SHA1:|SHA256:" || true
echo ""
echo "=== Base64 output for GitHub Secret KEYSTORE_BASE64 ==="
if base64 --help 2>&1 | grep -q -- "-w"; then
  base64 -w 0 "$JKS_PATH"
else
  base64 "$JKS_PATH" | tr -d '\n'
fi
echo ""
