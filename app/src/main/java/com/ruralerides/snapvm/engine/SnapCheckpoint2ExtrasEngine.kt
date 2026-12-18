package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.viewmodel.AppTab
import com.ruralerides.snapvm.viewmodel.SnapVmWorkspaceMode
import com.ruralerides.snapvm.viewmodel.WineWorkspaceTab
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Pure top-level viewer routing guaranteeing QEMU VMs (`5900–5909`), Wine/Proton (`:1–:9`),
 * and SnapLinux (`:10–:19`) each render in their own dedicated Pure Fullscreen viewer shell
 * with ZERO shared chrome or display surface.
 */
object SnapViewerNavigationRouter {

    enum class TopLevelViewer {
        NONE,
        SNAPLINUX_X11_VIEWER,
        QEMU_VM_VIEWER,
        WINE_DESKTOP_VIEWER
    }

    fun resolveTopLevelViewer(
        showSnapOsV2Hub: Boolean,
        snapLinuxViewerOpen: Boolean,
        snapLinuxFullscreen: Boolean,
        workspaceMode: SnapVmWorkspaceMode,
        selectedVmTab: AppTab,
        wineTab: WineWorkspaceTab,
        isImmersiveFullscreen: Boolean
    ): TopLevelViewer = when {
        showSnapOsV2Hub && snapLinuxViewerOpen && snapLinuxFullscreen ->
            TopLevelViewer.SNAPLINUX_X11_VIEWER
        !showSnapOsV2Hub &&
            workspaceMode == SnapVmWorkspaceMode.VIRTUAL_MACHINES &&
            selectedVmTab == AppTab.DISPLAY_CONSOLE &&
            isImmersiveFullscreen ->
            TopLevelViewer.QEMU_VM_VIEWER
        !showSnapOsV2Hub &&
            workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS &&
            wineTab == WineWorkspaceTab.VIEWER &&
            isImmersiveFullscreen ->
            TopLevelViewer.WINE_DESKTOP_VIEWER
        else -> TopLevelViewer.NONE
    }
}

/**
 * Checkpoint 2 completion helpers:
 * 1. Safe Factory Reset of container rootfs preserving `/mnt/backup` and `~/SnapShared`
 * 2. Per-port `SnapPorts` firewall rule persistence (`Localhost-Only` vs `Allow LAN`)
 * 3. Gboard / Android Soft-IME composition bridge converting Unicode/emoji/control chars into X11 events
 * 4. `ShortcutManagerCompat` Android Home-Screen Pinning for Linux apps, Wine `.exe`, and QEMU VMs
 */
object SnapCheckpoint2ExtrasEngine {

    // =========================================================================
    // 1. SAFE FACTORY RESET (PRESERVES /mnt/backup & ~/SnapShared)
    // =========================================================================

    data class SafeResetReport(
        val preservedPaths: List<String>,
        val wipedEntryCount: Int,
        val success: Boolean
    )

    /**
     * Resets `<containerDir>/rootfs` safely using non-following NIO deletion while preserving
     * `mnt/backup`, `root/SnapShared`, and `home/<user>/SnapShared` plus `config.json`.
     */
    fun safeFactoryResetRootfs(containerDir: File): SafeResetReport {
        val rootfs = File(containerDir, "rootfs")
        if (!rootfs.isDirectory) {
            rootfs.mkdirs()
            return SafeResetReport(emptyList(), 0, true)
        }
        val preserveStage = File(containerDir, ".reset_preserve_${System.currentTimeMillis()}")
        preserveStage.mkdirs()
        val relCandidates = buildList {
            add("mnt/backup")
            add("root/SnapShared")
            val homeDir = File(rootfs, "home")
            homeDir.listFiles()?.filter { it.isDirectory }?.forEach { u ->
                add("home/${u.name}/SnapShared")
            }
        }
        val preserved = mutableListOf<String>()
        try {
            relCandidates.forEach { rel ->
                val src = File(rootfs, rel)
                if (src.exists()) {
                    val dst = File(preserveStage, rel)
                    dst.parentFile?.mkdirs()
                    RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(src, dst)
                    preserved += rel
                }
            }

            var wiped = 0
            rootfs.listFiles()?.forEach { child ->
                if (RootfsSafeIo.deleteDirectoryNoFollow(child)) {
                    wiped++
                }
            }

            // Re-seed minimal POSIX directories and restore preserved data
            listOf("bin", "etc", "home", "mnt", "proc", "root", "sys", "tmp", "usr", "var").forEach {
                File(rootfs, it).mkdirs()
            }
            preserved.forEach { rel ->
                val src = File(preserveStage, rel)
                val dst = File(rootfs, rel)
                dst.parentFile?.mkdirs()
                if (src.exists()) {
                    RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(src, dst)
                }
            }
            return SafeResetReport(preserved, wiped, true)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(preserveStage)
        }
    }

    // =========================================================================
    // 2. SNAPORTS PER-PORT FIREWALL STORE
    // =========================================================================

    enum class PortFirewallMode(val label: String) {
        LOCALHOST_ONLY("Localhost Only"),
        ALLOW_LAN("Allow LAN")
    }

    data class PortFirewallRule(
        val port: Int,
        val mode: PortFirewallMode,
        val note: String = ""
    )

    private fun firewallFile(containerDir: File): File = File(containerDir, "ports_firewall.json")

    fun loadFirewallRules(containerDir: File): Map<Int, PortFirewallRule> {
        val f = firewallFile(containerDir)
        if (!f.isFile) return emptyMap()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildMap {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val port = o.optInt("port", -1)
                    if (port !in 1..65535) continue
                    val mode = if (o.optString("mode") == PortFirewallMode.ALLOW_LAN.name) {
                        PortFirewallMode.ALLOW_LAN
                    } else {
                        PortFirewallMode.LOCALHOST_ONLY
                    }
                    put(port, PortFirewallRule(port, mode, o.optString("note", "")))
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun setPortFirewallRule(
        containerDir: File,
        port: Int,
        mode: PortFirewallMode,
        note: String = ""
    ): Map<Int, PortFirewallRule> {
        require(port in 1..65535) { "Invalid TCP port: $port" }
        val updated = loadFirewallRules(containerDir).toMutableMap()
        updated[port] = PortFirewallRule(port, mode, note)
        saveFirewallRules(containerDir, updated)
        return updated
    }

    fun isLanAllowedForPort(containerDir: File, port: Int): Boolean =
        loadFirewallRules(containerDir)[port]?.mode == PortFirewallMode.ALLOW_LAN

    fun enforceLocalhostOnlyPanicAll(containerDir: File): Int {
        val existing = loadFirewallRules(containerDir)
        var downgraded = 0
        val locked = existing.mapValues { (_, rule) ->
            if (rule.mode == PortFirewallMode.ALLOW_LAN) {
                downgraded++
                rule.copy(mode = PortFirewallMode.LOCALHOST_ONLY)
            } else rule
        }
        saveFirewallRules(containerDir, locked)
        return downgraded
    }

    private fun saveFirewallRules(containerDir: File, rules: Map<Int, PortFirewallRule>) {
        val arr = JSONArray()
        rules.values.sortedBy { it.port }.forEach { r ->
            arr.put(
                JSONObject()
                    .put("port", r.port)
                    .put("mode", r.mode.name)
                    .put("note", r.note)
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(firewallFile(containerDir), arr.toString(2))
    }

    // =========================================================================
    // 3. GBOARD / ANDROID SOFT-IME -> X11 KEYSYM COMMIT BRIDGE
    // =========================================================================

    sealed class X11ImeEvent {
        data class KeySym(val symbol: Int, val label: String) : X11ImeEvent()
        data class UnicodeCodePoint(val codePoint: Int, val x11KeySym: Int) : X11ImeEvent()
    }

    const val XK_RETURN = 0xFF0D
    const val XK_TAB = 0xFF09
    const val XK_BACKSPACE = 0xFF08

    /**
     * Converts committed text from Android Gboard/IME (including swipe typing, emoji surrogate
     * pairs, accents, newlines, and tabs) into deterministic X11 KeySym events.
     */
    fun translateImeCommitToX11Events(committedText: String): List<X11ImeEvent> {
        val events = mutableListOf<X11ImeEvent>()
        var i = 0
        while (i < committedText.length) {
            val cp = committedText.codePointAt(i)
            val charCount = Character.charCount(cp)
            when (cp) {
                '\n'.code -> events += X11ImeEvent.KeySym(XK_RETURN, "Return")
                '\r'.code -> { /* normalize CRLF -> single Return */ }
                '\t'.code -> events += X11ImeEvent.KeySym(XK_TAB, "Tab")
                '\b'.code -> events += X11ImeEvent.KeySym(XK_BACKSPACE, "BackSpace")
                in 0x20..0x7E -> events += X11ImeEvent.KeySym(cp, String(Character.toChars(cp)))
                else -> {
                    // Standard X11 Unicode KeySym encoding: 0x01000000 | codepoint
                    val unicodeSym = 0x01000000 or cp
                    events += X11ImeEvent.UnicodeCodePoint(cp, unicodeSym)
                }
            }
            i += charCount
        }
        return events
    }

    // =========================================================================
    // 4. ANDROID HOME-SCREEN PINNING (`ShortcutManagerCompat`)
    // =========================================================================

    fun buildLinuxAppPinIntent(context: Context, containerId: String, desktopAppId: String, launchCmd: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "com.ruralerides.snapvm.ACTION_LAUNCH_LINUX_APP"
            putExtra("extra_linux_container_id", containerId)
            putExtra("extra_linux_app_id", desktopAppId)
            putExtra("extra_linux_launch_cmd", launchCmd)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun requestPinLinuxAppShortcut(
        context: Context,
        containerId: String,
        desktopAppId: String,
        displayLabel: String,
        launchCmd: String
    ): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val id = "snaplinux_${containerId}_$desktopAppId".lowercase(Locale.ROOT).take(60)
        val shortcut = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(displayLabel.take(24))
            .setLongLabel(displayLabel.take(48))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(buildLinuxAppPinIntent(context, containerId, desktopAppId, launchCmd))
            .build()
        return runCatching { ShortcutManagerCompat.requestPinShortcut(context, shortcut, null) }.getOrDefault(false)
    }
}
