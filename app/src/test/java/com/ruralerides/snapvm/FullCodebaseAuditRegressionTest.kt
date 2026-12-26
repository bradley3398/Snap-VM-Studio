package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.LocalAdBlockDnsServer
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.ResumableHttpDownloader
import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.Socket
import java.nio.file.Files

/**
 * Targeted JVM regression tests for concrete bugs discovered and fixed during the
 * full-codebase bug hunt and 100% native-library wiring audit.
 */
class FullCodebaseAuditRegressionTest {

    @Test
    fun virglSidecar_createsLibjpegSo8AliasFromBundledLibjpeg8() {
        val tempRoot = Files.createTempDirectory("snapvm_virgl_alias_test").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val nativeDir = File(tempRoot, "jniLibs").apply { mkdirs() }
            File(nativeDir, "libjpeg_8.so").writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            File(nativeDir, "libz_1.so").writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))

            val aliasDir = SnapVirgl3dSidecar.ensureRuntimeSonameAliases(filesDir, nativeDir.absolutePath)
            val jpegAlias = File(aliasDir, "libjpeg.so.8")
            val z1Alias = File(aliasDir, "libz_1.so")
            assertTrue(
                "libjpeg.so.8 alias must be materialized from libjpeg_8.so",
                jpegAlias.exists() || Files.isSymbolicLink(jpegAlias.toPath())
            )
            assertTrue(
                "libz_1.so alias must be materialized when present",
                z1Alias.exists() || Files.isSymbolicLink(z1Alias.toPath())
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun qemuCommandBuilder_usesValidTcpGuestFwdForAdBlockDns() {
        val vm = VirtualMachineEntity(
            id = 42,
            name = "Win11 AdBlock Test",
            osFamily = "Windows",
            architecture = "x86_64",
            ramLimitMb = 2048,
            cpuCores = 2,
            primaryImageUri = "/tmp/fake_disk.qcow2",
            primaryImageName = "fake_disk.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L * 1024L * 1024L,
            ethernetEnabled = true,
            adBlockDnsEnabled = true
        )
        val args = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = "/tmp/fake_native",
            kvmAccessible = false,
            primaryImagePath = "/tmp/fake_disk.qcow2",
            qemuShareDirPath = "/tmp/fake_share",
            adBlockDnsPort = 18053
        )
        val netdevArg = args.zipWithNext().firstOrNull { it.first == "-netdev" }?.second.orEmpty()
        assertTrue("SLIRP guestfwd must use valid tcp: syntax: $netdevArg", netdevArg.contains("guestfwd=tcp:10.0.2.53:53-tcp:127.0.0.1:18053"))
        assertFalse("SLIRP guestfwd must never emit invalid udp: prefix: $netdevArg", netdevArg.contains("guestfwd=udp:"))
    }

    @Test
    fun qemuProcessManager_injectsLiveAdBlockTcpGuestFwdWithoutDuplicating() {
        val baseArgs = listOf(
            "/bin/qemu",
            "-netdev",
            "user,id=net0,ipv4=on,ipv6=off,net=10.0.2.0/24",
            "-device",
            "virtio-net-pci,netdev=net0"
        )
        val injected = QemuProcessManager.injectAdBlockGuestFwdIfNeeded(baseArgs, 19535)
        assertTrue(injected[2].contains(",guestfwd=tcp:10.0.2.53:53-tcp:127.0.0.1:19535"))
        // Idempotent: second call does not duplicate
        val second = QemuProcessManager.injectAdBlockGuestFwdIfNeeded(injected, 19535)
        assertEquals(injected, second)
    }

    @Test
    fun localAdBlockDnsServer_servesBlockedDomainsOverTcpRfc1035() {
        val server = LocalAdBlockDnsServer("1.1.1.1")
        try {
            val udpPort = server.start("1.1.1.1")
            assertTrue("UDP listen port must bind", udpPort > 0)
            val tcpPort = server.tcpListenPort
            assertTrue("TCP DNS listen port must bind for QEMU SLIRP guestfwd", tcpPort > 0)

            // Build standard DNS query for doubleclick.net
            val query = byteArrayOf(
                0x12, 0x34, // ID
                0x01, 0x00, // Standard query
                0x00, 0x01, // QDCOUNT=1
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                11, 'd'.code.toByte(), 'o'.code.toByte(), 'u'.code.toByte(), 'b'.code.toByte(),
                'l'.code.toByte(), 'e'.code.toByte(), 'c'.code.toByte(), 'l'.code.toByte(),
                'i'.code.toByte(), 'c'.code.toByte(), 'k'.code.toByte(),
                3, 'n'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(),
                0x00,
                0x00, 0x01, // QTYPE=A
                0x00, 0x01  // QCLASS=IN
            )
            Socket("127.0.0.1", tcpPort).use { sock ->
                sock.soTimeout = 2000
                val out = DataOutputStream(sock.getOutputStream())
                val inp = DataInputStream(sock.getInputStream())
                out.writeShort(query.size)
                out.write(query)
                out.flush()
                val respLen = inp.readUnsignedShort()
                assertTrue("TCP DNS NXDOMAIN reply must be >= 12 bytes", respLen >= 12)
                val resp = ByteArray(respLen)
                inp.readFully(resp)
                // Transaction ID preserved and RCODE == 3 (NXDOMAIN)
                assertEquals(0x12.toByte(), resp[0])
                assertEquals(0x34.toByte(), resp[1])
                assertEquals(3, resp[3].toInt() and 0x0F)
            }
            assertTrue("Blocked query counter must increment", server.getBlockedQueryCount() >= 1)
        } finally {
            server.stop()
        }
    }

    @Test
    fun resumableHttpDownloader_treatsHttp416AsRetryableForCleanRestart() {
        val err = IOException("HTTP 416 Range Not Satisfiable (bytes */1024) — restarting transfer")
        assertTrue(
            "HTTP 416 after deleting stale .part must be retryable so transfer restarts from byte 0",
            ResumableHttpDownloader.isTransientRetryableError(err)
        )
    }

    @Test
    fun wineAudioBridgeServer_stopPreventsStaleWatchdogResurrection() {
        WineAudioBridgeServer.stop()
        assertTrue(WineAudioBridgeServer.start(0))
        assertTrue(WineAudioBridgeServer.isRunning())
        WineAudioBridgeServer.stop(stopWatchdog = true)
        assertFalse("Stopped audio bridge must remain stopped", WineAudioBridgeServer.isRunning())
    }
}
