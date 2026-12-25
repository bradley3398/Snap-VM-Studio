#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-only
# SnapVM Studio — Sync genuine Termux aarch64 VirGL + ANGLE .deb binaries into jniLibs/arm64-v8a/
# Preserves SnapVM-patched libvirglrenderer.so (libvulkan.so) and libepoxy.so (unversioned GLESv2)
# unless --overwrite-patched is passed. Skips 4 KB-aligned vulkan-loader-android/libvulkan.so.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET_DIR="${REPO_ROOT}/app/src/main/jniLibs/arm64-v8a"
OVERWRITE_PATCHED=0
ANGLE_BACKEND="gl"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --overwrite-patched) OVERWRITE_PATCHED=1; shift ;;
    --angle-backend) ANGLE_BACKEND="$2"; shift 2 ;;
    *) echo "Unknown flag: $1" >&2; exit 2 ;;
  esac
done

MIRRORS=(
  "https://packages-cf.termux.dev/apt/termux-main"
  "https://packages.termux.dev/apt/termux-main"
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

python3 - "${PACKAGES_FILE}" "${ACTIVE_MIRROR}" "${TARGET_DIR}" "${WORK_DIR}" "${ANGLE_BACKEND}" "${OVERWRITE_PATCHED}" <<'PY'
import hashlib, os, shutil, struct, subprocess, sys

pkg_file, mirror, target_dir, work_dir, angle_backend, overwrite_patched = sys.argv[1:]
overwrite_patched = overwrite_patched == "1"

wanted_pkgs = ["virglrenderer-bin", "virglrenderer-android", "angle-android", "libepoxy"]
meta = {}
text = open(pkg_file, "r", encoding="utf-8", errors="ignore").read()
for block in text.split("\n\n"):
    fields = {}
    for line in block.splitlines():
        if ": " in line:
            k, v = line.split(": ", 1)
            fields[k.strip()] = v.strip()
    pkg = fields.get("Package")
    if pkg in wanted_pkgs:
        meta[pkg] = fields

missing = [p for p in wanted_pkgs if p not in meta]
if missing:
    raise SystemExit(f"ERROR: Missing Termux packages in index: {missing}")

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

ext_dirs = {}
for pkg in wanted_pkgs:
    info = meta[pkg]
    deb_url = f"{mirror}/{info['Filename']}"
    deb_path = os.path.join(work_dir, f"{pkg}.deb")
    print(f"Downloading {pkg} ({info['Version']}) from {deb_url} ...")
    subprocess.run(["curl", "-fsSL", "--max-time", "60", deb_url, "-o", deb_path], check=True)
    expected_sha = info.get("SHA256", "").lower()
    if expected_sha:
        actual_sha = hashlib.sha256(open(deb_path, "rb").read()).hexdigest().lower()
        if actual_sha != expected_sha:
            raise SystemExit(f"ERROR: SHA256 mismatch for {pkg}: expected {expected_sha}, got {actual_sha}")
    ext_dir = os.path.join(work_dir, f"ext_{pkg}")
    os.makedirs(ext_dir, exist_ok=True)
    subprocess.run(["dpkg-deb", "-x", deb_path, ext_dir], check=True)
    ext_dirs[pkg] = os.path.join(ext_dir, "data/data/com.termux/files/usr")

os.makedirs(target_dir, exist_ok=True)
copies = [
    (os.path.join(ext_dirs["virglrenderer-bin"], "libexec/virglrenderer/virgl_test_server"), "libvirgl_test_server_android.so", True),
    (os.path.join(ext_dirs["virglrenderer-bin"], "libexec/virglrenderer/virgl_test_server"), "libvirgl_test_server.so", True),
    (os.path.join(ext_dirs["virglrenderer-bin"], "libexec/virglrenderer/virgl_render_server"), "libvirgl_render_server.so", True),
    (os.path.join(ext_dirs["virglrenderer-bin"], "libexec/virglrenderer/libvirglrenderer.so"), "libvirglrenderer.so", overwrite_patched),
    (os.path.join(ext_dirs["libepoxy"], "lib/libepoxy.so"), "libepoxy.so", overwrite_patched),
    (os.path.join(ext_dirs["angle-android"], f"opt/angle-android/{angle_backend}/libEGL_angle.so"), "libEGL_angle.so", True),
    (os.path.join(ext_dirs["angle-android"], f"opt/angle-android/{angle_backend}/libGLESv1_CM_angle.so"), "libGLESv1_CM_angle.so", True),
    (os.path.join(ext_dirs["angle-android"], f"opt/angle-android/{angle_backend}/libGLESv2_angle.so"), "libGLESv2_angle.so", True),
    (os.path.join(ext_dirs["angle-android"], f"opt/angle-android/{angle_backend}/libfeature_support_angle.so"), "libfeature_support_angle.so", True),
]
for src, out_name, should_copy in copies:
    dst = os.path.join(target_dir, out_name)
    if not should_copy and os.path.isfile(dst):
        print(f"PRESERVED patched: {dst}")
        continue
    if not os.path.isfile(src):
        raise SystemExit(f"ERROR: Missing expected binary: {src}")
    if not check_16kb_aligned(src):
        raise SystemExit(f"ERROR: {out_name} is NOT 16 KB (0x4000) ELF aligned!")
    shutil.copy2(src, dst)
    os.chmod(dst, 0o755)
    print(f"UPDATED (16KB verified): {dst} ({os.path.getsize(dst) // 1024} KB)")
PY
bash "${REPO_ROOT}/scripts/check_16kb_alignment.sh" "${TARGET_DIR}"
