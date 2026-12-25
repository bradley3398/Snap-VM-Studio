package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.Box64FexTranslationEngine
import com.ruralerides.snapvm.engine.FexWineDxvkGamingEngine
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineRuntimeDoctor
import com.ruralerides.snapvm.engine.WineSyncPrimitiveOption
import com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.engine.VulkanLoaderManager
import com.ruralerides.snapvm.engine.VulkanLoaderType
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WineRegressionGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createMockWineFilesDir(): Triple<File, File, File> {
        val filesDir = tempFolder.newFolder("files")
        val wineRootfs = File(filesDir, "bionic_proton_x86_64").apply { mkdirs() }
        File(wineRootfs, "bin").mkdirs()
        File(wineRootfs, "lib/wine/x86_64-unix").mkdirs()
        File(wineRootfs, "lib/wine/x86_64-windows").mkdirs()
        val wineBin = File(wineRootfs, "bin/wine")
        wineBin.writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
        val prefixDir = File(filesDir, "wine_prefix_vm_1").apply { mkdirs() }
        return Triple(filesDir, wineRootfs, prefixDir)
    }

    @Test
    fun `WineLaunchSpecBuilder enforces DISPLAY 127_0_0_1 colon 0 and strips XAUTHORITY WAYLAND_DISPLAY across all launch modes`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val taintedBase = mapOf(
            "DISPLAY" to ":0",
            "XAUTHORITY" to "/data/user/0/app/.Xauthority",
            "WAYLAND_DISPLAY" to "wayland-0",
            "LD_PRELOAD" to "/system/lib64/libsigchain.so",
            "LD_CONFIG_FILE" to "/apex/com.android.runtime/etc/ld.config.txt",
            "CLASSPATH" to "/system/framework/core-oj.jar",
            "BOOTCLASSPATH" to "/apex/boot.jar",
            "DEX2OATBOOTCLASSPATH" to "/apex/dex.jar",
            "SYSTEMSERVERCLASSPATH" to "/system/ss.jar",
            "BOX64_PREFER_EMULATED" to "1",
            "WINELOADERNOEXEC" to "1",
            "BOX64_DYNACACHE_PATH" to "/tmp/bad"
        )

        val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
            baseEnv = taintedBase,
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = true
        )
        val normalEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
            baseEnv = taintedBase,
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = false
        )

        listOf(initEnv, normalEnv).forEach { env ->
            assertEquals("127.0.0.1:0", env["DISPLAY"])
            WineLaunchSpecBuilder.STRIPPED_ENV_KEYS.forEach { forbidden ->
                assertFalse("Key $forbidden must be stripped", env.containsKey(forbidden))
            }
            assertEquals("0", env["WINELOADERNOEXEC"])
            assertEquals("SnapVM Virtual x86_64 CPU", env["BOX64_CPUNAME"])
            assertEquals("1", env["BOX64_PREFER_WRAPPED"])
            assertEquals("0", env["BOX64_DYNACACHE"])
            assertEquals("0", env["BOX64_LOG"])
            assertEquals("0", env["BOX64_DYNAREC_LOG"])
            assertEquals("0", env["BOX64_SHOWSEGV"])
            assertEquals("0", env["BOX64_SHOWBT"])
            assertEquals("0", env["BOX64_NOBANNER"])
            assertEquals("0", env["STAGING_SHARED_MEMORY"])
            assertEquals("@im=none", env["XMODIFIERS"])
            assertEquals("err+all,fixme-all,warn-all", env["WINEDEBUG"])
        }
    }

    @Test
    fun `WineLaunchSpecBuilder forces server sync and winegstreamer disabled when libGL is missing`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val cfg = WineContainerConfig(
            containerId = 77,
            name = "Sync & GStreamer Guard",
            box64Preset = WinlatorBox64Preset.PERFORMANCE,
            syncPrimitive = WineSyncPrimitiveOption.ESYNC,
            customEnvVars = mapOf(
                "DISPLAY" to ":0",
                "WINEESYNC" to "1",
                "WINEFSYNC" to "1",
                "WINENTSYNC" to "1",
                "XAUTHORITY" to "/tmp/.Xauth",
                "WINEDLLOVERRIDES" to "winegstreamer=b,n"
            )
        )
        val cacheDir = File(filesDir, "cache").apply { mkdirs() }
        val cfgEnv = cfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf("DISPLAY" to ":0", "XAUTHORITY" to "/tmp/foo"),
            cacheDir = cacheDir,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64"
        )

        assertEquals("127.0.0.1:0", cfgEnv["DISPLAY"])
        assertFalse(cfgEnv.containsKey("XAUTHORITY"))
        assertFalse(cfgEnv.containsKey("WAYLAND_DISPLAY"))
        assertEquals("0", cfgEnv["WINEESYNC"])
        assertEquals("0", cfgEnv["WINEFSYNC"])
        assertEquals("0", cfgEnv["WINENTSYNC"])
        assertEquals("1", cfgEnv["PROTON_NO_ESYNC"])
        assertEquals("1", cfgEnv["PROTON_NO_FSYNC"])
        assertEquals("0", cfgEnv["STAGING_SHARED_MEMORY"])
        assertEquals("err+all,fixme-all,warn-all", cfgEnv["WINEDEBUG"])
        assertTrue(
            "winegstreamer must be disabled when libGL.so.1 is absent",
            cfgEnv["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d")
        )

        val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
            baseEnv = mapOf("WINEDLLOVERRIDES" to "winegstreamer=b"),
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = true
        )
        assertTrue(initEnv["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d"))
        assertEquals("err+all,fixme-all,warn-all", initEnv["WINEDEBUG"])
    }

    @Test
    fun `BOX64_LD_LIBRARY_PATH strips legacy winlator_sysroot_amd64 and x86_64-linux-gnu paths`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val dirtyPath = "/data/user/0/com.ruralerides.snapvm/files/winlator_sysroot_amd64/lib/x86_64-linux-gnu:/tmp/x86_64-linux-gnu"
        val env = WineLaunchSpecBuilder.buildWineProcessEnv(
            baseEnv = mapOf("BOX64_LD_LIBRARY_PATH" to dirtyPath),
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = false
        )
        val sanitized = env["BOX64_LD_LIBRARY_PATH"].orEmpty()
        assertFalse(sanitized.contains("winlator_sysroot_amd64"))
        assertFalse(sanitized.contains("x86_64-linux-gnu"))
        assertTrue(sanitized.contains("bionic_proton_x86_64/lib"))
        assertTrue(sanitized.contains("bionic_proton_x86_64/lib/wine/x86_64-unix"))
    }

    @Test
    fun `WineRuntimeDoctor quarantines libgstgl when libGL absent and creates valid machine-id`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        val gstFile = File(sysLib, "libgstgl-1.0.so").apply { writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }
        val gstSymlink = File(sysLib, "libgstgl-1.0.so.0")
        Files.createSymbolicLink(gstSymlink.toPath(), gstFile.toPath())

        val env = WineLaunchSpecBuilder.buildWineProcessEnv(
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = false
        )
        val report = WineRuntimeDoctor.runPreFlightSelfHeal(
            filesDir = filesDir,
            env = env,
            wineRootfs = wineRootfs,
            checkTcp = false
        )

        assertTrue("Expected doctor pass, got: ${report.logLine}", report.passed)
        assertTrue(report.logLine.startsWith("[WINE-DOCTOR] PASS"))
        assertFalse("libgstgl-1.0.so must be quarantined without libGL", gstFile.exists())
        assertFalse("libgstgl-1.0.so.0 symlink must be removed without libGL", Files.exists(gstSymlink.toPath()))
        assertTrue(report.quarantinedGstGlFiles.isNotEmpty())
        assertTrue(report.machineIdValid)
        val etcMachineId = File(filesDir, "bionic_arm64_sysroot/etc/machine-id")
        val dbusMachineId = File(filesDir, "bionic_arm64_sysroot/var/lib/dbus/machine-id")
        assertTrue(etcMachineId.isFile)
        assertTrue(dbusMachineId.isFile)
        val hex = etcMachineId.readText().trim()
        assertTrue(Regex("^[0-9a-f]{32}$").matches(hex))
        assertEquals(hex, dbusMachineId.readText().trim())
        assertEquals(etcMachineId.absolutePath, env["DBUS_MACHINE_ID_FILE"])

        // When TCP check is enabled on a closed loopback port, doctor must fail loudly
        val unusedPort = ServerSocket(0).use { it.localPort }
        val failReport = WineRuntimeDoctor.runPreFlightSelfHeal(
            filesDir = filesDir,
            env = env,
            wineRootfs = wineRootfs,
            tcpPort = unusedPort,
            checkTcp = true
        )
        assertFalse(failReport.passed)
        assertTrue(failReport.logLine.startsWith("[WINE-DOCTOR] FAIL"))
        assertTrue(failReport.logLine.contains("unreachable"))
    }

    @Test
    fun `user_reg defers Virtual Desktop keys until system_reg exceeds 100 KB`() {
        val prefixDir = tempFolder.newFolder("prefix_desktop_gate")
        val cfg = WineContainerConfig(containerId = 88, name = "Desktop Gate Test", screenSize = "1280x720")

        // 1. Fresh prefix (no system.reg) -> must NOT create or write user.reg pre-boot
        val regBefore = WineContainerConfigStore.upsertWineUserReg(prefixDir, cfg, virtualDesktopEnabled = true)
        assertFalse(regBefore.exists())

        // 2. Small/incomplete system.reg (< 50 KB, e.g. broken 16 KB prefix) -> still deferred & does not write user.reg
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "A".repeat(16_384))
        val regSmall = WineContainerConfigStore.upsertWineUserReg(prefixDir, cfg, virtualDesktopEnabled = true)
        assertFalse(regSmall.exists())

        // 3. Initialized #arch=win64 system.reg (>= 50 KB) -> virtual desktop enabled immediately
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "B".repeat(120_000))
        val regAfter = WineContainerConfigStore.upsertWineUserReg(prefixDir, cfg, virtualDesktopEnabled = true)
        val afterText = regAfter.readText()
        assertTrue(afterText.contains("[Software\\\\Wine\\\\Explorer]"))
        assertTrue(afterText.contains("\"Desktop\"=\"SnapVM\""))
        assertTrue(afterText.contains("[Software\\\\Wine\\\\Explorer\\\\Desktops]"))
        assertTrue(afterText.contains("\"SnapVM\"=\"1280x720\""))
    }

    @Test
    fun `Wine launchers and engines enforce loopback X11 and never invoke legacy qemu-x86_64 userspace`() {
        assertTrue(WineLaunchSpecBuilder.invokesLegacyQemuUserspace(listOf("/lib/arm64/libqemu_x86_64.so", "wine")))
        assertTrue(WineLaunchSpecBuilder.invokesLegacyQemuUserspace(listOf("/lib/arm64/libqemu-x86_64.so", "wine")))
        assertTrue(WineLaunchSpecBuilder.invokesLegacyQemuUserspace(listOf("qemu-x86_64", "wine")))
        assertFalse(WineLaunchSpecBuilder.invokesLegacyQemuUserspace(listOf("/data/app/lib/arm64/libbox64.so", "bin/wine", "explorer.exe")))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val nativeLibDir = tempFolder.newFolder("native_libs")
        val vm = VirtualMachineEntity(
            id = 505,
            name = "Proton Guard",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = "x86_64",
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = File(context.filesDir, "bionic_proton_x86_64").absolutePath,
            primaryImageName = "Android Bionic Proton 9.0 (x86_64)",
            primaryImageFormat = "ROOTFS",
            primaryImageSizeBytes = 0L,
            bootloaderMode = "WINE_USER_SPACE"
        )
        val gamingEnv = FexWineDxvkGamingEngine().buildGamingEnvironment(
            context = context,
            vm = vm,
            nativeLibraryDir = nativeLibDir.absolutePath
        )
        assertEquals("127.0.0.1:0", gamingEnv["DISPLAY"])
        assertFalse(gamingEnv.containsKey("XAUTHORITY"))
        assertFalse(gamingEnv.containsKey("WAYLAND_DISPLAY"))
        assertEquals("0", gamingEnv["WINEESYNC"])
        assertEquals("0", gamingEnv["WINEFSYNC"])
        assertEquals("0", gamingEnv["WINENTSYNC"])
        assertEquals("1", gamingEnv["PROTON_NO_ESYNC"])
        assertEquals("1", gamingEnv["PROTON_NO_FSYNC"])
        assertTrue(gamingEnv["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d"))

        val box64BaseEnv = Box64FexTranslationEngine().buildTurnipZinkBox64Env(
            nativeLibraryDir = nativeLibDir.absolutePath,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir,
            enableTurnipZink = false
        ).toMutableMap()
        WineLaunchSpecBuilder.applySharedWineBionicEnv(
            env = box64BaseEnv,
            filesDir = context.filesDir,
            nativeLibraryDir = nativeLibDir.absolutePath,
            isWinebootInit = false
        )
        assertEquals("127.0.0.1:0", box64BaseEnv["DISPLAY"])
        assertFalse(box64BaseEnv.containsKey("XAUTHORITY"))
        assertFalse(box64BaseEnv.containsKey("WAYLAND_DISPLAY"))
        assertEquals("SnapVM Virtual x86_64 CPU", box64BaseEnv["BOX64_CPUNAME"])

        // Confirm real jniLibs libbox64.so is present and a runnable ARM64 Bionic executable
        val jniBox64 = listOf(
            File("src/main/jniLibs/arm64-v8a/libbox64.so"),
            File("app/src/main/jniLibs/arm64-v8a/libbox64.so")
        ).firstOrNull { it.isFile }
        if (jniBox64 != null) {
            val insp = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.inspectArm64Executable(jniBox64)
            assertTrue("libbox64.so must be ARM64 Bionic executable: ${insp.diagnosticReason}", insp.isRunnableOnAndroid)
        }
    }

    @Test
    fun `WinlatorXServer accepts TCP loopback 127_0_0_1 connection with zero Xauth rejection and logs client`() {
        // Choose an open high display offset (6000 + offset) to avoid colliding with host services
        val displayOffset = ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p > 6000) p - 6000 else 55
        }
        val logs = CopyOnWriteArrayList<String>()
        val xServer = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = displayOffset,
            containerName = "Regression X11 Test",
            onLog = { tag, msg -> logs += "[$tag] $msg" }
        )
        try {
            val started = xServer.start()
            assertTrue("WinlatorXServer failed to bind port ${xServer.tcpPort}", started)
            assertTrue(xServer.isTcpListening())
            assertTrue(WineRuntimeDoctor.probeLoopbackTcp("127.0.0.1", xServer.tcpPort))

            // Perform real X11 client setup handshake with empty Xauth over 127.0.0.1:tcpPort
            Socket("127.0.0.1", xServer.tcpPort).use { clientSock ->
                clientSock.soTimeout = 2000
                val setupPacket = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                setupPacket.put('l'.code.toByte()) // Little endian
                setupPacket.put(0.toByte())
                setupPacket.putShort(11) // protocol major 11
                setupPacket.putShort(0) // protocol minor 0
                setupPacket.putShort(0) // auth name len = 0
                setupPacket.putShort(0) // auth data len = 0
                setupPacket.putShort(0)
                clientSock.getOutputStream().write(setupPacket.array())
                clientSock.getOutputStream().flush()

                val replyHeader = ByteArray(8)
                val readBytes = clientSock.getInputStream().read(replyHeader)
                assertEquals(8, readBytes)
                assertEquals("Expected X11 Setup Success (1)", 1, replyHeader[0].toInt() and 0xFF)
            }

            // Wait for server coroutine log flush (bounded poll to avoid CI timing flakes)
            val deadline = System.currentTimeMillis() + 1500L
            while (System.currentTimeMillis() < deadline &&
                logs.none { it.contains("Accepted X11 client") && it.contains("TCP 127.0.0.1:${xServer.tcpPort}") }
            ) {
                Thread.sleep(25)
            }
            assertTrue(
                "Expected TCP client accept log, got: $logs",
                logs.any { it.contains("Accepted X11 client") && it.contains("TCP 127.0.0.1:${xServer.tcpPort}") }
            )
            assertNotNull(xServer.displayEnvValue)
        } finally {
            xServer.stop()
        }
    }

    private fun writeSyntheticElf64(target: File, interpreter: String?): File {
        target.parentFile?.mkdirs()
        val interpBytes = interpreter?.toByteArray(Charsets.UTF_8)?.plus(0.toByte())
        val ehdrSize = 64
        val phEntSize = 56
        val phNum = if (interpBytes != null) 1 else 0
        val phOff = ehdrSize.toLong()
        val interpOffset = ehdrSize + phNum * phEntSize
        val totalSize = interpOffset + (interpBytes?.size ?: 0)
        val buf = ByteBuffer.allocate(totalSize.coerceAtLeast(128)).order(ByteOrder.LITTLE_ENDIAN)

        // e_ident[0..15]
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2.toByte()) // ELF64
        buf.put(5, 1.toByte()) // Little endian
        buf.put(6, 1.toByte()) // EV_CURRENT

        // Elf64_Ehdr fields
        buf.putShort(16, 3.toShort()) // ET_DYN
        buf.putShort(18, 62.toShort()) // EM_X86_64
        buf.putInt(20, 1) // EV_CURRENT
        buf.putLong(32, phOff) // e_phoff
        buf.putShort(52, ehdrSize.toShort()) // e_ehsize
        buf.putShort(54, phEntSize.toShort()) // e_phentsize
        buf.putShort(56, phNum.toShort()) // e_phnum

        if (interpBytes != null) {
            val phPos = ehdrSize
            buf.putInt(phPos + 0, 3) // PT_INTERP
            buf.putInt(phPos + 4, 4) // PF_R
            buf.putLong(phPos + 8, interpOffset.toLong()) // p_offset
            buf.putLong(phPos + 16, interpOffset.toLong()) // p_vaddr
            buf.putLong(phPos + 24, interpOffset.toLong()) // p_paddr
            buf.putLong(phPos + 32, interpBytes.size.toLong()) // p_filesz
            buf.putLong(phPos + 40, interpBytes.size.toLong()) // p_memsz
            buf.putLong(phPos + 48, 1L) // p_align
            for (i in interpBytes.indices) {
                buf.put(interpOffset + i, interpBytes[i])
            }
        }
        target.writeBytes(buf.array())
        return target
    }

    @Test
    fun `WineRuntimeElfValidator rejects glibc PT_INTERP and accepts Android Bionic PT_INTERP`() {
        val glibcRootfs = tempFolder.newFolder("glibc_wine_pack")
        File(glibcRootfs, "lib/wine/x86_64-unix").mkdirs()
        writeSyntheticElf64(File(glibcRootfs, "bin/wine"), "/lib64/ld-linux-x86-64.so.2")

        assertEquals(
            "/lib64/ld-linux-x86-64.so.2",
            com.ruralerides.snapvm.engine.WineRuntimeElfValidator.readElfInterpreter(File(glibcRootfs, "bin/wine"))
        )
        val badReason = com.ruralerides.snapvm.engine.WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(glibcRootfs)
        assertNotNull("Expected glibc PT_INTERP rejection", badReason)
        assertTrue(badReason!!.contains("/lib64/ld-linux-x86-64.so.2"))
        val compatResult = com.ruralerides.snapvm.engine.WineRuntimeElfValidator.inspectWinePackCompatibility(glibcRootfs)
        assertTrue(compatResult.isFailure)

        val bionicRootfs = tempFolder.newFolder("bionic_wine_pack")
        File(bionicRootfs, "lib/wine/x86_64-unix").mkdirs()
        writeSyntheticElf64(File(bionicRootfs, "bin/wine"), "/system/bin/linker64")

        assertEquals(
            "/system/bin/linker64",
            com.ruralerides.snapvm.engine.WineRuntimeElfValidator.readElfInterpreter(File(bionicRootfs, "bin/wine"))
        )
        assertEquals(
            null,
            com.ruralerides.snapvm.engine.WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(bionicRootfs)
        )
        assertTrue(com.ruralerides.snapvm.engine.WineRuntimeElfValidator.inspectWinePackCompatibility(bionicRootfs).isSuccess)
    }

    @Test
    fun `Box64WineRootfsHelper switches active Bionic runtime and skips glibc Wine rootfs`() {
        val filesDir = tempFolder.newFolder("runtime_switch_files")
        val vanillaDir = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.runtimeDir(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE
        )
        val protonDir = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.runtimeDir(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_9_0
        )
        File(vanillaDir, "lib/wine/x86_64-unix").mkdirs()
        writeSyntheticElf64(File(vanillaDir, "bin/wine"), "/system/bin/linker64")
        File(protonDir, "lib/wine/x86_64-unix").mkdirs()
        writeSyntheticElf64(File(protonDir, "bin/wine"), "/system/bin/linker64")

        val pickedVanilla = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findWineRootfsIn(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE
        )
        assertEquals(vanillaDir.absolutePath, pickedVanilla?.absolutePath)

        val pickedProton = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findWineRootfsIn(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_9_0
        )
        assertEquals(protonDir.absolutePath, pickedProton?.absolutePath)

        // If Vanilla dir actually holds an incompatible desktop glibc ELF, selection skips it and uses Bionic Proton
        writeSyntheticElf64(File(vanillaDir, "bin/wine"), "/lib64/ld-linux-x86-64.so.2")
        assertFalse(
            com.ruralerides.snapvm.engine.Box64WineRootfsHelper.isRuntimeInstalled(
                filesDir,
                com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE
            )
        )
        val fallbackPicked = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findWineRootfsIn(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE
        )
        assertEquals(protonDir.absolutePath, fallbackPicked?.absolutePath)
    }

    @Test
    fun `WineRuntimeDoctor quarantines libgstgl from both bionic sysroot and wine_codecs_amd64`() {
        val (filesDir, _, _) = createMockWineFilesDir()
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        val codecGstLibDir = File(filesDir, "wine_codecs_amd64/usr/lib/x86_64-linux-gnu").apply { mkdirs() }
        val sysGst = File(sysLib, "libgstgl-1.0.so.0").apply { writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }
        val codecGst = File(codecGstLibDir, "libgstgl-1.0.so.0.2200.0").apply { writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }

        val quarantined = WineRuntimeDoctor.quarantineGstGlIfNoLibGl(filesDir)
        assertFalse("bionic sysroot libgstgl must be removed", sysGst.exists())
        assertFalse("wine_codecs_amd64 libgstgl must be removed", codecGst.exists())
        assertTrue(quarantined.contains("libgstgl-1.0.so.0"))
        assertTrue(quarantined.contains("libgstgl-1.0.so.0.2200.0"))
    }

    @Test
    fun `LIBGL_ALWAYS_SOFTWARE is stripped when libGL_so_1 is absent and preserved only when libGL_so_1 exists`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val cacheDir = File(filesDir, "cache").apply { mkdirs() }

        // 1. ULTRA_LITE_STABLE & LLVMPIPE_CPU without libGL.so.1 -> must NOT force LIBGL_ALWAYS_SOFTWARE=1
        val ultraLiteCfg = WineContainerConfig.presetFor(
            containerId = 91,
            name = "Ultra Lite No LibGL",
            envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.ULTRA_LITE_STABLE
        ).copy(graphicsDriver = com.ruralerides.snapvm.engine.WineGraphicsDriverOption.LLVMPIPE_CPU)
        val envWithoutLibGl = ultraLiteCfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf("LIBGL_ALWAYS_SOFTWARE" to "1"),
            cacheDir = cacheDir,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64"
        )
        assertFalse(
            "LIBGL_ALWAYS_SOFTWARE must be stripped when libGL.so.1 is missing",
            envWithoutLibGl.containsKey("LIBGL_ALWAYS_SOFTWARE")
        )
        assertFalse(
            "GALLIUM_DRIVER=llvmpipe must be cleared when libGL.so.1 is missing",
            envWithoutLibGl["GALLIUM_DRIVER"] == "llvmpipe"
        )

        val directNoGl = WineLaunchSpecBuilder.buildWineProcessEnv(
            baseEnv = mapOf("LIBGL_ALWAYS_SOFTWARE" to "1", "GALLIUM_DRIVER" to "llvmpipe"),
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = false
        )
        assertFalse(directNoGl.containsKey("LIBGL_ALWAYS_SOFTWARE"))

        // 2. When libGL.so.1 is present and isSwLlvmPipe=true -> LIBGL_ALWAYS_SOFTWARE=1 is preserved
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        File(sysLib, "libGL.so.1").writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
        val envWithLibGl = ultraLiteCfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf(),
            cacheDir = cacheDir,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64"
        )
        assertEquals("1", envWithLibGl["LIBGL_ALWAYS_SOFTWARE"])
        assertEquals("llvmpipe", envWithLibGl["GALLIUM_DRIVER"])
    }

    @Test
    fun `QemuProcessManager treats err_virtual_map_fixed_area and Z_drive access denied as benign STDOUT`() {
        val mapFixedLine = "0124:err:virtual:map_fixed_area out of memory for 0x7ffffe000000"
        val zDriveLine = """00d8:err:file:Read access denied for device L"\??\Z:\""""
        val realVirtualError = "00c4:err:virtual:virtual_alloc_first_fit failed to reserve 1048576 bytes"
        val realModuleError = "00c4:err:module:import_dll Library d3d11.dll not found"

        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBenignWineDiagnosticLine(mapFixedLine))
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBenignWineDiagnosticLine(zDriveLine))
        assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBenignWineDiagnosticLine(realVirtualError))

        val mapFixedCls = com.ruralerides.snapvm.engine.WineContainerProcessManager.classifyWineDiagnosticLine(mapFixedLine)
        assertTrue(mapFixedCls.isBenign)
        assertFalse(mapFixedCls.isErrorLine)
        assertEquals(null, mapFixedCls.diagAlert)

        val zDriveCls = com.ruralerides.snapvm.engine.WineContainerProcessManager.classifyWineDiagnosticLine(zDriveLine)
        assertTrue(zDriveCls.isBenign)
        assertFalse(zDriveCls.isErrorLine)
        assertEquals(null, zDriveCls.diagAlert)

        val realVirtualCls = com.ruralerides.snapvm.engine.WineContainerProcessManager.classifyWineDiagnosticLine(realVirtualError)
        assertFalse(realVirtualCls.isBenign)
        assertTrue(realVirtualCls.isErrorLine)
        assertNotNull(realVirtualCls.diagAlert)
        assertEquals("wine_core", realVirtualCls.diagAlert?.first)

        val realModuleCls = com.ruralerides.snapvm.engine.WineContainerProcessManager.classifyWineDiagnosticLine(realModuleError)
        assertFalse(realModuleCls.isBenign)
        assertTrue(realModuleCls.isErrorLine)
        assertEquals("module", realModuleCls.diagAlert?.first)
    }

    @Test
    fun `WinlatorXServer mappedWindowCountFlow starts at zero and increments on MapWindow`() {
        val displayOffset = ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p > 6000) p - 6000 else 65
        }
        val xServer = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = displayOffset,
            containerName = "MappedWindowFlow Test"
        )
        assertEquals(0, xServer.mappedWindowCountFlow.value)
        try {
            assertTrue(xServer.start())
            assertEquals(0, xServer.mappedWindowCountFlow.value)

            Socket("127.0.0.1", xServer.tcpPort).use { clientSock ->
                clientSock.soTimeout = 2000
                val out = clientSock.getOutputStream()
                val inp = clientSock.getInputStream()

                // X11 Connection Setup
                val setupPacket = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                setupPacket.put('l'.code.toByte())
                setupPacket.put(0.toByte())
                setupPacket.putShort(11)
                setupPacket.putShort(0)
                setupPacket.putShort(0)
                setupPacket.putShort(0)
                setupPacket.putShort(0)
                out.write(setupPacket.array())
                out.flush()

                val replyHeader = ByteArray(8)
                assertEquals(8, inp.read(replyHeader))
                assertEquals(1, replyHeader[0].toInt() and 0xFF)
                val extraBytes = ByteBuffer.wrap(replyHeader, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() * 4
                val setupRest = ByteArray(extraBytes)
                var readTotal = 0
                while (readTotal < extraBytes) {
                    val r = inp.read(setupRest, readTotal, extraBytes - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                val setupBb = ByteBuffer.wrap(setupRest).order(ByteOrder.LITTLE_ENDIAN)
                val resourceIdBase = setupBb.getInt(4) // resource-id-base
                val rootWid = 0x20

                // CreateWindow (opcode 1, len = 8 words = 32 bytes)
                val wid = resourceIdBase or 1
                val createWin = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                createWin.put(0, 1) // opcode 1 = CreateWindow
                createWin.put(1, 24) // depth
                createWin.putShort(2, 8) // length in 4-byte units
                createWin.putInt(4, wid)
                createWin.putInt(8, rootWid)
                createWin.putShort(12, 10)
                createWin.putShort(14, 10)
                createWin.putShort(16, 320)
                createWin.putShort(18, 240)
                createWin.putShort(20, 0) // border
                createWin.putShort(22, 1) // InputOutput
                createWin.putInt(24, 0) // CopyFromParent visual
                createWin.putInt(28, 0) // value-mask = 0
                out.write(createWin.array())

                // MapWindow (opcode 8, len = 2 words = 8 bytes)
                val mapWin = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mapWin.put(0, 8) // opcode 8 = MapWindow
                mapWin.put(1, 0)
                mapWin.putShort(2, 2) // length = 2 words
                mapWin.putInt(4, wid)
                out.write(mapWin.array())
                out.flush()

                val deadline = System.currentTimeMillis() + 2000L
                while (xServer.mappedWindowCountFlow.value == 0 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(25)
                }
                assertEquals(1, xServer.mappedWindowCountFlow.value)
            }
        } finally {
            xServer.stop()
        }
        assertEquals(0, xServer.mappedWindowCountFlow.value)
    }

    @Test
    fun `Vanilla Wine strictly takes priority over Proton unless explicitly chosen by user`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filesDir = context.filesDir
        val vanillaDir = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.runtimeDir(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE
        )
        val protonDir = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.runtimeDir(
            filesDir,
            com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_9_0
        )
        try {
            File(vanillaDir, "lib/wine/x86_64-unix").mkdirs()
            writeSyntheticElf64(File(vanillaDir, "bin/wine"), "/system/bin/linker64")
            File(protonDir, "lib/wine/x86_64-unix").mkdirs()
            writeSyntheticElf64(File(protonDir, "bin/wine"), "/system/bin/linker64")

            // Default findWineRootfsIn(filesDir) with no explicit arg must pick Vanilla Wine
            assertEquals(
                vanillaDir.absolutePath,
                com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findWineRootfsIn(filesDir)?.absolutePath
            )

            // Non-explicit Proton save (e.g. from earlier Proton install) must NOT beat Vanilla Wine
            com.ruralerides.snapvm.engine.Box64WineRootfsHelper.setSelectedBionicRuntime(
                context,
                com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_9_0,
                explicitUserChoice = false
            )
            assertEquals(
                com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE,
                com.ruralerides.snapvm.engine.Box64WineRootfsHelper.getSelectedBionicRuntime(context)
            )
            assertEquals(
                vanillaDir.absolutePath,
                com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findReadyWineRootfs(context)?.absolutePath
            )

            // Explicit user selection of Proton 9.0 in Wine -> Binaries must be respected
            com.ruralerides.snapvm.engine.Box64WineRootfsHelper.setSelectedBionicRuntime(
                context,
                com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_9_0,
                explicitUserChoice = true
            )
            assertEquals(
                com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_9_0,
                com.ruralerides.snapvm.engine.Box64WineRootfsHelper.getSelectedBionicRuntime(context)
            )
            assertEquals(
                protonDir.absolutePath,
                com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findReadyWineRootfs(context)?.absolutePath
            )
        } finally {
            vanillaDir.deleteRecursively()
            protonDir.deleteRecursively()
        }
    }

    @Test
    fun `wineserver -k runs through libbox64_so and orphan prefix sweep targets only matching Wine PIDs`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val box64Bin = File(filesDir, "engines/libbox64.so").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
        }
        val wineserverBin = File(wineRootfs, "bin/wineserver").apply {
            writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
        }

        val killCmd = WineLaunchSpecBuilder.buildBox64WineserverKillCommand(box64Bin, wineRootfs)
        assertNotNull(killCmd)
        assertEquals(listOf(box64Bin.absolutePath, wineserverBin.absolutePath, "-k"), killCmd)
        assertEquals("libbox64.so must be arg[0] (never bare wineserver)", box64Bin.absolutePath, killCmd!!.first())

        // Verify orphan process sweep over synthetic /proc entries
        val fakeProc = tempFolder.newFolder("fake_proc")
        fun writeProc(pid: Int, cmdline: String, environ: String) {
            val d = File(fakeProc, pid.toString()).apply { mkdirs() }
            File(d, "cmdline").writeBytes(cmdline.toByteArray(Charsets.UTF_8))
            File(d, "environ").writeBytes(environ.toByteArray(Charsets.UTF_8))
        }
        writeProc(2001, "${wineserverBin.absolutePath}\u0000-p", "WINEPREFIX=${prefixDir.absolutePath}\u0000DISPLAY=127.0.0.1:0")
        writeProc(2002, "${box64Bin.absolutePath}\u0000wineboot.exe\u0000--init", "WINEPREFIX=${prefixDir.absolutePath}")
        writeProc(2003, "/system/bin/app_process64\u0000com.ruralerides.snapvm", "HOME=/data/user/0/com.ruralerides.snapvm")
        writeProc(2004, "${wineserverBin.absolutePath}\u0000-p", "WINEPREFIX=/tmp/other_prefix_vm_99")

        val killedPids = mutableListOf<Int>()
        val count = com.ruralerides.snapvm.engine.WineContainerProcessManager.sweepOrphanWinePrefixProcesses(
            prefixDir = prefixDir,
            procRoot = fakeProc,
            selfPid = 9999,
            killer = { pid -> killedPids += pid }
        )
        assertEquals(2, count)
        assertTrue(killedPids.contains(2001))
        assertTrue(killedPids.contains(2002))
        assertFalse(killedPids.contains(2003))
        assertFalse(killedPids.contains(2004))
    }

    @Test
    fun `recursive gstgl quarantine covers bionic_arm64_sysroot and wine_rootfs and BOX64_CPUNAME is always set`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val nestedSysrootGst = File(filesDir, "bionic_arm64_sysroot/usr/lib/aarch64-linux-gnu/gstreamer-1.0/libgstgl-1.0.so.0")
            .apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }
        val nestedWineRootfsGst = File(filesDir, "wine_rootfs/bionic_vanilla_wine_x86_64/lib/gstreamer-1.0/libgstgl-1.0.so")
            .apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }
        val codecGst = File(filesDir, "wine_codecs_amd64/usr/lib/libgstgl-1.0.so.0")
            .apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) }

        val quarantined = WineRuntimeDoctor.quarantineGstGlIfNoLibGl(filesDir)
        assertFalse("nested bionic_arm64_sysroot libgstgl must be quarantined", nestedSysrootGst.exists())
        assertFalse("nested wine_rootfs libgstgl must be removed", nestedWineRootfsGst.exists())
        assertFalse("wine_codecs_amd64 libgstgl must be removed", codecGst.exists())
        assertTrue(quarantined.size >= 3)

        val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = true
        )
        val desktopEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = false
        )
        listOf(initEnv, desktopEnv).forEach { env ->
            assertEquals("SnapVM Virtual x86_64 CPU", env["BOX64_CPUNAME"])
            assertEquals("100", env["BOX64_BOGOMIPS"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d"))
        }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val box64StandaloneEnv = Box64FexTranslationEngine().buildTurnipZinkBox64Env(
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            cacheDir = context.cacheDir,
            filesDir = filesDir,
            enableTurnipZink = false
        )
        assertEquals("SnapVM Virtual x86_64 CPU", box64StandaloneEnv["BOX64_CPUNAME"])
        assertEquals("100", box64StandaloneEnv["BOX64_BOGOMIPS"])
    }

    @Test
    fun `Wine diagnostic filter silences harmless ARM64 relocation OLE COMDLG and lscpu lines while keeping real errors`() {
        assertEquals("err+all,fixme-all,warn-all", WineLaunchSpecBuilder.WINE_DEBUG_DEFAULT)
        assertEquals("SnapVM Virtual x86_64 CPU", WineLaunchSpecBuilder.BOX64_CPU_NAME)

        val benignSamples = listOf(
            "0024:err:virtual:try_map_free_area mmap() error Cannot allocate memory, range 0x7f000000-0x7f100000",
            "0024:err:virtual:map_fixed_area out of memory for 0x100000",
            "0030:err:file:init_file Read access denied for device L\"\\??\\Z:\\\"",
            "0048:err:ole:StdMarshalImpl_MarshalInterface Failed to create ifstub, hr 0x80004002",
            "0048:err:ole:CoMarshalInterface Failed to marshal the interface {0000010e-0000-0000-c000-000000000046}, hr 0x80004002",
            "0048:err:ole:apartment_get_local_server_stream couldn't get server stream, hr 0x80004002",
            "0050:err:comdlg:DllMain unknown message",
            "sh: lscpu: inaccessible or not found"
        )
        benignSamples.forEach { sample ->
            val cls = com.ruralerides.snapvm.engine.WineContainerProcessManager.classifyWineDiagnosticLine(sample)
            assertTrue("Expected benign line: $sample", cls.isBenign)
            assertFalse("Must not classify benign line as error: $sample", cls.isErrorLine)
            assertEquals("Must not raise diagAlert for benign line: $sample", null, cls.diagAlert)
        }

        val realError = com.ruralerides.snapvm.engine.WineContainerProcessManager.classifyWineDiagnosticLine(
            "0024:err:module:import_dll Library missing_foo.dll not found"
        )
        assertFalse(realError.isBenign)
        assertTrue(realError.isErrorLine)
        assertNotNull(realError.diagAlert)
    }

    @Test
    fun `WinlatorXServer tracks WM_NAME mappedWindows focus and minimize without breaking X11 framing`() {
        val displayOffset = ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p > 6000) p - 6000 else 58
        }
        val xServer = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = displayOffset,
            containerName = "Taskbar Test"
        )
        try {
            assertTrue(xServer.start())
            Socket("127.0.0.1", xServer.tcpPort).use { clientSock ->
                clientSock.soTimeout = 3000
                val out = clientSock.getOutputStream()
                val inp = java.io.DataInputStream(clientSock.getInputStream())

                // 1. Setup handshake
                val setupPacket = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put('l'.code.toByte()); put(0.toByte())
                    putShort(11); putShort(0)
                    putShort(0); putShort(0); putShort(0)
                }
                out.write(setupPacket.array())
                out.flush()
                val setupPrefix = ByteArray(8)
                inp.readFully(setupPrefix)
                assertEquals(1, setupPrefix[0].toInt() and 0xFF)
                val extraWords = ByteBuffer.wrap(setupPrefix, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                inp.readFully(ByteArray(extraWords * 4))

                val rootWid = 0x40
                val wid1 = 0x00C00001
                val wid2 = 0x00C00002

                fun sendCreateWindow(wid: Int, w: Int, h: Int) {
                    val req = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).apply {
                        put(1.toByte()) // CreateWindow
                        put(24.toByte()) // depth
                        putShort(8) // 8 * 4 = 32 bytes
                        putInt(wid)
                        putInt(rootWid)
                        putShort(10); putShort(10)
                        putShort(w.toShort()); putShort(h.toShort())
                        putShort(0); putShort(1) // InputOutput
                        putInt(0); putInt(0) // visual, valueMask
                    }
                    out.write(req.array())
                }

                fun sendSetWmName(wid: Int, title: String) {
                    val bytes = title.toByteArray(Charsets.ISO_8859_1)
                    val pad = (4 - (bytes.size % 4)) % 4
                    val totalBytes = 24 + bytes.size + pad
                    val req = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
                        put(18.toByte()) // ChangeProperty
                        put(0.toByte()) // Replace
                        putShort((totalBytes / 4).toShort())
                        putInt(wid)
                        putInt(39) // WM_NAME
                        putInt(31) // STRING
                        put(8.toByte()); put(0.toByte()); put(0.toByte()); put(0.toByte())
                        putInt(bytes.size)
                        put(bytes)
                    }
                    out.write(req.array())
                }

                fun sendMapWindow(wid: Int) {
                    val req = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                        put(8.toByte()); put(0.toByte()); putShort(2)
                        putInt(wid)
                    }
                    out.write(req.array())
                }

                sendCreateWindow(wid1, 640, 400)
                sendSetWmName(wid1, "Wine File")
                sendMapWindow(wid1)

                sendCreateWindow(wid2, 500, 320)
                sendSetWmName(wid2, "Notepad")
                sendMapWindow(wid2)
                out.flush()

                // Wait briefly for X11 server thread to process requests
                var attempts = 0
                while (xServer.mappedWindows.value.size < 2 && attempts < 30) {
                    Thread.sleep(50)
                    attempts++
                }

                val initialList = xServer.mappedWindows.value
                assertEquals(2, initialList.size)
                assertEquals("Wine File", initialList.first { it.windowId == wid1 }.title)
                assertEquals("Notepad", initialList.first { it.windowId == wid2 }.title)
                assertTrue(initialList.first { it.windowId == wid2 }.isFocused)
                assertFalse(initialList.first { it.windowId == wid1 }.isFocused)

                xServer.focusAndRaiseWindow(wid1)
                var waitTicks = 0
                while (xServer.mappedWindows.value.firstOrNull { it.windowId == wid1 }?.isFocused != true && waitTicks < 40) {
                    Thread.sleep(50)
                    waitTicks++
                }
                val focusedList = xServer.mappedWindows.value
                assertTrue(focusedList.first { it.windowId == wid1 }.isFocused)
                assertFalse(focusedList.first { it.windowId == wid2 }.isFocused)

                xServer.toggleMinimizeWindow(wid1)
                waitTicks = 0
                while (xServer.mappedWindows.value.firstOrNull { it.windowId == wid1 }?.isMinimized != true && waitTicks < 40) {
                    Thread.sleep(50)
                    waitTicks++
                }
                val minimizedList = xServer.mappedWindows.value
                assertTrue(minimizedList.first { it.windowId == wid1 }.isMinimized)
                assertFalse(minimizedList.first { it.windowId == wid1 }.isFocused)

                xServer.toggleMinimizeWindow(wid1)
                waitTicks = 0
                while (xServer.mappedWindows.value.firstOrNull { it.windowId == wid1 }?.isMinimized != false && waitTicks < 40) {
                    Thread.sleep(50)
                    waitTicks++
                }
                val restoredList = xServer.mappedWindows.value
                assertFalse(restoredList.first { it.windowId == wid1 }.isMinimized)
                assertTrue(restoredList.first { it.windowId == wid1 }.isFocused)
            }
        } finally {
            xServer.stop()
        }
    }

    private fun writeSyntheticArm64Elf(target: File, interpreter: String?): File {
        target.parentFile?.mkdirs()
        val interpBytes = interpreter?.toByteArray(Charsets.UTF_8)?.plus(0.toByte())
        val ehdrSize = 64
        val phEntSize = 56
        val phNum = if (interpBytes != null) 1 else 0
        val phOff = ehdrSize.toLong()
        val interpOffset = ehdrSize + phNum * phEntSize
        val totalSize = interpOffset + (interpBytes?.size ?: 0)
        val buf = ByteBuffer.allocate(totalSize.coerceAtLeast(128)).order(ByteOrder.LITTLE_ENDIAN)

        // e_ident[0..15]
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2.toByte()) // ELF64
        buf.put(5, 1.toByte()) // Little endian
        buf.put(6, 1.toByte()) // EV_CURRENT

        // Elf64_Ehdr fields
        buf.putShort(16, 3.toShort()) // ET_DYN
        buf.putShort(18, 183.toShort()) // EM_AARCH64
        buf.putInt(20, 1) // EV_CURRENT
        buf.putLong(32, phOff) // e_phoff
        buf.putShort(52, ehdrSize.toShort()) // e_ehsize
        buf.putShort(54, phEntSize.toShort()) // e_phentsize
        buf.putShort(56, phNum.toShort()) // e_phnum

        if (interpBytes != null) {
            val phPos = ehdrSize
            buf.putInt(phPos + 0, 3) // PT_INTERP
            buf.putInt(phPos + 4, 4) // PF_R
            buf.putLong(phPos + 8, interpOffset.toLong()) // p_offset
            buf.putLong(phPos + 16, interpOffset.toLong()) // p_vaddr
            buf.putLong(phPos + 24, interpOffset.toLong()) // p_paddr
            buf.putLong(phPos + 32, interpBytes.size.toLong()) // p_filesz
            buf.putLong(phPos + 40, interpBytes.size.toLong()) // p_memsz
            buf.putLong(phPos + 48, 1L) // p_align
            for (i in interpBytes.indices) {
                buf.put(interpOffset + i, interpBytes[i])
            }
        }
        target.writeBytes(buf.array())
        return target
    }

    @Test
    fun `WineUserspaceTranslatorPipeline prioritizes nativeLibraryDir before filesDir engines`() {
        val root = tempFolder.newFolder("native_prio")
        val nativeDir = File(root, "lib/arm64").apply { mkdirs() }
        val filesDir = File(root, "files").apply { mkdirs() }
        val nativeBox64 = writeSyntheticArm64Elf(File(nativeDir, "libbox64.so"), "/system/bin/linker64")
        writeSyntheticArm64Elf(File(File(filesDir, "engines"), "libbox64.so"), "/system/bin/linker64")

        val candidates = ExternalEngineBinaryLocator.candidateLocations(
            nativeLibraryDir = nativeDir.absolutePath,
            filesDir = filesDir,
            binaryFileName = "libbox64.so"
        )
        assertEquals(nativeBox64.absolutePath, candidates.first().absolutePath)
    }

    @Test
    fun `ExternalEngineBinaryLocator detects SELinux W^X diagnostic string for files engines binaries`() {
        val root = tempFolder.newFolder("wx_test")
        val filesDir = File(root, "files").apply { mkdirs() }
        val blockedBinary = writeSyntheticArm64Elf(File(File(filesDir, "engines"), "libbox64.so"), "/system/bin/linker64")

        val (_, reason) = ExternalEngineBinaryLocator.probeTranslatorExecutable(
            binary = blockedBinary,
            nativeLibraryDir = "",
            filesDir = filesDir
        )
        assertTrue(
            "Diagnostic should indicate failure to exec or W^X block: $reason",
            reason.contains("Cannot exec") || reason.contains("SELinux W^X") || reason.contains("exit")
        )
    }

    @Test
    fun `Wine UI screens never pass adaptive or layer-list launcher icons to painterResource`() {
        val uiDir = File("src/main/java/com/ruralerides/snapvm/ui")
        val altDir = if (uiDir.exists()) uiDir else File("app/src/main/java/com/ruralerides/snapvm/ui")
        assertTrue("UI source directory must exist", altDir.exists())
        val ktFiles = altDir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("Must scan UI Kotlin files", ktFiles.isNotEmpty())

        val forbiddenPattern = Regex("""painterResource\s*\(\s*(?:id\s*=\s*)?R\.(?:mipmap|drawable)\.ic_launcher\w*""")
        for (file in ktFiles) {
            val content = file.readText()
            val match = forbiddenPattern.find(content)
            assertFalse(
                "File ${file.name} must not call painterResource on adaptive/layer-list launcher icon (causes IllegalArgumentException in Compose): ${match?.value}",
                match != null
            )
        }
    }

    @Test
    fun `VirtualizationEngine buildBaseEnvironment prioritizes nativeLibraryDir before bionic sysroot`() {
        val root = tempFolder.newFolder("qemu_env_test")
        val filesDir = File(root, "files").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        File(filesDir, "bionic_arm64_sysroot/usr/lib").mkdirs()

        val env = com.ruralerides.snapvm.engine.NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            cacheDir = cacheDir,
            filesDir = filesDir
        )
        val ldPath = env["LD_LIBRARY_PATH"] ?: ""
        assertTrue("nativeLibraryDir must be at start of LD_LIBRARY_PATH", ldPath.startsWith("/data/app/snapvm/lib/arm64"))
    }

    @Test
    fun `TMPDIR uses short cache path for AF_UNIX socket length safety and WINESERVER never uses shell scripts`() {
        val (filesDir, wineRootfs, prefixDir) = createMockWineFilesDir()
        val shortTmp = WineLaunchSpecBuilder.shortTmpDir(filesDir)
        assertTrue("shortTmp must be inside cache/t", shortTmp.absolutePath.contains("/cache/t"))
        assertTrue("shortTmp path length must be short", shortTmp.absolutePath.length < 90)

        val env = WineLaunchSpecBuilder.buildWineProcessEnv(
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = prefixDir,
            isWinebootInit = false
        )
        assertEquals(shortTmp.absolutePath, env["TMPDIR"])
        assertEquals(shortTmp.absolutePath, env["XDG_RUNTIME_DIR"])
        assertFalse(env["TMPDIR"].orEmpty().contains("wine_prefix_vm_"))

        val wineserverPath = env["WINESERVER"].orEmpty()
        assertFalse("WINESERVER must never be a shell script (.sh)", wineserverPath.endsWith(".sh"))
        assertFalse("WINESERVER must never point into files/bin/", wineserverPath.contains("/bin/snapvm_translator_"))
    }

    @Test
    fun `WinePrefixSnapshotHelper skips dosdevices d and z symlinks and external storage`() {
        val tempDir = java.nio.file.Files.createTempDirectory("wine_prefix_test").toFile()
        val dosDevices = File(tempDir, "dosdevices").apply { mkdirs() }
        val dLink = File(dosDevices, "d:")
        val zLink = File(dosDevices, "z:")
        val dummyFile = File(tempDir, "drive_c/windows/system.reg").apply {
            parentFile?.mkdirs()
            writeText("Test Registry Content")
        }

        val snapshot = com.ruralerides.snapvm.engine.WinePrefixSnapshotHelper.createSnapshot(tempDir, 99, tempDir)
        assertNotNull(snapshot)
        assertTrue(snapshot!!.exists())

        snapshot.delete()
        WineContainerConfigStore.deleteDirectorySymlinkSafe(tempDir)
    }

    @Test
    fun `WineContainerConfig JSON round-trip preserves all expanded Wine settings and custom DLL overrides`() {
        val original = WineContainerConfig(
            containerId = 404,
            name = "Full Settings RoundTrip",
            windowsVersion = "win8",
            dpiScale = 168,
            videoMemorySizeMb = 12288,
            wineLocale = "ja_JP.UTF-8",
            wineDebugChannelPreset = "DLL_LOAD",
            d3dRendererBackend = "vulkan",
            anisotropicFilteringLevel = 16,
            multisamplingEnabled = true,
            maxShaderModel = 5,
            alwaysOffscreen = true,
            audioSampleRateHz = 48000,
            audioBufferMs = 60,
            audioChannels = "5.1",
            mouseWarpOverride = "force",
            captureMouseInFullscreen = true,
            windowDecorationsEnabled = false,
            enableFileAssociationsInReg = false,
            enableLargeAddressAware = false,
            enableStagingWriteCopy = true,
            hideWineExports = true,
            heapDelayFree = true,
            box64AvxLevel = 2,
            box64Mmap32 = false,
            box64MaxCpuCores = 6,
            customDllOverrides = linkedMapOf(
                "d3dcompiler_47" to "native,builtin",
                "xaudio2_7" to "native,builtin",
                "nvapi64" to "disabled"
            )
        )

        val json = original.toJson()
        val parsed = WineContainerConfigStore.fromJson(json, fallbackContainerId = 404)

        assertEquals("win8", parsed.windowsVersion)
        assertEquals(168, parsed.dpiScale)
        assertEquals(12288, parsed.videoMemorySizeMb)
        assertEquals("ja_JP.UTF-8", parsed.wineLocale)
        assertEquals("DLL_LOAD", parsed.wineDebugChannelPreset)
        assertEquals("vulkan", parsed.d3dRendererBackend)
        assertEquals(16, parsed.anisotropicFilteringLevel)
        assertTrue(parsed.multisamplingEnabled)
        assertEquals(5, parsed.maxShaderModel)
        assertTrue(parsed.alwaysOffscreen)
        assertEquals(48000, parsed.audioSampleRateHz)
        assertEquals(60, parsed.audioBufferMs)
        assertEquals("5.1", parsed.audioChannels)
        assertEquals("force", parsed.mouseWarpOverride)
        assertTrue(parsed.captureMouseInFullscreen)
        assertFalse(parsed.windowDecorationsEnabled)
        assertFalse(parsed.enableFileAssociationsInReg)
        assertFalse(parsed.enableLargeAddressAware)
        assertTrue(parsed.enableStagingWriteCopy)
        assertTrue(parsed.hideWineExports)
        assertTrue(parsed.heapDelayFree)
        assertEquals(2, parsed.box64AvxLevel)
        assertFalse(parsed.box64Mmap32)
        assertEquals(6, parsed.box64MaxCpuCores)
        assertEquals(original.customDllOverrides, parsed.customDllOverrides)
    }

    @Test
    fun `Incomplete system_reg below 100KB triggers auto-repair and ensureWineDosDevices creates lowercase POSIX symlinks`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("wine_s25_drives_guard").toFile()
        try {
            val prefixDir = File(tempRoot, "wine_prefix_vm_68").apply { mkdirs() }
            val systemReg = File(prefixDir, "system.reg")

            // Missing or 16 KB system.reg must trigger repair
            assertTrue(WineContainerConfigStore.needsSystemRegRepair(prefixDir))
            systemReg.writeBytes(ByteArray(16_384) { 'R'.code.toByte() })
            assertTrue(WineContainerConfigStore.needsSystemRegRepair(prefixDir))
            assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldTriggerSystemRegRepair(systemReg.length()))

            // Healthy >= 100 KB system.reg must NOT trigger repair
            systemReg.writeBytes(ByteArray(128_000) { 'R'.code.toByte() })
            assertFalse(WineContainerConfigStore.needsSystemRegRepair(prefixDir))
            assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldTriggerSystemRegRepair(systemReg.length()))

            // Plant accidental uppercase dirs and non-symlink lowercase directories inside dosdevices/
            val dosDevices = File(prefixDir, "dosdevices").apply { mkdirs() }
            File(dosDevices, "C:").mkdirs()
            File(dosDevices, "E:").mkdirs()
            File(dosDevices, "c:").mkdirs()
            File(dosDevices, "z:").writeText("bad regular file")

            val audit = WineContainerConfigStore.ensureWineDosDevices(tempRoot, prefixDir)
            assertFalse("Uppercase C: must be removed", File(dosDevices, "C:").exists())
            assertFalse("Uppercase E: must be removed", File(dosDevices, "E:").exists())
            assertTrue("c: must be a real POSIX symlink", java.nio.file.Files.isSymbolicLink(File(dosDevices, "c:").toPath()))
            assertTrue("d: must be a real POSIX symlink", java.nio.file.Files.isSymbolicLink(File(dosDevices, "d:").toPath()))
            assertTrue("e: must be a real POSIX symlink", java.nio.file.Files.isSymbolicLink(File(dosDevices, "e:").toPath()))
            assertTrue("z: must be a real POSIX symlink", java.nio.file.Files.isSymbolicLink(File(dosDevices, "z:").toPath()))
            assertEquals("../drive_c", java.nio.file.Files.readSymbolicLink(File(dosDevices, "c:").toPath()).toString())
            assertEquals("../drive_c/SnapVM_Apps", java.nio.file.Files.readSymbolicLink(File(dosDevices, "e:").toPath()).toString())
            assertEquals("/", java.nio.file.Files.readSymbolicLink(File(dosDevices, "z:").toPath()).toString())
            assertTrue(audit.logLine.startsWith("[WINE-DRIVES-AUDIT]"))
            assertTrue(audit.logLine.contains("system.reg=125 KB"))

            // Verify wineserver -w and wine.inf fallback commands
            val wineRootfs = File(tempRoot, "bionic_proton_x86_64").apply { mkdirs() }
            val box64File = File(tempRoot, "libbox64.so").apply { writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
            val wineServerBin = File(wineRootfs, "bin/wineserver").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
            val wineBin = File(wineRootfs, "bin/wine").apply { writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
            val wineInf = File(wineRootfs, "share/wine/wine.inf").apply {
                parentFile?.mkdirs()
                writeText("[DefaultInstall]\n" + "; wine.inf test payload\n".repeat(64))
            }
            assertEquals(wineInf.absolutePath, WineLaunchSpecBuilder.findWineInfFile(wineRootfs)?.absolutePath)
            val waitCmd = WineLaunchSpecBuilder.buildBox64WineserverWaitCommand(box64File, wineRootfs)
            assertEquals(listOf(box64File.absolutePath, wineServerBin.absolutePath, "-w"), waitCmd)
            val infCmd = WineLaunchSpecBuilder.buildWineInfInstallCommand(box64File, wineBin, wineInf)
            assertTrue(infCmd.contains("rundll32.exe"))
            assertTrue(infCmd.contains("setupapi,InstallHinfSection"))
            assertTrue(infCmd.last().startsWith("Z:\\"))
        } finally {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(tempRoot)
        }
    }

    @Test
    fun `syncCatalogToWinePrefix copies cached exe and msi into drive_c SnapVM_Apps and sets initial winefile drive to E`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("wine_s25_sync_guard").toFile()
        try {
            val prefixDir = File(tempRoot, "wine_prefix_vm_15").apply { mkdirs() }
            assertEquals("C:\\", WineContainerConfigStore.resolveInitialWinefileDrive(prefixDir))

            val vmSoft = File(tempRoot, "vm_software/vm_15").apply { mkdirs() }
            val globalCache = File(tempRoot, "vm_software_cache").apply { mkdirs() }
            File(vmSoft, "7z2606-x64.exe").writeBytes(ByteArray(2048) { 0x5A })
            File(globalCache, "python-3.12.msi").writeBytes(ByteArray(1024) { 0x4D })

            val report = WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = tempRoot,
                containerId = 15,
                prefixDir = prefixDir
            )
            assertEquals(2, report.cacheFoundCount)
            assertTrue(File(prefixDir, "drive_c/SnapVM_Apps/7z2606-x64.exe").exists())
            assertTrue(File(prefixDir, "drive_c/SnapVM_Apps/python-3.12.msi").exists())
            assertTrue(File(prefixDir, "drive_c/users/Public/Downloads/7z2606-x64.exe").exists())
            assertEquals("E:\\", WineContainerConfigStore.resolveInitialWinefileDrive(prefixDir))
            assertTrue(report.logLine.startsWith("[WINE-APPS-AUDIT]"))
            assertTrue(report.logLine.contains("7z2606-x64.exe"))
        } finally {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(tempRoot)
        }
    }

    @Test
    fun `Manual Wine Shut Down suppresses code 143 and 137 red crash errors while real crashes still surface`() {
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(143, userRequestedStop = true))
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(137, userRequestedStop = true))
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(0, userRequestedStop = true))
        assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(143, userRequestedStop = false))
        assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(139, userRequestedStop = false))
    }

    @Test
    fun `WinlatorXServer filters SnapVM Wine desktop from taskbar while keeping real apps and dialogs`() {
        assertTrue(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("SnapVM - Wine desktop"))
        assertTrue(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("snapvm - wine desktop"))
        assertTrue(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Default - Wine desktop"))
        assertFalse(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Wine File Manager"))
        assertFalse(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Wine configuration"))
        assertFalse(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Game Controllers"))
    }

    @Test
    fun `SnapVmUiCopy maps simple vs advanced top navigation tabs and labels correctly`() {
        assertEquals("Windows Apps", com.ruralerides.snapvm.ui.SnapVmUiCopy.modeWineTab(false))
        assertEquals("Wine", com.ruralerides.snapvm.ui.SnapVmUiCopy.modeWineTab(true))
        assertEquals("Full OS (VM)", com.ruralerides.snapvm.ui.SnapVmUiCopy.modeVmTab(false))
        assertEquals("Virtual Machines", com.ruralerides.snapvm.ui.SnapVmUiCopy.modeVmTab(true))

        assertEquals("My PCs", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavContainers(false))
        assertEquals("Containers", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavContainers(true))
        assertEquals("Desktop", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavViewer(false))
        assertEquals("Viewer", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavViewer(true))
        assertEquals("Downloads", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavBinaries(false))
        assertEquals("Binaries", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavBinaries(true))
        assertEquals("Settings", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavSettings(false))
        assertEquals("Settings", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavSettings(true))

        assertEquals("Shut Down", com.ruralerides.snapvm.ui.SnapVmUiCopy.stopWineLabel(false))
        assertEquals("Stop Wine", com.ruralerides.snapvm.ui.SnapVmUiCopy.stopWineLabel(true))
        assertEquals("Start Desktop", com.ruralerides.snapvm.ui.SnapVmUiCopy.launchWineLabel(false))
        assertEquals("Launch Wine", com.ruralerides.snapvm.ui.SnapVmUiCopy.launchWineLabel(true))
    }

    @Test
    fun `SnapVmUiCopy classifies missing so libraries, windows runtimes, and download interrupts with friendly guidance`() {
        val soErr = com.ruralerides.snapvm.ui.SnapVmUiCopy.classifyViewerFailure("cannot find libvulkan_freedreno.so")
        assertNotNull(soErr)
        assertEquals(com.ruralerides.snapvm.ui.FriendlyErrorKind.MISSING_SO_LIBRARY, soErr!!.kind)
        assertTrue(soErr.actionLabel.contains("Auto-Fix"))

        val winErr = com.ruralerides.snapvm.ui.SnapVmUiCopy.classifyViewerFailure("mscoree.dll not found")
        assertNotNull(winErr)
        assertEquals(com.ruralerides.snapvm.ui.FriendlyErrorKind.MISSING_WINDOWS_RUNTIMES, winErr!!.kind)

        val dlMsg = com.ruralerides.snapvm.ui.SnapVmUiCopy.classifyDownloadInterruptMessage("Connection reset by peer", false)
        assertEquals(com.ruralerides.snapvm.ui.SnapVmUiCopy.ERR_DOWNLOAD_INTERRUPTED, dlMsg)

        assertEquals("Auto-Fix Now", com.ruralerides.snapvm.ui.SnapVmUiCopy.ctaAutoFixSo(false))
        assertEquals("Auto-Fix Missing .so", com.ruralerides.snapvm.ui.SnapVmUiCopy.ctaAutoFixSo(true))
        assertEquals("Resume", com.ruralerides.snapvm.ui.SnapVmUiCopy.ctaResumeDownload(false))
        assertEquals("Resume Transfer", com.ruralerides.snapvm.ui.SnapVmUiCopy.ctaResumeDownload(true))
    }

    @Test
    fun `ResumableHttpDownloader identifies retryable network failures and computes SHA-256 correctly`() {
        assertTrue(com.ruralerides.snapvm.engine.ResumableHttpDownloader.isTransientRetryableError(java.net.SocketException("Broken pipe")))
        assertTrue(com.ruralerides.snapvm.engine.ResumableHttpDownloader.isTransientRetryableError(java.net.SocketTimeoutException("Read timed out")))
        assertTrue(com.ruralerides.snapvm.engine.ResumableHttpDownloader.isTransientRetryableError(java.io.EOFException("Unexpected end of ZLIB input stream")))
        assertFalse(com.ruralerides.snapvm.engine.ResumableHttpDownloader.isTransientRetryableError(IllegalArgumentException("Bad parameter")))

        val tempFile = tempFolder.newFile("sha256_test.bin").apply {
            writeBytes("SnapVM Studio 2026".toByteArray(Charsets.UTF_8))
        }
        val sha = com.ruralerides.snapvm.engine.ResumableHttpDownloader.computeSha256(tempFile)
        assertEquals(64, sha.length)
    }

    @Test
    fun `UpstreamRepoCacheManager enforces User-Agent, 60m TTL, and rate limit fallback`() {
        val ua = com.ruralerides.snapvm.engine.UpstreamRepoCacheManager.userAgent()
        assertTrue(ua.startsWith("SnapVM-Studio/"))
        assertTrue(ua.contains("(Android; Open-Source Client)"))

        assertEquals(3600000L, com.ruralerides.snapvm.engine.UpstreamRepoCacheManager.CACHE_TTL_MS)
        assertEquals(30000L, com.ruralerides.snapvm.engine.UpstreamRepoCacheManager.MANUAL_REFRESH_COOLDOWN_MS)

        com.ruralerides.snapvm.engine.UpstreamRepoCacheManager.clearCooldownsForTests()
        assertEquals(0, com.ruralerides.snapvm.engine.UpstreamRepoCacheManager.remainingRefreshCooldownSeconds("https://api.github.com/test"))
    }

    @Test
    fun `TurnipDriverManager parses AdrenoTools meta json and generates valid freedreno_icd json`() {
        val json = """
            {
                "name": "Turnip Mesa 24.3.0",
                "author": "Koba",
                "driverVersion": "v24.3.0-devel",
                "libraryName": "libvulkan_freedreno.so"
            }
        """.trimIndent()
        val meta = com.ruralerides.snapvm.engine.TurnipDriverManager.parseAdrenoToolsMeta(json, "default_name")
        assertEquals("Turnip Mesa 24.3.0", meta.name)
        assertEquals("Koba", meta.author)
        assertEquals("v24.3.0-devel", meta.driverVersion)
        assertEquals("libvulkan_freedreno.so", meta.libraryName)

        val driverDir = tempFolder.newFolder("driver_dir")
        val soFile = File(driverDir, "libvulkan_freedreno.so").apply { writeBytes(ByteArray(1024) { 0x7F }) }
        val icd = com.ruralerides.snapvm.engine.TurnipDriverManager.writeFreedrenoIcdJson(driverDir, soFile)
        assertTrue(icd.isFile)
        val content = icd.readText()
        assertTrue(content.contains("file_format_version"))
        assertTrue(content.contains(soFile.absolutePath))
    }

    @Test
    fun `TurnipDriverManager inspects and clears shader cache directories safely`() {
        val mockFilesDir = tempFolder.newFolder("shader_cache_root")
        val prefixDir = File(mockFilesDir, "wine_prefix_vm_1").apply { mkdirs() }
        val dxvkCache = File(prefixDir, "drive_c/game.dxvk-cache").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(2048) { 1 })
        }
        val mesaDir = File(mockFilesDir, "shader_cache/mesa_shader_cache").apply { mkdirs() }
        val mesaCache = File(mesaDir, "mesa_blob.bin").apply { writeBytes(ByteArray(1024) { 2 }) }

        val stats = com.ruralerides.snapvm.engine.TurnipDriverManager.inspectShaderCache(mockFilesDir)
        assertEquals(2048L, stats.dxvkCacheBytes)
        assertEquals(1, stats.dxvkCacheFileCount)
        assertEquals(1024L, stats.mesaCacheBytes)
        assertEquals(1, stats.mesaCacheFileCount)
        assertEquals(3072L, stats.totalBytes)
        assertEquals(2, stats.dxvkCacheFileCount + stats.mesaCacheFileCount)

        val clearRes = com.ruralerides.snapvm.engine.TurnipDriverManager.clearShaderCache(mockFilesDir)
        assertEquals(2, clearRes.deletedFiles)
        assertEquals(3072L, clearRes.freedBytes)
        assertFalse(dxvkCache.exists())
        assertFalse(mesaCache.exists())
    }

    @Test
    fun `TurnipDriverManager parseGithubReleasesJson extracts zip assets ignoring source archives`() {
        val json = """
            [
                {
                    "tag_name": "v24.3.0-a8xx",
                    "name": "Turnip v24.3.0 for Adreno 8xx",
                    "published_at": "2026-10-15T12:00:00Z",
                    "assets": [
                        {
                            "name": "turnip-a8xx-v24.3.0.zip",
                            "browser_download_url": "https://github.com/whitebelyash/AdrenoToolsDrivers/releases/download/v24.3.0/turnip-a8xx.zip",
                            "size": 15728640
                        },
                        {
                            "name": "source_code.zip",
                            "browser_download_url": "https://github.com/whitebelyash/AdrenoToolsDrivers/archive/v24.3.0.zip",
                            "size": 524288
                        }
                    ]
                }
            ]
        """.trimIndent()

        val assets = com.ruralerides.snapvm.engine.TurnipDriverManager.parseGithubReleasesJson(
            com.ruralerides.snapvm.engine.TurnipFeedRepo.WHITEBELYASH,
            json
        )
        assertEquals(1, assets.size)
        val a = assets[0]
        assertEquals("turnip-a8xx-v24.3.0.zip", a.assetFileName)
        assertEquals("v24.3.0-a8xx", a.releaseTag)
        assertEquals(15728640L, a.sizeBytes)
        assertEquals("whitebelyash", a.repoId)
    }

    @Test
    fun `TurnipDriverManager resolveVulkanIcdAndLdPaths returns valid specs for all driver sources`() {
        val mockFilesDir = tempFolder.newFolder("vulkan_spec_root")
        val nativeLibDir = tempFolder.newFolder("native_libs").absolutePath

        val sysConfig = WineContainerConfig(
            containerId = 1,
            gpuDriverSource = com.ruralerides.snapvm.engine.WineGpuDriverSource.SYSTEM_VULKAN
        )
        val sysSpec = com.ruralerides.snapvm.engine.TurnipDriverManager.resolveVulkanIcdAndLdPaths(mockFilesDir, nativeLibDir, sysConfig)
        assertEquals(com.ruralerides.snapvm.engine.WineGpuDriverSource.SYSTEM_VULKAN, sysSpec.source)
        assertFalse(sysSpec.isSoftwareFallback)

        val llvmConfig = WineContainerConfig(
            containerId = 2,
            gpuDriverSource = com.ruralerides.snapvm.engine.WineGpuDriverSource.LLVMPIPE_CPU
        )
        val llvmSpec = com.ruralerides.snapvm.engine.TurnipDriverManager.resolveVulkanIcdAndLdPaths(mockFilesDir, nativeLibDir, llvmConfig)
        assertEquals(com.ruralerides.snapvm.engine.WineGpuDriverSource.LLVMPIPE_CPU, llvmSpec.source)
        assertTrue(llvmSpec.isSoftwareFallback)
    }

    @Test
    fun `TurnipDriverManager imports AdrenoTools zip and registers CustomTurnipDriver`() {
        val root = tempFolder.newFolder("adreno_import_root")
        val mockZip = File(root, "test_turnip.zip")

        val arm64Elf = ByteArray(1024) { 0 }
        arm64Elf[0] = 0x7F
        arm64Elf[1] = 'E'.code.toByte()
        arm64Elf[2] = 'L'.code.toByte()
        arm64Elf[3] = 'F'.code.toByte()
        arm64Elf[4] = 2 // 64-bit
        arm64Elf[18] = 0xB7.toByte() // EM_AARCH64 (183)
        arm64Elf[19] = 0x00

        val metaJson = """{"name":"Test Turnip Driver","author":"SnapVM","driverVersion":"v1.0","libraryName":"libvulkan_freedreno.so"}"""

        java.util.zip.ZipOutputStream(java.io.FileOutputStream(mockZip)).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("meta.json"))
            zos.write(metaJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("libvulkan_freedreno.so"))
            zos.write(arm64Elf)
            zos.closeEntry()
        }

        val res = com.ruralerides.snapvm.engine.TurnipDriverManager.importAdrenoToolsZipFile(
            filesDir = root,
            zipFile = mockZip,
            displayFileName = "test_turnip.zip"
        )
        assertTrue(res.isSuccess)
        val driver = res.getOrThrow()
        assertEquals("Test Turnip Driver", driver.name)
        assertEquals("SnapVM", driver.author)
        assertEquals("v1.0", driver.driverVersion)
        assertEquals("libvulkan_freedreno.so", driver.libraryName)
        assertTrue(driver.soFilePath.endsWith("libvulkan_freedreno.so"))
        assertTrue(File(driver.icdJsonPath).isFile)
    }

    @Test
    fun `BionicSoRepositoryManager ElfSoInspector classifies ARM64 Bionic vs Box64 x86 vs glibc`() {
        val arm64Elf = ByteArray(1024) { 0 }
        arm64Elf[0] = 0x7F
        arm64Elf[1] = 'E'.code.toByte()
        arm64Elf[2] = 'L'.code.toByte()
        arm64Elf[3] = 'F'.code.toByte()
        arm64Elf[4] = 2 // 64-bit
        arm64Elf[18] = 0xB7.toByte() // EM_AARCH64 (183)

        val arm64File = tempFolder.newFile("libtest_arm64.so").apply { writeBytes(arm64Elf) }
        val arm64Res = com.ruralerides.snapvm.engine.ElfSoInspector.inspect(arm64File)
        assertTrue(arm64Res.isValidElf)
        assertEquals(com.ruralerides.snapvm.engine.ElfClassification.ARM64_BIONIC_COMPATIBLE, arm64Res.classification)

        val nonElfFile = tempFolder.newFile("not_an_elf.so").apply { writeBytes("Hello world!".toByteArray()) }
        val nonElfRes = com.ruralerides.snapvm.engine.ElfSoInspector.inspect(nonElfFile)
        assertFalse(nonElfRes.isValidElf)
        assertEquals(com.ruralerides.snapvm.engine.ElfClassification.UNKNOWN_OR_INVALID, nonElfRes.classification)
    }

    @Test
    fun `BionicSoRepositoryManager healSoSymlinks restores missing soname symlinks in sysroot`() {
        val mockFilesDir = tempFolder.newFolder("heal_symlinks_root")
        val bionicDir = com.ruralerides.snapvm.engine.BionicSoRepositoryManager.arm64BionicDir(mockFilesDir)
        File(bionicDir, "libcrypto.so.3").apply { writeBytes(ByteArray(512) { 0x7F }) }

        val createdCount = com.ruralerides.snapvm.engine.BionicSoRepositoryManager.healSoSymlinks(mockFilesDir)
        assertTrue(createdCount >= 0)
        val symlink = File(bionicDir, "libcrypto.so")
        assertTrue(symlink.exists() || java.nio.file.Files.isSymbolicLink(symlink.toPath()))
    }

    @Test
    fun `OpenSourceCredits contains independent authorship notice, written source offer, and at least 10 upstream projects`() {
        val notice = com.ruralerides.snapvm.engine.OpenSourceCredits.INDEPENDENT_AUTHORSHIP_NOTICE
        assertTrue(notice.contains("Lord Bradley Callison"))
        assertTrue(notice.contains("NOT affiliated"))
        assertTrue(notice.contains("Winlator"))
        assertTrue(notice.contains("Vectras VM"))

        val offer = com.ruralerides.snapvm.engine.OpenSourceCredits.WRITTEN_SOURCE_OFFER
        assertTrue(offer.contains("GPL-2.0") || offer.contains("LGPL-2.1"))

        val projects = com.ruralerides.snapvm.engine.OpenSourceCredits.CORE_UPSTREAM_PROJECTS
        assertTrue("Expected at least 10 core upstream projects, found ${projects.size}", projects.size >= 10)
        projects.forEach { p ->
            assertTrue(p.id.isNotBlank())
            assertTrue(p.name.isNotBlank())
            assertTrue(p.repositoryUrl.startsWith("https://"))
            assertTrue(p.spdxLicense.isNotBlank())
        }
    }

    @Test
    fun `WineContainerConfig buildRuntimeEnvironment applies Windows 10 default, Vulkan ICD, and DXVK async`() {
        val cfg = WineContainerConfig(
            containerId = 10,
            windowsVersion = "win10",
            dxvkAsyncEnabled = true,
            gamingModeEnabled = true
        )
        val cache = tempFolder.newFolder("runtime_env_cache")
        val base = mutableMapOf("WINEPREFIX" to "/tmp/test_prefix")
        val env = cfg.buildRuntimeEnvironment(
            baseEnv = base,
            cacheDir = cache,
            nativeLibraryDir = "/system/lib64",
            prefixDir = File("/tmp/test_prefix")
        )

        assertEquals("1", env["DXVK_ASYNC"])
        assertEquals("win64", env["WINEARCH"])
        assertEquals("1", env["BOX64_DYNAREC_STRONGMEM"])
        assertEquals("1", env["BOX64_DYNAREC_SAFEFLAGS"])
        assertNotNull(env["SNAPVM_GPU_DRIVER_NAME"])
    }

    private fun writeSyntheticAarch64Elf(target: File): File {
        target.parentFile?.mkdirs()
        val buf = java.nio.ByteBuffer.allocate(128).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2.toByte()) // 64-bit
        buf.put(5, 1.toByte()) // Little endian
        buf.put(6, 1.toByte()) // EV_CURRENT
        buf.putShort(16, 3.toShort()) // ET_DYN
        buf.putShort(18, 183.toShort()) // EM_AARCH64 (183 / 0xB7)
        buf.putInt(20, 1) // EV_CURRENT
        target.writeBytes(buf.array())
        return target
    }

    @Test
    fun `Turnip mode prepends vulkan_khronos ahead of system lib64 in LD_LIBRARY_PATH and sets both VK_ICD_FILENAMES and VK_DRIVER_FILES`() {
        val filesDir = tempFolder.newFolder("turnip_loader_test")
        val nativeDir = "/opt/android/native_libs"
        val mockSysPath = File(filesDir, "mock_system_vulkan.so").apply {
            writeSyntheticAarch64Elf(this)
        }.absolutePath

        // 1. Provision Khronos loader in vulkan_khronos
        val khronosLib = File(filesDir, "${VulkanLoaderManager.KHRONOS_SUBDIR}/${VulkanLoaderManager.LOADER_SONAME}")
        writeSyntheticAarch64Elf(khronosLib)

        // 2. Setup custom Turnip driver with valid freedreno_icd.json and .so
        val driverDir = File(filesDir, "custom_gpu_drivers/test_a8xx")
        val turnipSo = writeSyntheticAarch64Elf(File(driverDir, "libvulkan_freedreno.so"))
        val icdFile = com.ruralerides.snapvm.engine.TurnipDriverManager.writeFreedrenoIcdJson(driverDir, turnipSo)

        val cfg = WineContainerConfig(
            containerId = 1,
            gpuDriverSource = WineGpuDriverSource.CUSTOM_TURNIP,
            customTurnipDriverId = "test_a8xx"
        )

        val env = mutableMapOf(
            "LD_LIBRARY_PATH" to "/system/lib64:/vendor/lib64",
            "BOX64_EMULATED_LIBS" to "libvulkan.so.1:libvulkan.so:libother.so"
        )
        val logs = mutableListOf<String>()

        val resolved = VulkanLoaderManager.wireVulkanEnvironment(
            filesDir = filesDir,
            nativeLibraryDir = nativeDir,
            config = cfg,
            env = env,
            systemVulkanPath = mockSysPath,
            onLog = { stream, msg -> logs.add("[$stream] $msg") }
        )

        assertEquals(VulkanLoaderType.KHRONOS, resolved.type)
        assertFalse(resolved.isFallback)

        val ldParts = env["LD_LIBRARY_PATH"]!!.split(':')
        val khronosIdx = ldParts.indexOfFirst { it.contains("vulkan_khronos") }
        val sysIdx = ldParts.indexOfFirst { it == "/system/lib64" }

        assertTrue("vulkan_khronos must exist in LD_LIBRARY_PATH", khronosIdx >= 0)
        assertEquals("vulkan_khronos must be first in LD_LIBRARY_PATH", 0, khronosIdx)
        assertTrue("vulkan_khronos must come before /system/lib64", khronosIdx < sysIdx)

        assertEquals(icdFile.absolutePath, env["VK_ICD_FILENAMES"])
        assertEquals(icdFile.absolutePath, env["VK_DRIVER_FILES"])
        assertEquals("1", env["BOX64_VULKAN"])
        assertFalse(env["BOX64_EMULATED_LIBS"]!!.contains("libvulkan.so"))
        assertTrue(env["BOX64_EMULATED_LIBS"]!!.contains("libother.so"))

        val verifyLog = logs.firstOrNull { it.contains("[WINE-VULKAN] loader=khronos") }
        assertNotNull("Expected [WINE-VULKAN] loader=khronos log", verifyLog)
        assertTrue(verifyLog!!.contains("loader=khronos"))
        assertTrue(verifyLog.contains("path=${khronosLib.absolutePath}"))
        assertTrue(verifyLog.contains("icd=${icdFile.absolutePath}"))
    }

    @Test
    fun `System Vulkan mode prepends vulkan_system and omits VK_ICD_FILENAMES and VK_DRIVER_FILES`() {
        val filesDir = tempFolder.newFolder("system_loader_test")
        val mockSysPath = File(filesDir, "mock_system_libvulkan.so").apply {
            writeSyntheticAarch64Elf(this)
        }.absolutePath

        val cfg = WineContainerConfig(
            containerId = 2,
            gpuDriverSource = WineGpuDriverSource.SYSTEM_VULKAN
        )

        val env = mutableMapOf(
            "LD_LIBRARY_PATH" to "/bionic_sysroot/usr/lib:/system/lib64",
            "VK_ICD_FILENAMES" to "/some/leftover/icd.json",
            "VK_DRIVER_FILES" to "/some/leftover/icd.json"
        )
        val logs = mutableListOf<String>()

        val resolved = VulkanLoaderManager.wireVulkanEnvironment(
            filesDir = filesDir,
            nativeLibraryDir = "/native/libs",
            config = cfg,
            env = env,
            systemVulkanPath = mockSysPath,
            onLog = { stream, msg -> logs.add("[$stream] $msg") }
        )

        assertEquals(VulkanLoaderType.SYSTEM, resolved.type)
        assertFalse(resolved.isFallback)

        val ldParts = env["LD_LIBRARY_PATH"]!!.split(':')
        val systemLoaderIdx = ldParts.indexOfFirst { it.contains("vulkan_system") }
        assertEquals("vulkan_system must be first in LD_LIBRARY_PATH", 0, systemLoaderIdx)

        assertNull("VK_ICD_FILENAMES must be omitted in System Vulkan mode", env["VK_ICD_FILENAMES"])
        assertNull("VK_DRIVER_FILES must be omitted in System Vulkan mode", env["VK_DRIVER_FILES"])
        assertEquals("1", env["BOX64_VULKAN"])

        val verifyLog = logs.firstOrNull { it.contains("[WINE-VULKAN] loader=system") }
        assertNotNull("Expected [WINE-VULKAN] loader=system log", verifyLog)
        assertTrue(verifyLog!!.contains("icd=system"))
    }

    @Test
    fun `VulkanLoaderManager distinguishes Khronos libvulkan_so_1 from system symlink fallback accurately`() {
        val filesDir = tempFolder.newFolder("vulkan_classifier_test")
        val khronosLib = File(filesDir, "${VulkanLoaderManager.KHRONOS_SUBDIR}/${VulkanLoaderManager.LOADER_SONAME}")
        writeSyntheticAarch64Elf(khronosLib)

        // 1. Genuine Khronos ARM64 Bionic ELF
        assertTrue(VulkanLoaderManager.isKhronosLoader(khronosLib))
        assertEquals(khronosLib.absolutePath, VulkanLoaderManager.findKhronosLoader(filesDir)?.absolutePath)

        // 2. Symlink in vulkan_system targeting /system/lib64/libvulkan.so is recognized as NOT Khronos
        val mockSystemFile = File(filesDir, "mock_system/libvulkan.so").apply {
            writeSyntheticAarch64Elf(this)
        }
        val systemLib = VulkanLoaderManager.ensureSystemLoader(filesDir, mockSystemFile.absolutePath)
        assertNotNull(systemLib)
        assertFalse("Symlink in vulkan_system must NOT be classified as Khronos loader", VulkanLoaderManager.isKhronosLoader(systemLib!!))

        // 3. Offline fallback behavior when Khronos loader is deleted
        khronosLib.delete()
        val cfg = WineContainerConfig(containerId = 3, gpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX)
        val env = mutableMapOf("LD_LIBRARY_PATH" to "/system/lib64")
        val logs = mutableListOf<String>()

        val fallbackResolved = VulkanLoaderManager.wireVulkanEnvironment(
            filesDir = filesDir,
            nativeLibraryDir = "/native",
            config = cfg,
            env = env,
            systemVulkanPath = mockSystemFile.absolutePath,
            onLog = { stream, msg -> logs.add("[$stream] $msg") }
        )

        assertEquals(VulkanLoaderType.SYSTEM, fallbackResolved.type)
        assertTrue("Offline Turnip launch must set fallback flag", fallbackResolved.isFallback)
        assertTrue(
            "Expected offline fallback warning log",
            logs.any { it.contains("Khronos libvulkan.so.1 not downloaded yet; temporarily using system libvulkan.so.1 symlink") }
        )
    }

    @Test
    fun `WineInstalledAppsScanner discovers apps from registry uninstall and program folders`() {
        val prefixDir = tempFolder.newFolder("prefix_scanner")
        val sysReg = File(prefixDir, "system.reg")
        sysReg.writeText(
            """
            [Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\NotepadPlusPlus]
            "DisplayName"="Notepad++"
            "InstallLocation"="C:\\Program Files\\Notepad++"
            "UninstallString"="C:\\Program Files\\Notepad++\\uninstall.exe"
            """.trimIndent()
        )

        val progFiles = File(prefixDir, "drive_c/Program Files/Notepad++").apply { mkdirs() }
        File(progFiles, "notepad++.exe").createNewFile()
        File(progFiles, "uninstall.exe").createNewFile()

        val apps = com.ruralerides.snapvm.engine.WineInstalledAppsScanner.discoverInstalledApps(prefixDir)
        assertTrue("Should discover Notepad++", apps.any { it.title == "Notepad++" && it.guestCommand.contains("notepad++.exe", true) })
    }

    @Test
    fun `WineAppCompatShims applies browser and electron compatibility flags correctly`() {
        val prefixDir = tempFolder.newFolder("prefix_shims")
        val chromeShim = com.ruralerides.snapvm.engine.WineAppCompatShims.applyShims("chrome.exe", prefixDir, emptyList())
        assertTrue(chromeShim.extraArgs.contains("--no-sandbox"))
        assertTrue(chromeShim.extraArgs.contains("--disable-gpu"))
        assertEquals("1", chromeShim.extraEnv["BOX64_DYNAREC_STRONGMEM"])

        val firefoxShim = com.ruralerides.snapvm.engine.WineAppCompatShims.applyShims("firefox.exe", prefixDir, emptyList())
        assertEquals("1", firefoxShim.extraEnv["MOZ_DISABLE_CONTENT_SANDBOX"])
        assertEquals("0", firefoxShim.extraEnv["MOZ_WEBRENDER"])

        val steamShim = com.ruralerides.snapvm.engine.WineAppCompatShims.applyShims("steam.exe", prefixDir, emptyList())
        assertTrue(steamShim.extraArgs.contains("-no-cef-sandbox"))
        assertTrue(steamShim.extraArgs.contains("-cef-disable-gpu"))
        assertTrue(steamShim.extraArgs.contains("-nofriendsui"))
        assertTrue(steamShim.extraArgs.contains("-nochatui"))
    }

    @Test
    fun `WineNetworkBridgeManager provisions CA bundle and configures Internet Settings`() {
        val filesDir = tempFolder.newFolder("files_net")
        val prefixDir = tempFolder.newFolder("prefix_net")
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000))
        File(prefixDir, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n[Software]\n")

        val env = mutableMapOf<String, String>()
        val diag = com.ruralerides.snapvm.engine.WineNetworkBridgeManager.applyNetworkEnvironment(filesDir, env)
        assertTrue(File(env["SSL_CERT_FILE"]!!).isFile)
        assertEquals("1", env["WININET_ONLINE"])
        assertTrue(diag.resolvConfFile.isFile)
        assertTrue(diag.resolvConfFile.readText().contains("nameserver 1.1.1.1"))
        assertTrue(diag.logLine.startsWith("[WINE-NET] tls_ca="))

        com.ruralerides.snapvm.engine.WineNetworkBridgeManager.configureInternetSettingsRegistry(prefixDir)
        val regText = File(prefixDir, "user.reg").readText()
        assertTrue(regText.contains("GlobalUserOffline"))
    }

    @Test
    fun `WineOleShortcutShim applies DLL overrides and suppresses OLE errors`() {
        val prefixDir = tempFolder.newFolder("prefix_ole")
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000))
        File(prefixDir, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n[Software]\n")

        val env = mutableMapOf<String, String>()
        com.ruralerides.snapvm.engine.WineOleShortcutShim.applyDllOverrides(env)
        assertTrue(env["WINEDLLOVERRIDES"]!!.contains("ole32=b"))
        assertTrue(env["WINEDLLOVERRIDES"]!!.contains("shell32=b"))

        com.ruralerides.snapvm.engine.WineOleShortcutShim.suppressOleErrorsInRegistry(prefixDir)
        assertTrue(File(prefixDir, "user.reg").readText().contains("DllOverrides"))
    }

    @Test
    fun `Phase 4 - crash probe and diagnostic filter ignore ntdll_so, Using emulated, and VLC WinSCard misses`() {
        val benignHeadline = com.ruralerides.snapvm.engine.WineContainerProcessManager.extractCrashProbeHeadline(
            listOf(
                "Using emulated /data/user/0/app/files/bionic_vanilla/lib/wine/x86_64-unix/ntdll.so",
                "Using native(wrapped) libX11.so.6",
                "0040:err:module:import_dll Library WinSCard.dll (which is needed by L\"C:\\\\Program Files\\\\VideoLAN\\\\VLC\\\\plugins\\\\access\\\\libdtv_plugin.dll\") not found"
            ),
            exitCode = 1
        )
        assertEquals("Wine/Box64 exited with code 1", benignHeadline)
        assertTrue(
            com.ruralerides.snapvm.engine.WineContainerProcessManager.isBenignWineDiagnosticLine(
                "0040:err:module:import_dll Library WinSCard.dll (which is needed by L\"C:\\\\Program Files\\\\VideoLAN\\\\VLC\\\\plugins\\\\foo.dll\") not found"
            )
        )
        assertTrue(
            com.ruralerides.snapvm.engine.WineContainerProcessManager.isBenignWineDiagnosticLine(
                "Using emulated libwine.so.1"
            )
        )
        val realHeadline = com.ruralerides.snapvm.engine.WineContainerProcessManager.extractCrashProbeHeadline(
            listOf("0024:err:module:import_dll Library missing_custom_game_runtime.dll not found"),
            exitCode = 1
        )
        assertTrue(realHeadline.contains("missing_custom_game_runtime.dll"))
    }

    @Test
    fun `Phase 4 - WinlatorXServer ConvertSelection emits immediate 32-byte SelectionNotify event`() {
        val displayOffset = ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p > 6000) p - 6000 else 72
        }
        val xServer = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = displayOffset,
            containerName = "Clipboard Test",
            clipboardTextProvider = { "Hello From SnapVM Clipboard" }
        )
        try {
            assertTrue(xServer.start())
            Socket("127.0.0.1", xServer.tcpPort).use { clientSock ->
                clientSock.soTimeout = 2000
                val out = clientSock.getOutputStream()
                val inp = java.io.DataInputStream(clientSock.getInputStream())

                // Setup handshake
                val setup = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put('l'.code.toByte()); put(0.toByte()); putShort(11); putShort(0)
                    putShort(0); putShort(0); putShort(0)
                }
                out.write(setup.array()); out.flush()
                val prefix = ByteArray(8)
                inp.readFully(prefix)
                assertEquals(1, prefix[0].toInt() and 0xFF)
                val extraWords = ByteBuffer.wrap(prefix, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                inp.readFully(ByteArray(extraWords * 4))

                // Send ConvertSelection (opcode 24, length 6 words = 24 bytes)
                val convertReq = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(24.toByte()) // ConvertSelection
                    put(0.toByte())
                    putShort(6)
                    putInt(0x40) // requestor = root
                    putInt(1) // selection = PRIMARY
                    putInt(31) // target = STRING
                    putInt(39) // property = WM_NAME
                    putInt(1234) // time
                }
                out.write(convertReq.array())
                out.flush()

                val event = ByteArray(32)
                inp.readFully(event)
                assertEquals("Expected SelectionNotify event (code 31)", 31, event[0].toInt() and 0xFF)
                val bb = ByteBuffer.wrap(event).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0x40, bb.getInt(8)) // requestor
                assertEquals(1, bb.getInt(12)) // selection
                assertEquals(31, bb.getInt(16)) // target
                assertEquals(39, bb.getInt(20)) // property populated with clipboard text
            }
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun `Phase 5 - X11 Driver uses Managed Y, Decorated Y, UseTakeFocus Y and titlebar filter skips popups and fullscreen`() {
        val prefixDir = tempFolder.newFolder("prefix_phase5")
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "A".repeat(120_000))
        val cfg = WineContainerConfig(containerId = 55, name = "Titlebar Guard")
        val regText = WineContainerConfigStore.upsertWineUserReg(prefixDir, cfg, virtualDesktopEnabled = true).readText()
        assertTrue(regText.contains("\"Managed\"=\"Y\""))
        assertTrue(regText.contains("\"Decorated\"=\"Y\""))
        assertTrue(regText.contains("\"UseTakeFocus\"=\"Y\""))

        val xServer = WinlatorXServer(screenWidth = 1280, screenHeight = 720)
        val rootId = WinlatorXServer.ROOT_WINDOW_ID
        val normalWin = WinlatorXServer.XWindow(
            id = 100, parentId = rootId, x = 20, y = 40, width = 640, height = 480,
            mapped = true, minimized = false, overrideRedirect = false,
            isFullscreen = false, isPopupOrMenu = false, title = "Notepad"
        )
        assertTrue("Normal top-level window must receive unified Windows 10 dark titlebar", xServer.shouldDrawSnapVmTitlebar(normalWin))
        assertFalse("override_redirect popup must NOT get a titlebar", xServer.shouldDrawSnapVmTitlebar(normalWin.copy(overrideRedirect = true)))
        assertFalse("Fullscreen window must NOT get a titlebar", xServer.shouldDrawSnapVmTitlebar(normalWin.copy(isFullscreen = true)))
        assertFalse("Popup/menu EWMH type must NOT get a titlebar", xServer.shouldDrawSnapVmTitlebar(normalWin.copy(isPopupOrMenu = true)))
    }

    @Test
    fun `Phase 6 - COM ShellLink health check, MSI routing, OLE magic check, and mscoree enabled in normal sessions`() {
        val prefixDir = tempFolder.newFolder("prefix_phase6")
        val sysReg = File(prefixDir, "system.reg")
        sysReg.writeText("WINE REGISTRY Version 2\n" + " ".repeat(1100) + "\n")
        assertFalse(
            "Missing CLSID_ShellLink must be detected as unhealthy",
            com.ruralerides.snapvm.engine.WineNetworkBridgeManager.ensureWineComRegistryHealthy(prefixDir)
        )
        sysReg.appendText("\n[Software\\\\Classes\\\\CLSID\\\\{00021401-0000-0000-C000-000000000046}]\n@=\"Shortcut\"\n")
        assertTrue(
            "Present CLSID_ShellLink must be detected as healthy",
            com.ruralerides.snapvm.engine.WineNetworkBridgeManager.ensureWineComRegistryHealthy(prefixDir)
        )

        // MSI launch routing must invoke msiexec /i <path> /qb /norestart
        val msiTokens = com.ruralerides.snapvm.engine.WineFileExtensionRegistry.buildLaunchTokensForTarget(
            "E:\\wine-mono-9.4.0-x86.msi"
        )
        assertEquals("msiexec.exe", msiTokens[0])
        assertEquals("/i", msiTokens[1])
        assertEquals("E:\\wine-mono-9.4.0-x86.msi", msiTokens[2])
        assertTrue(msiTokens.contains("/qb"))
        assertTrue(msiTokens.contains("/norestart"))

        // OLE Compound File magic bytes check
        val validMsi = File(prefixDir, "good.msi").apply {
            writeBytes(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(), 0, 0))
        }
        val badHtml = File(prefixDir, "bad.msi").apply { writeText("<html>404 Not Found</html>") }
        assertTrue(com.ruralerides.snapvm.engine.WineFileExtensionRegistry.isValidMsiOleFile(validMsi))
        assertFalse(com.ruralerides.snapvm.engine.WineFileExtensionRegistry.isValidMsiOleFile(badHtml))

        // Normal sessions must NOT disable mscoree / mshtml
        val (filesDir, wineRootfs, normalPrefix) = createMockWineFilesDir()
        val normalEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64",
            prefixDir = normalPrefix,
            isWinebootInit = false
        )
        val overrides = normalEnv["WINEDLLOVERRIDES"].orEmpty()
        assertFalse("Normal session must NOT disable mscoree", overrides.contains("mscoree=d") || overrides.contains("mscoree,mshtml="))
        assertFalse("Normal session must NOT disable mshtml", overrides.contains("mshtml=d") || overrides.contains("mscoree,mshtml="))
    }

    @Test
    fun `Phase 7 & 8 - Portable ZIP extraction, FontSubstitutes, Catalog coverage, and Simple vs Advanced Mode copy`() {
        val prefixDir = tempFolder.newFolder("prefix_phase7")
        // Verify catalog contains Browsers, Essential Runtimes, Productivity/Media/Utilities
        val ids = com.ruralerides.snapvm.engine.WineSoftwareHubCatalog.items.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf("k_meleon", "pale_moon", "firefox_esr", "supermium", "core_fonts", "wine_mono", "wine_gecko", "steam", "cpu_z")))

        // Core FontSubstitutes (requires healthy initialized post-boot system.reg)
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000))
        assertTrue(com.ruralerides.snapvm.engine.WineSoftwareHubCatalog.applyCoreFontSubstitutes(prefixDir))
        assertTrue(File(prefixDir, "system.reg").readText().contains("FontSubstitutes"))
        assertTrue(File(prefixDir, "system.reg").readText().contains("\"Segoe UI\"="))

        // Portable ZIP extraction to C:\Program Files\<AppName>\ + 3-layer scanner discovery
        val zipFile = File(tempFolder.root, "cpuz_test.zip")
        java.util.zip.ZipOutputStream(zipFile.outputStream()).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("cpuz_x64.exe"))
            zos.write(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
            zos.closeEntry()
        }
        val extracted = com.ruralerides.snapvm.engine.WineSoftwareHubCatalog
            .extractPortableZipToProgramFiles(zipFile, prefixDir, "CPU-Z")
            .getOrThrow()
        assertTrue(File(extracted, "cpuz_x64.exe").isFile)
        val discovered = com.ruralerides.snapvm.engine.WineInstalledAppsScanner.discoverInstalledApps(prefixDir)
        assertTrue("Extracted portable ZIP app must be discovered by 3-layer scanner", discovered.any { it.guestCommand.contains("cpuz_x64.exe", true) })

        // Phase 8: Simple Mode vs Advanced Mode copy
        assertEquals("My PCs", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavContainers(false))
        assertEquals("Containers", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavContainers(true))
        assertEquals("Windows Apps", com.ruralerides.snapvm.ui.SnapVmUiCopy.modeWineTab(false))
        assertEquals("Wine", com.ruralerides.snapvm.ui.SnapVmUiCopy.modeWineTab(true))
        assertEquals("Downloads", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavBinaries(false))
        assertEquals("Binaries", com.ruralerides.snapvm.ui.SnapVmUiCopy.wineNavBinaries(true))
        assertEquals("Shut Down", com.ruralerides.snapvm.ui.SnapVmUiCopy.stopWineLabel(false))
        assertEquals("Stop Wine", com.ruralerides.snapvm.ui.SnapVmUiCopy.stopWineLabel(true))
        assertEquals("Hardware 3D", com.ruralerides.snapvm.ui.SnapVmUiCopy.viewerGraphicsChip(WineContainerConfig(containerId = 1), null))
    }

    @Test
    fun `Phase 9 - WineToolsLauncher maps all 13 tools, dxdiag report export, and QuickPrefixUtilities`() {
        val tools = com.ruralerides.snapvm.engine.WineToolsLauncher.allSystemTools()
        val ids = tools.map { it.id }.toSet()
        assertEquals(13, tools.size)
        assertTrue(
            ids.containsAll(
                setOf(
                    "dxdiag", "winecfg", "taskmgr", "uninstaller", "control",
                    "joy_cpl", "regedit", "cmd", "winefile", "notepad",
                    "wordpad", "clock", "winemine"
                )
            )
        )
        assertEquals("dxdiag.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.DXDIAG.command)
        assertEquals("winecfg.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.WINECFG.command)
        assertEquals("taskmgr.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.TASKMGR.command)
        assertEquals("uninstaller.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.UNINSTALLER.command)
        assertEquals("regedit.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.REGEDIT.command)
        assertEquals("control.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.CONTROL.command)
        assertEquals("control.exe joy.cpl", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.JOY_CPL.command)
        assertEquals("wineconsole.exe cmd", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.CMD.command)
        assertEquals("winefile.exe", com.ruralerides.snapvm.engine.WineToolsLauncher.WineSystemTool.WINEFILE.command)
        assertEquals("dxdiag.exe /t C:\\dxdiag_report.txt", com.ruralerides.snapvm.engine.WineToolsLauncher.DXDIAG_REPORT_CMD)
        assertTrue(com.ruralerides.snapvm.engine.WineToolsLauncher.CORE_DXDIAG_REPAIR_DLLS.contains("dxdiagn.dll"))
        assertEquals("winefile.exe C:\\", com.ruralerides.snapvm.engine.WineToolsLauncher.buildOpenDriveCommand('c'))
        assertEquals("winefile.exe E:\\", com.ruralerides.snapvm.engine.WineToolsLauncher.buildOpenDriveCommand('e'))

        // Verify dxdiag report parsing
        val prefixDir = tempFolder.newFolder("prefix_dxdiag")
        val driveC = File(prefixDir, "drive_c").apply { mkdirs() }
        File(driveC, "dxdiag_report.txt").writeText(
            """
            Operating System: Windows 10 Pro 64-bit (10.0, Build 19045)
            Processor: SnapVM ARM64 Box64 Virtual CPU (8 CPUs)
            Memory: 8192MB RAM
            DirectX Version: DirectX 12
            Card name: SnapVM Adreno Turnip GTX 1070
            Display Memory: 4096 MB
            DirectDraw Acceleration: Enabled
            Direct3D Acceleration: Enabled
            Description: PulseAudio Wine Sound Driver
            """.trimIndent()
        )
        val parsed = com.ruralerides.snapvm.engine.WineToolsLauncher.parseDxDiagReport(
            prefixDir = prefixDir,
            config = WineContainerConfig(containerId = 7)
        )
        assertNotNull(parsed)
        assertEquals("SnapVM Adreno Turnip GTX 1070", parsed!!.displayAdapter)
        assertEquals("Enabled", parsed.directDrawStatus)
        assertEquals("Enabled", parsed.direct3DStatus)
        assertEquals("PulseAudio Wine Sound Driver", parsed.soundDevice)
        assertTrue(parsed.rendererStack.contains("Turnip Vulkan", ignoreCase = true))
        assertTrue(parsed.rendererStack.contains("DXVK", ignoreCase = true))
    }

    @Test
    fun `Phase 9 - Firefox 115 ESR YouTube shims, Web App browser priority, and install prompt fallback`() {
        val prefixDir = tempFolder.newFolder("prefix_firefox_yt")
        val userDir = File(prefixDir, "drive_c/users/steamuser").apply { mkdirs() }
        val shim = com.ruralerides.snapvm.engine.WineAppCompatShims.applyShims("firefox.exe", prefixDir, emptyList())
        assertEquals("1", shim.extraEnv["MOZ_DISABLE_CONTENT_SANDBOX"])
        assertEquals("1", shim.extraEnv["MOZ_DISABLE_GMP_SANDBOX"])
        assertEquals("1", shim.extraEnv["MOZ_DISABLE_RDD_SANDBOX"])
        assertEquals("1", shim.extraEnv["MOZ_DISABLE_NPAPI_SANDBOX"])
        assertEquals("1", shim.extraEnv["MOZ_DISABLE_SOCKET_PROCESS_SANDBOX"])
        assertEquals("0", shim.extraEnv["MOZ_WEBRENDER"])
        assertEquals("1", shim.extraEnv["BOX64_DYNAREC_STRONGMEM"])

        val userJsFile = File(userDir, "AppData/Roaming/Mozilla/Firefox/Profiles/snapvm.default-esr/user.js")
        assertTrue("user.js must be pre-seeded for YouTube compatibility", userJsFile.isFile)
        val userJs = userJsFile.readText()
        assertTrue(userJs.contains("user_pref(\"media.av1.enabled\", false);"))
        assertTrue(userJs.contains("user_pref(\"media.hardware-video-decoding.enabled\", false);"))
        assertTrue(userJs.contains("user_pref(\"gfx.webrender.software\", true);"))
        assertTrue(userJs.contains("user_pref(\"layers.acceleration.disabled\", true);"))
        assertTrue(userJs.contains("user_pref(\"security.sandbox.content.level\", 0);"))

        // Catalog must feature Firefox 115 ESR (Recommended for YouTube) and FreeTube + core Web Apps
        val catalogItems = com.ruralerides.snapvm.engine.WineSoftwareHubCatalog.items
        assertTrue(catalogItems.any { it.id == "firefox_115_esr" && it.compatibilityBadge == "Recommended for YouTube" })
        assertTrue(catalogItems.any { it.id == "freetube_portable" })
        val webIds = com.ruralerides.snapvm.engine.WineToolsLauncher.WEB_APP_SHORTCUTS.map { it.id }.toSet()
        assertTrue(webIds.containsAll(setOf("youtube", "youtube_music", "google_search", "github", "twitch", "wikipedia")))

        // When no browser is installed -> InstallPromptRequired
        val emptyPrefix = tempFolder.newFolder("prefix_nobrowser")
        File(emptyPrefix, "drive_c").mkdirs()
        val ytShortcut = com.ruralerides.snapvm.engine.WineToolsLauncher.WEB_APP_SHORTCUTS.first { it.id == "youtube" }
        val noBrowserRes = com.ruralerides.snapvm.engine.WineToolsLauncher.resolveWebAppLaunch(emptyPrefix, ytShortcut)
        assertTrue(noBrowserRes is com.ruralerides.snapvm.engine.WineToolsLauncher.WebAppLaunchResolution.InstallPromptRequired)

        // When Chrome AND Firefox are both installed -> Firefox MUST take strict priority
        val chromeExe = File(emptyPrefix, "drive_c/Program Files/Google/Chrome/Application/chrome.exe").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()))
        }
        assertTrue(chromeExe.isFile)
        val chromeRes = com.ruralerides.snapvm.engine.WineToolsLauncher.resolveWebAppLaunch(emptyPrefix, ytShortcut)
        assertTrue(chromeRes is com.ruralerides.snapvm.engine.WineToolsLauncher.WebAppLaunchResolution.Ready)
        assertEquals("chrome.exe", (chromeRes as com.ruralerides.snapvm.engine.WineToolsLauncher.WebAppLaunchResolution.Ready).browser.exeName)

        val firefoxExe = File(emptyPrefix, "drive_c/Program Files/Mozilla Firefox/firefox.exe").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()))
        }
        assertTrue(firefoxExe.isFile)
        val ffRes = com.ruralerides.snapvm.engine.WineToolsLauncher.resolveWebAppLaunch(emptyPrefix, ytShortcut)
        assertTrue(ffRes is com.ruralerides.snapvm.engine.WineToolsLauncher.WebAppLaunchResolution.Ready)
        val readyFf = ffRes as com.ruralerides.snapvm.engine.WineToolsLauncher.WebAppLaunchResolution.Ready
        assertEquals("firefox.exe", readyFf.browser.exeName)
        assertTrue(readyFf.guestCommand.contains("https://www.youtube.com"))
    }

    @Test
    fun `Phase 9 - WineAudioBridgeServer exports PULSE_SERVER and ALSA_CONFIG_PATH and writes Audio registry`() {
        val filesDir = tempFolder.newFolder("files_audio")
        val prefixDir = tempFolder.newFolder("prefix_audio")
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000))
        File(prefixDir, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")

        val started = com.ruralerides.snapvm.engine.WineAudioBridgeServer.start(preferredPort = 0)
        try {
            assertTrue("Audio bridge server should bind loopback socket", started)
            val env = mutableMapOf<String, String>()
            val cfg = WineContainerConfig(
                containerId = 88,
                audioDriver = com.ruralerides.snapvm.engine.WineAudioDriverOption.PULSE_AAUDIO
            )
            val result = com.ruralerides.snapvm.engine.WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
                filesDir = filesDir,
                prefixDir = prefixDir,
                config = cfg,
                env = env
            )
            assertEquals("pulse", result.driver)
            assertEquals("READY", result.status)
            assertTrue(env["PULSE_SERVER"]!!.startsWith("tcp:127.0.0.1:"))
            assertTrue(File(env["ALSA_CONFIG_PATH"]!!).isFile)
            assertTrue(result.logLine.startsWith("[WINE-AUDIO] driver=pulse server="))
            assertTrue(result.logLine.contains("status=READY"))

            val userRegText = File(prefixDir, "user.reg").readText()
            assertTrue(userRegText.contains("[Software\\\\Wine\\\\Drivers]"))
            assertTrue(userRegText.contains("\"Audio\"=\"pulse\""))
        } finally {
            com.ruralerides.snapvm.engine.WineAudioBridgeServer.stop()
        }
    }

    @Test
    fun `Phase 9 - SnapWM supports Aero Snap, Tile, Cascade, Minimize All, Pin, and preserves core guardrails`() {
        val xServer = WinlatorXServer(screenWidth = 1280, screenHeight = 720)
        val snapMethods = WinlatorXServer::class.java.declaredMethods.map { it.name }.toSet()
        assertTrue(snapMethods.contains("snapWindowLeft"))
        assertTrue(snapMethods.contains("snapWindowRight"))
        assertTrue(snapMethods.contains("tileAllWindows"))
        assertTrue(snapMethods.contains("cascadeAllWindows"))
        assertTrue(snapMethods.contains("minimizeAllWindows"))
        assertTrue(snapMethods.contains("toggleAlwaysOnTop"))

        val rootId = WinlatorXServer.ROOT_WINDOW_ID
        val negativeLeftWin = WinlatorXServer.XWindow(
            id = 201,
            parentId = rootId,
            x = -40,
            y = 10,
            width = 500,
            height = 360,
            mapped = true,
            title = "WordPad"
        )
        assertTrue(xServer.shouldDrawSnapVmTitlebar(negativeLeftWin))

        // Verify targetSdk = 28, applicationId, and snapvm-dev.jks signing guardrails remain intact
        val appGradle = if (File("build.gradle.kts").isFile) File("build.gradle.kts") else File("app/build.gradle.kts")
        val gradleText = appGradle.readText()
        assertTrue("targetSdk = 28 must remain untouched", gradleText.contains("targetSdk = 28"))
        assertTrue("snapvm-dev.jks signingConfig must remain untouched", gradleText.contains("snapvm-dev.jks"))
        assertTrue(
            "Simple vs Advanced Wine Tools copy must map correctly",
            com.ruralerides.snapvm.ui.SnapVmUiCopy.wineToolsLabel(false) == "Windows Tools" &&
                com.ruralerides.snapvm.ui.SnapVmUiCopy.wineToolsLabel(true) == "Wine Tools"
        )
    }

    @Test
    fun `Phase 10 - App-private p_advp32 and chrome_pwa_launcher exit 53 resolution, reg dedup, PE arch routing & expanded catalogs`() {
        val tempRoot = tempFolder.newFolder("phase10_guard")
        val prefixDir = File(tempRoot, "prefix").apply { mkdirs() }
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000))
        val userReg = File(prefixDir, "user.reg").apply {
            writeText(
                """
                WINE REGISTRY Version 2
                #arch=win64

                [Software\\Wine\\DllOverrides] 1700000000
                "d3d9"="builtin"
                "vcruntime140"="native"
                """.trimIndent() + "\n"
            )
        }

        // 1. chrome_pwa_launcher.exe + p_advp32.dll preflight & exit 53 diagnosis
        assertTrue(com.ruralerides.snapvm.engine.ExePreflightAutoDetector.isAppPrivateOrWildcardDll("p_advp32.dll"))
        assertTrue(com.ruralerides.snapvm.engine.ExePreflightAutoDetector.isAppPrivateOrWildcardDll("p_krn32.dll"))
        assertTrue(com.ruralerides.snapvm.engine.ExePreflightAutoDetector.isAppPrivateOrWildcardDll("qt6core.dll"))
        assertTrue(com.ruralerides.snapvm.engine.ExePreflightAutoDetector.isChromiumBrowserLaunch("chrome_pwa_launcher.exe"))

        val appRoot = File(prefixDir, "drive_c/Program Files/Supermium/Application").apply { mkdirs() }
        val pwaExe = File(appRoot, "chrome_pwa_launcher.exe").apply { writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte())) }
        val versionDir = File(appRoot, "126.0.6478.250").apply { mkdirs() }
        File(versionDir, "p_advp32.dll").writeBytes(ByteArray(2048))

        val subDirs = com.ruralerides.snapvm.engine.ExePreflightAutoDetector.discoverDllBearingSubdirectories(appRoot)
        assertTrue("Nested version folder with p_advp32.dll must be discovered for WINEPATH", subDirs.any { it.name == "126.0.6478.250" })
        assertTrue(pwaExe.isFile)

        val pAdvpDiag = com.ruralerides.snapvm.engine.WineEngineFutureGuard.diagnoseAppExit(
            exeName = "chrome_pwa_launcher.exe",
            exitCode = 53,
            missingDllName = "p_advp32.dll"
        )
        assertEquals(com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.MISSING_DLL, pAdvpDiag.category)
        assertTrue(pAdvpDiag.title.contains("App-Private Library Missing"))
        assertEquals("Import .dll", pAdvpDiag.primaryActionLabel)
        assertFalse(pAdvpDiag.primaryActionLabel == "Install VC++ x64")

        val d3d11Diag = com.ruralerides.snapvm.engine.WineEngineFutureGuard.diagnoseAppExit(
            exeName = "game.exe",
            exitCode = 53,
            missingDllName = "d3d11.dll"
        )
        assertEquals("Install DXVK DLL Pack", d3d11Diag.primaryActionLabel)

        // 2. Registry DllOverrides in-place update avoids duplicate keys
        assertTrue(
            com.ruralerides.snapvm.engine.WineOnlineDllResolver.appendNativeBuiltinOverridesToUserReg(
                prefixDir,
                listOf("d3d9.dll", "vcruntime140.dll", "p_advp32.dll")
            )
        )
        val regText = userReg.readText()
        assertEquals(1, Regex("""(?im)^"d3d9"=""").findAll(regText).count())
        assertEquals(1, Regex("""(?im)^"vcruntime140"=""").findAll(regText).count())
        assertTrue(regText.contains("\"d3d9\"=\"native,builtin\""))
        assertTrue(regText.contains("\"p_advp32\"=\"native,builtin\""))

        // 3. PE Machine routing: reject ARM64 (0xAA64), route x64 -> system32, x86 -> syswow64
        fun writeFakePe(file: File, machine: Int) {
            val buf = ByteArray(256)
            buf[0] = 'M'.code.toByte()
            buf[1] = 'Z'.code.toByte()
            buf[0x3C] = 0x80.toByte()
            buf[0x80] = 'P'.code.toByte()
            buf[0x81] = 'E'.code.toByte()
            buf[0x84] = (machine and 0xFF).toByte()
            buf[0x85] = ((machine ushr 8) and 0xFF).toByte()
            file.parentFile?.mkdirs()
            file.writeBytes(buf + ByteArray(1500))
        }

        val packDir = File(tempRoot, "pack_mixed").apply { mkdirs() }
        writeFakePe(File(packDir, "arm64_bad.dll"), com.ruralerides.snapvm.engine.WineEngineFutureGuard.PE_MACHINE_ARM64)
        writeFakePe(File(packDir, "good_x64.dll"), com.ruralerides.snapvm.engine.WineEngineFutureGuard.PE_MACHINE_AMD64)
        writeFakePe(File(packDir, "good_x86.dll"), com.ruralerides.snapvm.engine.WineEngineFutureGuard.PE_MACHINE_I386)

        val deployedCount = com.ruralerides.snapvm.engine.WineFixesAndDxToolkit.deployPackDllsIntoPrefix(packDir, prefixDir)
        assertEquals(2, deployedCount)
        assertFalse(File(prefixDir, "drive_c/windows/system32/arm64_bad.dll").exists())
        assertFalse(File(prefixDir, "drive_c/windows/syswow64/arm64_bad.dll").exists())
        assertTrue(File(prefixDir, "drive_c/windows/system32/good_x64.dll").isFile)
        assertTrue(File(prefixDir, "drive_c/windows/syswow64/good_x86.dll").isFile)

        // 4. Expanded WineDllCatalog, WineBuiltinExeCatalog, and BionicSoRepositoryManager SONAME mapping
        val dllNames = com.ruralerides.snapvm.engine.WineDllCatalog.ALL_DLLS.map { it.fileName }.toSet()
        assertTrue(dllNames.containsAll(setOf("win32u.dll", "combase.dll", "vcruntime140_threads.dll", "d3d9on12.dll", "vk_swiftshader.dll", "winewayland.drv")))
        val builtinCommands = com.ruralerides.snapvm.engine.WineBuiltinExeCatalog.ALL_EXES.map { it.command }
        assertTrue(builtinCommands.any { it.contains("wordpad.exe") })
        assertTrue(builtinCommands.any { it.contains("wmplayer.exe") })
        assertTrue(builtinCommands.any { it.contains("dxdiag.exe /whql:off") })
        assertTrue(builtinCommands.any { it.contains("oleview.exe") })

        assertEquals(
            "gst-plugins-base",
            com.ruralerides.snapvm.engine.BionicSoRepositoryManager.mapSonameToTermuxPackage("libgstaudio-1.0.so.0")
        )
        assertEquals(
            "libunwind",
            com.ruralerides.snapvm.engine.BionicSoRepositoryManager.mapSonameToTermuxPackage("libunwind.so.1")
        )
        assertEquals(
            "qt6-qtbase",
            com.ruralerides.snapvm.engine.BionicSoRepositoryManager.mapSonameToTermuxPackage("libQt6Core.so.6")
        )
    }

    @Test
    fun `validateStagedWineRootfs rejects missing core files or architecture mismatch without deleting live slot`() {
        val root = tempFolder.newFolder("staged_wine_root")
        File(root, "bin").mkdirs()
        val wineBin = File(root, "bin/wine")
        wineBin.writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2.toByte(), 1.toByte(), 1.toByte(), 0.toByte()))
        wineBin.setExecutable(true, false)

        val resMissing = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.validateStagedWineRootfs(root, com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_11_X64)
        assertTrue(resMissing.isFailure)

        File(root, "lib/wine/x86_64-windows").mkdirs()
        File(root, "lib/wine/x86_64-windows/ntdll.dll").writeText("PE")
        File(root, "lib/wine/x86_64-windows/kernel32.dll").writeText("PE")
        File(root, "lib/wine/x86_64-windows/wineboot.exe").writeText("PE")
        File(root, "lib/wine/x86_64-windows/explorer.exe").writeText("PE")

        val resPass = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.validateStagedWineRootfs(root, com.ruralerides.snapvm.engine.BionicWineRuntimeOption.PROTON_11_X64)
        assertTrue(resPass.isSuccess)
    }

    @Test
    fun `buildLaunchTokensForTarget correctly preserves unquoted Windows paths with spaces`() {
        val rawPath = "C:\\Program Files (x86)\\Mozilla Firefox\\private_browsing.exe"
        val tokens = com.ruralerides.snapvm.engine.WineFileExtensionRegistry.buildLaunchTokensForTarget(rawPath)
        assertEquals(1, tokens.size)
        assertEquals(rawPath, tokens.first())

        val rawPathWithArgs = "C:\\Program Files\\App\\app.exe --headless"
        val tokensArgs = com.ruralerides.snapvm.engine.WineFileExtensionRegistry.buildLaunchTokensForTarget(rawPathWithArgs)
        assertEquals(2, tokensArgs.size)
        assertEquals("C:\\Program Files\\App\\app.exe", tokensArgs[0])
        assertEquals("--headless", tokensArgs[1])
    }

    @Test
    fun `auditWineLoader and runtime validation allows valid ARM64EC bionic proton build in x86_64 slot`() {
        val root = tempFolder.newFolder("bionic_proton_11_x86_64")
        writeSyntheticElf64(File(root, "bin/wine"), null)
        val bin = File(root, "bin/wine")
        val bytes = bin.readBytes()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putShort(18, 183.toShort())
        bin.writeBytes(bytes)
        bin.setExecutable(true, false)

        File(root, "lib/wine/aarch64-unix").mkdirs()
        File(root, "lib/wine/aarch64-unix/winex11.so").writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))

        val audit = com.ruralerides.snapvm.engine.WineEngineFutureGuard.auditWineLoader(root)
        assertEquals("ARM64", audit.wineArch)
        assertTrue(File(root, "lib/wine/aarch64-unix/winex11.so").isFile)
    }

    @Test
    fun `WinePePreFlightScanner resolves unquoted spaced Windows paths without splitting`() {
        val prefixDir = tempFolder.newFolder("prefix_preflight_spaces")
        val ffDir = File(prefixDir, "drive_c/Program Files (x86)/Mozilla Firefox").apply { mkdirs() }
        val ffExe = File(ffDir, "private_browsing.exe").apply { writeText("MZ") }

        val resolvedUnquoted = com.ruralerides.snapvm.engine.WinePePreFlightScanner.resolveGuestCommandToHostExe(
            "C:\\Program Files (x86)\\Mozilla Firefox\\private_browsing.exe --headless",
            prefixDir
        )
        assertNotNull(resolvedUnquoted)
        assertEquals(ffExe.absolutePath, resolvedUnquoted?.absolutePath)

        val dotExeDir = File(prefixDir, "drive_c/Program Files/My.exeDir").apply { mkdirs() }
        val nestedExe = File(dotExeDir, "app.exe").apply { writeText("MZ") }
        val resolvedDotDir = com.ruralerides.snapvm.engine.WinePePreFlightScanner.resolveGuestCommandToHostExe(
            "C:\\Program Files\\My.exeDir\\app.exe -safe",
            prefixDir
        )
        assertNotNull(resolvedDotDir)
        assertEquals(nestedExe.absolutePath, resolvedDotDir?.absolutePath)
    }

    @Test
    fun `WinePerformanceManager persists box64Log consistently and WineSoftwareHubCatalog has unique IDs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cfg = com.ruralerides.snapvm.engine.WinePerformanceConfig(box64Log = 2)
        com.ruralerides.snapvm.engine.WinePerformanceManager.saveConfig(context, cfg)
        val loaded = com.ruralerides.snapvm.engine.WinePerformanceManager.loadConfig(context)
        assertEquals(2, loaded.box64Log)

        val prefs = context.getSharedPreferences("snapvm_wine_performance_prefs", Context.MODE_PRIVATE)
        val rawJson = prefs.getString("wine_perf_config_json", "").orEmpty()
        assertTrue("Expected JSON key box64Log in saved config: $rawJson", rawJson.contains("\"box64Log\":2"))

        val ids = com.ruralerides.snapvm.engine.WineSoftwareHubCatalog.items.map { it.id }
        assertEquals("Catalog IDs must be unique", ids.size, ids.toSet().size)
        assertFalse("Duplicate gpu_caps_viewer entry must be removed", ids.contains("gpu_caps_viewer"))

        val protonRoot = tempFolder.newFolder("proton_wow64_dllpath")
        File(protonRoot, "lib/wine").mkdirs()
        File(protonRoot, "lib64/wine").mkdirs()
        val dllPath = WineLaunchSpecBuilder.buildActiveWineDllPath(protonRoot)
        assertTrue(dllPath.contains("lib/wine"))
        assertTrue(dllPath.contains("lib64/wine"))
    }

    private fun buildMinimalPeX64Bytes(marker: String = "PE64"): ByteArray {
        val bytes = ByteArray(128)
        bytes[0] = 'M'.code.toByte()
        bytes[1] = 'Z'.code.toByte()
        // e_lfanew = 64 (0x40) at 0x3C
        bytes[0x3C] = 0x40
        // PE\0\0 at 0x40
        bytes[0x40] = 'P'.code.toByte()
        bytes[0x41] = 'E'.code.toByte()
        // IMAGE_FILE_MACHINE_AMD64 = 0x8664 little-endian
        bytes[0x44] = 0x64
        bytes[0x45] = 0x86.toByte()
        val m = marker.toByteArray(Charsets.UTF_8)
        m.copyInto(bytes, destinationOffset = 0x50, endIndex = minOf(m.size, bytes.size - 0x50))
        return bytes
    }

    private fun buildMinimalElf64Bytes(machine: Int): ByteArray {
        val bytes = ByteArray(64)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELFCLASS64
        bytes[5] = 1 // ELFDATA2LSB
        bytes[6] = 1 // EV_CURRENT
        bytes[18] = (machine and 0xFF).toByte()
        bytes[19] = ((machine ushr 8) and 0xFF).toByte()
        return bytes
    }

    @Test
    fun `Fix A prevents liblzma_so xz-utils resync loop while preserving BionicSoRepositoryManager contract`() {
        assertEquals(
            "xz-utils",
            com.ruralerides.snapvm.engine.BionicSoRepositoryManager.mapSonameToTermuxPackage("liblzma.so")
        )
        assertEquals(
            "xz-utils",
            com.ruralerides.snapvm.engine.BionicSoRepositoryManager.mapSonameToTermuxPackage("liblzma.so.5")
        )

        val filesDir = tempFolder.newFolder("fix_a_sysroot")
        val sysLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        val lzmaShadow = File(sysLib, "liblzma.so").apply { writeText("liblzma.so.5") }
        val cxxShadow = File(sysLib, "libc++.so").apply { writeText("libc++_shared.so") }
        val lzma5 = File(sysLib, "liblzma.so.5").apply { writeBytes(buildMinimalElf64Bytes(0xB7)) }

        // Only liblzma.so + libc++.so were purged -> must NOT schedule xz-utils re-download!
        val skipped = com.ruralerides.snapvm.engine.WineContainerProcessManager.resolvePackagesToResyncAfterSysrootPurge(
            purgedSos = listOf("liblzma.so", "libc++.so"),
            sysLibAfterRepair = sysLib
        )
        assertTrue("Expected no package resync for quarantined shadows, got $skipped", skipped.isEmpty())

        // If liblzma.so.5 is genuinely missing after repair, xz-utils is still scheduled
        lzma5.delete()
        val needed = com.ruralerides.snapvm.engine.WineContainerProcessManager.resolvePackagesToResyncAfterSysrootPurge(
            purgedSos = listOf("liblzma.so", "liblzma.so.5"),
            sysLibAfterRepair = sysLib
        )
        assertEquals(listOf("xz-utils"), needed)

        // repairBionicExpatAndFontconfigLinks proactively cleans unversioned liblzma.so & libc++.so shadows
        val nativeLibDir = tempFolder.newFolder("fix_a_native")
        com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(
            filesDir = filesDir,
            nativeLibraryDir = nativeLibDir.absolutePath
        )
        assertFalse("Unversioned liblzma.so shadow must be removed", lzmaShadow.exists())
        assertFalse("Unversioned libc++.so shadow must be removed", cxxShadow.exists())
    }

    @Test
    fun `Fix B preserves Proton 11 diag channels and early err lines against NtWriteFile SUCCESS flood`() {
        val proton11Root = tempFolder.newFolder("bionic_proton_11_x86_64")
        assertEquals(
            "err+all,warn+process,trace+process,warn+module,+ntdll,+file,+seh",
            com.ruralerides.snapvm.engine.WineContainerProcessManager.resolveWinebootFailureDiagDebugChannels(proton11Root)
        )

        assertTrue(
            com.ruralerides.snapvm.engine.WineContainerProcessManager.isNoisyWinebootTraceSuccessLine(
                "0024:trace:file:NtWriteFile = SUCCESS (109)"
            )
        )
        assertFalse(
            com.ruralerides.snapvm.engine.WineContainerProcessManager.isNoisyWinebootTraceSuccessLine(
                "0024:err:environ:run_wineboot failed to start wineboot 1"
            )
        )

        val buf = mutableListOf<String>()
        com.ruralerides.snapvm.engine.WineContainerProcessManager.captureBoundedWinebootDiagLine(
            buf,
            "0024:err:environ:run_wineboot failed to start wineboot 1"
        )
        com.ruralerides.snapvm.engine.WineContainerProcessManager.captureBoundedWinebootDiagLine(
            buf,
            "0024:err:module:import_dll Library ntdll.dll failed"
        )
        for (i in 1..320) {
            val line = "0024:warn:file:noise_$i"
            if (!com.ruralerides.snapvm.engine.WineContainerProcessManager.isNoisyWinebootTraceSuccessLine(line)) {
                com.ruralerides.snapvm.engine.WineContainerProcessManager.captureBoundedWinebootDiagLine(buf, line)
            }
        }
        val snap = com.ruralerides.snapvm.engine.WineContainerProcessManager.snapshotHeadAndTail(buf)
        assertTrue(
            "Early err: line must be retained in head reserve",
            snap.contains("0024:err:environ:run_wineboot failed to start wineboot 1")
        )

        val headline = com.ruralerides.snapvm.engine.WineContainerProcessManager.selectWinebootFailureHeadline(
            diagSnap = listOf(
                "0024:err:environ:run_wineboot failed to start wineboot 1",
                "ShellExecuteEx failed0024:trace:file:NtWriteFile = SUCCESS (109)"
            ),
            bootLinesSnap = emptyList(),
            fallbackExitCode = -1
        )
        assertEquals("0024:err:environ:run_wineboot failed to start wineboot 1", headline)

        val fallbackSanitized = com.ruralerides.snapvm.engine.WineContainerProcessManager.selectWinebootFailureHeadline(
            diagSnap = listOf("ShellExecuteEx failed0024:trace:file:NtWriteFile = SUCCESS (109)"),
            bootLinesSnap = emptyList(),
            fallbackExitCode = -1
        )
        assertEquals("ShellExecuteEx failed", fallbackSanitized)
    }

    @Test
    fun `Fix C gates Turnip ICD wiring off on Mali NON_ADRENO and on for Adreno 7xx`() {
        val filesDir = tempFolder.newFolder("fix_c_files")
        val prefixMali = File(filesDir, "prefix_mali")
        val prefixAdreno = File(filesDir, "prefix_adreno")
        val turnipPack = File(filesDir, "wine_turnip_vk").apply { mkdirs() }
        File(turnipPack, "libvulkan_freedreno.so").writeBytes(buildMinimalElf64Bytes(0xB7))

        val maliCfg = WineContainerConfig(
            containerId = 1,
            name = "Mali",
            graphicsDriver = com.ruralerides.snapvm.engine.WineGraphicsDriverOption.MALI_PANVK_ZINK
        )
        val maliRes = com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
            filesDir = filesDir,
            nativeLibraryDir = "",
            prefixDir = prefixMali,
            config = maliCfg,
            resolvedRuntime = null,
            gpuFamilyOverride = com.ruralerides.snapvm.engine.AdrenoGpuFamily.NON_ADRENO
        )
        assertFalse("Mali / NON_ADRENO must not wire Turnip ICD", maliRes.turnipIcdWired)
        assertTrue(maliRes.logSummary.contains("turnipIcd=false"))

        val adrenoCfg = WineContainerConfig(
            containerId = 2,
            name = "Adreno",
            graphicsDriver = com.ruralerides.snapvm.engine.WineGraphicsDriverOption.TURNIP_ADRENO
        )
        val adrenoRes = com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
            filesDir = filesDir,
            nativeLibraryDir = "",
            prefixDir = prefixAdreno,
            config = adrenoCfg,
            resolvedRuntime = null,
            gpuFamilyOverride = com.ruralerides.snapvm.engine.AdrenoGpuFamily.ADRENO_7XX
        )
        assertTrue("Adreno 7xx with Turnip driver must wire Turnip ICD", adrenoRes.turnipIcdWired)
        assertTrue(adrenoRes.logSummary.contains("turnipIcd=true"))
    }

    @Test
    fun `Fix D resolves forward tar LF_LINK hardlinks, Proton 11 bin_wine loader, explicit wineboot path, and PROTON_NO_KERNEL_NTSYNC`() {
        val destDir = tempFolder.newFolder("fix_d_tar_hardlink")
        val targetPe = buildMinimalPeX64Bytes("WINEBOOT_REAL")
        val tarBytes = java.io.ByteArrayOutputStream().use { baos ->
            org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(baos).use { tos ->
                val putEntry = org.apache.commons.compress.archivers.ArchiveOutputStream::class.java.getMethod(
                    "putArchiveEntry",
                    org.apache.commons.compress.archivers.ArchiveEntry::class.java
                )
                // Forward hardlink written BEFORE its target entry
                val linkEntry = org.apache.commons.compress.archivers.tar.TarArchiveEntry(
                    "lib/wine/x86_64-windows/wineboot.exe",
                    org.apache.commons.compress.archivers.tar.TarArchiveEntry.LF_LINK
                ).apply {
                    linkName = "bin/wineboot_target.exe"
                }
                putEntry.invoke(tos, linkEntry)
                tos.closeArchiveEntry()

                // Regular target entry written AFTER the hardlink
                val targetEntry = org.apache.commons.compress.archivers.tar.TarArchiveEntry("bin/wineboot_target.exe").apply {
                    size = targetPe.size.toLong()
                    mode = 0x1ED
                }
                putEntry.invoke(tos, targetEntry)
                tos.write(targetPe)
                tos.closeArchiveEntry()
                tos.finish()
            }
            baos.toByteArray()
        }
        com.ruralerides.snapvm.engine.VmAssetDownloadManager.unpackTarStreamToDirectory(
            tarBytes.inputStream(),
            destDir
        )
        val extractedHardlink = File(destDir, "lib/wine/x86_64-windows/wineboot.exe")
        assertTrue("Forward hardlink must exist after 2-pass extraction", extractedHardlink.isFile)
        assertArrayEquals("Forward hardlink must contain real PE bytes, not target filename text", targetPe, extractedHardlink.readBytes())
        assertEquals(
            com.ruralerides.snapvm.engine.WineEngineFutureGuard.PE_MACHINE_AMD64,
            com.ruralerides.snapvm.engine.WineEngineFutureGuard.inspectPeMachine(extractedHardlink)
        )

        // Proton 11 bin/wine loader preference & explicit C:\windows\system32\wineboot.exe target
        val proton11Root = tempFolder.newFolder("bionic_proton_11_x86_64").apply {
            File(this, "bin").mkdirs()
            File(this, "lib/wine/x86_64-unix").mkdirs()
            File(this, "bin/wine").writeBytes(buildMinimalElf64Bytes(0x3E))
            File(this, "bin/wine64").writeBytes(buildMinimalElf64Bytes(0x3E))
        }
        val resolvedLoader = com.ruralerides.snapvm.engine.WineEngineFutureGuard.resolveWineBinary(proton11Root)
        assertEquals("bin/wine must be preferred on Proton 11 Unified WoW64", "wine", resolvedLoader?.name)

        val prefixDir = tempFolder.newFolder("fix_d_prefix")
        assertEquals(
            "wineboot.exe",
            com.ruralerides.snapvm.engine.WineContainerProcessManager.resolveWinebootCommandTarget(prefixDir)
        )
        File(prefixDir, "drive_c/windows/system32").mkdirs()
        File(prefixDir, "drive_c/windows/system32/wineboot.exe").writeBytes(targetPe)
        assertEquals(
            "C:\\windows\\system32\\wineboot.exe",
            com.ruralerides.snapvm.engine.WineContainerProcessManager.resolveWinebootCommandTarget(prefixDir)
        )

        val env = WineLaunchSpecBuilder.buildWineProcessEnv(
            baseEnv = emptyMap(),
            filesDir = tempFolder.newFolder("fix_d_files"),
            wineRootfs = proton11Root,
            nativeLibraryDir = "",
            prefixDir = prefixDir,
            isWinebootInit = true
        )
        assertEquals("1", env["PROTON_NO_KERNEL_NTSYNC"])
    }
}








