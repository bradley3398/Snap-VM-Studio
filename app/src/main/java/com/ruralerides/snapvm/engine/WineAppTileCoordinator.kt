package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.File

data class WineAppTileModel(
    val app: InstalledWineApp,
    val profile: WineAppProfileOverride?,
    val peArchLabel: String,
    val badgeSummary: String,
    val hasSafeMode: Boolean
)

/**
 * Coordinates direct Wine App Tiles, automated PE/IAT per-exe profile synthesis,
 * and Android Home Screen shortcut pinning that launches directly into a target Windows executable.
 */
object WineAppTileCoordinator {

    fun loadAppTiles(
        filesDir: File,
        containerId: Int,
        prefixDir: File
    ): List<WineAppTileModel> {
        val apps = WineInstalledAppsScanner.discoverInstalledApps(prefixDir)
        val profiles = WineAppProfileStore.loadProfiles(filesDir, containerId)
        return apps.map { app ->
            val profile = WineAppProfileStore.findOverrideForCommand(profiles, app.guestCommand)
            val resolvedExe = resolveGuestExeFile(prefixDir, app.guestCommand)
            val peArch = if (resolvedExe != null && resolvedExe.isFile) {
                when (WineEngineFutureGuard.inspectPeMachine(resolvedExe)) {
                    WineEngineFutureGuard.PE_MACHINE_AMD64 -> "x64"
                    WineEngineFutureGuard.PE_MACHINE_I386 -> "x86"
                    WineEngineFutureGuard.PE_MACHINE_ARM64 -> "ARM64"
                    else -> "Win32"
                }
            } else {
                "Win32"
            }
            val badgeParts = mutableListOf<String>()
            if (profile?.box64Preset != null) badgeParts += profile.box64Preset.id
            if (profile?.dxWrapper != null) badgeParts += profile.dxWrapper.id
            if (profile?.fpsLimit != null && profile.fpsLimit > 0) badgeParts += "${profile.fpsLimit}fps"
            if (profile?.safeModeSaved == true) badgeParts += "SAFE"
            val summary = if (badgeParts.isEmpty()) "Auto Profile" else badgeParts.joinToString(" • ")

            WineAppTileModel(
                app = app,
                profile = profile,
                peArchLabel = peArch,
                badgeSummary = summary,
                hasSafeMode = profile?.safeModeSaved == true
            )
        }
    }

    fun synthesizeAndSaveProfileForApp(
        filesDir: File,
        prefixDir: File,
        containerId: Int,
        app: InstalledWineApp,
        gpuCaps: VulkanCapabilityProber.VulkanCapabilities = VulkanCapabilityProber.probeHostCapabilities()
    ): Pair<WineAppProfileOverride, AutoRecipeSynthesizer.SynthesizedRecipe?> {
        val exeFile = resolveGuestExeFile(prefixDir, app.guestCommand)
        val exeKey = WineAppProfileOverride.normalizeExecutableKey(app.guestCommand)

        val profile: WineAppProfileOverride
        val recipe: AutoRecipeSynthesizer.SynthesizedRecipe?

        if (exeFile != null && exeFile.isFile) {
            recipe = AutoRecipeSynthesizer.synthesizeForExecutable(exeFile, prefixDir, gpuCaps)
            val box64Preset = when {
                recipe.box64Rc.strongMem >= 2 -> WinlatorBox64Preset.STABILITY
                recipe.box64Rc.bigBlock >= 2 -> WinlatorBox64Preset.PERFORMANCE
                else -> WinlatorBox64Preset.COMPATIBILITY
            }
            val dxWrapper = when (recipe.recommendedD3dRoute) {
                "wined3d_opengl" -> WineDxWrapperOption.WINED3D_OPENGL
                "dxvk_sarek" -> WineDxWrapperOption.DXVK_SAREK
                "vkd3d_proton" -> WineDxWrapperOption.VKD3D_PROTON
                "d7vk", "cnc_ddraw" -> WineDxWrapperOption.CNC_DDRAW
                else -> WineDxWrapperOption.DXVK_GPLASYNC
            }
            val graphicsOverride = when (recipe.recommendedD3dRoute) {
                "wined3d_opengl" -> WineAppProfileOverride.GRAPHICS_WINED3D_OPENGL
                else -> WineAppProfileOverride.GRAPHICS_DXVK_VULKAN
            }
            profile = WineAppProfileOverride(
                executableKey = exeKey,
                displayName = app.title,
                dpiScale = if (recipe.peArch == "x86") 96 else 120,
                box64Preset = box64Preset,
                dxWrapper = dxWrapper,
                fpsLimit = 60,
                extraEnvVars = recipe.envVars,
                graphicsOverride = graphicsOverride,
                customArgs = recipe.extraArgs.joinToString(" ")
            )
        } else {
            recipe = null
            profile = WineAppProfileOverride(
                executableKey = exeKey,
                displayName = app.title,
                box64Preset = WinlatorBox64Preset.COMPATIBILITY,
                dxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
                fpsLimit = 60,
                graphicsOverride = WineAppProfileOverride.GRAPHICS_WINED3D_OPENGL
            )
        }

        WineAppProfileStore.upsertProfile(filesDir, containerId, profile)
        return profile to recipe
    }

    fun buildPinnedWineAppIntent(
        context: Context,
        vmId: Int,
        guestCommand: String
    ): Intent = Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_LAUNCH_PINNED_VM
        putExtra(MainActivity.EXTRA_LAUNCH_VM_ID, vmId)
        putExtra(MainActivity.EXTRA_LAUNCH_GUEST_CMD, guestCommand.trim())
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    fun requestPinWineAppShortcut(
        context: Context,
        vm: VirtualMachineEntity,
        app: InstalledWineApp
    ): Result<String> {
        return try {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
                return Result.failure(IllegalStateException("Home launcher does not support pinning shortcuts"))
            }
            val launchIntent = buildPinnedWineAppIntent(context, vm.id, app.guestCommand)
            val safeId = "snapvm_app_${vm.id}_${app.title.hashCode().toUInt().toString(16)}"
            val shortcut = ShortcutInfoCompat.Builder(context, safeId)
                .setShortLabel(app.title.take(18).ifBlank { "Wine App" })
                .setLongLabel("${app.title} (${vm.name})")
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(launchIntent)
                .build()
            val requested = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
            if (requested) {
                Result.success("Pin shortcut requested for '${app.title}'")
            } else {
                Result.failure(IllegalStateException("Launcher declined shortcut request"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun resolveGuestExeFile(prefixDir: File, guestCommand: String): File? {
        val tokens = WineFileExtensionRegistry.buildLaunchTokensForTarget(guestCommand)
        val rawFirst = tokens.firstOrNull { tok ->
            tok.contains(":\\") || tok.contains(":/") || tok.startsWith("/") || tok.endsWith(".exe", ignoreCase = true)
        } ?: guestCommand.trim()
        val cleaned = rawFirst.trim('"', '\'').replace('\\', '/')
        val relative = when {
            cleaned.startsWith("C:/", ignoreCase = true) -> "drive_c/${cleaned.substring(3)}"
            cleaned.startsWith("E:/", ignoreCase = true) -> "drive_c/SnapVM_Apps/${cleaned.substring(3)}"
            cleaned.startsWith("/") -> return File(cleaned).takeIf { it.exists() }
            else -> return null
        }
        return File(prefixDir, relative).takeIf { it.exists() }
    }
}
