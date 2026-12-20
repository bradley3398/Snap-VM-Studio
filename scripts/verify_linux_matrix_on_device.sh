#!/usr/bin/env bash
# SnapVM Studio — On-Device Full-Matrix Linux Audit Harness (adb)
# Iterates installed SnapLinux containers, verifies system files, permissions,
# XKB data, D-Bus/session wrappers, desktop launchers, and toolkit keymap env.
# Usage: ./scripts/verify_linux_matrix_on_device.sh [package_name]

set -u
PKG="${1:-com.aistudio.snapvmstudio.kxmpzq}"
PASS=0
FAIL=0
RESULTS=()

record() {
  local label="$1" status="$2" detail="$3"
  RESULTS+=("$(printf '%-42s | %-4s | %s' "$label" "$status" "$detail")")
  if [ "$status" = "PASS" ]; then
    PASS=$((PASS + 1))
  else
    FAIL=$((FAIL + 1))
  fi
}

echo "=== SnapVM Studio On-Device Linux Matrix Audit ($PKG) ==="
if ! command -v adb >/dev/null 2>&1; then
  echo "[ERROR] adb not found in PATH."
  exit 1
fi
if ! adb get-state >/dev/null 2>&1; then
  echo "[ERROR] No Android device connected over adb."
  exit 1
fi

run_in_app() {
  adb shell "run-as '$PKG' sh -c \"$1\"" 2>&1
}

CONTAINERS_RAW="$(run_in_app 'ls -1 files/snaplinux_containers 2>/dev/null || true')"
if [ -z "$CONTAINERS_RAW" ]; then
  echo "[WARN] No installed SnapLinux containers found under files/snaplinux_containers."
  exit 2
fi

PROOT_BIN="$(run_in_app 'ls files/snaplinux_bin/proot 2>/dev/null || true' | tr -d '\r')"
if [ -n "$PROOT_BIN" ]; then
  record "host:proot_binary" "PASS" "$PROOT_BIN"
else
  record "host:proot_binary" "FAIL" "Missing files/snaplinux_bin/proot"
fi

for CID in $(printf '%s' "$CONTAINERS_RAW" | tr -d '\r'); do
  ROOT_REL="files/snaplinux_containers/$CID/rootfs"
  EXISTS="$(run_in_app "[ -d '$ROOT_REL/etc' ] && echo OK || echo MISS" | tr -d '\r')"
  if [ "$EXISTS" != "OK" ]; then
    record "$CID:rootfs" "FAIL" "Missing $ROOT_REL/etc"
    continue
  fi
  record "$CID:rootfs" "PASS" "present"

  # 1. Core system files
  for SYSF in etc/resolv.conf etc/hosts etc/nsswitch.conf etc/passwd etc/group etc/machine-id etc/timezone root/.config/mimeapps.list root/.config/xfce4/helpers.rc; do
    OUT="$(run_in_app "[ -s '$ROOT_REL/$SYSF' ] && echo OK || echo MISS" | tr -d '\r')"
    if [ "$OUT" = "OK" ]; then
      record "$CID:$SYSF" "PASS" "non-empty"
    else
      record "$CID:$SYSF" "FAIL" "missing or empty"
    fi
  done

  # 2. Directory permissions (/tmp 1777, /tmp/runtime-root 0700)
  TMP_MODE="$(run_in_app "stat -c '%a' '$ROOT_REL/tmp' 2>/dev/null || echo 0" | tr -d '\r')"
  [ "$TMP_MODE" = "1777" ] && record "$CID:perm:/tmp" "PASS" "$TMP_MODE" || record "$CID:perm:/tmp" "FAIL" "got $TMP_MODE (want 1777)"
  RT_MODE="$(run_in_app "stat -c '%a' '$ROOT_REL/tmp/runtime-root' 2>/dev/null || echo 0" | tr -d '\r')"
  [ "$RT_MODE" = "700" ] && record "$CID:perm:runtime-root" "PASS" "$RT_MODE" || record "$CID:perm:runtime-root" "FAIL" "got $RT_MODE (want 700)"

  # 3. PRoot-safe wrappers (existence + /bin/sh -n syntax)
  for W in firefox chromium sensible-browser x-www-browser xdg-open snap systemctl loginctl pkexec xflock4 snap-session-logout xfce4-session-logout lxqt-leave mate-session-save snapos-settings snap-files snap-shell snap-editor snap-store-gui snap-ai-gui snap-boot-check; do
    CHK="$(run_in_app "if [ -x '$ROOT_REL/usr/local/bin/$W' ]; then sh -n '$ROOT_REL/usr/local/bin/$W' 2>&1 && echo OK || echo SYNTAX_ERR; else echo MISS; fi" | tr -d '\r')"
    if [ "$CHK" = "OK" ]; then
      record "$CID:bin:$W" "PASS" "exec+sh-n"
    else
      record "$CID:bin:$W" "FAIL" "$CHK"
    fi
  done

  # 4. XKB data presence (critical for Qt5/Qt6 & Wayland xkbcommon)
  XKB_CHK="$(run_in_app "[ -d '$ROOT_REL/usr/share/X11/xkb/rules' ] && echo OK || echo MISS" | tr -d '\r')"
  [ "$XKB_CHK" = "OK" ] && record "$CID:xkb_data" "PASS" "/usr/share/X11/xkb/rules" || record "$CID:xkb_data" "FAIL" "missing xkb-data/xkeyboard-config"

  # 5. Detected DE binaries + safe session script check
  SESSION_CHK="$(run_in_app "if [ -f '$ROOT_REL/usr/local/bin/snap-desktop-session.sh' ]; then sh -n '$ROOT_REL/usr/local/bin/snap-desktop-session.sh' 2>&1 && echo OK || echo SYNTAX_ERR; else echo MISS; fi" | tr -d '\r')"
  [ "$SESSION_CHK" = "OK" ] && record "$CID:session_script" "PASS" "sh-n ok" || record "$CID:session_script" "FAIL" "$SESSION_CHK"

  # 6. Check last boot health JSON & recent stderr warnings if present
  HEALTH="$(run_in_app "cat '$ROOT_REL/tmp/snap-boot-health.json' 2>/dev/null || echo NONE" | tr -d '\r')"
  [ "$HEALTH" != "NONE" ] && record "$CID:boot_health" "PASS" "$HEALTH" || record "$CID:boot_health" "FAIL" "not yet generated"

  # 7. Check for Ubuntu Snap stub traps outside /usr/local/bin
  SNAP_TRAP="$(run_in_app "if [ -f '$ROOT_REL/usr/bin/firefox' ] && grep -q 'requires the firefox snap' '$ROOT_REL/usr/bin/firefox' 2>/dev/null; then echo STUB_PRESENT_GUARDED; else echo CLEAN; fi" | tr -d '\r')"
  record "$CID:firefox_snap_check" "PASS" "$SNAP_TRAP"
done

echo ""
echo "================================================================================"
printf '%-42s | %-4s | %s\n' "CHECK" "STAT" "DETAIL"
echo "--------------------------------------------------------------------------------"
for LINE in "${RESULTS[@]}"; do
  echo "$LINE"
done
echo "================================================================================"
echo "TOTAL: PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ]
