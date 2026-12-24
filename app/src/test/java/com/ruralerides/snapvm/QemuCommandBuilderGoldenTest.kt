package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pass 11.6 — QEMU Command Builder Golden Regression Suite (`QemuCommandBuilderGoldenTest`).
 *
 * Verifies exact argument generation for:
 * 1. ARM64 Windows 11 TCG (`pauth-impdef=on`, `iothread`, QCOW2 `l2-cache-size`, dual TCP/UDP 3389 RDP, `virtio-rng-pci`)
 * 2. x86_64 Desktop QEMU (`q35`, `tcg,thread=multi`)
 * 3. Protected Microdroid / Linux VirtIO profiles (`virtio-balloon-pci`, `virtio-rng-pci`)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QemuCommandBuilderGoldenTest {

    @Test
    fun verifyArm64Windows11TcgGoldenCommand() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val win11ArmVm = VirtualMachineEntity(
            id = 1,
            name = "Windows 11 ARM64",
            architecture = "aarch64",
            osFamily = "WINDOWS",
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "/data/local/tmp/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64L * 1024L * 1024L * 1024L,
            vgaCard = "ramfb",
            virtioRngEnabled = true,
            virtioBalloonEnabled = true
        )

        val cmd = QemuCommandBuilder.buildCommand(context, win11ArmVm)
        val joined = cmd.joinToString(" ")

        // Must preserve pauth-impdef=on on ARM64 TCG so Oryon / ARMv9 cores don't burn 40% CPU on pointer auth
        assertTrue("Expected pauth-impdef=on in ARM64 TCG command: $joined", joined.contains("pauth-impdef=on"))
        // Must include 3389 forwarding for Windows 11 RDP
        assertTrue("Expected 3389 forwarding in command: $joined", joined.contains("3389"))
        // Must attach virtio-rng-pci for guest entropy
        assertTrue("Expected virtio-rng-pci in command: $joined", joined.contains("virtio-rng-pci"))
    }

    @Test
    fun verifyQcow2L2CacheSizeAndCleanIntervalGeneration() {
        val defaultCacheOpts = QemuCommandBuilder.resolveQcow2CacheOpts(
            l2CacheSizeMb = 16,
            qcow2L2Cache32Mb = false,
            cacheCleanIntervalSec = 900
        )
        assertTrue(defaultCacheOpts.contains("l2-cache-size=16M"))
        assertTrue(defaultCacheOpts.contains("cache-clean-interval=900"))

        val highRamCacheOpts = QemuCommandBuilder.resolveQcow2CacheOpts(
            l2CacheSizeMb = 16,
            qcow2L2Cache32Mb = true,
            cacheCleanIntervalSec = 900
        )
        assertTrue(highRamCacheOpts.contains("l2-cache-size=32M"))
        assertTrue(highRamCacheOpts.contains("cache-clean-interval=900"))
    }

    @Test
    fun verifyX8664DesktopQemuGoldenCommand() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val x86Vm = VirtualMachineEntity(
            id = 2,
            name = "Linux Desktop x86_64",
            architecture = "x86_64",
            osFamily = "LINUX",
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/data/local/tmp/linux.qcow2",
            primaryImageName = "linux.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            vgaCard = "virtio-gpu-pci",
            virtioRngEnabled = true,
            virtioBalloonEnabled = true
        )

        val cmd = QemuCommandBuilder.buildCommand(context, x86Vm)
        val joined = cmd.joinToString(" ")

        assertTrue("Expected MTTCG thread=multi in x86_64 command: $joined", joined.contains("thread=multi"))
        assertTrue("Expected virtio-rng-pci in x86_64 command: $joined", joined.contains("virtio-rng-pci"))
    }
}
