package com.ruralerides.snapvm.ui.components

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.SnapDiagnosticExportEngine
import com.ruralerides.snapvm.engine.SnapProfileSharingEngine
import com.ruralerides.snapvm.engine.SnapStorageHygieneEngine
import com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosticAndProfileSharingCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var statusText by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pendingImportDiff by remember { mutableStateOf<SnapProfileSharingEngine.ProfileImportPreviewDiff?>(null) }

    val importProfileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val rawText = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            }
            busy = false
            if (rawText.isNullOrBlank()) {
                statusText = "Unable to read selected .snapprofile.json file."
                return@launch
            }
            when (val res = SnapProfileSharingEngine.importProfileFromJson(rawText)) {
                is SnapProfileSharingEngine.ProfileImportResult.Rejected -> {
                    statusText = "Import rejected: ${res.reason}"
                }
                is SnapProfileSharingEngine.ProfileImportResult.Valid -> {
                    val savedFile = File(
                        File(context.filesDir, "imported_profiles"),
                        "${res.profile.profileId.replace(Regex("[^A-Za-z0-9._-]"), "_")}${SnapProfileSharingEngine.FILE_EXTENSION}"
                    )
                    val existing = savedFile.takeIf { it.isFile }?.let {
                        val parsed = SnapProfileSharingEngine.importProfileFromJson(it.readText(Charsets.UTF_8))
                        (parsed as? SnapProfileSharingEngine.ProfileImportResult.Valid)?.profile
                    }
                    pendingImportDiff = SnapProfileSharingEngine.buildImportPreviewDiff(
                        existing = existing,
                        incoming = res.profile,
                        strippedUnsafeEnvKeys = res.strippedUnsafeEnvKeys
                    )
                }
            }
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("diagnostic_and_profile_sharing_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.BugReport,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = "Diagnostics & Shareable Profiles",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Export privacy-scrubbed bug bundles (.zip) or share .snapprofile.json presets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            val result = withContext(Dispatchers.IO) {
                                SnapDiagnosticExportEngine.collectAndBuildLiveDiagnosticBundle(context)
                            }
                            busy = false
                            statusText = "Built ${result.zipFile.name} (${SnapStorageHygieneEngine.formatBytesHuman(result.totalBytes)}, ${result.redactionCount} redactions)."
                            runCatching {
                                val shareIntent = SnapDiagnosticExportEngine.buildShareZipIntent(context, result.zipFile)
                                context.startActivity(Intent.createChooser(shareIntent, "Share Sanitized Bug Report"))
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("export_bug_report_zip_button")
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Export Bug Report (.zip)")
                }

                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            val exported = withContext(Dispatchers.IO) {
                                val auto = SnapUxModeAndAutoDefaultsEngine.resolveForHostDevice(context)
                                val profile = SnapProfileSharingEngine.SnapAppProfile(
                                    profileId = "snapvm_host_${auto.hardwareTier.name.lowercase()}",
                                    engineKind = SnapProfileSharingEngine.ProfileEngineKind.WINE,
                                    name = "SnapVM ${auto.hardwareTier.label} Auto-Tuned Profile",
                                    description = auto.summaryBadge,
                                    runtimeSlot = "bionic_vanilla_wine_x86_64",
                                    gpuBackend = auto.gpuLabel,
                                    dxWrapper = "dxvk",
                                    cpuCoreCount = auto.recommendedQemuCores,
                                    ramMb = auto.recommendedQemuRamMb,
                                    resolutionWidth = 1280,
                                    resolutionHeight = 720,
                                    syncMode = auto.syncModeLabel,
                                    safeEnvVars = mapOf("DXVK_ASYNC" to "1")
                                )
                                SnapProfileSharingEngine.saveProfileToFile(
                                    File(context.filesDir, "exports"),
                                    profile
                                )
                            }
                            busy = false
                            statusText = "Exported ${exported.name} ready to share."
                            runCatching {
                                val shareIntent = SnapDiagnosticExportEngine.buildShareZipIntent(
                                    context = context,
                                    file = exported,
                                    mimeType = "application/json",
                                    subject = "Share SnapVM Profile (${exported.name})"
                                )
                                context.startActivity(Intent.createChooser(shareIntent, "Share .snapprofile.json"))
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("export_snap_profile_button")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Export .snapprofile.json")
                }

                OutlinedButton(
                    onClick = { importProfileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    enabled = !busy,
                    modifier = Modifier.testTag("import_snap_profile_button")
                ) {
                    Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Import Profile")
                }
            }

            statusText?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    pendingImportDiff?.let { diff ->
        AlertDialog(
            onDismissRequest = { pendingImportDiff = null },
            title = { Text("Import Profile Preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${diff.incomingProfile.name} (${diff.incomingProfile.engineKind.label})",
                        fontWeight = FontWeight.Bold
                    )
                    if (diff.strippedUnsafeEnvKeys.isNotEmpty()) {
                        Text(
                            text = "Stripped unsafe env keys: ${diff.strippedUnsafeEnvKeys.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    diff.changedFields.forEach { change ->
                        Text(
                            text = "• ${change.fieldName}: ${change.currentValue} → ${change.incomingValue}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val saved = SnapProfileSharingEngine.saveProfileToFile(
                            File(context.filesDir, "imported_profiles"),
                            diff.incomingProfile
                        )
                        statusText = "Imported profile '${diff.incomingProfile.name}' (${saved.name})."
                        pendingImportDiff = null
                    },
                    modifier = Modifier.testTag("confirm_import_profile_button")
                ) {
                    Text("Confirm Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportDiff = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
