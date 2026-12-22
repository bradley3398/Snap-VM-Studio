package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.BionicSoRepositoryManager
import com.ruralerides.snapvm.engine.SnappyAutoDownloader
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BionicSoLinkerHardeningTest {

    @Test
    fun termuxSonameMappings_fixLibllvmAndCoverRequiredRuntimeLibs() {
        val cases = mapOf(
            "libLLVM.so" to "libllvm",
            "libLLVM-19.so" to "libllvm",
            "libLLVM-19.1.so" to "libllvm",
            "libSPIRV-Tools-shared.so" to "spirv-tools",
            "libSPIRV-Tools.so" to "spirv-tools",
            "libSPIRV.so" to "glslang",
            "libglslang.so" to "glslang",
            "libandroid-glob.so" to "libandroid-glob",
            "libandroid-posix-semaphore.so" to "libandroid-posix-semaphore",
            "libandroid-execinfo.so" to "libandroid-execinfo",
            "libandroid-shmem.so" to "libandroid-shmem",
            "libandroid-sysvshm.so" to "libandroid-shmem",
            "libandroid-support.so" to "libandroid-support",
            "libiconv.so" to "libiconv",
            "libiconv.so.2" to "libiconv",
            "libintl.so" to "gettext",
            "libintl.so.8" to "gettext",
            "libbz2.so" to "libbz2",
            "libbz2.so.1.0" to "libbz2",
            "liblzma.so" to "xz-utils",
            "liblzma.so.5" to "xz-utils",
            "libzstd.so" to "zstd",
            "libzstd.so.1" to "zstd"
        )
        for ((soname, expectedPkg) in cases) {
            assertEquals(
                "Expected $soname -> $expectedPkg",
                expectedPkg,
                BionicSoRepositoryManager.mapSonameToTermuxPackage(soname)
            )
        }
    }

    @Test
    fun parseAndResolveTransitiveDepends_handlesProvidesCyclesAndSkipsBasePackages() {
        val index = """
            Package: mesa
            Version: 24.3.0
            Filename: pool/main/m/mesa/mesa_24.3.0_aarch64.deb
            Size: 123456
            Depends: libllvm (>= 19.0), spirv-tools, bash, libc, libzstd
            Description: Mesa graphics library

            Package: libllvm
            Version: 19.1.0
            Filename: pool/main/l/libllvm/libllvm_19.1.0_aarch64.deb
            Size: 987654
            Depends: libzstd, libandroid-support, libxml2 | libxml2-legacy, coreutils
            Provides: libllvm-19
            Description: LLVM shared library

            Package: spirv-tools
            Version: 2024.3
            Filename: pool/main/s/spirv-tools/spirv-tools_2024.3_aarch64.deb
            Size: 55555
            Depends: mesa
            Description: SPIR-V tools

            Package: libzstd
            Version: 1.5.6
            Filename: pool/main/z/zstd/zstd_1.5.6_aarch64.deb
            Size: 44444
            Provides: zstd-lib
            Description: Zstandard compression

            Package: libandroid-support
            Version: 29
            Filename: pool/main/liba/libandroid-support/libandroid-support_29_aarch64.deb
            Size: 11111
            Description: Android C library support

            Package: libcustomfoo
            Version: 1.0.0
            Filename: pool/main/libc/libcustomfoo/libcustomfoo_1.0.0_aarch64.deb
            Size: 2222
            Provides: libfoo-abi
            Description: Custom library
        """.trimIndent()

        val catalog = BionicSoRepositoryManager.parseTermuxPackagesText(
            index,
            "https://packages.termux.dev/apt/termux-main"
        )
        assertEquals(6, catalog.size)
        val llvmEntry = catalog.first { it.packageName == "libllvm" }
        assertTrue(llvmEntry.provides.contains("libllvm-19"))
        assertTrue(llvmEntry.depends.contains("libxml2"))
        assertTrue(llvmEntry.depends.contains("libxml2-legacy"))

        val resolved = BionicSoRepositoryManager.resolveTransitiveTermuxDependencies(
            requestedPackages = listOf("mesa"),
            catalog = catalog
        )
        val names = resolved.map { it.packageName }
        assertTrue("Expected mesa in $names", "mesa" in names)
        assertTrue("Expected libllvm in $names", "libllvm" in names)
        assertTrue("Expected spirv-tools in $names", "spirv-tools" in names)
        assertTrue("Expected libzstd in $names", "libzstd" in names)
        assertTrue("Expected libandroid-support in $names", "libandroid-support" in names)
        assertFalse("bash must be skipped", "bash" in names)
        assertFalse("coreutils must be skipped", "coreutils" in names)
        assertFalse("libc must be skipped", "libc" in names)

        // Dynamic catalog fallback via Provides and package name
        assertEquals(
            "libcustomfoo",
            BionicSoRepositoryManager.resolveTermuxPackageWithCatalogFallback("libfoo-abi.so.2", catalog)
        )
        assertEquals(
            "libcustomfoo",
            BionicSoRepositoryManager.resolveTermuxPackageWithCatalogFallback("libcustomfoo-1.so", catalog)
        )
    }

    @Test
    fun healSoSymlinks_cleansDanglingLinksAndCreatesHyphenAndDotAliases() {
        val tempRoot = Files.createTempDirectory("snapvm_heal_links_test").toFile()
        try {
            val bionicDir = BionicSoRepositoryManager.arm64BionicDir(tempRoot)
            File(bionicDir, "libLLVM-19.so").writeBytes(ByteArray(128) { 0x42 })
            File(bionicDir, "libbar.so.1.2.3").writeBytes(ByteArray(128) { 0x24 })
            val danglingPath = File(bionicDir, "libdead.so.1").toPath()
            Files.createSymbolicLink(danglingPath, Paths.get("nonexistent_target.so"))
            assertTrue(Files.isSymbolicLink(danglingPath))

            val healed = BionicSoRepositoryManager.healSoSymlinks(tempRoot)
            assertTrue("Expected at least 5 healed actions, got $healed", healed >= 5)
            assertFalse("Dangling symlink should be deleted", Files.isSymbolicLink(danglingPath))
            assertTrue("Hyphenated alias libLLVM.so missing", File(bionicDir, "libLLVM.so").exists())
            assertTrue("Dot alias libbar.so missing", File(bionicDir, "libbar.so").exists())
            assertTrue("Dot alias libbar.so.1 missing", File(bionicDir, "libbar.so.1").exists())
            assertTrue("Dot alias libbar.so.1.2 missing", File(bionicDir, "libbar.so.1.2").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun installLibrariesFromArchive_failsExplicitlyOnZeroSoArchive() {
        val tempRoot = Files.createTempDirectory("snapvm_zero_so_test").toFile()
        try {
            val tgz = File(tempRoot, "llvm_cli_only.tar.gz")
            ByteArrayOutputStream().use { bos ->
                GZIPOutputStream(bos).use { gz ->
                    TarArchiveOutputStream(gz).use { tos ->
                        val payload = "#!/bin/sh\necho llvm\n".toByteArray(StandardCharsets.UTF_8)
                        val entry = TarArchiveEntry("usr/bin/clang")
                        entry.size = payload.size.toLong()
                        tos.putArchiveEntry(entry)
                        tos.write(payload)
                        tos.closeArchiveEntry()
                    }
                }
                tgz.writeBytes(bos.toByteArray())
            }

            val res = BionicSoRepositoryManager.installLibrariesFromArchiveOrFile(tempRoot, tgz, "llvm.tar.gz")
            assertTrue("0-.so archive must return failure instead of silent success", res.isFailure)
            val msg = res.exceptionOrNull()?.message.orEmpty()
            assertTrue("Error should mention 0 installable .so libraries and libllvm: $msg",
                msg.contains("0 installable .so") && msg.contains("libllvm")
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun fexCoreAutoWiring_discoversWineFexcoreDllsDirAndSetsHodll() {
        val filesDir = Files.createTempDirectory("snapvm_fex_wire_test").toFile()
        try {
            val fexSys32 = File(filesDir, "wine_fexcore_dlls/system32").apply { mkdirs() }
            val fakeDll = ByteArray(16 * 1024) { 0x5A }
            File(fexSys32, "libarm64ecfex.dll").writeBytes(fakeDll)
            val prefixDir = File(filesDir, "wine_prefixes/wine_prefix_vm_1").apply { mkdirs() }
            val wineRoot = File(filesDir, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }

            val probe = WineEngineFutureGuard.detectTranslatorModules(
                wineRoot = wineRoot,
                prefixDir = prefixDir,
                preferArm64Ec = true
            )
            assertTrue("Should discover libarm64ecfex.dll inside wine_fexcore_dlls/system32", probe.hasArm64EcFex)
            assertEquals("libarm64ecfex.dll", probe.resolvedHodll64Env)
            assertNull("32-bit WoW64 HODLL must never be set to 64-bit libarm64ecfex.dll", probe.resolvedHodllEnv)

            val env = mutableMapOf<String, String>()
            WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                wineRoot = wineRoot,
                prefixDir = prefixDir,
                env = env,
                preferArm64Ec = true
            )
            assertEquals("libarm64ecfex.dll", env["HODLL64"])
            assertNull("HODLL must stay unset when only 64-bit libarm64ecfex.dll is installed", env["HODLL"])

            val sync = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDlls(
                wineRoot = wineRoot,
                prefixDir = prefixDir
            )
            assertTrue("Should copy libarm64ecfex.dll into prefix system32", "libarm64ecfex.dll" in sync.copiedDlls)
            assertTrue(File(prefixDir, "drive_c/windows/system32/libarm64ecfex.dll").length() == fakeDll.size.toLong())
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun snappyAutoDownloader_usesRealBinaryUrlsAndResolvesGitlabReleases() {
        val allSpecs = SnappyAutoDownloader.listExtensionsByCategory()
        assertTrue(allSpecs.isNotEmpty())
        val forbidden = listOf(
            "github.com/FEX-Emu/FEX",
            "dl.winehq.org/wine/source/",
            "Vulkan-Loader/tags",
            "ValveSoftware/Proton/releases"
        )
        for (spec in allSpecs) {
            for (bad in forbidden) {
                assertFalse(
                    "Spec ${spec.id} primary URL must not contain $bad: ${spec.downloadUrl}",
                    spec.downloadUrl.contains(bad, ignoreCase = true)
                )
            }
        }

        val apiUrl = SnappyAutoDownloader.resolveGitlabApiUrlForReleasePage(
            "https://gitlab.com/Ph42oN/dxvk-gplasync/-/releases"
        )
        assertEquals(
            "https://gitlab.com/api/v4/projects/Ph42oN%2Fdxvk-gplasync/releases",
            apiUrl
        )

        val mockReleases = JSONArray().put(
            JSONObject().put(
                "assets",
                JSONObject().put(
                    "links",
                    JSONArray().put(
                        JSONObject()
                            .put("name", "dxvk-gplasync-v2.5.3-1.tar.gz")
                            .put("direct_asset_url", "https://gitlab.com/Ph42oN/dxvk-gplasync/-/raw/main/releases/dxvk-gplasync-v2.5.3-1.tar.gz")
                    )
                )
            )
        )
        val picked = SnappyAutoDownloader.pickBestGitlabReleaseAssetUrl(mockReleases, "dxvk_gplasync.tar.gz")
        assertNotNull(picked)
        assertTrue(picked!!.endsWith(".tar.gz"))
    }
}
