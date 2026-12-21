package com.ruralerides.snapvm.ui.components

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.BionicSoRepositoryManager
import com.ruralerides.snapvm.engine.CustomGithubFeedResult
import com.ruralerides.snapvm.engine.CustomSoFileEntry
import com.ruralerides.snapvm.engine.SoDependencyScanReport
import com.ruralerides.snapvm.engine.SoInstallResult
import com.ruralerides.snapvm.engine.TermuxAptPackageEntry
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import com.ruralerides.snapvm.ui.SnapVmUiCopy
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class SoLinkerInitialTab(val title: String, val simpleTitle: String) {
    CATALOG("Termux Catalog", "Recommended Files"),
    AUTOFIX("Auto-Fix & Scan", "Scan & Auto-Fix"),
    URL_GITHUB("URL & GitHub", "Direct Link / File"),
    INSTALLED("Installed (.so)", "Installed Files")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineSoLibrariesLinkerSheet(
    filesDir: File,
    nativeLibraryDir: String,
    isAdvancedMode: Boolean = false,
    initialTab: SoLinkerInitialTab = SoLinkerInitialTab.AUTOFIX,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var activeTab by remember { mutableStateOf(initialTab) }
    var refreshTick by remember { mutableIntStateOf(0) }

    // Operation state
    var isBusy by remember { mutableStateOf(false) }
    var cancelRequested by remember { mutableStateOf(false) }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var progressLabel by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var interruptedRetryAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Catalog state
    var catalogEntries by remember { mutableStateOf<List<TermuxAptPackageEntry>>(emptyList()) }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogNotice by remember { mutableStateOf<String?>(null) }
    var catalogCooldownSec by remember { mutableIntStateOf(0) }
    var catalogSearch by remember { mutableStateOf("") }
    var selectedPackNames by remember {
        mutableStateOf(
            setOf("openssl", "gnutls", "freetype", "fontconfig", "vulkan-loader-generic", "libx11", "zlib")
        )
    }

    // Dependency scan & installed files
    var scanReport by remember { mutableStateOf<SoDependencyScanReport?>(null) }
    var installedFiles by remember { mutableStateOf<List<CustomSoFileEntry>>(emptyList()) }
    var bundledNativeSoFiles by remember { mutableStateOf<List<CustomSoFileEntry>>(emptyList()) }

    // URL & custom GitHub state
    var directUrlDraft by remember { mutableStateOf("") }
    var githubRepoDraft by remember { mutableStateOf("") }
    var savedGithubRepos by remember {
        mutableStateOf(BionicSoRepositoryManager.loadCustomGithubRepos(context))
    }
    var selectedGithubRepo by remember { mutableStateOf<String?>(savedGithubRepos.firstOrNull()) }
    var githubFeedResult by remember { mutableStateOf<CustomGithubFeedResult?>(null) }
    var githubFeedLoading by remember { mutableStateOf(false) }
    var githubCooldownSec by remember { mutableIntStateOf(0) }

    LaunchedEffect(catalogCooldownSec) {
        while (catalogCooldownSec > 0) {
            delay(1000L)
            catalogCooldownSec = (catalogCooldownSec - 1).coerceAtLeast(0)
        }
    }

    LaunchedEffect(githubCooldownSec) {
        while (githubCooldownSec > 0) {
            delay(1000L)
            githubCooldownSec = (githubCooldownSec - 1).coerceAtLeast(0)
        }
    }

    fun runScanAndReload() {
        scope.launch {
            val wineRoot = File(filesDir, "wine_rootfs").takeIf { it.isDirectory }
            val catalogSnapshot = catalogEntries
            val report = withContext(Dispatchers.IO) {
                BionicSoRepositoryManager.scanSoDependencies(
                    filesDir = filesDir,
                    nativeLibraryDir = nativeLibraryDir,
                    wineRootfs = wineRoot,
                    cachedCatalog = catalogSnapshot
                )
            }
            val files = withContext(Dispatchers.IO) {
                BionicSoRepositoryManager.listInstalledCustomSoFiles(filesDir, inspectElfs = false)
            }
            val bundled = withContext(Dispatchers.IO) {
                BionicSoRepositoryManager.listBundledNativeSoFiles(nativeLibraryDir)
            }
            scanReport = report
            installedFiles = files
            bundledNativeSoFiles = bundled
        }
    }

    fun loadCatalog(forceRefresh: Boolean) {
        if (catalogLoading) return
        scope.launch {
            catalogLoading = true
            val res = withContext(Dispatchers.IO) {
                BionicSoRepositoryManager.fetchTermuxCatalog(context.cacheDir, forceRefresh = forceRefresh)
            }
            catalogLoading = false
            res.onSuccess { fetched ->
                catalogEntries = fetched.entries
                catalogNotice = fetched.noticeMessage ?: if (fetched.fromCache) {
                    "Showing cached library catalog (updates automatically every 60 minutes)."
                } else {
                    "Loaded ${fetched.entries.size} Termux aarch64 packages."
                }
                if (fetched.cooldownRemainingSec > 0) {
                    catalogCooldownSec = fetched.cooldownRemainingSec
                } else if (forceRefresh) {
                    catalogCooldownSec = 30
                }
                runScanAndReload()
            }.onFailure { err ->
                catalogNotice = "Could not load online catalog: ${err.message ?: "network error"}"
            }
        }
    }

    fun loadGithubRepo(ownerRepo: String, forceRefresh: Boolean) {
        if (githubFeedLoading) return
        scope.launch {
            githubFeedLoading = true
            val res = withContext(Dispatchers.IO) {
                BionicSoRepositoryManager.fetchCustomGithubRepoReleases(context.cacheDir, ownerRepo, forceRefresh)
            }
            githubFeedLoading = false
            res.onSuccess { feed ->
                githubFeedResult = feed
                if (feed.cooldownRemainingSec > 0) {
                    githubCooldownSec = feed.cooldownRemainingSec
                } else if (forceRefresh) {
                    githubCooldownSec = 30
                }
            }.onFailure { err ->
                statusMessage = "GitHub fetch error ($ownerRepo): ${err.message ?: "Request failed"}"
            }
        }
    }

    fun formatInstallSummary(res: SoInstallResult): String {
        val base = "Installed ${res.installedCount} library file(s) " +
            "(ARM64: ${res.arm64BionicCount}, x86_64: ${res.x86_64Count}, x86_32: ${res.x86_32Count})" +
            if (res.symlinksHealed > 0) " • ${res.symlinksHealed} symlink(s) repaired" else ""
        val withQuar = if (res.quarantinedCount > 0) {
            "$base • ${res.quarantinedCount} GNU glibc file(s) safely quarantined."
        } else {
            base
        }
        return if (res.warnings.isNotEmpty()) {
            val preview = res.warnings.take(2).joinToString(" | ")
            val more = if (res.warnings.size > 2) " (+${res.warnings.size - 2} more)" else ""
            "$withQuar • Note: $preview$more"
        } else {
            withQuar
        }
    }

    fun installTermuxPackageList(packages: List<String>) {
        if (isBusy || packages.isEmpty()) return
        lateinit var retryBlock: () -> Unit
        retryBlock = {
            scope.launch {
                isBusy = true
                cancelRequested = false
                interruptedRetryAction = null
                progressFraction = 0.05f
                progressLabel = "Preparing ${packages.size} package(s)..."
                val res = withContext(Dispatchers.IO) {
                    BionicSoRepositoryManager.downloadAndInstallTermuxPackages(
                        context = context,
                        filesDir = filesDir,
                        packageNames = packages,
                        existingCatalog = catalogEntries.takeIf { it.isNotEmpty() },
                        shouldCancel = { cancelRequested },
                        onProgress = { msg, frac ->
                            progressLabel = msg
                            progressFraction = frac
                        }
                    )
                }
                isBusy = false
                res.onSuccess { installRes ->
                    statusMessage = formatInstallSummary(installRes)
                    refreshTick++
                }.onFailure { err ->
                    val raw = err.message ?: "Download interrupted"
                    statusMessage = if (isAdvancedMode) "Install failed: $raw" else SnapVmUiCopy.ERR_DOWNLOAD_INTERRUPTED
                    interruptedRetryAction = retryBlock
                }
            }
        }
        retryBlock()
    }

    fun installFromUrl(url: String) {
        if (isBusy || url.isBlank()) return
        lateinit var retryBlock: () -> Unit
        retryBlock = {
            scope.launch {
                isBusy = true
                cancelRequested = false
                interruptedRetryAction = null
                progressFraction = 0.05f
                progressLabel = "Connecting..."
                val res = withContext(Dispatchers.IO) {
                    BionicSoRepositoryManager.downloadAndInstallFromUrl(
                        context = context,
                        filesDir = filesDir,
                        rawUrl = url,
                        shouldCancel = { cancelRequested },
                        onProgress = { prog ->
                            progressLabel = prog.statusText
                            progressFraction = if (prog.totalBytes > 0L) {
                                (prog.downloadedBytes.toFloat() / prog.totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0.35f
                            }
                        }
                    )
                }
                isBusy = false
                res.onSuccess { installRes ->
                    statusMessage = formatInstallSummary(installRes)
                    refreshTick++
                }.onFailure { err ->
                    val raw = err.message ?: "Download interrupted"
                    statusMessage = if (isAdvancedMode) "Download failed: $raw" else SnapVmUiCopy.ERR_DOWNLOAD_INTERRUPTED
                    interruptedRetryAction = retryBlock
                }
            }
        }
        retryBlock()
    }

    val importLocalFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            progressFraction = 0.5f
            progressLabel = "Inspecting & installing selected file..."
            val name = querySoDocName(context, uri) ?: "library.so"
            val res = withContext(Dispatchers.IO) {
                BionicSoRepositoryManager.importFromUri(context, uri, name)
            }
            isBusy = false
            res.onSuccess { installRes ->
                statusMessage = formatInstallSummary(installRes)
                refreshTick++
            }.onFailure { err ->
                statusMessage = "Import failed: ${err.message ?: "Invalid file"}"
            }
        }
    }

    LaunchedEffect(refreshTick) {
        runScanAndReload()
    }
    LaunchedEffect(Unit) {
        loadCatalog(forceRefresh = false)
        selectedGithubRepo?.let { loadGithubRepo(it, forceRefresh = false) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        tonalElevation = 6.dp,
        modifier = Modifier.testTag("wine_so_linker_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = SnapVmUiCopy.soLinkerTitle(isAdvancedMode),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = SnapVmUiCopy.soLinkerSubtitle(isAdvancedMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = tokens.textSecondary)
                }
            }

            // Summary metrics
            scanReport?.let { rep ->
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = tokens.cardContainerColor,
                    border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (rep.missingFindings.isEmpty()) {
                                    "All scanned system files ready"
                                } else {
                                    "${rep.missingFindings.size} missing library file(s) found"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (rep.missingFindings.isEmpty()) Color(0xFF34D399) else Color(0xFFFBBF24)
                            )
                            Text(
                                text = if (isAdvancedMode) {
                                    "ARM64 Bionic: ${rep.arm64CustomCount} • x86_64: ${rep.x8664CustomCount} • x86_32: ${rep.x8632CustomCount} • Quarantined: ${rep.quarantinedCount}"
                                } else {
                                    "Installed custom files: ${rep.arm64CustomCount + rep.x8664CustomCount + rep.x8632CustomCount}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                        if (rep.suggestedPackages.isNotEmpty() && !isBusy) {
                            Button(
                                onClick = { installTermuxPackageList(rep.suggestedPackages) },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("so_linker_header_autofix_btn")
                            ) {
                                Text(SnapVmUiCopy.ctaAutoFixSo(isAdvancedMode), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Active progress bar or status + Resume banner
            if (isBusy) {
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = tokens.cardContainerColor,
                    border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0.03f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = progressLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.primaryAccent,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { cancelRequested = true }) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            } else {
                statusMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (interruptedRetryAction != null) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                        } else {
                            tokens.primaryAccent.copy(alpha = 0.14f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (interruptedRetryAction != null) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            } else {
                                tokens.primaryAccent.copy(alpha = 0.4f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            interruptedRetryAction?.let { retry ->
                                FilledTonalButton(
                                    onClick = retry,
                                    colors = snapVmTonalButtonColors(tokens),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .testTag("so_linker_resume_btn")
                                ) {
                                    Text(SnapVmUiCopy.ctaResumeDownload(isAdvancedMode), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Tab Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SoLinkerInitialTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    FilterChip(
                        selected = selected,
                        onClick = { activeTab = tab },
                        label = {
                            Text(
                                text = if (isAdvancedMode) tab.title else tab.simpleTitle,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("so_linker_tab_${tab.name.lowercase(Locale.US)}")
                    )
                }
            }

            when (activeTab) {
                SoLinkerInitialTab.CATALOG -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = catalogSearch,
                            onValueChange = { catalogSearch = it },
                            placeholder = { Text("Search packages (e.g. openssl, vulkan, sdl2...)", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("so_linker_catalog_search")
                        )
                        OutlinedButton(
                            onClick = { loadCatalog(forceRefresh = true) },
                            enabled = !catalogLoading && catalogCooldownSec == 0,
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("so_linker_catalog_refresh_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh Catalog", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (catalogLoading) "Loading..."
                                else if (catalogCooldownSec > 0) "${catalogCooldownSec}s"
                                else "Refresh",
                                maxLines = 1
                            )
                        }
                    }

                    catalogNotice?.let { notice ->
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { installTermuxPackageList(selectedPackNames.toList()) },
                            enabled = !isBusy && selectedPackNames.isNotEmpty(),
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("so_linker_install_selected_btn")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Install Selected (${selectedPackNames.size})", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                selectedPackNames = BionicSoRepositoryManager.CURATED_BIONIC_PACKS
                                    .map { it.packageName }
                                    .toSet()
                            },
                            shape = tokens.buttonShape(),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("All 21")
                        }
                    }

                    Text(
                        text = if (isAdvancedMode) {
                            "CURATED BIONIC PACKS (${BionicSoRepositoryManager.CURATED_BIONIC_PACKS.size})"
                        } else {
                            "RECOMMENDED SYSTEM PACKS (${BionicSoRepositoryManager.CURATED_BIONIC_PACKS.size})"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primaryAccent
                    )

                    val q = catalogSearch.trim()
                    val filteredCurated = remember(q) {
                        if (q.isBlank()) BionicSoRepositoryManager.CURATED_BIONIC_PACKS
                        else BionicSoRepositoryManager.CURATED_BIONIC_PACKS.filter {
                            it.packageName.contains(q, true) ||
                                it.title.contains(q, true) ||
                                it.purpose.contains(q, true)
                        }
                    }

                    filteredCurated.forEach { pack ->
                        val checked = pack.packageName in selectedPackNames
                        val catalogEntry = catalogEntries.firstOrNull {
                            it.packageName.equals(pack.packageName, ignoreCase = true)
                        }
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = if (checked) tokens.primaryAccent.copy(alpha = 0.1f) else tokens.cardContainerColor,
                            border = BorderStroke(
                                1.dp,
                                if (checked) tokens.primaryAccent else tokens.borderColor.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedPackNames = if (checked) {
                                        selectedPackNames - pack.packageName
                                    } else {
                                        selectedPackNames + pack.packageName
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        selectedPackNames = if (on) {
                                            selectedPackNames + pack.packageName
                                        } else {
                                            selectedPackNames - pack.packageName
                                        }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isAdvancedMode) "${pack.packageName} • ${pack.title}" else pack.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = buildString {
                                            append(pack.purpose)
                                            catalogEntry?.let { entry ->
                                                append(" • v${entry.version}")
                                                if (entry.sizeBytes > 0L) {
                                                    append(" (${entry.sizeBytes / 1024} KB)")
                                                }
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                            }
                        }
                    }

                    if (q.isNotBlank() && catalogEntries.isNotEmpty()) {
                        val liveMatches = remember(q, catalogEntries) {
                            catalogEntries.filter {
                                it.packageName.contains(q, true) || it.description.contains(q, true)
                            }.take(20)
                        }
                        if (liveMatches.isNotEmpty()) {
                            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
                            Text(
                                text = "TERMUX AARCH64 INDEX MATCHES (${liveMatches.size})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.secondaryAccent
                            )
                            liveMatches.forEach { entry ->
                                Surface(
                                    shape = tokens.nestedPanelShape(),
                                    color = tokens.cardContainerColor,
                                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${entry.packageName} (${entry.version})",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                color = tokens.textPrimary
                                            )
                                            Text(
                                                text = entry.description.ifBlank { entry.filename },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = { installTermuxPackageList(listOf(entry.packageName)) },
                                            enabled = !isBusy,
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text("Install", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SoLinkerInitialTab.AUTOFIX -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { runScanAndReload() },
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("so_linker_scan_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isAdvancedMode) "Scan .so Dependencies" else "Check System Files", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    val healed = withContext(Dispatchers.IO) {
                                        val extraRuntimes = File(filesDir, "wine_rootfs")
                                            .listFiles { f -> f.isDirectory }
                                            ?.toList()
                                            .orEmpty()
                                        BionicSoRepositoryManager.healSoSymlinks(filesDir, extraRuntimes)
                                    }
                                    statusMessage = "Repaired $healed library symlink(s) & cleaned broken links."
                                    refreshTick++
                                }
                            },
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("so_linker_heal_symlinks_btn")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Heal Links", maxLines = 1)
                        }
                    }

                    scanReport?.let { rep ->
                        if (rep.suggestedPackages.isNotEmpty()) {
                            Button(
                                onClick = { installTermuxPackageList(rep.suggestedPackages) },
                                enabled = !isBusy,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("so_linker_download_missing_btn")
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (isAdvancedMode) {
                                        "Download Missing .so Libraries (${rep.suggestedPackages.size})"
                                    } else {
                                        "Download Missing System Files (${rep.suggestedPackages.size})"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (rep.missingFindings.isEmpty()) {
                            Surface(
                                shape = tokens.nestedPanelShape(),
                                color = Color(0x1610B981),
                                border = BorderStroke(1.dp, Color(0x5510B981)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF34D399))
                                    Text(
                                        text = if (isAdvancedMode) rep.summaryText else "Everything looks good — no missing system files detected.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textPrimary
                                    )
                                }
                            }
                        } else {
                            rep.missingFindings.forEach { finding ->
                                Surface(
                                    shape = tokens.nestedPanelShape(),
                                    color = tokens.cardContainerColor,
                                    border = BorderStroke(1.dp, Color(0x66F59E0B)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = Color(0xFFFBBF24))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = finding.soname,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = tokens.textPrimary
                                            )
                                            Text(
                                                text = "Needed by: ${finding.requiredBy.joinToString(", ")}" +
                                                    (finding.suggestedTermuxPackage?.let { " • Pack: $it" } ?: ""),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                        }
                                        finding.suggestedTermuxPackage?.let { pkgName ->
                                            FilledTonalButton(
                                                onClick = { installTermuxPackageList(listOf(pkgName)) },
                                                enabled = !isBusy,
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.heightIn(min = 44.dp)
                                            ) {
                                                Text("Fix", maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SoLinkerInitialTab.URL_GITHUB -> {
                    Button(
                        onClick = {
                            importLocalFileLauncher.launch(arrayOf("*/*"))
                        },
                        enabled = !isBusy,
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("so_linker_import_local_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Import .so / .deb / .zip / .wcp from Device", fontWeight = FontWeight.Bold)
                    }

                    Text(
                        text = "DIRECT LIBRARY URL",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primaryAccent
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = directUrlDraft,
                            onValueChange = { directUrlDraft = it },
                            placeholder = { Text("https://.../library_pack.deb or .zip", maxLines = 1) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("so_linker_direct_url_input")
                        )
                        FilledTonalButton(
                            onClick = { installFromUrl(directUrlDraft) },
                            enabled = !isBusy && directUrlDraft.isNotBlank(),
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("so_linker_direct_url_btn")
                        ) {
                            Text("Download")
                        }
                    }

                    HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

                    Text(
                        text = "CUSTOM GITHUB REPOSITORY FEEDS (owner/repo)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primaryAccent
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = githubRepoDraft,
                            onValueChange = { githubRepoDraft = it },
                            placeholder = { Text("owner/repo", maxLines = 1) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("so_linker_github_repo_input")
                        )
                        FilledTonalButton(
                            onClick = {
                                val updated = BionicSoRepositoryManager.addCustomGithubRepo(context, githubRepoDraft)
                                savedGithubRepos = updated
                                val added = updated.lastOrNull()
                                if (added != null) {
                                    selectedGithubRepo = added
                                    loadGithubRepo(added, forceRefresh = false)
                                }
                                githubRepoDraft = ""
                            },
                            enabled = githubRepoDraft.contains('/'),
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add")
                        }
                    }

                    if (savedGithubRepos.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            savedGithubRepos.forEach { repo ->
                                val isSel = selectedGithubRepo == repo
                                FilterChip(
                                    selected = isSel,
                                    onClick = {
                                        selectedGithubRepo = repo
                                        loadGithubRepo(repo, forceRefresh = false)
                                    },
                                    label = { Text(repo, maxLines = 1) },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove $repo",
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    savedGithubRepos = BionicSoRepositoryManager.removeCustomGithubRepo(context, repo)
                                                    if (selectedGithubRepo == repo) {
                                                        selectedGithubRepo = savedGithubRepos.firstOrNull()
                                                        githubFeedResult = null
                                                    }
                                                }
                                        )
                                    },
                                    shape = tokens.buttonShape()
                                )
                            }
                        }

                        selectedGithubRepo?.let { activeRepo ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = githubFeedResult?.noticeMessage ?: "Releases from $activeRepo",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { loadGithubRepo(activeRepo, forceRefresh = true) },
                                    enabled = !githubFeedLoading && githubCooldownSec == 0
                                ) {
                                    Text(
                                        if (githubFeedLoading) "Loading..."
                                        else if (githubCooldownSec > 0) "Refresh (${githubCooldownSec}s)"
                                        else "Refresh"
                                    )
                                }
                            }
                            githubFeedResult?.assets?.forEach { asset ->
                                Surface(
                                    shape = tokens.nestedPanelShape(),
                                    color = tokens.cardContainerColor,
                                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = asset.assetFileName,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                color = tokens.textPrimary
                                            )
                                            Text(
                                                text = "${asset.releaseTag} • ${asset.publishedAt} • ${asset.sizeBytes / 1024} KB",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = { installFromUrl(asset.downloadUrl) },
                                            enabled = !isBusy,
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text("Install", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SoLinkerInitialTab.INSTALLED -> {
                    Surface(
                        shape = tokens.nestedPanelShape(),
                        color = tokens.cardContainerColor,
                        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "BUNDLED APK NATIVE ARM64 .SO LIBRARIES (${bundledNativeSoFiles.size})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.primaryAccent
                            )
                            Text(
                                text = "Pre-bundled 16KB-aligned X11, SDL2, GStreamer, OpenSSL, GnuTLS, GTK3, Cairo, Pango, PulseAudio, ALSA, AV1/JXL/WebP, and DRM shared libraries inside this APK.",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        progressLabel = "Bridging bundled ARM64 .so SONAME aliases..."
                                        progressFraction = 0.5f
                                        val repaired = withContext(Dispatchers.IO) {
                                            val linked = WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(
                                                filesDir = filesDir,
                                                nativeLibraryDir = nativeLibraryDir
                                            )
                                            val healed = BionicSoRepositoryManager.healSoSymlinks(filesDir)
                                            linked to healed
                                        }
                                        isBusy = false
                                        progressFraction = 0f
                                        statusMessage = "Bridged ${bundledNativeSoFiles.size} bundled ARM64 .so libraries" +
                                            (if (repaired.second > 0) " • ${repaired.second} SONAME symlink(s) healed" else " • All SONAME links verified.")
                                        refreshTick++
                                    }
                                },
                                enabled = !isBusy && bundledNativeSoFiles.isNotEmpty(),
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("so_linker_bridge_bundled_btn")
                            ) {
                                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Link All ${bundledNativeSoFiles.size} Bundled Native .so Aliases", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (installedFiles.isEmpty()) {
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.cardContainerColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No extra custom .so libraries installed yet. Install curated Termux packs or import local files to populate arm64_bionic / x86_64 / x86_32.",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        installedFiles.forEach { entry ->
                            val isQuarantined = entry.bucket == "quarantine"
                            Surface(
                                shape = tokens.nestedPanelShape(),
                                color = if (isQuarantined) Color(0x16EF4444) else tokens.cardContainerColor,
                                border = BorderStroke(
                                    1.dp,
                                    if (isQuarantined) Color(0x66EF4444) else tokens.borderColor.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (isQuarantined) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = "Quarantined GNU glibc library",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.fileName,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = buildString {
                                                append(entry.bucket)
                                                if (entry.isSymlink) append(" • symlink")
                                                else append(" • ${entry.sizeBytes / 1024} KB")
                                                if (isQuarantined) append(" • Blocked (glibc ELF)")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isQuarantined) Color(0xFFF87171) else tokens.textSecondary
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            BionicSoRepositoryManager.deleteCustomSoFile(entry.absolutePath)
                                            refreshTick++
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete ${entry.fileName}",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (bundledNativeSoFiles.isNotEmpty()) {
                        Text(
                            text = "PRE-BUNDLED APK LIBRARIES (${bundledNativeSoFiles.size} FILES)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textSecondary
                        )
                        bundledNativeSoFiles.forEach { entry ->
                            Surface(
                                shape = tokens.nestedPanelShape(),
                                color = tokens.cardContainerColor.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = entry.fileName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "APK ARM64 • ${(entry.sizeBytes / 1024L).coerceAtLeast(1L)} KB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.heightIn(min = 18.dp))
        }
    }
}

private fun querySoDocName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}
