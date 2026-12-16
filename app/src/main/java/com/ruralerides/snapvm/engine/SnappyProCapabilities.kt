package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Expanded Snappy Hybrid AI Capabilities:
 * - Natural-Language VM & Wine/Proton Setup Blueprint Parser (zero hardcoded keys, works online & offline)
 * - Live Framebuffer Vision Capture (VNC / [SNAPVM-X11] ImageBitmap -> compressed JPEG + offline visual diagnostics)
 * - Hands-Free Voice Command Intent Router (strictly whitelisted local actions + spoken TTS confirmations)
 * - Smart Game & OS Auto-Tuning Proposals across Wine/Proton & QEMU Virtual Machines
 */
object SnappyProCapabilities {

    enum class VoiceActionType {
        TAKE_VM_SNAPSHOT,
        AUTO_FIX_CRASH,
        ANALYZE_LIVE_SCREEN,
        TOGGLE_AUDIO_MUTE,
        CYCLE_SCALING,
        TOGGLE_TOUCH_MODE,
        OPEN_WINE_TASK_MANAGER,
        CLEAR_SHADER_CACHE,
        LAUNCH_ACTIVE_TARGET,
        STOP_ACTIVE_TARGET,
        NATURAL_LANGUAGE_SETUP,
        ASK_SNAPPY_CHAT
    }

    data class VoiceCommandIntent(
        val action: VoiceActionType,
        val rawTranscript: String,
        val spokenConfirmation: String,
        val payloadText: String = rawTranscript
    )

    data class NaturalSetupBlueprint(
        val engineMode: EngineMode,
        val title: String,
        val summary: String,
        val vmEntity: VirtualMachineEntity,
        val wineDxWrapper: WineDxWrapperOption? = null,
        val wineBox64Preset: WinlatorBox64Preset? = null,
        val preferredProtonRuntime: BionicWineRuntimeOption? = null,
        val resolution: String = "1280x720"
    )

    data class FramebufferVisionCapture(
        val jpegBytes: ByteArray,
        val width: Int,
        val height: Int,
        val offlineVisualHint: String
    )

    /**
     * Routes a spoken Android SpeechRecognizer transcript to a strictly whitelisted local action.
     */
    fun routeVoiceCommand(transcript: String): VoiceCommandIntent {
        val clean = transcript.trim()
        val lower = clean.lowercase(Locale.ROOT)
        return when {
            lower.contains("snapshot") || lower.contains("checkpoint") || lower.contains("save state") ->
                VoiceCommandIntent(
                    action = VoiceActionType.TAKE_VM_SNAPSHOT,
                    rawTranscript = clean,
                    spokenConfirmation = "Saving a live checkpoint now."
                )

            lower.contains("fix crash") || lower.contains("auto fix") || lower.contains("auto-fix") ||
                lower.contains("heal") || lower.contains("repair") ->
                VoiceCommandIntent(
                    action = VoiceActionType.AUTO_FIX_CRASH,
                    rawTranscript = clean,
                    spokenConfirmation = "Running one-tap crash auto-heal."
                )

            lower.contains("analyze screen") || lower.contains("look at screen") || lower.contains("read screen") ||
                lower.contains("screenshot") || lower.contains("what is on screen") || lower.contains("error screen") ->
                VoiceCommandIntent(
                    action = VoiceActionType.ANALYZE_LIVE_SCREEN,
                    rawTranscript = clean,
                    spokenConfirmation = "Capturing the live display for Snappy Vision analysis."
                )

            lower.contains("mute") || lower.contains("unmute") || lower.contains("toggle audio") || lower.contains("sound") ->
                VoiceCommandIntent(
                    action = VoiceActionType.TOGGLE_AUDIO_MUTE,
                    rawTranscript = clean,
                    spokenConfirmation = "Toggling session audio."
                )

            lower.contains("scale") || lower.contains("stretch") || lower.contains("fit screen") || lower.contains("aspect") ->
                VoiceCommandIntent(
                    action = VoiceActionType.CYCLE_SCALING,
                    rawTranscript = clean,
                    spokenConfirmation = "Switching display scaling mode."
                )

            lower.contains("trackpad") || lower.contains("touch mode") || lower.contains("mouse mode") ->
                VoiceCommandIntent(
                    action = VoiceActionType.TOGGLE_TOUCH_MODE,
                    rawTranscript = clean,
                    spokenConfirmation = "Switching between direct touch and trackpad mode."
                )

            lower.contains("task manager") || lower.contains("running processes") || lower.contains("kill hung") ->
                VoiceCommandIntent(
                    action = VoiceActionType.OPEN_WINE_TASK_MANAGER,
                    rawTranscript = clean,
                    spokenConfirmation = "Opening Wine Task Manager."
                )

            lower.contains("shader cache") || lower.contains("clear cache") ->
                VoiceCommandIntent(
                    action = VoiceActionType.CLEAR_SHADER_CACHE,
                    rawTranscript = clean,
                    spokenConfirmation = "Clearing DXVK and Mesa shader caches."
                )

            (lower.startsWith("create ") || lower.startsWith("set up ") || lower.startsWith("setup ") || lower.startsWith("make ")) &&
                (lower.contains("vm") || lower.contains("virtual machine") || lower.contains("wine") ||
                    lower.contains("proton") || lower.contains("container") || lower.contains("windows") || lower.contains("linux")) ->
                VoiceCommandIntent(
                    action = VoiceActionType.NATURAL_LANGUAGE_SETUP,
                    rawTranscript = clean,
                    spokenConfirmation = "Building your requested environment now."
                )

            lower.startsWith("launch") || lower.startsWith("start ") || lower.startsWith("boot ") ->
                VoiceCommandIntent(
                    action = VoiceActionType.LAUNCH_ACTIVE_TARGET,
                    rawTranscript = clean,
                    spokenConfirmation = "Launching the active environment."
                )

            lower.startsWith("stop ") || lower.startsWith("shutdown") || lower.startsWith("shut down") || lower.startsWith("power off") ->
                VoiceCommandIntent(
                    action = VoiceActionType.STOP_ACTIVE_TARGET,
                    rawTranscript = clean,
                    spokenConfirmation = "Stopping the active session safely."
                )

            else ->
                VoiceCommandIntent(
                    action = VoiceActionType.ASK_SNAPPY_CHAT,
                    rawTranscript = clean,
                    spokenConfirmation = "Asking Snappy AI."
                )
        }
    }

    /**
     * Parses a plain-English setup request into a complete, ready-to-save Virtual Machine or Wine/Proton container blueprint.
     */
    fun parseNaturalLanguageSetup(
        prompt: String,
        hostProfile: UniversalCompatibilityMatrix.HostHardwareProfile? = null,
        hostRamMb: Int = 8192,
        hostCpuCores: Int = 8
    ): NaturalSetupBlueprint {
        val clean = prompt.trim()
        val lower = clean.lowercase(Locale.ROOT)

        // Extract requested RAM (e.g., "4gb", "2048 mb", "6 gb ram")
        val ramGbMatch = Regex("(\\d+)\\s*gb").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val ramMbMatch = Regex("(\\d{3,5})\\s*mb").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val requestedRamMb = when {
            ramGbMatch != null -> (ramGbMatch * 1024).coerceIn(512, 8192)
            ramMbMatch != null -> ramMbMatch.coerceIn(256, 8192)
            else -> null
        }

        // Extract requested CPU cores (e.g., "4 cores", "2 vcpu")
        val requestedCores = Regex("(\\d+)\\s*(core|cores|vcpu|vcpus|cpu)").find(lower)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 8)

        // Extract resolution if specified
        val resolution = when {
            lower.contains("1920") || lower.contains("1080p") || lower.contains("full hd") -> "1920x1080"
            lower.contains("1600") || lower.contains("900p") -> "1600x900"
            lower.contains("800x600") || lower.contains("retro") -> "800x600"
            lower.contains("1024x768") -> "1024x768"
            else -> "1280x720"
        }

        val wantsWine = lower.contains("wine") ||
            lower.contains("proton") ||
            lower.contains("container") ||
            lower.contains("dxvk") ||
            lower.contains("steam") ||
            lower.contains(".exe") ||
            (lower.contains("gaming") && !lower.contains("vm") && !lower.contains("virtual machine") && !lower.contains("iso"))

        if (wantsWine) {
            val isGaming = lower.contains("game") || lower.contains("gaming") || lower.contains("steam") ||
                lower.contains("dxvk") || lower.contains("3d") || lower.contains("unity") || lower.contains("unreal")
            val isRetro = lower.contains("retro") || lower.contains("xp") || lower.contains("98") || lower.contains("32-bit")
            val is16KbOrMali = hostProfile?.is16KbPageKernel == true ||
                hostProfile?.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.MALI_IMMORTALIS_VK11 ||
                hostProfile?.gpuTier == UniversalCompatibilityMatrix.HostGpuTier.POWERVR_OR_SOFTWARE

            val dxWrapper = when {
                lower.contains("wined3d") || lower.contains("opengl") -> WineDxWrapperOption.WINED3D_OPENGL
                lower.contains("vkd3d") || lower.contains("dx12") -> WineDxWrapperOption.VKD3D_PROTON
                lower.contains("dxvk") -> WineDxWrapperOption.DXVK_GPLASYNC
                isGaming && !is16KbOrMali -> WineDxWrapperOption.DXVK_GPLASYNC
                else -> WineDxWrapperOption.WINED3D_OPENGL
            }
            val boxPreset = when {
                lower.contains("safe") || lower.contains("stable") || is16KbOrMali -> WinlatorBox64Preset.COMPATIBILITY
                isGaming -> WinlatorBox64Preset.PERFORMANCE
                else -> WinlatorBox64Preset.INTERMEDIATE
            }
            val protonRuntime = when {
                lower.contains("arm64ec") || lower.contains("fex") -> BionicWineRuntimeOption.PROTON_11_ARM64EC
                lower.contains("proton 11") || lower.contains("proton11") -> BionicWineRuntimeOption.PROTON_11_X64
                lower.contains("proton 10") || lower.contains("proton10") || lower.contains("proton") ->
                    BionicWineRuntimeOption.PROTON_9_0
                else -> BionicWineRuntimeOption.VANILLA_WINE
            }
            val title = when {
                lower.contains("steam") -> "Proton Steam Gaming Container"
                isGaming -> "Snappy Tuned Gaming Container (${dxWrapper.label})"
                isRetro -> "Snappy Classic 32-bit Retro Container"
                lower.contains("dev") || lower.contains("python") || lower.contains("java") -> "Snappy Developer Windows Container"
                lower.contains("proton") -> "Snappy ${protonRuntime.label} Container"
                else -> "Snappy Windows 10/11 Wine Container"
            }
            val entity = VirtualMachineEntity(
                name = title,
                osFamily = "Windows",
                engineType = "BOX64_FEX",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = requestedCores ?: 4,
                ramLimitMb = requestedRamMb ?: 2048,
                primaryImageUri = "wine://prefix",
                primaryImageName = "Windows C: Prefix",
                primaryImageFormat = "WINE_PREFIX",
                primaryImageSizeBytes = 0L,
                displayBackend = "X11",
                displayResolution = resolution,
                vgaCard = "none"
            )
            return NaturalSetupBlueprint(
                engineMode = EngineMode.WINE_CONTAINER,
                title = title,
                summary = "${protonRuntime.label} • ${dxWrapper.label} • Box64 ${boxPreset.label} • $resolution",
                vmEntity = entity,
                wineDxWrapper = dxWrapper,
                wineBox64Preset = boxPreset,
                preferredProtonRuntime = protonRuntime,
                resolution = resolution
            )
        }

        // Virtual Machine blueprint powered by UniversalCompatibilityMatrix guest OS matching
        val osHint = when {
            lower.contains("windows 11") || lower.contains("win11") -> "Windows 11"
            lower.contains("windows 10") || lower.contains("win10") -> "Windows 10"
            lower.contains("windows 7") || lower.contains("win7") -> "Windows 7"
            lower.contains("windows xp") || lower.contains("winxp") -> "Windows XP"
            lower.contains("windows 98") || lower.contains("windows 95") -> "Windows 98"
            lower.contains("ubuntu") -> "Ubuntu Linux"
            lower.contains("debian") -> "Debian Linux"
            lower.contains("alpine") -> "Alpine Linux"
            lower.contains("arch") -> "Arch Linux"
            lower.contains("freebsd") || lower.contains("bsd") -> "FreeBSD"
            lower.contains("dos") -> "FreeDOS"
            lower.contains("linux") -> "Ubuntu Linux"
            else -> "Windows 10"
        }
        val arch = when {
            lower.contains("arm64") || lower.contains("aarch64") -> QemuCommandBuilder.ARCH_AARCH64
            osHint.contains("98") || osHint.contains("XP") || osHint.contains("DOS") -> QemuCommandBuilder.ARCH_I386
            else -> QemuCommandBuilder.ARCH_X86_64
        }
        val guestProfile = UniversalCompatibilityMatrix.matchQemuGuestProfile(osHint, hostRamMb, hostCpuCores)
        val ramMb = requestedRamMb ?: guestProfile.recommendedRamMb
        val cores = requestedCores ?: guestProfile.recommendedCores
        val title = "Snappy $osHint VM ($arch)"
        val bootloader = if (guestProfile.recommendedBootloader.contains("UEFI", ignoreCase = true)) {
            "UEFI_EDK2"
        } else {
            "SEABIOS_LEGACY"
        }
        val storageBus = when (guestProfile.recommendedDiskBus.lowercase(Locale.ROOT)) {
            "virtio" -> "virtio-blk"
            "sata" -> "ahci"
            else -> guestProfile.recommendedDiskBus
        }
        val nic = when (guestProfile.recommendedNic.lowercase(Locale.ROOT)) {
            "virtio-net" -> "virtio-net-pci"
            else -> guestProfile.recommendedNic
        }
        val entity = VirtualMachineEntity(
            name = title,
            osFamily = if (osHint.contains("Windows", ignoreCase = true)) "Windows" else if (osHint.contains("BSD")) "Other" else "Linux",
            engineType = "QEMU",
            architecture = arch,
            cpuCores = cores,
            ramLimitMb = ramMb,
            primaryImageUri = "",
            primaryImageName = "Unattached (Attach ISO or QCOW2)",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L,
            vgaCard = guestProfile.recommendedVga,
            bootloaderMode = bootloader,
            tpm2Enabled = guestProfile.needsTpm2,
            nicModel = nic,
            storageController = storageBus,
            displayBackend = QemuCommandBuilder.DISPLAY_VNC,
            displayResolution = resolution,
            useUnixSocketVnc = true
        )
        return NaturalSetupBlueprint(
            engineMode = EngineMode.QEMU_VM,
            title = title,
            summary = "${guestProfile.osFamilyLabel} • ${ramMb}MB RAM • $cores vCPU • VGA: ${guestProfile.recommendedVga} • $bootloader",
            vmEntity = entity,
            resolution = resolution
        )
    }

    /**
     * Captures a live Compose ImageBitmap framebuffer (VNC or [SNAPVM-X11]) into a compact JPEG
     * for real Gemini Vision diagnosis plus deterministic offline screen heuristics.
     */
    fun captureFramebufferForVision(imageBitmap: ImageBitmap?): FramebufferVisionCapture? {
        if (imageBitmap == null) return null
        return runCatching {
            val src = imageBitmap.asAndroidBitmap()
            val maxDim = 960
            val scale = if (src.width > maxDim || src.height > maxDim) {
                minOf(maxDim.toFloat() / src.width, maxDim.toFloat() / src.height)
            } else 1f
            val targetW = (src.width * scale).toInt().coerceAtLeast(64)
            val targetH = (src.height * scale).toInt().coerceAtLeast(64)
            val scaled = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(src, targetW, targetH, true)
            } else {
                src
            }
            val hint = analyzeBitmapOfflineHeuristic(scaled)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            if (scaled !== src) scaled.recycle()
            FramebufferVisionCapture(
                jpegBytes = baos.toByteArray(),
                width = targetW,
                height = targetH,
                offlineVisualHint = hint
            )
        }.getOrNull()
    }

    private fun analyzeBitmapOfflineHeuristic(bitmap: Bitmap): String {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return "Empty framebuffer"
        var darkPixels = 0
        var bluePixels = 0
        var brightPixels = 0
        var total = 0
        val stepX = (w / 24).coerceAtLeast(1)
        val stepY = (h / 18).coerceAtLeast(1)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                if (r < 18 && g < 18 && b < 18) darkPixels++
                if (b > 130 && b > r + 50 && b > g + 25) bluePixels++
                if (r > 210 && g > 210 && b > 210) brightPixels++
                total++
                x += stepX
            }
            y += stepY
        }
        if (total == 0) return "No pixel data sampled"
        val darkRatio = darkPixels.toFloat() / total
        val blueRatio = bluePixels.toFloat() / total
        val brightRatio = brightPixels.toFloat() / total
        return when {
            darkRatio > 0.94f -> "Mostly black screen (${(darkRatio * 100).toInt()}% dark) — check GPU/VGA renderer or bootloader."
            blueRatio > 0.55f -> "Dominant blue screen detected (${(blueRatio * 100).toInt()}% blue) — possible Windows BSOD or setup prompt."
            brightRatio > 0.85f -> "Mostly white/blank window (${(brightRatio * 100).toInt()}% bright) — app may still be initializing."
            else -> "Active graphical desktop/UI detected (${w}x${h})."
        }
    }
}
