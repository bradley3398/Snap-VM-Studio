package com.ruralerides.snapvm.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * First-party branding, GPLv2 source availability offer, open-source license ledger,
 * trademark non-affiliation clause, and user responsibility disclaimer for SnapVM Studio v79.
 */
object SnapLegalNotices {
    const val APP_BRAND_NAME = "SnapVM Studio"
    const val APP_VERSION_LABEL = "v79.0.0 (Build 79)"
    const val AUTHOR_ATTRIBUTION = "Bradley Callison / Rural ERides"
    const val GITHUB_REPO_URL = "https://github.com/bradley3398/Snap-VM-Studio"
    const val QEMU_PATCHES_URL = "https://github.com/bradley3398/Snap-VM-Studio/tree/main/qemu-patches/11.2.0"

    const val GPLV2_SOURCE_OFFER =
        "SnapVM Studio distributes and builds upon GNU GPL-2.0-only software including QEMU 11.2.0. " +
            "All upstream QEMU copyright notices are preserved, and all SnapVM Studio modifications are dated and " +
            "published under qemu-patches/11.2.0/ in our public GitHub repository. A complete machine-readable " +
            "corresponding source copy is available for at least three (3) years from distribution in accordance " +
            "with GNU GPL v2 Section 3(b) and GNU LGPL v2.1 Section 4(b)."

    const val TRADEMARK_NON_AFFILIATION_CLAUSE =
        "SnapVM Studio is an independent open-source project by Bradley Callison / Rural ERides. " +
            "It is NOT affiliated with, sponsored by, endorsed by, or forked as an official product of " +
            "QEMU, WineHQ, Valve, Microsoft, Google, Canonical, Arch Linux, Debian, Fedora, Alpine Linux, Termux, or Winlator. " +
            "All third-party names and trademarks remain the property of their respective owners."

    const val USER_RESPONSIBILITY_DISCLAIMER =
        "Users are solely responsible for obtaining legal licenses for any operating system ISOs, disk images, " +
            "drivers, or Windows/Linux software they install. SnapVM Studio provides no copyrighted OS images. " +
            "Heavy virtualization generates heat and battery drain; monitor device thermals during extended sessions. " +
            "Software is provided \"AS IS\", WITHOUT WARRANTY OF ANY KIND, express or implied."

    data class LicenseLedgerEntry(
        val project: String,
        val license: String,
        val role: String
    )

    val UPSTREAM_LEDGER: List<LicenseLedgerEntry> = listOf(
        LicenseLedgerEntry("QEMU 11.2.0", "GPL-2.0-only", "Full-system virtualization runtime (with qemu-patches/11.2.0/)"),
        LicenseLedgerEntry("PRoot", "GPL-2.0-or-later", "Rootless userspace filesystem & syscall engine for SnapVM Linux"),
        LicenseLedgerEntry("Wine & Proton ARM64EC", "LGPL-2.1-or-later", "SnapVM Compatibility Layer runtime"),
        LicenseLedgerEntry("Mesa 3D (Turnip / Zink / LLVMpipe)", "MIT", "Vulkan & OpenGL drivers"),
        LicenseLedgerEntry("Box64 & FEX-Emu", "MIT", "x86/x86_64 dynamic translation for ARM64"),
        LicenseLedgerEntry("X.Org / X11R6", "MIT", "Display protocol powering SnapVM Display"),
        LicenseLedgerEntry("PulseAudio", "LGPL-2.1-or-later", "Audio bridge powering SnapVM Audio"),
        LicenseLedgerEntry("TianoCore EDK2 & SeaBIOS", "BSD-2-Clause-Patent / LGPL-3.0", "UEFI & legacy BIOS firmware for SnapUEFI"),
        LicenseLedgerEntry("Linux Distributions (Debian / Arch / Fedora / Alpine)", "GPL-2.0 / Mixed OSS", "User-installed guest rootfs environments")
    )
}

@Composable
fun SnapLegalComplianceSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    fun openExternal(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("legal_compliance_section"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Gavel, contentDescription = "Legal and Open-Source Notices", tint = primary)
                Column {
                    Text(
                        text = "${SnapLegalNotices.APP_BRAND_NAME} ${SnapLegalNotices.APP_VERSION_LABEL}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Legal, Open-Source Licenses & Non-Affiliation Clause",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 1. GPLv2 Source Offer
            LegalBlock(
                title = "1. GPLv2 Written Source Availability Offer",
                body = SnapLegalNotices.GPLV2_SOURCE_OFFER
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { openExternal(SnapLegalNotices.GITHUB_REPO_URL) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("legal_open_github_btn")
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = "Open GitHub Repository", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("GitHub Repo", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { openExternal(SnapLegalNotices.QEMU_PATCHES_URL) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("legal_open_qemu_patches_btn")
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = "Open QEMU 11.2.0 Patches", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("QEMU Patches", fontSize = 12.sp)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            // 2. Upstream Attribution Ledger
            Text(
                text = "2. Open-Source Attribution & License Ledger",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = secondary
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SnapLegalNotices.UPSTREAM_LEDGER.forEach { entry ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(entry.project, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(entry.license, color = primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                text = entry.role,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

            // 3. Trademark & Non-Affiliation
            LegalBlock(
                title = "3. Trademark & Non-Affiliation Clause",
                body = SnapLegalNotices.TRADEMARK_NON_AFFILIATION_CLAUSE
            )

            // 4. User Responsibility & Hardware Disclaimer
            LegalBlock(
                title = "4. User Responsibility & Hardware Disclaimer",
                body = SnapLegalNotices.USER_RESPONSIBILITY_DISCLAIMER
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = "First-Party Authorship", tint = secondary, modifier = Modifier.size(16.dp))
                Text(
                    text = "Original First-Party Components: SnapVM Studio, SnapVM Display, SnapVM Audio, SnapVM Linux, SnapVM Compatibility Layer & SnapUEFI • ${SnapLegalNotices.AUTHOR_ATTRIBUTION}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LegalBlock(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 17.sp
        )
    }
}
