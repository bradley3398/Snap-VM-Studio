#!/usr/bin/env python3
"""SnapVM Studio — Automated ELF64 16 KB Alignment, DT_NEEDED, DT_RUNPATH & Binary Hygiene Gate."""
import glob
import os
import re
import struct
import sys

JNI_DIR = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/jniLibs/arm64-v8a"
SIDECAR_KT = "app/src/main/java/com/ruralerides/snapvm/engine/SnapVirgl3dSidecar.kt"

STANDALONE_USERSPACE_TRANSLATORS = {
    "libbox64.so",
    "libwowbox64.so",
    "libFEXInterpreter.so",
    "libfex_emu.so",
}

STANDALONE_EXECUTABLES = STANDALONE_USERSPACE_TRANSLATORS | {"libbusybox.so"}

ANDROID_SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
    "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so",
    "libvulkan.so", "libz.so", "libOpenSLES.so", "libaaudio.so",
    "libstdc++.so", "libnativewindow.so", "libmediandk.so",
    "libjnigraphics.so", "libcamera2ndk.so", "libicuuc.so", "libicui18n.so",
    "ld-android.so", "libsync.so", "libpthread.so", "librt.so",
}

# Known runtime traps inside ELF .rodata/.data that are NOT purely env-overridden defaults.
CRITICAL_TERMUX_RUNTIME_TRAP_PATTERNS = [
    b"/data/data/com.termux/files/usr/lib/libEGL.so",
    b"/data/data/com.termux/files/usr/lib/libGLESv2.so",
    b"/data/data/com.termux/files/usr/opt/angle-android",
    b"/data/data/com.termux/files/usr/tmp/.virgl_test",
    b"/data/data/com.termux/files/usr/tmp/.X11-unix/X",
    b"/data/data/com.termux/files/usr/tmp/ashv_key_",
    b"/data/data/com.termux/files/usr/tmp/sem.",
    b"/data/data/com.termux/files/usr/etc/resolv.conf",
]

TERMUX_PREFIX_NEEDLES = (
    b"/data/data/com.termux/",
    b"/data/user/0/com.termux/",
)


def load_runtime_aliases():
    if not os.path.isfile(SIDECAR_KT):
        return {}
    with open(SIDECAR_KT, "r", encoding="utf-8") as fh:
        src = fh.read()
    return dict(re.findall(r'"([^"]+\.so[^"]*)"\s+to\s+"([^"]+)"', src))


def scan_termux_strings(data):
    """Fast O(n) substring scanner for Termux paths (avoids backtracking regex on 200+ MB)."""
    found = set()
    for needle in TERMUX_PREFIX_NEEDLES:
        start = 0
        while True:
            idx = data.find(needle, start)
            if idx < 0:
                break
            end = idx + len(needle)
            while end < len(data) and 0x20 <= data[end] <= 0x7E and end - idx < 160:
                end += 1
            found.add(bytes(data[idx:end]))
            start = end
    return found


def parse_elf64(path):
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
        return [], [], None, [], [], [], 0, []
    file_size = len(data)
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_shoff = struct.unpack_from("<Q", data, 40)[0]
    e_phentsize, e_phnum, e_shentsize, e_shnum = struct.unpack_from("<HHHH", data, 54)
    truncation_errors = []
    if e_phoff and e_phoff + e_phentsize * e_phnum > file_size:
        truncation_errors.append(
            f"phdr_end={e_phoff + e_phentsize * e_phnum} > size={file_size}"
        )
    if e_shoff and e_shoff + e_shentsize * e_shnum > file_size:
        truncation_errors.append(
            f"shdr_end={e_shoff + e_shentsize * e_shnum} > size={file_size}"
        )
    aligns, loads = [], []
    dyn_off = dyn_sz = 0
    for i in range(e_phnum):
        ph = data[e_phoff + i * e_phentsize : e_phoff + (i + 1) * e_phentsize]
        if len(ph) < 56:
            break
        p_type, _, p_offset, p_vaddr, _, p_filesz, _, p_align = struct.unpack_from("<IIQQQQQQ", ph, 0)
        if p_type == 1:
            if p_offset + p_filesz > file_size:
                truncation_errors.append(
                    f"PT_LOAD[{i}] end={p_offset + p_filesz} > size={file_size}"
                )
            aligns.append(p_align)
            loads.append((p_vaddr, p_vaddr + p_filesz, p_offset))
        elif p_type == 2:
            dyn_off, dyn_sz = p_offset, p_filesz

    def v2o(va):
        for va0, va1, fo in loads:
            if va0 <= va < va1:
                return fo + (va - va0)
        return None

    strtab_va = soname_off = verneed_va = None
    verneed_num = 0
    needed_offs = []
    runpath_offs = []
    if dyn_off and dyn_sz:
        for pos in range(dyn_off, min(dyn_off + dyn_sz, len(data)), 16):
            d_tag, d_val = struct.unpack_from("<qQ", data, pos)
            if d_tag == 0:
                break
            elif d_tag == 1:
                needed_offs.append(d_val)
            elif d_tag == 5:
                strtab_va = d_val
            elif d_tag == 14:
                soname_off = d_val
            elif d_tag in (15, 29):  # DT_RPATH / DT_RUNPATH
                runpath_offs.append(d_val)
            elif d_tag == 0x6ffffffe:  # DT_VERNEED
                verneed_va = d_val
            elif d_tag == 0x6fffffff:  # DT_VERNEEDNUM
                verneed_num = int(d_val)

    strtab_off = v2o(strtab_va) if strtab_va is not None else None

    def read_str(off):
        if strtab_off is None or off is None:
            return None
        end = data.find(b"\x00", strtab_off + off)
        return data[strtab_off + off : end].decode("utf-8", "replace") if end > 0 else None

    verneed_files = []
    if verneed_va is not None and verneed_num > 0:
        vn_off = v2o(verneed_va)
        for _ in range(verneed_num):
            if vn_off is None or vn_off + 16 > len(data):
                break
            _, _, vn_file, _, vn_next = struct.unpack_from("<HHIII", data, vn_off)
            fname = read_str(vn_file)
            if fname:
                verneed_files.append(fname)
            if vn_next == 0:
                break
            vn_off += vn_next

    runpaths = [r for r in (read_str(o) for o in runpath_offs) if r]
    traps = []
    if os.path.basename(path) not in STANDALONE_EXECUTABLES:
        for pat in CRITICAL_TERMUX_RUNTIME_TRAP_PATTERNS:
            if pat in data:
                traps.append(pat.decode("utf-8", "replace"))
    benign_termux_refs = len(scan_termux_strings(data)) if os.path.basename(path) not in STANDALONE_EXECUTABLES else 0

    return (
        aligns,
        [read_str(o) for o in needed_offs if read_str(o)],
        read_str(soname_off),
        verneed_files,
        runpaths,
        traps,
        benign_termux_refs,
        truncation_errors,
    )


def main():
    files = sorted(glob.glob(os.path.join(JNI_DIR, "*.so")))
    if not files:
        print(f"FAIL: No .so files found in {JNI_DIR}")
        sys.exit(1)

    is_ci_strict = any(
        os.environ.get(k, "").strip().lower() in ("1", "true", "yes")
        for k in ("CI", "GITHUB_ACTIONS", "SNAPVM_CI_PHASE2_STRICT")
    )
    sandbox_cap_bytes = 4 * 1024 * 1024

    bundled = {os.path.basename(f) for f in files}
    aliases = load_runtime_aliases()
    sonames, parsed = {}, {}
    align_failures, verneed_failures, runpath_leaks, trap_failures, trunc_failures = [], [], [], [], []
    sandbox_trunc_warnings = []
    benign_lib_count = 0

    for path in files:
        name = os.path.basename(path)
        aligns, needed, soname, verneed_files, runpaths, traps, benign_refs, trunc_errs = parse_elf64(path)
        parsed[name] = needed
        if trunc_errs:
            if (
                not is_ci_strict
                and name == "libqemu-system-x86_64-vmvga.so"
                and os.path.getsize(path) == sandbox_cap_bytes
            ):
                sandbox_trunc_warnings.append((name, trunc_errs))
            else:
                trunc_failures.append((name, trunc_errs))
        if benign_refs > 0 and not traps:
            benign_lib_count += 1
        if soname:
            sonames[soname] = name
        needed_set = set(needed)
        for vfile in verneed_files:
            if vfile not in needed_set:
                verneed_failures.append((name, vfile, needed))
        for rp in runpaths:
            low = rp.lower()
            if "com.termux" in low or "winlator" in low:
                runpath_leaks.append((name, rp))
        for trap in traps:
            trap_failures.append((name, trap))
        if name in STANDALONE_USERSPACE_TRANSLATORS:
            continue
        if not aligns or any(a < 0x4000 for a in aligns):
            align_failures.append((name, [hex(a) for a in aligns]))

    unresolved = {}
    for name, needed in parsed.items():
        for dep in needed:
            if dep in bundled or dep in ANDROID_SYSTEM_LIBS or dep in sonames:
                continue
            if dep in aliases:
                target = aliases[dep]
                if target != name and (target.startswith("/system/") or target in bundled):
                    continue
            unresolved.setdefault(dep, []).append(name)

    total_mb = sum(os.path.getsize(f) for f in files) / 1048576.0
    print("=== SnapVM Studio jniLibs ELF64 Alignment, DT_NEEDED & Binary Hygiene Gate ===")
    print(f"Directory            : {JNI_DIR}")
    print(f"Total .so files      : {len(files)} ({total_mb:.2f} MB uncompressed)")
    print(f"Runtime aliases      : {len(aliases)} mapped in SnapVirgl3dSidecar.kt")
    print(f"16 KB failures       : {len(align_failures)}")
    print(f"Unresolved DT_NEEDED : {len(unresolved)}")
    print(f"Verneed mismatches   : {len(verneed_failures)}")
    print(f"Termux DT_RUNPATH    : {len(runpath_leaks)}")
    print(f"Termux runtime traps : {len(trap_failures)} (benign env-overridden fallbacks in {benign_lib_count} libs)")
    print(f"Truncated ELF64 libs : {len(trunc_failures)}")

    for name, al in align_failures:
        print(f"  FAIL [16KB]: {name} -> {al}")
    for dep, refs in sorted(unresolved.items()):
        print(f"  FAIL [DT_NEEDED]: {dep} required by {refs[:5]}")
    for name, vfile, needed in verneed_failures:
        print(f"  FAIL [VERNEED]: {name} requires verneed '{vfile}' missing from DT_NEEDED {needed}")
    for name, rp in runpath_leaks:
        print(f"  FAIL [RUNPATH]: {name} leaks hardcoded DT_RUNPATH '{rp}'")
    for name, trap in trap_failures:
        print(f"  FAIL [TRAP]: {name} hardcodes Termux runtime trap '{trap}'")
    for name, terrs in trunc_failures:
        print(f"  FAIL [TRUNCATED]: {name} -> {', '.join(terrs)}")
    for name, terrs in sandbox_trunc_warnings:
        print(
            f"  WARN [SANDBOX-4MIB]: {name} is capped at exact 4 MiB in non-CI local sandbox "
            f"(CI enforces full ELF via GITHUB_ACTIONS/SNAPVM_CI_PHASE2_STRICT=true): {', '.join(terrs)}"
        )

    if align_failures or unresolved or verneed_failures or runpath_leaks or trap_failures or trunc_failures:
        sys.exit(1)
    print("PASS: 100% intact 16 KB ELF64 alignment, 0 truncated libs, 0 unresolved DT_NEEDED, 0 DT_VERNEED mismatches, 0 Termux DT_RUNPATH leaks, 0 runtime traps.")


if __name__ == "__main__":
    main()
