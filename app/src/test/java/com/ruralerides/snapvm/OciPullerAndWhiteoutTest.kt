package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapOciAndPackageEngine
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OciPullerAndWhiteoutTest {

    private fun buildTarBytes(gzip: Boolean, builder: (TarArchiveOutputStream) -> Unit): ByteArray {
        val rawOut = ByteArrayOutputStream()
        val stream = if (gzip) GzipCompressorOutputStream(rawOut) else rawOut
        TarArchiveOutputStream(stream).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            builder(tar)
            tar.finish()
        }
        return rawOut.toByteArray()
    }

    private fun addFile(tar: TarArchiveOutputStream, name: String, content: String) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val entry = TarArchiveEntry(name)
        entry.size = bytes.size.toLong()
        entry.mode = 0b110_100_100 // 0644
        tar.putArchiveEntry(entry)
        tar.write(bytes)
        tar.closeArchiveEntry()
    }

    @Test
    fun `parses OCI references and Bearer WWW-Authenticate challenges with quoted and unquoted tokens`() {
        val deb = SnapOciAndPackageEngine.parseOciReference("debian:trixie")
        assertEquals("registry-1.docker.io", deb.registryHost)
        assertEquals("library/debian", deb.repository)
        assertEquals("trixie", deb.tag)

        val ghcr = SnapOciAndPackageEngine.parseOciReference("ghcr.io/linuxserver/code-server:latest")
        assertEquals("ghcr.io", ghcr.registryHost)
        assertEquals("linuxserver/code-server", ghcr.repository)
        assertEquals("latest", ghcr.tag)

        val challenge = SnapOciAndPackageEngine.parseBearerChallenge(
            """Bearer realm="https://auth.docker.io/token",service="registry.docker.io",scope=repository:library/debian:pull"""
        )
        assertEquals("https://auth.docker.io/token", challenge["realm"])
        assertEquals("registry.docker.io", challenge["service"])
        assertEquals("repository:library/debian:pull", challenge["scope"])
    }

    @Test
    fun `selects linux arm64 v8 manifest from multi-arch OCI index and rejects amd64-only`() {
        val multiArchIndex = """
            {
              "schemaVersion": 2,
              "mediaType": "application/vnd.oci.image.index.v1+json",
              "manifests": [
                {"mediaType":"application/vnd.oci.image.manifest.v1+json","digest":"sha256:aaaa","platform":{"os":"linux","architecture":"amd64"}},
                {"mediaType":"application/vnd.oci.image.manifest.v1+json","digest":"sha256:bbbb","platform":{"os":"linux","architecture":"arm","variant":"v7"}},
                {"mediaType":"application/vnd.oci.image.manifest.v1+json","digest":"sha256:cccc","platform":{"os":"linux","architecture":"arm64","variant":"v8"}}
              ]
            }
        """.trimIndent()
        val selected = SnapOciAndPackageEngine.selectArm64ManifestDigest(multiArchIndex)
        assertNotNull(selected)
        assertEquals("sha256:cccc", selected!!.digest)
        assertEquals("arm64", selected.architecture)

        val amdOnly = """{"manifests":[{"digest":"sha256:1111","platform":{"os":"linux","architecture":"amd64"}}]}"""
        assertNull(SnapOciAndPackageEngine.selectArm64ManifestDigest(amdOnly))
    }

    @Test
    fun `handles gzipped and uncompressed tar layers plus wh entry and wh opq whiteouts`() {
        val rootfs = Files.createTempDirectory("snapvm_oci_whiteout").toFile()
        try {
            val baseLayer = buildTarBytes(gzip = true) { tar ->
                addFile(tar, "etc/old.conf", "legacy=1")
                addFile(tar, "etc/keep.conf", "keep=1")
                addFile(tar, "var/cache/a.tmp", "a")
                addFile(tar, "var/cache/b.tmp", "b")
            }
            SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(baseLayer), rootfs, isGzipped = true)
            assertTrue(File(rootfs, "etc/old.conf").isFile)
            assertTrue(File(rootfs, "etc/keep.conf").isFile)
            assertTrue(File(rootfs, "var/cache/a.tmp").isFile)

            // Layer 2 is UNCOMPRESSED tar passed with isGzipped=true (tests magic-byte auto-detection!)
            val upperLayer = buildTarBytes(gzip = false) { tar ->
                addFile(tar, "etc/.wh.old.conf", "")
                addFile(tar, "var/cache/.wh..wh..opq", "")
                addFile(tar, "var/cache/fresh.tmp", "fresh")
            }
            SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(upperLayer), rootfs, isGzipped = true)

            assertFalse(".wh.old.conf must delete etc/old.conf", File(rootfs, "etc/old.conf").exists())
            assertTrue("etc/keep.conf must survive", File(rootfs, "etc/keep.conf").isFile)
            assertFalse(".wh..wh..opq must wipe old var/cache/a.tmp", File(rootfs, "var/cache/a.tmp").exists())
            assertFalse(".wh..wh..opq must wipe old var/cache/b.tmp", File(rootfs, "var/cache/b.tmp").exists())
            assertTrue("New file after opaque whiteout must exist", File(rootfs, "var/cache/fresh.tmp").isFile)
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun `rejects tar-slip escaping relative symlinks escaping hardlinks and bad sha256`() {
        val rootfs = Files.createTempDirectory("snapvm_oci_sec").toFile()
        try {
            // 1. Path traversal entry
            val slipTar = buildTarBytes(gzip = false) { tar ->
                addFile(tar, "../../etc/shadow", "pwned")
            }
            val slipFailed = runCatching {
                SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(slipTar), rootfs, isGzipped = false)
            }.exceptionOrNull() is SecurityException
            assertTrue("Tar-Slip ../ entry must throw SecurityException", slipFailed)

            // 2. Escaping relative symlink
            val symTar = buildTarBytes(gzip = false) { tar ->
                val e = TarArchiveEntry("usr/bin/escape", TarArchiveEntry.LF_SYMLINK)
                e.linkName = "../../../../etc/passwd"
                tar.putArchiveEntry(e)
                tar.closeArchiveEntry()
            }
            val symFailed = runCatching {
                SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(symTar), rootfs, isGzipped = false)
            }.exceptionOrNull() is SecurityException
            assertTrue("Escaping relative symlink must throw SecurityException", symFailed)

            // 3. Escaping Windows-backslash hardlink
            val hardlinkTar = buildTarBytes(gzip = false) { tar ->
                val e = TarArchiveEntry("usr/bin/hl", TarArchiveEntry.LF_LINK)
                e.linkName = "..\\..\\etc\\passwd"
                tar.putArchiveEntry(e)
                tar.closeArchiveEntry()
            }
            val hlFailed = runCatching {
                SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(hardlinkTar), rootfs, isGzipped = false)
            }.exceptionOrNull() is SecurityException
            assertTrue("Escaping backslash hardlink must throw SecurityException", hlFailed)

            // 4. SHA-256 verification
            val blob = File(rootfs, "layer.bin").apply { writeText("hello-oci-layer") }
            val digestHex = MessageDigest.getInstance("SHA-256")
                .digest("hello-oci-layer".toByteArray())
                .joinToString("") { "%02x".format(it) }
            assertTrue(SnapOciAndPackageEngine.verifyFileSha256(blob, "sha256:$digestHex"))
            assertFalse(SnapOciAndPackageEngine.verifyFileSha256(blob, "sha256:${"0".repeat(64)}"))
        } finally {
            rootfs.deleteRecursively()
        }
    }
}
