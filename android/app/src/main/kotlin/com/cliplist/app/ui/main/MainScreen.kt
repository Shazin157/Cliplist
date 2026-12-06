package com.cliplist.app.ui.main

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cliplist.app.data.LocalBrainTier
import com.cliplist.app.data.ProcessingMode
import com.cliplist.app.data.SourceSummary
import com.cliplist.app.ui.theme.NordicColors
import kotlinx.coroutines.launch

private data class FolderItem(
    val key: String,
    val label: String,
    val icon: String,
)

private val FOLDERS = listOf(
    FolderItem("All", "All Clips", "🗂️"),
    FolderItem("How-To & Tips", "How-To", "⚡"),
    FolderItem("Tools & Apps", "Tools & AI", "💻"),
    FolderItem("Places & Travel", "Travel", "🍜"),
    FolderItem("Food & Recipes", "Recipes", "🍳"),
    FolderItem("Books & Media", "Media", "📚"),
    FolderItem("Business & Content", "Business", "💼"),
    FolderItem("Fitness & Health", "Fitness", "💪"),
    FolderItem("Shopping", "Shopping", "🛍️"),
    FolderItem("Other", "Other", "📌"),
)

private val PLATFORMS = listOf("All", "YouTube", "Instagram", "Manual")
private val CardThumbFallbackBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF1E293B), Color(0xFF2563EB)),
)

@Composable
fun MainScreen(
    onOpenDetail: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
    viewModel: MainScreenViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showAddDialog by remember { mutableStateOf(false) }
    var showPlatformMenu by remember { mutableStateOf(false) }

    LaunchedEffect(state.bannerMessage) {
        if (state.bannerMessage.isNotBlank()) {
            snackbarHostState.showSnackbar(state.bannerMessage)
            viewModel.clearBanner()
        }
    }

    Scaffold(
        containerColor = NordicColors.Background,
        floatingActionButtonPosition = FabPosition.Center,
        floatingActionButton = {
            Android17FloatingDock(
                mode = state.processingMode,
                onCycleMode = { viewModel.cycleProcessingMode() },
                onOpenChat = onOpenChat,
                onSaveClick = { showAddDialog = true },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(bottom = padding.calculateBottomPadding()),
        ) {
            // Top Editorial Header with Rotating Mode Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "My ClipList",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 24.sp,
                        color = NordicColors.TextPrimary,
                    )
                    Text(
                        text = when (state.processingMode) {
                            ProcessingMode.PHONE_ONLY -> "${state.totalCachedCount} saved • On-Device Offline"
                            ProcessingMode.LAPTOP -> "${state.totalCachedCount} saved • Laptop Server"
                            ProcessingMode.CLOUD -> "${state.totalCachedCount} saved • Cloud Server"
                            ProcessingMode.AUTO_HYBRID -> "${state.totalCachedCount} saved • Auto (Laptop → Cloud → Phone)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = NordicColors.TextMuted,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.processingMode != ProcessingMode.PHONE_ONLY) {
                        Surface(
                            color = NordicColors.Card,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, NordicColors.Border),
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { viewModel.syncWithBackendNow() },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Sync Server",
                                    tint = NordicColors.CobaltSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Surface(
                        color = NordicColors.Card,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, NordicColors.Border),
                        modifier = Modifier
                            .size(36.dp)
                            .clickable(onClick = onOpenSettings),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = "AI Settings",
                                tint = NordicColors.TextPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (state.isScanningAny) {
                LinearProgressIndicator(
                    color = NordicColors.CoralPrimary,
                    trackColor = NordicColors.Border,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (state.showModelSetupBanner) {
                Surface(
                    color = NordicColors.CoralSoft,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NordicColors.CoralPrimary.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable(onClick = onOpenSettings),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Tap to download Offline AI Brain (Qwen 3 / Gemma 4) for smarter summaries",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NordicColors.CoralPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "Hide",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NordicColors.TextMuted,
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable { viewModel.dismissModelBanner() },
                        )
                    }
                }
            }

            // Search Input
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::onSearchChange,
                placeholder = { Text("Search folders, points & links...", color = NordicColors.TextMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = NordicColors.TextMuted) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = NordicColors.Card,
                    unfocusedContainerColor = NordicColors.Card,
                    focusedBorderColor = NordicColors.CobaltSecondary,
                    unfocusedBorderColor = NordicColors.Border,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )

            // Category Folder Strip (from 2D)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val visibleFolders = FOLDERS.filter { f ->
                    f.key == "All" || (state.folderCounts[f.key] ?: 0) > 0 || state.selectedCategory == f.key
                }
                items(visibleFolders, key = { it.key }) { folder ->
                    val count = if (folder.key == "All") state.totalCachedCount else (state.folderCounts[folder.key] ?: 0)
                    val selected = state.selectedCategory == folder.key
                    Surface(
                        color = if (selected) NordicColors.Card else NordicColors.CardAlt,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) NordicColors.CoralPrimary else NordicColors.Border,
                        ),
                        modifier = Modifier
                            .widthIn(min = 88.dp)
                            .clickable { viewModel.onCategorySelect(folder.key) },
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(folder.icon, fontSize = 16.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = folder.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NordicColors.TextPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = "$count clips",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) NordicColors.CoralPrimary else NordicColors.TextMuted,
                            )
                        }
                    }
                }
            }

            // Section Title + Platform Dropdown
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (state.selectedCategory == "All") "RECENT SAVES" else state.selectedCategory.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = NordicColors.TextMuted,
                )

                Box {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable { showPlatformMenu = true }
                            .padding(vertical = 2.dp),
                    ) {
                        Text(
                            text = if (state.selectedPlatform == "All") "All Platforms" else state.selectedPlatform,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NordicColors.CobaltSecondary,
                        )
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = null,
                            tint = NordicColors.CobaltSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(expanded = showPlatformMenu, onDismissRequest = { showPlatformMenu = false }) {
                        PLATFORMS.forEach { plat ->
                            DropdownMenuItem(
                                text = { Text(if (plat == "All") "All Platforms" else plat) },
                                onClick = {
                                    showPlatformMenu = false
                                    viewModel.onPlatformSelect(plat)
                                },
                            )
                        }
                    }
                }
            }

            // Content Area: 2-Column Visual Grid (from 2C)
            when {
                state.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = NordicColors.CoralPrimary)
                    }
                }
                state.sources.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Default.VideoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(50.dp),
                                tint = NordicColors.CoralPrimary,
                            )
                            Text(
                                "No saved clips here yet",
                                fontFamily = FontFamily.Serif,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = NordicColors.TextPrimary,
                            )
                            Text(
                                "Share any Instagram Reel or YouTube video to ClipList. Once summarized, it stays cached right on your phone for offline viewing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NordicColors.TextMuted,
                            )
                        }
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(state.sources, key = { it.localId }) { source ->
                            GridSourceCard(
                                source = source,
                                thumbnailUrl = viewModel.resolveThumbnailUrl(source),
                                imageLoader = viewModel.imageLoader,
                                onClick = { onOpenDetail(source.localId) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddSourceDialog(
            onDismiss = { showAddDialog = false },
            onSubmitUrl = { url, notes ->
                viewModel.submitManualUrl(url, notes)
                showAddDialog = false
            },
            onUploadScreenshots = { uris, url, notes ->
                viewModel.uploadScreenshots(uris, url, notes)
                showAddDialog = false
            },
        )
    }
}

@Composable
private fun Android17FloatingDock(
    mode: ProcessingMode,
    onCycleMode: () -> Unit,
    onOpenChat: () -> Unit,
    onSaveClick: () -> Unit,
) {
    val (modeLabel, modeBg, modeFg, modeIcon) = when (mode) {
        ProcessingMode.AUTO_HYBRID -> Quad(
            "Auto",
            NordicColors.OfflineBg,
            NordicColors.OfflineText,
            Icons.Default.AutoAwesome,
        )
        ProcessingMode.PHONE_ONLY -> Quad(
            "Phone",
            NordicColors.CoralSoft,
            NordicColors.CoralPrimary,
            Icons.Default.AutoAwesome,
        )
        ProcessingMode.LAPTOP -> Quad(
            "Laptop",
            NordicColors.CobaltSoft,
            NordicColors.CobaltSecondary,
            Icons.Default.Laptop,
        )
        ProcessingMode.CLOUD -> Quad(
            "Cloud",
            NordicColors.CobaltSoft,
            NordicColors.CobaltSecondary,
            Icons.Default.Cloud,
        )
    }

    Surface(
        color = NordicColors.DockBg,
        shape = RoundedCornerShape(999.dp),
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, NordicColors.DockBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left 1/3: Cycle AI processing mode
            Surface(
                color = modeBg,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clickable(onClick = onCycleMode),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(modeIcon, contentDescription = null, tint = modeFg, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.size(5.dp))
                    Text(
                        text = modeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = modeFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Middle 1/3: Ask AI Chatbot
            Surface(
                color = NordicColors.CoralPrimary,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clickable(onClick = onOpenChat),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.size(5.dp))
                    Text(
                        text = "Ask AI",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Right 1/3: Save link or screenshot
            Surface(
                color = NordicColors.DockSecondaryBg,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clickable(onClick = onSaveClick),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = NordicColors.DockSecondaryFg, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        text = "Save",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = NordicColors.DockSecondaryFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun GridSourceCard(
    source: SourceSummary,
    thumbnailUrl: String,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
        border = BorderStroke(1.dp, NordicColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(CardThumbFallbackBrush),
            ) {
                var thumbFailed by remember(thumbnailUrl) { mutableStateOf(false) }
                if (thumbnailUrl.isNotBlank() && !thumbFailed) {
                    val context = LocalContext.current
                    val imgRequest = remember(thumbnailUrl, source.status, source.itemCount) {
                        ImageRequest.Builder(context)
                            .data(thumbnailUrl)
                            .crossfade(160)
                            .build()
                    }
                    AsyncImage(
                        model = imgRequest,
                        imageLoader = imageLoader,
                        contentDescription = source.title,
                        contentScale = ContentScale.Crop,
                        onError = { thumbFailed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayCircleOutline,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(30.dp),
                    )
                }

                // Top-left Platform Pill
                val badgeText = when {
                    source.contentType == "reel" -> "IG REEL"
                    source.contentType == "short" -> "YT SHORT"
                    source.contentType == "screenshot" -> "SCREENSHOT"
                    else -> source.platform.uppercase()
                }
                Surface(
                    color = Color(0xFF0F172A).copy(alpha = 0.84f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }

                // Bottom-right Status Pill
                val (sBg, sFg, sText) = when (source.status) {
                    "completed" -> Triple(NordicColors.OfflineBg, NordicColors.OfflineText, "Offline ✓")
                    "failed" -> Triple(NordicColors.ErrorBg, NordicColors.ErrorText, "Failed")
                    "processing" -> Triple(NordicColors.CobaltSoft, NordicColors.CobaltSecondary, "Scanning")
                    else -> Triple(NordicColors.CardAlt, NordicColors.TextMuted, "Queued")
                }
                Surface(
                    color = sBg,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                ) {
                    Text(
                        text = sText,
                        color = sFg,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            if (source.status == "queued" || source.status == "processing") {
                LinearProgressIndicator(
                    color = NordicColors.CoralPrimary,
                    trackColor = NordicColors.Border,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = source.title.ifBlank { source.normalizedUrl },
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = NordicColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sourceUrl = source.url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    ?: source.normalizedUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    .orEmpty()
                val context = LocalContext.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = when {
                            source.status == "failed" -> "Tap to upload screenshots"
                            source.itemCount > 0 -> "${source.itemCount} key points"
                            else -> source.category
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (source.status == "failed") NordicColors.ErrorText else NordicColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (sourceUrl.isNotBlank()) {
                        Surface(
                            color = NordicColors.CobaltSoft,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sourceUrl)))
                                }
                            },
                        ) {
                            Text(
                                text = "↗ Video",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = NordicColors.CobaltSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddSourceDialog(
    onDismiss: () -> Unit,
    onSubmitUrl: (String, String) -> Unit,
    onUploadScreenshots: (List<Uri>, String, String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 6),
    ) { uris ->
        selectedUris = uris
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Link or Screenshots", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Instagram or YouTube URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Optional note (e.g. 'Tokyo trip')") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                AssistChip(
                    onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                    label = {
                        Text(
                            if (selectedUris.isEmpty()) "Pick screenshots instead"
                            else "${selectedUris.size} screenshot(s) selected",
                        )
                    },
                )
            }
        },
        confirmButton = {
            Button(
                enabled = url.isNotBlank() || selectedUris.isNotEmpty(),
                onClick = {
                    if (selectedUris.isNotEmpty()) {
                        onUploadScreenshots(selectedUris, url, notes)
                    } else {
                        onSubmitUrl(url, notes)
                    }
                },
            ) {
                Text("Scan & Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
