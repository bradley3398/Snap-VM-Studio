#!/usr/bin/env bash
# =============================================================================
# Build custom SnapBIOS (SeaBIOS 256 KB) for SnapVM Studio.
#   - Output: exact 262,144-byte snapbios-256k.bin (stock bios-256k.bin kept untouched)
#   - Preserves: CONFIG_BOOTSPLASH, AHCI, virtio-blk, virtio-scsi, NVMe, USB UHCI/OHCI/EHCI/XHCI,
#                USB HID (kbd/mouse/msc), PS/2 fallback, ACPI, SMBIOS, fw_cfg
#   - Disables unused legacy probes (floppy, LPT, enterprise SCSI HBAs) for faster TCG boot
#   - Banner displays "SnapBIOS — SnapVM Studio (Bradley Callison)" and reads
#     opt/com.snapvm/vendor, opt/com.snapvm/firmware, opt/com.snapvm/host_* via romfile_loadfile
# =============================================================================
set -euo pipefail

SEABIOS_TAG="${SEABIOS_TAG:-rel-1.16.3}"
WORK_DIR="${WORK_DIR:-build-snapbios}"
OUT_PATH="${1:-app/src/main/assets/qemu/snapbios-256k.bin}"

mkdir -p "${WORK_DIR}" "$(dirname "${OUT_PATH}")"
SRC_DIR="${WORK_DIR}/seabios-src"

if [[ ! -d "${SRC_DIR}/.git" ]]; then
  echo "=== Cloning SeaBIOS ${SEABIOS_TAG} ==="
  git clone --depth 1 --branch "${SEABIOS_TAG}" https://github.com/coreboot/seabios.git "${SRC_DIR}"
fi

echo "=== Patching SeaBIOS POST / boot-menu banner (SnapBIOS — SnapVM Studio) ==="
python3 - "${SRC_DIR}/src/boot.c" <<'PY'
import sys
from pathlib import Path

boot_c = Path(sys.argv[1])
src = boot_c.read_text(encoding="utf-8")

marker = "SNAPVM_SNAPBIOS_BANNER_V1"
if marker not in src:
    helper = r'''
/* SNAPVM_SNAPBIOS_BANNER_V1 */
static void
snapvm_print_fwcfg_line(const char *label, const char *path)
{
    int size = 0;
    char *val = romfile_loadfile(path, &size);
    if (!val || size <= 0) {
        if (val) free(val);
        return;
    }
    int max = size < 64 ? size : 64;
    while (max > 0 && (val[max - 1] == '\0' || val[max - 1] == '\n' || val[max - 1] == '\r'))
        max--;
    if (max > 0) {
        printf("%s%.*s\n", label, max, val);
    }
    free(val);
}

static void
snapvm_print_snapbios_banner(void)
{
    printf("SnapBIOS — SnapVM Studio (Bradley Callison)\n");
    snapvm_print_fwcfg_line("  Vendor  : ", "opt/com.snapvm/vendor");
    snapvm_print_fwcfg_line("  Firmware: ", "opt/com.snapvm/firmware");
    snapvm_print_fwcfg_line("  Device  : ", "opt/com.snapvm/host_device");
    snapvm_print_fwcfg_line("  SoC     : ", "opt/com.snapvm/host_soc");
    snapvm_print_fwcfg_line("  GPU     : ", "opt/com.snapvm/host_gpu");
    snapvm_print_fwcfg_line("  RAM MB  : ", "opt/com.snapvm/host_ram_mb");
}
'''
    anchor = "void\ninteractive_bootmenu(void)"
    if anchor not in src:
        anchor = "interactive_bootmenu(void)"
    idx = src.find(anchor)
    if idx == -1:
        raise SystemExit("ERROR: interactive_bootmenu anchor not found in src/boot.c")
    src = src[:idx] + helper + "\n" + src[idx:]

    menu_hook = 'printf("Press ESC for boot menu.\\n\\n");'
    if menu_hook in src:
        src = src.replace(
            menu_hook,
            'snapvm_print_snapbios_banner();\n    ' + menu_hook,
            1,
        )
    else:
        bm_title = 'printf("Select boot device:\\n\\n");'
        if bm_title in src:
            src = src.replace(
                bm_title,
                'snapvm_print_snapbios_banner();\n    ' + bm_title,
                1,
            )
        else:
            raise SystemExit("ERROR: boot menu printf anchor not found in src/boot.c")

    boot_c.write_text(src, encoding="utf-8")
    print(f"Patched {boot_c} with SnapBIOS banner and opt/com.snapvm/* fw_cfg reader.")
else:
    print(f"{boot_c} already patched ({marker}).")
PY

echo "=== Writing trimmed SeaBIOS 256 KB .config ==="
cat > "${SRC_DIR}/.config" <<'EOF'
CONFIG_QEMU=y
CONFIG_QEMU_HARDWARE=y
CONFIG_ROM_SIZE=256
CONFIG_BOOTSPLASH=y
CONFIG_BOOTMENU=y
CONFIG_BOOTORDER=y
CONFIG_FW_CFG_DMA=y
CONFIG_ACPI=y
CONFIG_SMBIOS=y
CONFIG_ATA=y
CONFIG_AHCI=y
CONFIG_NVME=y
CONFIG_VIRTIO_BLK=y
CONFIG_VIRTIO_SCSI=y
CONFIG_USB=y
CONFIG_USB_UHCI=y
CONFIG_USB_OHCI=y
CONFIG_USB_EHCI=y
CONFIG_USB_XHCI=y
CONFIG_USB_MSC=y
CONFIG_USB_KEYBOARD=y
CONFIG_USB_MOUSE=y
CONFIG_PS2PORT=y
CONFIG_VGAHOOKS=y
CONFIG_OPTIONROMS=y
# Disabled legacy/enterprise probes for faster TCG boot
# CONFIG_FLOPPY is not set
# CONFIG_LPT is not set
# CONFIG_PVSCSI is not set
# CONFIG_ESP_SCSI is not set
# CONFIG_LSI_SCSI is not set
# CONFIG_MEGASAS is not set
# CONFIG_MPT_SCSI is not set
# CONFIG_SDCARD is not set
# CONFIG_COREBOOT_FLASH is not set
EOF

make -C "${SRC_DIR}" olddefconfig
make -C "${SRC_DIR}" -j"$(nproc)" EXTRAVERSION="-SnapBIOS-BradleyCallison"

BUILT_BIN="${SRC_DIR}/out/bios.bin"
if [[ ! -f "${BUILT_BIN}" ]]; then
  echo "ERROR: SeaBIOS build did not produce ${BUILT_BIN}" >&2
  exit 1
fi

BUILT_SIZE=$(stat -c%s "${BUILT_BIN}")
if [[ "${BUILT_SIZE}" -ne 262144 ]]; then
  echo "ERROR: Expected exact 262144-byte snapbios-256k.bin, got ${BUILT_SIZE} bytes" >&2
  exit 1
fi

if ! grep -aq "SnapBIOS" "${BUILT_BIN}"; then
  echo "ERROR: Built ${BUILT_BIN} missing SnapBIOS banner string" >&2
  exit 1
fi

cp -vf "${BUILT_BIN}" "${OUT_PATH}"
echo "OK: Built ${OUT_PATH} (${BUILT_SIZE} bytes) sha256=$(sha256sum "${OUT_PATH}" | awk '{print $1}')"
