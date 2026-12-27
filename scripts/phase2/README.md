# SnapVM Studio — Phase 2 Native Build & Probe Alignment

Documents how SnapVM Studio's Phase 2 cross-build pipeline (`scripts/phase2/` and
`.github/workflows/snapvm-native-phase2.yml`) aligns with upstream repositories
without faking hardware support on stock QEMU builds.

## Upstream References

| Repository | Role in Phase 2 | Android Adaptation |
| --- | --- | --- |
| [`qemus/qemu-vmvga`](https://github.com/qemus/qemu-vmvga) | Enhanced VMware SVGA / SVGA3D device (`-device vmvga`) translating guest 3D commands through DXVK -> Vulkan | Full source overlay onto QEMU tree (not `hw/display/` only); requires `-machine ...,vmport=on` |
| [`808x/VMM`](https://github.com/808x/VMM) | Portable QEMU/virt-manager stack & patch metadata header conventions | Ordered patch metadata headers (`Order`, `Depends`) followed by `scripts/phase2/` & `qemu-patches/` |
| [`808x/QEMU-GTKKit`](https://github.com/808x/QEMU-GTKKit) | Relocatable `patches/qemu/modules/` overlay + `apply.sh` ordering (`gtk-egl` -> `gtk-scanout` -> `vmvga-gtk` / `virgl-gtk` / `reims-gtk`) & `qemu-gtk` presenter library | **Reference only on Android** (`--disable-gtk --disable-sdl`); presenter conventions (damage tracking, host-driven resize, skip swaps when hidden, clear stuck GL-block state) guide Android display host code |
| [`doitsujin/dxvk`](https://github.com/doitsujin/dxvk) | Upstream DXVK (now hosts DXVK Native) | Auto-detects `meson_options.txt`: modern per-backend `native_sdl2` / `native_sdl3` / `native_glfw` / `native_xcb` / `native_wayland` flags (post-Apr 2025) vs legacy `dxvk_native_wsi` |
| [`misyltoad/dxvk-native`](https://github.com/misyltoad/dxvk-native) | Original DXVK Native WSI abstraction (`dxvk_wsi.h` / headless none-WSI) | Defaults to `DXVK_WSI_MODE=headless` on Android ARM64 NDK (no SDL2/Wayland/XCB headers required); emits `libdxvk_d3d9.so`, `libdxvk_d3d11.so`, and optional `libdxvk_dxgi.so` |

## 1. `qemus/qemu-vmvga` Overlay & Runtime Requirements

- **Prebuilt upstream releases cannot be used on Android:** `qemus/qemu-vmvga`
  publishes `qemu-system-x86_64` releases compiled for **Linux x86_64 (`e_machine=0x3e`)**
  rather than Android `arm64-v8a` (`e_machine=0xb7`, Bionic, 16 KB aligned). Android
  binaries must be cross-compiled via `.github/workflows/snapvm-native-phase2.yml`.
- **Overlay layout & unity build:** `scripts/phase2/build_qemu_vmvga_android.sh` overlays
  the full `qemus/qemu-vmvga` tree (`hw/display/` + `hw/i386/vmport*`) onto the QEMU
  checkout. Upstream uses a unity build (`hw/display/vmware_vga.c` `#include`s
  `vmware_vga_gmr.c` and `vmware_vga_3d.c`, which includes `vmware_vga_dxvk*.c`,
  `vmware_vga_vgpu*.c`, and `vmware_vga_3d_state.c`) and registers `.name = "vmvga"`.
- **Android `dlopen()` SONAME patch:** Upstream `hw/display/vmware_vga_dxvk.c`
  hardcodes `libdxvk_d3d9.so.0`, `libdxvk_d3d11.so.0`, and `libvulkan.so.1`. The build
  script patches those macros to Android's unversioned `libdxvk_d3d9.so`,
  `libdxvk_d3d11.so`, and `libvulkan.so`.
- **WSI note:** `vmware_vga_dxvk_wsi.c` uses a runtime `memfd` ELF shim for
  `DXVK_WSI_DRIVER=SDL2` on Linux ELF hosts; verify Android SELinux behavior and
  `headless` vs `sdl2` DXVK Native compatibility when validating Phase 2 CI artifacts.
- **Verified ecosystem check (`rhn-1k/QubeVM` 7.1.9 & `SlugAir928437/limbo` 1.0.0):**
  - `rhn-1k/QubeVM` (`qube-q11.2.0-android-arm64-v8a-release.apk`, GPL-3.0) confirms
    `qemus/qemu-vmvga` + `doitsujin/dxvk` **does** compile and pass 16 KB (`0x4000`)
    alignment on Android `arm64-v8a` (`libqemu-system-x86_64.so` + `libdxvk.so`).
  - Its prebuilt APK `.so` files **cannot** be dropped directly into SnapVM Studio:
    `libdxvk.so` is built with `-Ddxvk_combined=true -Ddxvk_native_wsi=qge` (tied to
    `libqube.so`), `libqemu-system-x86_64.so` exposes `qemu_main` via JNI instead of a
    standalone `ProcessBuilder` executable, and QubeVM is GPL-3.0 (vs SnapVM's GPL-2.0
    standalone Termux QEMU pipeline).
- **Android ARM64 dependency sysroot:** `scripts/phase2/build_qemu_vmvga_android.sh`
  cross-compiles static 16 KB-aligned `libffi`, `glib-2.0`, `pixman-1`, and `libslirp`
  into `WORK_DIR/sysroot` before invoking QEMU's `configure` so bare `ubuntu-24.04`
  GitHub Actions runners succeed.
- **Machine option:** Guest VMware SVGA drivers require the VMware backdoor port
  (`-machine q35,vmport=on` or `-machine pc,vmport=on`).
- **Linux KVM host note (not applicable to Android TCG):** On Linux KVM hosts,
  enable `options kvm enable_vmware_backdoor=Y` (or kernel cmdline
  `kvm.enable_vmware_backdoor=1`) to prevent `#GP` exceptions that cause guest drivers
  to silently disable 3D acceleration.
- **Recommended guest driver versions (standalone display INF ONLY — never install full VMware Tools inside SnapVM guests):**

| Windows Guest OS | Standalone SVGA Driver | Upstream Tools Reference |
| --- | --- | --- |
| Windows 10 / 11 / Server 2016–2025 | `9.17.11` | `13.1.5` |
| Windows 7 / 8 / Server 2008–2012 | `8.17.03` | `11.3.5` |
| Windows Vista / Server 2008 | `8.16.01` | `10.3.10` |
| Windows XP / Server 2003 | `12.01.08` | `10.0.12` |

## 2. `808x/VMM` & `808x/QEMU-GTKKit` Patch / Presenter Conventions

- Patches follow VMM-compatible metadata headers (`Order`, `Depends`) and are applied
  in a strict deterministic sequence (e.g., `apply.sh` style):
  1. `gtk-egl` (base EGL console liveness, skip hidden swaps, re-blit on focus)
  2. `gtk-scanout` (depends on `gtk-egl`; direct scanout base)
  3. `vmvga-gtk` / `virgl-gtk` / `reims-gtk` (depend on `gtk-scanout`)
- Android builds pass `--disable-gtk --disable-sdl`, so GTK UI patches are **not**
  applied to the Android QEMU binary. Instead, SnapVM mirrors their presenter rules:
  damage-rect tracking, host-driven resolution coordination, zero-copy scanout where
  supported, and avoiding redundant readbacks on hidden surfaces.

## 3. `doitsujin/dxvk` & `misyltoad/dxvk-native` Build & WSI Rules

- In April 2025, `doitsujin/dxvk` replaced the single `dxvk_native_wsi` option with
  per-backend Meson `feature` flags:
  - `native_sdl2`, `native_sdl3`, `native_glfw`, `native_xcb`, `native_wayland`
- `scripts/phase2/build_dxvk_native_android.sh` inspects `meson_options.txt` before
  calling `meson setup` so both post-April-2025 `doitsujin/dxvk` and older
  `misyltoad/dxvk-native` / `v2.5.x` checkouts receive valid options.
- On Android ARM64 NDK (`DXVK_WSI_MODE=headless`, the default), all desktop WSI
  backends are disabled so DXVK builds cleanly for offscreen/Vulkan scanout without
  SDL2/Wayland/XCB headers. Set `DXVK_WSI_MODE=sdl2` only when supplying ARM64 SDL2.
- All outputs (`libdxvk_d3d9.so`, `libdxvk_d3d11.so`, and `libdxvk_dxgi.so` when
  enabled) must pass 16 KB ELF `PT_LOAD` alignment (`p_align >= 0x4000`).

## 4. Strict Hardware-Truth Probe Contract

SnapVM Studio **never** fakes `vmvga` or `dxvk-native` support on stock QEMU:

1. `QemuCapabilities.supportsVmvga` is `true` **only** when the live binary reports
   `vmvga` via `-device help` / `-device vmvga,help`.
2. `QemuNextGenGpuAndAeroEngine.probeQemuNextGenCapabilities(...)` verifies live
   `-device vmvga,help` **and** checks `filesDir/vm_dxvk_native/` / `nativeLibraryDir`
   for `libdxvk_d3d9.so`, `libdxvk_d3d11.so`, and `libdxvk_dxgi.so`.
3. On stock QEMU (missing `vmvga`), the UI badge strictly reports
   `Requires Phase 2 VMVGA QEMU build` (`fallbackUsed = true`,
   `useRealVmvgaDevice = false`). The `10. CLI` preview still preserves the user's
   selected `-device vmvga` and `vmport=on` intent without rewriting it to
   `vmware-svga`.
