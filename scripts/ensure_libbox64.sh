#!/usr/bin/env bash
# SnapVM Studio — Ensure Android Bionic ARM64 libbox64.so is present and verified.
# Usage:
#   bash scripts/ensure_libbox64.sh
#   bash scripts/ensure_libbox64.sh /path/to/custom/libbox64.so
set -euo pipefail

TARGET="${1:-app/src/main/jniLibs/arm64-v8a/libbox64.so}"
mkdir -p "$(dirname "$TARGET")"

verify_bionic_arm64_elf() {
  local elf_path="$1"
  python3 - "$elf_path" <<'PYEOF'
import os, struct, sys

path = sys.argv[1]
if not os.path.isfile(path):
    sys.exit(1)
size = os.path.getsize(path)
if size < 65536:
    print(f"Invalid libbox64.so size ({size} bytes; likely missing or LFS pointer)", file=sys.stderr)
    sys.exit(1)

with open(path, "rb") as f:
    hdr = f.read(64)
    if len(hdr) < 64 or hdr[:4] != b"\x7fELF":
        print("Invalid ELF magic", file=sys.stderr)
        sys.exit(1)
    if hdr[4] != 2:
        print(f"Not 64-bit ELF (ei_class={hdr[4]})", file=sys.stderr)
        sys.exit(1)
    e_machine, = struct.unpack_from("<H", hdr, 18)
    if e_machine != 183:
        print(f"Not ARM64 ELF (e_machine={e_machine})", file=sys.stderr)
        sys.exit(1)

    # Check PT_INTERP program header first, then fallback to scanning first 64 KB
    interp = b""
    e_phoff, = struct.unpack_from("<Q", hdr, 32)
    e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
    if e_phoff > 0 and e_phentsize >= 56 and e_phnum > 0:
        f.seek(e_phoff)
        for _ in range(e_phnum):
            ph = f.read(e_phentsize)
            if len(ph) < 56:
                break
            p_type, = struct.unpack_from("<I", ph, 0)
            if p_type == 3:  # PT_INTERP
                p_offset, = struct.unpack_from("<Q", ph, 8)
                p_filesz, = struct.unpack_from("<Q", ph, 32)
                if 0 < p_filesz <= 4096:
                    f.seek(p_offset)
                    interp = f.read(p_filesz).split(b"\x00", 1)[0]
                break

    if not interp:
        f.seek(0)
        head = f.read(65536)
        if b"/system/bin/linker64" in head:
            interp = b"/system/bin/linker64"

    if b"/system/bin/linker64" not in interp:
        print(f"Not Android Bionic linker target (interp={interp!r})", file=sys.stderr)
        sys.exit(1)

print(f"Verified Bionic ARM64 libbox64.so ({path}): size={size} bytes, interp={interp.decode('ascii', 'replace')}")
PYEOF
}

if verify_bionic_arm64_elf "$TARGET" 2>/dev/null; then
  exit 0
fi

echo "libbox64.so missing or invalid at '${TARGET}'; downloading verified Android Bionic ARM64 build..."

TMP_DIR=$(mktemp -d)
cleanup() {
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

CANDIDATE_URLS=(
  "https://github.com/StevenMXZ/Winlator-Contents/raw/refs/heads/main/Box64/box64-0.4.4.wcp"
  "https://github.com/StevenMXZ/Winlator-Contents/raw/refs/heads/main/Box64/box64-0.4.2-fix.wcp"
)

# Also dynamically query Winlator-Contents catalog in case filenames rotate
DYNAMIC_URL=$(curl -fsSL --connect-timeout 10 --max-time 20 \
  "https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json" 2>/dev/null \
  | python3 -c '
import json, sys
try:
    items = json.load(sys.stdin)
    urls = [i.get("remoteUrl", "") for i in items if str(i.get("type", "")).lower() == "box64" and i.get("remoteUrl")]
    if urls:
        print(urls[-1])
except Exception:
    pass
' 2>/dev/null || true)

if [ -n "${DYNAMIC_URL}" ]; then
  CANDIDATE_URLS+=("${DYNAMIC_URL}")
fi

extract_box64_from_wcp() {
  local archive="$1"
  local out_file="$2"
  python3 - "$archive" "$out_file" <<'PYEOF'
import io, os, shutil, subprocess, sys, tarfile, zipfile

archive, out_file = sys.argv[1], sys.argv[2]
with open(archive, "rb") as f:
    magic = f.read(8)

target_names = {"box64", "libbox64.so"}

def extract_from_tar_stream(tf):
    for m in tf.getmembers():
        if m.isfile() and os.path.basename(m.name) in target_names:
            src = tf.extractfile(m)
            if src is not None:
                with open(out_file, "wb") as dst:
                    shutil.copyfileobj(src, dst)
                print(f"Extracted {m.name} -> {out_file}")
                return True
    return False

if magic[:4] == b"PK\x03\x04":
    with zipfile.ZipFile(archive, "r") as zf:
        for info in zf.infolist():
            if not info.is_dir() and os.path.basename(info.filename) in target_names:
                with zf.open(info, "r") as src, open(out_file, "wb") as dst:
                    shutil.copyfileobj(src, dst)
                print(f"Extracted ZIP {info.filename} -> {out_file}")
                sys.exit(0)
    print("box64 binary not found inside ZIP archive", file=sys.stderr)
    sys.exit(1)

if magic[:6] == b"\xfd7zXZ\x00":
    with tarfile.open(archive, "r:xz") as tf:
        if extract_from_tar_stream(tf):
            sys.exit(0)
    print("box64 binary not found inside TAR.XZ archive", file=sys.stderr)
    sys.exit(1)

if magic[:2] == b"\x1f\x8b":
    with tarfile.open(archive, "r:gz") as tf:
        if extract_from_tar_stream(tf):
            sys.exit(0)
    print("box64 binary not found inside TAR.GZ archive", file=sys.stderr)
    sys.exit(1)

if magic[:4] == b"\x28\xb5\x2f\xfd":
    raw_tar = subprocess.check_output(["zstd", "-dc", archive])
    with tarfile.open(fileobj=io.BytesIO(raw_tar), mode="r:") as tf:
        if extract_from_tar_stream(tf):
            sys.exit(0)
    print("box64 binary not found inside TAR.ZST archive", file=sys.stderr)
    sys.exit(1)

if magic[:4] == b"\x7fELF":
    shutil.copyfile(archive, out_file)
    sys.exit(0)

print(f"Unsupported archive magic: {magic.hex()}", file=sys.stderr)
sys.exit(1)
PYEOF
}

DOWNLOADED=0
for url in "${CANDIDATE_URLS[@]}"; do
  echo "Trying Box64 source: ${url}"
  TMP_WCP="${TMP_DIR}/box64.wcp"
  TMP_OUT="${TMP_DIR}/libbox64.so.tmp"
  rm -f "$TMP_WCP" "$TMP_OUT"
  if curl -fsSL --retry 3 --retry-delay 2 --connect-timeout 15 --max-time 120 "$url" -o "$TMP_WCP"; then
    if extract_box64_from_wcp "$TMP_WCP" "$TMP_OUT" && verify_bionic_arm64_elf "$TMP_OUT"; then
      chmod 755 "$TMP_OUT"
      mv "$TMP_OUT" "$TARGET"
      DOWNLOADED=1
      break
    else
      echo "Warning: extracted binary from ${url} failed Bionic ARM64 ELF validation; trying next mirror..."
    fi
  else
    echo "Warning: failed to download ${url}; trying next mirror..."
  fi
done

if [ "$DOWNLOADED" -ne 1 ]; then
  echo "ERROR: Could not provision a verified Android Bionic ARM64 libbox64.so from any mirror."
  exit 1
fi

verify_bionic_arm64_elf "$TARGET"
