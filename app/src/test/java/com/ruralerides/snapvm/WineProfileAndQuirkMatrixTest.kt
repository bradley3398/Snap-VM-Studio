package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WineProfileAndQuirkMatrixTest {

    @Test
    fun `gpu architecture classification accurately separates Adreno 6xx 7xx 8xx Mali and Xclipse`() {
        val dir = Files.createTempDirectory("snapvm_gpu_cls").toFile()
        try {
            val mgr = GpuDriverManager(dir)
            assertEquals(GpuDriverManager.GpuArchitecture.ADRENO_6XX, mgr.classifyGpuArchitecture("Adreno (TM) 650", "", 0x5143).first)
            assertEquals(GpuDriverManager.GpuArchitecture.ADRENO_7XX, mgr.classifyGpuArchitecture("Adreno (TM) 750", "", 0x5143).first)
            assertEquals(GpuDriverManager.GpuArchitecture.ADRENO_8XX, mgr.classifyGpuArchitecture("Adreno (TM) 830", "", 0x5143).first)
            assertEquals(GpuDriverManager.GpuArchitecture.MALI, mgr.classifyGpuArchitecture("Mali-G720 Immortalis MC12", "", 0x13B5).first)
            assertEquals(GpuDriverManager.GpuArchitecture.XCLIPSE, mgr.classifyGpuArchitecture("Samsung Xclipse 940", "", 0x1002).first)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `turnip env enforces mutually exclusive TU_DEBUG and One UI UBWC hint only on Samsung`() {
        val dir = Files.createTempDirectory("snapvm_gpu_matrix").toFile()
        try {
            val mgr = GpuDriverManager(dir)
            val adreno750Samsung = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Adreno (TM) 750",
                vendorId = 0x5143,
                architecture = GpuDriverManager.GpuArchitecture.ADRENO_7XX.name,
                adrenoModelNumber = 750,
                isSamsungOneUi = true
            )
            val quirksBoth = GpuDriverManager.GpuQuirkProfile(
                disableSoftwareBcnEmulation = true,
                tuEnableSsboEmulation = true,
                tuDebugSysmem = true,
                tuDebugGmem = true, // contradictory flag must be stripped!
                enableOneUiUbwcHint = true
            )
            mgr.updateQuirks(quirksBoth)
            assertTrue("sysmem must remain active", mgr.state.value.quirks.tuDebugSysmem)
            assertFalse("gmem must be cleared when sysmem is active", mgr.state.value.quirks.tuDebugGmem)

            val envSysmem = mgr.buildRuntimeEnvironment(
                target = GpuDriverManager.TargetRuntime.WINE_WAYLAND,
                hardwareOverride = adreno750Samsung,
                quirksOverride = mgr.state.value.quirks
            )
            val tuSys = envSysmem["TU_DEBUG"].orEmpty()
            assertTrue("TU_DEBUG must include sysmem: $tuSys", tuSys.contains("sysmem"))
            assertFalse("TU_DEBUG must never combine gmem with sysmem: $tuSys", tuSys.contains("gmem"))
            assertEquals("enable_tp_ubwc_flag_hint=1", envSysmem["FD_DEV_FEATURES"])
            assertEquals("true", envSysmem["tu_enable_ssbo_emulation"])
            assertEquals("1", envSysmem["SNAPVM_DISABLE_SW_BCN_EMULATION"])

            val nonSamsung = adreno750Samsung.copy(isSamsungOneUi = false)
            val nonSamsungQuirks = mgr.computeRecommendedQuirks(nonSamsung)
            assertFalse("Non-Samsung must not set One UI UBWC hint", nonSamsungQuirks.enableOneUiUbwcHint)
            val envNonSamsung = mgr.buildRuntimeEnvironment(
                target = GpuDriverManager.TargetRuntime.WINE_WAYLAND,
                hardwareOverride = nonSamsung,
                quirksOverride = nonSamsungQuirks
            )
            assertFalse("Non-Samsung env must not contain FD_DEV_FEATURES", envNonSamsung.containsKey("FD_DEV_FEATURES"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `mali and xclipse automatically route to Vortek or Zink fallback instead of Turnip`() {
        val dir = Files.createTempDirectory("snapvm_mali_matrix").toFile()
        try {
            val mgr = GpuDriverManager(dir)
            val mali = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Mali-G720",
                vendorId = 0x13B5,
                architecture = GpuDriverManager.GpuArchitecture.MALI.name
            )
            val xclipse = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Samsung Xclipse 950",
                vendorId = 0x1002,
                architecture = GpuDriverManager.GpuArchitecture.XCLIPSE.name
            )
            val maliEnv = mgr.buildRuntimeEnvironment(
                target = GpuDriverManager.TargetRuntime.WINE_WAYLAND,
                hardwareOverride = mali,
                quirksOverride = mgr.computeRecommendedQuirks(mali)
            )
            val xclipseEnv = mgr.buildRuntimeEnvironment(
                target = GpuDriverManager.TargetRuntime.WINE_WAYLAND,
                hardwareOverride = xclipse,
                quirksOverride = mgr.computeRecommendedQuirks(xclipse)
            )

            assertEquals("vortek", maliEnv["SNAPVM_GPU_BACKEND"])
            assertEquals("1", maliEnv["VORTEK_ENABLE_PASSTHROUGH"])
            assertEquals("zink", xclipseEnv["SNAPVM_GPU_BACKEND"])
            assertEquals("zink", xclipseEnv["MESA_LOADER_DRIVER_OVERRIDE"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `driver zip importer rejects windows zip-slip and non-arm64 ELFs while installing valid arm64 ICD`() {
        val dir = Files.createTempDirectory("snapvm_zip_matrix").toFile()
        try {
            val mgr = GpuDriverManager(dir)
            // 1. Windows backslash Zip-Slip
            val winSlipZip = File(dir, "win_slip.zip")
            ZipOutputStream(FileOutputStream(winSlipZip)).use { zos ->
                zos.putNextEntry(ZipEntry("..\\..\\evil.so"))
                zos.write(ByteArray(64))
                zos.closeEntry()
            }
            val slipRes = mgr.importDriverZipFile(GpuDriverManager.DriverSlot.ADRENOTOOLS_X11_WSI, winSlipZip)
            assertFalse("Windows backslash Zip-Slip must be rejected", slipRes.success)

            // 2. Non-ARM64 (x86_64 EM_X86_64=0x3E) ELF rejected
            val badArchZip = File(dir, "x86_driver.zip")
            val x86Elf = ByteArray(64).apply {
                this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
                this[4] = 2; this[5] = 1
                this[18] = 0x3E; this[19] = 0x00 // EM_X86_64
            }
            ZipOutputStream(FileOutputStream(badArchZip)).use { zos ->
                zos.putNextEntry(ZipEntry("libvulkan_x86.so"))
                zos.write(x86Elf)
                zos.closeEntry()
            }
            val badArchRes = mgr.importDriverZipFile(GpuDriverManager.DriverSlot.GLIBC_LINUX_ICD, badArchZip)
            assertFalse("x86_64 ELF must be rejected on arm64-v8a", badArchRes.success)

            // 3. Valid arm64-v8a ELF64 + EM_AARCH64 succeeds and generates glibc ICD JSON
            val goodZip = File(dir, "turnip_arm64.zip")
            val validArm64Elf = ByteArray(64).apply {
                this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
                this[4] = 2 // ELFCLASS64
                this[5] = 1 // ELFDATA2LSB
                this[18] = 0xB7.toByte(); this[19] = 0x00 // EM_AARCH64 (183)
            }
            ZipOutputStream(FileOutputStream(goodZip)).use { zos ->
                zos.putNextEntry(ZipEntry("meta.json"))
                zos.write("""{"name":"Turnip-25.2","driverVersion":"25.2.0","libraryName":"libvulkan_freedreno.so"}""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("libvulkan_freedreno.so"))
                zos.write(validArm64Elf)
                zos.closeEntry()
            }
            val goodRes = mgr.importDriverZipFile(GpuDriverManager.DriverSlot.GLIBC_LINUX_ICD, goodZip)
            assertTrue("Valid ARM64 Turnip ZIP must install cleanly: ${goodRes.error}", goodRes.success)
            val installed = goodRes.installed
            assertNotNull(installed)
            assertNotNull(installed!!.icdJsonAbsolutePath)
            assertTrue("Generated ICD JSON must exist", File(installed.icdJsonAbsolutePath!!).isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
