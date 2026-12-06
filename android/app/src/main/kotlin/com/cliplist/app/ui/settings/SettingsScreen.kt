package com.cliplist.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.core.content.ContextCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cliplist.app.data.ClipListRepository
import com.cliplist.app.data.LocalBrainTier
import com.cliplist.app.data.ProcessingMode
import com.cliplist.app.data.ThemeMode
import com.cliplist.app.data.VoiceModelTier
import com.cliplist.app.ui.theme.NordicColors
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { ClipListRepository.get(context) }
    val scope = rememberCoroutineScope()
    val dlState by repo.modelManager.state.collectAsStateWithLifecycle()
    var rescanStatus by remember { mutableStateOf("") }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    fun ensureNotifPermissionPrompted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    var selectedMode by remember { mutableStateOf(repo.settingsStore.getProcessingMode()) }
    val selectedTheme by repo.settingsStore.themeModeFlow.collectAsStateWithLifecycle()
    var laptopUrl by remember { mutableStateOf(repo.settingsStore.getLaptopUrl()) }
    var laptopKey by remember { mutableStateOf(repo.settingsStore.getLaptopApiKey()) }
    var cloudUrl by remember { mutableStateOf(repo.settingsStore.getCloudUrl()) }
    var cloudKey by remember { mutableStateOf(repo.settingsStore.getCloudApiKey()) }
    var serverTestStatus by remember { mutableStateOf("") }
    var serverTestIsError by remember { mutableStateOf(false) }

    var selectedBrain by remember { mutableStateOf(repo.settingsStore.getSelectedBrainTier()) }
    var selectedVoice by remember { mutableStateOf(repo.settingsStore.getSelectedVoiceTier()) }
    var voiceLang by remember { mutableStateOf(repo.settingsStore.getVoiceLanguageHint()) }
    var deviceRamGb by remember { mutableStateOf(4) }
    var savedCount by remember { mutableStateOf(0) }
    var mediaMb by remember { mutableStateOf(0f) }
    var modelsMb by remember { mutableStateOf(0f) }

    LaunchedEffect(dlState.revision) {
        val (ram, count, mMb, modMb) = withContext(Dispatchers.IO) {
            listOf(
                repo.getDeviceRamGb(),
                repo.getOfflineSources().size,
                repo.getMediaStorageMb(),
                repo.modelManager.totalModelStorageMb(),
            )
        }
        deviceRamGb = ram as Int
        savedCount = count as Int
        mediaMb = mMb as Float
        modelsMb = modMb as Float
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            repo.modelManager.refreshGeminiNanoStatus()
        }
    }

    Scaffold(
        containerColor = NordicColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("On-Device AI & Storage", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                border = BorderStroke(1.dp, NordicColors.Border),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        when (selectedMode) {
                            ProcessingMode.PHONE_ONLY -> "100% Phone-Only Mode Active"
                            ProcessingMode.LAPTOP -> "Laptop Wi-Fi Server Mode Active"
                            ProcessingMode.CLOUD -> "Cloud Server Mode Active"
                            ProcessingMode.AUTO_HYBRID -> "Auto Hybrid Mode (Laptop → Cloud → Phone)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (selectedMode == ProcessingMode.PHONE_ONLY) NordicColors.OfflineText else NordicColors.CobaltSecondary,
                    )
                    Text(
                        "RAM: ~${deviceRamGb} GB • Clips: $savedCount • Media: ${"%.1f".format(mediaMb)} MB • AI Models: ${"%.0f".format(modelsMb)} MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = NordicColors.TextMuted,
                    )
                    if (savedCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val queued = repo.rescanAllSources()
                                        rescanStatus = "Queued $queued clip(s) for AI scan"
                                    }
                                },
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Text(" Rescan $savedCount Clip(s) with AI", maxLines = 1, softWrap = false)
                            }
                        }
                        if (rescanStatus.isNotBlank()) {
                            Text(rescanStatus, style = MaterialTheme.typography.labelSmall, color = NordicColors.CobaltSecondary)
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                border = BorderStroke(1.dp, NordicColors.Border),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Appearance", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Switch between Auto (System), Light, or Dark theme (also updates the floating Home dock).",
                        style = MaterialTheme.typography.bodySmall,
                        color = NordicColors.TextMuted,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = selectedTheme == mode,
                                onClick = { repo.settingsStore.setThemeMode(mode) },
                                label = { Text(mode.label, fontWeight = FontWeight.SemiBold) },
                            )
                        }
                    }
                }
            }

            if (dlState.activeKey != null || dlState.statusMessage.isNotBlank() || dlState.errorMessage.isNotBlank()) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (dlState.errorMessage.isNotBlank()) NordicColors.ErrorBg else NordicColors.CobaltSoft,
                    ),
                    border = BorderStroke(1.dp, NordicColors.Border),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (dlState.errorMessage.isNotBlank()) {
                            Text(dlState.errorMessage, style = MaterialTheme.typography.bodySmall, color = NordicColors.ErrorText)
                        } else {
                            Text(
                                dlState.statusMessage.ifBlank { "Working..." },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = NordicColors.CobaltSecondary,
                            )
                        }
                        if (dlState.activeKey != null) {
                            LinearProgressIndicator(
                                progress = { dlState.progress.coerceIn(0f, 1f) },
                                color = NordicColors.CoralPrimary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { repo.modelManager.cancelDownload() }) {
                                    Text("Cancel Download")
                                }
                            }
                        }
                    }
                }
            }

            Text("1. Processing Engine (Phone / Laptop / Cloud)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Run 100% locally on your phone, or route scans to your Laptop (Wi-Fi) or Cloud server.",
                style = MaterialTheme.typography.bodySmall,
                color = NordicColors.TextMuted,
            )

            ProcessingMode.entries.forEach { mode ->
                ModelOptionCard(
                    selected = selectedMode == mode,
                    title = mode.displayName,
                    badge = mode.badge,
                    badgeCompatible = true,
                    description = mode.description,
                    onSelect = {
                        selectedMode = mode
                        repo.settingsStore.setProcessingMode(mode)
                    },
                ) {}
            }

            if (selectedMode != ProcessingMode.PHONE_ONLY) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                    border = BorderStroke(1.dp, NordicColors.Border),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "Server Connection Setup",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NordicColors.CobaltSecondary,
                        )

                        if (selectedMode == ProcessingMode.LAPTOP || selectedMode == ProcessingMode.AUTO_HYBRID) {
                            OutlinedTextField(
                                value = laptopUrl,
                                onValueChange = {
                                    laptopUrl = it
                                    repo.settingsStore.setLaptopUrl(it)
                                },
                                label = { Text("Laptop Server URL (Home Wi-Fi)") },
                                placeholder = { Text("http://192.168.1.100:8000") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = laptopKey,
                                onValueChange = {
                                    laptopKey = it
                                    repo.settingsStore.setLaptopApiKey(it)
                                },
                                label = { Text("Laptop API Key (Optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        repo.settingsStore.setLaptopUrl(laptopUrl)
                                        repo.settingsStore.setLaptopApiKey(laptopKey)
                                        serverTestStatus = "Testing Laptop..."
                                        serverTestIsError = false
                                        try {
                                            val h = repo.testConnection(laptopUrl, laptopKey)
                                            val ai = if (h.ollamaReachable && h.ollamaModels.isNotEmpty()) {
                                                "Ollama: ${h.ollamaModels.first()}"
                                            } else if (h.geminiConfigured) {
                                                "Gemini API"
                                            } else {
                                                h.activeAiMode
                                            }
                                            serverTestStatus = "Laptop connected (${h.totalSources} clips • $ai)"
                                            serverTestIsError = false
                                        } catch (exc: Exception) {
                                            serverTestStatus = "Laptop test failed: ${exc.message}"
                                            serverTestIsError = true
                                        }
                                    }
                                },
                            ) {
                                Icon(Icons.Default.Laptop, contentDescription = null)
                                Text(" Test Laptop Connection")
                            }
                        }

                        if (selectedMode == ProcessingMode.CLOUD || selectedMode == ProcessingMode.AUTO_HYBRID) {
                            OutlinedTextField(
                                value = cloudUrl,
                                onValueChange = {
                                    cloudUrl = it
                                    repo.settingsStore.setCloudUrl(it)
                                },
                                label = { Text("Cloud Server URL (HTTPS)") },
                                placeholder = { Text("https://cliplist-api.onrender.com") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = cloudKey,
                                onValueChange = {
                                    cloudKey = it
                                    repo.settingsStore.setCloudApiKey(it)
                                },
                                label = { Text("Cloud API Token (API_TOKEN)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        repo.settingsStore.setCloudUrl(cloudUrl)
                                        repo.settingsStore.setCloudApiKey(cloudKey)
                                        serverTestStatus = "Testing Cloud..."
                                        serverTestIsError = false
                                        try {
                                            val h = repo.testConnection(cloudUrl, cloudKey)
                                            serverTestStatus = "Cloud connected (${h.totalSources} clips • Gemini=${h.geminiConfigured})"
                                            serverTestIsError = false
                                        } catch (exc: Exception) {
                                            serverTestStatus = "Cloud test failed: ${exc.message}"
                                            serverTestIsError = true
                                        }
                                    }
                                },
                            ) {
                                Icon(Icons.Default.Cloud, contentDescription = null)
                                Text(" Test Cloud Connection")
                            }
                        }

                        Button(
                            onClick = {
                                scope.launch {
                                    repo.settingsStore.setLaptopUrl(laptopUrl)
                                    repo.settingsStore.setLaptopApiKey(laptopKey)
                                    repo.settingsStore.setCloudUrl(cloudUrl)
                                    repo.settingsStore.setCloudApiKey(cloudKey)
                                    serverTestStatus = "Syncing library..."
                                    serverTestIsError = false
                                    try {
                                        val (count, label) = repo.syncWithBackend()
                                        serverTestStatus = "Synced $count clip(s) from $label"
                                        serverTestIsError = false
                                    } catch (exc: Exception) {
                                        serverTestStatus = "Sync error: ${exc.message}"
                                        serverTestIsError = true
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Text(" Save & Sync Server Clips")
                        }

                        if (serverTestStatus.isNotBlank()) {
                            Text(
                                text = serverTestStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (serverTestIsError) NordicColors.ErrorText else NordicColors.OfflineText,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            Text("2. Offline AI Brain (Phone)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Pick the AI model size that fits your phone RAM. Downloads run in a background service even if you switch apps and auto-resume if interrupted.",
                style = MaterialTheme.typography.bodySmall,
                color = NordicColors.TextMuted,
            )

            LocalBrainTier.entries.forEach { tier ->
                val isNanoAvailable = tier == LocalBrainTier.GEMINI_NANO && dlState.geminiNanoStatus == FeatureStatus.AVAILABLE
                val isNanoDownloadable = tier == LocalBrainTier.GEMINI_NANO && dlState.geminiNanoStatus == FeatureStatus.DOWNLOADABLE
                if (tier == LocalBrainTier.GEMINI_NANO && !isNanoAvailable && !isNanoDownloadable) {
                    return@forEach
                }
                val compatible = deviceRamGb >= tier.minRamGb
                val isDownloaded = remember(dlState.revision, tier) { repo.modelManager.isBrainDownloaded(tier) }
                val isDownloadingThis = dlState.activeKey == tier.key

                ModelOptionCard(
                    selected = selectedBrain == tier,
                    title = tier.displayName,
                    badge = tier.sizeLabel,
                    badgeCompatible = compatible,
                    description = tier.description,
                    onSelect = {
                        selectedBrain = tier
                        repo.settingsStore.setSelectedBrainTier(tier)
                    },
                ) {
                    if (tier.downloadUrl.isNotBlank() || tier == LocalBrainTier.GEMINI_NANO) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when {
                                isDownloaded || isNanoAvailable -> {
                                    ReadyOfflineBadge()
                                    if (isDownloaded) {
                                        OutlinedButton(onClick = { repo.modelManager.deleteBrainModel(tier) }) {
                                            Icon(Icons.Default.Delete, contentDescription = null)
                                            Text(" Remove")
                                        }
                                    }
                                }
                                tier == LocalBrainTier.GEMINI_NANO && !isNanoDownloadable -> {
                                    Text(
                                        "Not supported on this device (requires AICore flagship).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NordicColors.TextMuted,
                                    )
                                }
                                isDownloadingThis -> InlineDownloadProgress(
                                    progress = dlState.progress,
                                    onCancel = { repo.modelManager.cancelDownload() },
                                )
                                else -> {
                                    Button(
                                        enabled = dlState.activeKey == null,
                                        onClick = {
                                            ensureNotifPermissionPrompted()
                                            selectedBrain = tier
                                            repo.settingsStore.setSelectedBrainTier(tier)
                                            repo.modelManager.startBrainDownload(tier)
                                        },
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null)
                                        Text(" Download ${tier.sizeLabel}", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Text("3. Voice Transcription (Spoken Reels & Shorts)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            VoiceModelTier.entries.forEach { vTier ->
                val vDownloaded = remember(dlState.revision, vTier) { repo.modelManager.isVoiceDownloaded(vTier) }
                val isDownloadingVoice = dlState.activeKey == vTier.key

                ModelOptionCard(
                    selected = selectedVoice == vTier,
                    title = vTier.displayName,
                    badge = vTier.sizeLabel,
                    badgeCompatible = true,
                    description = vTier.description,
                    onSelect = {
                        selectedVoice = vTier
                        repo.settingsStore.setSelectedVoiceTier(vTier)
                    },
                ) {
                    if (vTier.encoderUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when {
                                vDownloaded -> {
                                    ReadyOfflineBadge()
                                    OutlinedButton(onClick = { repo.modelManager.deleteVoiceModel(vTier) }) {
                                        Icon(Icons.Default.Delete, contentDescription = null)
                                        Text(" Remove")
                                    }
                                }
                                isDownloadingVoice -> InlineDownloadProgress(
                                    progress = dlState.progress,
                                    onCancel = { repo.modelManager.cancelDownload() },
                                )
                                else -> {
                                    Button(
                                        enabled = dlState.activeKey == null,
                                        onClick = {
                                            ensureNotifPermissionPrompted()
                                            selectedVoice = vTier
                                            repo.settingsStore.setSelectedVoiceTier(vTier)
                                            repo.modelManager.startVoiceDownload(vTier)
                                        },
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null)
                                        Text(" Download ${vTier.sizeLabel}", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }

                    if (vTier == VoiceModelTier.MULTILINGUAL_BASE && selectedVoice == vTier) {
                        Column(
                            modifier = Modifier.padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("Spoken Language", style = MaterialTheme.typography.labelSmall, color = NordicColors.TextMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "auto" to "Auto",
                                    "en" to "English",
                                    "hi" to "Hindi",
                                    "es" to "Spanish",
                                    "ar" to "Arabic",
                                    "fr" to "French",
                                    "ja" to "Japanese",
                                ).forEach { (code, label) ->
                                    FilterChip(
                                        selected = voiceLang == code,
                                        onClick = {
                                            voiceLang = code
                                            repo.settingsStore.setVoiceLanguageHint(code)
                                        },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelOptionCard(
    selected: Boolean,
    title: String,
    badge: String,
    badgeCompatible: Boolean,
    description: String,
    onSelect: () -> Unit,
    extraContent: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = NordicColors.Card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) NordicColors.CoralPrimary else NordicColors.Border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        color = if (badgeCompatible) NordicColors.CobaltSoft else NordicColors.ErrorBg,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (badgeCompatible) NordicColors.CobaltSecondary else NordicColors.ErrorText,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelSmall,
                    color = NordicColors.TextMuted,
                )
                extraContent()
            }
        }
    }
}

@Composable
private fun ReadyOfflineBadge() {
    Surface(color = NordicColors.OfflineBg, shape = RoundedCornerShape(999.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = NordicColors.OfflineText)
            Text("Ready Offline", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = NordicColors.OfflineText)
        }
    }
}

@Composable
private fun InlineDownloadProgress(
    progress: Float,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Downloading ${(progress * 100).toInt()}%...",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = NordicColors.CoralPrimary,
            )
            TextButton(onClick = onCancel) {
                Text("Cancel", style = MaterialTheme.typography.labelSmall)
            }
        }
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            color = NordicColors.CoralPrimary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
