package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.VulkanLoaderType
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class RegressionContractTest {

    private fun resolveRepoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (File(dir, "app/build.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    @Test
    fun `build gradle preserves targetSdk 28 and snapvm-dev keystore reference`() {
        val repoRoot = resolveRepoRoot()
        val gradleFile = File(repoRoot, "app/build.gradle.kts")
        assertTrue("app/build.gradle.kts must exist", gradleFile.isFile)
        val content = gradleFile.readText(Charsets.UTF_8)
        assertTrue("targetSdk = 28 must remain pinned", content.contains("targetSdk = 28"))
        assertTrue("snapvm-dev.jks must remain referenced in app/build.gradle.kts", content.contains("snapvm-dev.jks"))
    }

    @Test
    fun `app src main contains zero winetricks and zero WINLATOR-X11 references`() {
        val repoRoot = resolveRepoRoot()
        val mainDir = File(repoRoot, "app/src/main")
        assertTrue("app/src/main must exist", mainDir.isDirectory)

        val winetricksHits = mutableListOf<String>()
        val winlatorX11Hits = mutableListOf<String>()

        mainDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "xml") }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                if (text.contains("winetricks", ignoreCase = true)) {
                    winetricksHits.add(file.relativeTo(repoRoot).path)
                }
                if (text.contains("[WINLATOR-X11]", ignoreCase = false)) {
                    winlatorX11Hits.add(file.relativeTo(repoRoot).path)
                }
            }

        assertTrue("Zero winetricks references allowed in app/src/main/, found: $winetricksHits", winetricksHits.isEmpty())
        assertTrue("Zero [WINLATOR-X11] references allowed in app/src/main/, found: $winlatorX11Hits", winlatorX11Hits.isEmpty())
    }

    @Test
    fun `app src main contains zero hardcoded wineserver elf outside WineEngineFutureGuard`() {
        val repoRoot = resolveRepoRoot()
        val mainDir = File(repoRoot, "app/src/main")
        val hits = mutableListOf<String>()

        mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "WineEngineFutureGuard.kt" }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                if (text.contains("wineserver.elf")) {
                    hits.add(file.relativeTo(repoRoot).path)
                }
            }

        assertTrue(
            "Zero hardcoded wineserver.elf references allowed outside WineEngineFutureGuard.kt, found: $hits",
            hits.isEmpty()
        )
    }

    @Test
    fun `ARCHITECTURE_RULES md exists and is non-empty in repo root`() {
        val repoRoot = resolveRepoRoot()
        val rulesFile = File(repoRoot, "ARCHITECTURE_RULES.md")
        assertTrue("ARCHITECTURE_RULES.md must exist in repo root", rulesFile.isFile)
        assertTrue("ARCHITECTURE_RULES.md must be non-empty", rulesFile.length() > 200L)
    }

    @Test
    fun `WineEngineFutureGuard discovers valid ELF binaries and rejects non-ELF scripts`() {
        val tempRoot = Files.createTempDirectory("snapvm_elf_test").toFile()
        try {
            val binDir = File(tempRoot, "bin").apply { mkdirs() }
            val elfBytes = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
            // Script stub in bin/wine should be skipped in favor of real ELF in bin/wine64
            File(binDir, "wine").writeText("#!/bin/sh\necho stub\n")
            File(binDir, "wine64").writeBytes(elfBytes)
            File(binDir, "wineserver").writeBytes(elfBytes)

            val resolvedWine = WineEngineFutureGuard.resolveWineBinary(tempRoot)
            val resolvedServer = WineEngineFutureGuard.resolveWineserverBinary(tempRoot)
            assertEquals("wine64", resolvedWine?.name)
            assertEquals("wineserver", resolvedServer?.name)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard detects ARM64 Windows PE 0xAA64 and allows AMD64 0x8664`() {
        val tempRoot = Files.createTempDirectory("snapvm_pe_test").toFile()
        try {
            fun writeSyntheticPe(file: File, machine: Int) {
                val buf = ByteBuffer.allocate(0x100).order(ByteOrder.LITTLE_ENDIAN)
                buf.put(0, 'M'.code.toByte())
                buf.put(1, 'Z'.code.toByte())
                buf.putInt(0x3C, 0x80)
                buf.put(0x80, 'P'.code.toByte())
                buf.put(0x81, 'E'.code.toByte())
                buf.put(0x82, 0)
                buf.put(0x83, 0)
                buf.putShort(0x84, machine.toShort())
                file.writeBytes(buf.array())
            }

            val arm64Exe = File(tempRoot, "app_arm64.exe").also { writeSyntheticPe(it, WineEngineFutureGuard.PE_MACHINE_ARM64) }
            val x64Exe = File(tempRoot, "app_x64.exe").also { writeSyntheticPe(it, WineEngineFutureGuard.PE_MACHINE_AMD64) }

            assertTrue(WineEngineFutureGuard.isArm64WindowsPe(arm64Exe))
            assertFalse(WineEngineFutureGuard.isArm64WindowsPe(x64Exe))

            val diag = WineEngineFutureGuard.diagnoseAppExit("app_arm64.exe", -1, peMachine = WineEngineFutureGuard.PE_MACHINE_ARM64)
            assertEquals(WineEngineFutureGuard.CrashDiagnosisCategory.ARM64_PE, diag.category)
            assertTrue(diag.message.contains("x64 or x86"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard never pairs loader khronos with icd none`() {
        val tempRoot = Files.createTempDirectory("snapvm_vk_test").toFile()
        try {
            val env = linkedMapOf<String, String>()
            val logs = mutableListOf<String>()
            val cfg = WineContainerConfig(
                containerId = 1,
                gpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX
            )
            val res = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = tempRoot,
                nativeLibraryDir = "",
                config = cfg,
                env = env,
                systemVulkanPath = File(tempRoot, "nonexistent_vulkan.so").absolutePath,
                onLog = { _, line -> logs.add(line) }
            )
            assertFalse(
                "Must never pair loader=khronos with icd=none",
                logs.any { it.contains("loader=khronos") && it.contains("icd=none") }
            )
            assertEquals(WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL, res.tier)
            assertEquals(VulkanLoaderType.MISSING, res.loaderType)
            assertNull(env["VK_ICD_FILENAMES"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("d3d11=b"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard snapshots and restores healthy win64 system reg backups`() {
        val prefixDir = Files.createTempDirectory("snapvm_prefix_test").toFile()
        try {
            val sysReg = File(prefixDir, "system.reg")
            val body = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine("#arch=win64")
                repeat(1500) { appendLine("\"Key$it\"=\"Value$it-PaddingDataForHealthySize\"") }
            }
            sysReg.writeText(body)
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))

            val ckpt = WineEngineFutureGuard.snapshotRegBackup(prefixDir)
            assertNotNull(ckpt)

            // Corrupt system.reg to 0 bytes
            sysReg.writeText("")
            assertFalse(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))

            assertTrue(WineEngineFutureGuard.restoreLatestHealthyRegBackup(prefixDir))
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `WineFileExtensionRegistry parses quoted paths and routes shell commands via cmd`() {
        val quoted = WineFileExtensionRegistry.buildLaunchTokensForTarget("\"C:\\Program Files\\Mozilla Firefox\\firefox.exe\" https://example.com")
        assertEquals(listOf("C:\\Program Files\\Mozilla Firefox\\firefox.exe", "https://example.com"), quoted)

        val multi = WineFileExtensionRegistry.buildLaunchTokensForTarget("cd C:\\Apps\nset FOO=1\napp.exe")
        assertEquals("cmd.exe", multi.firstOrNull())
        assertEquals("/c", multi.getOrNull(1))
    }
}
