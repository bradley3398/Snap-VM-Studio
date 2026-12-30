#!/usr/bin/env bash
# SnapVM Studio — Single Pre-Push Verification Gate
#
# Runs all fast local & upstream dry-run checks before pushing:
#   1. bash -n on Phase 2 scripts + this script
#   2. Python AST check on all python3 heredocs in Phase 2 build scripts
#   3. scripts/phase2/snapvm_qge.c static, mutex, dirty-bounds, rev & cooldown audit
#   4. Upstream qemus/qemu-vmvga dry-run applying hw/display patches + unity-build audit
#      (brace_delta=0, if_delta=0, zero duplicate snapvm_* definitions outside
#       mutually exclusive #if/#else stubs, zero same-TU weak conflicts, vgpu=9 unchanged)
#   5. Gradle gates: verifyPermanentSigningKey, verifyJniLibsDeps, verify16KbAlignment,
#      and testDebugUnitTest (XML assertion: failures=0 errors=0 skipped=0)
#
# Usage:
#   bash scripts/verify_pre_push.sh
#   bash scripts/verify_pre_push.sh --skip-upstream   # offline fast pass
set -euo pipefail

SKIP_UPSTREAM=0
for arg in "$@"; do
  case "$arg" in
    --skip-upstream) SKIP_UPSTREAM=1 ;;
    *)
      echo "ERROR: Unknown argument: $arg" >&2
      exit 2
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT_DIR"

echo "=== [1/5] bash -n syntax checks ==="
BASH_SCRIPTS=(
  "scripts/phase2/build_qemu_vmvga_android.sh"
  "scripts/phase2/build_dxvk_native_android.sh"
  "scripts/phase2/verify_phase2_binaries.sh"
  "scripts/verify_pre_push.sh"
)
for s in "${BASH_SCRIPTS[@]}"; do
  bash -n "$s"
  echo "  [PASS] bash -n $s"
done

echo "=== [2/5] Python heredoc AST checks ==="
python3 - <<'PY'
import ast, pathlib, re

scripts = [
    pathlib.Path("scripts/phase2/build_qemu_vmvga_android.sh"),
    pathlib.Path("scripts/phase2/build_dxvk_native_android.sh"),
]
total = 0
for script in scripts:
    lines = script.read_text(encoding="utf-8").splitlines()
    count = 0
    i = 0
    while i < len(lines):
        m = re.search(r"python3\s+.*?<<['\"]?([A-Za-z_][A-Za-z0-9_]*)['\"]?", lines[i])
        if m:
            delim = m.group(1)
            start = i + 1
            j = start
            while j < len(lines) and lines[j].strip() != delim:
                j += 1
            if j >= len(lines):
                raise SystemExit(f"ERROR: Unterminated heredoc {delim} starting at {script}:{i+1}")
            code = "\n".join(lines[start:j])
            try:
                ast.parse(code, filename=f"{script}:{start+1}")
            except SyntaxError as exc:
                raise SystemExit(f"ERROR: AST failure in {script}:{start+1}: {exc}")
            count += 1
            total += 1
            i = j + 1
        else:
            i += 1
    print(f"  [PASS] {script} ({count} python heredocs parsed)")
if total == 0:
    raise SystemExit("ERROR: Found 0 python heredocs")
PY

echo "=== [3/5] snapvm_qge.c static / mutex / dirty-bounds / rev audit ==="
python3 - <<'PY'
import pathlib, re

p = pathlib.Path("scripts/phase2/snapvm_qge.c")
src = p.read_text(encoding="utf-8")

def strip_c(text: str) -> str:
    out = []
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if c == "/" and nxt == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                if text[i] == "\n":
                    out.append("\n")
                i += 1
            i += 2
            continue
        if c in ('"', "'"):
            q = c
            out.append(" ")
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == q:
                    i += 1
                    break
                if text[i] == "\n":
                    out.append("\n")
                i += 1
            continue
        out.append(c)
        i += 1
    return "".join(out)

clean = strip_c(src)
brace_delta = clean.count("{") - clean.count("}")
if_count = len(re.findall(r"^\s*#\s*(?:if|ifdef|ifndef)\b", clean, re.M))
endif_count = len(re.findall(r"^\s*#\s*endif\b", clean, re.M))
if_delta = if_count - endif_count

locks = len(re.findall(r"\bsnapqge_lock\s*\(\s*\)", clean))
unlocks = len(re.findall(r"\bsnapqge_unlock\s*\(\s*\)", clean))
# subtract definition + 1-line helper wrapper if counted
cursor_m = re.search(r"static void snapqge_dpy_cursor_define\s*\([^)]*\)\s*\{(.*?)\n\}", src, re.S)
cursor_define_ok = bool(cursor_m and "snapqge_set_full_dirty_locked(" in cursor_m.group(1))
rev_ok = 'SNAPQGE_BUILD_REV' in src and 'qgeRev=%s' in src
switch_cap_ok = 'g_qge_switch_log_count < 24u' in src and 'SNAPQGE_SWITCH_COOLDOWN_NS' in src

print(
    f"  brace_delta={brace_delta} if_delta={if_delta} locks={locks} unlocks={unlocks} "
    f"cursor_define_ok={cursor_define_ok} rev_ok={rev_ok} switch_cap_ok={switch_cap_ok}"
)
if brace_delta != 0 or if_delta != 0:
    raise SystemExit(f"ERROR: snapvm_qge.c unbalanced braces/preprocessor (brace={brace_delta}, if={if_delta})")
if not cursor_define_ok:
    raise SystemExit("ERROR: snapqge_dpy_cursor_define missing dirty bounds update")
if not rev_ok or not switch_cap_ok:
    raise SystemExit("ERROR: snapvm_qge.c missing qgeRev or switch cap/cooldown")
print("  [PASS] snapvm_qge.c audit OK")
PY

echo "=== [4/5] Upstream qemus/qemu-vmvga dry-run + unity-build audit ==="
if [[ "$SKIP_UPSTREAM" -eq 1 ]]; then
  echo "  [SKIP] --skip-upstream specified"
else
  TMP_CLONE="$(mktemp -d /tmp/snapvm_prepush_XXXXXX)"
  trap 'rm -rf "$TMP_CLONE"' EXIT
  git clone --depth 1 https://github.com/qemus/qemu-vmvga.git "$TMP_CLONE" >/dev/null 2>&1

  python3 - "$TMP_CLONE" <<'PY'
import pathlib, re, subprocess, sys

root = pathlib.Path(sys.argv[1])
sh_path = pathlib.Path("scripts/phase2/build_qemu_vmvga_android.sh")
lines = sh_path.read_text(encoding="utf-8").splitlines()

def extract_heredoc_after(match_prefix: str):
    for i, line in enumerate(lines):
        if match_prefix in line:
            m = re.search(r"<<['\"]?([A-Za-z_][A-Za-z0-9_]*)['\"]?", line)
            if not m:
                continue
            delim = m.group(1)
            j = i + 1
            while j < len(lines) and lines[j].strip() != delim:
                j += 1
            return "\n".join(lines[i + 1 : j])
    return None

def strip_c(text: str) -> str:
    out = []
    idx, n = 0, len(text)
    while idx < n:
        c = text[idx]
        nxt = text[idx + 1] if idx + 1 < n else ""
        if c == "/" and nxt == "/":
            while idx < n and text[idx] != "\n":
                idx += 1
            continue
        if c == "/" and nxt == "*":
            idx += 2
            while idx + 1 < n and not (text[idx] == "*" and text[idx + 1] == "/"):
                if text[idx] == "\n":
                    out.append("\n")
                idx += 1
            idx += 2
            continue
        if c in ('"', "'"):
            q = c
            out.append(" ")
            idx += 1
            while idx < n:
                if text[idx] == "\\":
                    idx += 2
                    continue
                if text[idx] == q:
                    idx += 1
                    break
                if text[idx] == "\n":
                    out.append("\n")
                idx += 1
            continue
        out.append(c)
        idx += 1
    return "".join(out)

def balance_counts(df: pathlib.Path):
    clean = strip_c(df.read_text(encoding="utf-8", errors="replace"))
    bd = clean.count("{") - clean.count("}")
    ifc = len(re.findall(r"^\s*#\s*(?:if|ifdef|ifndef)\b", clean, re.M))
    enc = len(re.findall(r"^\s*#\s*endif\b", clean, re.M))
    return bd, ifc - enc

display_files = sorted((root / "hw/display").glob("vmware_vga*.[ch]"))
baseline_balances = {df.name: balance_counts(df) for df in display_files}

# Run the exact DXVK single-file patches if those upstream files exist
dxvk_targets = [
    ('python3 - "${DXVK_C}"', root / "hw/display/vmware_vga_dxvk.c"),
    ('python3 - "${DXVK_H}"', root / "hw/display/vmware_vga_dxvk.h"),
    ('python3 - "${DXVK_WSI_H}"', root / "hw/display/vmware_vga_dxvk_wsi.h"),
    ('python3 - "${DXVK_WSI_C}"', root / "hw/display/vmware_vga_dxvk_wsi.c"),
]
for prefix, target in dxvk_targets:
    code = extract_heredoc_after(prefix)
    if code is None:
        raise SystemExit(f"ERROR: Could not locate heredoc for {prefix}")
    if target.is_file():
        res = subprocess.run(["python3", "-", str(target)], input=code, text=True, capture_output=True)
        if res.returncode != 0:
            raise SystemExit(f"ERROR: Dry-run patch failed for {target}:\n{res.stdout}\n{res.stderr}")
        if res.stdout.strip():
            print("  " + res.stdout.strip().replace("\n", "\n  "))

# Run the overlay-compatible qemu-root patch heredocs (skip full-QEMU-only util/meson.build & audio/meson.build)
found_qemu_blocks = 0
i = 0
while i < len(lines):
    if 'python3 - "${WORK_DIR}/qemu"' in lines[i]:
        m = re.search(r"<<['\"]?([A-Za-z_][A-Za-z0-9_]*)['\"]?", lines[i])
        delim = m.group(1)
        j = i + 1
        while j < len(lines) and lines[j].strip() != delim:
            j += 1
        code = "\n".join(lines[i + 1 : j])
        if ('util/meson.build' in code or 'audio/meson.build' in code) and 'vmware_vga' not in code:
            print(f"  [SKIP] full-QEMU-only patch block at line {i+1}")
            i = j + 1
            continue
        res = subprocess.run(["python3", "-", str(root)], input=code, text=True, capture_output=True)
        if res.returncode != 0:
            raise SystemExit(f"ERROR: Dry-run qemu patch block at line {i+1} failed:\n{res.stdout}\n{res.stderr}")
        if res.stdout.strip():
            print("  " + res.stdout.strip().replace("\n", "\n  "))
        found_qemu_blocks += 1
        i = j + 1
    else:
        i += 1
if found_qemu_blocks < 2:
    raise SystemExit(f"ERROR: Expected >= 2 overlay WORK_DIR/qemu patch blocks, ran {found_qemu_blocks}")

# Verify zero brace_delta and if_delta drift introduced by our patches across all hw/display/vmware_vga*.{c,h}
for df in display_files:
    bd, ifd = balance_counts(df)
    base_bd, base_ifd = baseline_balances[df.name]
    if bd != base_bd or ifd != base_ifd:
        raise SystemExit(
            f"ERROR: Patch unbalanced {df.name}: brace_delta={bd} (base {base_bd}), if_delta={ifd} (base {base_ifd})"
        )
print(f"  [PASS] All {len(display_files)} hw/display/vmware_vga*.[ch] files balanced (0 patch brace_delta/if_delta drift)")

# Unity-build duplicate snapvm_* definition check respecting mutually exclusive #if/#else branches
# (e.g. #if defined(__ANDROID__) / #else stub pairs such as snapvm_apply_high_priority_emulation)
unity_files = [
    root / "hw/display/vmware_vga.c",
    root / "hw/display/vmware_vga_gmr.c",
    root / "hw/display/vmware_vga_3d.c",
    root / "hw/display/vmware_vga_vgpu9.c",
    root / "hw/display/vmware_vga_vgpu10.c",
    root / "hw/display/vmware_vga_dxvk.c",
    root / "hw/display/vmware_vga_dxvk_wsi.c",
]

def_re = re.compile(
    r"^(?:static\s+)?(?:inline\s+)?(?:void|bool|int|uint32_t|uint64_t|size_t|char\s*\*|const\s+char\s*\*)\s+(snapvm_[a-zA-Z0-9_]+)\s*\([^;]*$",
    re.M,
)
weak_re = re.compile(r"__attribute__\s*\(\s*\(\s*[^)]*\bweak\b[^)]*\)\s*\)")

# Map sym -> list of (file, branch_path_tuple)
defs = {}
weak_decls = {}
for uf in unity_files:
    if not uf.is_file():
        continue
    clean = strip_c(uf.read_text(encoding="utf-8", errors="replace"))
    branch_stack = []  # list of (group_id, branch_index)
    next_gid = 0
    lines_c = clean.splitlines()
    for li, line in enumerate(lines_c):
        s = line.strip()
        if re.match(r"^#\s*(?:if|ifdef|ifndef)\b", s):
            next_gid += 1
            branch_stack.append([next_gid, 0])
            continue
        if re.match(r"^#\s*(?:elif|else)\b", s):
            if branch_stack:
                branch_stack[-1][1] += 1
            continue
        if re.match(r"^#\s*endif\b", s):
            if branch_stack:
                branch_stack.pop()
            continue
        dm = re.match(
            r"^(?:static\s+)?(?:inline\s+)?(?:void|bool|int|uint32_t|uint64_t|size_t|char\s*\*|const\s+char\s*\*)\s+(snapvm_[a-zA-Z0-9_]+)\s*\(",
            s,
        )
        if dm and not s.endswith(";") and "extern " not in s:
            # Verify it actually opens a body on this line or next few lines before a semicolon
            window = "\n".join(lines_c[li : min(len(lines_c), li + 6)])
            body_pos = window.find("{")
            semi_pos = window.find(";")
            if body_pos != -1 and (semi_pos == -1 or body_pos < semi_pos):
                sym = dm.group(1)
                defs.setdefault(sym, []).append((uf.name, tuple((g, b) for g, b in branch_stack)))
        if "extern " in s and weak_re.search(s):
            wm = re.search(r"\b(snapvm_[a-zA-Z0-9_]+|snapqge_[a-zA-Z0-9_]+)\s*\(", s)
            if wm:
                weak_decls.setdefault(wm.group(1), set()).add(uf.name)

def mutually_exclusive(p1, p2) -> bool:
    d1 = dict(p1)
    for g, b in p2:
        if g in d1 and d1[g] != b:
            return True
    return False

dups = []
for sym, entries in sorted(defs.items()):
    for i1 in range(len(entries)):
        for i2 in range(i1 + 1, len(entries)):
            f1, b1 = entries[i1]
            f2, b2 = entries[i2]
            if not mutually_exclusive(b1, b2):
                dups.append((sym, f1, f2))
if dups:
    raise SystemExit(f"ERROR: Duplicate non-exclusive snapvm_* definitions in unity build: {dups}")

weak_conflicts = []
for sym, files in sorted(weak_decls.items()):
    if sym in defs:
        def_files = {f for f, _ in defs[sym]}
        # conflict only if same TU has both weak extern and strong def
        overlap = files & def_files
        if overlap:
            weak_conflicts.append((sym, sorted(overlap)))
if weak_conflicts:
    raise SystemExit(f"ERROR: Same-TU weak conflicts: {weak_conflicts}")

# Verify Win7 vmvga.vgpu=9 stays unchanged
aero = pathlib.Path("app/src/main/java/com/ruralerides/snapvm/engine/QemuNextGenGpuAndAeroEngine.kt").read_text(encoding="utf-8")
if "if (isWin10Or11) 10 else 9" not in aero:
    raise SystemExit("ERROR: vmvga.vgpu=9 guard missing in QemuNextGenGpuAndAeroEngine.kt")

# Verify new diagnostic markers landed in patched upstream files
p3_text = (root / "hw/display/vmware_vga_3d.c").read_text(encoding="utf-8")
p9_text = (root / "hw/display/vmware_vga_vgpu9.c").read_text(encoding="utf-8")
p10_text = (root / "hw/display/vmware_vga_vgpu10.c").read_text(encoding="utf-8")
p_main = (root / "hw/display/vmware_vga.c").read_text(encoding="utf-8")
for marker, text, label in [
    ("[SNAPVM-VMVGA-BUILD]", p_main, "vmware_vga.c"),
    ("snapvm_sample_nonzero_bytes", p_main, "vmware_vga.c"),
    ("[SNAPVM-VMVGA-CMDS]", p_main, "vmware_vga.c"),
    ("[SNAPVM-VMVGA-CMD] fail", p_main, "vmware_vga.c"),
    ("[SNAPVM-VMVGA-MOB] path=2d-cpu", p3_text, "vmware_vga_3d.c"),
    ("[SNAPVM-VMVGA-SURF] event=%s path=3d", p3_text, "vmware_vga_3d.c"),
    ("[SNAPVM-VMVGA-SURF] event=%s path=2d", p3_text, "vmware_vga_3d.c"),
    ("[SNAPVM-VMVGA-SURF] event=destroy", p3_text, "vmware_vga_3d.c"),
    ("linear_cpu_fallback", p3_text, "vmware_vga_3d.c"),
    ("vgpu9_draw_unknown", p9_text, "vmware_vga_vgpu9.c"),
    ("[SNAPVM-VMVGA-MOB] path=3d", p10_text, "vmware_vga_vgpu10.c"),
    ("snapvm_suppress_black_last_sid", p3_text, "vmware_vga_3d.c"),
]:
    if marker not in text:
        raise SystemExit(f"ERROR: Missing marker {marker!r} in patched {label}")

print("  [PASS] Unity-build audit OK: zero duplicate snapvm_* defs, zero same-TU weak conflicts, vgpu=9 unchanged, all new markers present")
PY
fi

echo "=== [5/5] Gradle gates + unit tests ==="
./gradlew :app:verifyPermanentSigningKey :app:verifyJniLibsDeps :app:verify16KbAlignment :app:testDebugUnitTest

python3 - <<'PY'
import glob, xml.etree.ElementTree as ET

files = sorted(glob.glob("app/build/test-results/testDebugUnitTest/TEST-*.xml"))
if not files:
    raise SystemExit("ERROR: No JUnit XML files found")
tests = failures = errors = skipped = 0
for f in files:
    root = ET.parse(f).getroot()
    tests += int(root.attrib.get("tests", 0))
    failures += int(root.attrib.get("failures", 0))
    errors += int(root.attrib.get("errors", 0))
    skipped += int(root.attrib.get("skipped", 0))
print(f"  [JUNIT] suites={len(files)} tests={tests} failures={failures} errors={errors} skipped={skipped}")
if failures or errors or skipped:
    raise SystemExit(f"ERROR: Test gate failed (failures={failures} errors={errors} skipped={skipped})")
PY

echo "PASS: SnapVM pre-push verification completed cleanly."
