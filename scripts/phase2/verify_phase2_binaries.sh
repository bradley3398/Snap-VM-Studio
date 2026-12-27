#!/usr/bin/env bash
# SnapVM Studio — Fail-Fast Phase 2 Binary Integrity Gate
#
# Verifies every Phase 2 native binary before APK staging or release publication:
#   1. All required Phase 2 .so artifacts exist and are AArch64 ELF64 with >= 16 KB (0x4000) PT_LOAD alignment.
#   2. Zero glibc/Termux DT_RUNPATH leaks and zero forbidden versioned/unresolved DT_NEEDED entries.
#   3. libqemu-system-x86_64-vmvga.so contains:
#      - vmvga device + VMSVGA3D
#      - BTI-safe snapvm_coro_swap symbol and ZERO autiasp (0xd50323bf) in qemu_coroutine_switch
#      - Zero undefined Bionic setjmp/sigsetjmp/longjmp/siglongjmp imports
#      - Surfaceless HEADLESS Android WSI + native audio-aaudio + SNAPVM-CRASH handler
#      - Unversioned libdxvk_d3d9.so / libdxvk_d3d11.so / libvulkan.so (zero .so.0 / .so.1 leaks)
#   4. libdxvk_d3d9.so, libdxvk_d3d11.so, libdxvk_dxgi.so contain DXVK_WSI_SNAP_HEADLESS and Adreno Vulkan Filter.
#   5. Stock libqemu-system-x86_64.so (SPICE + PulseAudio) and VirGL libqemu-system-aarch64.so remain untouched.
set -euo pipefail

PHASE2_DIR="${1:?Usage: verify_phase2_binaries.sh <phase2_arm64_dir> [repo_jnilibs_arm64_dir]}"
REPO_JNI_DIR="${2:-app/src/main/jniLibs/arm64-v8a}"

python3 - "${PHASE2_DIR}" "${REPO_JNI_DIR}" <<'PYEOF'
import os
import struct
import sys

phase2_dir = sys.argv[1]
repo_jni_dir = sys.argv[2]

required_phase2 = [
    "libqemu-system-x86_64-vmvga.so",
    "libdxvk_d3d9.so",
    "libdxvk_d3d11.so",
    "libdxvk_dxgi.so",
    "libsnap_audio_aaudio.so",
    "libsnap_display_host.so",
    "libsnap_vulkan_probe.so",
]

allowed_android_system_libs = {
    "libc.so",
    "libm.so",
    "libdl.so",
    "liblog.so",
    "libz.so",
    "libandroid.so",
    "libaaudio.so",
    "libvulkan.so",
    "libmediandk.so",
    "libOpenSLES.so",
    "libEGL.so",
    "libGLESv2.so",
    "libGLESv3.so",
    "libjnigraphics.so",
    "libc++_shared.so",
}

def parse_elf(path):
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
        raise RuntimeError(f"{path}: not ELF64")
    e_machine = struct.unpack_from("<H", data, 18)[0]
    if e_machine != 183:
        raise RuntimeError(f"{path}: e_machine={e_machine} != EM_AARCH64 (183)")

    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    for i in range(e_phnum):
        ph = data[e_phoff + i * e_phentsize : e_phoff + (i + 1) * e_phentsize]
        p_type = struct.unpack_from("<I", ph, 0)[0]
        p_align = struct.unpack_from("<Q", ph, 48)[0]
        if p_type == 1 and p_align < 0x4000:
            raise RuntimeError(f"{path}: PT_LOAD[{i}] align=0x{p_align:x} < 0x4000 (16 KB)")

    e_shoff = struct.unpack_from("<Q", data, 40)[0]
    e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", data, 58)
    shstr_off = struct.unpack_from("<Q", data, e_shoff + e_shstrndx * e_shentsize + 24)[0]
    sections = {}
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, sh_info, sh_addralign, sh_entsize = struct.unpack_from("<IIQQQQIIQQ", data, off)
        end = data.index(b"\x00", shstr_off + sh_name)
        name = data[shstr_off + sh_name : end].decode("utf-8", errors="replace")
        sections[name] = (sh_addr, sh_offset, sh_size, sh_link, sh_entsize)

    needed = []
    runpaths = []
    if ".dynamic" in sections:
        _, dyn_off, dyn_sz, dyn_link, dyn_entsz = sections[".dynamic"]
        dynstr_off = struct.unpack_from("<Q", data, e_shoff + dyn_link * e_shentsize + 24)[0]
        step = dyn_entsz if dyn_entsz else 16
        for pos in range(dyn_off, dyn_off + dyn_sz, step):
            d_tag, d_val = struct.unpack_from("<qQ", data, pos)
            if d_tag == 0:
                break
            if d_tag in (1, 15, 29):  # DT_NEEDED, DT_RPATH, DT_RUNPATH
                end = data.index(b"\x00", dynstr_off + d_val)
                val = data[dynstr_off + d_val : end].decode("utf-8", errors="replace")
                if d_tag == 1:
                    needed.append(val)
                else:
                    runpaths.append(val)

    dynsyms = {}
    if ".dynsym" in sections:
        _, ds_off, ds_sz, ds_link, ds_entsz = sections[".dynsym"]
        ds_str_off = struct.unpack_from("<Q", data, e_shoff + ds_link * e_shentsize + 24)[0]
        for i in range(ds_sz // ds_entsz):
            st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, ds_off + i * ds_entsz)
            end = data.index(b"\x00", ds_str_off + st_name)
            dynsyms[data[ds_str_off + st_name : end].decode("utf-8", errors="replace")] = (st_shndx, st_value, st_size)

    symtab = {}
    if ".symtab" in sections:
        _, st_off, st_sz, st_link, st_entsz = sections[".symtab"]
        st_str_off = struct.unpack_from("<Q", data, e_shoff + st_link * e_shentsize + 24)[0]
        for i in range(st_sz // st_entsz):
            st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, st_off + i * st_entsz)
            end = data.index(b"\x00", st_str_off + st_name)
            symtab[data[st_str_off + st_name : end].decode("utf-8", errors="replace")] = (st_shndx, st_value, st_size)

    return data, sections, needed, runpaths, dynsyms, symtab

available_libs = set(allowed_android_system_libs)
for d in (phase2_dir, repo_jni_dir):
    if os.path.isdir(d):
        for fn in os.listdir(d):
            if fn.endswith(".so"):
                available_libs.add(fn)

print(f"=== SnapVM Phase 2 Fail-Fast Binary Integrity Gate ===")
print(f"Phase 2 dir : {phase2_dir}")
print(f"Repo jni dir: {repo_jni_dir}")

for fn in required_phase2:
    p = os.path.join(phase2_dir, fn)
    if not os.path.isfile(p) or os.path.getsize(p) < 16384:
        raise RuntimeError(f"GATE FAILED: Missing or truncated Phase 2 binary: {p}")
    data, sections, needed, runpaths, dynsyms, symtab = parse_elf(p)

    for rp in runpaths:
        if "/data/data/com.termux" in rp or "/usr/lib" in rp or "/lib/x86_64" in rp:
            raise RuntimeError(f"GATE FAILED: {p} has forbidden DT_RUNPATH leak: {rp}")

    for dep in needed:
        if any(tok in dep for tok in (".so.0", ".so.1", ".so.2", ".so.6", "ld-linux", "libglibc")):
            raise RuntimeError(f"GATE FAILED: {p} has forbidden versioned/glibc DT_NEEDED: {dep}")
        if dep not in available_libs:
            raise RuntimeError(f"GATE FAILED: {p} has unresolved DT_NEEDED: {dep}")

    if fn == "libqemu-system-x86_64-vmvga.so":
        for banned_sym in ("sigsetjmp", "siglongjmp", "setjmp", "longjmp"):
            if banned_sym in dynsyms and dynsyms[banned_sym][0] == 0:
                raise RuntimeError(f"GATE FAILED: {p} imports undefined Bionic {banned_sym} (Android 17 SIGILL risk)")

        if symtab:
            if "snapvm_coro_swap" not in symtab:
                raise RuntimeError(f"GATE FAILED: {p} missing BTI-safe snapvm_coro_swap symbol")
            if "qemu_coroutine_switch" in symtab and ".text" in sections:
                _, qcs_addr, qcs_size = symtab["qemu_coroutine_switch"]
                text_addr, text_off, text_sz, _, _ = sections[".text"]
                if qcs_addr >= text_addr and (qcs_addr - text_addr) + qcs_size <= text_sz:
                    fn_bytes = data[text_off + (qcs_addr - text_addr) : text_off + (qcs_addr - text_addr) + qcs_size]
                    words = [struct.unpack_from("<I", fn_bytes, i)[0] for i in range(0, len(fn_bytes), 4)]
                    if 0xd50323bf in words:
                        raise RuntimeError(
                            f"GATE FAILED: {p} qemu_coroutine_switch contains autiasp (0xd50323bf) — Android 17 SIGILL hazard!"
                        )
        elif b"snapvm_coro_swap" not in data:
            raise RuntimeError(f"GATE FAILED: {p} missing snapvm_coro_swap marker")

        for marker in (
            b"vmvga\x00",
            b"VMSVGA3D",
            b"HEADLESS",
            b"audio-aaudio",
            b"SNAPVM-CRASH",
            b"libdxvk_d3d9.so",
            b"libdxvk_d3d11.so",
            b"libvulkan.so",
        ):
            if marker not in data:
                raise RuntimeError(f"GATE FAILED: {p} missing required QEMU 11.2.0 marker {marker!r}")

        for forbidden in (b"libdxvk_d3d11.so.0", b"libvulkan.so.1"):
            if forbidden in data:
                raise RuntimeError(f"GATE FAILED: {p} contains forbidden versioned SONAME {forbidden!r}")

    if fn in ("libdxvk_d3d9.so", "libdxvk_d3d11.so", "libdxvk_dxgi.so"):
        if b"DXVK_WSI_SNAP_HEADLESS" not in data:
            raise RuntimeError(f"GATE FAILED: {p} missing surfaceless Android DXVK_WSI_SNAP_HEADLESS marker")
        if b"SnapVM Vulkan Filter" not in data:
            raise RuntimeError(f"GATE FAILED: {p} missing Android/Adreno SnapVM Vulkan Filter")

    print(f"  [PASS] {fn:34s} ({len(data)/1048576:6.2f} MB, 16KB OK, DT_NEEDED={needed})")

# Verify stock x86_64 and VirGL aarch64 in repo_jni_dir were NOT overwritten/downgraded
if os.path.isdir(repo_jni_dir):
    stock_x86 = os.path.join(repo_jni_dir, "libqemu-system-x86_64.so")
    if os.path.isfile(stock_x86):
        stock_data = open(stock_x86, "rb").read()
        if b"libspice-server.so" not in stock_data or b"libpulse.so" not in stock_data:
            raise RuntimeError("GATE FAILED: stock libqemu-system-x86_64.so lost SPICE or PulseAudio!")
        print(f"  [PASS] Stock libqemu-system-x86_64.so preserved (SPICE + PulseAudio OK)")

    arm64_qemu = os.path.join(repo_jni_dir, "libqemu-system-aarch64.so")
    if os.path.isfile(arm64_qemu):
        arm64_data = open(arm64_qemu, "rb").read()
        if b"libvirglrenderer.so" not in arm64_data:
            raise RuntimeError("GATE FAILED: libqemu-system-aarch64.so lost VirGL!")
        print(f"  [PASS] VirGL libqemu-system-aarch64.so preserved (VirGL OK)")

print("PASS: All Phase 2 QEMU 11.2.0 + VMVGA + DXVK + AAudio binaries passed strict integrity gate.")
PYEOF
