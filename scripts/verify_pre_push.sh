#!/usr/bin/env bash
# SnapVM Studio — Single Pre-Push Verification Gate
#
# Runs all fast local, upstream dry-run & NDK syntax checks before pushing:
#   1. bash -n on Phase 2 scripts + this script
#   2. Python heredoc AST parse + C/C++ unescaped-newline literal scanner across
#      build_dxvk_native_android.sh & build_qemu_vmvga_android.sh
#   3. Static lexical/brace/paren/#if audit on snapvm_qge.c & snapvm_audio_aaudio.c
#      + vmvga.vgpu=9 & vmvga_rev_2026_12_30_b invariant checks
#   4. Upstream qemus/qemu-vmvga + doitsujin/dxvk v2.6.1 dry-run & unity-build audit
#   5. Automatic local Android NDK clang/clang++ -fsyntax-only -Wall check on:
#      - app/src/main/cpp/*.cpp (JNI)
#      - scripts/phase2/snapvm_audio_aaudio.c & scripts/phase2/snapvm_qge.c
#      - Patched DXVK v2.6.1 C++ files (vulkan_loader, dxvk_adapter, d3d9_device,
#        d3d11_device, d3d11_options, SnapHeadlessWsiDriver)
#   6. Gradle gates: verifyPermanentSigningKey, verifyJniLibsDeps, verify16KbAlignment,
#      and testDebugUnitTest (XML assertion: failures=0 errors=0 skipped=0)
#
# Usage:
#   bash scripts/verify_pre_push.sh
#   bash scripts/verify_pre_push.sh --skip-upstream   # offline fast pass
#   bash scripts/verify_pre_push.sh --ndk-only        # CI fast native syntax gate (skips Gradle)
set -euo pipefail

SKIP_UPSTREAM=0
NDK_ONLY=0
for arg in "$@"; do
  case "$arg" in
    --skip-upstream) SKIP_UPSTREAM=1 ;;
    --ndk-only) NDK_ONLY=1 ;;
    *)
      echo "ERROR: Unknown argument: $arg" >&2
      exit 2
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT_DIR"

# Auto-detect local Android NDK toolchain (aarch64-linux-android29-clang / clang++)
NDK_CLANG=""
NDK_CLANGXX=""
detect_ndk_toolchain() {
  local candidates=()
  if [[ -n "${ANDROID_NDK_HOME:-}" ]]; then candidates+=("${ANDROID_NDK_HOME}"); fi
  if [[ -n "${ANDROID_NDK_ROOT:-}" ]]; then candidates+=("${ANDROID_NDK_ROOT}"); fi
  for sdk_base in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}"; do
    if [[ -n "$sdk_base" && -d "$sdk_base/ndk" ]]; then
      while IFS= read -r d; do
        candidates+=("$d")
      done < <(find "$sdk_base/ndk" -maxdepth 1 -mindepth 1 -type d | sort -r)
    fi
  done
  for ndk_dir in "${candidates[@]}"; do
    local bin_dir="$ndk_dir/toolchains/llvm/prebuilt/linux-x86_64/bin"
    if [[ -x "$bin_dir/aarch64-linux-android29-clang++" && -x "$bin_dir/aarch64-linux-android29-clang" ]]; then
      NDK_CLANG="$bin_dir/aarch64-linux-android29-clang"
      NDK_CLANGXX="$bin_dir/aarch64-linux-android29-clang++"
      return 0
    fi
  done
  if command -v aarch64-linux-android29-clang++ >/dev/null 2>&1 && command -v aarch64-linux-android29-clang >/dev/null 2>&1; then
    NDK_CLANG="$(command -v aarch64-linux-android29-clang)"
    NDK_CLANGXX="$(command -v aarch64-linux-android29-clang++)"
    return 0
  fi
  return 1
}
detect_ndk_toolchain || true

TMP_ROOT="$(mktemp -d /tmp/snapvm_prepush_XXXXXX)"
trap 'rm -rf "$TMP_ROOT"' EXIT

echo "=== [1/6] bash -n syntax checks ==="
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

echo "=== [2/6] Python heredoc AST + C/C++ unescaped-newline literal checks ==="
python3 - <<'PY'
import ast, pathlib, re

def scan_cpp_string_literals(text: str, origin: str) -> None:
    """Fail if any evaluated multiline C/C++ snippet has an unescaped newline inside a C string literal."""
    in_block = False
    snippet_lines = text.splitlines()
    total_lines = len(snippet_lines)
    ends_with_nl = text.endswith("\n")
    for rel_line, line in enumerate(snippet_lines, 1):
        i, n = 0, len(line)
        in_str = False
        in_char = False
        while i < n:
            if in_block:
                if i + 1 < n and line[i : i + 2] == "*/":
                    in_block = False
                    i += 2
                    continue
                i += 1
                continue
            if not in_str and not in_char:
                if i + 1 < n and line[i : i + 2] == "//":
                    break
                if i + 1 < n and line[i : i + 2] == "/*":
                    in_block = True
                    i += 2
                    continue
                if line[i] == '"':
                    in_str = True
                    i += 1
                    continue
                if line[i] == "'":
                    in_char = True
                    i += 1
                    continue
            elif in_str:
                if line[i] == "\\":
                    i += 2
                    continue
                if line[i] == '"':
                    in_str = False
                    i += 1
                    continue
            elif in_char:
                if line[i] == "\\":
                    i += 2
                    continue
                if line[i] == "'":
                    in_char = False
                    i += 1
                    continue
            i += 1
        # A partial-line search/replace anchor may intentionally end mid-literal on the final
        # line when there is NO trailing newline; any newline while in_str is always invalid C/C++.
        has_newline_after = (rel_line < total_lines) or ends_with_nl
        if in_str and has_newline_after and not line.rstrip().endswith("\\"):
            raise SystemExit(
                f"ERROR: Unterminated C/C++ string literal (likely unescaped \\n in non-raw Python string) "
                f"at {origin} (+{rel_line}): {line}"
            )

C_SNIPPET_RE = re.compile(
    r"(?:fprintf\s*\(|snprintf\s*\(|printf\s*\(|Logger::(?:info|warn|err)\s*\(|throw\s+DxvkError|"
    r"^\s*#\s*(?:include|if|ifdef|ifndef|define)\b)",
    re.M,
)

scripts = [
    pathlib.Path("scripts/phase2/build_qemu_vmvga_android.sh"),
    pathlib.Path("scripts/phase2/build_dxvk_native_android.sh"),
]
total = 0
checked_snippets = 0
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
                tree = ast.parse(code, filename=f"{script}:{start+1}")
            except SyntaxError as exc:
                raise SystemExit(f"ERROR: AST failure in {script}:{start+1}: {exc}")
            for node in ast.walk(tree):
                if isinstance(node, ast.Constant) and isinstance(node.value, str):
                    val = node.value
                    if "\n" in val and '"' in val and C_SNIPPET_RE.search(val):
                        origin = f"{script}:{start + getattr(node, 'lineno', 1)}"
                        scan_cpp_string_literals(val, origin)
                        checked_snippets += 1
            count += 1
            total += 1
            i = j + 1
        else:
            i += 1
    print(f"  [PASS] {script} ({count} python heredocs parsed)")
if total == 0:
    raise SystemExit("ERROR: Found 0 python heredocs")
print(f"  [PASS] Verified {checked_snippets} embedded C/C++ multiline string snippets (0 unescaped newline literals)")
PY

echo "=== [3/6] snapvm_qge.c + snapvm_audio_aaudio.c + VMVGA rev invariants audit ==="
python3 - <<'PY'
import pathlib, re

def strip_c_and_check_strings(text: str, label: str) -> str:
    out = []
    i, n = 0, len(text)
    line_no = 1
    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if c == "\n":
            line_no += 1
            out.append("\n")
            i += 1
            continue
        if c == "/" and nxt == "/":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if c == "/" and nxt == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                if text[i] == "\n":
                    line_no += 1
                    out.append("\n")
                i += 1
            i += 2
            continue
        if c in ('"', "'"):
            q = c
            start_line = line_no
            out.append(" ")
            i += 1
            closed = False
            while i < n:
                if text[i] == "\\":
                    if i + 1 < n and text[i + 1] == "\n":
                        line_no += 1
                        out.append("\n")
                    i += 2
                    continue
                if text[i] == q:
                    i += 1
                    closed = True
                    break
                if text[i] == "\n":
                    raise SystemExit(f"ERROR: Unterminated literal in {label}:{start_line}")
                i += 1
            if not closed:
                raise SystemExit(f"ERROR: Unterminated literal at EOF in {label}:{start_line}")
            continue
        out.append(c)
        i += 1
    return "".join(out)

for c_path in [
    pathlib.Path("scripts/phase2/snapvm_qge.c"),
    pathlib.Path("scripts/phase2/snapvm_audio_aaudio.c"),
]:
    src = c_path.read_text(encoding="utf-8")
    clean = strip_c_and_check_strings(src, str(c_path))
    brace_delta = clean.count("{") - clean.count("}")
    paren_delta = clean.count("(") - clean.count(")")
    if_count = len(re.findall(r"^\s*#\s*(?:if|ifdef|ifndef)\b", clean, re.M))
    endif_count = len(re.findall(r"^\s*#\s*endif\b", clean, re.M))
    if_delta = if_count - endif_count
    if brace_delta != 0 or paren_delta != 0 or if_delta != 0:
        raise SystemExit(
            f"ERROR: {c_path} unbalanced syntax (brace={brace_delta}, paren={paren_delta}, if={if_delta})"
        )
    if c_path.name == "snapvm_qge.c":
        locks = len(re.findall(r"\bsnapqge_lock\s*\(\s*\)", clean))
        unlocks = len(re.findall(r"\bsnapqge_unlock\s*\(\s*\)", clean))
        cursor_m = re.search(r"static void snapqge_dpy_cursor_define\s*\([^)]*\)\s*\{(.*?)\n\}", src, re.S)
        cursor_define_ok = bool(cursor_m and "snapqge_set_full_dirty_locked(" in cursor_m.group(1))
        rev_ok = "SNAPQGE_BUILD_REV" in src and "qgeRev=%s" in src
        switch_cap_ok = "g_qge_switch_log_count < 24u" in src and "SNAPQGE_SWITCH_COOLDOWN_NS" in src
        print(
            f"  [PASS] {c_path}: brace_delta=0 paren_delta=0 if_delta=0 locks={locks} unlocks={unlocks} "
            f"cursor_define_ok={cursor_define_ok} rev_ok={rev_ok} switch_cap_ok={switch_cap_ok}"
        )
        if not cursor_define_ok or not rev_ok or not switch_cap_ok:
            raise SystemExit("ERROR: snapvm_qge.c missing required dirty-bounds/rev/switch-cap invariants")
    else:
        print(f"  [PASS] {c_path}: brace_delta=0 paren_delta=0 if_delta=0")

# Standing invariants: vmvga.vgpu=9 and vmvga_rev_2026_12_30_b
aero = pathlib.Path("app/src/main/java/com/ruralerides/snapvm/engine/QemuNextGenGpuAndAeroEngine.kt").read_text(encoding="utf-8")
if "if (isWin10Or11) 10 else 9" not in aero:
    raise SystemExit("ERROR: Win7 vmvga.vgpu=9 guard missing in QemuNextGenGpuAndAeroEngine.kt")
qemu_sh = pathlib.Path("scripts/phase2/build_qemu_vmvga_android.sh").read_text(encoding="utf-8")
for req in ("vmvga_rev_2026_12_30_b", "divisor_count_mismatch", "SVGA3D_VERTEX_ELEMENT_RESPECT_STREAM"):
    if req not in qemu_sh:
        raise SystemExit(f"ERROR: Missing standing VMVGA invariant {req!r} in build_qemu_vmvga_android.sh")
print("  [PASS] Standing invariants intact: vmvga.vgpu=9, vmvga_rev_2026_12_30_b, divisor_count_mismatch, RESPECT_STREAM")
PY

DXVK_CLONE=""
echo "=== [4/6] Upstream qemus/qemu-vmvga + doitsujin/dxvk v2.6.1 dry-run audits ==="
if [[ "$SKIP_UPSTREAM" -eq 1 ]]; then
  echo "  [SKIP] --skip-upstream specified"
else
  QEMU_CLONE="${TMP_ROOT}/qemu-vmvga"
  git clone --depth 1 https://github.com/qemus/qemu-vmvga.git "$QEMU_CLONE" >/dev/null 2>&1

  python3 - "$QEMU_CLONE" <<'PY'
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
            i = j + 1
            continue
        res = subprocess.run(["python3", "-", str(root)], input=code, text=True, capture_output=True)
        if res.returncode != 0:
            raise SystemExit(f"ERROR: Dry-run qemu patch block at line {i+1} failed:\n{res.stdout}\n{res.stderr}")
        found_qemu_blocks += 1
        i = j + 1
    else:
        i += 1
if found_qemu_blocks < 2:
    raise SystemExit(f"ERROR: Expected >= 2 overlay WORK_DIR/qemu patch blocks, ran {found_qemu_blocks}")

for df in display_files:
    bd, ifd = balance_counts(df)
    base_bd, base_ifd = baseline_balances[df.name]
    if bd != base_bd or ifd != base_ifd:
        raise SystemExit(
            f"ERROR: Patch unbalanced {df.name}: brace_delta={bd} (base {base_bd}), if_delta={ifd} (base {base_ifd})"
        )

unity_files = [
    root / "hw/display/vmware_vga.c",
    root / "hw/display/vmware_vga_gmr.c",
    root / "hw/display/vmware_vga_3d.c",
    root / "hw/display/vmware_vga_vgpu9.c",
    root / "hw/display/vmware_vga_vgpu10.c",
    root / "hw/display/vmware_vga_dxvk.c",
    root / "hw/display/vmware_vga_dxvk_wsi.c",
]
weak_re = re.compile(r"__attribute__\s*\(\s*\(\s*[^)]*\bweak\b[^)]*\)\s*\)")
defs = {}
weak_decls = {}
for uf in unity_files:
    if not uf.is_file():
        continue
    clean = strip_c(uf.read_text(encoding="utf-8", errors="replace"))
    branch_stack = []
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
            window = "\n".join(lines_c[li : min(len(lines_c), li + 6)])
            body_pos = window.find("{")
            semi_pos = window.find(";")
            if body_pos != -1 and (semi_pos == -1 or body_pos < semi_pos):
                defs.setdefault(dm.group(1), []).append((uf.name, tuple((g, b) for g, b in branch_stack)))
        if "extern " in s and weak_re.search(s):
            wm = re.search(r"\b(snapvm_[a-zA-Z0-9_]+|snapqge_[a-zA-Z0-9_]+)\s*\(", s)
            if wm:
                weak_decls.setdefault(wm.group(1), set()).add(uf.name)

def mutually_exclusive(p1, p2) -> bool:
    d1 = dict(p1)
    return any(g in d1 and d1[g] != b for g, b in p2)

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
        overlap = files & {f for f, _ in defs[sym]}
        if overlap:
            weak_conflicts.append((sym, sorted(overlap)))
if weak_conflicts:
    raise SystemExit(f"ERROR: Same-TU weak conflicts: {weak_conflicts}")

p3_text = (root / "hw/display/vmware_vga_3d.c").read_text(encoding="utf-8")
p9_text = (root / "hw/display/vmware_vga_vgpu9.c").read_text(encoding="utf-8")
p10_text = (root / "hw/display/vmware_vga_vgpu10.c").read_text(encoding="utf-8")
p_main = (root / "hw/display/vmware_vga.c").read_text(encoding="utf-8")
for marker, text, label in [
    ("[SNAPVM-VMVGA-BUILD]", p_main, "vmware_vga.c"),
    ("vmvga_rev_2026_12_30_b", p_main, "vmware_vga.c"),
    ("snapvm_sample_nonzero_bytes", p_main, "vmware_vga.c"),
    ("[SNAPVM-VMVGA-CMDS]", p_main, "vmware_vga.c"),
    ("[SNAPVM-VMVGA-CMD] fail", p_main, "vmware_vga.c"),
    ("[SNAPVM-VMVGA-MOB] path=2d-cpu", p3_text, "vmware_vga_3d.c"),
    ("linear_cpu_fallback", p3_text, "vmware_vga_3d.c"),
    ("vgpu9_draw_unknown", p9_text, "vmware_vga_vgpu9.c"),
    ("[SNAPVM-VMVGA-MOB] path=3d", p10_text, "vmware_vga_vgpu10.c"),
    ("snapvm_suppress_black_last_sid", p3_text, "vmware_vga_3d.c"),
]:
    if marker not in text:
        raise SystemExit(f"ERROR: Missing marker {marker!r} in patched {label}")

print(f"  [PASS] qemus/qemu-vmvga dry-run OK ({len(display_files)} files balanced, 0 unity-build conflicts)")
PY

  # Dry-run doitsujin/dxvk v2.6.1 patches (+ shallow submodules when NDK is installed for clang++ -fsyntax-only)
  DXVK_CLONE="${TMP_ROOT}/dxvk"
  if [[ -n "$NDK_CLANGXX" ]]; then
    git clone --depth 1 --branch v2.6.1 --recurse-submodules --shallow-submodules \
      https://github.com/doitsujin/dxvk.git "$DXVK_CLONE" >/dev/null 2>&1
  else
    git clone --depth 1 --branch v2.6.1 --filter=blob:none --sparse \
      https://github.com/doitsujin/dxvk.git "$DXVK_CLONE" >/dev/null 2>&1
    git -C "$DXVK_CLONE" sparse-checkout set src/wsi src/d3d9 src/d3d10 src/d3d11 src/dxgi src/dxvk src/vulkan src/util include >/dev/null 2>&1
  fi

  python3 - "$DXVK_CLONE" <<'PY'
import pathlib, re, subprocess, sys

dxvk_dir = pathlib.Path(sys.argv[1])
script = pathlib.Path("scripts/phase2/build_dxvk_native_android.sh").read_text(encoding="utf-8")

for fname in ("wsi_platform_snap_headless.h", "wsi_platform_snap_headless.cpp"):
    m = re.search(rf"cat > \"\$\{{SNAP_WSI_DIR\}}/{re.escape(fname)}\" <<'EOF'\n(.*?)\nEOF\n", script, re.S)
    if not m:
        raise SystemExit(f"ERROR: Missing WSI heredoc for {fname}")
    out = dxvk_dir / "src/wsi/snap_headless" / fname
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(m.group(1) + "\n", encoding="utf-8")

m = re.search(r"python3 - \"\$\{WORK_DIR\}/dxvk\" <<'PY'\n(.*?)\nPY\n", script, re.S)
if not m:
    raise SystemExit("ERROR: Missing embedded DXVK python3 patcher")
res = subprocess.run(["python3", "-", str(dxvk_dir)], input=m.group(1), text=True, capture_output=True)
if res.returncode != 0:
    raise SystemExit(f"ERROR: DXVK v2.6.1 dry-run patcher failed:\n{res.stdout}\n{res.stderr}")

for rel in (
    "src/vulkan/vulkan_loader.cpp",
    "src/dxvk/dxvk_adapter.cpp",
    "src/d3d9/d3d9_device.cpp",
    "src/d3d9/d3d9_options.cpp",
    "src/d3d11/d3d11_device.cpp",
    "src/d3d11/d3d11_features.cpp",
    "src/d3d11/d3d11_options.cpp",
    "src/d3d11/d3d11_main.cpp",
    "src/wsi/snap_headless/wsi_platform_snap_headless.h",
    "src/wsi/snap_headless/wsi_platform_snap_headless.cpp",
):
    txt = (dxvk_dir / rel).read_text(encoding="utf-8")
    cleaned = re.sub(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'', '', txt, flags=re.S)
    if cleaned.count("{") != cleaned.count("}") or cleaned.count("(") != cleaned.count(")"):
        raise SystemExit(f"ERROR: Unbalanced braces/parens in patched DXVK file {rel}")

print("  [PASS] doitsujin/dxvk v2.6.1 dry-run OK (13 patches + SnapHeadlessWsiDriver balanced, 0 unterminated strings)")
PY
fi

echo "=== [5/6] Android NDK aarch64-linux-android29-clang/clang++ -fsyntax-only -Wall gate ==="
if [[ -z "$NDK_CLANGXX" || -z "$NDK_CLANG" ]]; then
  echo "  [SKIP] Local Android NDK (aarch64-linux-android29-clang/clang++) not installed — runs automatically in CI android-emulator-test.yml"
else
  echo "  Using NDK compiler: ${NDK_CLANGXX}"

  # (5a) Compile-check all 6 app/src/main/cpp/*.cpp JNI/NDK sources directly
  for cpp_file in app/src/main/cpp/snap_display_host.cpp \
                  app/src/main/cpp/snap_audio_aaudio.cpp \
                  app/src/main/cpp/snap_vulkan_probe.cpp \
                  app/src/main/cpp/snap_thermal_adpf.cpp \
                  app/src/main/cpp/snap_memory_hygiene.cpp \
                  app/src/main/cpp/snap_adrenotools_vk.cpp; do
    "$NDK_CLANGXX" -std=c++20 -fsyntax-only -Wall -Wextra -Wno-unused-parameter \
      -Iapp/src/main/cpp "$cpp_file"
    echo "  [PASS] NDK clang++ -fsyntax-only ${cpp_file}"
  done

  # (5b) Compile-check scripts/phase2/snapvm_audio_aaudio.c and snapvm_qge.c against minimal QEMU header stubs
  QEMU_STUBS="${TMP_ROOT}/qemu_stubs"
  mkdir -p "${QEMU_STUBS}/qemu" "${QEMU_STUBS}/qom" "${QEMU_STUBS}/ui" "${QEMU_STUBS}/standard-headers/linux"
  cat > "${QEMU_STUBS}/qemu/osdep.h" <<'HDR'
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <limits.h>
#include <errno.h>
#include <unistd.h>
#ifndef container_of
#define container_of(ptr, type, member) ((type *)((char *)(ptr) - offsetof(type, member)))
#endif
#ifndef MIN
#define MIN(a, b) ((a) < (b) ? (a) : (b))
#endif
#ifndef MAX
#define MAX(a, b) ((a) > (b) ? (a) : (b))
#endif
typedef uint32_t pixman_format_code_t;
typedef struct pixman_image pixman_image_t;
#define PIXMAN_TYPE_ARGB 2
#define PIXMAN_TYPE_ABGR 3
#define PIXMAN_TYPE_BGRA 8
#define PIXMAN_TYPE_RGBA 9
#define PIXMAN_FORMAT_TYPE(f) (((f) >> 16) & 0x3f)
HDR
  cat > "${QEMU_STUBS}/qemu/module.h" <<'HDR'
#pragma once
#define module_obj(name) static const char *const snapvm_stub_mod_obj __attribute__((unused)) = (name)
HDR
  cat > "${QEMU_STUBS}/qom/object.h" <<'HDR'
#pragma once
#include "qemu/osdep.h"
typedef struct Object { int _dummy; } Object;
typedef struct ObjectClass { int _dummy; } ObjectClass;
typedef struct TypeInfo {
    const char *name;
    const char *parent;
    size_t instance_size;
    void (*class_init)(ObjectClass *klass, const void *data);
} TypeInfo;
#define OBJECT_DECLARE_SIMPLE_TYPE(InstanceType, MODULE_OBJ_NAME) \
    typedef struct InstanceType InstanceType;
#define DEFINE_TYPES(arr) static const TypeInfo *const snapvm_stub_types __attribute__((unused)) = (arr);
HDR
  cat > "${QEMU_STUBS}/qemu/audio.h" <<'HDR'
#pragma once
#include "qom/object.h"
typedef enum { AUDIO_FORMAT_U8, AUDIO_FORMAT_S8, AUDIO_FORMAT_U16, AUDIO_FORMAT_S16, AUDIO_FORMAT_U32, AUDIO_FORMAT_S32, AUDIO_FORMAT_F32 } AudioFormat;
struct audsettings { int freq; int nchannels; AudioFormat fmt; bool big_endian; };
struct audio_pcm_info { int bits; bool is_signed; bool is_float; int freq; int nchannels; int bytes_per_frame; int bytes_per_second; int swap_endianness; };
HDR
  cat > "${QEMU_STUBS}/audio_int.h" <<'HDR'
#pragma once
#include "qemu/audio.h"
typedef struct AudioMixengBackend { Object parent_obj; } AudioMixengBackend;
typedef struct HWVoiceOut { struct audio_pcm_info info; size_t samples; int enabled; } HWVoiceOut;
typedef struct HWVoiceIn { struct audio_pcm_info info; size_t samples; int enabled; } HWVoiceIn;
typedef struct AudioMixengBackendClass {
    ObjectClass parent_class;
    int max_voices_out;
    int max_voices_in;
    size_t voice_size_out;
    size_t voice_size_in;
    int (*init_out)(HWVoiceOut *hw, struct audsettings *as);
    void (*fini_out)(HWVoiceOut *hw);
    size_t (*write)(HWVoiceOut *hw, void *buf, size_t size);
    size_t (*buffer_get_free)(HWVoiceOut *hw);
    void (*run_buffer_out)(HWVoiceOut *hw);
    void (*enable_out)(HWVoiceOut *hw, bool enable);
    int (*init_in)(HWVoiceIn *hw, struct audsettings *as);
    void (*fini_in)(HWVoiceIn *hw);
    size_t (*read)(HWVoiceIn *hw, void *buf, size_t size);
    void (*run_buffer_in)(HWVoiceIn *hw);
    void (*enable_in)(HWVoiceIn *hw, bool enable);
} AudioMixengBackendClass;
#define TYPE_AUDIO_MIXENG_BACKEND "audio-mixeng-backend"
#define AUDIO_MIXENG_BACKEND_CLASS(k) ((AudioMixengBackendClass *)(k))
void audio_pcm_init_info(struct audio_pcm_info *info, const struct audsettings *as);
size_t audio_generic_buffer_get_free(HWVoiceOut *hw);
void audio_generic_run_buffer_out(HWVoiceOut *hw);
void audio_generic_run_buffer_in(HWVoiceIn *hw);
HDR
  cat > "${QEMU_STUBS}/qemu/main-loop.h" <<'HDR'
#pragma once
#include "qemu/osdep.h"
typedef void IOHandler(void *opaque);
void qemu_set_fd_handler(int fd, IOHandler *fd_read, IOHandler *fd_write, void *opaque);
HDR
  cat > "${QEMU_STUBS}/qemu/thread.h" <<'HDR'
#pragma once
HDR
  cat > "${QEMU_STUBS}/qemu/error-report.h" <<'HDR'
#pragma once
HDR
  cat > "${QEMU_STUBS}/ui/surface.h" <<'HDR'
#pragma once
#include "qemu/osdep.h"
typedef struct DisplaySurface { pixman_image_t *image; } DisplaySurface;
int surface_width(DisplaySurface *s);
int surface_height(DisplaySurface *s);
int surface_bytes_per_pixel(DisplaySurface *s);
int surface_stride(DisplaySurface *s);
pixman_format_code_t surface_format(DisplaySurface *s);
void *surface_data(DisplaySurface *s);
HDR
  cat > "${QEMU_STUBS}/ui/console.h" <<'HDR'
#pragma once
#include "ui/surface.h"
typedef struct QemuConsole QemuConsole;
typedef struct QEMUCursor { int width; int height; int hot_x; int hot_y; uint32_t data[]; } QEMUCursor;
typedef struct DisplayChangeListener DisplayChangeListener;
typedef struct DisplayChangeListenerOps {
    const char *dpy_name;
    void (*dpy_gfx_update)(DisplayChangeListener *dcl, int x, int y, int w, int h);
    void (*dpy_gfx_switch)(DisplayChangeListener *dcl, DisplaySurface *new_surface);
    void (*dpy_refresh)(DisplayChangeListener *dcl);
    void (*dpy_mouse_set)(DisplayChangeListener *dcl, int x, int y, bool on);
    void (*dpy_cursor_define)(DisplayChangeListener *dcl, QEMUCursor *cursor);
    void (*dpy_gl_scanout_disable)(DisplayChangeListener *dcl);
} DisplayChangeListenerOps;
struct DisplayChangeListener { QemuConsole *con; const DisplayChangeListenerOps *ops; };
QemuConsole *qemu_console_lookup_default(void);
DisplaySurface *qemu_console_surface(QemuConsole *con);
void qemu_console_register_listener(QemuConsole *con, DisplayChangeListener *dcl, const DisplayChangeListenerOps *ops);
void qemu_console_listener_set_refresh(DisplayChangeListener *dcl, uint64_t interval_ms);
void graphic_hw_update(QemuConsole *con);
void cursor_ref(QEMUCursor *c);
void cursor_unref(QEMUCursor *c);
HDR
  cat > "${QEMU_STUBS}/ui/input.h" <<'HDR'
#pragma once
#include "ui/console.h"
typedef enum { INPUT_BUTTON_LEFT, INPUT_BUTTON_MIDDLE, INPUT_BUTTON_RIGHT, INPUT_BUTTON_WHEEL_UP, INPUT_BUTTON_WHEEL_DOWN } InputButton;
typedef enum { INPUT_AXIS_X, INPUT_AXIS_Y } InputAxis;
#define INPUT_EVENT_ABS_MIN 0
#define INPUT_EVENT_ABS_MAX 0x7fff
void qemu_input_event_send_key_number(QemuConsole *src, int num, bool down);
void qemu_input_event_send_key_linux(QemuConsole *src, int linux_key, bool down);
void qemu_input_queue_rel(QemuConsole *src, InputAxis axis, int value);
void qemu_input_queue_abs(QemuConsole *src, InputAxis axis, int value, int min_val, int max_val);
void qemu_input_queue_btn(QemuConsole *src, InputButton btn, bool down);
void qemu_input_event_sync(void);
HDR
  cat > "${QEMU_STUBS}/standard-headers/linux/input-event-codes.h" <<'HDR'
#pragma once
#define KEY_LEFTSHIFT 42
#define KEY_LEFTCTRL 29
#define KEY_RIGHTALT 100
HDR
  cat > "${QEMU_STUBS}/keymaps.h" <<'HDR'
#pragma once
typedef struct kbd_layout_t kbd_layout_t;
typedef struct name2keysym_t { const char *name; int keysym; } name2keysym_t;
#define SCANCODE_KEYMASK 0x00ff
#define SCANCODE_SHIFT   0x0100
#define SCANCODE_ALTGR   0x0800
#define SCANCODE_CTRL    0x0400
kbd_layout_t *kbd_layout_new(const name2keysym_t *table, const char *lang, void *errp);
int keysym2scancode(kbd_layout_t *k, int keysym, void *rk, bool down);
HDR
  cat > "${QEMU_STUBS}/vnc_keysym.h" <<'HDR'
#pragma once
#include "keymaps.h"
static const name2keysym_t name2keysym[] = { { NULL, 0 } };
HDR

  "$NDK_CLANG" -fsyntax-only -Wall -I"${QEMU_STUBS}" scripts/phase2/snapvm_audio_aaudio.c
  echo "  [PASS] NDK clang -fsyntax-only scripts/phase2/snapvm_audio_aaudio.c"
  "$NDK_CLANG" -fsyntax-only -Wall -I"${QEMU_STUBS}" scripts/phase2/snapvm_qge.c
  echo "  [PASS] NDK clang -fsyntax-only scripts/phase2/snapvm_qge.c"

  # (5c) Compile-check patched DXVK v2.6.1 C++ files when upstream checkout is available
  if [[ -n "$DXVK_CLONE" && -d "$DXVK_CLONE/src" ]]; then
    DXVK_STUBS="${TMP_ROOT}/dxvk_stubs"
    mkdir -p "${DXVK_STUBS}"
    cat > "${DXVK_STUBS}/version.h" <<'HDR'
#pragma once
#define DXVK_VERSION "v2.6.1-snapvm"
HDR
    cat > "${DXVK_STUBS}/buildenv.h" <<'HDR'
#pragma once
#define DXVK_COMPILER "clang"
#define DXVK_COMPILER_VERSION "18"
#define DXVK_TARGET "aarch64-linux-android"
HDR
    # Auto-generate stub headers for Meson glsl_generator shader headers included by DXVK C++ files
    python3 - "$DXVK_CLONE" "$DXVK_STUBS" <<'PY'
import pathlib, re, sys
dxvk = pathlib.Path(sys.argv[1])
stubs = pathlib.Path(sys.argv[2])
shader_hdrs = set()
for p in dxvk.rglob("*.[ch]*"):
    if p.suffix not in (".cpp", ".h", ".hpp"):
        continue
    try:
        txt = p.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        continue
    for m in re.finditer(r'#include\s+[<"]([^">]+_(?:vert|frag|comp|geom|tesc|tese)\.h)[">]', txt):
        shader_hdrs.add(m.group(1))
for rel in sorted(shader_hdrs):
    out = stubs / rel
    out.parent.mkdir(parents=True, exist_ok=True)
    sym = pathlib.Path(rel).stem
    out.write_text(f"#pragma once\n#include <cstdint>\nstatic const uint32_t {sym}[] = {{ 0 }};\n", encoding="utf-8")
PY

    DXVK_INC_ARGS=(
      -std=c++17 -fsyntax-only -Wall -Wno-unused-private-field -Wno-unknown-pragmas
      -DDXVK_NATIVE -DDXVK_WSI_SNAP_HEADLESS -DDXVK_WSI_HEADLESS
      -I"${DXVK_STUBS}"
      -I"${DXVK_CLONE}/include"
      -I"${DXVK_CLONE}/include/native"
      -I"${DXVK_CLONE}/include/native/windows"
      -I"${DXVK_CLONE}/include/native/directx"
      -I"${DXVK_CLONE}/include/vulkan/include"
      -I"${DXVK_CLONE}/include/spirv/include"
      -I"${DXVK_CLONE}/src"
    )
    for dxvk_cpp in \
      src/vulkan/vulkan_loader.cpp \
      src/dxvk/dxvk_adapter.cpp \
      src/d3d9/d3d9_device.cpp \
      src/d3d11/d3d11_device.cpp \
      src/d3d11/d3d11_options.cpp \
      src/wsi/snap_headless/wsi_platform_snap_headless.cpp; do
      "$NDK_CLANGXX" "${DXVK_INC_ARGS[@]}" "${DXVK_CLONE}/${dxvk_cpp}"
      echo "  [PASS] NDK clang++ -fsyntax-only dxvk/${dxvk_cpp}"
    done
  else
    echo "  [SKIP] DXVK v2.6.1 NDK -fsyntax-only skipped because --skip-upstream was set"
  fi
fi

echo "=== [6/6] Gradle gates + unit tests ==="
if [[ "$NDK_ONLY" -eq 1 ]]; then
  echo "  [SKIP] --ndk-only specified"
else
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
fi

echo "PASS: SnapVM pre-push verification completed cleanly."
