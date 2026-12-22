#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-only
# SnapVM Studio — Sync genuine Termux Android QEMU .deb packages into jniLibs/arm64-v8a/
# Supports --check-only and --min-version <X.Y.Z> (default: 11.2.0).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET_DIR="${REPO_ROOT}/app/src/main/jniLibs/arm64-v8a"
MIN_VERSION="11.2.0"
CHECK_ONLY=0
FORCE=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --check-only) CHECK_ONLY=1; shift ;;
    --force) FORCE=1; shift ;;
    --min-version) MIN_VERSION="$2"; shift 2 ;;
    *) echo "Unknown flag: $1" >&2; exit 2 ;;
  esac
done

MIRRORS=(
  "https://packages.termux.dev/apt/termux-main"
  "https://packages-cf.termux.dev/apt/termux-main"
  "https://grimler.se/termux/termux-main"
)

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

ACTIVE_MIRROR=""
PACKAGES_FILE="${WORK_DIR}/Packages"
for m in "${MIRRORS[@]}"; do
  if curl -fsSL --max-time 20 "${m}/dists/stable/main/binary-aarch64/Packages.gz" | zcat > "${PACKAGES_FILE}" 2>/dev/null; then
    ACTIVE_MIRROR="${m}"
    break
  fi
done

if [[ -z "${ACTIVE_MIRROR}" ]]; then
  echo "ERROR: Unable to reach any Termux APT mirror." >&2
  exit 1
fi
echo "Connected to Termux mirror: ${ACTIVE_MIRROR}"

python3 - "${PACKAGES_FILE}" "${MIN_VERSION}" "${ACTIVE_MIRROR}" "${TARGET_DIR}" "${WORK_DIR}" "${CHECK_ONLY}" "${FORCE}" <<'PY'
import hashlib, os, re, shutil, struct, subprocess, sys, urllib.request

pkg_file, min_ver, mirror, target_dir, work_dir, check_only, force = sys.argv[1:]
check_only = check_only == "1"
force = force == "1"

def parse_ver_tuple(v: str):
    v = v.split(":", 1)[-1].split("-", 1)[0]
    nums = [int(x) for x in re.findall(r"\d+", v)[:3]]
    while len(nums) < 3:
        nums.append(0)
    return tuple(nums)

wanted = {
    "qemu-system-aarch64-headless": ("bin/qemu-system-aarch64", "libqemu-system-aarch64.so"),
    "qemu-system-x86-64-headless": ("bin/qemu-system-x86_64", "libqemu-system-x86_64.so"),
    "qemu-system-i386-headless": ("bin/qemu-system-i386", "libqemu-system-i386.so"),
    "qemu-utils": ("bin/qemu-img", "libqemu-img.so"),
}

meta = {}
text = open(pkg_file, "r", encoding="utf-8", errors="ignore").read()
for block in text.split("\n\n"):
    fields = {}
    for line in block.splitlines():
        if ": " in line:
            k, v = line.split(": ", 1)
            fields[k.strip()] = v.strip()
    pkg = fields.get("Package")
    if pkg in wanted:
        meta[pkg] = fields

missing = [p for p in wanted if p not in meta]
if missing:
    raise SystemExit(f"ERROR: Missing Termux packages in index: {missing}")

for pkg, info in meta.items():
    print(f"  {pkg}: {info['Version']} ({info['Filename']})")

ver_str = meta["qemu-system-aarch64-headless"]["Version"]
avail_tuple = parse_ver_tuple(ver_str)
req_tuple = parse_ver_tuple(min_ver)
print(f"Termux live QEMU version: {avail_tuple[0]}.{avail_tuple[1]}.{avail_tuple[2]} (requested >= {min_ver})")

if avail_tuple < req_tuple and not force:
    print(f"STATUS: Termux has not yet published QEMU {min_ver} (currently {ver_str}). No files modified.")
    sys.exit(0)

if check_only:
    print("STATUS: Target version is available on Termux mirror (--check-only set).")
    sys.exit(0)

def check_16kb_aligned(path: str) -> bool:
    with open(path, "rb") as f:
        hdr = f.read(64)
        if hdr[:4] != b"\x7fELF" or hdr[4] != 2:
            return False
        e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
        f.seek(e_phoff)
        for _ in range(e_phnum):
            ph = f.read(e_phentsize)
            p_type = struct.unpack_from("<I", ph, 0)[0]
            p_align = struct.unpack_from("<Q", ph, 48)[0]
            if p_type == 1 and p_align < 16384:
                return False
    return True

os.makedirs(target_dir, exist_ok=True)
for pkg, (inner_rel, out_so) in wanted.items():
    info = meta[pkg]
    deb_url = f"{mirror}/{info['Filename']}"
    deb_path = os.path.join(work_dir, f"{pkg}.deb")
    print(f"Downloading {deb_url} ...")
    urllib.request.urlretrieve(deb_url, deb_path)

    expected_sha = info.get("SHA256", "").lower()
    if expected_sha:
        actual_sha = hashlib.sha256(open(deb_path, "rb").read()).hexdigest().lower()
        if actual_sha != expected_sha:
            raise SystemExit(f"ERROR: SHA256 mismatch for {pkg}: expected {expected_sha}, got {actual_sha}")

    ext_dir = os.path.join(work_dir, f"ext_{pkg}")
    os.makedirs(ext_dir, exist_ok=True)
    subprocess.run(["dpkg-deb", "-x", deb_path, ext_dir], check=True)
    src_bin = os.path.join(ext_dir, "data/data/com.termux/files/usr", inner_rel)
    if not os.path.isfile(src_bin):
        raise SystemExit(f"ERROR: Expected binary not found in {pkg}: {src_bin}")
    if not check_16kb_aligned(src_bin):
        raise SystemExit(f"ERROR: {out_so} from {pkg} is NOT 16 KB (0x4000) ELF aligned!")
    dst_so = os.path.join(target_dir, out_so)
    shutil.copy2(src_bin, dst_so)
    print(f"UPDATED (16KB verified): {dst_so} ({os.path.getsize(dst_so) // 1024} KB)")
PY
