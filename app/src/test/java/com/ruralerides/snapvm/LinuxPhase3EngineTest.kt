package com.ruralerides.snapvm

import com.github.luben.zstd.ZstdOutputStream
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.linux.LinuxContainerRuntime
import com.ruralerides.snapvm.core.linux.LinuxDesktopPortalBridge
import com.ruralerides.snapvm.core.linux.OciImageLayerManager
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Unmocked Phase 3 Linux Container, OCI Overlay & Desktop Portal Verification Suite
 * (`LinuxPhase3EngineTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinuxPhase3EngineTest {

    private fun buildElfBytes(elfClass: Int, eMachine: Int): ByteArray {
        val data = ByteArray(64)
        data[0] = 0x7F
        data[1] = 'E'.code.toByte()
        data[2] = 'L'.code.toByte()
        data[3] = 'F'.code.toByte()
        data[4] = elfClass.toByte()
        data[5] = 1 // ELFDATA2LSB
        data[6] = 1
        data[18] = (eMachine and 0xFF).toByte()
        data[19] = ((eMachine ushr 8) and 0xFF).toByte()
        return data
    }

    private fun buildTarBytes(codec: String, builder: (TarArchiveOutputStream) -> Unit): ByteArray {
        val rawOut = ByteArrayOutputStream()
        val wrapped = when (codec) {
            "zst" -> ZstdOutputStream(rawOut)
            "gz" -> GzipCompressorOutputStream(rawOut)
            else -> rawOut
        }
        TarArchiveOutputStream(wrapped).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            builder(tar)
            tar.finish()
        }
        return rawOut.toByteArray()
    }

    private fun addTarFile(tar: TarArchiveOutputStream, name: String, content: ByteArray, mode: Int = 0b110_100_100) {
        val entry = TarArchiveEntry(name).apply {
            size = content.size.toLong()
            this.mode = mode
        }
        tar.putArchiveEntry(entry)
        tar.write(content)
        tar.closeArchiveEntry()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun materializeMultiLayerZstAndGzipOciImageWithWhiteoutsAndDeduplicatedContainers() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase3_oci_test").toFile()
        try {
            val storage = ContainerStorageManager(tmpRoot)
            val ociMgr = OciImageLayerManager(tmpRoot, storage)

            val layer1Bytes = buildTarBytes("zst") { tar ->
                addTarFile(tar, "bin/sh", "#!/bin/sh\n".toByteArray(), mode = 0b111_101_101)
                addTarFile(tar, "etc/old.cfg", "deprecated=1\n".toByteArray())
                addTarFile(tar, "etc/keep.cfg", "keep=1\n".toByteArray())
                addTarFile(tar, "var/cache/a.dat", "old_a".toByteArray())
                addTarFile(tar, "var/cache/b.dat", "old_b".toByteArray())
                addTarFile(
                    tar,
                    "usr/share/applications/geany.desktop",
                    "[Desktop Entry]\nType=Application\nName=Geany\nExec=/usr/bin/geany %F\nCategories=Development;\n".toByteArray()
                )
            }
            val layer2Bytes = buildTarBytes("gz") { tar ->
                addTarFile(tar, "etc/.wh.old.cfg", ByteArray(0))
                addTarFile(tar, "var/cache/.wh..wh..opq", ByteArray(0))
                addTarFile(tar, "var/cache/fresh.dat", "fresh_ok".toByteArray())
            }

            val result = ociMgr.materializeLayersToBaseImage(
                imageReference = "debian:trixie",
                displayName = "Debian 13 Trixie ARM64",
                layers = listOf(
                    OciImageLayerManager.OciLayerSpec(
                        inputStreamProvider = { ByteArrayInputStream(layer1Bytes) },
                        expectedSha256Digest = "sha256:${sha256Hex(layer1Bytes)}",
                        label = "base-zst"
                    ),
                    OciImageLayerManager.OciLayerSpec(
                        inputStreamProvider = { ByteArrayInputStream(layer2Bytes) },
                        expectedSha256Digest = "sha256:${sha256Hex(layer2Bytes)}",
                        label = "upper-gz"
                    )
                )
            )
            assertTrue("Expected OCI materialization to succeed: ${result.exceptionOrNull()}", result.isSuccess)
            val image = result.getOrThrow()
            assertEquals(2, image.layerCount)
            assertEquals(2, image.whiteoutsApplied)

            // Provision two containers sharing the exact same deduplicated read-only OCI base layer
            val ctrA = ociMgr.createContainerFromImage(image, "deb_work", "Debian Work")
            val ctrB = ociMgr.createContainerFromImage(image, "deb_dev", "Debian Dev")
            assertEquals(ctrA.baseLayerId, ctrB.baseLayerId)

            val mergedA = File(ctrA.mergedPath)
            assertFalse("File whiteout must remove etc/old.cfg", File(mergedA, "etc/old.cfg").exists())
            assertTrue("etc/keep.cfg must survive", File(mergedA, "etc/keep.cfg").isFile)
            assertFalse("Opaque whiteout must remove var/cache/a.dat", File(mergedA, "var/cache/a.dat").exists())
            assertTrue("Fresh file after opaque whiteout must exist", File(mergedA, "var/cache/fresh.dat").isFile)

            // Health check & auto-repair provisioned DNS + GTK Adwaita icon fallback inside upper/
            val health = ociMgr.inspectAndRepairContainer("deb_work", autoRepair = false)
            assertTrue(health.isHealthy)
            assertTrue(health.hasResolvConf)
            assertTrue(health.hasShellBinary)
            assertTrue(health.hasGtkIconFallback)
            assertEquals(1, health.discoveredDesktopAppsCount)
            assertTrue(File(ctrA.upperPath, "etc/resolv.conf").isFile)
            assertTrue(File(ctrA.upperPath, "etc/gtk-3.0/settings.ini").readText().contains("Adwaita"))

            // Clone and reset container cleanly
            storage.writeOverlayFile("deb_work", "root/notes.txt", "hello-clone".toByteArray())
            val cloned = ociMgr.cloneLinuxContainer("deb_work", "deb_clone", "Debian Clone")
            assertEquals("hello-clone", File(cloned.mergedPath, "root/notes.txt").readText())
            assertTrue(ociMgr.resetLinuxContainer("deb_clone"))
            assertFalse(File(cloned.mergedPath, "root/notes.txt").exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsOciTarSlipEscapingSymlinksAndSha256Mismatch() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase3_sec_test").toFile()
        try {
            val ociMgr = OciImageLayerManager(tmpRoot)

            val slipTar = buildTarBytes("raw") { tar ->
                addTarFile(tar, "../../etc/shadow", "pwn".toByteArray())
            }
            val slipRes = ociMgr.materializeLayersToBaseImage(
                "evil:slip",
                "Slip",
                listOf(OciImageLayerManager.OciLayerSpec({ ByteArrayInputStream(slipTar) }))
            )
            assertTrue("Unix Tar-Slip must fail", slipRes.isFailure)
            assertTrue(slipRes.exceptionOrNull() is SecurityException)

            val winSlipTar = buildTarBytes("raw") { tar ->
                addTarFile(tar, "..\\..\\windows_escape", "pwn".toByteArray())
            }
            val winSlipRes = ociMgr.materializeLayersToBaseImage(
                "evil:winslip",
                "WinSlip",
                listOf(OciImageLayerManager.OciLayerSpec({ ByteArrayInputStream(winSlipTar) }))
            )
            assertTrue("Windows backslash Tar-Slip must fail", winSlipRes.isFailure)

            val symEscapeTar = buildTarBytes("raw") { tar ->
                val e = TarArchiveEntry("usr/bin/badlink", TarArchiveEntry.LF_SYMLINK).apply {
                    linkName = "../../../../etc/passwd"
                }
                tar.putArchiveEntry(e)
                tar.closeArchiveEntry()
            }
            val symRes = ociMgr.materializeLayersToBaseImage(
                "evil:sym",
                "Sym",
                listOf(OciImageLayerManager.OciLayerSpec({ ByteArrayInputStream(symEscapeTar) }))
            )
            assertTrue("Escaping relative symlink must fail", symRes.isFailure)

            val validTar = buildTarBytes("gz") { tar -> addTarFile(tar, "etc/ok", "ok".toByteArray()) }
            val badHashRes = ociMgr.materializeLayersToBaseImage(
                "evil:hash",
                "Hash",
                listOf(
                    OciImageLayerManager.OciLayerSpec(
                        inputStreamProvider = { ByteArrayInputStream(validTar) },
                        expectedSha256Digest = "sha256:${"0".repeat(64)}"
                    )
                )
            )
            assertTrue("Mismatched SHA-256 digest must fail", badHashRes.isFailure)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun prootLaunchPlanWiresWaylandXloriePulseUnixSocketsGlibcTurnipAndThermal() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase3_proot_test").toFile()
        try {
            val storage = ContainerStorageManager(tmpRoot)
            val ociMgr = OciImageLayerManager(tmpRoot, storage)
            val runtime = LinuxContainerRuntime(tmpRoot, storage)
            val displayHost = SnapDisplayHost(tmpRoot, displayNumber = 0)
            val audioEngine = SnapAudioEngine(tmpRoot)
            val gpuMgr = GpuDriverManager(tmpRoot)

            // Validate ARM64 vs x86_64 proot binary detection
            val arm64Proot = File(tmpRoot, "proot_arm64").apply { writeBytes(buildElfBytes(2, 0x00B7)) }
            val x86Proot = File(tmpRoot, "proot_x86").apply { writeBytes(buildElfBytes(2, 0x003E)) }
            assertTrue(runtime.isValidArm64ProotBinary(arm64Proot))
            assertFalse(runtime.isValidArm64ProotBinary(x86Proot))

            // Install Slot 3 glibc Turnip Vulkan ICD driver ZIP
            val zipBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("libvulkan_freedreno.so"))
                    zos.write(buildElfBytes(2, 0x00B7))
                    zos.closeEntry()
                }
            }.toByteArray()
            val slot3Res = gpuMgr.importDriverZipStream(
                GpuDriverManager.DriverSlot.GLIBC_LINUX_ICD,
                ByteArrayInputStream(zipBytes),
                "turnip_glibc.zip"
            )
            assertTrue("Slot 3 glibc Turnip install should succeed: ${slot3Res.error}", slot3Res.success)

            // Materialize minimal container
            val baseTar = buildTarBytes("raw") { tar ->
                addTarFile(tar, "bin/sh", "#!/bin/sh\n".toByteArray(), mode = 0b111_101_101)
            }
            val img = ociMgr.materializeLayersToBaseImage(
                "alpine:latest",
                "Alpine ARM64",
                listOf(OciImageLayerManager.OciLayerSpec({ ByteArrayInputStream(baseTar) }))
            ).getOrThrow()
            ociMgr.createContainerFromImage(img, "alpine_gpu", "Alpine GPU")

            val adreno750 = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Adreno (TM) 750",
                architecture = GpuDriverManager.GpuArchitecture.ADRENO_7XX.name,
                adrenoModelNumber = 750
            )
            val quirks750 = gpuMgr.computeRecommendedQuirks(adreno750)
            val thermal = SnapThermalGovernor.ThermalGovernorState(
                tier = SnapThermalGovernor.ThermalTier.ELEVATED,
                recommendedShaderThreads = 2,
                recommendedFpsCap = 60
            )

            // Wayland mode (default)
            val waylandPlan = runtime.buildLaunchPlan(
                containerId = "alpine_gpu",
                guestCommand = listOf("startxfce4"),
                prootBinary = arm64Proot,
                displayHost = displayHost,
                audioEngine = audioEngine,
                gpuDriverManager = gpuMgr,
                thermalState = thermal,
                gpuHardwareOverride = adreno750,
                gpuQuirksOverride = quirks750
            )
            assertEquals(LinuxContainerRuntime.LinuxDisplayProtocol.WAYLAND, waylandPlan.displayProtocol)
            assertTrue(waylandPlan.argv.contains("--kill-on-exit"))
            assertTrue(waylandPlan.argv.contains("--link2symlink"))
            assertEquals("1", waylandPlan.env["PROOT_NO_SECCOMP"])
            assertEquals("wayland-0", waylandPlan.env["WAYLAND_DISPLAY"])
            assertEquals("/run/snapvm", waylandPlan.env["XDG_RUNTIME_DIR"])
            assertNull("DISPLAY must be cleared in Wayland mode", waylandPlan.env["DISPLAY"])
            assertEquals("unix:/run/snapvm/snap-pulse.sock", waylandPlan.env["PULSE_SERVER"])
            assertEquals("turnip", waylandPlan.gpuBackendId)
            assertTrue(waylandPlan.env["VK_ICD_FILENAMES"].orEmpty().endsWith("freedreno_icd.aarch64.json"))
            assertEquals("Adwaita", waylandPlan.env["GTK_ICON_THEME"])
            assertTrue(waylandPlan.env["DBUS_SESSION_BUS_ADDRESS"].orEmpty().startsWith("unix:path=/run/snapvm/"))
            assertEquals("-j2", waylandPlan.env["MAKEFLAGS"])

            // Switch to Xlorie/X11 + Mali non-Adreno automatic Vortek fallback
            runtime.setDisplayProtocol("alpine_gpu", LinuxContainerRuntime.LinuxDisplayProtocol.XLORIE_X11)
            val maliHw = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Mali-G715",
                architecture = GpuDriverManager.GpuArchitecture.MALI.name
            )
            val x11Plan = runtime.buildLaunchPlan(
                containerId = "alpine_gpu",
                guestCommand = listOf("startxfce4"),
                prootBinary = arm64Proot,
                displayHost = displayHost,
                audioEngine = audioEngine,
                gpuDriverManager = gpuMgr,
                gpuHardwareOverride = maliHw,
                gpuQuirksOverride = gpuMgr.computeRecommendedQuirks(maliHw)
            )
            assertEquals(LinuxContainerRuntime.LinuxDisplayProtocol.XLORIE_X11, x11Plan.displayProtocol)
            assertEquals(":0", x11Plan.env["DISPLAY"])
            assertEquals("x11", x11Plan.env["GDK_BACKEND"])
            assertNull(x11Plan.env["WAYLAND_DISPLAY"])
            assertEquals("vortek", x11Plan.gpuBackendId)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun desktopPortalDiscoversCategorizesBuildsRootlessLaunchAndHardensClipboardAndFilePortal() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase3_portal_test").toFile()
        try {
            val storage = ContainerStorageManager(tmpRoot)
            val ociMgr = OciImageLayerManager(tmpRoot, storage)
            val runtime = LinuxContainerRuntime(tmpRoot, storage)
            val portal = LinuxDesktopPortalBridge(tmpRoot, storage, runtime)
            val displayHost = SnapDisplayHost(tmpRoot)
            val audioEngine = SnapAudioEngine(tmpRoot)
            val gpuMgr = GpuDriverManager(tmpRoot)

            val layer = buildTarBytes("raw") { tar ->
                addTarFile(tar, "bin/sh", "#!/bin/sh\n".toByteArray(), mode = 0b111_101_101)
                addTarFile(
                    tar,
                    "usr/share/applications/chromium.desktop",
                    "[Desktop Entry]\nType=Application\nName=Chromium\nExec=/usr/bin/chromium %U\nCategories=Network;WebBrowser;\n".toByteArray()
                )
                addTarFile(
                    tar,
                    "usr/share/applications/firefox.desktop",
                    "[Desktop Entry]\nType=Application\nName=Firefox\nExec=/usr/bin/firefox %u\nCategories=Network;WebBrowser;\n".toByteArray()
                )
                addTarFile(
                    tar,
                    "usr/share/applications/libreoffice-writer.desktop",
                    "[Desktop Entry]\nType=Application\nName=LibreOffice Writer\nExec=/usr/bin/libreoffice --writer %F\nCategories=Office;\n".toByteArray()
                )
            }
            val img = ociMgr.materializeLayersToBaseImage(
                "ubuntu:24.04",
                "Ubuntu Desktop",
                listOf(OciImageLayerManager.OciLayerSpec({ ByteArrayInputStream(layer) }))
            ).getOrThrow()
            ociMgr.createContainerFromImage(img, "ubuntu_apps", "Ubuntu Apps")

            val apps = portal.discoverContainerApps("ubuntu_apps")
            assertEquals(3, apps.size)
            val chrome = apps.first { it.name == "Chromium" }
            val firefox = apps.first { it.name == "Firefox" }
            val writer = apps.first { it.name == "LibreOffice Writer" }

            assertEquals(LinuxDesktopPortalBridge.AppCategory.BROWSERS, chrome.category)
            assertTrue(chrome.requiresChromiumSandboxFlag)
            assertTrue(chrome.launchCommand.contains("--no-sandbox"))
            assertTrue(firefox.requiresFirefoxSandboxFlag)
            assertTrue(firefox.launchCommand.contains("MOZ_FAKE_NO_SANDBOX='1'"))
            assertEquals(LinuxDesktopPortalBridge.AppCategory.OFFICE, writer.category)

            // Rootless single-app launch plan
            val proot = File(tmpRoot, "proot").apply { writeBytes(buildElfBytes(2, 0x00B7)) }
            val launchPlan = portal.buildSingleAppLaunchPlan(
                containerId = "ubuntu_apps",
                app = chrome,
                prootBinary = proot,
                displayHost = displayHost,
                audioEngine = audioEngine,
                gpuDriverManager = gpuMgr
            )
            assertTrue(launchPlan.argv.contains("/bin/sh"))
            assertTrue(launchPlan.argv.last().contains("--no-sandbox"))

            // Pinned shortcuts atomic persistence
            portal.savePinnedShortcut(
                "ubuntu_apps",
                LinuxDesktopPortalBridge.PinnedLinuxShortcut(
                    id = "htop_pin",
                    name = "System Monitor",
                    command = "xfce4-terminal -e htop"
                )
            )
            assertEquals(1, portal.listPinnedShortcuts("ubuntu_apps").size)
            portal.removePinnedShortcut("ubuntu_apps", "htop_pin")
            assertTrue(portal.listPinnedShortcuts("ubuntu_apps").isEmpty())

            // Bidirectional clipboard with 256 KiB UTF-8 safe truncation cap
            val hugeText = "A".repeat(LinuxDesktopPortalBridge.MAX_CLIPBOARD_BYTES + 1024)
            val stored = portal.pushAndroidClipboardToLinux(hugeText)
            assertEquals(LinuxDesktopPortalBridge.MAX_CLIPBOARD_BYTES, stored.toByteArray(Charsets.UTF_8).size)
            portal.pushLinuxClipboardToAndroid("copied-from-linux-x11")
            val snap = portal.readClipboardSnapshot()
            assertEquals("copied-from-linux-x11", snap.linuxToAndroidText)
            assertEquals(LinuxDesktopPortalBridge.MAX_CLIPBOARD_BYTES, snap.androidToLinuxText.length)

            // Traversal-proof zero-permission SAF file portal import
            val imported = portal.importStreamIntoPortal(
                rawFileName = "../../etc/passwd",
                input = ByteArrayInputStream("safe-user-doc".toByteArray())
            )
            assertEquals("passwd", imported.fileName)
            assertEquals("/root/SnapShared/passwd", imported.guestPath)
            assertTrue(imported.hostFile.canonicalPath.startsWith(runtime.getSharedPortalHostDir().canonicalPath))
            assertEquals(1, portal.listPortalFiles().size)
            assertTrue(portal.deletePortalFile("passwd"))
            assertTrue(portal.listPortalFiles().isEmpty())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
