package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.offline.ArgosPackageInfo
import com.example.data.offline.ArgosPackageStatus
import com.example.data.offline.NeuralModelState
import com.example.data.offline.NeuralModelStatus
import com.example.model.SupportedLanguage
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary

private data class FeaturedDirection(
    val sourceCode: String,
    val targetCode: String,
    val title: String
)

private val featuredDirections = listOf(
    FeaturedDirection("en", "ar", "English → Arabic"),
    FeaturedDirection("ar", "en", "Arabic → English"),
    FeaturedDirection("en", "fr", "English → French"),
    FeaturedDirection("fr", "en", "French → English"),
    FeaturedDirection("en", "es", "English → Spanish"),
    FeaturedDirection("fr", "ar", "French → Arabic")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineLanguagesScreen(
    languages: List<SupportedLanguage>,
    neuralModelStates: Map<String, NeuralModelState>,
    argosPackages: List<ArgosPackageInfo>,
    isRefreshingArgos: Boolean,
    argosIndexError: String?,
    availableStorageMb: Long,
    installedModelsMb: Long,
    actionMessage: String?,
    onDownloadNeuralDirection: (String, String) -> Unit,
    onDownloadNeuralLanguage: (String) -> Unit,
    onDeleteNeuralLanguage: (String) -> Unit,
    onRefreshArgosIndex: () -> Unit,
    onStartOrResumeArgos: (String) -> Unit,
    onPauseArgos: (String) -> Unit,
    onCancelArgos: (String) -> Unit,
    onDeleteArgos: (String) -> Unit,
    onImportArgosModel: (Uri) -> Unit,
    onClearActionMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportArgosModel(uri)
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 1 && argosPackages.none { it.downloadUrl.isNotBlank() } && !isRefreshingArgos) {
            onRefreshArgosIndex()
        }
    }

    val offlineNeuralLanguages = remember(languages, searchQuery) {
        val q = searchQuery.trim().lowercase()
        languages.filter { lang ->
            lang.supportsOfflineNeural && (
                q.isEmpty() ||
                    lang.englishName.lowercase().contains(q) ||
                    lang.nativeName.lowercase().contains(q) ||
                    lang.code.lowercase().contains(q)
                )
        }
    }

    val filteredArgosPackages = remember(argosPackages, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) argosPackages
        else argosPackages.filter {
            it.fromName.lowercase().contains(q) ||
                it.toName.lowercase().contains(q) ||
                it.fromCode.lowercase().contains(q) ||
                it.toCode.lowercase().contains(q)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Offline Language Manager",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "Models are downloaded to private storage outside the APK",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            importLauncher.launch(
                                arrayOf("application/zip", "application/octet-stream", "*/*")
                            )
                        },
                        modifier = Modifier.testTag("import_argos_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FileOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import")
                    }
                }

                // Storage Telemetry Strip
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.SdStorage,
                                contentDescription = null,
                                tint = CyanSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Installed Models: $installedModelsMb MB",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Text(
                            text = "$availableStorageMb MB free",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (availableStorageMb < 120L) AmberWarning else EmeraldPrimary
                        )
                    }
                }

                if (actionMessage != null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = CyanSecondary.copy(alpha = 0.12f)
                        ),
                        border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = actionMessage,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onClearActionMessage) {
                                Text("Dismiss")
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Filter languages or pairs...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_search_input")
                )
            }

            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("On-Device Neural") },
                    modifier = Modifier.testTag("tab_neural_offline")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Argos .argosmodel") },
                    modifier = Modifier.testTag("tab_argos_packages")
                )
            }

            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "FEATURED OFFLINE DIRECTIONS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldPrimary
                                )
                                featuredDirections.forEach { dir ->
                                    val srcState = neuralModelStates[dir.sourceCode]?.status
                                    val tgtState = neuralModelStates[dir.targetCode]?.status
                                    val enState = neuralModelStates["en"]?.status
                                    val needsEnPivot = dir.sourceCode != "en" && dir.targetCode != "en"
                                    val isInstalled = srcState == NeuralModelStatus.INSTALLED &&
                                        tgtState == NeuralModelStatus.INSTALLED &&
                                        (!needsEnPivot || enState == NeuralModelStatus.INSTALLED)
                                    val isDownloading = srcState == NeuralModelStatus.DOWNLOADING ||
                                        tgtState == NeuralModelStatus.DOWNLOADING ||
                                        (needsEnPivot && enState == NeuralModelStatus.DOWNLOADING)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = dir.title,
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            if (needsEnPivot) {
                                                Text(
                                                    text = "Uses EN intermediate offline hub",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        when {
                                            isInstalled -> {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.OfflinePin,
                                                        contentDescription = "Installed",
                                                        tint = EmeraldPrimary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text(
                                                        text = "Ready",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = EmeraldPrimary
                                                    )
                                                }
                                            }
                                            isDownloading -> {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(22.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            }
                                            else -> {
                                                FilledTonalButton(
                                                    onClick = {
                                                        onDownloadNeuralDirection(dir.sourceCode, dir.targetCode)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                    modifier = Modifier.testTag("download_dir_${dir.sourceCode}_${dir.targetCode}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Download,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Download")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Text(
                            text = "INDIVIDUAL LANGUAGE PACKS (~30 MB EACH)",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanSecondary
                        )
                    }

                    items(offlineNeuralLanguages, key = { it.code }) { lang ->
                        val modelState = neuralModelStates[lang.code]
                        val status = modelState?.status ?: NeuralModelStatus.NOT_INSTALLED

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (status == NeuralModelStatus.INSTALLED) {
                                    EmeraldPrimary.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${lang.nativeName} · ${lang.englishName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when (status) {
                                            NeuralModelStatus.INSTALLED -> "Verified offline pack (${lang.code.uppercase()})"
                                            NeuralModelStatus.DOWNLOADING -> "Downloading & verifying model..."
                                            NeuralModelStatus.ERROR -> modelState?.errorMessage ?: "Download failed"
                                            NeuralModelStatus.NOT_INSTALLED -> "Not installed (${lang.code.uppercase()})"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when (status) {
                                            NeuralModelStatus.INSTALLED -> EmeraldPrimary
                                            NeuralModelStatus.ERROR -> CrimsonError
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }

                                when (status) {
                                    NeuralModelStatus.INSTALLED -> {
                                        IconButton(
                                            onClick = { onDeleteNeuralLanguage(lang.code) },
                                            modifier = Modifier.testTag("delete_neural_${lang.code}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Delete ${lang.englishName} model",
                                                tint = CrimsonError
                                            )
                                        }
                                    }
                                    NeuralModelStatus.DOWNLOADING -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                    }
                                    NeuralModelStatus.ERROR, NeuralModelStatus.NOT_INSTALLED -> {
                                        FilledTonalButton(
                                            onClick = { onDownloadNeuralLanguage(lang.code) },
                                            modifier = Modifier.testTag("download_neural_${lang.code}")
                                        ) {
                                            Text(if (status == NeuralModelStatus.ERROR) "Retry" else "Download")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "ARGOS .ARGOSMODEL PACKAGES",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CyanSecondary
                                    )
                                    OutlinedButton(
                                        onClick = onRefreshArgosIndex,
                                        enabled = !isRefreshingArgos,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("refresh_argos_index_button")
                                    ) {
                                        if (isRefreshingArgos) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        Text("Refresh Index")
                                    }
                                }
                                Text(
                                    text = "Downloads, verifies (ZIP + metadata.json + CTranslate2 model.bin + tokenizer), and stores .argosmodel packages in app-private storage. For zero-latency on-device Android execution without Python, use On-Device Neural packs; use Custom/LibreTranslate endpoints to run Argos on a companion server.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (argosIndexError != null) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = CrimsonError,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = argosIndexError,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CrimsonError
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (filteredArgosPackages.isEmpty() && !isRefreshingArgos) {
                        item {
                            Text(
                                text = "Tap 'Refresh Index' to load official Argos packages or 'Import' to install a local .argosmodel file.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }

                    items(filteredArgosPackages, key = { it.id }) { pkg ->
                        ArgosPackageCard(
                            pkg = pkg,
                            onStartOrResume = { onStartOrResumeArgos(pkg.id) },
                            onPause = { onPauseArgos(pkg.id) },
                            onCancel = { onCancelArgos(pkg.id) },
                            onDelete = { onDeleteArgos(pkg.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArgosPackageCard(
    pkg: ArgosPackageInfo,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(
            1.dp,
            if (pkg.status == ArgosPackageStatus.INSTALLED) {
                EmeraldPrimary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outline
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${pkg.fromName} → ${pkg.toName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${pkg.fromCode} → ${pkg.toCode} · v${pkg.packageVersion}" +
                            if (pkg.isManuallyImported) " · Imported" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                when (pkg.status) {
                    ArgosPackageStatus.AVAILABLE -> {
                        FilledTonalButton(onClick = onStartOrResume) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Download")
                        }
                    }
                    ArgosPackageStatus.DOWNLOADING -> {
                        Row {
                            IconButton(onClick = onPause) {
                                Icon(Icons.Rounded.Pause, contentDescription = "Pause download")
                            }
                            IconButton(onClick = onCancel) {
                                Icon(Icons.Rounded.Cancel, contentDescription = "Cancel download", tint = CrimsonError)
                            }
                        }
                    }
                    ArgosPackageStatus.PAUSED -> {
                        Row {
                            IconButton(onClick = onStartOrResume) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume download", tint = EmeraldPrimary)
                            }
                            IconButton(onClick = onCancel) {
                                Icon(Icons.Rounded.Cancel, contentDescription = "Cancel download", tint = CrimsonError)
                            }
                        }
                    }
                    ArgosPackageStatus.VERIFYING -> {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                    ArgosPackageStatus.INSTALLED -> {
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete package", tint = CrimsonError)
                        }
                    }
                    ArgosPackageStatus.ERROR -> {
                        Row {
                            FilledTonalButton(onClick = onStartOrResume) {
                                Text("Retry")
                            }
                            IconButton(onClick = onCancel) {
                                Icon(Icons.Rounded.Cancel, contentDescription = "Cancel", tint = CrimsonError)
                            }
                        }
                    }
                }
            }

            if (pkg.status == ArgosPackageStatus.DOWNLOADING || pkg.status == ArgosPackageStatus.PAUSED) {
                val downloadedMb = pkg.bytesDownloaded / (1024f * 1024f)
                val totalMb = pkg.totalBytes / (1024f * 1024f)
                if (pkg.totalBytes > 0L) {
                    val progress = (pkg.bytesDownloaded.toFloat() / pkg.totalBytes.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = String.format("%.1f MB / %.1f MB (%d%%)", downloadedMb, totalMb, (progress * 100).toInt()),
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanSecondary
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = String.format("%.1f MB downloaded", downloadedMb),
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanSecondary
                    )
                }
            } else if (pkg.status == ArgosPackageStatus.VERIFYING) {
                Text(
                    text = "Verifying archive integrity (metadata.json & model.bin)...",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberWarning
                )
            } else if (pkg.status == ArgosPackageStatus.INSTALLED) {
                val sizeMb = pkg.installedSizeBytes / (1024f * 1024f)
                Text(
                    text = String.format("Verified & installed (%.1f MB)", sizeMb),
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldPrimary
                )
            } else if (pkg.status == ArgosPackageStatus.ERROR && pkg.errorMessage != null) {
                Text(
                    text = pkg.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = CrimsonError
                )
            }
        }
    }
}
