package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.nio.charset.StandardCharsets

data class LinuxCloudInitConfig(
    val username: String = "snapvm",
    val password: String = "snapvm",
    val sshPublicKey: String = "",
    val hostname: String = "snapvm-linux"
)

data class GeneratedCloudInitResult(
    val userData: String,
    val metaData: String,
    val isoFile: File
)

/**
 * Generates standard Cloud-Init `user-data` + `meta-data` files packaged into a `cidata`
 * (`CIDATA` volume label) ISO image under `filesDir/cloudinit/` for zero-touch Linux provisioning.
 */
object LinuxCloudInitGenerator {

    fun buildMetaData(config: LinuxCloudInitConfig): String {
        val host = config.hostname.trim()
            .replace(Regex("[^A-Za-z0-9-]"), "-")
            .trim('-')
            .ifBlank { "snapvm-linux" }
        return """
            instance-id: iid-$host-${System.currentTimeMillis() / 1000L}
            local-hostname: $host
        """.trimIndent() + "\n"
    }

    fun buildUserData(config: LinuxCloudInitConfig): String {
        val user = config.username.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "")
            .ifBlank { "snapvm" }
        val pass = config.password
        val sshKey = config.sshPublicKey.trim()

        return buildString {
            appendLine("#cloud-config")
            appendLine("hostname: ${config.hostname.trim().ifBlank { "snapvm-linux" }}")
            appendLine("manage_etc_hosts: true")
            appendLine("users:")
            appendLine("  - default")
            appendLine("  - name: $user")
            appendLine("    groups: sudo,wheel,adm,video,render")
            appendLine("    shell: /bin/bash")
            appendLine("    sudo: ALL=(ALL) NOPASSWD:ALL")
            if (pass.isNotEmpty()) {
                appendLine("    lock_passwd: false")
            }
            if (sshKey.isNotEmpty()) {
                appendLine("    ssh_authorized_keys:")
                appendLine("      - $sshKey")
            }
            if (pass.isNotEmpty()) {
                appendLine("ssh_pwauth: true")
                appendLine("chpasswd:")
                appendLine("  expire: false")
                appendLine("  list: |")
                appendLine("    $user:${pass.replace("\n", "")}")
            }
            appendLine("package_update: false")
        }
    }

    fun generateIsoForVm(
        context: Context,
        vmTag: String,
        config: LinuxCloudInitConfig
    ): GeneratedCloudInitResult {
        val dir = File(context.filesDir, "cloudinit").apply { mkdirs() }
        val safeTag = vmTag.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "linux_vm" }
        val outIso = File(dir, "cidata_${safeTag}.iso")
        val userData = buildUserData(config)
        val metaData = buildMetaData(config)
        val res = IsoImagePackager.packageRawFilesToIso(
            rawFiles = mapOf(
                "user-data" to userData.toByteArray(StandardCharsets.UTF_8),
                "meta-data" to metaData.toByteArray(StandardCharsets.UTF_8)
            ),
            outputIsoFile = outIso,
            volumeLabel = "CIDATA"
        )
        return GeneratedCloudInitResult(
            userData = userData,
            metaData = metaData,
            isoFile = res.isoFile
        )
    }
}
