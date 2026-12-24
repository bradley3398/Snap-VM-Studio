package com.ruralerides.snapvm.engine

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Helper for running Wine / Proton on an upstream C X.Org (`Xtigervnc` / `Xvnc`) display server
 * reused from an installed SnapLinux PRoot container.
 *
 * Port isolation:
 * - QEMU VNC:           `5900..5909`
 * - SnapLinux TigerVNC: `5910..5919` (X11 `:10..:19`, TCP `6010..6019`)
 * - Wine TigerVNC:      `5921..5929` (X11 `:1..:9`,  TCP `6001..6009`)
 *
 * Wine connects to `DISPLAY=127.0.0.1:<displayNumber>` over loopback TCP (`-listen tcp -ac`),
 * while Android's existing [VncClient] renders the RFB TrueColor framebuffer on `127.0.0.1:<rfbPort>`
 * (`-localhost -SecurityTypes None`). If no Linux container has `Xtigervnc`/`Xvnc` installed or
 * binding fails, Wine cleanly falls back to Embedded `SNAPVM-X11`.
 */
object WineTigerVncBridge {

    const val WINE_RFB_PORT_BASE = 5920
    const val WINE_X11_TCP_BASE = 6000

    /**
     * Disjoint RFB loopback port for a Wine display slot `:1..:9` (`5921..5929`).
     */
    fun rfbPortForDisplay(displayNumber: Int): Int {
        val clamped = displayNumber.coerceIn(
            SnapDisplayPortPool.WINE_DISPLAY_MIN,
            SnapDisplayPortPool.WINE_DISPLAY_MAX
        )
        return WINE_RFB_PORT_BASE + clamped
    }

    /**
     * Finds an installed SnapLinux container rootfs that already provides `Xtigervnc` or `Xvnc`.
     */
    fun findXorgHostRootfs(filesDir: File): File? {
        val instances = runCatching { SnapLinuxContainerEngine.listInstalledDistros(filesDir) }
            .getOrDefault(emptyList())
        return instances
            .firstOrNull { SnapLinuxHardeningAndProvisionEngine.hasNativeXorgVncBinary(it.rootDir) }
            ?.rootDir
    }

    /**
     * Checks whether any installed SnapLinux container currently provides `Xtigervnc` or `Xvnc`.
     */
    fun isTigerVncAvailable(filesDir: File): Boolean = findXorgHostRootfs(filesDir) != null

    /**
     * Returns the path to the installed host Linux container's display label, or `null` if unavailable.
     */
    fun findXorgHostDisplayName(filesDir: File): String? {
        val instances = runCatching { SnapLinuxContainerEngine.listInstalledDistros(filesDir) }
            .getOrDefault(emptyList())
        return instances
            .firstOrNull { SnapLinuxHardeningAndProvisionEngine.hasNativeXorgVncBinary(it.rootDir) }
            ?.displayTitle
    }

    /**
     * Builds the PRoot shell script that hosts a headless `Xtigervnc`/`Xvnc` server exclusively for
     * a Wine / Proton session, cleans up on exit, and keeps running while Wine is active.
     */
    fun buildTigerVncLaunchScript(
        displayNumber: Int,
        rfbPort: Int,
        width: Int,
        height: Int,
        dpi: Int = 96,
        startWindowManager: Boolean = false
    ): String {
        val safeDisp = displayNumber.coerceIn(1, 19)
        val safeRfb = rfbPort.coerceIn(1024, 65535)
        val safeW = width.coerceIn(640, 3840) and 1.inv()
        val safeH = height.coerceIn(480, 2160) and 1.inv()
        val safeDpi = dpi.coerceIn(72, 240)
        val x11Port = WINE_X11_TCP_BASE + safeDisp

        return buildString {
            append("#!/bin/sh\n")
            append("XORG_PID=\"\"\n")
            append("WM_PID=\"\"\n")
            append("cleanup() {\n")
            append("  [ -n \"\$WM_PID\" ] && kill \"\$WM_PID\" 2>/dev/null || true\n")
            append("  [ -n \"\$XORG_PID\" ] && kill \"\$XORG_PID\" 2>/dev/null || true\n")
            append("  rm -f /tmp/.X$safeDisp-lock /tmp/.X11-unix/X$safeDisp 2>/dev/null || true\n")
            append("}\n")
            append("trap cleanup EXIT INT TERM\n")
            append("XORG_BIN=\"\$(command -v Xtigervnc 2>/dev/null || command -v Xvnc 2>/dev/null || true)\"\n")
            append("if [ -z \"\$XORG_BIN\" ] || [ ! -x \"\$XORG_BIN\" ]; then\n")
            append("  echo \"[WINE-TIGERVNC ERROR] Neither Xtigervnc nor Xvnc found in Linux rootfs.\"\n")
            append("  exit 1\n")
            append("fi\n")
            append("rm -f /tmp/.X$safeDisp-lock /tmp/.X11-unix/X$safeDisp 2>/dev/null || true\n")
            append("mkdir -p /tmp/.X11-unix 2>/dev/null || true\n")
            append("chmod 1777 /tmp /tmp/.X11-unix 2>/dev/null || true\n")
            append("echo \"[WINE-TIGERVNC] Starting \$XORG_BIN :$safeDisp (TCP 127.0.0.1:$x11Port, RFB 127.0.0.1:$safeRfb, ${safeW}x${safeH} @ ${safeDpi} DPI)...\"\n")
            append("\"\$XORG_BIN\" :$safeDisp -rfbport $safeRfb -localhost -SecurityTypes None -geometry ${safeW}x${safeH} -dpi $safeDpi -depth 24 -AlwaysShared -AcceptSetDesktopSize=1 -listen tcp -ac -pn -noreset >/tmp/wine-tigervnc-$safeDisp.log 2>&1 &\n")
            append("XORG_PID=\$!\n")
            append("sleep 0.35\n")
            append("if ! kill -0 \"\$XORG_PID\" 2>/dev/null; then\n")
            append("  echo \"[WINE-TIGERVNC WARN] Retrying with compatibility flags:\"\n")
            append("  cat /tmp/wine-tigervnc-$safeDisp.log 2>/dev/null | head -n 10 || true\n")
            append("  rm -f /tmp/.X$safeDisp-lock /tmp/.X11-unix/X$safeDisp 2>/dev/null || true\n")
            append("  \"\$XORG_BIN\" :$safeDisp -rfbport $safeRfb -localhost -SecurityTypes None -geometry ${safeW}x${safeH} -depth 24 -AlwaysShared -listen tcp -ac -noreset >/tmp/wine-tigervnc-$safeDisp.log 2>&1 &\n")
            append("  XORG_PID=\$!\n")
            append("fi\n")
            append("_w=0\n")
            append("while [ \"\$_w\" -lt 30 ]; do\n")
            append("  if [ -S /tmp/.X11-unix/X$safeDisp ]; then break; fi\n")
            append("  if ! kill -0 \"\$XORG_PID\" 2>/dev/null; then break; fi\n")
            append("  sleep 0.2\n")
            append("  _w=\$((_w + 1))\n")
            append("done\n")
            append("if ! kill -0 \"\$XORG_PID\" 2>/dev/null; then\n")
            append("  echo \"[WINE-TIGERVNC ERROR] Xtigervnc exited early:\"\n")
            append("  cat /tmp/wine-tigervnc-$safeDisp.log 2>/dev/null | head -n 16 || true\n")
            append("  exit 1\n")
            append("fi\n")
            append("export DISPLAY=:$safeDisp\n")
            append("if command -v xsetroot >/dev/null 2>&1; then\n")
            append("  xsetroot -solid \"#0B1220\" 2>/dev/null || true\n")
            append("fi\n")
            if (startWindowManager) {
                append("if command -v openbox >/dev/null 2>&1; then\n")
                append("  openbox >/tmp/wine-wm-$safeDisp.log 2>&1 &\n")
                append("  WM_PID=\$!\n")
                append("elif command -v xfwm4 >/dev/null 2>&1; then\n")
                append("  xfwm4 --compositor=off >/tmp/wine-wm-$safeDisp.log 2>&1 &\n")
                append("  WM_PID=\$!\n")
                append("fi\n")
            }
            append("echo \"[WINE-TIGERVNC] Online (PID=\$XORG_PID, X11=127.0.0.1:$x11Port, RFB=127.0.0.1:$safeRfb)\"\n")
            append("wait \"\$XORG_PID\"\n")
        }
    }

    /**
     * Tests whether a loopback TCP port is currently accepting connections.
     */
    fun isLoopbackPortAccepting(port: Int, timeoutMs: Int = 250): Boolean {
        if (port !in 1..65535) return false
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Polls until both the X11 TCP port (`6000 + displayNumber`) and the RFB port (`5920 + displayNumber`)
     * accept loopback connections, or returns `false` if the host process exits or times out.
     */
    fun waitForPortsReady(
        x11Port: Int,
        rfbPort: Int,
        process: Process,
        timeoutMs: Long = 10_000L
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) return false
            if (isLoopbackPortAccepting(x11Port, 180) && isLoopbackPortAccepting(rfbPort, 180)) {
                return true
            }
            Thread.sleep(160L)
        }
        return false
    }
}
