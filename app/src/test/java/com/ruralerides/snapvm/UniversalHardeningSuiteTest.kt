package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuVmBundleManager
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxUniversalAdapters
import com.ruralerides.snapvm.engine.WineAppCompatShims
import com.ruralerides.snapvm.engine.WineInstallerCompatEngine
import com.ruralerides.snapvm.engine.WineNetworkBridgeManager
import com.ruralerides.snapvm.engine.WineSoftwareHubCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UniversalHardeningSuiteTest {

    // -------------------------------------------------------------------------
    // 1. Wine Installer Compatibility, Runtime Catalog & Steam Root CA Injection
    // -------------------------------------------------------------------------

    @Test
    fun wineInstallerCompatEngine_classifiesMajorRuntimesAndBuildsStablePlans() {
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.VC_REDIST_BURN,
            WineInstallerCompatEngine.classifyInstaller("C:\\SnapVM_Apps\\VC_redist.x64.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.DOTNET_DESKTOP_RUNTIME,
            WineInstallerCompatEngine.classifyInstaller("windowsdesktop-runtime-8.0.10-win-x64.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.DOTNET_FRAMEWORK,
            WineInstallerCompatEngine.classifyInstaller("ndp48-x86-x64-allos-enu.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.DIRECTX_REDIST,
            WineInstallerCompatEngine.classifyInstaller("dxwebsetup.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.NVIDIA_PHYSX,
            WineInstallerCompatEngine.classifyInstaller("PhysX_9.23.1019_SystemSoftware.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.VULKAN_RT,
            WineInstallerCompatEngine.classifyInstaller("VulkanRT-1.3.290-Installer.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.OPENAL_RUNTIME,
            WineInstallerCompatEngine.classifyInstaller("oalinst.exe")
        )
        assertEquals(
            WineInstallerCompatEngine.InstallerKind.MSI_PACKAGE,
            WineInstallerCompatEngine.classifyInstaller("wine-mono-11.3.0-x86.msi")
        )

        val vcPlan = WineInstallerCompatEngine.buildCompatPlan(
            exeNameOrPath = "VC_redist.x64.exe",
            caBundlePath = "/tmp/ca-bundle.crt",
            recoverFromCode84 = true
        )
        assertNotNull(vcPlan)
        assertEquals("win10", vcPlan!!.recommendedWindowsVersion)
        assertTrue(vcPlan.extraArgs.containsAll(listOf("/install", "/quiet", "/norestart")))
        assertEquals("1", vcPlan.extraEnv["BOX64_DYNAREC_STRONGMEM"])
        assertEquals("2", vcPlan.extraEnv["BOX64_DYNAREC_SAFEFLAGS"])
        assertEquals("/tmp/ca-bundle.crt", vcPlan.extraEnv["SSL_CERT_FILE"])
        assertTrue(vcPlan.extraEnv["__COMPAT_LAYER"]?.contains("RunAsInvoker") == true)
        assertTrue(vcPlan.supportsSevenZipPayloadExtract)

        // Generic non-installer apps stay untouched unless Code 84 recovery is triggered
        assertNull(WineInstallerCompatEngine.buildCompatPlan("notepad.exe"))
        assertNotNull(WineInstallerCompatEngine.buildCompatPlan("notepad.exe", recoverFromCode84 = true))
    }

    @Test
    fun wineInstallerCompatEngine_detectsCode84AndEmbeddedSevenZipSfx() {
        assertTrue(WineInstallerCompatEngine.isCode84OrWow64InstallerFailure("Process exited", exitCode = 84))
        assertTrue(WineInstallerCompatEngine.isCode84OrWow64InstallerFailure("WiX Burn error 0x80070054"))
        assertTrue(WineInstallerCompatEngine.isCode84OrWow64InstallerFailure("Installer failed: WoW64 not supported"))
        assertFalse(WineInstallerCompatEngine.isCode84OrWow64InstallerFailure("Setup completed successfully", exitCode = 0))

        val tmpFile = Files.createTempFile("snapvm_sfx_", ".exe").toFile()
        try {
            val payload = ByteArray(256)
            payload[0] = 'M'.code.toByte()
            payload[1] = 'Z'.code.toByte()
            val magic = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
            System.arraycopy(magic, 0, payload, 128, magic.size)
            tmpFile.writeBytes(payload)

            assertTrue(WineInstallerCompatEngine.detectSevenZipEmbeddedHeader(tmpFile))
            assertEquals(
                WineInstallerCompatEngine.InstallerKind.SEVEN_ZIP_SFX,
                WineInstallerCompatEngine.classifyInstaller("custom_bundle.exe", hostFile = tmpFile)
            )
        } finally {
            tmpFile.delete()
        }

        val dxExtract = WineInstallerCompatEngine.buildFallbackExtractionCommand("C:\\dxredist.exe", "C:\\Out")
        assertEquals(listOf("C:\\dxredist.exe", "/T:C:\\Out", "/C"), dxExtract)
        val msiExtract = WineInstallerCompatEngine.buildFallbackExtractionCommand("C:\\pkg.msi", "C:\\Out")
        assertEquals(listOf("msiexec", "/a", "C:\\pkg.msi", "/qb", "TARGETDIR=C:\\Out"), msiExtract)
        val burnExtract = WineInstallerCompatEngine.buildFallbackExtractionCommand("C:\\VC_redist.x64.exe", "C:\\Out")
        assertEquals(listOf("7z", "x", "-y", "-oC:\\Out", "C:\\VC_redist.x64.exe"), burnExtract)
    }

    @Test
    fun wineAppCompatShims_andCatalog_integrateRuntimeInstallers() {
        val prefixDir = Files.createTempDirectory("snapvm_shim_").toFile()
        try {
            val result = WineAppCompatShims.applyShims(
                exeName = "VC_redist.x64.exe",
                prefixDir = prefixDir,
                existingArgs = emptyList()
            )
            assertTrue(result.extraArgs.contains("/install"))
            assertEquals("1", result.extraEnv["BOX64_DYNAREC_STRONGMEM"])
            assertTrue(result.profileName?.contains("Visual C++") == true)
        } finally {
            prefixDir.deleteRecursively()
        }

        val catalogIds = WineSoftwareHubCatalog.items.map { it.id }.toSet()
        assertTrue("dotnet_framework_48" in catalogIds)
        assertTrue("nvidia_physx_runtime" in catalogIds)
        assertTrue("vulkan_rt_win64" in catalogIds)
    }

    @Test
    fun wineNetworkBridge_buildsValidCryptoApiBlobAndInjectsRootCaIdempotently() {
        val tmf = javax.net.ssl.TrustManagerFactory.getInstance(
            javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
        )
        tmf.init(null as java.security.KeyStore?)
        val realX509 = tmf.trustManagers
            .filterIsInstance<javax.net.ssl.X509TrustManager>()
            .flatMap { it.acceptedIssuers.toList() }
            .first()
        val realDer = realX509.encoded
        assertTrue(realDer.size >= 64)

        val blob = WineNetworkBridgeManager.buildWindowsCertRegistryBlob(realDer)
        assertEquals(12 + realDer.size, blob.size)
        val bb = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x20, bb.getInt(0))
        assertEquals(1, bb.getInt(4))
        assertEquals(realDer.size, bb.getInt(8))

        val hexStr = WineNetworkBridgeManager.formatRegHexValue(byteArrayOf(0x20, 0x00, 0xFF.toByte()))
        assertEquals("hex:20,00,ff", hexStr)

        val prefixDir = Files.createTempDirectory("snapvm_wine_ca_").toFile()
        try {
            val systemReg = File(prefixDir, "system.reg")
            // Pad > 1024 bytes as Wine prefixes do
            val header = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                repeat(40) { appendLine("; padding line $it for realistic Wine system.reg header") }
            }
            systemReg.writeText(header, Charsets.UTF_8)

            val caBundle = File(prefixDir, "ca-bundle.crt")
            val b64 = Base64.getEncoder().encodeToString(realDer)
            caBundle.writeText(
                "-----BEGIN CERTIFICATE-----\n$b64\n-----END CERTIFICATE-----\n",
                Charsets.UTF_8
            )

            val addedFirst = WineNetworkBridgeManager.injectRootCaCertificatesIntoSystemReg(prefixDir, caBundle)
            assertEquals(1, addedFirst)
            val regContent = systemReg.readText(Charsets.UTF_8)
            assertTrue(regContent.contains("[Software\\\\Microsoft\\\\SystemCertificates\\\\ROOT\\\\Certificates\\\\"))
            assertTrue(regContent.contains("\"Blob\"=hex:20,00,00,00,01,00,00,00"))

            // Second pass must be idempotent (0 duplicates added)
            val addedSecond = WineNetworkBridgeManager.injectRootCaCertificatesIntoSystemReg(prefixDir, caBundle)
            assertEquals(0, addedSecond)
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 2. Universal Linux App Layer, All 7 DEs, ELF64 Audit, User Accounts
    // -------------------------------------------------------------------------

    @Test
    fun linuxUniversalAdapters_detectAllDistrosAndGenerateHardening() {
        val baseDir = Files.createTempDirectory("snapvm_distros_").toFile()
        try {
            fun makeRoot(name: String, osRelease: String, files: List<String>): File {
                val root = File(baseDir, name)
                File(root, "etc").mkdirs()
                File(root, "etc/os-release").writeText(osRelease)
                files.forEach { rel ->
                    val f = File(root, rel)
                    f.parentFile?.mkdirs()
                    f.writeText("#!/bin/sh\n")
                }
                return root
            }

            val debianRoot = makeRoot(
                "debian",
                "ID=debian\nPRETTY_NAME=\"Debian GNU/Linux 12\"\n",
                listOf("lib/aarch64-linux-gnu/ld-linux-aarch64.so.1", "usr/bin/apt-get", "bin/bash")
            )
            val debProfile = SnapLinuxUniversalAdapters.detectDistroRuntime(debianRoot)
            assertEquals(SnapLinuxUniversalAdapters.DistroFamily.DEBIAN_UBUNTU_KALI, debProfile.family)
            assertEquals(SnapLinuxUniversalAdapters.LibcKind.GLIBC, debProfile.libc)
            assertEquals(SnapLinuxUniversalAdapters.UniversalPackageManager.APT, debProfile.packageManager)
            assertTrue(SnapLinuxUniversalAdapters.buildDistroHardeningCommands(debProfile).contains("policy-rc.d"))

            val archRoot = makeRoot(
                "arch",
                "ID=archarm\nPRETTY_NAME=\"Arch Linux ARM\"\n",
                listOf("usr/lib/ld-linux-aarch64.so.1", "usr/bin/pacman", "usr/bin/bash")
            )
            val archProfile = SnapLinuxUniversalAdapters.detectDistroRuntime(archRoot)
            assertEquals(SnapLinuxUniversalAdapters.DistroFamily.ARCH_LINUX, archProfile.family)
            assertEquals(SnapLinuxUniversalAdapters.UniversalPackageManager.PACMAN, archProfile.packageManager)
            assertTrue(SnapLinuxUniversalAdapters.buildDistroHardeningCommands(archProfile).contains("DisableSandbox"))

            val alpineRoot = makeRoot(
                "alpine",
                "ID=alpine\nPRETTY_NAME=\"Alpine Linux v3.20\"\n",
                listOf("lib/ld-musl-aarch64.so.1", "sbin/apk", "bin/ash")
            )
            val alpineProfile = SnapLinuxUniversalAdapters.detectDistroRuntime(alpineRoot)
            assertEquals(SnapLinuxUniversalAdapters.DistroFamily.ALPINE_MUSL, alpineProfile.family)
            assertEquals(SnapLinuxUniversalAdapters.LibcKind.MUSL, alpineProfile.libc)
            assertEquals("/bin/ash", alpineProfile.defaultShell)
            assertTrue(SnapLinuxUniversalAdapters.buildDistroHardeningCommands(alpineProfile).contains("/etc/apk/repositories"))

            val fedoraRoot = makeRoot(
                "fedora",
                "ID=fedora\nPRETTY_NAME=\"Fedora Linux 41\"\n",
                listOf("usr/lib/ld-linux-aarch64.so.1", "usr/bin/dnf", "bin/bash")
            )
            val fedProfile = SnapLinuxUniversalAdapters.detectDistroRuntime(fedoraRoot)
            assertEquals(SnapLinuxUniversalAdapters.DistroFamily.FEDORA_RHEL, fedProfile.family)
            assertTrue(SnapLinuxUniversalAdapters.buildDistroHardeningCommands(fedProfile).contains("tsflags=nocaps"))

            val customRoot = makeRoot("custom", "ID=mycustom\nNAME=\"CustomOS\"\n", listOf("bin/sh"))
            val customProfile = SnapLinuxUniversalAdapters.detectDistroRuntime(customRoot)
            assertEquals(SnapLinuxUniversalAdapters.DistroFamily.CUSTOM_UNKNOWN, customProfile.family)
            assertTrue(customProfile.isCustomOrReadOnly)
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun linuxUniversalAdapters_supportAllSevenDesThumbnailerUserAccountsAndPreflight() {
        assertEquals(7, SnapLinuxUniversalAdapters.ALL_DESKTOP_DESCRIPTORS.size)
        listOf("xfce", "lxqt", "mate", "openbox", "kde", "cinnamon", "i3").forEach { id ->
            val desc = SnapLinuxUniversalAdapters.resolveDesktopAdapter(id)
            assertEquals(id, desc.id)
            assertTrue(desc.launchCommand.isNotBlank())
            assertTrue(desc.windowManagerBinary.isNotBlank())
        }

        val rootDir = Files.createTempDirectory("snapvm_linux_preflight_").toFile()
        try {
            listOf(
                "etc/os-release",
                "lib/aarch64-linux-gnu/ld-linux-aarch64.so.1",
                "usr/bin/apt-get",
                "bin/sh",
                "bin/bash",
                "usr/sbin/policy-rc.d",
                "usr/bin/startxfce4",
                "etc/machine-id",
                "etc/resolv.conf",
                "etc/passwd"
            ).forEach { rel ->
                val f = File(rootDir, rel)
                f.parentFile?.mkdirs()
                f.writeText("placeholder")
            }
            File(rootDir, "tmp").mkdirs()
            File(rootDir, "etc/os-release").writeText("ID=ubuntu\nPRETTY_NAME=\"Ubuntu 24.04\"\n")
            File(rootDir, "etc/resolv.conf").writeText("nameserver 8.8.8.8\n")
            File(rootDir, "etc/passwd").writeText("root:x:0:0:root:/root:/bin/bash\noperator:x:1000:1000::/home/operator:/bin/bash\n")

            val serviceFile = SnapLinuxUniversalAdapters.ensureThumbnailerDbusService(rootDir)
            assertTrue(serviceFile.isFile)
            assertTrue(serviceFile.readText().contains("org.freedesktop.thumbnails.Thumbnailer1"))

            val preflight = SnapLinuxUniversalAdapters.runSixCheckPreflight(
                rootDir = rootDir,
                desktopProfileId = "xfce",
                username = "operator",
                passwordless = true
            )
            assertEquals(6, preflight.totalCount)
            assertEquals(6, preflight.passedCount)
            assertEquals(100, preflight.scorePercent)
            assertTrue(preflight.isReady)

            val profile = SnapLinuxUniversalAdapters.detectDistroRuntime(rootDir)
            val passwordlessScript = SnapLinuxUniversalAdapters.buildUserAccountProvisionScript(
                username = "operator",
                passwordless = true,
                autoFillUsername = true,
                profile = profile
            )
            assertTrue(passwordlessScript.contains("NOPASSWD:ALL"))
            assertTrue(passwordlessScript.contains("passwd -d 'operator'"))
            assertTrue(passwordlessScript.contains("uca.xml"))

            val passwordedScript = SnapLinuxUniversalAdapters.buildUserAccountProvisionScript(
                username = "operator",
                passwordless = false,
                password = "secret",
                autoFillUsername = false,
                profile = profile
            )
            assertTrue(passwordedScript.contains("chpasswd"))
            assertFalse(passwordedScript.contains("NOPASSWD:ALL"))
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun linuxContainerConfigStore_roundTripsPasswordlessAndAutoFillSettings() {
        val tmpDir = Files.createTempDirectory("snapvm_linux_cfg_").toFile()
        try {
            val cfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "test_c1",
                name = "Ubuntu Dev",
                distroId = "ubuntu_24_04",
                linuxUserName = "bradley",
                passwordlessAccount = false,
                autoFillUsername = true
            )
            SnapLinuxContainerConfigStore.saveConfig(tmpDir, cfg)
            val loaded = SnapLinuxContainerConfigStore.loadConfig(tmpDir)
            assertNotNull(loaded)
            assertEquals("bradley", loaded!!.linuxUserName)
            assertFalse(loaded.passwordlessAccount)
            assertTrue(loaded.autoFillUsername)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 3. Self-Contained QEMU VM Container Bundles
    // -------------------------------------------------------------------------

    @Test
    fun qemuVmBundleManager_handlesAtomicManifestRecoveryLegacyNvramMigrationCloneAndRepair() {
        val filesDir = Files.createTempDirectory("snapvm_qemu_bundles_").toFile()
        try {
            val diskFile = File(filesDir, "disk1.qcow2").apply { writeBytes(ByteArray(4096) { 0x51 }) }
            val vm = VirtualMachineEntity(
                id = 42,
                name = "Win11 ARM64 Studio",
                osFamily = "Windows",
                architecture = "aarch64",
                cpuCores = 4,
                ramLimitMb = 4096,
                primaryImageUri = diskFile.absolutePath,
                primaryImageName = diskFile.name,
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = diskFile.length()
            )

            // Seed legacy NVRAM file to verify automatic migration into vms/vm_42/firmware/ovmf_vars.fd
            val legacyNvramDir = File(filesDir, "nvram").apply { mkdirs() }
            val legacyVars = File(legacyNvramDir, "vm_42_aarch64_vars.fd").apply {
                writeBytes(ByteArray(2048) { 0x4E })
            }
            assertTrue(legacyVars.exists())

            val report = QemuVmBundleManager.runPreBootBundlePreflight(filesDir, vm)
            assertEquals(100, report.scorePercent)
            assertTrue(report.manifestHealthy)
            assertTrue(report.nvramPresent)
            assertEquals(2048L, report.nvramBytes)

            // Write a second valid manifest so .bak is populated, then corrupt primary manifest.json
            QemuVmBundleManager.writeManifestAtomic(filesDir, vm.copy(ramLimitMb = 3072))
            val layout = QemuVmBundleManager.resolveLayout(filesDir, vm.id)
            assertTrue(layout.manifestBackupFile.isFile)
            layout.manifestFile.writeText("{corrupted_json_truncated", Charsets.UTF_8)

            val (recoveredManifest, recoveredFlag) = QemuVmBundleManager.readManifestWithRecovery(filesDir, vm.id)
            assertTrue(recoveredFlag)
            assertNotNull(recoveredManifest)
            assertEquals(42, recoveredManifest!!.vmId)

            // Clone bundle artifacts -> isolated NVRAM for VM #43
            val clonedVm = vm.copy(id = 43, name = "Win11 ARM64 Clone")
            val clonedLayout = QemuVmBundleManager.cloneBundleArtifacts(filesDir, vm.id, clonedVm)
            assertTrue(clonedLayout.nvramVarsFile.isFile)
            assertEquals(2048L, clonedLayout.nvramVarsFile.length())
            assertTrue(clonedLayout.manifestFile.isFile)

            // Reset NVRAM on clone does not affect source VM
            assertTrue(QemuVmBundleManager.resetBundleNvram(filesDir, clonedVm.id))
            assertFalse(clonedLayout.nvramVarsFile.exists())
            assertTrue(layout.nvramVarsFile.exists())

            // Session log append & read
            QemuVmBundleManager.appendSessionLogLine(filesDir, vm.id, "[QEMU] Booting UEFI")
            val recentLog = QemuVmBundleManager.readRecentSessionLog(filesDir, vm.id)
            assertTrue(recentLog.contains("[QEMU] Booting UEFI"))

            // qemu-img check args (-r leaks vs -r all)
            val leaksArgs = QemuVmBundleManager.buildQemuImgCheckCommandArgs("/bin/qemu-img", diskFile.absolutePath, repair = true, leaksOnly = true)
            assertEquals(listOf("/bin/qemu-img", "check", "-r", "leaks", diskFile.absolutePath), leaksArgs)
            val allArgs = QemuVmBundleManager.buildQemuImgCheckCommandArgs("/bin/qemu-img", diskFile.absolutePath, repair = true, leaksOnly = false)
            assertEquals(listOf("/bin/qemu-img", "check", "-r", "all", diskFile.absolutePath), allArgs)

            // Verify all 4 BundleOsPreset templates are valid
            assertEquals(4, QemuVmBundleManager.BundleOsPreset.entries.size)
            QemuVmBundleManager.BundleOsPreset.entries.forEach { preset ->
                assertTrue(preset.defaultRamMb >= 1024)
                assertTrue(preset.defaultDiskGb >= 8)
                assertTrue(preset.shortChipLabel.isNotBlank())
            }

            // Delete bundle cleans directory completely
            assertTrue(QemuVmBundleManager.deleteBundle(filesDir, clonedVm.id))
            assertFalse(clonedLayout.bundleDir.exists())
        } finally {
            filesDir.deleteRecursively()
        }
    }
}
