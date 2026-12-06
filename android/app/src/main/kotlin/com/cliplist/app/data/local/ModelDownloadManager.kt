package com.cliplist.app.data.local

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.cliplist.app.data.LocalBrainTier
import com.cliplist.app.data.VoiceModelTier
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class ModelDownloadUiState(
    val activeKey: String? = null,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val statusMessage: String = "",
    val errorMessage: String = "",
    val geminiNanoStatus: Int = FeatureStatus.UNAVAILABLE,
    val revision: Long = 0L,
)

class ModelDownloadManager(context: Context) {
    private val appContext = context.applicationContext
    private val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val dlClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow(ModelDownloadUiState())
    val state: StateFlow<ModelDownloadUiState> = _state.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var activeCall: Call? = null
    private val transferSeq = AtomicLong(0L)

    fun modelFileFor(tier: LocalBrainTier): File? {
        if (tier.fileName.isBlank()) return null
        return File(modelsDir, tier.fileName)
    }

    fun isBrainDownloaded(tier: LocalBrainTier): Boolean {
        val f = modelFileFor(tier) ?: return false
        return f.isFile && f.length() > 10L * 1024L * 1024L
    }

    fun voiceDirFor(tier: VoiceModelTier): File? {
        if (tier.folderName.isBlank()) return null
        return File(modelsDir, tier.folderName)
    }

    fun isVoiceDownloaded(tier: VoiceModelTier): Boolean {
        val dir = voiceDirFor(tier) ?: return false
        val enc = File(dir, tier.encoderFile)
        val dec = File(dir, tier.decoderFile)
        val tok = File(dir, tier.tokensFile)
        return enc.isFile && enc.length() > 100_000L &&
            dec.isFile && dec.length() > 100_000L &&
            tok.isFile && tok.length() > 1_000L
    }

    fun totalModelStorageMb(): Float {
        val total = modelsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return total / (1024f * 1024f)
    }

    suspend fun refreshGeminiNanoStatus(): Int {
        val status = runCatching {
            val client = Generation.getClient()
            try {
                client.checkStatus()
            } finally {
                runCatching { client.close() }
            }
        }.getOrDefault(FeatureStatus.UNAVAILABLE)
        _state.update { it.copy(geminiNanoStatus = status, revision = it.revision + 1L) }
        return status
    }

    fun describeDownload(kind: String, tierKey: String): String = when (kind) {
        KIND_BRAIN -> LocalBrainTier.fromKey(tierKey).displayName
        KIND_VOICE -> VoiceModelTier.fromKey(tierKey).displayName
        else -> "Offline Model"
    }

    fun startBrainDownload(tier: LocalBrainTier) {
        if (tier == LocalBrainTier.GEMINI_NANO) {
            startGeminiNanoDownload()
            return
        }
        if (tier.downloadUrl.isBlank()) return
        enqueueBackgroundDownload(
            kind = KIND_BRAIN,
            tierKey = tier.key,
            displayName = tier.displayName,
            expectedBytes = tier.expectedBytes,
        )
    }

    fun startVoiceDownload(tier: VoiceModelTier) {
        if (tier.encoderUrl.isBlank()) return
        enqueueBackgroundDownload(
            kind = KIND_VOICE,
            tierKey = tier.key,
            displayName = tier.displayName,
            expectedBytes = 154_000_000L,
        )
    }

    private fun enqueueBackgroundDownload(
        kind: String,
        tierKey: String,
        displayName: String,
        expectedBytes: Long,
    ) {
        val runId = resetActiveTransfer(cancelWork = false)
        _state.update {
            it.copy(
                activeKey = tierKey,
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = expectedBytes,
                statusMessage = "Downloading $displayName...",
                errorMessage = "",
            )
        }
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(
                workDataOf(
                    ModelDownloadWorker.KEY_KIND to kind,
                    ModelDownloadWorker.KEY_TIER_KEY to tierKey,
                    ModelDownloadWorker.KEY_RUN_ID to runId,
                ),
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()

        WorkManager.getInstance(appContext).enqueueUniqueWork(
            ModelDownloadWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    suspend fun executeWorkerDownload(
        kind: String,
        tierKey: String,
        runId: Long,
        onNotifyProgress: (String, Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        transferSeq.compareAndSet(0L, runId)
        try {
            when (kind) {
                KIND_BRAIN -> {
                    val tier = LocalBrainTier.fromKey(tierKey)
                    val dest = modelFileFor(tier) ?: throw IllegalStateException("Invalid model")
                    downloadFileWithProgress(
                        runId = runId,
                        url = tier.downloadUrl,
                        dest = dest,
                        fallbackTotal = tier.expectedBytes,
                        label = tier.displayName,
                        onNotifyProgress = onNotifyProgress,
                    )
                    if (transferSeq.get() == runId) {
                        _state.update {
                            it.copy(
                                activeKey = null,
                                progress = 1f,
                                statusMessage = "${tier.displayName} ready offline",
                                errorMessage = "",
                                revision = it.revision + 1L,
                            )
                        }
                    }
                }
                KIND_VOICE -> {
                    val tier = VoiceModelTier.fromKey(tierKey)
                    val dir = voiceDirFor(tier) ?: throw IllegalStateException("Invalid voice model")
                    dir.mkdirs()
                    downloadFileWithProgress(runId, tier.tokensUrl, File(dir, tier.tokensFile), 850_000L, "${tier.displayName} (1/3)", onNotifyProgress)
                    downloadFileWithProgress(runId, tier.encoderUrl, File(dir, tier.encoderFile), 28_000_000L, "${tier.displayName} (2/3)", onNotifyProgress)
                    downloadFileWithProgress(runId, tier.decoderUrl, File(dir, tier.decoderFile), 125_000_000L, "${tier.displayName} (3/3)", onNotifyProgress)
                    if (transferSeq.get() == runId) {
                        _state.update {
                            it.copy(
                                activeKey = null,
                                progress = 1f,
                                statusMessage = "${tier.displayName} ready offline",
                                errorMessage = "",
                                revision = it.revision + 1L,
                            )
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (exc: Exception) {
            if (transferSeq.get() == runId) {
                _state.update {
                    it.copy(
                        activeKey = null,
                        progress = 0f,
                        errorMessage = "Download paused/failed (tap Download to resume): ${exc.message}",
                        statusMessage = "",
                        revision = it.revision + 1L,
                    )
                }
            }
            throw exc
        }
    }

    fun handleWorkerCancelled(kind: String, tierKey: String, runId: Long) {
        cleanupPartialFiles(kind, tierKey)
        if (transferSeq.get() == runId || _state.value.activeKey == tierKey) {
            _state.update {
                it.copy(
                    activeKey = null,
                    progress = 0f,
                    downloadedBytes = 0L,
                    statusMessage = "Download cancelled",
                    errorMessage = "",
                    revision = it.revision + 1L,
                )
            }
        }
    }

    private fun startGeminiNanoDownload() {
        val runId = resetActiveTransfer(cancelWork = true)
        activeJob = scope.launch {
            val client = runCatching { Generation.getClient() }.getOrNull()
            if (client == null) {
                if (transferSeq.get() == runId) {
                    _state.update { it.copy(errorMessage = "Gemini Nano is unavailable on this device.") }
                }
                return@launch
            }
            try {
                _state.update {
                    it.copy(
                        activeKey = LocalBrainTier.GEMINI_NANO.key,
                        progress = 0f,
                        statusMessage = "Preparing Gemini Nano via AICore...",
                        errorMessage = "",
                    )
                }
                client.download().collect { ds ->
                    currentCoroutineContext().ensureActive()
                    if (transferSeq.get() != runId) throw CancellationException("Cancelled by user")
                    when (ds) {
                        is DownloadStatus.DownloadStarted -> {
                            _state.update {
                                it.copy(totalBytes = ds.bytesToDownload, statusMessage = "Downloading Gemini Nano...")
                            }
                        }
                        is DownloadStatus.DownloadProgress -> {
                            val tot = _state.value.totalBytes.coerceAtLeast(1L)
                            val frac = (ds.totalBytesDownloaded.toFloat() / tot.toFloat()).coerceIn(0f, 1f)
                            _state.update {
                                it.copy(
                                    downloadedBytes = ds.totalBytesDownloaded,
                                    progress = frac,
                                    statusMessage = "Downloading Gemini Nano (${(frac * 100).toInt()}%)...",
                                )
                            }
                        }
                        is DownloadStatus.DownloadCompleted -> {
                            _state.update {
                                it.copy(
                                    activeKey = null,
                                    progress = 1f,
                                    geminiNanoStatus = FeatureStatus.AVAILABLE,
                                    statusMessage = "Gemini Nano ready offline",
                                    revision = it.revision + 1L,
                                )
                            }
                        }
                        is DownloadStatus.DownloadFailed -> {
                            _state.update {
                                it.copy(
                                    activeKey = null,
                                    errorMessage = "AICore download failed: ${ds.e.message}",
                                    statusMessage = "",
                                    revision = it.revision + 1L,
                                )
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                if (transferSeq.get() == runId) {
                    _state.update {
                        it.copy(activeKey = null, progress = 0f, statusMessage = "Download cancelled", errorMessage = "", revision = it.revision + 1L)
                    }
                }
            } catch (exc: Exception) {
                if (transferSeq.get() == runId) {
                    _state.update {
                        it.copy(
                            activeKey = null,
                            progress = 0f,
                            errorMessage = "Gemini Nano setup error: ${exc.message}",
                            revision = it.revision + 1L,
                        )
                    }
                }
            } finally {
                runCatching { client.close() }
            }
        }
    }

    private fun resetActiveTransfer(cancelWork: Boolean): Long {
        val nextId = transferSeq.incrementAndGet()
        runCatching { activeCall?.cancel() }
        activeCall = null
        activeJob?.cancel()
        activeJob = null
        if (cancelWork) {
            runCatching { WorkManager.getInstance(appContext).cancelUniqueWork(ModelDownloadWorker.UNIQUE_WORK_NAME) }
        }
        return nextId
    }

    fun cancelDownload() {
        val activeKey = _state.value.activeKey
        resetActiveTransfer(cancelWork = true)
        if (!activeKey.isNullOrBlank()) {
            cleanupAllPartFiles()
        }
        _state.update {
            it.copy(
                activeKey = null,
                progress = 0f,
                downloadedBytes = 0L,
                statusMessage = "Download cancelled",
                errorMessage = "",
                revision = it.revision + 1L,
            )
        }
    }

    private fun cleanupPartialFiles(kind: String, tierKey: String) {
        when (kind) {
            KIND_BRAIN -> modelFileFor(LocalBrainTier.fromKey(tierKey))?.let { deletePartFile(it) }
            KIND_VOICE -> {
                val tier = VoiceModelTier.fromKey(tierKey)
                voiceDirFor(tier)?.let { dir -> deleteVoicePartFiles(dir, tier) }
            }
        }
    }

    private fun cleanupAllPartFiles() {
        runCatching {
            modelsDir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".part") }
                .forEach { runCatching { it.delete() } }
        }
    }

    private fun deletePartFile(dest: File) {
        runCatching { File("${dest.absolutePath}.part").delete() }
    }

    private fun deleteVoicePartFiles(dir: File, tier: VoiceModelTier) {
        listOf(tier.tokensFile, tier.encoderFile, tier.decoderFile).forEach { name ->
            deletePartFile(File(dir, name))
        }
    }

    fun deleteBrainModel(tier: LocalBrainTier) {
        modelFileFor(tier)?.let { f ->
            runCatching { f.delete() }
            deletePartFile(f)
        }
        _state.update { it.copy(statusMessage = "Deleted ${tier.displayName}", revision = it.revision + 1L) }
    }

    fun deleteVoiceModel(tier: VoiceModelTier) {
        voiceDirFor(tier)?.let { dir ->
            runCatching { dir.deleteRecursively() }
        }
        _state.update { it.copy(statusMessage = "Deleted ${tier.displayName}", revision = it.revision + 1L) }
    }

    private suspend fun downloadFileWithProgress(
        runId: Long,
        url: String,
        dest: File,
        fallbackTotal: Long,
        label: String,
        onNotifyProgress: (String, Int) -> Unit,
    ) {
        val partFile = File("${dest.absolutePath}.part")
        val existingBytes = if (partFile.isFile) partFile.length() else 0L

        val reqBuilder = Request.Builder().url(url).get()
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }
        val call = dlClient.newCall(reqBuilder.build())
        activeCall = call
        try {
            call.execute().use { resp ->
                if (resp.code == 416 && existingBytes > 0L) {
                    // Range past EOF: restart clean
                    partFile.delete()
                    throw IllegalStateException("Restarting partial file")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code} while downloading $label")
                }
                val isResumed = resp.code == 206 && existingBytes > 0L
                val body = resp.body ?: throw IllegalStateException("Empty download body")
                val remainingLen = body.contentLength()
                val total = when {
                    isResumed && remainingLen > 0L -> existingBytes + remainingLen
                    !isResumed && remainingLen > 0L -> remainingLen
                    else -> fallbackTotal.coerceAtLeast(1L)
                }
                var downloaded = if (isResumed) existingBytes else 0L
                var lastEmitMs = 0L

                FileOutputStream(partFile, isResumed).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (transferSeq.get() != runId || call.isCanceled()) {
                                throw CancellationException("Cancelled")
                            }
                            val read = input.read(buf)
                            if (read <= 0) break
                            currentCoroutineContext().ensureActive()
                            if (transferSeq.get() != runId || call.isCanceled()) {
                                throw CancellationException("Cancelled")
                            }
                            out.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 180L && transferSeq.get() == runId) {
                                lastEmitMs = now
                                val frac = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                val mbDone = downloaded / (1024f * 1024f)
                                val mbTot = total / (1024f * 1024f)
                                val msg = "$label: ${"%.1f".format(mbDone)} / ${"%.0f".format(mbTot)} MB"
                                _state.update {
                                    it.copy(
                                        progress = frac,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        statusMessage = msg,
                                    )
                                }
                                onNotifyProgress(msg, (frac * 100).toInt())
                            }
                        }
                    }
                }
            }
            if (transferSeq.get() != runId || call.isCanceled()) {
                throw CancellationException("Cancelled")
            }
            if (dest.exists()) dest.delete()
            if (!partFile.renameTo(dest)) {
                partFile.copyTo(dest, overwrite = true)
                partFile.delete()
            }
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    companion object {
        const val KIND_BRAIN = "brain"
        const val KIND_VOICE = "voice"
    }
}
