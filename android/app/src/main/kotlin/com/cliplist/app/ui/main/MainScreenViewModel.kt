package com.cliplist.app.ui.main

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.cliplist.app.data.ClipListRepository
import com.cliplist.app.data.LocalBrainTier
import com.cliplist.app.data.ProcessingMode
import com.cliplist.app.data.ShareSubmitOutcome
import com.cliplist.app.data.SourceSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    val sources: List<SourceSummary> = emptyList(),
    val folderCounts: Map<String, Int> = emptyMap(),
    val totalCachedCount: Int = 0,
    val isLoading: Boolean = true,
    val isScanningAny: Boolean = false,
    val processingMode: ProcessingMode = ProcessingMode.PHONE_ONLY,
    val selectedBrainTier: LocalBrainTier = LocalBrainTier.AUTO,
    val hasOfflineLlmReady: Boolean = false,
    val showModelSetupBanner: Boolean = false,
    val searchQuery: String = "",
    val selectedPlatform: String = "All",
    val selectedCategory: String = "All",
    val bannerMessage: String = "",
)

class MainScreenViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = ClipListRepository.get(application)

    private val _uiState = MutableStateFlow(
        MainUiState(
            processingMode = repo.settingsStore.getProcessingMode(),
            selectedBrainTier = repo.settingsStore.getSelectedBrainTier(),
        ),
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val imageLoader: ImageLoader get() = repo.imageLoader

    init {
        loadFromLocalCache()
        viewModelScope.launch {
            if (repo.settingsStore.getProcessingMode() != ProcessingMode.PHONE_ONLY) {
                runCatching { repo.syncWithBackend() }
            }
        }
        viewModelScope.launch {
            repo.dbRevision.collect {
                loadFromLocalCache()
            }
        }
    }

    fun resolveThumbnailUrl(source: SourceSummary): String = repo.resolveThumbnailUrl(source)

    fun onSearchChange(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
        loadFromLocalCache()
    }

    fun onPlatformSelect(platform: String) {
        _uiState.update { it.copy(selectedPlatform = platform) }
        loadFromLocalCache()
    }

    fun onCategorySelect(category: String) {
        _uiState.update { it.copy(selectedCategory = category) }
        loadFromLocalCache()
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = "") }
    }

    fun cycleProcessingMode() {
        val order = listOf(
            ProcessingMode.AUTO_HYBRID,
            ProcessingMode.PHONE_ONLY,
            ProcessingMode.LAPTOP,
            ProcessingMode.CLOUD,
        )
        val cur = repo.settingsStore.getProcessingMode()
        val next = order[(order.indexOf(cur) + 1).mod(order.size)]
        repo.settingsStore.setProcessingMode(next)
        val note = when (next) {
            ProcessingMode.AUTO_HYBRID -> "AI Mode: Auto (Laptop → Cloud → Phone)"
            ProcessingMode.PHONE_ONLY -> "AI Mode: Phone-Only Offline"
            ProcessingMode.LAPTOP -> if (repo.settingsStore.getLaptopUrl().isBlank()) {
                "AI Mode: Laptop (set URL in Settings)"
            } else {
                "AI Mode: Laptop Wi-Fi Server"
            }
            ProcessingMode.CLOUD -> if (repo.settingsStore.getCloudUrl().isBlank()) {
                "AI Mode: Cloud (set URL in Settings)"
            } else {
                "AI Mode: Cloud Server"
            }
        }
        _uiState.update {
            it.copy(
                processingMode = next,
                bannerMessage = note,
                showModelSetupBanner = next == ProcessingMode.PHONE_ONLY &&
                    !it.hasOfflineLlmReady &&
                    it.selectedBrainTier != LocalBrainTier.INSTANT_PARSER &&
                    !repo.settingsStore.hasDismissedModelBanner(),
            )
        }
    }

    fun syncPrefsAndReload() {
        _uiState.update {
            it.copy(
                processingMode = repo.settingsStore.getProcessingMode(),
                selectedBrainTier = repo.settingsStore.getSelectedBrainTier(),
            )
        }
        loadFromLocalCache()
    }

    fun syncWithBackendNow() {
        viewModelScope.launch {
            try {
                val (count, label) = repo.syncWithBackend()
                _uiState.update { it.copy(bannerMessage = "Synced $count clip(s) ($label)") }
                loadFromLocalCache()
            } catch (exc: Exception) {
                _uiState.update { it.copy(bannerMessage = "Sync failed: ${exc.message}") }
            }
        }
    }

    fun reloadCacheOnly() {
        loadFromLocalCache()
    }

    private fun loadFromLocalCache() {
        viewModelScope.launch {
            val s = _uiState.value
            val platParam = when (s.selectedPlatform) {
                "YouTube" -> "youtube"
                "Instagram" -> "instagram"
                "Manual" -> "manual"
                else -> ""
            }
            val (filtered, allCached) = withContext(Dispatchers.IO) {
                val f = repo.getOfflineSources(
                    q = s.searchQuery,
                    category = s.selectedCategory,
                    platform = platParam,
                )
                val all = repo.getOfflineSources()
                f to all
            }
            val llmReady = withContext(Dispatchers.IO) {
                LocalBrainTier.entries.any { it.downloadUrl.isNotBlank() && repo.modelManager.isBrainDownloaded(it) } ||
                    repo.modelManager.refreshGeminiNanoStatus() == com.google.mlkit.genai.common.FeatureStatus.AVAILABLE
            }
            val counts = allCached.groupingBy { it.category }.eachCount()
            val activeScan = allCached.any { it.status == "queued" || it.status == "processing" }
            val chosen = repo.settingsStore.getSelectedBrainTier()
            val mode = repo.settingsStore.getProcessingMode()
            _uiState.update {
                it.copy(
                    sources = filtered,
                    folderCounts = counts,
                    totalCachedCount = allCached.size,
                    isLoading = false,
                    isScanningAny = activeScan,
                    processingMode = mode,
                    selectedBrainTier = chosen,
                    hasOfflineLlmReady = llmReady,
                    showModelSetupBanner = mode == ProcessingMode.PHONE_ONLY && !llmReady && chosen != LocalBrainTier.INSTANT_PARSER && !repo.settingsStore.hasDismissedModelBanner(),
                )
            }
            if (allCached.any { it.status == "completed" && it.thumbnailUrl.isBlank() }) {
                viewModelScope.launch {
                    repo.backfillMissingThumbnails(allCached)
                }
            }
        }
    }

    fun dismissModelBanner() {
        repo.settingsStore.setDismissedModelBanner(true)
        _uiState.update { it.copy(showModelSetupBanner = false) }
    }

    fun submitManualUrl(url: String, notes: String) {
        viewModelScope.launch {
            try {
                when (val outcome = repo.submitUrlOrQueueOffline(url.trim(), notes.trim())) {
                    is ShareSubmitOutcome.Sent -> {
                        _uiState.update { it.copy(bannerMessage = outcome.response.message) }
                        loadFromLocalCache()
                    }
                }
            } catch (exc: Exception) {
                _uiState.update { it.copy(bannerMessage = exc.message ?: "Could not save link") }
            }
        }
    }

    fun uploadScreenshots(uris: List<Uri>, url: String, notes: String) {
        viewModelScope.launch {
            try {
                val res = repo.uploadScreenshots(getApplication(), uris, url.trim(), notes.trim())
                _uiState.update { it.copy(bannerMessage = res.message) }
                loadFromLocalCache()
            } catch (exc: Exception) {
                _uiState.update { it.copy(bannerMessage = "Screenshot scan failed: ${exc.message}") }
            }
        }
    }
}
