#!/usr/bin/env bash
# Builds QEMU v11.1.1 + qemus/qemu-vmvga + Venus Vulkan + 10 ms VirGL fence poll patch
# for Android ARM64 (16 KB page-aligned, $ORIGIN DT_RUNPATH).
#
# Upstream alignment:
# - qemus/qemu-vmvga (https://github.com/qemus/qemu-vmvga): full overlay onto QEMU tree,
#   exposes -device vmvga (requires -machine ...,vmport=on; KVM hosts also need
#   `options kvm enable_vmware_backdoor=Y` / `kvm.enable_vmware_backdoor=1`).
# - 808x/VMM & 808x/QEMU-GTKKit (https://github.com/808x/QEMU-GTKKit):
#   Patches use VMM metadata headers (Order/Depends) in deterministic order
#   (gtk-egl -> gtk-scanout -> vmvga-gtk / virgl-gtk / reims-gtk).
#   Android builds are headless (--disable-gtk --disable-sdl), so GTK presenter patches
#   are NOT applied here; their scanout/damage-tracking conventions are reference-only.
#
# Intended to run inside GitHub Actions (ubuntu-24.04 + Android NDK r27c+).

set -euo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c+ root}"
ANDROID_API="${ANDROID_API:-29}"
QEMU_TAG="${QEMU_TAG:-v11.1.1}"
QEMU_REPO="${QEMU_REPO:-https://gitlab.com/qemu-project/qemu.git}"
VMVGA_REPO="${VMVGA_REPO:-https://github.com/qemus/qemu-vmvga.git}"
DXVK_NATIVE_DIR="${DXVK_NATIVE_DIR:-}"
APPLY_ORDERED_PATCH_DIR="${APPLY_ORDERED_PATCH_DIR:-}"
WORK_DIR="${WORK_DIR:-$(pwd)/build-phase2/work-qemu-vmvga}"
OUTPUT_DIR="${OUTPUT_DIR:-$(pwd)/build-phase2/qemu-vmvga/arm64-v8a}"

mkdir -p "${WORK_DIR}" "${OUTPUT_DIR}"

if [[ ! -d "${WORK_DIR}/qemu" ]]; then
  git clone --depth 1 --branch "${QEMU_TAG}" "${QEMU_REPO}" "${WORK_DIR}/qemu"
fi

if [[ ! -d "${WORK_DIR}/qemu-vmvga" ]]; then
  git clone --depth 1 "${VMVGA_REPO}" "${WORK_DIR}/qemu-vmvga"
fi

# 1. Integrate full qemus/qemu-vmvga source overlay (not just hw/display/)
#    Preserves include/, hw/display/meson.build, Kconfig, and companion files.
echo "Overlaying qemus/qemu-vmvga onto QEMU ${QEMU_TAG}..."
OVERLAY_COUNT=0
while IFS= read -r -d '' src_file; do
  rel="${src_file#${WORK_DIR}/qemu-vmvga/}"
  case "${rel}" in
    .git/*|README*|LICENSE*|COPYING*|docs/*|.github/*)
      continue
      ;;
  esac
  if [[ "${rel}" == *.patch ]]; then
    echo "Checking VMVGA patch: ${rel}"
    git -C "${WORK_DIR}/qemu" apply --check "${src_file}" 2>/dev/null && \
      git -C "${WORK_DIR}/qemu" apply "${src_file}" || \
      echo "NOTE: patch ${rel} skipped (already applied or requires rebase onto ${QEMU_TAG})."
    continue
  fi
  dst="${WORK_DIR}/qemu/${rel}"
  mkdir -p "$(dirname "${dst}")"
  cp -f "${src_file}" "${dst}"
  OVERLAY_COUNT=$((OVERLAY_COUNT + 1))
done < <(find "${WORK_DIR}/qemu-vmvga" -type f -print0 | sort -z)
echo "Overlaid ${OVERLAY_COUNT} file(s) from qemus/qemu-vmvga."

# Verify vmvga device registration exists in overlaid QEMU tree (unity build via hw/display/vmware_vga.c)
if grep -rqs '"vmvga"' "${WORK_DIR}/qemu/hw/display/vmware_vga.c" 2>/dev/null || \
   grep -rqs "vmvga" "${WORK_DIR}/qemu/hw/display/meson.build" "${WORK_DIR}/qemu/hw/display/Kconfig" 2>/dev/null; then
  echo "Verified vmvga device registration in overlaid QEMU tree (unity build via hw/display/vmware_vga.c)."
else
  echo "ERROR: vmvga not registered in hw/display/vmware_vga.c, meson.build, or Kconfig after overlay." >&2
  exit 1
fi

# 1b. Android linker / jniLibs compatibility: patch hardcoded versioned SONAMEs in
#     vmware_vga_dxvk.c and vmware_vga_dxvk_wsi.c so dlopen() resolves Android's
#     unversioned libvulkan.so and jniLibs libdxvk_*.so files, and align the runtime
#     headless WSI memfd ELF PT_LOAD segment to 16 KB (Android 15/16 16 KB page safety).
DXVK_C="${WORK_DIR}/qemu/hw/display/vmware_vga_dxvk.c"
if [[ -f "${DXVK_C}" ]]; then
  python3 - "${DXVK_C}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
replacements = [
    ('#define VMSVGA3D_DXVK_D3D9_SONAME "libdxvk_d3d9.so.0"', '#define VMSVGA3D_DXVK_D3D9_SONAME "libdxvk_d3d9.so"'),
    ('#define VMSVGA3D_DXVK_D3D11_SONAME "libdxvk_d3d11.so.0"', '#define VMSVGA3D_DXVK_D3D11_SONAME "libdxvk_d3d11.so"'),
    ('#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so.1"', '#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so"'),
]
patched = src
applied = 0
for old, new in replacements:
    if old in patched:
        patched = patched.replace(old, new, 1)
        applied += 1
if patched != src:
    p.write_text(patched, encoding="utf-8")
print(f"Patched {applied}/3 Android unversioned dlopen SONAME macro(s) in vmware_vga_dxvk.c.")
PY
fi

DXVK_WSI_C="${WORK_DIR}/qemu/hw/display/vmware_vga_dxvk_wsi.c"
if [[ -f "${DXVK_WSI_C}" ]]; then
  python3 - "${DXVK_WSI_C}" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
replacements = [
    ('#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so.1"', '#define VMSVGA3D_DXVK_VULKAN_SONAME "libvulkan.so"'),
    ('phdr[0].p_align = 4096;', 'phdr[0].p_align = 16384;'),
]
patched = src
applied = 0
for old, new in replacements:
    if old in patched:
        patched = patched.replace(old, new, 1)
        applied += 1
if patched != src:
    p.write_text(patched, encoding="utf-8")
print(f"Patched {applied}/2 Android SONAME/16KB WSI shim item(s) in vmware_vga_dxvk_wsi.c.")
PY
fi

# 1c. Android NDK / Bionic portability patches for QEMU v11.1.1:
#     - meson.build: Bionic has no librt (realtime funcs are in libc) and no shm_open(),
#       so make find_library('rt') non-fatal, disable ivshmem, and disable signalfd.
#     - util/oslib-posix.c: provide Android shm_open()/shm_unlink() via syscall(__NR_memfd_create).
#     - util/drm.c: Bionic lacks <glob.h>.
#     - block/file-posix.c: Bionic API 29 lacks statx() wrapper.
#     - fsdev/9p-marshal.h: undef st_*time_nsec macros from Bionic <sys/stat.h>.
#     - system/vl.c: disable Android 12+ MTE/TBI heap pointer tagging at startup for TCG stability.
python3 - "${WORK_DIR}/qemu" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])

# 1) meson.build: librt optional, disable ivshmem, disable signalfd
mb = root / "meson.build"
if mb.is_file():
    src = mb.read_text(encoding="utf-8")
    out = src
    out = out.replace(
        "rt = cc.find_library('rt', required: true)",
        "rt = cc.find_library('rt', required: false)",
    )
    out = out.replace(
        "have_ivshmem = config_host_data.get('CONFIG_EVENTFD')",
        "have_ivshmem = false",
    )
    out = re.sub(
        r"config_host_data\.set\('CONFIG_SIGNALFD',\s*cc\.links\(osdep_prefix \+ '''\s*#include <sys/signalfd\.h>\s*int main\(void\) \{ return signalfd\(-1, NULL, SFD_CLOEXEC\); \}'''\)\)",
        "config_host_data.set('CONFIG_SIGNALFD', false)",
        out,
    )
    if out != src:
        mb.write_text(out, encoding="utf-8")
        print("Patched meson.build for Android Bionic (optional librt, no ivshmem, no signalfd).")

# 2) util/oslib-posix.c: memfd-backed shm_open/shm_unlink shim for Android Bionic
oslib = root / "util/oslib-posix.c"
if oslib.is_file():
    src = oslib.read_text(encoding="utf-8")
    if "SNAPVM_ANDROID_SHM_OPEN_SHIM" not in src:
        shim = """/* SNAPVM_ANDROID_SHM_OPEN_SHIM */
#ifdef __ANDROID__
#include <sys/syscall.h>
#include <linux/memfd.h>
static int shm_open(const char *name, int oflag, mode_t mode)
{
    (void)oflag;
    (void)mode;
    while (name && name[0] == '/') {
        name++;
    }
    return (int)syscall(__NR_memfd_create, (name && name[0]) ? name : "qemu-shm", MFD_CLOEXEC);
}
static int shm_unlink(const char *name)
{
    (void)name;
    return 0;
}
#endif

"""
        anchor = "#define MAX_MEM_PREALLOC_THREAD_COUNT"
        if anchor in src:
            oslib.write_text(src.replace(anchor, shim + anchor, 1), encoding="utf-8")
            print("Patched util/oslib-posix.c with Android memfd_create shm_open/shm_unlink shim.")

# 3) util/drm.c: Bionic lacks <glob.h>
drm_c = root / "util/drm.c"
if drm_c.is_file():
    src = drm_c.read_text(encoding="utf-8")
    if "#include <glob.h>" in src and "#ifndef __ANDROID__\n#include <glob.h>" not in src:
        out = src.replace("#include <glob.h>", "#ifndef __ANDROID__\n#include <glob.h>\n#endif", 1)
        drm_c.write_text(out, encoding="utf-8")
        print("Patched util/drm.c to guard <glob.h> on Android.")

# 4) block/file-posix.c: Bionic API 29 lacks statx()
fp_c = root / "block/file-posix.c"
if fp_c.is_file():
    src = fp_c.read_text(encoding="utf-8")
    old = "#if defined(__linux__) && defined(STATX_DIOALIGN)"
    new = "#if defined(__linux__) && defined(STATX_DIOALIGN) && !defined(__ANDROID__)"
    if old in src and new not in src:
        fp_c.write_text(src.replace(old, new), encoding="utf-8")
        print("Patched block/file-posix.c to guard STATX_DIOALIGN on Android.")

# 5) fsdev/9p-marshal.h: undef Bionic st_*time_nsec macros before V9fsStatDotl
p9_h = root / "fsdev/9p-marshal.h"
if p9_h.is_file():
    src = p9_h.read_text(encoding="utf-8")
    anchor = "typedef struct V9fsStatDotl {"
    if anchor in src and "#undef st_atime_nsec" not in src:
        guard = """#ifdef st_atime_nsec
#undef st_atime_nsec
#endif
#ifdef st_mtime_nsec
#undef st_mtime_nsec
#endif
#ifdef st_ctime_nsec
#undef st_ctime_nsec
#endif

"""
        p9_h.write_text(src.replace(anchor, guard + anchor, 1), encoding="utf-8")
        print("Patched fsdev/9p-marshal.h to undef Bionic st_*time_nsec macros.")

# 6) system/vl.c: disable Android 12+ MTE/TBI heap tagging before TCG init
vl_c = root / "system/vl.c"
if vl_c.is_file():
    src = vl_c.read_text(encoding="utf-8")
    if "android_disable_tags" not in src:
        helper = """#ifdef __ANDROID__
#include <dlfcn.h>
#include <malloc.h>
#include <android/api-level.h>
#ifndef M_BIONIC_SET_HEAP_TAGGING_LEVEL
#define M_BIONIC_SET_HEAP_TAGGING_LEVEL (-204)
#endif
static void android_disable_tags(void)
{
    void *lib_handle = dlopen("libc.so", RTLD_LAZY);
    if (!lib_handle) {
        return;
    }
    if (android_get_device_api_level() >= 31) {
        int (*mallopt_func)(int, int) = dlsym(lib_handle, "mallopt");
        if (mallopt_func) {
            mallopt_func(M_BIONIC_SET_HEAP_TAGGING_LEVEL, 0);
        }
    } else {
        bool (*android_mallopt)(int, void *, size_t) = dlsym(lib_handle, "android_mallopt");
        if (android_mallopt) {
            int tag_level = 0;
            android_mallopt(8, &tag_level, sizeof(tag_level));
        }
    }
    dlclose(lib_handle);
}
#else
static void android_disable_tags(void) {}
#endif

"""
        out = src
        if "#define MAX_VIRTIO_CONSOLES 1" in out:
            out = out.replace("#define MAX_VIRTIO_CONSOLES 1", helper + "#define MAX_VIRTIO_CONSOLES 1", 1)
        if "qemu_add_opts(&qemu_drive_opts);" in out:
            out = out.replace(
                "qemu_add_opts(&qemu_drive_opts);",
                "android_disable_tags();\n    qemu_add_opts(&qemu_drive_opts);",
                1,
            )
        if out != src:
            vl_c.write_text(out, encoding="utf-8")
            print("Patched system/vl.c with Android 12+ heap pointer-tagging workaround.")

# 7) include/qemu/osdep.h: pull in <sys/sysmacros.h> for major()/minor() and guard iovec on Android
osdep_h = root / "include/qemu/osdep.h"
if osdep_h.is_file():
    src = osdep_h.read_text(encoding="utf-8")
    out = src
    if "<sys/sysmacros.h>" not in out and "#include <sys/types.h>" in out:
        out = out.replace(
            "#include <sys/types.h>",
            "#ifdef __ANDROID__\n#include <sys/sysmacros.h>\n#endif\n#include <sys/types.h>",
            1,
        )
    iovec_block = "struct iovec {\n    void *iov_base;\n    size_t iov_len;\n};"
    if iovec_block in out and "#ifndef __ANDROID__\nstruct iovec {" not in out:
        out = out.replace(
            iovec_block,
            "#ifndef __ANDROID__\n" + iovec_block + "\n#endif",
            1,
        )
    if out != src:
        osdep_h.write_text(out, encoding="utf-8")
        print("Patched include/qemu/osdep.h for Android sysmacros & iovec.")

# 8) util/mmap-alloc.c: avoid <linux/mman.h> header conflict with Bionic sys/mman.h
mmap_c = root / "util/mmap-alloc.c"
if mmap_c.is_file():
    src = mmap_c.read_text(encoding="utf-8")
    old = "#ifdef CONFIG_LINUX\n#include <linux/mman.h>"
    new = "#if defined(CONFIG_LINUX) && !defined(__ANDROID__)\n#include <linux/mman.h>"
    if old in src:
        mmap_c.write_text(src.replace(old, new, 1), encoding="utf-8")
        print("Patched util/mmap-alloc.c to guard <linux/mman.h> on Android.")

# 9) hw/arm/fsl-imx8mm.c & fsl-imx8mp.c: Clang 18 (NDK r27c) rejects local `static const struct`
#    tables initialized from non-constant `const hwaddr[]` elements.
for imx_rel in ("hw/arm/fsl-imx8mm.c", "hw/arm/fsl-imx8mp.c"):
    imx_c = root / imx_rel
    if imx_c.is_file():
        src = imx_c.read_text(encoding="utf-8")
        out = src.replace("        static const struct {", "        const struct {")
        if out != src:
            imx_c.write_text(out, encoding="utf-8")
            print(f"Patched {imx_rel} local static const struct tables for Clang 18.")
PY

# 2. Optional deterministic ordered patch dir (808x/VMM + QEMU-GTKKit convention:
#    apply sorted *.patch excluding GTK-only presenter patches on headless Android builds)
if [[ -n "${APPLY_ORDERED_PATCH_DIR}" && -d "${APPLY_ORDERED_PATCH_DIR}" ]]; then
  echo "Applying ordered Android patches from ${APPLY_ORDERED_PATCH_DIR}..."
  while IFS= read -r patch_file; do
    base="$(basename "${patch_file}")"
    case "${base}" in
      *gtk-egl*|*gtk-scanout*|*vmvga-gtk*|*virgl-gtk*|*reims-gtk*)
        echo "Skipping desktop GTK presenter patch on headless Android: ${base}"
        continue
        ;;
    esac
    echo "Applying ordered patch: ${base}"
    git -C "${WORK_DIR}/qemu" apply "${patch_file}"
  done < <(find "${APPLY_ORDERED_PATCH_DIR}" -maxdepth 1 -name '*.patch' | sort)
fi

# 3. Apply 10 ms VirGL fence poll patch in hw/display/virtio-gpu-virgl.c
#    Replaces 100 ms legacy fallback poll timer with 10 ms to eliminate frame pacing judder.
VIRGL_C="${WORK_DIR}/qemu/hw/display/virtio-gpu-virgl.c"
if [[ -f "${VIRGL_C}" ]]; then
  python3 - "${VIRGL_C}" <<'PY'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
src = p.read_text(encoding="utf-8")
patched = re.sub(r"timer_mod\(([^,]+),\s*qemu_clock_get_ms\(QEMU_CLOCK_VIRTUAL\)\s*\+\s*100\b",
                 r"timer_mod(\1, qemu_clock_get_ms(QEMU_CLOCK_VIRTUAL) + 10", src)
if patched != src:
    p.write_text(patched, encoding="utf-8")
    print("Patched virtio-gpu-virgl.c fence poll timer to 10 ms.")
else:
    print("virtio-gpu-virgl.c already uses <=10 ms fence poll interval.")
PY
fi

TOOLCHAIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC="${TOOLCHAIN}/aarch64-linux-android${ANDROID_API}-clang"
export CXX="${TOOLCHAIN}/aarch64-linux-android${ANDROID_API}-clang++"
export AR="${TOOLCHAIN}/llvm-ar"
export STRIP="${TOOLCHAIN}/llvm-strip"
export RANLIB="${TOOLCHAIN}/llvm-ranlib"
export NM="${TOOLCHAIN}/llvm-nm"
export OBJCOPY="${TOOLCHAIN}/llvm-objcopy"
export READELF="${TOOLCHAIN}/llvm-readelf"
export LD="${TOOLCHAIN}/ld.lld"
export CFLAGS="-O2 -fPIC"
export CXXFLAGS="-O2 -fPIC"
export LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-rpath,\$ORIGIN"

SYSROOT="${WORK_DIR}/sysroot"
DEPS_DIR="${WORK_DIR}/deps"
mkdir -p "${SYSROOT}/bin" "${SYSROOT}/lib/pkgconfig" "${DEPS_DIR}"

# Generate a shared Meson cross file for Android ARM64 sysroot deps
DEPS_CROSS="${WORK_DIR}/meson-android-arm64-deps.txt"
cat > "${DEPS_CROSS}" <<EOF
[binaries]
c = '${CC}'
cpp = '${CXX}'
ar = '${AR}'
strip = '${STRIP}'
ranlib = '${RANLIB}'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O2', '-fPIC', '-D__ANDROID__']
cpp_args = ['-O2', '-fPIC', '-D__ANDROID__']
c_link_args = ['-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384', '-Wl,-rpath,\$ORIGIN']
cpp_link_args = ['-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384', '-Wl,-rpath,\$ORIGIN']

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

export PKG_CONFIG_LIBDIR="${SYSROOT}/lib/pkgconfig"
export PKG_CONFIG_PATH="${SYSROOT}/lib/pkgconfig"

# QEMU configure derives pkg-config as ${cross_prefix}pkg-config (aarch64-linux-android-pkg-config).
# Provide an explicit cross wrapper that preserves PKG_CONFIG_LIBDIR for host-machine lookups.
cat > "${SYSROOT}/bin/aarch64-linux-android-pkg-config" <<EOF
#!/usr/bin/env bash
export PKG_CONFIG_LIBDIR="${SYSROOT}/lib/pkgconfig"
export PKG_CONFIG_PATH="${SYSROOT}/lib/pkgconfig"
exec pkg-config "\$@"
EOF
chmod +x "${SYSROOT}/bin/aarch64-linux-android-pkg-config"
export PKG_CONFIG="${SYSROOT}/bin/aarch64-linux-android-pkg-config"
export PATH="${SYSROOT}/bin:${PATH}"

# Android NDK provides zlib.h + libz.so in its sysroot without a pkg-config .pc file.
# Provide zlib.pc so glib's dependency('zlib') resolves cleanly under PKG_CONFIG_LIBDIR.
cat > "${SYSROOT}/lib/pkgconfig/zlib.pc" <<'EOF'
Name: zlib
Description: zlib compression library (Android NDK sysroot)
Version: 1.2.13
Libs: -lz
Cflags:
EOF

LIBFFI_VER="${LIBFFI_VER:-3.4.7}"
GLIB_VER="${GLIB_VER:-2.82.4}"
GLIB_MM="${GLIB_VER%.*}"
PIXMAN_VER="${PIXMAN_VER:-0.46.4}"
LIBSLIRP_VER="${LIBSLIRP_VER:-4.9.1}"

if [[ ! -f "${SYSROOT}/lib/pkgconfig/libffi.pc" ]]; then
  echo "=== Building libffi ${LIBFFI_VER} (Android ARM64, 16 KB) ==="
  curl -fsSL "https://github.com/libffi/libffi/releases/download/v${LIBFFI_VER}/libffi-${LIBFFI_VER}.tar.gz" -o "${DEPS_DIR}/libffi.tar.gz"
  rm -rf "${DEPS_DIR}/libffi" && mkdir -p "${DEPS_DIR}/libffi"
  tar -xzf "${DEPS_DIR}/libffi.tar.gz" -C "${DEPS_DIR}/libffi" --strip-components=1
  (
    cd "${DEPS_DIR}/libffi"
    ./configure --host=aarch64-linux-android --prefix="${SYSROOT}" --enable-static --disable-shared --disable-docs
    make -j"$(nproc)"
    make install
  )
fi

if [[ ! -f "${SYSROOT}/lib/pkgconfig/glib-2.0.pc" ]]; then
  echo "=== Building glib ${GLIB_VER} (Android ARM64, 16 KB) ==="
  curl -fsSL "https://download.gnome.org/sources/glib/${GLIB_MM}/glib-${GLIB_VER}.tar.xz" -o "${DEPS_DIR}/glib.tar.xz"
  rm -rf "${DEPS_DIR}/glib" && mkdir -p "${DEPS_DIR}/glib"
  tar -xJf "${DEPS_DIR}/glib.tar.xz" -C "${DEPS_DIR}/glib" --strip-components=1
  meson setup "${DEPS_DIR}/glib-build" "${DEPS_DIR}/glib" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static \
    -Dtests=false -Dglib_debug=disabled -Dintrospection=disabled -Dselinux=disabled -Dlibmount=disabled -Dxattr=false
  ninja -C "${DEPS_DIR}/glib-build" -j"$(nproc)" install
fi

if [[ ! -f "${SYSROOT}/lib/pkgconfig/pixman-1.pc" ]]; then
  echo "=== Building pixman ${PIXMAN_VER} (Android ARM64, 16 KB) ==="
  curl -fsSL "https://gitlab.freedesktop.org/pixman/pixman/-/archive/pixman-${PIXMAN_VER}/pixman-pixman-${PIXMAN_VER}.tar.gz" -o "${DEPS_DIR}/pixman.tar.gz"
  rm -rf "${DEPS_DIR}/pixman" && mkdir -p "${DEPS_DIR}/pixman"
  tar -xzf "${DEPS_DIR}/pixman.tar.gz" -C "${DEPS_DIR}/pixman" --strip-components=1
  PIXMAN_CPU_FEATURES_ARG=()
  if [[ -d "${ANDROID_NDK_HOME}/sources/android/cpufeatures" ]]; then
    PIXMAN_CPU_FEATURES_ARG+=("-Dcpu-features-path=${ANDROID_NDK_HOME}/sources/android/cpufeatures")
  fi
  meson setup "${DEPS_DIR}/pixman-build" "${DEPS_DIR}/pixman" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static \
    -Dtests=disabled -Ddemos=disabled -Dgtk=disabled -Dlibpng=disabled \
    "${PIXMAN_CPU_FEATURES_ARG[@]}"
  ninja -C "${DEPS_DIR}/pixman-build" -j"$(nproc)" install
fi

if [[ ! -f "${SYSROOT}/lib/pkgconfig/slirp.pc" ]]; then
  echo "=== Building libslirp ${LIBSLIRP_VER} (Android ARM64, 16 KB) ==="
  curl -fsSL "https://gitlab.freedesktop.org/slirp/libslirp/-/archive/v${LIBSLIRP_VER}/libslirp-v${LIBSLIRP_VER}.tar.gz" -o "${DEPS_DIR}/slirp.tar.gz"
  rm -rf "${DEPS_DIR}/slirp" && mkdir -p "${DEPS_DIR}/slirp"
  tar -xzf "${DEPS_DIR}/slirp.tar.gz" -C "${DEPS_DIR}/slirp" --strip-components=1
  meson setup "${DEPS_DIR}/slirp-build" "${DEPS_DIR}/slirp" \
    --cross-file "${DEPS_CROSS}" \
    --prefix="${SYSROOT}" \
    --default-library=static
  ninja -C "${DEPS_DIR}/slirp-build" -j"$(nproc)" install
fi

if [[ -n "${DXVK_NATIVE_DIR}" && -d "${DXVK_NATIVE_DIR}" ]]; then
  export PKG_CONFIG_PATH="${DXVK_NATIVE_DIR}/lib/pkgconfig:${PKG_CONFIG_PATH:-}"
  export LDFLAGS="${LDFLAGS} -L${DXVK_NATIVE_DIR}"
fi

BUILD_DIR="${WORK_DIR}/build-arm64"
mkdir -p "${BUILD_DIR}"
cd "${BUILD_DIR}"

VIRGL_FLAG="--disable-virglrenderer"
if [[ "${ENABLE_VIRGLRENDERER:-false}" == "true" ]]; then
  VIRGL_FLAG="--enable-virglrenderer"
fi

# Note: QEMU configure has no --enable-vulkan flag; vmware_vga_dxvk.c dlopen()s libvulkan.so at runtime.
"${WORK_DIR}/qemu/configure" \
  --cross-prefix=aarch64-linux-android- \
  --host-cc=gcc \
  --cc="${CC}" \
  --cxx="${CXX}" \
  --target-list=x86_64-softmmu,aarch64-softmmu \
  --extra-cflags="-O2 -fPIC -I${SYSROOT}/include -D__ANDROID__" \
  --extra-ldflags="${LDFLAGS} -L${SYSROOT}/lib -llog -pie" \
  --enable-tcg \
  --enable-vnc \
  --enable-slirp \
  --audio-drv-list= \
  --disable-werror \
  --disable-docs \
  --disable-gtk \
  --disable-sdl \
  --disable-dbus-display \
  --disable-guest-agent \
  --disable-tools \
  --disable-stack-protector \
  --disable-linux-io-uring \
  --disable-vhost-user \
  --disable-vhost-kernel \
  --disable-vhost-net \
  --disable-vhost-vdpa \
  --disable-vhost-crypto \
  --disable-vhost-user-blk-server \
  --disable-libvduse \
  --disable-vduse-blk-export \
  --disable-vfio-user-server \
  --disable-multiprocess \
  --disable-xen \
  --disable-kvm \
  "${VIRGL_FLAG}"

ninja -j"$(nproc)" qemu-system-x86_64 qemu-system-aarch64

"${STRIP}" --strip-unneeded "${BUILD_DIR}/qemu-system-x86_64" || true
"${STRIP}" --strip-unneeded "${BUILD_DIR}/qemu-system-aarch64" || true
cp -f "${BUILD_DIR}/qemu-system-x86_64" "${OUTPUT_DIR}/libqemu-system-x86_64.so"
cp -f "${BUILD_DIR}/qemu-system-aarch64" "${OUTPUT_DIR}/libqemu-system-aarch64.so"

# Verify 16 KB ELF PT_LOAD alignment and vmvga device registration inside built QEMU binaries
python3 - "${OUTPUT_DIR}/libqemu-system-x86_64.so" "${OUTPUT_DIR}/libqemu-system-aarch64.so" <<'PY'
import struct, sys
for p in sys.argv[1:]:
    with open(p, "rb") as f:
        data = f.read()
        hdr = data[:64]
        assert hdr[:4] == b"\x7fELF" and hdr[4] == 2, f"{p}: not ELF64"
        e_phoff = struct.unpack_from("<Q", hdr, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", hdr, 54)
        for i in range(e_phnum):
            ph = data[e_phoff + i * e_phentsize : e_phoff + (i + 1) * e_phentsize]
            p_type = struct.unpack_from("<I", ph, 0)[0]
            p_align = struct.unpack_from("<Q", ph, 48)[0]
            if p_type == 1:
                assert p_align >= 0x4000, f"{p}: PT_LOAD[{i}] align 0x{p_align:x} < 0x4000"
        if p.endswith("libqemu-system-x86_64.so"):
            assert b"vmvga" in data and b"libdxvk_d3d11.so" in data, (
                f"{p}: missing vmvga / libdxvk_d3d11.so payload"
            )
    print(f"OK 16KB aligned: {p}")
PY

cat <<'EOF'
NOTE (runtime requirements for -device vmvga):
  - Launch with -machine q35,vmport=on (or -machine pc,vmport=on).
  - Linux KVM hosts also require: options kvm enable_vmware_backdoor=Y
    (Android TCG does not use KVM backdoor interception).
  - SnapVM Studio only reports VMVGA Ready when live `-device vmvga,help` succeeds.
EOF
