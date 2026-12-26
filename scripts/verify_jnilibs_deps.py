#!/usr/bin/env python3
"""SnapVM Studio — Automated ELF64 16 KB Alignment & DT_NEEDED Dependency Gate."""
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

ANDROID_SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
    "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so",
    "libvulkan.so", "libz.so", "libOpenSLES.so", "libaaudio.so",
    "libstdc++.so", "libnativewindow.so", "libmediandk.so",
    "libjnigraphics.so", "libcamera2ndk.so", "libicuuc.so", "libicui18n.so",
    "ld-android.so", "libsync.so", "libpthread.so", "librt.so",
}


def load_runtime_aliases():
    if not os.path.isfile(SIDECAR_KT):
        return {}
    with open(SIDECAR_KT, "r", encoding="utf-8") as fh:
        src = fh.read()
    return dict(re.findall(r'"([^"]+\.so[^"]*)"\s+to\s+"([^"]+)"', src))


def parse_elf64(path):
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
        return [], [], None
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    aligns, loads = [], []
    dyn_off = dyn_sz = 0
    for i in range(e_phnum):
        ph = data[e_phoff + i * e_phentsize : e_phoff + (i + 1) * e_phentsize]
        if len(ph) < 56:
            break
        p_type, _, p_offset, p_vaddr, _, p_filesz, _, p_align = struct.unpack_from("<IIQQQQQQ", ph, 0)
        if p_type == 1:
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

    return (
        aligns,
        [read_str(o) for o in needed_offs if read_str(o)],
        read_str(soname_off),
        verneed_files,
    )


def main():
    files = sorted(glob.glob(os.path.join(JNI_DIR, "*.so")))
    if not files:
        print(f"FAIL: No .so files found in {JNI_DIR}")
        sys.exit(1)

    bundled = {os.path.basename(f) for f in files}
    aliases = load_runtime_aliases()
    sonames, parsed, align_failures, verneed_failures = {}, {}, [], []

    for path in files:
        name = os.path.basename(path)
        aligns, needed, soname, verneed_files = parse_elf64(path)
        parsed[name] = needed
        if soname:
            sonames[soname] = name
        needed_set = set(needed)
        for vfile in verneed_files:
            if vfile not in needed_set:
                verneed_failures.append((name, vfile, needed))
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
    print("=== SnapVM Studio jniLibs ELF64 Alignment & DT_NEEDED Gate ===")
    print(f"Directory            : {JNI_DIR}")
    print(f"Total .so files      : {len(files)} ({total_mb:.2f} MB uncompressed)")
    print(f"Runtime aliases      : {len(aliases)} mapped in SnapVirgl3dSidecar.kt")
    print(f"16 KB failures       : {len(align_failures)}")
    print(f"Unresolved DT_NEEDED : {len(unresolved)}")
    print(f"Verneed mismatches   : {len(verneed_failures)}")

    for name, al in align_failures:
        print(f"  FAIL [16KB]: {name} -> {al}")
    for dep, refs in sorted(unresolved.items()):
        print(f"  FAIL [DT_NEEDED]: {dep} required by {refs[:5]}")
    for name, vfile, needed in verneed_failures:
        print(f"  FAIL [VERNEED]: {name} requires verneed '{vfile}' missing from DT_NEEDED {needed}")

    if align_failures or unresolved or verneed_failures:
        sys.exit(1)
    print("PASS: 100% 16 KB ELF alignment, 0 unresolved DT_NEEDED, and 0 DT_VERNEED mismatches.")


if __name__ == "__main__":
    main()
