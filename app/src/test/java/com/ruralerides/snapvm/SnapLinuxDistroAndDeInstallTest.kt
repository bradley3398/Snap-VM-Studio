package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.GZIPOutputStream

class SnapLinuxDistroAndDeInstallTest {

    private fun buildTarGz(entries: (TarArchiveOutputStream) -> Unit): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                entries(tar)
            }
        }
        return baos.toByteArray()
    }

    private fun addFile(tar: TarArchiveOutputStream, name: String, bytes: ByteArray, mode: Int = 0b111_101_101) {
        val e = TarArchiveEntry(name)
        e.size = bytes.size.toLong()
        e.mode = mode
        tar.putArchiveEntry(e)
        tar.write(bytes)
        tar.closeArchiveEntry()
    }

    private fun addSymlink(tar: TarArchiveOutputStream, name: String, target: String) {
        val e = TarArchiveEntry(name, TarArchiveEntry.LF_SYMLINK)
        e.linkName = target
        tar.putArchiveEntry(e)
        tar.closeArchiveEntry()
    }

    private fun addHardlink(tar: TarArchiveOutputStream, name: String, target: String, mode: Int = 0b111_101_101) {
        val e = TarArchiveEntry(name, TarArchiveEntry.LF_LINK)
        e.linkName = target
        e.mode = mode
        tar.putArchiveEntry(e)
        tar.closeArchiveEntry()
    }

    private fun assertShSyntaxValid(label: String, script: String) {
        val tmpScript = Files.createTempFile("snap_sh_check_", ".sh").toFile()
        try {
            tmpScript.writeText(script, Charsets.UTF_8)
            val proc = ProcessBuilder("sh", "-n", tmpScript.absolutePath)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            assertEquals("sh -n failed for $label:\n$out", 0, code)
        } finally {
            tmpScript.delete()
        }
    }

    @Test
    fun `tar extractor handles usrmerge dir-before-symlink order, hardlinks, and repairs usr bin env execute bit`() = runBlocking {
        val root = Files.createTempDirectory("snap_tar_extract_").toFile()
        try {
            val elfStub = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0) + ByteArray(24)
            val archiveBytes = buildTarGz { tar ->
                // ./bin/sh BEFORE ./bin -> usr/bin (classic usrmerge ordering hazard)
                addFile(tar, "./bin/sh", "#!/bin/sh\necho ok\n".toByteArray(), mode = 0b110_100_100) // intentionally missing +x
                addSymlink(tar, "./bin", "usr/bin")
                addFile(tar, "./usr/bin/coreutils", elfStub, mode = 0b111_101_101)
                addSymlink(tar, "./usr/bin/env", "/usr/bin/coreutils")
                addHardlink(tar, "./usr/bin/true", "usr/bin/coreutils", mode = 0b111_101_101)
                addFile(tar, "./etc/os-release", "ID=ubuntu\nVERSION_CODENAME=resolute\n".toByteArray(), mode = 0b110_100_100)
            }

            val stats = SnapLinuxContainerEngine.extractRootfsTarArchive(
                rawStream = ByteArrayInputStream(archiveBytes),
                fileNameHint = "ubuntu-base-26.04-base-arm64.tar.gz",
                targetRootDir = root
            )
            assertTrue("Should extract rootfs files", stats.extractedFiles >= 3)
            assertTrue("bin should be a symlink after usrmerge", Files.isSymbolicLink(File(root, "bin").toPath()))

            val resolvedEnv = SnapLinuxContainerEngine.resolveGuestPathInsideRootfs(root, "usr/bin/env")
            assertTrue("Resolved /usr/bin/env -> /usr/bin/coreutils must exist & be executable", resolvedEnv != null && resolvedEnv.canExecute())

            val resolvedSh = SnapLinuxContainerEngine.resolveGuestPathInsideRootfs(root, "bin/sh")
            assertTrue("Merged /bin/sh -> /usr/bin/sh must exist & be executable", resolvedSh != null && resolvedSh.canExecute())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `tar extractor auto-unwraps OCI blob tarball (Fedora fallback) into runnable rootfs`() = runBlocking {
        val root = Files.createTempDirectory("snap_oci_unwrap_").toFile()
        try {
            val elfStub = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0) + ByteArray(24)
            val innerLayer = buildTarGz { tar ->
                addFile(tar, "usr/bin/env", elfStub, mode = 0b110_100_100) // non-exec in layer, repaired after extract
                addFile(tar, "usr/bin/dnf", "#!/bin/sh\nexit 0\n".toByteArray(), mode = 0b111_101_101)
                addSymlink(tar, "bin", "usr/bin")
                addFile(tar, "usr/bin/sh", "#!/bin/sh\nexit 0\n".toByteArray(), mode = 0b111_101_101)
                addFile(tar, "etc/fedora-release", "Fedora release 43\n".toByteArray(), mode = 0b110_100_100)
            }
            val outerOciTar = buildTarGz { tar ->
                addFile(tar, "oci-layout", "{\"imageLayoutVersion\":\"1.0.0\"}\n".toByteArray(), mode = 0b110_100_100)
                addFile(tar, "index.json", "{\"schemaVersion\":2}\n".toByteArray(), mode = 0b110_100_100)
                addFile(tar, "blobs/sha256/abcdef1234", innerLayer, mode = 0b110_100_100)
            }

            SnapLinuxContainerEngine.extractRootfsTarArchive(
                rawStream = ByteArrayInputStream(outerOciTar),
                fileNameHint = "Fedora-Container-Base-Generic-43-1.6.aarch64.oci.tar.xz",
                targetRootDir = root
            )

            assertTrue("Unwrapped OCI rootfs must contain /etc/fedora-release", File(root, "etc/fedora-release").isFile)
            assertFalse("Temporary OCI blobs dir should be cleaned up", File(root, "blobs").exists())
            assertTrue("Repaired /usr/bin/env must be executable", File(root, "usr/bin/env").canExecute())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `repairGuestRootfsExecutablesAndSymlinks restores +x on non-executable env, coreutils, busybox, sh, and ld linker`() {
        val root = Files.createTempDirectory("snap_repair_exec_").toFile()
        try {
            val elfStub = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0) + ByteArray(24)
            File(root, "usr/bin").mkdirs()
            File(root, "bin").mkdirs()
            File(root, "lib").mkdirs()

            val coreutils = File(root, "usr/bin/coreutils").apply {
                writeBytes(elfStub)
                setExecutable(false, false)
            }
            Files.createSymbolicLink(File(root, "usr/bin/env").toPath(), Paths.get("/usr/bin/coreutils"))

            val sh = File(root, "bin/sh").apply {
                writeText("#!/bin/sh\necho hi\n")
                setExecutable(false, false)
            }
            val ld = File(root, "lib/ld-linux-aarch64.so.1").apply {
                writeBytes(elfStub)
                setExecutable(false, false)
            }

            val fixed = SnapLinuxContainerEngine.repairGuestRootfsExecutablesAndSymlinks(root, deepScanBinDirs = true)
            assertTrue("Should repair at least 3 binaries", fixed >= 3)
            assertTrue("coreutils must now be executable", coreutils.canExecute())
            assertTrue("/bin/sh must now be executable", sh.canExecute())
            assertTrue("ld-linux-aarch64.so.1 must now be executable", ld.canExecute())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `buildProotCommand auto-bypasses non-executable env binary and detects proot error message`() {
        assertTrue(
            SnapLinuxContainerEngine.isNotExecutableBinaryFailure(
                1,
                "proot error: '/usr/bin/env' is not executable\nfatal error: see `proot --help`."
            )
        )

        val tmp = Files.createTempDirectory("snap_proot_env_bypass_").toFile()
        try {
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val cacheDir = File(tmp, "cache").apply { mkdirs() }
            val rootfs = File(tmp, "containers/ubuntu_26_04/rootfs").apply { mkdirs() }
            File(rootfs, "bin").mkdirs()
            File(rootfs, "usr/bin").mkdirs()
            File(rootfs, "bin/sh").apply {
                writeText("#!/bin/sh\n")
                setExecutable(true, false)
            }
            // Non-executable /usr/bin/env
            File(rootfs, "usr/bin/env").apply {
                writeText("#!/bin/sh\n")
                setExecutable(false, false)
            }
            val proot = File(tmp, "proot").apply {
                writeText("#!/bin/sh\n")
                setExecutable(true, false)
            }

            val (bypassCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = proot,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "/usr/local/bin/snap-tier-install.sh")
            )
            assertFalse(
                "Must NOT invoke non-executable /usr/bin/env when /bin/sh is executable",
                bypassCmd.contains("/usr/bin/env")
            )
            assertTrue("Bypass command must invoke /bin/sh -c", bypassCmd.contains("/bin/sh") && bypassCmd.contains("-c"))
            assertTrue("Bypass command must export GSETTINGS_BACKEND", bypassCmd.any { it.contains("GSETTINGS_BACKEND='keyfile'") })

            // Now make /usr/bin/env executable -> normal /usr/bin/env -i should be used
            File(rootfs, "usr/bin/env").setExecutable(true, false)
            val (normalCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = proot,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "/usr/local/bin/snap-tier-install.sh")
            )
            assertTrue("Normal command uses /usr/bin/env -i", normalCmd.contains("/usr/bin/env") && normalCmd.contains("-i"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `buildCleanAptSourcesList honors os-release codename on fallback rootfs`() {
        val ubuntuFallbackRoot = Files.createTempDirectory("snap_apt_src_ubuntu_").toFile()
        val debianFallbackRoot = Files.createTempDirectory("snap_apt_src_deb_").toFile()
        try {
            File(ubuntuFallbackRoot, "etc").mkdirs()
            File(ubuntuFallbackRoot, "etc/os-release").writeText("ID=ubuntu\nVERSION_CODENAME=noble\n")
            val ubuntuSources = SnapLinuxHardeningAndProvisionEngine.buildCleanAptSourcesList(
                distroId = "ubuntu_26_04",
                distroRoot = ubuntuFallbackRoot
            )
            assertTrue("Ubuntu fallback must use noble from os-release", ubuntuSources.contains("ports.ubuntu.com/ubuntu-ports noble main"))
            assertFalse("Ubuntu fallback must NOT mix resolute repo onto noble rootfs", ubuntuSources.contains("resolute"))

            File(debianFallbackRoot, "etc").mkdirs()
            File(debianFallbackRoot, "etc/os-release").writeText("ID=debian\nVERSION_CODENAME=bookworm\n")
            val debSources = SnapLinuxHardeningAndProvisionEngine.buildCleanAptSourcesList(
                distroId = "debian_13",
                distroRoot = debianFallbackRoot
            )
            assertTrue("Debian fallback must use bookworm from os-release", debSources.contains("deb http://deb.debian.org/debian bookworm main"))
            assertFalse("Debian fallback must NOT mix trixie repo onto bookworm rootfs", debSources.contains("trixie"))
        } finally {
            ubuntuFallbackRoot.deleteRecursively()
            debianFallbackRoot.deleteRecursively()
        }
    }

    @Test
    fun `all catalog distros and desktop profiles generate valid sh -n scripts with Arch group and Fedora DNF5 support`() {
        val onlineDistros = SnapLinuxContainerEngine.DISTRO_CATALOG.filter { it.rootfsUrlArm64.isNotBlank() }
        assertTrue("Catalog should have multiple online distros", onlineDistros.size >= 7)

        for (distro in onlineDistros) {
            for (profile in SnapLinuxContainerEngine.DesktopGuiProfile.entries) {
                val script = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                    distroId = distro.id,
                    pm = distro.pkgManager,
                    desktopProfile = profile
                )
                assertShSyntaxValid("${distro.id}_${profile.id}", script)
                if (distro.pkgManager == SnapLinuxContainerEngine.PackageManagerKind.PACMAN &&
                    profile != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY
                ) {
                    assertTrue(
                        "Arch PACMAN index must include pacman -Sg package groups for ${profile.id}",
                        script.contains("pacman -Sg")
                    )
                }
                if (distro.pkgManager == SnapLinuxContainerEngine.PackageManagerKind.DNF) {
                    assertTrue(
                        "Fedora DNF script must detect dnf5 vs dnf4 dynamically",
                        script.contains("DNF_TOLERANT_FLAGS") && script.contains("--skip-unavailable")
                    )
                }
            }
        }
    }
}
