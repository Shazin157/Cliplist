package com.cliplist.app.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cliplist.app.data.local.ChatSourceCitation
import com.cliplist.app.ui.theme.NordicColors

private val STARTER_PROMPTS = listOf(
    "Summarize everything I saved",
    "Which tools or apps did I save?",
    "What places or food spots did I save?",
    "List all links & websites from my clips",
)

@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: ChatViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshLibrary()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.messages.size, state.isGenerating) {
        val count = state.messages.size + if (state.isGenerating) 1 else 0
        if (count > 0) {
            listState.animateScrollToItem(count - 1)
        }
    }

    Scaffold(
        containerColor = NordicColors.Background,
        topBar = {
            Surface(color = NordicColors.Card, shadowElevation = 1.dp) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = NordicColors.TextPrimary,
                                )
                            }
                            Column {
                                Text(
                                    text = "ClipList AI Chat",
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 19.sp,
                                    color = NordicColors.TextPrimary,
                                )
                                Text(
                                    text = "${state.totalClips} saved clips • ${state.activeBrainName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.hasOnboardLlm) NordicColors.OfflineText else NordicColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (state.messages.isNotEmpty() && !state.isGenerating) {
                                IconButton(onClick = { viewModel.clearChat() }) {
                                    Icon(
                                        Icons.Default.DeleteSweep,
                                        contentDescription = "Clear Chat",
                                        tint = NordicColors.TextMuted,
                                    )
                                }
                            }
                            IconButton(onClick = onOpenSettings) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription = "AI Settings",
                                    tint = NordicColors.TextPrimary,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = NordicColors.Border)
                }
            }
        },
        bottomBar = {
            Surface(color = NordicColors.Card, shadowElevation = 4.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    HorizontalDivider(color = NordicColors.Border)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = state.inputDraft,
                            onValueChange = viewModel::onDraftChange,
                            placeholder = {
                                Text(
                                    "Ask about your saved Reels & Shorts...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NordicColors.TextMuted,
                                )
                            },
                            maxLines = 4,
                            enabled = !state.isGenerating,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { viewModel.sendMessage() }),
                            shape = RoundedCornerShape(22.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = NordicColors.CardAlt,
                                unfocusedContainerColor = NordicColors.CardAlt,
                                focusedBorderColor = NordicColors.CoralPrimary,
                                unfocusedBorderColor = NordicColors.Border,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        val canSend = state.inputDraft.isNotBlank() && !state.isGenerating
                        Surface(
                            color = if (canSend) NordicColors.CoralPrimary else NordicColors.CardAlt,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (canSend) NordicColors.CoralPrimary else NordicColors.Border),
                            modifier = Modifier
                                .size(46.dp)
                                .clickable(enabled = canSend) { viewModel.sendMessage() },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send",
                                    tint = if (canSend) Color.White else NordicColors.TextMuted,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (state.messages.isEmpty() && !state.isGenerating) {
            ChatWelcomeEmptyState(
                state = state,
                onSelectPrompt = { viewModel.sendMessage(it) },
                onOpenSettings = onOpenSettings,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.messages, key = { it.id }) { msg ->
                    ChatMessageBubble(
                        message = msg,
                        onOpenDetail = onOpenDetail,
                    )
                }
                if (state.isGenerating) {
                    item(key = "generating_indicator") {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                            border = BorderStroke(1.dp, NordicColors.Border),
                            modifier = Modifier.widthIn(max = 280.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = NordicColors.CoralPrimary,
                                )
                                Text(
                                    text = if (state.hasOnboardLlm) {
                                        "Thinking with ${state.activeBrainName}..."
                                    } else {
                                        "Searching your saved clips..."
                                    },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatWelcomeEmptyState(
    state: ChatUiState,
    onSelectPrompt: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                border = BorderStroke(1.dp, NordicColors.Border),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            color = NordicColors.CoralSoft,
                            shape = CircleShape,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = NordicColors.CoralPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Ask Anything About Your Clips",
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = NordicColors.TextPrimary,
                            )
                            Text(
                                text = "${state.totalClips} saved videos, reels, shorts & notes indexed",
                                style = MaterialTheme.typography.labelSmall,
                                color = NordicColors.TextMuted,
                            )
                        }
                    }

                    if (state.categoryCounts.isNotEmpty()) {
                        val cats = state.categoryCounts.entries
                            .sortedByDescending { it.value }
                            .take(5)
                            .joinToString(" • ") { "${it.key} (${it.value})" }
                        Text(
                            text = cats,
                            style = MaterialTheme.typography.bodySmall,
                            color = NordicColors.CobaltSecondary,
                        )
                    }

                    Surface(
                        color = if (state.hasOnboardLlm) NordicColors.OfflineBg else NordicColors.CobaltSoft,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenSettings),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (state.hasOnboardLlm) {
                                    "Onboard AI ready: ${state.activeBrainName} (100% private & offline)"
                                } else {
                                    "Using Smart Search. Tap here to download Qwen 3 or Gemma 4 for full AI chat."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (state.hasOnboardLlm) NordicColors.OfflineText else NordicColors.CobaltSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = if (state.hasOnboardLlm) NordicColors.OfflineText else NordicColors.CobaltSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "TRY ASKING",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = NordicColors.TextMuted,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                STARTER_PROMPTS.forEach { prompt ->
                    Surface(
                        color = NordicColors.Card,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, NordicColors.Border),
                        modifier = Modifier.clickable { onSelectPrompt(prompt) },
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NordicColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatMessageBubble(
    message: UiChatMessage,
    onOpenDetail: (Long) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start,
    ) {
        if (message.isUser) {
            Surface(
                color = NordicColors.TextPrimary,
                shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        } else {
            Card(
                shape = RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp),
                colors = CardDefaults.cardColors(containerColor = NordicColors.Card),
                border = BorderStroke(1.dp, NordicColors.Border),
                modifier = Modifier.widthIn(max = 330.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (message.brainLabel.isNotBlank()) {
                        Surface(
                            color = if (message.isFallback) NordicColors.CardAlt else NordicColors.OfflineBg,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = message.brainLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (message.isFallback) NordicColors.TextMuted else NordicColors.OfflineText,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }

                    SelectionContainer {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = NordicColors.TextPrimary,
                        )
                    }

                    if (message.citations.isNotEmpty()) {
                        HorizontalDivider(color = NordicColors.Border)
                        Text(
                            text = "REFERENCED CLIPS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NordicColors.TextMuted,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            message.citations.forEach { cite ->
                                CitationChip(citation = cite, onClick = { onOpenDetail(cite.localId) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CitationChip(
    citation: ChatSourceCitation,
    onClick: () -> Unit,
) {
    Surface(
        color = NordicColors.CobaltSoft,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NordicColors.CobaltSecondary.copy(alpha = 0.25f)),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                Icons.Default.PlayCircleOutline,
                contentDescription = null,
                tint = NordicColors.CobaltSecondary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = citation.title.take(36),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = NordicColors.CobaltSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
