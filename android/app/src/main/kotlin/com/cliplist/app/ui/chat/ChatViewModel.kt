package com.cliplist.app.ui.chat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cliplist.app.data.ClipListRepository
import com.cliplist.app.data.LocalBrainTier
import com.cliplist.app.data.SourceDetail
import com.cliplist.app.data.local.ChatSourceCitation
import com.cliplist.app.data.local.ChatTurn
import com.cliplist.app.data.local.ClipChatEngine
import com.cliplist.app.data.local.LiteRtLmBrainProvider
import com.cliplist.app.data.local.LocalBrainProvider
import com.cliplist.app.data.local.LocalBrainResolver
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class UiChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val citations: List<ChatSourceCitation> = emptyList(),
    val brainLabel: String = "",
    val isFallback: Boolean = false,
)

data class ChatUiState(
    val messages: List<UiChatMessage> = emptyList(),
    val totalClips: Int = 0,
    val categoryCounts: Map<String, Int> = emptyMap(),
    val activeBrainName: String = "Checking...",
    val hasOnboardLlm: Boolean = false,
    val isGenerating: Boolean = false,
    val inputDraft: String = "",
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = ClipListRepository.get(application)
    private val chatEngine = ClipChatEngine()
    private val idGen = AtomicLong(1L)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var cachedClips: List<SourceDetail> = emptyList()
    private var warmProvider: LocalBrainProvider? = null
    private var warmTierKey: String = ""

    init {
        refreshLibrary()
    }

    fun refreshLibrary() {
        viewModelScope.launch {
            val (clips, brainName, llmReady) = withContext(Dispatchers.IO) {
                val all = repo.getAllDetailsForChat(limit = 80)
                val tier = repo.settingsStore.getSelectedBrainTier()
                val label = resolveActiveBrainLabel(tier)
                val ready = label != "Smart Search"
                Triple(all, label, ready)
            }
            cachedClips = clips
            val counts = clips.groupingBy { it.category.ifBlank { "Other" } }.eachCount()
            _uiState.update {
                it.copy(
                    totalClips = clips.size,
                    categoryCounts = counts,
                    activeBrainName = brainName,
                    hasOnboardLlm = llmReady,
                )
            }
        }
    }

    fun onDraftChange(text: String) {
        _uiState.update { it.copy(inputDraft = text) }
    }

    fun clearChat() {
        if (_uiState.value.isGenerating) return
        _uiState.update { it.copy(messages = emptyList()) }
    }

    fun sendMessage(overridePrompt: String? = null) {
        val text = (overridePrompt ?: _uiState.value.inputDraft).trim()
        if (text.isBlank() || _uiState.value.isGenerating) return

        val userMsg = UiChatMessage(
            id = idGen.getAndIncrement(),
            isUser = true,
            text = text,
        )
        val priorTurns = _uiState.value.messages.takeLast(6).map {
            ChatTurn(isUser = it.isUser, text = it.text)
        }

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                inputDraft = if (overridePrompt == null) "" else it.inputDraft,
                isGenerating = true,
            )
        }

        viewModelScope.launch {
            val answer = withContext(Dispatchers.IO) {
                val freshClips = repo.getAllDetailsForChat(limit = 80)
                cachedClips = freshClips
                val provider = obtainWarmProvider()
                chatEngine.answerQuestion(
                    query = text,
                    allClips = freshClips,
                    recentTurns = priorTurns,
                    brainProvider = provider,
                )
            }
            val botMsg = UiChatMessage(
                id = idGen.getAndIncrement(),
                isUser = false,
                text = answer.reply,
                citations = answer.citedSources,
                brainLabel = answer.usedBrainLabel,
                isFallback = answer.isFallbackMode,
            )
            _uiState.update {
                it.copy(
                    messages = it.messages + botMsg,
                    isGenerating = false,
                    totalClips = cachedClips.size,
                )
            }
        }
    }

    private suspend fun obtainWarmProvider(): LocalBrainProvider? {
        val selected = repo.settingsStore.getSelectedBrainTier()
        val key = "${selected.key}:${repo.modelManager.isBrainDownloaded(LocalBrainTier.GEMMA4_ULTRA)}:${repo.modelManager.isBrainDownloaded(LocalBrainTier.QWEN3_SMART)}"
        if (warmTierKey == key && warmProvider != null) {
            return warmProvider
        }
        (warmProvider as? LiteRtLmBrainProvider)?.close()
        warmProvider = LocalBrainResolver.resolve(
            context = getApplication(),
            settingsStore = repo.settingsStore,
            modelManager = repo.modelManager,
            keepWarm = true,
        )
        warmTierKey = key
        return warmProvider
    }

    private suspend fun resolveActiveBrainLabel(selected: LocalBrainTier): String {
        return when (selected) {
            LocalBrainTier.INSTANT_PARSER -> "Smart Search"
            LocalBrainTier.GEMINI_NANO -> {
                if (repo.modelManager.refreshGeminiNanoStatus() == FeatureStatus.AVAILABLE) "Gemini Nano" else "Smart Search"
            }
            LocalBrainTier.QWEN3_SMART -> {
                if (repo.modelManager.isBrainDownloaded(LocalBrainTier.QWEN3_SMART)) "Qwen 3 1.7B" else "Smart Search"
            }
            LocalBrainTier.GEMMA4_ULTRA -> {
                if (repo.modelManager.isBrainDownloaded(LocalBrainTier.GEMMA4_ULTRA)) "Gemma 4 E2B" else "Smart Search"
            }
            LocalBrainTier.AUTO -> when {
                repo.modelManager.isBrainDownloaded(LocalBrainTier.GEMMA4_ULTRA) -> "Gemma 4 E2B"
                repo.modelManager.isBrainDownloaded(LocalBrainTier.QWEN3_SMART) -> "Qwen 3 1.7B"
                repo.modelManager.refreshGeminiNanoStatus() == FeatureStatus.AVAILABLE -> "Gemini Nano"
                else -> "Smart Search"
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        (warmProvider as? LiteRtLmBrainProvider)?.close()
        warmProvider = null
    }
}
