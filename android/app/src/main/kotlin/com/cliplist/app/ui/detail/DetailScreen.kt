package com.cliplist.app.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cliplist.app.data.ClipListRepository
import com.cliplist.app.data.ExtractedLink
import com.cliplist.app.data.IdeaItem
import com.cliplist.app.data.SourceDetail
import com.cliplist.app.ui.theme.NordicColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    sourceId: Long,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val repo = remember { ClipListRepository.get(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val initialDetail = remember(sourceId) { repo.peekCachedDetail(sourceId) }
    var detail by remember { mutableStateOf(initialDetail) }
    var isLoading by remember { mutableStateOf(initialDetail == null) }
    var errorMsg by remember { mutableStateOf("") }
    var showAddItemDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<IdeaItem?>(null) }
    var showRescanMenu by remember { mutableStateOf(false) }

    fun loadDetail() {
        scope.launch {
            val cached = withContext(Dispatchers.IO) { repo.getOfflineSourceDetail(sourceId) }
            if (cached != null) {
                detail = cached
                errorMsg = ""
            } else {
                errorMsg = "Saved item not found"
            }
            isLoading = false
        }
    }

    fun openUrl(url: String) {
        runCatching {
            val formatted = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(formatted)))
        }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        scope.launch { snackbarHostState.showSnackbar("Copied to clipboard") }
    }

    val screenshotPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 6),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                try {
                    val res = repo.uploadScreenshots(
                        context = context,
                        uris = uris,
                        url = detail?.url.orEmpty(),
                        notes = detail?.userNotes.orEmpty(),
                    )
                    snackbarHostState.showSnackbar(res.message)
                } catch (exc: Exception) {
                    snackbarHostState.showSnackbar("Upload failed: ${exc.message}")
                }
            }
        }
    }

    LaunchedEffect(sourceId) {
        loadDetail()
        val refreshed = repo.refreshRemoteSourceDetail(sourceId)
        if (refreshed != null) detail = refreshed
        launch {
            repo.dbRevision.collect {
                val updated = withContext(Dispatchers.IO) { repo.getOfflineSourceDetail(sourceId) }
                if (updated != null) detail = updated
            }
        }
        while (true) {
            val cur = detail
            if (cur != null && cur.backendOrigin.startsWith("http", ignoreCase = true) &&
                (cur.status == "queued" || cur.status == "processing")
            ) {
                delay(2500L)
                val poll = repo.refreshRemoteSourceDetail(sourceId)
                if (poll != null) detail = poll
            } else {
                delay(1500L)
            }
        }
    }

    Scaffold(
        containerColor = NordicColors.Background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = NordicColors.Background),
                    title = {
                        Text(
                            text = detail?.category ?: "Saved Idea",
                            color = NordicColors.CobaltSecondary,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = NordicColors.CobaltSecondary,
                            )
                        }
                    },
                    actions = {
                        detail?.let { d ->
                            if (d.url.startsWith("http")) {
                                IconButton(onClick = { openUrl(d.url) }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open Original", tint = NordicColors.CobaltSecondary)
                                }
                            }
                            IconButton(onClick = { copyText("ClipList", buildSummaryMarkdown(d)) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Notes", tint = NordicColors.TextMuted)
                            }
                        }
                        Box {
                            IconButton(onClick = { showRescanMenu = true }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Rescan", tint = NordicColors.TextMuted)
                            }
                            DropdownMenu(expanded = showRescanMenu, onDismissRequest = { showRescanMenu = false }) {
                                if (detail?.backendOrigin?.startsWith("http", ignoreCase = true) == true) {
                                    DropdownMenuItem(
                                        text = { Text("Rescan on Server") },
                                        onClick = {
                                            showRescanMenu = false
                                            scope.launch {
                                                val d = detail ?: return@launch
                                                try {
                                                    repo.rescanSource(d, forcePhone = false)
                                                    snackbarHostState.showSnackbar("Re-queued on server")
                                                    loadDetail()
                                                } catch (exc: Exception) {
                                                    snackbarHostState.showSnackbar("Rescan failed: ${exc.message}")
                                                }
                                            }
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Rescan on Phone") },
                                    onClick = {
                                        showRescanMenu = false
                                        scope.launch {
                                            val d = detail ?: return@launch
                                            repo.rescanSource(d, forcePhone = true)
                                            snackbarHostState.showSnackbar("Re-queued for local scan")
                                            loadDetail()
                                        }
                                    },
                                )
                            }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                val d = detail ?: return@launch
                                repo.deleteSource(d.localId)
                                onBack()
                            }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = NordicColors.TextMuted)
                        }
                    },
                )
                HorizontalDivider(color = NordicColors.Border)
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = NordicColors.CoralPrimary) }
            }
            errorMsg.isNotBlank() && detail == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(errorMsg, color = NordicColors.ErrorText)
                        Button(onClick = { loadDetail() }) { Text("Retry") }
                    }
                }
            }
            detail != null -> {
                val d = detail!!
                val groupedItems = remember(d.items) {
                    val groups = linkedMapOf<String, MutableList<IdeaItem>>()
                    d.items.forEach { item ->
                        groups.getOrPut(item.groupName.trim()) { mutableListOf() }.add(item)
                    }
                    groups.entries.toList()
                }
                val thumbUrl = remember(d.thumbnailUrl, d.backendOrigin) { repo.resolveThumbnailUrl(d) }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (d.status == "queued" || d.status == "processing") {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                LinearProgressIndicator(
                                    color = NordicColors.CoralPrimary,
                                    trackColor = NordicColors.Border,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    "Scanning video frames, audio & caption...",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NordicColors.CobaltSecondary,
                                )
                            }
                        }
                    }

                    // Compact Editorial Hero Card
                    item {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                            border = BorderStroke(1.dp, NordicColors.Border),
                        ) {
                            val originalUrl = d.url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                                ?: d.normalizedUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                                .orEmpty()
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(72.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    colors = listOf(Color(0xFF1E293B), Color(0xFF2563EB)),
                                                ),
                                            ),
                                    ) {
                                        if (thumbUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = thumbUrl,
                                                imageLoader = repo.imageLoader,
                                                contentDescription = d.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        Surface(
                                            color = NordicColors.TextPrimary.copy(alpha = 0.85f),
                                            shape = RoundedCornerShape(4.dp),
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(4.dp),
                                        ) {
                                            Text(
                                                text = d.contentType.uppercase(),
                                                color = Color.White,
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                            )
                                        }
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = d.title.ifBlank { d.normalizedUrl },
                                            fontFamily = FontFamily.Serif,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            lineHeight = 20.sp,
                                            color = NordicColors.TextPrimary,
                                        )

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (d.creator.isNotBlank()) {
                                                Surface(
                                                    color = NordicColors.BadgeBg,
                                                    shape = RoundedCornerShape(999.dp),
                                                ) {
                                                    Text(
                                                        text = d.creator,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = NordicColors.TextMuted,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    )
                                                }
                                            }
                                            if (d.status == "completed") {
                                                Surface(
                                                    color = NordicColors.OfflineBg,
                                                    shape = RoundedCornerShape(999.dp),
                                                ) {
                                                    Text(
                                                        text = "Offline ✓",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = NordicColors.OfflineText,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    )
                                                }
                                            }
                                            if (d.aiProvider.isNotBlank()) {
                                                Surface(
                                                    color = NordicColors.CobaltSoft,
                                                    shape = RoundedCornerShape(999.dp),
                                                ) {
                                                    Text(
                                                        text = d.aiProvider,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = NordicColors.CobaltSecondary,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (originalUrl.isNotBlank()) {
                                    HorizontalDivider(color = NordicColors.Divider)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { openUrl(originalUrl) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Link,
                                            contentDescription = null,
                                            tint = NordicColors.CobaltSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = originalUrl,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = NordicColors.CobaltSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Surface(
                                            color = NordicColors.CobaltSoft,
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = "Open",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = NordicColors.CobaltSecondary,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                                Icon(
                                                    Icons.AutoMirrored.Filled.OpenInNew,
                                                    contentDescription = "Open Original",
                                                    tint = NordicColors.CobaltSecondary,
                                                    modifier = Modifier.size(12.dp),
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { copyText("Video Link", originalUrl) },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.ContentCopy,
                                                contentDescription = "Copy Link",
                                                tint = NordicColors.TextMuted,
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Coral-Accented Summary Card
                    if (d.summary.isNotBlank()) {
                        item {
                            Surface(
                                color = NordicColors.Card,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, NordicColors.Border),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                                    Box(
                                        modifier = Modifier
                                            .width(4.dp)
                                            .fillMaxHeight()
                                            .background(NordicColors.CoralPrimary),
                                    )
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "SUMMARY",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = NordicColors.CoralPrimary,
                                        )
                                        Text(
                                            text = d.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = NordicColors.TextPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (d.status == "failed" && d.errorMessage.isNotBlank()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = NordicColors.ErrorBg),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, NordicColors.ErrorText.copy(alpha = 0.3f)),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(d.errorMessage, style = MaterialTheme.typography.bodySmall, color = NordicColors.ErrorText)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    repo.rescanSource(d)
                                                    loadDetail()
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.size(6.dp))
                                            Text("Retry Scan")
                                        }
                                        OutlinedButton(onClick = {
                                            screenshotPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                            )
                                        }) {
                                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.size(6.dp))
                                            Text("Screenshots")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Links & Websites Card
                    if (d.links.isNotEmpty()) {
                        item {
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                                border = BorderStroke(1.dp, NordicColors.Border),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "LINKS & WEBSITES (${d.links.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = NordicColors.CobaltSecondary,
                                    )
                                    d.links.forEach { link ->
                                        LinkRowCard(
                                            link = link,
                                            onOpen = { openUrl(link.url) },
                                            onCopy = { copyText(link.label, link.url) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Key Points Header + Add Point Button
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (d.isList) "KEY POINTS & LIST (${d.items.size})" else "KEY TAKEAWAYS (${d.items.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NordicColors.TextMuted,
                            )
                            TextButton(onClick = { showAddItemDialog = true }) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add Point")
                            }
                        }
                    }

                    if (d.items.isEmpty() && d.status == "completed") {
                        item {
                            Text(
                                "No extra points extracted. Tap refresh above to rescan.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NordicColors.TextMuted,
                            )
                        }
                    }

                    // Grouped Paper Cards with Hairline Dividers
                    groupedItems.forEach { (groupName, groupItems) ->
                        item(key = "group_card_$groupName") {
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                                border = BorderStroke(1.dp, NordicColors.Border),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    if (groupName.isNotBlank()) {
                                        Text(
                                            text = "${groupName.uppercase()} (${groupItems.size})",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = NordicColors.CobaltSecondary,
                                            modifier = Modifier.padding(bottom = 8.dp),
                                        )
                                    }
                                    groupItems.forEachIndexed { idx, item ->
                                        if (idx > 0) {
                                            HorizontalDivider(
                                                color = NordicColors.Divider,
                                                modifier = Modifier.padding(vertical = 8.dp),
                                            )
                                        }
                                        BulletPointItemContent(
                                            numberBadge = if (d.isList && groupItems.size > 1) idx + 1 else null,
                                            item = item,
                                            onOpenUrl = { u -> openUrl(u) },
                                            onEdit = { editingItem = item },
                                            onDelete = {
                                                scope.launch {
                                                    repo.deleteItem(d.localId, item.id)
                                                    loadDetail()
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (d.tags.isNotEmpty()) {
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                d.tags.forEach { tag ->
                                    Surface(
                                        color = NordicColors.Card,
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, NordicColors.Border),
                                    ) {
                                        Text(
                                            text = "#$tag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NordicColors.TextMuted,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (d.rawCaption.isNotBlank() || d.rawTranscript.isNotBlank()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = NordicColors.CardAlt),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, NordicColors.Border),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("SOURCE TEXT", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = NordicColors.TextMuted)
                                    if (d.rawCaption.isNotBlank()) {
                                        Text(d.rawCaption, style = MaterialTheme.typography.bodySmall, color = NordicColors.TextPrimary)
                                    }
                                    if (d.rawTranscript.isNotBlank()) {
                                        Text(
                                            "Transcript: ${d.rawTranscript}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = NordicColors.TextMuted,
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

    if (showAddItemDialog) {
        ItemEditorDialog(
            titleText = "Add Key Point",
            initialTitle = "",
            initialDetails = "",
            initialNotes = "",
            initialUrl = "",
            showNotes = false,
            onDismiss = { showAddItemDialog = false },
            onSave = { title, details, _, url ->
                showAddItemDialog = false
                val d = detail ?: return@ItemEditorDialog
                scope.launch {
                    repo.addItem(sourceId = d.localId, title = title, details = details, url = url)
                    loadDetail()
                }
            },
        )
    }

    editingItem?.let { item ->
        ItemEditorDialog(
            titleText = "Edit Point",
            initialTitle = item.title,
            initialDetails = item.details,
            initialNotes = item.userNotes,
            initialUrl = item.url,
            showNotes = true,
            onDismiss = { editingItem = null },
            onSave = { title, details, notes, _ ->
                editingItem = null
                val d = detail ?: return@ItemEditorDialog
                scope.launch {
                    repo.patchItem(
                        sourceId = d.localId,
                        itemId = item.id,
                        title = title,
                        details = details,
                        userNotes = notes,
                    )
                    loadDetail()
                }
            },
        )
    }
}

@Composable
private fun LinkRowCard(
    link: ExtractedLink,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
) {
    Surface(
        color = NordicColors.CardAlt,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, NordicColors.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.Link, contentDescription = null, tint = NordicColors.CobaltSecondary, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (link.label.isNotBlank()) {
                    Text(
                        text = link.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = NordicColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = link.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = NordicColors.CobaltSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onCopy, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy link", tint = NordicColors.TextMuted, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = onOpen, modifier = Modifier.size(30.dp)) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open link", tint = NordicColors.CobaltSecondary, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun BulletPointItemContent(
    numberBadge: Int?,
    item: IdeaItem,
    onOpenUrl: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        if (numberBadge != null) {
            Surface(
                color = NordicColors.BadgeBg,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, NordicColors.Border),
                modifier = Modifier.padding(top = 2.dp, end = 10.dp),
            ) {
                Text(
                    text = numberBadge.toString().padStart(2, '0'),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = NordicColors.CoralPrimary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        } else {
            Text(
                text = "•",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = NordicColors.CoralPrimary,
                modifier = Modifier.padding(end = 10.dp),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = NordicColors.TextPrimary,
            )
            if (item.details.isNotBlank()) {
                Text(
                    text = item.details,
                    style = MaterialTheme.typography.bodySmall,
                    color = NordicColors.TextMuted,
                )
            }
            if (item.url.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .clickable { onOpenUrl(item.url) },
                ) {
                    Icon(
                        Icons.Default.Link,
                        contentDescription = null,
                        tint = NordicColors.CobaltSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = item.url,
                        style = MaterialTheme.typography.labelSmall,
                        color = NordicColors.CobaltSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.userNotes.isNotBlank()) {
                Text(
                    text = "Note: ${item.userNotes}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NordicColors.CoralPrimary,
                )
            }
        }
        IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = NordicColors.TextMuted, modifier = Modifier.size(15.dp))
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = NordicColors.TextMuted, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun ItemEditorDialog(
    titleText: String,
    initialTitle: String,
    initialDetails: String,
    initialNotes: String,
    initialUrl: String,
    showNotes: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    var details by remember { mutableStateOf(initialDetails) }
    var notes by remember { mutableStateOf(initialNotes) }
    var url by remember { mutableStateOf(initialUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(titleText, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Point title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = details,
                    onValueChange = { details = it },
                    label = { Text("Details") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showNotes) {
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Your personal note") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Optional URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = title.isNotBlank(), onClick = { onSave(title, details, notes, url) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun buildSummaryMarkdown(detail: SourceDetail): String {
    val sb = StringBuilder()
    sb.appendLine("# ${detail.title}")
    if (detail.url.startsWith("http")) sb.appendLine("Source: ${detail.url}")
    if (detail.summary.isNotBlank()) sb.appendLine("\n${detail.summary}")

    if (detail.links.isNotEmpty()) {
        sb.appendLine("\n## Links & Websites")
        detail.links.forEach { link ->
            sb.appendLine("- ${link.label.ifBlank { link.url }}: ${link.url}")
        }
    }

    if (detail.items.isNotEmpty()) {
        sb.appendLine("\n## Key Points")
        var currentGroup: String? = null
        var counter = 0
        detail.items.forEach { item ->
            val g = item.groupName.trim()
            if (g.isNotBlank() && g != currentGroup) {
                currentGroup = g
                counter = 0
                sb.appendLine("\n### $g")
            }
            counter++
            val prefix = if (detail.isList) "$counter." else "-"
            val extra = if (item.details.isNotBlank()) " — ${item.details}" else ""
            val urlSuffix = if (item.url.isNotBlank()) " (${item.url})" else ""
            sb.appendLine("$prefix ${item.title}$extra$urlSuffix")
        }
    }
    return sb.toString().trim()
}
