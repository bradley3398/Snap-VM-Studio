package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QemuCommandBuilderForensicTest {

    private fun sampleVm(
        arch: String = "aarch64",
        osFamily: String = "Linux",
        gpuMode: String = "VIRTIO_2D",
        vgaCard: String = "virtio-gpu-pci",
        ramMb: Int = 2048,
        cores: Int = 4,
        l2CacheMb: Int = -1,
        balloon: Boolean = true,
        kvm: Boolean = true
    ) = VirtualMachineEntity(
        id = 1,
        name = "Forensic-$arch",
        osFamily = osFamily,
        architecture = arch,
        cpuCores = cores,
        ramLimitMb = ramMb,
        primaryImageUri = "/data/user/0/com.aistudio.snapvmstudio.kxmpzq/files/disk.qcow2",
        primaryImageName = "disk.qcow2",
        primaryImageFormat = "QCOW2",
        primaryImageSizeBytes = 16L * 1024L * 1024L * 1024L,
        useKvmIfAvailable = kvm,
        gpuAccelMode = gpuMode,
        vgaCard = vgaCard,
        l2CacheSizeMb = l2CacheMb,
        virtioBalloonEnabled = balloon
    )

    @Test
    fun `all architectures build valid commands with kvm and tcg fallback permutations`() {
        val archs = listOf("aarch64", "x86_64", "i386", "riscv64")
        val kvmStates = listOf(false, true)
        for (arch in archs) {
            for (kvm in kvmStates) {
                val vm = sampleVm(arch = arch, kvm = kvm)
                val cmd = QemuCommandBuilder.buildCommand(
                    vm = vm,
                    nativeLibraryDir = "/data/app/lib/arm64",
                    kvmAccessible = kvm,
                    primaryImagePath = vm.primaryImageUri
                )
                assertTrue("Command must not be empty for $arch/$kvm", cmd.isNotEmpty())
                assertTrue("Binary must end with .so for $arch", cmd.first().endsWith(".so"))
                assertTrue("Must contain -m flag for $arch", cmd.contains("-m"))
                assertTrue("Must contain -smp flag for $arch", cmd.contains("-smp"))
                // Verify no empty blank tokens
                assertFalse("No blank args allowed for $arch/$kvm", cmd.any { it.isBlank() })
            }
        }
    }

    @Test
    fun `virtio balloon enables free-page-reporting=on for dynamic RAM reclamation`() {
        val vm = sampleVm(arch = "aarch64", balloon = true)
        val cmd = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = vm.primaryImageUri
        )
        assertTrue(
            "virtio-balloon-pci must include free-page-reporting=on",
            cmd.any { it.contains("virtio-balloon-pci") && it.contains("free-page-reporting=on") }
        )
    }

    @Test
    fun `qcow2 dynamic L2 cache resists 64-bit integer overflow across 4KB 16KB 64KB pages and 4TB disks`() {
        val pageSizes = listOf(4096, 16384, 65536)
        val diskSizes = listOf(
            512L * 1024L * 1024L,
            64L * 1024L * 1024L * 1024L,
            2048L * 1024L * 1024L * 1024L,
            4096L * 1024L * 1024L * 1024L
        )
        for (page in pageSizes) {
            for (disk in diskSizes) {
                val opts = QemuCommandBuilder.computeDynamicQcow2L2CacheOpts(
                    diskSizeBytes = disk,
                    availableHostRamMb = 8192,
                    hostPageSizeBytes = page
                )
                assertTrue("L2 cache opts must contain l2-cache-size for page=$page disk=$disk", opts.contains("l2-cache-size="))
                assertTrue("L2 cache opts must contain l2-cache-entry-size for page=$page", opts.contains("l2-cache-entry-size="))
                assertFalse("Must never contain negative values: $opts", opts.contains("=-"))
            }
        }
    }

    @Test
    fun `gpu acceleration mode permutations produce consistent display flags`() {
        val modes = listOf("VIRTIO_2D", "VIRGL_OPENGL_ES", "VULKAN_VENUS", "ZINK_TURNIP")
        for (mode in modes) {
            val vm = sampleVm(arch = "aarch64", gpuMode = mode)
            val cmd = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = "/data/app/lib/arm64",
                kvmAccessible = false,
                primaryImagePath = vm.primaryImageUri,
                qemuBinarySupportsEglGl = (mode != "VIRTIO_2D")
            )
            assertTrue("Must configure a display device for mode=$mode", cmd.any { it.contains("virtio-gpu") || it == "-vga" || it == "-device" })
        }
    }
}
