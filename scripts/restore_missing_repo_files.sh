#!/usr/bin/env bash
# SnapVM Studio — Self-healing repository integrity guard for CI.
# If an incremental sync commit dropped untouched project files (e.g., settings.gradle.kts,
# build.gradle.kts, gradle/libs.versions.toml, app/src/main/jniLibs, app/src/main/res, docs/screenshots),
# this script restores ONLY the missing files from the most recent complete ancestor commit
# without ever overwriting any newer files present in HEAD.
#
# Usage:
#   bash scripts/restore_missing_repo_files.sh
#   bash scripts/restore_missing_repo_files.sh --commit-and-push
set -euo pipefail

COMMIT_AND_PUSH=0
if [ "${1:-}" = "--commit-and-push" ]; then
  COMMIT_AND_PUSH=1
fi

needs_restore=0
for req in \
  "settings.gradle.kts" \
  "build.gradle.kts" \
  "gradle/libs.versions.toml" \
  "app/signing-fingerprint.txt" \
  "app/src/main/res" \
  "app/src/main/assets/catalog.json" \
  "docs/screenshots"; do
  if [ ! -e "$req" ]; then
    echo "Notice: required project path missing in checkout: ${req}"
    needs_restore=1
  fi
done

# Also check bundled native libraries count (expect >= 100 arm64-v8a .so files)
SO_COUNT=0
if [ -d "app/src/main/jniLibs/arm64-v8a" ]; then
  SO_COUNT=$(find app/src/main/jniLibs/arm64-v8a -maxdepth 1 -type f -name "*.so" | wc -l | tr -d '[:space:]')
fi
if [ "${SO_COUNT}" -lt 100 ]; then
  echo "Notice: expected >= 100 arm64-v8a .so libraries in checkout, found ${SO_COUNT}."
  needs_restore=1
fi

# Also check for truncated ELF64 native libraries (e.g., partial snapshot sync)
TRUNC_COUNT=0
if [ -d "app/src/main/jniLibs/arm64-v8a" ] && command -v python3 >/dev/null 2>&1; then
  TRUNC_COUNT=$(python3 - <<'PY'
import glob, os, struct, sys
bad = 0
for p in sorted(glob.glob("app/src/main/jniLibs/arm64-v8a/*.so")):
    sz = os.path.getsize(p)
    with open(p, "rb") as f:
        hdr = f.read(64)
        if len(hdr) < 64 or hdr[:4] != b"\x7fELF" or hdr[4] != 2:
            continue
        e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
        e_shoff = struct.unpack_from("<Q", hdr, 40)[0]
        e_phentsize, e_phnum, e_shentsize, e_shnum = struct.unpack_from("<HHHH", hdr, 54)
        need = max(
            e_phoff + e_phentsize * e_phnum if e_phoff else 0,
            e_shoff + e_shentsize * e_shnum if e_shoff else 0,
        )
        for i in range(e_phnum):
            f.seek(e_phoff + i * e_phentsize)
            ph = f.read(56)
            if len(ph) == 56:
                p_type, _, p_offset, _, _, p_filesz, _, _ = struct.unpack_from("<IIQQQQQQ", ph, 0)
                if p_type == 1:
                    need = max(need, p_offset + p_filesz)
    if need > sz:
        print(f"Notice: truncated ELF64 lib {os.path.basename(p)} (size={sz} < expected>={need})", file=sys.stderr)
        bad += 1
print(bad)
PY
)
fi
if [ "${TRUNC_COUNT}" -gt 0 ]; then
  echo "Notice: found ${TRUNC_COUNT} truncated arm64-v8a .so file(s) in checkout."
  needs_restore=1
fi

if [ "${needs_restore}" -eq 0 ]; then
  echo "Repository tree is complete (Gradle root files, resources, ${SO_COUNT} intact native libs, and docs verified)."
  exit 0
fi

if ! git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  echo "ERROR: Required project files are missing and current directory is not a git repository."
  exit 1
fi

BASE_COMMIT=""
while IFS= read -r sha; do
  [ -z "$sha" ] && continue
  if git cat-file -e "${sha}:settings.gradle.kts" 2>/dev/null \
    && git cat-file -e "${sha}:build.gradle.kts" 2>/dev/null \
    && git cat-file -e "${sha}:gradle/libs.versions.toml" 2>/dev/null \
    && git cat-file -e "${sha}:app/signing-fingerprint.txt" 2>/dev/null; then
    BASE_COMMIT="$sha"
    break
  fi
done < <(git rev-list --max-count=300 HEAD; git rev-list --max-count=300 --all)

if [ -z "$BASE_COMMIT" ]; then
  echo "ERROR: Could not find a complete ancestor commit containing settings.gradle.kts, build.gradle.kts, and gradle/libs.versions.toml."
  echo "Make sure actions/checkout@v4 uses 'fetch-depth: 0' and push the full project tree."
  exit 1
fi

echo "Found complete ancestor commit: ${BASE_COMMIT}"

python3 - "$BASE_COMMIT" <<'PYEOF'
import os, subprocess, sys

base = sys.argv[1]
raw = subprocess.check_output(["git", "ls-tree", "-r", "-z", "--name-only", base])
paths = [p.decode("utf-8", "surrogateescape") for p in raw.split(b"\x00") if p]

missing = []
for p in paths:
    if not os.path.lexists(p):
        missing.append(p)
    elif p.startswith("app/src/main/jniLibs/arm64-v8a/") and p.endswith(".so") and os.path.isfile(p):
        import struct
        sz = os.path.getsize(p)
        with open(p, "rb") as f:
            hdr = f.read(64)
            if len(hdr) >= 64 and hdr[:4] == b"\x7fELF" and hdr[4] == 2:
                e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
                e_shoff = struct.unpack_from("<Q", hdr, 40)[0]
                e_phentsize, e_phnum, e_shentsize, e_shnum = struct.unpack_from("<HHHH", hdr, 54)
                need = max(
                    e_phoff + e_phentsize * e_phnum if e_phoff else 0,
                    e_shoff + e_shentsize * e_shnum if e_shoff else 0,
                )
                for i in range(e_phnum):
                    f.seek(e_phoff + i * e_phentsize)
                    ph = f.read(56)
                    if len(ph) == 56:
                        p_type, _, p_offset, _, _, p_filesz, _, _ = struct.unpack_from("<IIQQQQQQ", ph, 0)
                        if p_type == 1:
                            need = max(need, p_offset + p_filesz)
                if need > sz:
                    missing.append(p)

print(f"Ancestor commit {base[:10]} has {len(paths)} files; restoring {len(missing)} missing/truncated files (preserving all newer intact HEAD files)...")
chunk_size = 150
for i in range(0, len(missing), chunk_size):
    chunk = missing[i:i + chunk_size]
    subprocess.check_call(["git", "checkout", base, "--", *chunk])

print(f"Successfully restored {len(missing)} missing files from {base[:10]}.")
PYEOF

if [ ! -f debug.keystore.base64 ] && [ -f app/debug.keystore.base64 ]; then
  cp app/debug.keystore.base64 debug.keystore.base64
fi

for req in "settings.gradle.kts" "build.gradle.kts" "gradle/libs.versions.toml" "app/signing-fingerprint.txt"; do
  if [ ! -f "$req" ]; then
    echo "ERROR: Restore verification failed — still missing ${req}"
    exit 1
  fi
done

if [ "${COMMIT_AND_PUSH}" -eq 1 ]; then
  # Never try to push .github/workflows/* using default GITHUB_TOKEN (requires 'workflows' permission)
  git reset -q HEAD -- .github/workflows/ 2>/dev/null || true
  if [ -f debug.keystore.base64 ]; then
    git add debug.keystore.base64 2>/dev/null || true
  fi
  if ! git diff --cached --quiet; then
    BRANCH_NAME="${GITHUB_REF#refs/heads/}"
    echo "Permanently committing restored files back to branch '${BRANCH_NAME}'..."
    git config user.name "github-actions[bot]"
    git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
    if git commit -m "chore(repo): restore untouched project files from ${BASE_COMMIT:0:10} [skip ci]"; then
      if git push origin "HEAD:${BRANCH_NAME}"; then
        echo "Successfully healed remote branch '${BRANCH_NAME}' with all missing project files."
      else
        echo "Warning: could not push restored commit back to '${BRANCH_NAME}' (e.g., branch protection); continuing CI build with restored workspace."
      fi
    fi
  fi
else
  # Keep git index clean during read-only CI runs
  git reset -q HEAD 2>/dev/null || true
fi
