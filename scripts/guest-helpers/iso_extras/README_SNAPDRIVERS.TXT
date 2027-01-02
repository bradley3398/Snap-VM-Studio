SnapVM Studio - SnapDrivers.iso ("No One Left Out" Offline Companion)
Created by Bradley Callison | Rural ERides
======================================================================

WINDOWS QUICK START:
  1. Double-click START_HERE.CMD (auto-picks 64-bit or 32-bit SnapVM Guest Studio).
  2. Open "Drivers & Healer" -> "Detect & Install ALL (Auto)" to install VMVGA/VirtIO drivers.
  3. Open "Software Store" to install allowlisted apps (SHA-256 verified over 10.0.2.2:18745).
  4. Optional right-click Explorer tools: TOOLS\Install_Context_Menus.cmd

EXTRA WINDOWS TOOLS (TOOLS\):
  - Install_Context_Menus.cmd : Adds "Send to Host Share", "Print on Phone", "Save to Gallery", "Ask SnapAI"
  - Ask_SnapAI.cmd            : Quick CLI prompt to SnapAI Studio tab
  - Fix_Old_Windows_TLS.cmd   : Enables TLS 1.2 Schannel registry keys on Windows 7 / 8 / 8.1
  - Sync_Clock_From_Phone.cmd : Forces Windows Time resync
  - SnapRescue.cmd            : Safe diagnostic report & driver status dump to Desktop
  - Mount_HostShare.cmd       : Opens the Android Host Share relay endpoint / Desktop shortcut
  - Touch_Friendly_Setup.cmd  : Slightly larger scrollbars/touch targets for phone screens

LINUX GUESTS (LINUX\):
  sudo bash /media/*/SnapDrivers/LINUX/install_snapvm_guest.sh
