package com.ruralerides.snapvm.engine

import java.util.Locale

/**
 * 100% deterministic offline diagnostic & command advisor.
 * Covers Windows BSOD stop codes, PCI Hardware IDs, SnapMark bottlenecks,
 * TCG tuning advice, clipboard text transforms, smart replies, and XP/7/10/11
 * / Linux recipes whenever cloud AI is offline, unconfigured, or rate-limited.
 */
object SnapAiOfflineAdvisor {

    data class OfflineAdvice(
        val reply: String,
        val suggestedCommand: String = "",
        val commandRisk: String = "none" // "none" | "low" | "elevated"
    )

    fun answerChat(prompt: String, persona: String = "general", context: String = ""): OfflineAdvice {
        val combined = "$prompt $context".uppercase(Locale.US)
        return when {
            combined.contains("0X7B") || combined.contains("INACCESSIBLE_BOOT_DEVICE") -> OfflineAdvice(
                reply = "Stop 0x7B (INACCESSIBLE_BOOT_DEVICE): Windows lacks a boot-start storage driver for the virtual controller. " +
                    "Switch storage back to IDE/SATA AHCI, boot Windows, run 'Prep VirtIO / Zero-UHCI' in SnapVM Guest Studio Drivers tab so viostor has Start=0, then switch back.",
                suggestedCommand = "sc config viostor start= boot",
                commandRisk = "elevated"
            )
            combined.contains("0X1E") || combined.contains("KMODE_EXCEPTION") -> OfflineAdvice(
                reply = "Stop 0x1E (KMODE_EXCEPTION_NOT_HANDLED): Usually caused by a buggy kernel driver or CPU feature mismatch under TCG. " +
                    "Check recent driver installs, roll back via Snapshots, and verify SMP cores match the host performance cluster.",
                suggestedCommand = "verifier /querysettings",
                commandRisk = "low"
            )
            combined.contains("0X3B") || combined.contains("SYSTEM_SERVICE_EXCEPTION") -> OfflineAdvice(
                reply = "Stop 0x3B (SYSTEM_SERVICE_EXCEPTION): Common after updating display/WDDM drivers. " +
                    "Windows 7/Vista stays safest on vmvga.vgpu=9 (QGE 3D-AHB). Disable DWM transparency or roll back the display driver if recurring.",
                suggestedCommand = "sfc /scannow",
                commandRisk = "elevated"
            )
            combined.contains("0XD1") || combined.contains("DRIVER_IRQL") -> OfflineAdvice(
                reply = "Stop 0xD1 (DRIVER_IRQL_NOT_LESS_OR_EQUAL): A driver accessed invalid memory at high IRQL. " +
                    "Most often network (NetKVM/e1000) or audio. Update from SnapDrivers.iso or disable UHCI controllers.",
                suggestedCommand = "pnputil /enum-drivers",
                commandRisk = "low"
            )
            combined.contains("0X116") || combined.contains("VIDEO_TDR") -> OfflineAdvice(
                reply = "Stop 0x116 (VIDEO_TDR_FAILURE): The guest GPU driver timed out waiting for a 3D command. " +
                    "Lower in-game resolution/AA, keep thermal ceiling below 82°C, and verify host is not throttling.",
                suggestedCommand = "wmic path win32_VideoController get Name,DriverVersion",
                commandRisk = "low"
            )
            combined.contains("15AD") || combined.contains("SVGA") -> OfflineAdvice(
                reply = "PCI Vendor 15AD (VMware SVGA 3D): Use standalone video_wddm / vm3dmp display INF rather than full VMware Tools bloat for best TCG FPS.",
                suggestedCommand = "pnputil /add-driver \"D:\\AERO\\*.inf\" /install",
                commandRisk = "elevated"
            )
            combined.contains("1B36") || combined.contains("QXL") -> OfflineAdvice(
                reply = "PCI Vendor 1B36 (Red Hat QXL): Install drv_qxl_wddm_dod (Win8/10/11) or drv_spice_guest_tools (Win7) via SnapDrivers.",
                suggestedCommand = "pnputil /enum-drivers",
                commandRisk = "low"
            )
            combined.contains("1AF4") || combined.contains("VIRTIO") -> OfflineAdvice(
                reply = "PCI Vendor 1AF4 (VirtIO paravirtual device): Match OS version — WinXP: virtio_win_xp, Win7: virtio_win_0_1_173_9, Win10/11: virtio_win_stable_iso.",
                suggestedCommand = "sc query viostor",
                commandRisk = "low"
            )
            combined.contains("SNAPMARK") || combined.contains("FPS") || combined.contains("SLOW") || combined.contains("BENCH") -> OfflineAdvice(
                reply = "SnapMark TCG Tuning Tips: (1) Avoid UHCI USB controllers when idle, (2) Use VirtIO disk/net with viostor Start=0, " +
                    "(3) Match guest resolution to 720p/1080p for heavy 3D, (4) Keep Android battery unrestricted & temps under 79°C, (5) Disable heavy Windows startup apps.",
                suggestedCommand = "powercfg /list",
                commandRisk = "low"
            )
            combined.contains("LINUX") || combined.contains("BASH") || persona == "coder" -> OfflineAdvice(
                reply = "Quick Linux / Script recipe ready. Review before running — SnapAI never auto-executes commands.",
                suggestedCommand = if (combined.contains("LINUX")) "uname -a && lscpu | head -n 12" else "systeminfo | findstr /B /C:\"OS\" /C:\"System\"",
                commandRisk = "low"
            )
            else -> OfflineAdvice(
                reply = "Offline Advisor active (${persona.replaceFirstChar { it.uppercase(Locale.US) }} mode). " +
                    "Connect to the internet with a built-in GEMINI_API_KEY or configure a Local AI URL in Settings -> SnapAI for full open-ended answers. " +
                    "You can ask about BSOD codes (0x7B, 0x1E, 0x3B, 0xD1, 0x116), PCI IDs (15AD, 1B36, 1AF4), or SnapMark FPS tuning.",
                suggestedCommand = "",
                commandRisk = "none"
            )
        }
    }

    fun diagnose(kind: String, payload: String): OfflineAdvice {
        val k = kind.lowercase(Locale.US)
        val prefix = when (k) {
            "bsod" -> "BSOD Root-Cause Analysis: "
            "drivers" -> "Driver & Hardware Audit: "
            "snapmark" -> "SnapMark Bottleneck Coach: "
            "file" -> "Offline File Summary: "
            else -> "Diagnostic Summary: "
        }
        val base = answerChat(payload, if (k == "snapmark") "doctor" else "general", kind)
        return base.copy(reply = prefix + base.reply)
    }

    fun transformClipboard(action: String, text: String, targetLang: String = "English"): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        return when (action.lowercase(Locale.US)) {
            "summarize" -> {
                val lines = trimmed.lines().filter { it.isNotBlank() }
                "Summary (${lines.size} line(s), ${trimmed.length} chars): " + lines.take(2).joinToString(" / ").take(240)
            }
            "bullets" -> trimmed.lines().filter { it.isNotBlank() }.take(12).joinToString("\n") { "• ${it.trim()}" }
            "fix_grammar" -> trimmed.replace(Regex("[ \\t]+"), " ").replaceFirstChar { it.uppercase(Locale.US) }
            "rewrite_pro" -> trimmed.replaceFirstChar { it.uppercase(Locale.US) }.let {
                if (it.endsWith(".") || it.endsWith("!") || it.endsWith("?")) it else "$it."
            }
            "rewrite_casual" -> trimmed.lowercase(Locale.US)
            "translate" -> "[Offline mode: translation to $targetLang requires Gemini Cloud or Local AI] $trimmed"
            "explain_code" -> "Offline code scan: ${trimmed.lines().size} line(s), ${trimmed.length} chars. Connect Gemini/Local AI for deep line-by-line analysis."
            else -> trimmed
        }
    }

    fun suggestReplies(sender: String, message: String, appName: String = ""): List<String> {
        val lower = message.lowercase(Locale.US)
        return when {
            "?" in lower || lower.contains("where") || lower.contains("when") -> listOf(
                "On my way!",
                "I'll check and get back to you shortly.",
                "Thanks for checking in, $sender — I'll update you soon."
            )
            lower.contains("thank") || lower.contains("appreciate") -> listOf(
                "You're welcome!",
                "Happy to help anytime!",
                "My pleasure, let me know if you need anything else."
            )
            lower.contains("call") -> listOf(
                "Calling you right back.",
                "Can I call you in 10 minutes?",
                "I'm wrapping something up and will reach out shortly."
            )
            else -> listOf(
                "Got it, thanks!",
                "Sounds good to me!",
                "Received${if (appName.isNotBlank()) " via $appName" else ""} — I'll follow up soon."
            )
        }
    }
}
